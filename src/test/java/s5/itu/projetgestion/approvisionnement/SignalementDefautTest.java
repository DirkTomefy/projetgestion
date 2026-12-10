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
import s5.itu.projetgestion.dto.approvisionnement.demande.DemandeAchatFicheDto;
import s5.itu.projetgestion.dto.approvisionnement.demande.DemandeAchatRequest;
import s5.itu.projetgestion.dto.auth.SessionUser;
import s5.itu.projetgestion.err.AccesRefuseException;
import s5.itu.projetgestion.repository.auth.UserRepository;
import s5.itu.projetgestion.service.approvisionnement.demande.DemandeAchatService;
import s5.itu.projetgestion.service.approvisionnement.port.StockService;
import s5.itu.projetgestion.service.approvisionnement.reception.ReceptionService;
import s5.itu.projetgestion.service.approvisionnement.retour.BonRetourService;
import s5.itu.projetgestion.service.approvisionnement.retour.SignalementDefautService;
import s5.itu.projetgestion.service.approvisionnement.retour.SignalementDefautService.*;

/**
 * Défaut découvert par le demandeur après avoir été servi : signalement, classement ou réintégration en quarantaine
 * (besoin rouvert), puis réclamation et retour fournisseur quand l'origine est une réception. Tests annulés en fin d'exécution.
 */
@SpringBootTest
@Transactional
class SignalementDefautTest {

    private static final int UNITE_DEV = 6; // DEP-DEV

    @Autowired private DemandeAchatService daService;
    @Autowired private SignalementDefautService signalements;
    @Autowired private ReceptionService receptions;
    @Autowired private BonRetourService retours;
    @Autowired private StockService stock;
    @Autowired private UserRepository userRepo;
    @Autowired private JdbcTemplate jdbc;

    private String suffixe;
    private int idArticle;
    private int idUnite;
    private int idDepot;
    private int idDispo;
    private int idQuar;
    private SessionUser demandeur;
    private SessionUser acheteur;
    private SessionUser magasinier;

    @BeforeEach
    void init() {
        suffixe = UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        int idFamille = jdbc.queryForObject("INSERT INTO famille_article (code, libelle) VALUES (?, 'F') RETURNING id", Integer.class, "FAM-" + suffixe);
        idUnite = jdbc.queryForObject("INSERT INTO unite_mesure (code, libelle) VALUES (?, 'pièce') RETURNING id", Integer.class, "U-" + suffixe);
        idArticle = jdbc.queryForObject("""
                INSERT INTO article (sku, libelle, id_famille, categorie, id_unite_base)
                VALUES (?, 'Souris test', ?, 'FOURNITURE', ?) RETURNING id""", Integer.class, "SKU-" + suffixe, idFamille, idUnite);
        int idEntite = jdbc.queryForObject("INSERT INTO entite_legale (code, libelle) VALUES (?, 'EL') RETURNING id", Integer.class, "EL-" + suffixe);
        int idSite = jdbc.queryForObject("INSERT INTO site (id_entite_legale, code, libelle) VALUES (?, ?, 'Site') RETURNING id",
                Integer.class, idEntite, "ST-" + suffixe);
        idDepot = jdbc.queryForObject("INSERT INTO depot (id_site, code, libelle) VALUES (?, ?, 'Dépôt') RETURNING id",
                Integer.class, idSite, "DP-" + suffixe);
        idDispo = jdbc.queryForObject("INSERT INTO emplacement (id_depot, code, libelle, type) VALUES (?, 'DISP', 'D', 'DISPONIBLE') RETURNING id",
                Integer.class, idDepot);
        idQuar = jdbc.queryForObject("INSERT INTO emplacement (id_depot, code, libelle, type) VALUES (?, 'QUAR', 'Q', 'QUARANTAINE') RETURNING id",
                Integer.class, idDepot);
        demandeur = su("manager.dev");
        acheteur = su("dev.senior", Acces.ACHETEUR);
        magasinier = su("admin", Acces.MAGASINIER);
    }

