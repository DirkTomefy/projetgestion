package s5.itu.projetgestion.approvisionnement;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import s5.itu.projetgestion.config.Acces;
import s5.itu.projetgestion.dto.auth.SessionUser;
import s5.itu.projetgestion.service.approvisionnement.port.AvoirPort;
import s5.itu.projetgestion.service.approvisionnement.port.BonRetourSyncPort;
import s5.itu.projetgestion.service.approvisionnement.reception.ReceptionService;
import s5.itu.projetgestion.service.approvisionnement.reception.ReceptionService.ReceptionFicheDto;
import s5.itu.projetgestion.service.approvisionnement.reception.ReceptionService.ReceptionRequest;
import s5.itu.projetgestion.service.approvisionnement.retour.BonRetourService;
import s5.itu.projetgestion.service.approvisionnement.retour.BonRetourService.BonRetourFicheDto;
import s5.itu.projetgestion.service.approvisionnement.retour.BonRetourService.BonRetourRequest;
import s5.itu.projetgestion.service.approvisionnement.retour.ReclamationService;
import s5.itu.projetgestion.service.approvisionnement.retour.ReclamationService.ReclamationDto;
import s5.itu.projetgestion.service.approvisionnement.retour.ReclamationService.ReclamationRequest;

/**
 * Sprint 3 P4 — non-surplus (RG-REC-05), concurrence (validation idempotente @Version + stock_impacte, verrou des lignes
 * de BC / de réception), bon de retour → avoir QUANTITE via C7 et BonRetourSyncPort.
 * Pas de @Transactional : chaque appel de service est validé en base, comme en production (indispensable pour les
 * tests de concurrence). Les données créées sont supprimées après chaque test.
 */
@SpringBootTest
class ReceptionRetourSprint3Test {

    private static final BigDecimal QTE_COMMANDEE = new BigDecimal("100");
    private static final BigDecimal PU = new BigDecimal("1000.00");

    @Autowired private ReceptionService receptionService;
    @Autowired private ReclamationService reclamationService;
    @Autowired private BonRetourService retourService;
    @Autowired private BonRetourSyncPort bonRetourSync;
    @Autowired private AvoirPort avoirPort;
    @Autowired private JdbcTemplate jdbc;

    private String suffixe;
    private int idUser;
    private int idArticle;
    private int idDepot;
    private int idDispo;
    private int idQuarantaine;
    private int idTiers;
    private int idBc;
    private int idBcLigne;
    private SessionUser magasinier;
    private SessionUser controleur;

