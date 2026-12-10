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
import s5.itu.projetgestion.dto.approvisionnement.demande.DemandeAchatFicheDto;
import s5.itu.projetgestion.dto.approvisionnement.demande.DemandeAchatRequest;
import s5.itu.projetgestion.dto.auth.SessionUser;
import s5.itu.projetgestion.err.AccesRefuseException;
import s5.itu.projetgestion.model.approvisionnement.referentiel.Tiers;
import s5.itu.projetgestion.repository.auth.UserRepository;
import s5.itu.projetgestion.service.approvisionnement.commande.CommandeLectureService;
import s5.itu.projetgestion.service.approvisionnement.commande.CommandeWorkflowService;
import s5.itu.projetgestion.service.approvisionnement.consultation.ArbitrageConsultationService;
import s5.itu.projetgestion.service.approvisionnement.consultation.ArbitrageConsultationService.ArbitrageRequest;
import s5.itu.projetgestion.service.approvisionnement.consultation.ArbitrageConsultationService.AvisFinanceRequest;
import s5.itu.projetgestion.service.approvisionnement.consultation.ArbitrageConsultationService.DerogationRequest;
import s5.itu.projetgestion.service.approvisionnement.consultation.ConsultationService;
import s5.itu.projetgestion.service.approvisionnement.demande.DemandeAchatService;
import s5.itu.projetgestion.service.approvisionnement.port.EngagementAchatPort;
import s5.itu.projetgestion.service.approvisionnement.port.StockService;
import s5.itu.projetgestion.service.approvisionnement.reception.ReceptionService;
import s5.itu.projetgestion.service.approvisionnement.reception.ReceptionService.ReceptionRequest;
import s5.itu.projetgestion.service.approvisionnement.referentiel.FournisseurReferentielService;
import s5.itu.projetgestion.service.approvisionnement.retour.BonRetourService;
import s5.itu.projetgestion.service.approvisionnement.retour.ReclamationService;

/**
 * Circuit BC (P4) : validation RG-DRT-A02 n°4 + PDF + engagé (C9, RG-ENG-05), envoi, réception (C2, surplus
 * RG-REC-05, idempotence), contrôle qualité facultatif, requalification RG-REC-08, retour, réclamation, note qualité,
 * clôture et annulation. (La concurrence réception / retour est couverte par ReceptionRetourSprint3Test.)
 */
@SpringBootTest
@Transactional
class CircuitBcReceptionTest {

    private static final int UNITE_DEV = 6;
    private static final BigDecimal PU = new BigDecimal("100");

    @Autowired private DemandeAchatService daService;
    @Autowired private ConsultationService consultationService;
    @Autowired private ArbitrageConsultationService arbitrage;
    @Autowired private FournisseurReferentielService fournisseurService;
    @Autowired private CommandeWorkflowService bcWorkflow;
    @Autowired private CommandeLectureService bcLecture;
    @Autowired private EngagementAchatPort engagementPort;
    @Autowired private ReceptionService receptions;
    @Autowired private BonRetourService retours;
    @Autowired private ReclamationService reclamations;
    @Autowired private StockService stock;
    @Autowired private UserRepository userRepo;
    @Autowired private JdbcTemplate jdbc;

    private String suffixe;
    private int idUniteMesure;
    private int idArticle;
    private int idDepot;
    private SessionUser acheteur;
    private SessionUser resp;
    private SessionUser finance;
    private SessionUser dg;
    private SessionUser magasinier;
    private SessionUser cq;

