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
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.annotation.Transactional;
import s5.itu.projetgestion.config.Acces;
import s5.itu.projetgestion.dto.auth.SessionUser;
import s5.itu.projetgestion.err.AccesRefuseException;
import s5.itu.projetgestion.service.approvisionnement.facturation.AvoirService;
import s5.itu.projetgestion.service.approvisionnement.facturation.AvoirService.AvoirFicheDto;
import s5.itu.projetgestion.service.approvisionnement.facturation.AvoirService.AvoirRequest;
import s5.itu.projetgestion.service.approvisionnement.facturation.AvoirService.ImputationRequest;
import s5.itu.projetgestion.service.approvisionnement.facturation.FactureService;
import s5.itu.projetgestion.service.approvisionnement.facturation.FactureService.DeblocageRequest;
import s5.itu.projetgestion.service.approvisionnement.facturation.FactureService.FactureFicheDto;
import s5.itu.projetgestion.service.approvisionnement.facturation.FactureService.FactureRequest;
import s5.itu.projetgestion.service.approvisionnement.facturation.FactureService.LigneRequest;
import s5.itu.projetgestion.service.approvisionnement.facturation.FactureService.LitigeDto;

/**
 * Litiges de facture (rapprochement 3 pièces BC / réception / facture, RG-FAC-04..08) et avoirs fournisseur :
 * détection des écarts, déblocage par avoir ou par exception, séparation des tâches, création / imputation / annulation
 * des avoirs QUANTITE et FINANCIER. Tolérances de la politique : prix ±2 %, quantité 0 %.
 *
 * Scénario de base : BC de 10 unités à 100 Ar HT (TVA 20 %), 8 acceptées à la réception, frais annexes prévus 50 Ar HT.
 */
@SpringBootTest(properties = "app.upload.dir=target/test-uploads")
@Transactional
class LitigeAvoirTest {

    @Autowired private FactureService factures;
    @Autowired private AvoirService avoirs;
    @Autowired private JdbcTemplate jdbc;

    private String suffixe;
    private int idAdmin;
    private int idTiers;
    private int idBc;
    private int ligne; // ligne de BC : 10 commandées, 8 acceptées, PU 100, TVA 20
    private SessionUser finance1;
    private SessionUser finance2;

    @BeforeEach
    void init() {
        suffixe = UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        idAdmin = jdbc.queryForObject("SELECT id FROM \"user\" WHERE login = 'admin'", Integer.class);
        finance1 = utilisateur("fin1", Acces.FINANCE);
        finance2 = utilisateur("fin2", Acces.FINANCE);
        idTiers = fournisseur("A");
        idBc = bonCommande(idTiers, "50.00");
        ligne = ligneBc(idBc, "10", "100.00", "8");
    }

    // =================================================================== 1. Rapprochement 3 pièces

    @Test
    void factureConformePasseAPayerEtIncrementeLeFacture() {
        FactureFicheDto f = rapprocher(saisir(art(ligne, "8", "100.00")));
        assertEquals("VALIDEE_A_PAYER", f.entete().etat());
        assertTrue(f.litiges().isEmpty());
        assertEquals(0, new BigDecimal("8").compareTo(facturee(ligne)));
        assertEquals(new BigDecimal("960.00"), f.entete().totalTtc());
    }

    @Test
    void ecartDePrixDansLaToleranceEstAccepte() {
        // +2 % exactement (102) et −2 % (98) restent conformes
        assertEquals("VALIDEE_A_PAYER", rapprocher(saisir(art(ligne, "4", "102.00"))).entete().etat());
        assertEquals("VALIDEE_A_PAYER", rapprocher(saisir(art(ligne, "4", "98.00"))).entete().etat());
    }