    @Test
    void defautReintegreSansReceptionRouvreLeBesoinEtRemetEnQuarantaine() {
        stock.enregistrerEntree(new StockService.EntreeStockCmd("ENTREE_INITIALE", idArticle, idDispo, null, new BigDecimal("10"),
                new BigDecimal("5000"), "STOCK_INITIAL", idArticle, "Stock initial", magasinier.getId()));
        int[] da = daServie(4);
        daService.confirmerReceptionInterne(da[0], demandeur);
        assertEquals("CLOTUREE", daService.fiche(da[0], demandeur).etat());

        // Seul le demandeur signale, et pas plus que ce qui lui a été remis
        assertThrows(AccesRefuseException.class, () -> signalements.signaler(da[0], da[1], req("1"), null, su("dsi")));
        assertThrows(IllegalArgumentException.class, () -> signalements.signaler(da[0], da[1], req("5"), null, demandeur));
        SignalementDto sd = signalements.signaler(da[0], da[1], req("1"), null, demandeur);
        assertEquals("SIGNALE", sd.statut());
        assertTrue(sd.reference().startsWith("SD-"));
        assertThrows(IllegalArgumentException.class, () -> signalements.signaler(da[0], da[1], req("4"), null, demandeur),
                "3 au plus restent signalables");
        assertEquals(1, signalements.parDemande(da[0], demandeur).size());

        // Traitement réservé au service Appro ; une réclamation exige une réception d'origine
        assertThrows(AccesRefuseException.class,
                () -> signalements.reintegrer(sd.id(), new ReintegrationRequest(null, false, null), demandeur));
        assertThrows(IllegalArgumentException.class,
                () -> signalements.reintegrer(sd.id(), new ReintegrationRequest(null, true, null), magasinier));

        BigDecimal quarAvant = stock.getStockNetDisponible(idArticle, idDepot).quarantaine();
        SignalementDto r = signalements.reintegrer(sd.id(), new ReintegrationRequest(null, false, "Rapportée au magasin"), magasinier);
        assertEquals("REINTEGRE", r.statut());
        assertEquals(0, BigDecimal.ONE.compareTo(stock.getStockNetDisponible(idArticle, idDepot).quarantaine().subtract(quarAvant)));
        assertEquals("RETOUR_INTERNE", jdbc.queryForObject(
                "SELECT type FROM mouvement_stock WHERE type_origine = 'SIGNALEMENT_DEFAUT' AND id_origine = ?", String.class, sd.id()));

        // Besoin rouvert : 3 servis sur 4, ligne à traiter, la DA attend à nouveau un service et une confirmation
        DemandeAchatFicheDto apres = daService.fiche(da[0], demandeur);
        assertEquals(0, new BigDecimal("3").compareTo(apres.lignes().get(0).qteServieStock()));
        assertEquals("A_TRAITER", apres.lignes().get(0).etat());
        assertEquals("A_TRAITER_ACHAT", apres.etat());
        assertNull(apres.dateReceptionInterne());

        assertThrows(IllegalStateException.class,
                () -> signalements.reintegrer(sd.id(), new ReintegrationRequest(null, false, null), magasinier), "Déjà traité");
    }

    @Test
    void defautClasseSansSuiteNeTouchePasAuStock() {
        stock.enregistrerEntree(new StockService.EntreeStockCmd("ENTREE_INITIALE", idArticle, idDispo, null, new BigDecimal("5"),
                new BigDecimal("5000"), "STOCK_INITIAL", idArticle, "Stock initial", magasinier.getId()));
        int[] da = daServie(2);
        SignalementDto sd = signalements.signaler(da[0], da[1], req("2"), null, demandeur);

        assertThrows(IllegalArgumentException.class, () -> signalements.classer(sd.id(), new ClassementRequest(" "), acheteur));
        SignalementDto c = signalements.classer(sd.id(), new ClassementRequest("Mauvaise utilisation"), acheteur);
        assertEquals("CLASSE", c.statut());
        assertEquals("Mauvaise utilisation", c.commentaireTraitement());
        assertEquals(0, new BigDecimal("2").compareTo(daService.fiche(da[0], demandeur).lignes().get(0).qteServieStock()));
        assertEquals(0, jdbc.queryForObject(
                "SELECT COUNT(*) FROM mouvement_stock WHERE type_origine = 'SIGNALEMENT_DEFAUT' AND id_origine = ?",
                Integer.class, sd.id()));
        assertEquals(1, signalements.lister("CLASSE", "SKU-" + suffixe, 0, 20).totalElements());
    }