    @BeforeEach
    void init() {
        suffixe = UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        int idFamille = jdbc.queryForObject(
                "INSERT INTO famille_article (code, libelle) VALUES (?, 'Famille BC') RETURNING id", Integer.class, "FBC-" + suffixe);
        idUniteMesure = jdbc.queryForObject(
                "INSERT INTO unite_mesure (code, libelle) VALUES (?, 'Unité BC') RETURNING id", Integer.class, "UBC-" + suffixe);
        idArticle = jdbc.queryForObject("""
                INSERT INTO article (sku, libelle, id_famille, categorie, id_unite_base)
                VALUES (?, 'Article BC', ?, 'MATIERE_PREMIERE', ?) RETURNING id""",
                Integer.class, "BC-" + suffixe, idFamille, idUniteMesure);
        idDepot = jdbc.queryForObject("""
                SELECT MIN(d.id) FROM depot d
                WHERE EXISTS (SELECT 1 FROM emplacement e WHERE e.id_depot = d.id AND e.type = 'DISPONIBLE' AND e.actif)
                  AND EXISTS (SELECT 1 FROM emplacement e WHERE e.id_depot = d.id AND e.type = 'QUARANTAINE' AND e.actif)""",
                Integer.class);

        acheteur = session("dev.senior", "Acheteur");
        resp = session("chef.infra", "ResponsableAppro");
        finance = session("finance.daf", "Finance");
        dg = session("dg", "DG");
        magasinier = session("magasinier", "Magasinier");
        cq = session("cq", "ControleurQualite");
    }

    // ------------------------------------------------------------------ Validation BC (RG-DRT-A02 n°4) + C9

    @Test
    void validationParUnRespApproNonAuteurEngageLeBudgetEtProduitLePdf() {
        int idBc = bcBrouillon(100);
        int idUnite = jdbc.queryForObject("SELECT id_unite_imputation FROM bon_commande WHERE id = ?", Integer.class, idBc);
        int exercice = jdbc.queryForObject("SELECT exercice FROM bon_commande WHERE id = ?", Integer.class, idBc);
        BigDecimal engageAvant = engagementPort.montantEngage(idUnite, exercice, "APPROVISIONNEMENT");

        SessionUser respAuteur = session("dev.senior", "ResponsableAppro");
        assertThrows(AccesRefuseException.class, () -> bcWorkflow.valider(idBc, respAuteur));
        assertTrue(bcWorkflow.actions(idBc, respAuteur).validationParDg());
        assertThrows(AccesRefuseException.class, () -> bcWorkflow.valider(idBc, magasinier));

        assertTrue(bcWorkflow.actions(idBc, resp).peutValider());
        var res = bcWorkflow.valider(idBc, resp);
        assertEquals("VALIDE", res.etat());
        assertEquals(0, new BigDecimal("10000.00").compareTo(res.montantEngageHt()));
        assertNotNull(res.idDocumentPdf());
        assertEquals(0, engageAvant.add(new BigDecimal("10000.00"))
                .compareTo(engagementPort.montantEngage(idUnite, exercice, "APPROVISIONNEMENT")), "C9 voit l'engagé");
        var pdf = bcWorkflow.pdf(idBc);
        assertEquals("%PDF", new String(pdf.contenu(), 0, 4));

        assertThrows(IllegalStateException.class, () -> bcWorkflow.valider(idBc, resp), "Déjà validé");
        var fiche = bcLecture.fiche(idBc).avecActions(bcWorkflow.actions(idBc, acheteur));
        assertTrue(fiche.actions().peutEnvoyer());
        assertNotNull(fiche.idDocumentPdf());
    }

    @Test
    void repliDgQuandLeRespApproEstLAuteur() {
        int idBc = bcBrouillon(100);
        var res = bcWorkflow.valider(idBc, dg);
        assertEquals("VALIDE", res.etat());
        assertEquals(dg.getId(), jdbc.queryForObject("SELECT id_valideur FROM bon_commande WHERE id = ?", Integer.class, idBc));
    }

    // ------------------------------------------------------------------ Réception avant envoi