    @BeforeEach
    void init() {
        suffixe = UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        idUser = jdbc.queryForObject("SELECT id FROM \"user\" WHERE login = 'admin'", Integer.class);
        magasinier = session(Acces.MAGASINIER);
        // Contrôle qualité = une autre personne que le magasinier (saisie / contrôle séparés)
        controleur = session(Acces.CONTROLEUR_QUALITE);
        controleur.setId(jdbc.queryForObject("SELECT id FROM \"user\" WHERE id <> ? ORDER BY id LIMIT 1", Integer.class, idUser));

        int idFamille = inserer("INSERT INTO famille_article (code, libelle) VALUES (?, 'Famille P4') RETURNING id", "FAM-" + suffixe);
        int idUnite = inserer("INSERT INTO unite_mesure (code, libelle) VALUES (?, 'Unité P4') RETURNING id", "U-" + suffixe);
        idArticle = jdbc.queryForObject("""
                INSERT INTO article (sku, libelle, id_famille, categorie, id_unite_base, valorisation)
                VALUES (?, 'Composant P4', ?, 'MATIERE_PREMIERE', ?, 'CUMP') RETURNING id""",
                Integer.class, "SKU-" + suffixe, idFamille, idUnite);
        int idEntite = inserer("INSERT INTO entite_legale (code, libelle) VALUES (?, 'Entité P4') RETURNING id", "EL-" + suffixe);
        int idSite = jdbc.queryForObject("INSERT INTO site (id_entite_legale, code, libelle) VALUES (?, ?, 'Site P4') RETURNING id",
                Integer.class, idEntite, "SITE-" + suffixe);
        idDepot = jdbc.queryForObject("INSERT INTO depot (id_site, code, libelle) VALUES (?, ?, 'Dépôt P4') RETURNING id",
                Integer.class, idSite, "DEP-" + suffixe);
        idDispo = emplacement("DISPO", "DISPONIBLE");
        idQuarantaine = emplacement("QUAR", "QUARANTAINE");
        idTiers = inserer("INSERT INTO tiers (code, type, raison_sociale) VALUES (?, 'FOURNISSEUR', 'Fournisseur P4') RETURNING id",
                "FRS-" + suffixe);

        int idUniteOrga = jdbc.queryForObject("SELECT id FROM unite_orga ORDER BY id LIMIT 1", Integer.class);
        int cf = jdbc.queryForObject("""
                INSERT INTO consultation (reference, objet, id_unite_imputation, exercice, nature_budget, id_acheteur,
                                          mode, w_prix, w_delai, w_paiement, w_qualite, derogation, motif_derogation,
                                          justification_derogation, etat)
                VALUES (?, 'Consultation P4', ?, 2026, 'APPROVISIONNEMENT', ?, 'GLOBAL', 40, 30, 15, 15,
                        true, 'FOURNISSEUR_UNIQUE', 'Test', 'ARBITREE') RETURNING id""",
                Integer.class, "CF-" + suffixe, idUniteOrga, idUser);
        int pf = jdbc.queryForObject("""
                INSERT INTO proforma (id_consultation, id_tiers, ref_devis, date_devis, delai_livraison, delai_paiement,
                                      note_qualite, montant_total_ht, montant_total_ttc)
                VALUES (?, ?, 'DEV-P4', CURRENT_DATE, 5, 30, 12, 100000, 120000) RETURNING id""", Integer.class, cf, idTiers);
        int dec = jdbc.queryForObject("""
                INSERT INTO decision_arbitrage (id_consultation, id_proforma, choix, derogation_approuvee, motif,
                                                montant_ht, id_user)
                VALUES (?, ?, 'RECOMMANDE', true, 'Test', 100000, ?) RETURNING id""", Integer.class, cf, pf, idUser);
        idBc = jdbc.queryForObject("""
                INSERT INTO bon_commande (reference, id_tiers, id_decision, id_consultation, id_depot, id_unite_imputation,
                                          exercice, montant_ht, montant_tva, montant_ttc, montant_engage_ht, id_acheteur,
                                          etat)
                VALUES (?, ?, ?, ?, ?, ?, 2026, 100000, 20000, 120000, 100000, ?, 'ENVOYE') RETURNING id""",
                Integer.class, "BC-" + suffixe, idTiers, dec, cf, idDepot, idUniteOrga, idUser);
        idBcLigne = jdbc.queryForObject("""
                INSERT INTO bon_commande_ligne (id_bc, id_article, id_unite, qte_commandee, prix_unitaire_ht, taux_tva,
                                                montant_ht)
                VALUES (?, ?, ?, ?, ?, 20, 100000) RETURNING id""", Integer.class, idBc, idArticle, idUnite,
                QTE_COMMANDEE, PU);
    }

