package s5.itu.projetgestion.approvisionnement;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import s5.itu.projetgestion.config.Acces;
import s5.itu.projetgestion.dto.auth.SessionUser;
import s5.itu.projetgestion.err.AccesRefuseException;
import s5.itu.projetgestion.service.approvisionnement.reception.ReceptionService;
import s5.itu.projetgestion.service.approvisionnement.reception.ReceptionService.LigneRequest;
import s5.itu.projetgestion.service.approvisionnement.reception.ReceptionService.ReceptionFicheDto;
import s5.itu.projetgestion.service.approvisionnement.reception.ReceptionService.ReceptionRequest;

/**
 * Réception par type d'article : un service se constate (« service fait ») sans BL obligatoire, sans stock, sans lot,
 * sans contrôle qualité ni quarantaine ; un produit garde le circuit de livraison (BL obligatoire).
 */
@SpringBootTest(properties = "app.upload.dir=target/test-uploads")
@Transactional
class ReceptionParTypeTest {

    @Autowired private ReceptionService receptions;
    @Autowired private JdbcTemplate jdbc;

    private SessionUser magasinier;
    private SessionUser demandeur;
    private SessionUser autreEmploye;
    private int idBc;
    private int ligneService;
    private int ligneProduit;
    private int idService;
    private int idDa;

    private SessionUser employe(String login) {
        Integer id = jdbc.queryForObject("""
                INSERT INTO "user" (login, mot_de_passe, statut, nom_complet) VALUES (?, 'x', 'ACTIF', ?) RETURNING id""",
                Integer.class, login, "Employé " + login);
        SessionUser su = new SessionUser();
        su.setId(id);
        su.setLogin(login);
        su.setRoles(List.of(Acces.EMPLOYE));
        return su;
    }

    @BeforeEach
    void preparer() {
        String suffixe = UUID.randomUUID().toString().substring(0, 8);
        Integer idUser = jdbc.queryForObject("""
                INSERT INTO "user" (login, mot_de_passe, statut, nom_complet) VALUES (?, 'x', 'ACTIF', 'Magasinier test')
                RETURNING id""", Integer.class, "mag." + suffixe);
        magasinier = new SessionUser();
        magasinier.setId(idUser);
        magasinier.setLogin("mag." + suffixe);
        magasinier.setRoles(List.of(Acces.MAGASINIER));

        // BC de reprise du seed (ENVOYE) : sa ligne de fil de cuivre (produit) + une ligne de maintenance (service)
        idBc = jdbc.queryForObject("SELECT id FROM bon_commande WHERE reference = 'BC-REPRISE-2026'", Integer.class);
        ligneProduit = jdbc.queryForObject("SELECT id FROM bon_commande_ligne WHERE id_bc = ? ORDER BY id LIMIT 1",
                Integer.class, idBc);
        idService = jdbc.queryForObject("SELECT id FROM article WHERE sku = 'SRV-MAINT-01'", Integer.class);
        demandeur = employe("dem." + suffixe);
        autreEmploye = employe("autre." + suffixe);
        // La ligne de service vient d'une DA dont « demandeur » est l'auteur
        Integer idDa = jdbc.queryForObject("""
                INSERT INTO demande_achat (reference, nature, id_unite_emettrice, id_unite_imputation, id_demandeur,
                                           id_depot_cible, date_souhaitee, justification, etat)
                SELECT ?, 'HORS_MATIERE_PREMIERE', id_unite_emettrice, id_unite_imputation, ?, id_depot_cible,
                       date_souhaitee, 'Maintenance des machines', 'COMMANDEE'
                FROM demande_achat WHERE reference = 'DA-REPRISE-2026' RETURNING id""", Integer.class,
                "DA-TEST-" + suffixe, demandeur.getId());
        Integer idDal = jdbc.queryForObject("""
                INSERT INTO demande_achat_ligne (id_da, id_article, id_unite, qte_demandee, qte_base_demandee,
                                                 qte_a_acheter, prix_indicatif, etat)
                SELECT ?, a.id, a.id_unite_base, 4, 4, 4, 100000, 'COMMANDEE' FROM article a WHERE a.id = ? RETURNING id""",
                Integer.class, idDa, idService);
        this.idDa = idDa;
        ligneService = jdbc.queryForObject("""
                INSERT INTO bon_commande_ligne (id_bc, id_da_ligne, id_article, id_unite, qte_commandee, prix_unitaire_ht,
                                                taux_tva, montant_ht)
                SELECT ?, ?, a.id, a.id_unite_base, 4, 100000, 20, 400000 FROM article a WHERE a.id = ? RETURNING id""",
                Integer.class, idBc, idDal, idService);
    }