    @Test
    void pasDeReceptionTantQueLeBcNEstPasEnvoye() {
        int idBc = bcBrouillon(10);
        int idLigneBc = ligneBc(idBc);
        assertThrows(IllegalStateException.class, () -> reception(idBc, idLigneBc, 10, 10, 10, 0, false, null), "BROUILLON");

        bcWorkflow.valider(idBc, resp);
        assertEquals("VALIDE", etatBc(idBc));
        assertFalse(bcWorkflow.actions(idBc, magasinier).peutReceptionner(), "BC validé mais pas envoyé");
        assertThrows(IllegalStateException.class, () -> reception(idBc, idLigneBc, 10, 10, 10, 0, false, null), "VALIDE");

        bcWorkflow.envoyer(idBc, acheteur);
        assertTrue(bcWorkflow.actions(idBc, magasinier).peutReceptionner());
        assertEquals("BROUILLON", reception(idBc, idLigneBc, 10, 10, 10, 0, false, null).entete().etat());
    }

    // ------------------------------------------------------------------ Réception 60 / 55 / 5

    @Test
    void receptionPartielleEntreEnStockEtQuarantaineEtGardeLEngageAuMax() {
        int idBc = bcEnvoye(100);
        int idLigneBc = ligneBc(idBc);
        var stockAvant = stock.getStockNetDisponible(idArticle, idDepot);

        var r = reception(idBc, idLigneBc, 60, 60, 55, 5, false, null);
        assertEquals("BROUILLON", r.entete().etat());
        var v = receptions.valider(r.entete().id(), r.entete().version(), magasinier);
        assertEquals("VALIDEE", v.entete().etat());
        assertEquals("PARTIELLEMENT_RECU", etatBc(idBc));
        assertEquals(0, new BigDecimal("10000.00").compareTo(engageBc(idBc)), "Engagé = max(100, 55) × PU");

        var stockApres = stock.getStockNetDisponible(idArticle, idDepot);
        assertEquals(0, bd(55).compareTo(stockApres.physiqueDisponible().subtract(stockAvant.physiqueDisponible())));
        assertEquals(0, bd(5).compareTo(stockApres.quarantaine().subtract(stockAvant.quarantaine())));
        assertThrows(IllegalStateException.class, () -> receptions.valider(r.entete().id(), null, magasinier), "2e validation → 409");

        var fiche = receptions.fiche(r.entete().id(), resp);
        assertFalse(fiche.actions().peutRetourner(), "Pas de retour sans réclamation");
        assertTrue(fiche.actions().peutRequalifier());
        int idRl = fiche.lignes().get(0).id();
        assertThrows(IllegalArgumentException.class, () -> retours.creer(retour(r.entete().id(), null, idRl, 1), magasinier));
        reclamations.creer(new ReclamationService.ReclamationRequest(r.entete().id(), idRl, "DEFAUT", "5 sacs abîmés"), magasinier);
        assertTrue(receptions.fiche(r.entete().id(), resp).actions().peutRetourner());
        var prep = receptions.preparation(idBc);
        assertEquals(0, bd(45).compareTo(prep.lignes().get(0).reliquat()));
    }

    @Test
    void surplusMotiveAugmenteLEngageEtLaClotureLeRameneAuLivre() {
        int idBc = bcEnvoye(100);
        int idLigneBc = ligneBc(idBc);
        assertThrows(IllegalStateException.class, () -> reception(idBc, idLigneBc, 111, 111, 111, 0, true, "Par 110"));
        var r = reception(idBc, idLigneBc, 110, 110, 110, 0, true, "Conditionnement par 110");
        receptions.valider(r.entete().id(), null, magasinier);
        assertEquals("RECU", etatBc(idBc));
        assertEquals(0, new BigDecimal("11000.00").compareTo(engageBc(idBc)), "Engagé = max(100, 110) × PU");

        var res = bcWorkflow.cloturer(idBc, null, resp);
        assertEquals("CLOTURE", res.etat());
        assertEquals(0, new BigDecimal("11000.00").compareTo(res.montantEngageHt()));
    }

    // ------------------------------------------------------------------ Contrôle qualité facultatif