    @Test
    void surfacturationDePrixBloqueLaFacture() {
        FactureFicheDto f = rapprocher(saisir(art(ligne, "8", "103.00")));
        assertEquals("BLOQUEE_LITIGE", f.entete().etat());
        assertEquals(1, f.entete().nbLitigesOuverts());
        LitigeDto l = f.litiges().get(0);
        assertEquals("ECART_PRIX", l.typeEcart());
        assertEquals(0, new BigDecimal("0.03").compareTo(l.ecartPrix()));
        assertNull(l.ecartQte());
        assertEquals("OUVERT", l.resolution());
        assertEquals(0, facturee(ligne).signum(), "Une facture bloquée n'entre pas dans le cumul facturé");
    }

    @Test
    void sousFacturationHorsToleranceBloqueAussi() {
        FactureFicheDto f = rapprocher(saisir(art(ligne, "8", "90.00")));
        assertEquals("BLOQUEE_LITIGE", f.entete().etat());
        assertEquals("ECART_PRIX", f.litiges().get(0).typeEcart());
    }

    @Test
    void quantiteFactureeAuDelaDeLAccepteBloque() {
        // 10 facturées pour 8 acceptées : écart 2
        FactureFicheDto f = rapprocher(saisir(art(ligne, "10", "100.00")));
        LitigeDto l = f.litiges().get(0);
        assertEquals("ECART_QUANTITE", l.typeEcart());
        assertEquals(0, new BigDecimal("2").compareTo(l.ecartQte()));
    }

    @Test
    void factureAvantToutReceptionEstEnLitigeDeQuantite() {
        int nonRecue = ligneBc(idBc, "5", "100.00", "0");
        FactureFicheDto f = rapprocher(saisir(art(nonRecue, "5", "100.00")));
        assertEquals("ECART_QUANTITE", f.litiges().get(0).typeEcart());
        assertEquals(0, new BigDecimal("5").compareTo(f.litiges().get(0).ecartQte()));
    }

    @Test
    void ecartDePrixEtDeQuantiteSurLaMemeLigne() {
        FactureFicheDto f = rapprocher(saisir(art(ligne, "10", "110.00")));
        assertEquals(1, f.litiges().size());
        assertEquals("ECART_PRIX_ET_QTE", f.litiges().get(0).typeEcart());
    }

    @Test
    void quantiteCumuleeSurPlusieursLignesEtPlusieursFactures() {
        // Deux lignes de la même facture sur la même ligne de BC : 5 + 5 = 10 > 8, un seul litige quantité
        FactureFicheDto f = rapprocher(saisir(art(ligne, "5", "100.00"), art(ligne, "5", "100.00")));
        assertEquals(1, f.litiges().size());
        assertEquals("ECART_QUANTITE", f.litiges().get(0).typeEcart());

        // Factures successives : 6 validées, puis 3 de plus dépassent les 8 acceptées
        int bc2 = bonCommande(idTiers, "0");
        int l2 = ligneBc(bc2, "10", "100.00", "8");
        assertEquals("VALIDEE_A_PAYER", rapprocher(saisir(bc2, art(l2, "6", "100.00"))).entete().etat());
        FactureFicheDto f2 = rapprocher(saisir(bc2, art(l2, "3", "100.00")));
        assertEquals(0, BigDecimal.ONE.compareTo(f2.litiges().get(0).ecartQte()));
        assertEquals("VALIDEE_A_PAYER", rapprocher(saisir(bc2, art(l2, "2", "100.00"))).entete().etat());
    }

    @Test
    void fraisAnnexesAuDelaDuPrevuOuvrentUnLitigeAutre() {
        // 51 Ar = 50 + 2 % : conforme ; une seconde facture de 10 Ar dépasse le plafond cumulé
        assertEquals("VALIDEE_A_PAYER", rapprocher(saisir(art(ligne, "4", "100.00"), frais("51.00"))).entete().etat());
        FactureFicheDto f = rapprocher(saisir(art(ligne, "4", "100.00"), frais("10.00")));
        assertEquals("AUTRE", f.litiges().get(0).typeEcart());
    }