    private static LigneRequest ligne(int idBcLigne, int recue, int refusee, String motif) {
        BigDecimal r = BigDecimal.valueOf(recue);
        BigDecimal ref = BigDecimal.valueOf(refusee);
        return new LigneRequest(idBcLigne, r, r, r.subtract(ref), ref, "LOT-X", LocalDate.of(2030, 1, 1), null, motif);
    }

    private ReceptionFicheDto creer(String numBl, LigneRequest... lignes) {
        return creerPar(magasinier, numBl, lignes);
    }

    private ReceptionFicheDto creerPar(SessionUser su, String numBl, LigneRequest... lignes) {
        return receptions.creer(new ReceptionRequest(idBc, null, numBl, null, false, null, List.of(lignes)), su);
    }

    private BigDecimal stockService() {
        return jdbc.queryForObject("SELECT COALESCE(SUM(quantite), 0) FROM stock_solde WHERE id_article = ?",
                BigDecimal.class, idService);
    }

    @Test
    void serviceFaitSansBlNiStockNiLot() {
        ReceptionFicheDto f = creer("  ", ligne(ligneService, 3, 0, null));
        assertEquals(ReceptionService.REF_SERVICE_FAIT, f.entete().numBl(), "référence par défaut d'un service fait");
        assertNull(f.lignes().get(0).numeroLot(), "pas de lot sur un service");
        assertEquals("SERVICE", f.lignes().get(0).typeArticle());

        receptions.valider(f.entete().id(), f.entete().version(), magasinier);

        assertEquals(0, BigDecimal.ZERO.compareTo(stockService()), "un service n'entre jamais en stock");
        assertEquals(0, new BigDecimal("3").compareTo(jdbc.queryForObject(
                "SELECT qte_acceptee_cumulee FROM bon_commande_ligne WHERE id = ?", BigDecimal.class, ligneService)));
        assertEquals("PARTIELLEMENT_RECU", jdbc.queryForObject("SELECT etat FROM bon_commande WHERE id = ?", String.class, idBc));
    }

    @Test
    void referenceDuPvConserveeSiSaisie() {
        assertEquals("PV-2026-12", creer("PV-2026-12", ligne(ligneService, 1, 0, null)).entete().numBl());
    }