    @Test
    void controleQualiteParUneAutrePersonneQueLeMagasinier() {
        int idBc = bcEnvoye(100);
        int idLigneBc = ligneBc(idBc);
        var r = reception(idBc, idLigneBc, 40, 40, 40, 0, false, null);
        int id = r.entete().id();
        receptions.envoyerAuControle(id, null, magasinier);

        SessionUser magasinierCq = session("magasinier", "ControleurQualite");
        assertThrows(AccesRefuseException.class, () -> receptions.valider(id, null, magasinierCq));
        assertThrows(AccesRefuseException.class, () -> receptions.valider(id, null, magasinier));
        assertThrows(AccesRefuseException.class, () -> receptions.modifier(id, null, requete(idBc, idLigneBc, 40, 40, 38, 2, "Rayures"), magasinier));

        receptions.modifier(id, null, requete(idBc, idLigneBc, 40, 40, 38, 2, "Rayures"), cq);
        var v = receptions.valider(id, null, cq);
        assertEquals("VALIDEE", v.entete().etat());
        assertEquals(cq.getId(), jdbc.queryForObject("SELECT id_controleur_qualite FROM reception WHERE id = ?", Integer.class, id));
        assertEquals(0, bd(38).compareTo(qteAccepteeCumulee(idLigneBc)));
    }

    // ------------------------------------------------------------------ RG-REC-08, retour, réclamation, note qualité