    @AfterEach
    void nettoyer() {
        jdbc.update("""
                DELETE FROM avoir_fournisseur_ligne WHERE id_avoir IN (SELECT id FROM avoir_fournisseur WHERE id_tiers = ?)""", idTiers);
        jdbc.update("DELETE FROM avoir_fournisseur WHERE id_tiers = ?", idTiers);
        jdbc.update("DELETE FROM bon_retour_ligne WHERE id_article = ?", idArticle);
        jdbc.update("DELETE FROM bon_retour WHERE id_tiers = ?", idTiers);
        jdbc.update("DELETE FROM reclamation_fournisseur WHERE id_tiers = ?", idTiers);
        jdbc.update("DELETE FROM reception_ligne WHERE id_article = ?", idArticle);
        jdbc.update("DELETE FROM reception WHERE id_bc = ?", idBc);
        jdbc.update("DELETE FROM couche_stock_fifo WHERE id_article = ?", idArticle);
        jdbc.update("DELETE FROM mouvement_stock WHERE id_article = ?", idArticle);
        jdbc.update("DELETE FROM stock_solde WHERE id_article = ?", idArticle);
        jdbc.update("DELETE FROM valorisation_article_depot WHERE id_article = ?", idArticle);
        jdbc.update("DELETE FROM lot_serie WHERE id_article = ?", idArticle);
        jdbc.update("DELETE FROM bon_commande_ligne WHERE id_bc = ?", idBc);
        jdbc.update("DELETE FROM bon_commande WHERE id = ?", idBc);
        jdbc.update("DELETE FROM decision_arbitrage WHERE id_consultation IN (SELECT id FROM consultation WHERE reference = ?)", "CF-" + suffixe);
        jdbc.update("DELETE FROM proforma WHERE id_consultation IN (SELECT id FROM consultation WHERE reference = ?)", "CF-" + suffixe);
        jdbc.update("DELETE FROM consultation WHERE reference = ?", "CF-" + suffixe);
        jdbc.update("DELETE FROM tiers WHERE id = ?", idTiers);
        jdbc.update("DELETE FROM emplacement WHERE id_depot = ?", idDepot);
        jdbc.update("DELETE FROM depot WHERE id = ?", idDepot);
        jdbc.update("DELETE FROM site WHERE code = ?", "SITE-" + suffixe);
        jdbc.update("DELETE FROM entite_legale WHERE code = ?", "EL-" + suffixe);
        jdbc.update("DELETE FROM article WHERE id = ?", idArticle);
        jdbc.update("DELETE FROM famille_article WHERE code = ?", "FAM-" + suffixe);
        jdbc.update("DELETE FROM unite_mesure WHERE code = ?", "U-" + suffixe);
    }

    // ================================================================== Non-surplus (RG-REC-05)

    @Test
    void sansSurplusLAccepteNePeutDepasserLeCommandeMaisLeRefuseNeComptePas() {
        assertThrows(IllegalStateException.class, () -> creerReception("101", "0", false, null));

        // 105 reçus dont 5 refusés : seul l'accepté entre dans le cumul
        ReceptionFicheDto r = receptionService.valider(creerReception("100", "5", false, null).entete().id(), null, magasinier);
        assertEquals("VALIDEE", r.entete().etat());
        assertEquals(0, cumulAccepte().compareTo(QTE_COMMANDEE));
        assertEquals("RECU", etatBc());
        assertEquals(0, stock(idDispo).compareTo(new BigDecimal("100")));
        assertEquals(0, stock(idQuarantaine).compareTo(new BigDecimal("5")));
        assertEquals(0, montantEngage().compareTo(new BigDecimal("100000.00")), "Pas de surplus : engagement inchangé");
    }

    @Test
    void surplusAutoriseExigeUnMotif() {
        assertThrows(IllegalArgumentException.class, () -> creerReception("105", "0", true, null));
        assertThrows(IllegalArgumentException.class, () -> creerReception("105", "0", true, "  "));
    }

    @Test
    void surplusAutorisePlafonneADixPourcentEtRecalculeLEngagement() {
        assertThrows(IllegalStateException.class, () -> creerReception("110.0001", "0", true, "Lot indivisible"));

        receptionService.valider(creerReception("110", "0", true, "Lot indivisible").entete().id(), null, magasinier);
        assertEquals(0, cumulAccepte().compareTo(new BigDecimal("110")));
        assertEquals("RECU", etatBc());
        assertEquals(0, montantEngage().compareTo(new BigDecimal("110000.00")), "100 000 + 10 × 1 000");
        assertEquals(0, stock(idDispo).compareTo(new BigDecimal("110")));

        // Le BC est RECU : plus aucune réception possible
        assertThrows(IllegalStateException.class, () -> creerReception("1", "0", true, "Encore"));
    }

    @Test
    void cumulSurPlusieursReceptionsControleSousVerrouALaValidation() {
        receptionService.valider(creerReception("60", "0", false, null).entete().id(), null, magasinier);
        assertEquals("PARTIELLEMENT_RECU", etatBc());
        assertThrows(IllegalStateException.class, () -> creerReception("41", "0", false, null), "Reliquat 40");

        // Deux brouillons de 40 passent le contrôle anticipé (reliquat 40 chacun)…
        int r2 = creerReception("40", "0", false, null).entete().id();
        int r3 = creerReception("40", "0", false, null).entete().id();
        receptionService.valider(r2, null, magasinier);
        // … mais le second est refusé à la validation, sans aucun effet
        assertThrows(IllegalStateException.class, () -> receptionService.valider(r3, null, magasinier));

        assertEquals("BROUILLON", etatReception(r3));
        assertFalse(jdbc.queryForObject("SELECT stock_impacte FROM reception WHERE id = ?", Boolean.class, r3));
        assertEquals(0, cumulAccepte().compareTo(QTE_COMMANDEE));
        assertEquals(0, stock(idDispo).compareTo(QTE_COMMANDEE));
        assertEquals("RECU", etatBc());
    }