    @Test
    void defautRattacheALaReceptionOuvreUneReclamationEtPermetLeRetour() {
        // Article acheté pour la DA : BC lié à la ligne, réception de 5 acceptés
        DemandeAchatFicheDto validee = daValidee(2);
        int idLigne = validee.lignes().get(0).id();
        int[] bc = bcEnvoyeLieA(idLigne, 5);
        var rec = receptions.creer(new ReceptionService.ReceptionRequest(bc[0], null, "BL-" + suffixe, null, false, null,
                List.of(new ReceptionService.LigneRequest(bc[1], bd("5"), bd("5"), bd("5"), bd("0"), null, null, null, null))), magasinier);
        int idRec = receptions.valider(rec.entete().id(), null, magasinier).entete().id();
        int idRl = receptions.fiche(idRec).lignes().get(0).id();
        daService.servirLigneSurStock(validee.id(), idLigne,
                new DemandeAchatService.ServirStockRequest(idDispo, bd("2"), true, "Remise"), acheteur);

        SignalementDto sd = signalements.signaler(validee.id(), idLigne, req("1"), null, demandeur);
        List<OrigineCandidateDto> origines = signalements.originesPossibles(sd.id());
        assertEquals(idRl, origines.get(0).idReceptionLigne());
        assertTrue(origines.get(0).lieeALaDemande());

        assertFalse(receptions.fiche(idRec, magasinier).actions().peutRetourner(), "Rien en quarantaine avant réintégration");
        SignalementDto r = signalements.reintegrer(sd.id(), new ReintegrationRequest(idRl, true, null), magasinier);
        assertEquals(idRec, r.idReception());
        assertTrue(r.commentaireTraitement().contains("Réclamation"));
        assertEquals(0, BigDecimal.ONE.compareTo(jdbc.queryForObject(
                "SELECT qte_reintegree FROM reception_ligne WHERE id = ?", BigDecimal.class, idRl)));

        // L'article réintégré est retournable (réclamation ouverte automatiquement), mais pas requalifiable
        assertTrue(receptions.fiche(idRec, magasinier).actions().peutRetourner());
        Integer idReclamation = jdbc.queryForObject(
                "SELECT id FROM reclamation_fournisseur WHERE id_reception = ? AND type = 'DEFAUT'", Integer.class, idRec);
        assertThrows(IllegalStateException.class, () -> receptions.requalifier(idRl,
                new ReceptionService.RequalificationRequest(bd("1"), "Finalement bon"), su("admin", Acces.RESPONSABLE_APPRO)));
        var br = retours.creer(new BonRetourService.BonRetourRequest(idRec, idReclamation, "AVOIR", "Défaut demandeur", null,
                List.of(new BonRetourService.LigneRequest(idRl, bd("1")))), magasinier);
        retours.valider(br.entete().id(), br.entete().version(), magasinier);
        assertEquals(0, BigDecimal.ZERO.compareTo(stock.getStockNetDisponible(idArticle, idDepot).quarantaine()));
    }

    // ------------------------------------------------------------------ Fixtures

    /** DA de {@code qte} unités validée N+1 puis servie intégralement sur stock : {id DA, id ligne}. */
    private int[] daServie(int qte) {
        DemandeAchatFicheDto validee = daValidee(qte);
        int idLigne = validee.lignes().get(0).id();
        daService.servirLigneSurStock(validee.id(), idLigne,
                new DemandeAchatService.ServirStockRequest(idDispo, bd(String.valueOf(qte)), true, "Remise"), acheteur);
        return new int[]{validee.id(), idLigne};
    }

