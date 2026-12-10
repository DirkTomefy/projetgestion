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
import s5.itu.projetgestion.service.approvisionnement.consultation.ArbitrageConsultationService;
import s5.itu.projetgestion.service.approvisionnement.consultation.ArbitrageConsultationService.ArbitrageRequest;
import s5.itu.projetgestion.service.approvisionnement.consultation.ArbitrageConsultationService.AvisFinanceRequest;
import s5.itu.projetgestion.service.approvisionnement.consultation.ArbitrageConsultationService.DerogationRequest;
import s5.itu.projetgestion.service.approvisionnement.consultation.ConsultationService;
import s5.itu.projetgestion.service.approvisionnement.demande.DemandeAchatService;
import s5.itu.projetgestion.service.approvisionnement.referentiel.FournisseurReferentielService;

/**
 * P3 : comparateur global, contrôle ≥ 3 offres + dérogation, avis Finance (C1), arbitrage Resp. Appro / DG
 * (RG-CON-10, RG-DRT-A02 n°5), lignes retenues et génération des BC brouillons (C3).
 */
@SpringBootTest
@Transactional
class ArbitrageConsultationP3Test {

    private static final int UNITE_DEV = 6;

    @Autowired private DemandeAchatService daService;
    @Autowired private ConsultationService consultationService;
    @Autowired private ArbitrageConsultationService arbitrage;
    @Autowired private FournisseurReferentielService fournisseurService;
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

    @BeforeEach
    void init() {
        suffixe = UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        int idFamille = jdbc.queryForObject(
                "INSERT INTO famille_article (code, libelle) VALUES (?, 'Famille P3') RETURNING id", Integer.class, "FP3-" + suffixe);
        idUniteMesure = jdbc.queryForObject(
                "INSERT INTO unite_mesure (code, libelle) VALUES (?, 'Unité P3') RETURNING id", Integer.class, "UP3-" + suffixe);
        idArticle = creerArticle(idFamille, "A");
        // Dépôt propre au test : la base de test peut n'en contenir aucun.
        int idEntite = jdbc.queryForObject(
                "INSERT INTO entite_legale (code, libelle) VALUES (?, 'Entité P3') RETURNING id", Integer.class, "EP3-" + suffixe);
        int idSite = jdbc.queryForObject(
                "INSERT INTO site (id_entite_legale, code, libelle) VALUES (?, ?, 'Site P3') RETURNING id", Integer.class,
                idEntite, "SP3-" + suffixe);
        idDepot = jdbc.queryForObject(
                "INSERT INTO depot (id_site, code, libelle) VALUES (?, ?, 'Dépôt P3') RETURNING id", Integer.class,
                idSite, "DP3-" + suffixe);

        acheteur = session("dev.senior", "Acheteur");
        resp = session("chef.infra", "ResponsableAppro");
        finance = session("finance.daf", "Finance");
        dg = session("dg", "DG");
    }

    // ------------------------------------------------------------------ RG-CON-01 + dérogation