    @Test
    void plusieursEcartsDonnentPlusieursLitiges() {
        int autre = ligneBc(idBc, "5", "200.00", "5");
        FactureFicheDto f = rapprocher(saisir(art(ligne, "10", "100.00"), art(autre, "5", "250.00"), frais("100.00")));
        assertEquals(List.of("ECART_QUANTITE", "ECART_PRIX", "AUTRE"), f.litiges().stream().map(LitigeDto::typeEcart).toList());
        assertEquals(3, f.entete().nbLitigesOuverts());
    }

    @Test
    void rapprochementSeulementDepuisSaisieEtParLaFinance() {
        int id = saisir(art(ligne, "8", "100.00"));
        SessionUser acheteur = utilisateur("ach", Acces.ACHETEUR);
        assertThrows(AccesRefuseException.class, () -> factures.rapprocher(id, acheteur));
        rapprocher(id);
        assertThrows(IllegalStateException.class, () -> factures.rapprocher(id, finance1));
    }

    // =================================================================== 2. Déblocage d'un litige

    @Test
    void deblocageReserveALaFinanceEtSeparationDesTaches() {
        int id = saisirEnLitige(art(ligne, "8", "103.00"));
        SessionUser acheteur = utilisateur("ach", Acces.ACHETEUR);
        assertThrows(AccesRefuseException.class, () -> factures.debloquer(id, new DeblocageRequest("EXCEPTION", "x"), pj(), acheteur));

        // finance1 a validé une réception de ce BC : il ne peut pas débloquer (RG-DRT-A02)
        receptionValideePar(idBc, finance1.getId());
        FactureFicheDto vue = factures.fiche(id, finance1);
        assertFalse(vue.peutDebloquer());
        assertNotNull(vue.motifInterdictionDeblocage());
        assertThrows(AccesRefuseException.class, () -> factures.debloquer(id, new DeblocageRequest("EXCEPTION", "x"), pj(), finance1));

        assertTrue(factures.fiche(id, finance2).peutDebloquer());
    }

    @Test
    void deblocageParExceptionExigeMotifEtJustificatif() {
        int id = saisirEnLitige(art(ligne, "8", "103.00"));
        assertThrows(IllegalArgumentException.class, () -> factures.debloquer(id, new DeblocageRequest("EXCEPTION", " "), pj(), finance2));
        assertThrows(IllegalArgumentException.class, () -> factures.debloquer(id, new DeblocageRequest("EXCEPTION", "Hausse acceptée"), null, finance2));
        assertThrows(IllegalArgumentException.class, () -> factures.debloquer(id, new DeblocageRequest("AUTRE_MODE", "x"), pj(), finance2));

        FactureFicheDto f = factures.debloquer(id, new DeblocageRequest("exception", "Hausse matière acceptée par la DG"), pj(), finance2);
        assertEquals("VALIDEE_A_PAYER", f.entete().etat());
        LitigeDto l = f.litiges().get(0);
        assertEquals("DEBLOQUE_EXCEPTION", l.resolution());
        assertTrue(l.motif().startsWith("prix 103.00 vs BC 100.00"), "La description de l'écart est conservée : " + l.motif());
        assertEquals("Hausse matière acceptée par la DG", l.motifResolution());
        assertNotNull(l.idDocumentJustificatif());
        assertNotNull(l.dateResolution());
        assertEquals(0, f.entete().nbLitigesOuverts());
        assertEquals(0, new BigDecimal("8").compareTo(facturee(ligne)), "Le cumul facturé est mis à jour au déblocage");
        // Plus rien à débloquer
        assertThrows(IllegalStateException.class, () -> factures.debloquer(id, new DeblocageRequest("EXCEPTION", "x"), pj(), finance2));
    }