    @Test
    void requalificationRetourEtReclamation() {
        int idBc = bcEnvoye(100);
        int idLigneBc = ligneBc(idBc);
        int idTiers = jdbc.queryForObject("SELECT id_tiers FROM bon_commande WHERE id = ?", Integer.class, idBc);
        var r = reception(idBc, idLigneBc, 60, 58, 50, 8, false, "Défaut");
        receptions.valider(r.entete().id(), null, magasinier);
        int idRec = r.entete().id();
        int idRl = jdbc.queryForObject("SELECT id FROM reception_ligne WHERE id_reception = ?", Integer.class, idRec);
        assertEquals(0, new BigDecimal("17.24").compareTo(noteQualite(idTiers)), "20 × 50 / 58");

        // RG-REC-08 : 2 requalifiées → QUAR -2, DISP +2, cumul 52
        var stockAvant = stock.getStockNetDisponible(idArticle, idDepot);
        assertThrows(AccesRefuseException.class, () -> receptions.requalifier(idRl,
                new ReceptionService.RequalificationRequest(bd(2), "Conforme"), magasinier));
        receptions.requalifier(idRl, new ReceptionService.RequalificationRequest(bd(2), "Finalement conforme"), cq);
        var stockApres = stock.getStockNetDisponible(idArticle, idDepot);
        assertEquals(0, bd(2).compareTo(stockApres.physiqueDisponible().subtract(stockAvant.physiqueDisponible())));
        assertEquals(0, bd(-2).compareTo(stockApres.quarantaine().subtract(stockAvant.quarantaine())));
        assertEquals(0, bd(52).compareTo(qteAccepteeCumulee(idLigneBc)));
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM mouvement_stock WHERE type = 'TRANSFERT' AND type_origine = 'REQUALIFICATION' AND id_origine = ?""",
                Integer.class, idRl));

        // Réclamation MANQUANT (BL 60, reçus 58) : la note baisse d'un point
        assertThrows(IllegalArgumentException.class, () -> reclamations.creer(
                new ReclamationService.ReclamationRequest(idRec, null, "MANQUANT", "Sans ligne"), acheteur));
        var rec = reclamations.creer(new ReclamationService.ReclamationRequest(idRec, idRl, "MANQUANT", "2 sacs manquants"), acheteur);
        assertEquals("OUVERTE", rec.statut());
        assertEquals(0, new BigDecimal("16.93").compareTo(noteQualite(idTiers)), "20 × 52 / 58 − 1");

        // Retour (suite de la réclamation) : 6 restent en quarantaine ; 7 → 409 ; 3 → OK, reliquat inchangé
        assertThrows(IllegalStateException.class, () -> retours.creer(retour(idRec, rec.id(), idRl, 7), magasinier));
        var br = retours.creer(retour(idRec, rec.id(), idRl, 3), magasinier);
        retours.valider(br.entete().id(), br.entete().version(), magasinier);
        assertEquals(0, bd(52).compareTo(qteAccepteeCumulee(idLigneBc)), "Le retour ne touche pas au reliquat");
        assertThrows(IllegalStateException.class, () -> receptions.requalifier(idRl,
                new ReceptionService.RequalificationRequest(bd(4), "Trop"), cq), "Seules 3 restent en quarantaine");

    }

    // ------------------------------------------------------------------ Clôture / annulation

    @Test
    void clotureLibereLeNonLivreEtAnnulationProtegee() {
        int idBc = bcEnvoye(100);
        var r = reception(idBc, ligneBc(idBc), 30, 30, 30, 0, false, null);
        receptions.valider(r.entete().id(), null, magasinier);

        assertThrows(IllegalStateException.class, () -> bcWorkflow.annuler(idBc, "Plus besoin", resp),
                "Réception validée → pas d'annulation");
        assertThrows(IllegalArgumentException.class, () -> bcWorkflow.cloturer(idBc, " ", resp), "Motif requis si reliquat");
        var res = bcWorkflow.cloturer(idBc, "Fournisseur en rupture", resp);
        assertEquals("CLOTURE", res.etat());
        assertEquals(0, new BigDecimal("3000.00").compareTo(res.montantEngageHt()), "Engagé = accepté × PU");
    }

    @Test
    void annulationDUnBcValideRemetLEngageAZeroEtRendLesLignesDaAcheter() {
        int idBc = bcBrouillon(100);
        bcWorkflow.valider(idBc, resp);
        assertThrows(IllegalArgumentException.class, () -> bcWorkflow.annuler(idBc, null, resp));
        assertThrows(AccesRefuseException.class, () -> bcWorkflow.annuler(idBc, "Erreur", acheteur));
        var res = bcWorkflow.annuler(idBc, "Erreur de fournisseur", resp);
        assertEquals("ANNULE", res.etat());
        assertEquals(0, BigDecimal.ZERO.compareTo(res.montantEngageHt()));
        assertEquals("A_ACHETER", jdbc.queryForObject("""
                SELECT dal.etat FROM bon_commande_ligne l JOIN demande_achat_ligne dal ON dal.id = l.id_da_ligne
                WHERE l.id_bc = ?""", String.class, idBc));
    }

    // ------------------------------------------------------------------ Helpers

    private int bcEnvoye(int qte) {
        int idBc = bcBrouillon(qte);
        bcWorkflow.valider(idBc, resp);
        assertEquals("ENVOYE", bcWorkflow.envoyer(idBc, acheteur).etat());
        return idBc;
    }

    /** BC BROUILLON de {@code qte} unités à 100 Ar via le circuit P3 (consultation, dérogation, avis, arbitrage, C3). */
    private int bcBrouillon(int qte) {
        DemandeAchatRequest req = new DemandeAchatRequest(
                "MATIERE_PREMIERE", UNITE_DEV, null, LocalDate.now().plusDays(10), "Besoin BC",
                List.of(new DemandeAchatRequest.LigneRequest(idArticle, null, new BigDecimal(qte), null, null)));
        DemandeAchatFicheDto da = daService.soumettre(daService.creerBrouillon(req, acheteur).id(), acheteur);
        Integer idDaLigne = da.lignes().get(0).id();

        var cf = consultationService.creerConsultation(new ConsultationService.CreerConsultationRequest(
                "Consultation BC " + suffixe, "GLOBAL", "EQUILIBRE", null, null, null, null, List.of(idDaLigne), null, false),
                acheteur.getId());
        Integer cl = cf.lignes().get(0).id();
        Tiers t = fournisseurService.creerTiers(new FournisseurReferentielService.TiersRequest(
                "BCF-" + suffixe, "FOURNISSEUR", "Fournisseur BC " + suffixe,
                null, null, null, null, null, 30, "MGA", new BigDecimal("12.00"), "ACTIF"));
        consultationService.ajouterProforma(cf.id(), new ConsultationService.ProformaRequest(
                t.getId(), "DEV-" + suffixe, LocalDate.now(), LocalDate.now().plusDays(30), 7, 30, BigDecimal.ZERO, null, null,
                List.of(new ConsultationService.ProformaLigneRequest(cl, PU, null))), null, acheteur.getId());
        consultationService.comparer(cf.id(), null, acheteur.getId());
        arbitrage.definirDerogation(cf.id(), new DerogationRequest(true, "PETIT_MONTANT", "Achat de faible montant"), null, acheteur.getId());
        arbitrage.transmettreFinance(cf.id(), null, acheteur.getId());
        arbitrage.emettreAvisFinance(cf.id(), new AvisFinanceRequest("FAVORABLE_SOUS_RESERVE", "OK"), finance);
        var res = arbitrage.arbitrer(cf.id(), new ArbitrageRequest("RECOMMANDE", null, null, "Offre unique", true, idDepot), resp);
        return res.bonsCommande().get(0).id();
    }

    private ReceptionService.ReceptionFicheDto reception(int idBc, int idLigneBc, int bl, int recue, int acc, int ref,
                                                         boolean surplus, String motif) {
        String motifRefus = ref > 0 ? (motif == null ? "Refus" : motif) : null;
        ReceptionRequest req = new ReceptionRequest(idBc, null, "BL-" + UUID.randomUUID().toString().substring(0, 6),
                LocalDate.now(), surplus, surplus ? motif : null,
                List.of(new ReceptionService.LigneRequest(idLigneBc, bd(bl), bd(recue), bd(acc), bd(ref), null, null, null, motifRefus)));
        return receptions.creer(req, magasinier);
    }

    private ReceptionRequest requete(int idBc, int idLigneBc, int bl, int recue, int acc, int ref, String motifRefus) {
        return new ReceptionRequest(idBc, null, "BL-" + suffixe, null, false, null,
                List.of(new ReceptionService.LigneRequest(idLigneBc, bd(bl), bd(recue), bd(acc), bd(ref), null, null, null, motifRefus)));
    }

    private static BonRetourService.BonRetourRequest retour(int idReception, Integer idReclamation, int idLigne, int qte) {
        return new BonRetourService.BonRetourRequest(idReception, idReclamation, "REMPLACEMENT", "Défaut", null,
                List.of(new BonRetourService.LigneRequest(idLigne, bd(qte))));
    }

    private String etatBc(int idBc) {
        return jdbc.queryForObject("SELECT etat FROM bon_commande WHERE id = ?", String.class, idBc);
    }

    private BigDecimal engageBc(int idBc) {
        return jdbc.queryForObject("SELECT montant_engage_ht FROM bon_commande WHERE id = ?", BigDecimal.class, idBc);
    }

    private BigDecimal qteAccepteeCumulee(int idLigneBc) {
        return jdbc.queryForObject("SELECT qte_acceptee_cumulee FROM bon_commande_ligne WHERE id = ?", BigDecimal.class, idLigneBc);
    }

    private BigDecimal noteQualite(int idTiers) {
        return jdbc.queryForObject("SELECT note_qualite FROM tiers WHERE id = ?", BigDecimal.class, idTiers);
    }

    private int ligneBc(int idBc) {
        return jdbc.queryForObject("SELECT id FROM bon_commande_ligne WHERE id_bc = ?", Integer.class, idBc);
    }

    private static BigDecimal bd(int v) {
        return new BigDecimal(v);
    }

    private SessionUser session(String login, String role) {
        SessionUser su = SessionUser.from(userRepo.findByLogin(login).orElseThrow());
        su.setRoles(List.of(role));
        return su;
    }
}