    // ================================================================== Concurrence

    @Test
    void validationsSimultaneesDUneMemeReceptionNImpactentLeStockQuUneFois() throws Exception {
        int id = creerReception("50", "0", false, null).entete().id();

        List<String> issues = enParallele(8, () -> receptionService.valider(id, null, magasinier).entete().etat());

        assertEquals(1, issues.stream().filter("VALIDEE"::equals).count(), issues.toString());
        assertEquals(7, issues.stream().filter(s -> s.startsWith("409")).count(), issues.toString());
        assertEquals(0, stock(idDispo).compareTo(new BigDecimal("50")));
        assertEquals(1, nbMouvements("RECEPTION"));
        assertEquals(0, cumulAccepte().compareTo(new BigDecimal("50")));
    }

    @Test
    void deuxReceptionsConcurrentesNeDepassentPasEnsembleLeCommande() throws Exception {
        int r1 = creerReception("60", "0", false, null).entete().id();
        int r2 = creerReception("60", "0", false, null).entete().id();
        List<Integer> ids = List.of(r1, r2);

        List<String> issues = enParallele(2, i -> receptionService.valider(ids.get(i), null, magasinier).entete().etat());

        assertEquals(1, issues.stream().filter("VALIDEE"::equals).count(), issues.toString());
        assertEquals(0, cumulAccepte().compareTo(new BigDecimal("60")), "Le verrou des lignes de BC sérialise les validations");
        assertEquals(0, stock(idDispo).compareTo(new BigDecimal("60")));
        assertEquals(1, nbMouvements("RECEPTION"));
    }

    @Test
    void revalidationEtVersionPerimeeRefusees() {
        ReceptionFicheDto r = creerReception("10", "0", false, null);
        int id = r.entete().id();
        int version = r.entete().version();
        receptionService.envoyerAuControle(id, version, magasinier);

        assertThrows(IllegalStateException.class, () -> receptionService.valider(id, version, controleur),
                "Version périmée (la fiche a changé depuis)");
        ReceptionFicheDto v = receptionService.valider(id, null, controleur);
        assertNotNull(v.entete().controleurQualite());
        assertThrows(IllegalStateException.class, () -> receptionService.valider(id, null, controleur));
        assertEquals(1, nbMouvements("RECEPTION"));
    }

    // ================================================================== Retour → avoir (C7)

    @Test
    void retourAvecAvoirSortDeQuarantaineCreeLAvoirSansToucherAuReliquat() {
        int idRec = receptionAvecRefus();
        int idLigne = ligneReception(idRec);
        ReclamationDto rcl = reclamationService.creer(
                new ReclamationRequest(idRec, idLigne, "DEFAUT", "10 pièces fissurées"), magasinier);
        assertEquals("OUVERTE", rcl.statut());
        assertTrue(rcl.reference().startsWith("RCL-"));

        BonRetourFicheDto br = retourService.creer(retour(idRec, rcl.id(), "AVOIR", idLigne, "6"), magasinier);
        assertTrue(br.entete().reference().startsWith("RET-"));
        BonRetourFicheDto v = retourService.valider(br.entete().id(), br.entete().version(), magasinier);

        assertEquals("AVOIR_RECU", v.entete().etat());
        assertNotNull(v.entete().referenceAvoir());
        Map<String, Object> av = jdbc.queryForMap(
                "SELECT type_avoir, etat, montant_ht, montant_tva, montant_ttc, id_tiers FROM avoir_fournisseur WHERE id = ?",
                v.entete().idAvoir());
        assertEquals("QUANTITE", av.get("type_avoir"));
        assertEquals("NON_IMPUTE", av.get("etat"));
        assertEquals(0, new BigDecimal("6000.00").compareTo((BigDecimal) av.get("montant_ht")));
        assertEquals(0, new BigDecimal("1200.00").compareTo((BigDecimal) av.get("montant_tva")));
        assertEquals(0, new BigDecimal("7200.00").compareTo((BigDecimal) av.get("montant_ttc")));
        assertEquals(idTiers, av.get("id_tiers"));
        Map<String, Object> avl = jdbc.queryForMap(
                "SELECT id_bc_ligne, qte FROM avoir_fournisseur_ligne WHERE id_avoir = ?", v.entete().idAvoir());
        assertEquals(idBcLigne, avl.get("id_bc_ligne"));
        assertEquals(0, new BigDecimal("6").compareTo((BigDecimal) avl.get("qte")));

        assertEquals(0, stock(idQuarantaine).compareTo(new BigDecimal("4")));
        assertEquals(0, stock(idDispo).compareTo(new BigDecimal("90")));
        assertEquals(0, cumulAccepte().compareTo(new BigDecimal("90")), "Le retour ne modifie pas le reliquat du BC");
        assertEquals(1, nbMouvements("RETOUR_FOURNISSEUR"));
        assertEquals("BON_RETOUR", jdbc.queryForObject(
                "SELECT type_origine FROM mouvement_stock WHERE id_article = ? AND type = 'RETOUR_FOURNISSEUR'",
                String.class, idArticle));
        assertEquals("EN_COURS", reclamationService.lire(rcl.id()).statut());

        // C7 idempotent : pas de second avoir
        assertEquals(v.entete().idAvoir(), avoirPort.creerDepuisRetour(br.entete().id(), idUser));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM avoir_fournisseur WHERE id_tiers = ?", Integer.class, idTiers));
    }