    @Test
    void moinsDeTroisOffresExigeUneDerogationApprouveeALArbitrage() {
        int idCf = consultationGlobale(acheteur, new BigDecimal("1000"), new BigDecimal("1100"));
        consultationService.comparer(idCf, null, acheteur.getId());

        assertThrows(IllegalArgumentException.class, () -> arbitrage.transmettreFinance(idCf, null, acheteur.getId()));
        assertThrows(IllegalArgumentException.class,
                () -> arbitrage.definirDerogation(idCf, new DerogationRequest(true, "URGENCE", " "), null, acheteur.getId()));

        arbitrage.definirDerogation(idCf, new DerogationRequest(true, "urgence", "Panne bloquante"), null, acheteur.getId());
        assertEquals("EN_ATTENTE_FINANCE", arbitrage.transmettreFinance(idCf, null, acheteur.getId()).etat());

        arbitrage.emettreAvisFinance(idCf, new AvisFinanceRequest("FAVORABLE_SOUS_RESERVE", "OK"), finance);
        assertEquals("EN_ATTENTE_DG", consultationService.detail(idCf).etat(),
                "Dérogation URGENCE : arbitrage DG même sous le seuil");

        assertThrows(AccesRefuseException.class, () -> arbitrage.arbitrer(idCf,
                new ArbitrageRequest("RECOMMANDE", null, null, "Meilleure offre", true, idDepot), resp));
        assertThrows(IllegalArgumentException.class, () -> arbitrage.arbitrer(idCf,
                new ArbitrageRequest("RECOMMANDE", null, null, "Meilleure offre", null, idDepot), dg));
        assertThrows(IllegalArgumentException.class, () -> arbitrage.arbitrer(idCf,
                new ArbitrageRequest("RECOMMANDE", null, null, "Meilleure offre", false, idDepot), dg));

        var res = arbitrage.arbitrer(idCf,
                new ArbitrageRequest("RECOMMANDE", null, null, "Meilleure offre", true, idDepot), dg);
        assertEquals("CLOTUREE", res.etat());
        assertEquals(1, res.bonsCommande().size());
        assertTrue(res.decision().getDerogationApprouvee());
    }

    // ------------------------------------------------------------------ Arbitrage Resp. Appro → C3