    private DemandeAchatFicheDto daValidee(int qte) {
        DemandeAchatRequest req = new DemandeAchatRequest("HORS_MATIERE_PREMIERE", UNITE_DEV, idDepot, LocalDate.now().plusDays(10),
                "Besoin poste", List.of(new DemandeAchatRequest.LigneRequest(idArticle, null, bd(String.valueOf(qte)), null, null)));
        DemandeAchatFicheDto brouillon = daService.creerBrouillon(req, demandeur);
        daService.soumettre(brouillon.id(), demandeur);
        return daService.validerN1(brouillon.id(), "OK", su("dsi"));
    }

    /** BC ENVOYE d'une ligne liée à la ligne de DA : {id BC, id ligne BC}. */
    private int[] bcEnvoyeLieA(int idDaLigne, int qte) {
        int idUser = magasinier.getId();
        int idTiers = jdbc.queryForObject("INSERT INTO tiers (code, type, raison_sociale) VALUES (?, 'FOURNISSEUR', 'Frs SD') RETURNING id",
                Integer.class, "FRS-" + suffixe);
        int cf = jdbc.queryForObject("""
                INSERT INTO consultation (reference, objet, id_unite_imputation, exercice, nature_budget, id_acheteur, mode,
                                          w_prix, w_delai, w_paiement, w_qualite, derogation, motif_derogation,
                                          justification_derogation, etat)
                VALUES (?, 'CF SD', ?, 2026, 'APPROVISIONNEMENT', ?, 'GLOBAL', 40, 30, 15, 15, true, 'FOURNISSEUR_UNIQUE', 'T', 'ARBITREE')
                RETURNING id""", Integer.class, "CF-" + suffixe, UNITE_DEV, idUser);
        int pf = jdbc.queryForObject("""
                INSERT INTO proforma (id_consultation, id_tiers, ref_devis, date_devis, delai_livraison, delai_paiement,
                                      note_qualite, montant_total_ht, montant_total_ttc)
                VALUES (?, ?, 'DEV', CURRENT_DATE, 5, 30, 12, 5000, 6000) RETURNING id""", Integer.class, cf, idTiers);
        int dec = jdbc.queryForObject("""
                INSERT INTO decision_arbitrage (id_consultation, id_proforma, choix, derogation_approuvee, motif, montant_ht, id_user)
                VALUES (?, ?, 'RECOMMANDE', true, 'T', 5000, ?) RETURNING id""", Integer.class, cf, pf, idUser);
        int idBc = jdbc.queryForObject("""
                INSERT INTO bon_commande (reference, id_tiers, id_decision, id_consultation, id_depot, id_unite_imputation,
                                          exercice, montant_ht, montant_tva, montant_ttc, montant_engage_ht, id_acheteur, etat)
                VALUES (?, ?, ?, ?, ?, ?, 2026, 5000, 1000, 6000, 5000, ?, 'ENVOYE') RETURNING id""",
                Integer.class, "BC-" + suffixe, idTiers, dec, cf, idDepot, UNITE_DEV, idUser);
        int idBcl = jdbc.queryForObject("""
                INSERT INTO bon_commande_ligne (id_bc, id_da_ligne, id_article, id_unite, qte_commandee, prix_unitaire_ht,
                                                taux_tva, montant_ht)
                VALUES (?, ?, ?, ?, ?, 1000, 20, 5000) RETURNING id""", Integer.class, idBc, idDaLigne, idArticle, idUnite, qte);
        return new int[]{idBc, idBcl};
    }

    private static SignalementRequest req(String qte) {
        return new SignalementRequest(new BigDecimal(qte), "Ne fonctionne pas");
    }

    private static BigDecimal bd(String v) {
        return new BigDecimal(v);
    }

    private SessionUser su(String login, String... roles) {
        SessionUser s = SessionUser.from(userRepo.findByLogin(login).orElseThrow());
        if (roles.length > 0) s.setRoles(List.of(roles));
        return s;
    }
}