    @Test
    void onNeRetourneJamaisPlusQueLeRefuseEnQuarantaine() {
        int idRec = receptionAvecRefus();
        int idLigne = ligneReception(idRec);
        assertThrows(IllegalStateException.class,
                () -> retourService.creer(retour(idRec, null, "AVOIR", idLigne, "11"), magasinier));

        retourService.creer(retour(idRec, null, "AVOIR", idLigne, "6"), magasinier);
        assertThrows(IllegalStateException.class,
                () -> retourService.creer(retour(idRec, null, "REMPLACEMENT", idLigne, "5"), magasinier),
                "Un brouillon réserve déjà 6 des 10 refusés");
        retourService.creer(retour(idRec, null, "REMPLACEMENT", idLigne, "4"), magasinier);
    }

    @Test
    void validationsSimultaneesDUnRetourNeSortentLeStockEtNeCreentLAvoirQuUneFois() throws Exception {
        int idRec = receptionAvecRefus();
        int id = retourService.creer(retour(idRec, null, "AVOIR", ligneReception(idRec), "6"), magasinier).entete().id();

        List<String> issues = enParallele(6, () -> retourService.valider(id, null, magasinier).entete().etat());

        assertEquals(1, issues.stream().filter("AVOIR_RECU"::equals).count(), issues.toString());
        assertEquals(5, issues.stream().filter(s -> s.startsWith("409")).count(), issues.toString());
        assertEquals(0, stock(idQuarantaine).compareTo(new BigDecimal("4")));
        assertEquals(1, nbMouvements("RETOUR_FOURNISSEUR"));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM avoir_fournisseur WHERE id_tiers = ?", Integer.class, idTiers));
    }

    @Test
    void deuxRetoursConcurrentsNeVidentPasPlusQueLaQuarantaine() throws Exception {
        int idRec = receptionAvecRefus();
        int idLigne = ligneReception(idRec);
        int b1 = retourService.creer(retour(idRec, null, "AVOIR", idLigne, "6"), magasinier).entete().id();
        // Deux brouillons valides (6 + 4) ; on porte le second à 6 en base pour simuler deux saisies faites en même
        // temps : ensemble ils dépassent les 10 refusés, un seul peut sortir de la quarantaine.
        int b2 = retourService.creer(retour(idRec, null, "AVOIR", idLigne, "4"), magasinier).entete().id();
        jdbc.update("UPDATE bon_retour_ligne SET quantite = 6 WHERE id_bon_retour = ?", b2);
        List<Integer> ids = List.of(b1, b2);

        List<String> issues = enParallele(2, i -> retourService.valider(ids.get(i), null, magasinier).entete().etat());

        assertEquals(1, issues.stream().filter("AVOIR_RECU"::equals).count(), issues.toString());
        assertEquals(0, stock(idQuarantaine).compareTo(new BigDecimal("4")));
    }