    @Test
    void blToujoursObligatoireDesQuUnBienEstLivre() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> creer("", ligne(ligneService, 1, 0, null), ligne(ligneProduit, 10, 0, null)));
        assertTrue(e.getMessage().contains("bon de livraison"));
        assertThrows(IllegalArgumentException.class, () -> creer(null, ligne(ligneProduit, 10, 0, null)));
    }

    @Test
    void serviceNonConformeResteARealiserSansQuarantaine() {
        assertThrows(IllegalArgumentException.class, () -> creer("", ligne(ligneService, 4, 1, null)),
                "le motif de non-conformité reste obligatoire");
        ReceptionFicheDto f = creer("", ligne(ligneService, 4, 1, "Intervention incomplète"));
        f = receptions.valider(f.entete().id(), f.entete().version(), magasinier);

        assertEquals(0, BigDecimal.ZERO.compareTo(stockService()), "le refusé ne part pas en quarantaine");
        assertEquals(0, new BigDecimal("3").compareTo(jdbc.queryForObject(
                "SELECT qte_acceptee_cumulee FROM bon_commande_ligne WHERE id = ?", BigDecimal.class, ligneService)),
                "la partie non conforme reste à réaliser");
        var actions = receptions.fiche(f.entete().id(), magasinier).actions();
        assertFalse(actions.peutRetourner(), "pas de retour fournisseur pour un service");
        Integer idLigne = f.lignes().get(0).id();
        SessionUser resp = new SessionUser();
        resp.setId(magasinier.getId());
        resp.setRoles(List.of(Acces.RESPONSABLE_APPRO));
        assertFalse(receptions.fiche(f.entete().id(), resp).actions().peutRequalifier());
        assertThrows(IllegalStateException.class, () -> receptions.requalifier(idLigne,
                new ReceptionService.RequalificationRequest(BigDecimal.ONE, "Finalement conforme"), resp));
    }

    @Test
    void pasDeControleQualitePourUnServiceSeul() {
        ReceptionFicheDto f = creer("", ligne(ligneService, 1, 0, null));
        assertFalse(receptions.fiche(f.entete().id(), magasinier).actions().peutEnvoyerAuControle());
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> receptions.envoyerAuControle(f.entete().id(), f.entete().version(), magasinier));
        assertTrue(e.getMessage().contains("service fait"));
    }

    @Test
    void receptionMixteGardeLeCircuitProduit() {
        ReceptionFicheDto f = creer("BL-77", ligne(ligneService, 1, 0, null), ligne(ligneProduit, 10, 0, null));
        ReceptionFicheDto cq = receptions.envoyerAuControle(f.entete().id(), f.entete().version(), magasinier);
        assertEquals("CONTROLE_QUALITE", cq.entete().etat(), "le CQ reste possible dès qu'un bien est livré");
        var produit = cq.lignes().stream().filter(l -> l.idBcLigne() == ligneProduit).findFirst().orElseThrow();
        assertEquals("PRODUIT", produit.typeArticle());
    }

    // ------------------------------------------------------------------ Service fait attesté par le demandeur

    @Test
    void leDemandeurAtteste_leServiceFaitDeSaDemande() {
        var aFaire = receptions.servicesAAttester(idDa, demandeur);
        assertEquals(1, aFaire.size());
        assertEquals(idBc, aFaire.get(0).idBc());
        var prep = receptions.preparationDemandeur(idBc, demandeur);
        assertEquals(List.of(ligneService), prep.lignes().stream().map(l -> l.idBcLigne()).toList(),
                "le demandeur ne voit que ses services, pas le fil de cuivre");

        ReceptionFicheDto f = creerPar(demandeur, "", ligne(ligneService, 4, 0, null));
        assertTrue(receptions.ficheDemandeur(f.entete().id(), demandeur).actions().peutValider());
        assertEquals(f.entete().id(), receptions.servicesAAttester(idDa, demandeur).get(0).idReceptionOuverte(),
                "le brouillon en cours est retrouvé depuis la DA");
        receptions.valider(f.entete().id(), f.entete().version(), demandeur);

        assertEquals("VALIDEE", jdbc.queryForObject("SELECT etat FROM reception WHERE id = ?", String.class, f.entete().id()));
        assertTrue(receptions.servicesAAttester(idDa, demandeur).isEmpty(), "plus rien à constater");
    }

    @Test
    void unAutreEmployeNePeutRienFaire() {
        assertThrows(AccesRefuseException.class, () -> creerPar(autreEmploye, "", ligne(ligneService, 1, 0, null)));
        assertThrows(AccesRefuseException.class, () -> receptions.creer(new ReceptionRequest(idBc, null, "", null, false, null,
                List.of()), autreEmploye), "403 avant toute validation de contenu");
        assertThrows(AccesRefuseException.class, () -> receptions.preparationDemandeur(idBc, autreEmploye));
        assertTrue(receptions.servicesAAttester(null, autreEmploye).isEmpty());
        ReceptionFicheDto f = creerPar(demandeur, "", ligne(ligneService, 1, 0, null));
        assertThrows(AccesRefuseException.class, () -> receptions.ficheDemandeur(f.entete().id(), autreEmploye));
        assertThrows(AccesRefuseException.class,
                () -> receptions.valider(f.entete().id(), f.entete().version(), autreEmploye));
    }

    @Test
    void leDemandeurNeReceptionnePasLesBiens() {
        assertThrows(AccesRefuseException.class,
                () -> creerPar(demandeur, "BL-1", ligne(ligneService, 1, 0, null), ligne(ligneProduit, 10, 0, null)));
        assertThrows(AccesRefuseException.class, () -> creerPar(demandeur, "BL-1", ligne(ligneProduit, 10, 0, null)));
        assertThrows(AccesRefuseException.class, () -> receptions.creer(new ReceptionRequest(idBc, null, "", null, true,
                "Une heure de plus", List.of(ligne(ligneService, 1, 0, null))), demandeur), "pas de surplus par le demandeur");
    }

    @Test
    void leDemandeurNeValidePasUneReceptionSaisieParLeMagasinier() {
        ReceptionFicheDto f = creer("", ligne(ligneService, 1, 0, null));
        assertThrows(AccesRefuseException.class,
                () -> receptions.valider(f.entete().id(), f.entete().version(), demandeur));
    }
}