    @Test
    void deblocageParAvoirSansAvoirImputeEstRefuse() {
        int id = saisirEnLitige(art(ligne, "8", "103.00"));
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> factures.debloquer(id, new DeblocageRequest("AVOIR", null), null, finance2));
        assertTrue(e.getMessage().contains("Aucun avoir"), e.getMessage());
    }

    @Test
    void ecartDePrixResoluParAvoirFinancierSuffisant() {
        // 8 × (110 − 100) = 80 HT, soit 96 TTC à couvrir
        int id = saisirEnLitige(art(ligne, "8", "110.00"));
        int petit = avoirFinancier("50.00");
        avoirs.imputer(petit, new ImputationRequest(id, null), finance2);
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> factures.debloquer(id, new DeblocageRequest("AVOIR", null), null, finance2));
        assertTrue(e.getMessage().contains("ne couvrent pas"), e.getMessage());

        int complement = avoirFinancier("30.00");
        avoirs.imputer(complement, new ImputationRequest(id, null), finance2);
        FactureFicheDto f = factures.debloquer(id, new DeblocageRequest("AVOIR", "Avoirs du fournisseur reçus"), null, finance2);
        assertEquals("VALIDEE_A_PAYER", f.entete().etat());
        assertEquals("RESOLU_AVOIR", f.litiges().get(0).resolution());
        assertTrue(f.litiges().get(0).motif().startsWith("prix 110.00"), f.litiges().get(0).motif());
        assertEquals("Avoirs du fournisseur reçus", f.litiges().get(0).motifResolution());
        // 1056 TTC facturés − 96 d'avoirs
        assertEquals(new BigDecimal("960.00"), f.entete().resteAPayer());
    }

    @Test
    void sousFacturationNeSeResoutPasParAvoir() {
        int id = saisirEnLitige(art(ligne, "8", "90.00"));
        avoirs.imputer(avoirFinancier("10.00"), new ImputationRequest(id, null), finance2);
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> factures.debloquer(id, new DeblocageRequest("AVOIR", null), null, finance2));
        assertTrue(e.getMessage().contains("sous le prix"), e.getMessage());
    }

    @Test
    void ecartDeQuantiteResoluParAvoirQuantite() {
        int id = saisirEnLitige(art(ligne, "10", "100.00"));
        // Un avoir financier ne couvre pas un écart de quantité
        avoirs.imputer(avoirFinancier("200.00"), new ImputationRequest(id, new BigDecimal("100.00")), finance2);
        assertThrows(IllegalStateException.class, () -> factures.debloquer(id, new DeblocageRequest("AVOIR", null), null, finance2));

        int avq = avoirQuantite(ligne, "2");
        AvoirFicheDto av = avoirs.imputer(avq, new ImputationRequest(id, null), finance2);
        assertEquals("IMPUTE", av.entete().etat());
        assertEquals(new BigDecimal("240.00"), av.entete().montantImpute(), "Un avoir QUANTITE s'impute en totalité");

        FactureFicheDto f = factures.debloquer(id, new DeblocageRequest("AVOIR", null), null, finance2);
        assertEquals("RESOLU_AVOIR", f.litiges().get(0).resolution());
        assertEquals(0, new BigDecimal("8").compareTo(facturee(ligne)), "Cumul facturé = 10 facturées − 2 avoir");
        assertEquals(new BigDecimal("860.00"), f.entete().resteAPayer()); // 1200 − 100 − 240
    }

    @Test
    void fraisExcedentairesCouvertsParAvoirFinancier() {
        // 100 HT de frais pour 50 prévus : excédent 50 HT → 60 TTC (TVA frais 20 %)
        int id = saisirEnLitige(art(ligne, "8", "100.00"), frais("100.00"));
        avoirs.imputer(avoirFinancier("50.00"), new ImputationRequest(id, null), finance2);
        assertEquals("VALIDEE_A_PAYER", factures.debloquer(id, new DeblocageRequest("AVOIR", null), null, finance2).entete().etat());
    }

    @Test
    void annulerUneFactureEnLitigeAnnuleSesLitiges() {
        int id = saisirEnLitige(art(ligne, "8", "103.00"));
        assertThrows(IllegalArgumentException.class, () -> factures.annuler(id, "", finance1));
        FactureFicheDto f = factures.annuler(id, "Facture remplacée par le fournisseur", finance1);
        assertEquals("ANNULEE", f.entete().etat());
        assertEquals("ANNULE", f.litiges().get(0).resolution());

        // Le même numéro fournisseur redevient saisissable ; une facture avec avoir imputé ne s'annule plus
        int id2 = saisirEnLitige(art(ligne, "8", "103.00"));
        avoirs.imputer(avoirFinancier("10.00"), new ImputationRequest(id2, null), finance2);
        assertThrows(IllegalStateException.class, () -> factures.annuler(id2, "x", finance1));
    }

    @Test
    void annulerUneFactureValideeRetireLeCumulFacture() {
        int id = rapprocher(saisir(art(ligne, "8", "100.00"))).entete().id();
        assertEquals(0, new BigDecimal("8").compareTo(facturee(ligne)));
        factures.annuler(id, "Doublon", finance1);
        assertEquals(0, facturee(ligne).signum());
    }

    // =================================================================== 3. Avoirs

    @Test
    void creationDAvoirsEtControles() {
        // FINANCIER : montant HT, pas de quantité ; TVA 20 % par défaut
        AvoirFicheDto fin = avoirs.creer(new AvoirRequest(idTiers, "financier", "AVF-1", null, null,
                List.of(new AvoirService.LigneRequest(null, null, null, null, new BigDecimal("100")))), finance1);
        assertEquals("FINANCIER", fin.entete().typeAvoir());
        assertEquals(new BigDecimal("120.00"), fin.entete().montantTtc());
        assertEquals("NON_IMPUTE", fin.entete().etat());
        assertThrows(IllegalArgumentException.class, () -> avoirs.creer(new AvoirRequest(idTiers, "FINANCIER", null, null, null,
                List.of(new AvoirService.LigneRequest(null, BigDecimal.ONE, null, null, new BigDecimal("10")))), finance1));
        assertThrows(IllegalArgumentException.class, () -> avoirs.creer(new AvoirRequest(idTiers, "FINANCIER", null, null, null,
                List.of(new AvoirService.LigneRequest(null, null, null, null, BigDecimal.ZERO))), finance1));

        // QUANTITE : prix et TVA repris du BC
        AvoirFicheDto q = avoirs.fiche(avoirQuantite(ligne, "3"));
        assertEquals(new BigDecimal("300.00"), q.entete().montantHt());
        assertEquals(new BigDecimal("360.00"), q.entete().montantTtc());
        assertThrows(IllegalArgumentException.class, () -> avoirs.creer(new AvoirRequest(idTiers, "QUANTITE", null, null, null,
                List.of(new AvoirService.LigneRequest(null, BigDecimal.ONE, null, null, null))), finance1));
        assertThrows(IllegalArgumentException.class, () -> avoirs.creer(new AvoirRequest(idTiers, "QUANTITE", null, null, null,
                List.of(new AvoirService.LigneRequest(ligne, BigDecimal.ONE, null, null, null),
                        new AvoirService.LigneRequest(ligne, BigDecimal.ONE, null, null, null))), finance1));
        // Ligne de BC d'un autre fournisseur, type inconnu, rôle non Finance
        int autre = fournisseur("B");
        assertThrows(IllegalArgumentException.class, () -> avoirs.creer(new AvoirRequest(autre, "QUANTITE", null, null, null,
                List.of(new AvoirService.LigneRequest(ligne, BigDecimal.ONE, null, null, null))), finance1));
        assertThrows(IllegalArgumentException.class, () -> avoirs.creer(new AvoirRequest(idTiers, "REMISE", null, null, null,
                List.of(new AvoirService.LigneRequest(null, null, null, null, BigDecimal.TEN))), finance1));
        assertThrows(AccesRefuseException.class, () -> avoirs.creer(new AvoirRequest(idTiers, "FINANCIER", null, null, null,
                List.of(new AvoirService.LigneRequest(null, null, null, null, BigDecimal.TEN))), utilisateur("ach", Acces.ACHETEUR)));
    }

    @Test
    void imputationPartielleDAvoirFinancierEtSoldeDeLaFacture() {
        int f1 = rapprocher(saisir(art(ligne, "1", "100.00"))).entete().id();   // 120 TTC
        int f2 = rapprocher(saisir(art(ligne, "1", "100.00"))).entete().id();   // 120 TTC
        int av = avoirFinancier("150.00");                                       // 180 TTC

        AvoirFicheDto a = avoirs.imputer(av, new ImputationRequest(f1, null), finance2);   // min(180, 120)
        assertEquals("PARTIELLEMENT_IMPUTE", a.entete().etat());
        assertEquals("SOLDEE", etatFacture(f1), "Un avoir qui couvre le reste solde la facture");
        assertThrows(IllegalStateException.class, () -> avoirs.imputer(av, new ImputationRequest(f1, BigDecimal.ONE), finance2));

        assertThrows(IllegalStateException.class, () -> avoirs.imputer(av, new ImputationRequest(f2, new BigDecimal("60.01")), finance2),
                "Plus que le reste de l'avoir");
        a = avoirs.imputer(av, new ImputationRequest(f2, new BigDecimal("60.00")), finance2);
        assertEquals("IMPUTE", a.entete().etat());
        assertEquals(0, a.entete().resteAImputer().signum());
        assertEquals("VALIDEE_A_PAYER", etatFacture(f2));
        assertThrows(IllegalStateException.class, () -> avoirs.imputer(av, new ImputationRequest(f2, BigDecimal.ONE), finance2));
    }

    @Test
    void avoirQuantiteSurFactureValideeReduitLeCumulFacture() {
        int id = rapprocher(saisir(art(ligne, "8", "100.00"))).entete().id();
        int avq = avoirQuantite(ligne, "3");
        avoirs.imputer(avq, new ImputationRequest(id, null), finance2);
        assertEquals(0, new BigDecimal("5").compareTo(facturee(ligne)));
        assertThrows(IllegalStateException.class, () -> avoirs.imputer(avq, new ImputationRequest(id, null), finance2),
                "Un avoir QUANTITE ne s'impute qu'une fois");
    }

    @Test
    void imputationsRefusees() {
        int id = rapprocher(saisir(art(ligne, "2", "100.00"))).entete().id();
        // Quantité d'avoir supérieure à la quantité facturée
        assertThrows(IllegalStateException.class, () -> avoirs.imputer(avoirQuantite(ligne, "3"), new ImputationRequest(id, null), finance2));
        // Article absent de la facture
        int autreLigne = ligneBc(idBc, "5", "100.00", "5");
        assertThrows(IllegalArgumentException.class, () -> avoirs.imputer(avoirQuantite(autreLigne, "1"), new ImputationRequest(id, null), finance2));
        // Fournisseur différent
        int autreTiers = fournisseur("C");
        int avAutre = avoirs.creer(new AvoirRequest(autreTiers, "FINANCIER", null, null, null,
                List.of(new AvoirService.LigneRequest(null, null, null, null, BigDecimal.TEN))), finance1).entete().id();
        assertThrows(IllegalArgumentException.class, () -> avoirs.imputer(avAutre, new ImputationRequest(id, null), finance2));
        // Montant supérieur au reste à payer : pas de remboursement fournisseur
        assertThrows(IllegalStateException.class, () -> avoirs.imputer(avoirFinancier("500.00"), new ImputationRequest(id, new BigDecimal("241.00")), finance2));
        // Facture annulée
        int annulee = saisir(art(ligne, "1", "100.00"));
        factures.annuler(annulee, "Erreur", finance1);
        assertThrows(IllegalStateException.class, () -> avoirs.imputer(avoirFinancier("10.00"), new ImputationRequest(annulee, null), finance2));
    }

    @Test
    void annulationDAvoir() {
        int av = avoirFinancier("10.00");
        assertThrows(IllegalArgumentException.class, () -> avoirs.annuler(av, " ", finance1));
        assertEquals("ANNULE", avoirs.annuler(av, "Saisi par erreur", finance1).entete().etat());
        int id = rapprocher(saisir(art(ligne, "2", "100.00"))).entete().id();
        int impute = avoirFinancier("10.00");
        avoirs.imputer(impute, new ImputationRequest(id, null), finance2);
        assertThrows(IllegalStateException.class, () -> avoirs.annuler(impute, "x", finance1));
    }

    // =================================================================== Fixtures

    private int saisir(LigneRequest... lignes) {
        return saisir(idBc, lignes);
    }

    private int saisir(int bc, LigneRequest... lignes) {
        String num = "NF-" + UUID.randomUUID().toString().substring(0, 8);
        return factures.saisir(new FactureRequest(bc, num, LocalDate.now(), LocalDate.now().plusDays(30), List.of(lignes)),
                finance1).entete().id();
    }

    private FactureFicheDto rapprocher(int idFacture) {
        return factures.rapprocher(idFacture, finance1);
    }

    private int saisirEnLitige(LigneRequest... lignes) {
        FactureFicheDto f = rapprocher(saisir(lignes));
        assertEquals("BLOQUEE_LITIGE", f.entete().etat());
        return f.entete().id();
    }

    private static LigneRequest art(int idBcLigne, String qte, String pu) {
        return new LigneRequest("ARTICLE", idBcLigne, null, new BigDecimal(qte), new BigDecimal(pu), null);
    }

    private static LigneRequest frais(String montantHt) {
        return new LigneRequest("FRAIS", null, "Transport", null, new BigDecimal(montantHt), null);
    }

    private static MockMultipartFile pj() {
        return new MockMultipartFile("justificatif", "accord.pdf", "application/pdf", "%PDF-1.4 test".getBytes());
    }

    private int avoirFinancier(String montantHt) {
        return avoirs.creer(new AvoirRequest(idTiers, "FINANCIER", null, null, null,
                List.of(new AvoirService.LigneRequest(null, null, null, new BigDecimal("20"), new BigDecimal(montantHt)))),
                finance1).entete().id();
    }

    private int avoirQuantite(int idBcLigne, String qte) {
        return avoirs.creer(new AvoirRequest(idTiers, "QUANTITE", null, null, null,
                List.of(new AvoirService.LigneRequest(idBcLigne, new BigDecimal(qte), null, null, null))), finance1).entete().id();
    }

    private BigDecimal facturee(int idBcLigne) {
        return jdbc.queryForObject("SELECT qte_facturee_cumulee FROM bon_commande_ligne WHERE id = ?", BigDecimal.class, idBcLigne);
    }

    private String etatFacture(int id) {
        return jdbc.queryForObject("SELECT etat FROM facture_fournisseur WHERE id = ?", String.class, id);
    }

    private SessionUser utilisateur(String prefixe, String role) {
        String login = prefixe + "." + suffixe.toLowerCase();
        Integer id = jdbc.queryForObject("""
                INSERT INTO "user" (login, mot_de_passe, statut, nom_complet) VALUES (?, 'x', 'ACTIF', ?) RETURNING id""",
                Integer.class, login, "Agent " + login);
        SessionUser su = new SessionUser();
        su.setId(id);
        su.setLogin(login);
        su.setRoles(List.of(role));
        return su;
    }

    private int fournisseur(String variante) {
        return jdbc.queryForObject("INSERT INTO tiers (code, type, raison_sociale) VALUES (?, 'FOURNISSEUR', ?) RETURNING id",
                Integer.class, "FRS-LIT-" + variante + suffixe, "Fournisseur litige " + variante + " " + suffixe);
    }

    private int bonCommande(int tiers, String fraisHt) {
        String cle = suffixe + "-" + UUID.randomUUID().toString().substring(0, 4);
        int unite = jdbc.queryForObject("SELECT id FROM unite_orga ORDER BY id LIMIT 1", Integer.class);
        int depot = jdbc.queryForObject("SELECT id FROM depot ORDER BY id LIMIT 1", Integer.class);
        int cf = jdbc.queryForObject("""
                INSERT INTO consultation (reference, objet, id_unite_imputation, exercice, nature_budget, id_acheteur,
                                          mode, w_prix, w_delai, w_paiement, w_qualite, derogation, motif_derogation,
                                          justification_derogation, etat)
                VALUES (?, 'Consultation test litige', ?, 2026, 'APPROVISIONNEMENT', ?, 'GLOBAL', 40, 30, 15, 15,
                        true, 'FOURNISSEUR_UNIQUE', 'Test', 'ARBITREE') RETURNING id""",
                Integer.class, "CF-L-" + cle, unite, idAdmin);
        int pf = jdbc.queryForObject("""
                INSERT INTO proforma (id_consultation, id_tiers, ref_devis, date_devis, delai_livraison, delai_paiement,
                                      note_qualite, montant_total_ht, montant_total_ttc)
                VALUES (?, ?, 'DEV-L', CURRENT_DATE, 5, 30, 12, 1000, 1200) RETURNING id""", Integer.class, cf, tiers);
        int dec = jdbc.queryForObject("""
                INSERT INTO decision_arbitrage (id_consultation, id_proforma, choix, derogation_approuvee, motif,
                                                montant_ht, id_user)
                VALUES (?, ?, 'RECOMMANDE', true, 'Test', 1000, ?) RETURNING id""", Integer.class, cf, pf, idAdmin);
        return jdbc.queryForObject("""
                INSERT INTO bon_commande (reference, id_tiers, id_decision, id_consultation, id_depot, id_unite_imputation,
                                          exercice, montant_ht, montant_tva, montant_ttc, montant_engage_ht, id_acheteur,
                                          frais_annexes_ht, etat)
                VALUES (?, ?, ?, ?, ?, ?, 2026, 1000, 200, 1200, 1000, ?, ?, 'PARTIELLEMENT_RECU') RETURNING id""",
                Integer.class, "BC-L-" + cle, tiers, dec, cf, depot, unite, idAdmin, new BigDecimal(fraisHt));
    }

    private int ligneBc(int bc, String qteCommandee, String pu, String qteAcceptee) {
        String sku = "SKU-L-" + UUID.randomUUID().toString().substring(0, 8);
        int famille = jdbc.queryForObject("INSERT INTO famille_article (code, libelle) VALUES (?, 'F') RETURNING id", Integer.class, "FAM-" + sku);
        int um = jdbc.queryForObject("INSERT INTO unite_mesure (code, libelle) VALUES (?, 'pièce') RETURNING id", Integer.class, "U-" + sku);
        int article = jdbc.queryForObject("""
                INSERT INTO article (sku, libelle, id_famille, categorie, id_unite_base)
                VALUES (?, 'Article litige', ?, 'FOURNITURE', ?) RETURNING id""", Integer.class, sku, famille, um);
        BigDecimal q = new BigDecimal(qteCommandee), p = new BigDecimal(pu);
        return jdbc.queryForObject("""
                INSERT INTO bon_commande_ligne (id_bc, id_article, id_unite, qte_commandee, prix_unitaire_ht, taux_tva,
                                                montant_ht, qte_acceptee_cumulee)
                VALUES (?, ?, ?, ?, ?, 20, ?, ?) RETURNING id""", Integer.class, bc, article, um, q, p, q.multiply(p),
                new BigDecimal(qteAcceptee));
    }

    private void receptionValideePar(int bc, int idUser) {
        int depot = jdbc.queryForObject("SELECT id_depot FROM bon_commande WHERE id = ?", Integer.class, bc);
        jdbc.update("""
                INSERT INTO reception (reference, id_bc, id_depot, num_bl, etat, stock_impacte, id_magasinier, date_validation)
                VALUES (?, ?, ?, 'BL-L', 'VALIDEE', true, ?, now())""", "BR-L-" + suffixe, bc, depot, idUser);
    }
}