    @Test
    void bonRetourSyncPortReserveAuxRetoursAvecAvoirEtIdempotent() {
        int idRec = receptionAvecRefus();
        int idLigne = ligneReception(idRec);
        int brouillonAvoir = retourService.creer(retour(idRec, null, "AVOIR", idLigne, "2"), magasinier).entete().id();
        assertThrows(IllegalStateException.class, () -> bonRetourSync.marquerAvoirRecu(brouillonAvoir), "Pas encore validé");

        int remplacement = retourService.creer(retour(idRec, null, "REMPLACEMENT", idLigne, "3"), magasinier).entete().id();
        retourService.valider(remplacement, null, magasinier);
        assertEquals("VALIDE", retourService.fiche(remplacement).entete().etat());
        assertThrows(IllegalStateException.class, () -> bonRetourSync.marquerAvoirRecu(remplacement));

        // Une fois validé avec suite AVOIR, le bon est AVOIR_RECU ; un appel P5 ultérieur ne change rien
        retourService.valider(brouillonAvoir, null, magasinier);
        assertEquals("AVOIR_RECU", retourService.fiche(brouillonAvoir).entete().etat());
        assertDoesNotThrow(() -> bonRetourSync.marquerAvoirRecu(brouillonAvoir), "Idempotent");
        assertEquals("AVOIR_RECU", retourService.fiche(brouillonAvoir).entete().etat());
    }

    @Test
    void retourEnRemplacementPuisReceptionDeRemplacement() {
        int idRec = receptionAvecRefus();
        int idBr = retourService.creer(retour(idRec, null, "REMPLACEMENT", ligneReception(idRec), "10"), magasinier).entete().id();
        retourService.valider(idBr, null, magasinier);
        assertEquals(0, stock(idQuarantaine).signum());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM avoir_fournisseur WHERE id_tiers = ?", Integer.class, idTiers));

        assertThrows(IllegalArgumentException.class, () -> retourService.marquerRemplace(idBr, idRec, magasinier));
        int remplacement = receptionService.valider(creerReception("10", "0", false, null).entete().id(), null, magasinier)
                .entete().id();
        BonRetourFicheDto f = retourService.marquerRemplace(idBr, remplacement, magasinier);
        assertEquals("REMPLACE", f.entete().etat());
        assertEquals(0, cumulAccepte().compareTo(QTE_COMMANDEE));
        assertEquals("RECU", etatBc());
    }

    @Test
    void reclamationSeulementSurReceptionValideeEtStatutSansRetourArriere() {
        int brouillon = creerReception("5", "0", false, null).entete().id();
        assertThrows(IllegalStateException.class, () -> reclamationService.creer(
                new ReclamationRequest(brouillon, null, "MANQUANT", "Colis manquant"), magasinier));
        assertThrows(IllegalArgumentException.class, () -> reclamationService.creer(
                new ReclamationRequest(brouillon, null, "INCONNU", "x"), magasinier));

        int idRec = receptionAvecRefus();
        ReclamationDto r = reclamationService.creer(new ReclamationRequest(idRec, null, "MAUVAISE_QUALITE", "Finition"), magasinier);
        assertEquals("CLOTUREE", reclamationService.changerStatut(r.id(), "CLOTUREE", "Réglé", magasinier).statut());
        assertThrows(IllegalStateException.class, () -> reclamationService.changerStatut(r.id(), "EN_COURS", null, magasinier));
        assertThrows(IllegalStateException.class, () -> retourService.creer(
                retour(idRec, r.id(), "AVOIR", ligneReception(idRec), "1"), magasinier), "Réclamation clôturée");
        assertEquals(1, reclamationService.lister(null, null, idTiers, null, null, 0, 20).totalElements());
    }

    // ================================================================== Fixtures

    private ReceptionFicheDto creerReception(String acceptee, String refusee, boolean surplus, String motif) {
        BigDecimal acc = new BigDecimal(acceptee);
        BigDecimal ref = new BigDecimal(refusee);
        return receptionService.creer(new ReceptionRequest(idBc, null, "BL-" + UUID.randomUUID().toString().substring(0, 6),
                null, surplus, motif, List.of(new ReceptionService.LigneRequest(idBcLigne, acc.add(ref), acc.add(ref),
                        acc, ref, null, null, null, ref.signum() > 0 ? "Pièces fissurées" : null))), magasinier);
    }