    @Test
    void respApproArbitreSousSeuilEtC3GenereUnBcBrouillon() {
        int idCf = consultationGlobale(acheteur, new BigDecimal("1000"), new BigDecimal("1200"), new BigDecimal("1500"));
        consultationService.comparer(idCf, null, acheteur.getId());

        var comp = arbitrage.comparateur(idCf, acheteur);
        assertTrue(comp.comparee());
        var premier = comp.classement().get(0);
        assertTrue(premier.recommandee());
        assertFalse(premier.avantages().isEmpty(), "Bilan avantages attendu");
        assertFalse(comp.classement().get(2).inconvenients().isEmpty(), "Bilan inconvénients attendu");
        assertTrue(comp.workflow().actions().peutTransmettreFinance());

        arbitrage.transmettreFinance(idCf, null, acheteur.getId());
        assertTrue(arbitrage.workflow(idCf, finance).actions().peutEmettreAvis());
        var detail = arbitrage.emettreAvisFinance(idCf, new AvisFinanceRequest("FAVORABLE_SOUS_RESERVE", "Budget à surveiller"), finance);
        assertEquals(0, new BigDecimal("10000.00").compareTo(detail.avisFinances().get(0).getMontantAchatHt()));
        assertThrows(IllegalStateException.class,
                () -> arbitrage.emettreAvisFinance(idCf, new AvisFinanceRequest("DEFAVORABLE", "Double"), finance));

        var wf = arbitrage.workflow(idCf, resp);
        assertEquals("RESP_APPRO", wf.niveauArbitrageRequis());
        assertTrue(wf.actions().peutArbitrer());

        var res = arbitrage.arbitrer(idCf,
                new ArbitrageRequest("RECOMMANDE", null, null, "Offre la mieux notée", null, idDepot), resp);
        assertEquals("CLOTUREE", res.etat());
        assertEquals(1, res.bonsCommande().size());
        var bc = res.bonsCommande().get(0);
        assertTrue(bc.reference().startsWith("BC-"));
        assertEquals(0, new BigDecimal("10000.00").compareTo(bc.montantHt()));
        assertEquals("BROUILLON", jdbc.queryForObject("SELECT etat FROM bon_commande WHERE id = ?", String.class, bc.id()));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM proforma_ligne pl JOIN proforma p ON p.id = pl.id_proforma "
                + "WHERE p.id_consultation = ? AND pl.retenue", Integer.class, idCf));
        assertEquals("COMMANDEE", jdbc.queryForObject("""
                SELECT dal.etat FROM consultation_ligne cl JOIN demande_achat_ligne dal ON dal.id = cl.id_da_ligne
                WHERE cl.id_consultation = ?""", String.class, idCf));
    }

    // ------------------------------------------------------------------ Seuil DG

    @Test
    void auDessusDuSeuilSeulLeDgArbitre() {
        int idCf = consultationGlobale(acheteur, new BigDecimal("60000"), new BigDecimal("61000"), new BigDecimal("62000"));
        preparerJusquAAvis(idCf, "FAVORABLE_SOUS_RESERVE");
        assertEquals("EN_ATTENTE_DG", consultationService.detail(idCf).etat());

        assertThrows(AccesRefuseException.class, () -> arbitrage.arbitrer(idCf,
                new ArbitrageRequest("RECOMMANDE", null, null, "Essai", null, idDepot), resp));

        var res = arbitrage.arbitrer(idCf, new ArbitrageRequest("RECOMMANDE", null, null, "Validé DG", null, idDepot), dg);
        assertEquals("CLOTUREE", res.etat());
    }

    @Test
    void choixAutreAuDessusDuSeuilEchappeAuRespAppro() {
        int idCf = consultationGlobale(acheteur, new BigDecimal("1000"), new BigDecimal("1100"), new BigDecimal("90000"));
        preparerJusquAAvis(idCf, "FAVORABLE_SOUS_RESERVE");
        Integer idCher = consultationService.detail(idCf).proformas().stream()
                .filter(p -> p.montantTotalHt().compareTo(new BigDecimal("900000")) == 0).findFirst().orElseThrow().id();
        assertThrows(AccesRefuseException.class, () -> arbitrage.arbitrer(idCf,
                new ArbitrageRequest("AUTRE", idCher, null, "Qualité", null, idDepot), resp));
    }

    // ------------------------------------------------------------------ RG-DRT-A02 n°5

    @Test
    void autoDemandeDuDgAvecAvisDefavorableBloqueLeChoixDUneOffre() {
        // Même utilisateur que le DG, avec le rôle permettant de saisir une DA MATIERE_PREMIERE
        int idCf = consultationGlobale(session("dg", "Acheteur"), new BigDecimal("1000"), new BigDecimal("1100"), new BigDecimal("1200"));
        preparerJusquAAvis(idCf, "DEFAVORABLE");
        assertEquals("EN_ATTENTE_DG", consultationService.detail(idCf).etat());
        assertTrue(arbitrage.workflow(idCf, dg).autoDemande());

        assertThrows(IllegalStateException.class, () -> arbitrage.arbitrer(idCf,
                new ArbitrageRequest("RECOMMANDE", null, null, "Je passe outre", null, idDepot), dg));

        var res = arbitrage.arbitrer(idCf, new ArbitrageRequest("RENVOI", null, null, "Revoir le besoin", null, null), dg);
        assertEquals("OUVERTE", res.etat());
        var detail = consultationService.detail(idCf);
        assertTrue(detail.proformas().stream().allMatch(p -> p.scoreGlobal() == null));
        assertNull(arbitrage.workflow(idCf, finance).avisCourant(), "Le renvoi ouvre un nouveau cycle d'avis");
    }

    @Test
    void horsAutoDemandeLeDgPeutPasserOutreUnAvisDefavorable() {
        int idCf = consultationGlobale(acheteur, new BigDecimal("1000"), new BigDecimal("1100"), new BigDecimal("1200"));
        preparerJusquAAvis(idCf, "DEFAVORABLE");
        assertEquals("EN_ATTENTE_DG", consultationService.detail(idCf).etat());
        var res = arbitrage.arbitrer(idCf, new ArbitrageRequest("RECOMMANDE", null, null, "Urgence opérationnelle", null, idDepot), dg);
        assertEquals("CLOTUREE", res.etat());
    }

    // ------------------------------------------------------------------ Auto-acte

    @Test
    void respApproAcheteurDeLaConsultationNePeutPasArbitrerEtEscalade() {
        SessionUser respAcheteur = session("dev.senior", "ResponsableAppro");
        int idCf = consultationGlobale(acheteur, new BigDecimal("1000"), new BigDecimal("1100"), new BigDecimal("1200"));
        preparerJusquAAvis(idCf, "FAVORABLE_SOUS_RESERVE");

        assertFalse(arbitrage.workflow(idCf, respAcheteur).actions().peutArbitrer());
        assertThrows(AccesRefuseException.class, () -> arbitrage.arbitrer(idCf,
                new ArbitrageRequest("RECOMMANDE", null, null, "Auto", null, idDepot), respAcheteur));

        consultationService.definirExigerArbitrageDg(idCf, true, "Auto-acte", false, respAcheteur.getId());
        arbitrage.escaladerSiAvisEmis(idCf, respAcheteur.getId());
        assertEquals("EN_ATTENTE_DG", consultationService.detail(idCf).etat());
    }

    // ------------------------------------------------------------------ Allotissement & rejet

    @Test
    void allotissementRetientLaMeilleureOffreParLigneEtGenereUnBcParFournisseur() {
        int idFamille = jdbc.queryForObject("SELECT id_famille FROM article WHERE id = ?", Integer.class, idArticle);
        int idArticle2 = creerArticle(idFamille, "B");
        Integer l1 = creerLigneDa(acheteur, idArticle);
        Integer l2 = creerLigneDa(acheteur, idArticle2);
        var cf = consultationService.creerConsultation(new ConsultationService.CreerConsultationRequest(
                "Allotissement P3", "ALLOTISSEMENT", "EQUILIBRE", null, null, null, null, List.of(l1, l2), null, false),
                acheteur.getId());
        Integer cl1 = cf.lignes().get(0).id();
        Integer cl2 = cf.lignes().get(1).id();
        // A le moins cher sur la ligne 1, B sur la ligne 2, C cher partout
        ajouterProforma(cf.id(), creerTiers("A"), List.of(prix(cl1, "100"), prix(cl2, "900")));
        ajouterProforma(cf.id(), creerTiers("B"), List.of(prix(cl1, "900"), prix(cl2, "100")));
        ajouterProforma(cf.id(), creerTiers("C"), List.of(prix(cl1, "950"), prix(cl2, "950")));
        consultationService.comparer(cf.id(), null, acheteur.getId());

        var comp = arbitrage.comparateur(cf.id(), acheteur);
        assertEquals(2, comp.matrice().size());
        assertTrue(comp.matrice().stream().allMatch(l -> l.idProformaLigneMeilleure() != null));

        arbitrage.transmettreFinance(cf.id(), null, acheteur.getId());
        arbitrage.emettreAvisFinance(cf.id(), new AvisFinanceRequest("FAVORABLE_SOUS_RESERVE", "OK"), finance);
        var res = arbitrage.arbitrer(cf.id(), new ArbitrageRequest("RECOMMANDE", null, null, "Allotissement", null, idDepot), resp);
        assertEquals(2, res.bonsCommande().size());
        assertTrue(res.bonsCommande().stream().allMatch(b -> b.montantHt().compareTo(new BigDecimal("1000.00")) == 0));
    }

    @Test
    void rejetRemetLesLignesDaAAcheter() {
        int idCf = consultationGlobale(acheteur, new BigDecimal("1000"), new BigDecimal("1100"), new BigDecimal("1200"));
        preparerJusquAAvis(idCf, "FAVORABLE_SOUS_RESERVE");
        var res = arbitrage.arbitrer(idCf, new ArbitrageRequest("REJET", null, null, "Besoin abandonné", null, null), resp);
        assertEquals("REJETEE", res.etat());
        assertTrue(res.bonsCommande().isEmpty());
        assertEquals("A_ACHETER", jdbc.queryForObject("""
                SELECT dal.etat FROM consultation_ligne cl JOIN demande_achat_ligne dal ON dal.id = cl.id_da_ligne
                WHERE cl.id_consultation = ?""", String.class, idCf));
    }

    // ------------------------------------------------------------------ helpers

    private void preparerJusquAAvis(int idCf, String avis) {
        consultationService.comparer(idCf, null, acheteur.getId());
        arbitrage.transmettreFinance(idCf, null, acheteur.getId());
        arbitrage.emettreAvisFinance(idCf, new AvisFinanceRequest(avis, "Avis test"), finance);
    }

    /** Consultation GLOBAL sur 10 unités, une pro-forma par prix unitaire fourni (délais et notes identiques). */
    private int consultationGlobale(SessionUser demandeur, BigDecimal... prixUnitaires) {
        Integer ligne = creerLigneDa(demandeur, idArticle);
        var cf = consultationService.creerConsultation(new ConsultationService.CreerConsultationRequest(
                "Consultation P3 " + suffixe, "GLOBAL", "EQUILIBRE", null, null, null, null, List.of(ligne), null, false),
                acheteur.getId());
        Integer cl = cf.lignes().get(0).id();
        char code = 'A';
        for (BigDecimal pu : prixUnitaires) {
            ajouterProforma(cf.id(), creerTiers(String.valueOf(code++)), List.of(new ConsultationService.ProformaLigneRequest(cl, pu, null)));
        }
        return cf.id();
    }

    private void ajouterProforma(int idCf, int idTiers, List<ConsultationService.ProformaLigneRequest> lignes) {
        consultationService.ajouterProforma(idCf, new ConsultationService.ProformaRequest(
                idTiers, "DEV-" + idTiers, LocalDate.now(), LocalDate.now().plusDays(30), 7, 30,
                BigDecimal.ZERO, null, null, lignes), null, acheteur.getId());
    }

    private static ConsultationService.ProformaLigneRequest prix(Integer idCl, String pu) {
        return new ConsultationService.ProformaLigneRequest(idCl, new BigDecimal(pu), null);
    }

    private int creerTiers(String code) {
        Tiers t = fournisseurService.creerTiers(new FournisseurReferentielService.TiersRequest(
                "P3" + code + "-" + suffixe, "FOURNISSEUR", "Fournisseur P3 " + code + " " + suffixe,
                null, null, null, null, null, 30, "MGA", new BigDecimal("12.00"), "ACTIF"));
        return t.getId();
    }

    private int creerArticle(int idFamille, String code) {
        return jdbc.queryForObject("""
                INSERT INTO article (sku, libelle, id_famille, categorie, id_unite_base)
                VALUES (?, ?, ?, 'MATIERE_PREMIERE', ?) RETURNING id""",
                Integer.class, "P3" + code + "-" + suffixe, "Article P3 " + code, idFamille, idUniteMesure);
    }

    private Integer creerLigneDa(SessionUser demandeur, int idArt) {
        DemandeAchatRequest req = new DemandeAchatRequest(
                "MATIERE_PREMIERE", UNITE_DEV, null, LocalDate.now().plusDays(10), "Besoin P3",
                List.of(new DemandeAchatRequest.LigneRequest(idArt, null, new BigDecimal("10"), null, null)));
        DemandeAchatFicheDto brouillon = daService.creerBrouillon(req, demandeur);
        DemandeAchatFicheDto soumise = daService.soumettre(brouillon.id(), demandeur);
        return soumise.lignes().get(0).id();
    }

    // ------------------------------------------------------------------ Dérogation PETIT_MONTANT

    @Test
    void derogationPetitMontantSousSeuilResteArbitrableParLeRespAppro() {
        int idCf = consultationGlobale(acheteur, new BigDecimal("1000"), new BigDecimal("1100"));
        consultationService.comparer(idCf, null, acheteur.getId());
        arbitrage.definirDerogation(idCf, new DerogationRequest(true, "PETIT_MONTANT", "Achat de faible valeur"), null,
                acheteur.getId());
        arbitrage.transmettreFinance(idCf, null, acheteur.getId());
        arbitrage.emettreAvisFinance(idCf, new AvisFinanceRequest("FAVORABLE_SOUS_RESERVE", "OK"), finance);
        assertEquals("EN_ATTENTE_FINANCE", consultationService.detail(idCf).etat());

        var res = arbitrage.arbitrer(idCf,
                new ArbitrageRequest("RECOMMANDE", null, null, "Meilleure offre", true, idDepot), resp);
        assertEquals("CLOTUREE", res.etat());
    }

    // ------------------------------------------------------------------ Avis : DAF uniquement

    @Test
    void avisFinanceReserveAuDaf() {
        SessionUser agentFinance = session("compta.junior", "Finance");   // rôle Finance, simple poste de comptable
        SessionUser managerCompta = session("manager.compta", "Manager"); // chef du service comptabilité : refusé
        SessionUser autreManager = session("chef.infra", "Manager");      // manager hors Direction financière

        assertTrue(arbitrage.estAutoriteAvisFinance(finance.getId()), "Titulaire du poste DAF");
        assertFalse(arbitrage.estAutoriteAvisFinance(managerCompta.getId()), "Manager Finance : décision réservée au DAF");
        assertFalse(arbitrage.estAutoriteAvisFinance(agentFinance.getId()));
        assertFalse(arbitrage.estAutoriteAvisFinance(autreManager.getId()));

        int idCf = consultationGlobale(acheteur, new BigDecimal("1000"), new BigDecimal("1100"), new BigDecimal("1200"));
        consultationService.comparer(idCf, null, acheteur.getId());
        arbitrage.transmettreFinance(idCf, null, acheteur.getId());

        assertThrows(AccesRefuseException.class, () -> arbitrage.emettreAvisFinance(idCf,
                new AvisFinanceRequest("FAVORABLE", "OK"), agentFinance));
        assertThrows(AccesRefuseException.class, () -> arbitrage.emettreAvisFinance(idCf,
                new AvisFinanceRequest("FAVORABLE", "OK"), autreManager));
        assertThrows(AccesRefuseException.class, () -> arbitrage.emettreAvisFinance(idCf,
                new AvisFinanceRequest("FAVORABLE", "OK"), managerCompta));
        assertTrue(arbitrage.workflow(idCf, finance).actions().peutEmettreAvis());
        arbitrage.emettreAvisFinance(idCf, new AvisFinanceRequest("FAVORABLE_SOUS_RESERVE", "Sous réserve du budget"), finance);
        assertFalse(arbitrage.workflow(idCf, finance).actions().peutEmettreAvis(), "Un seul avis par cycle");
    }

    // ------------------------------------------------------------------ Aperçu du budget avant l'avis

    @Test
    void apercuBudgetVisibleAvantLAvisFinance() {
        int exercice = LocalDate.now().plusDays(10).getYear();
        budget(exercice, "APPROVISIONNEMENT", "1000000");
        int idCf = consultationGlobale(acheteur, new BigDecimal("1000"), new BigDecimal("1100"), new BigDecimal("1200"));
        consultationService.comparer(idCf, null, acheteur.getId());
        arbitrage.transmettreFinance(idCf, null, acheteur.getId());

        var b = arbitrage.workflow(idCf, finance).budget();
        assertNotNull(b, "Aperçu présent avant tout avis");
        assertEquals(UNITE_DEV, b.idUniteImputation());
        assertEquals(exercice, b.exercice());
        assertEquals("APPROVISIONNEMENT", b.natureBudget());
        assertEquals(0, new BigDecimal("1000000").compareTo(b.budgetValide()));
        assertEquals(0, new BigDecimal("10000").compareTo(b.montantAchatHt()));   // 10 × 1 000
        assertEquals(0, new BigDecimal("990000").compareTo(b.disponibleApres()));
        assertTrue(b.alertes().isEmpty(), () -> "Aucune ambiguïté attendue : " + b.alertes());
    }

    @Test
    void immobilisationBasculeSurInvestissementSiBudgetValideAvantLAvis() {
        int exercice = LocalDate.now().plusDays(10).getYear();
        budget(exercice, "APPROVISIONNEMENT", "1000000");
        jdbc.update("UPDATE article SET categorie = 'IMMOBILISATION' WHERE id = ?", idArticle);
        int idCf = consultationGlobale(acheteur, new BigDecimal("1000"), new BigDecimal("1100"), new BigDecimal("1200"));

        var b = arbitrage.workflow(idCf, finance).budget();
        assertEquals("APPROVISIONNEMENT", b.natureBudget(), "Repli RG-ENG-02 : pas de budget INVESTISSEMENT validé");
        assertEquals(1, b.nbLignesImmobilisation());
        assertTrue(b.alertes().stream().anyMatch(a -> a.contains("immobilisations") && a.contains("APPROVISIONNEMENT")));

        // Un budget INVESTISSEMENT validé après la création : pris en compte tant que l'avis n'est pas émis
        budget(exercice, "INVESTISSEMENT", "3000000");
        var apres = arbitrage.workflow(idCf, finance).budget();
        assertEquals("INVESTISSEMENT", apres.natureBudget());
        assertEquals(0, new BigDecimal("3000000").compareTo(apres.budgetValide()));
        assertTrue(apres.alertes().stream().anyMatch(a -> a.contains("APPROVISIONNEMENT → INVESTISSEMENT")));

        // À l'avis, l'imputation est enregistrée et l'avis porte sur le budget INVESTISSEMENT
        preparerJusquAAvis(idCf, "FAVORABLE");
        assertEquals("INVESTISSEMENT", jdbc.queryForObject("SELECT nature_budget FROM consultation WHERE id = ?", String.class, idCf));
        assertEquals(0, new BigDecimal("3000000").compareTo(
                jdbc.queryForObject("SELECT budget FROM avis_finance WHERE id_consultation = ?", BigDecimal.class, idCf)));

        // Après l'avis, la nature est figée : la suppression du budget INVESTISSEMENT ne la change plus
        jdbc.update("DELETE FROM budget_unite WHERE id_unite_orga = ? AND exercice = ? AND nature = 'INVESTISSEMENT'", UNITE_DEV, exercice);
        assertEquals("INVESTISSEMENT", arbitrage.workflow(idCf, finance).budget().natureBudget());
    }

    @Test
    void immobilisationAvecBudgetInvestissementEstImputeeSurInvestissement() {
        int exercice = LocalDate.now().plusDays(10).getYear();
        budget(exercice, "APPROVISIONNEMENT", "1000000");
        budget(exercice, "INVESTISSEMENT", "3000000");
        jdbc.update("UPDATE article SET categorie = 'IMMOBILISATION' WHERE id = ?", idArticle);
        int idCf = consultationGlobale(acheteur, new BigDecimal("1000"));

        var b = arbitrage.workflow(idCf, finance).budget();
        assertEquals("INVESTISSEMENT", b.natureBudget());
        assertEquals("INVESTISSEMENT", b.natureRetenue());
        assertEquals(0, new BigDecimal("3000000").compareTo(b.budgetValide()));
        assertTrue(b.alertes().isEmpty(), () -> "Aucune ambiguïté attendue : " + b.alertes());
    }

    private void budget(int exercice, String nature, String montant) {
        jdbc.update("DELETE FROM budget_unite WHERE id_unite_orga = ? AND exercice = ? AND nature = ?", UNITE_DEV, exercice, nature);
        jdbc.update("INSERT INTO budget_unite (id_unite_orga, exercice, nature, montant, statut) VALUES (?, ?, ?, ?, 'VALIDE')",
                UNITE_DEV, exercice, nature, new BigDecimal(montant));
    }

    private SessionUser session(String login, String role) {
        SessionUser su = SessionUser.from(userRepo.findByLogin(login).orElseThrow());
        su.setRoles(List.of(role));
        return su;
    }
}