    /** Réception validée : 100 reçus, 90 acceptés en DISPONIBLE, 10 refusés en QUARANTAINE. */
    private int receptionAvecRefus() {
        return receptionService.valider(creerReception("90", "10", false, null).entete().id(), null, magasinier).entete().id();
    }

    /** Sans réclamation précisée, rattache le retour à la réclamation ouverte de la réception (créée au besoin). */
    private BonRetourRequest retour(int idRec, Integer idReclamation, String suite, int idLigne, String qte) {
        if (idReclamation == null) idReclamation = reclamationOuverte(idRec, idLigne);
        return new BonRetourRequest(idRec, idReclamation, suite, "Retour pièces défectueuses", null,
                List.of(new BonRetourService.LigneRequest(idLigne, new BigDecimal(qte))));
    }

    private int reclamationOuverte(int idRec, int idLigne) {
        List<Integer> ids = jdbc.queryForList(
                "SELECT id FROM reclamation_fournisseur WHERE id_reception = ? AND statut <> 'CLOTUREE' ORDER BY id", Integer.class, idRec);
        if (!ids.isEmpty()) return ids.get(0);
        return reclamationService.creer(new ReclamationRequest(idRec, idLigne, "DEFAUT", "Pièces défectueuses"), magasinier).id();
    }

    private int ligneReception(int idRec) {
        return jdbc.queryForObject("SELECT id FROM reception_ligne WHERE id_reception = ?", Integer.class, idRec);
    }

    /** Lance la même action sur n threads au même instant ; renvoie le résultat ou « 409 … » / « ERR … ». */
    private List<String> enParallele(int n, Callable<String> action) throws Exception {
        return enParallele(n, i -> action.call());
    }

    private interface Action { String executer(int indice) throws Exception; }

    private List<String> enParallele(int n, Action action) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(n);
        CountDownLatch depart = new CountDownLatch(1);
        try {
            List<Future<String>> futures = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                int indice = i;
                futures.add(pool.submit(() -> {
                    depart.await();
                    try {
                        return action.executer(indice);
                    } catch (IllegalStateException | org.springframework.dao.ConcurrencyFailureException e) {
                        return "409 " + e.getMessage();
                    }
                }));
            }
            depart.countDown();
            List<String> res = new ArrayList<>();
            for (Future<String> f : futures) {
                try {
                    res.add(f.get(60, TimeUnit.SECONDS));
                } catch (ExecutionException e) {
                    res.add("ERR " + e.getCause());
                }
            }
            return res;
        } finally {
            pool.shutdownNow();
        }
    }

    private SessionUser session(String role) {
        SessionUser su = new SessionUser();
        su.setId(idUser);
        su.setLogin("admin");
        su.setRoles(List.of(role));
        return su;
    }

    private BigDecimal stock(int idEmplacement) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(quantite), 0) FROM stock_solde WHERE id_article = ? AND id_emplacement = ?",
                BigDecimal.class, idArticle, idEmplacement);
    }

    private BigDecimal cumulAccepte() {
        return jdbc.queryForObject("SELECT qte_acceptee_cumulee FROM bon_commande_ligne WHERE id = ?", BigDecimal.class, idBcLigne);
    }

    private BigDecimal montantEngage() {
        return jdbc.queryForObject("SELECT montant_engage_ht FROM bon_commande WHERE id = ?", BigDecimal.class, idBc);
    }

    private String etatBc() {
        return jdbc.queryForObject("SELECT etat FROM bon_commande WHERE id = ?", String.class, idBc);
    }

    private String etatReception(int id) {
        return jdbc.queryForObject("SELECT etat FROM reception WHERE id = ?", String.class, id);
    }

    private int nbMouvements(String type) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM mouvement_stock WHERE id_article = ? AND type = ?",
                Integer.class, idArticle, type);
    }

    private int emplacement(String code, String type) {
        return jdbc.queryForObject("INSERT INTO emplacement (id_depot, code, libelle, type) VALUES (?, ?, ?, ?) RETURNING id",
                Integer.class, idDepot, code, code, type);
    }

    private int inserer(String sql, String code) {
        return jdbc.queryForObject(sql, Integer.class, code);
    }
}
