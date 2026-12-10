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
import s5.itu.projetgestion.service.approvisionnement.paiement.PaiementService;
import s5.itu.projetgestion.service.approvisionnement.paiement.PaiementService.AffectationRequest;
import s5.itu.projetgestion.service.approvisionnement.paiement.PaiementService.FacturePayableVue;
import s5.itu.projetgestion.service.approvisionnement.paiement.PaiementService.PaiementFicheDto;
import s5.itu.projetgestion.service.approvisionnement.paiement.PaiementService.PaiementRequest;
import s5.itu.projetgestion.service.approvisionnement.port.FacturePaiementPort;

/**
 * Sprint 3 P3 — PaiementService (C8) : paiement partiel et groupé, reste à payer, RG-PAY-01..05,
 * séparation saisie facture / déblocage litige / paiement (RG-DRT-A02 n°3) et garde anti-fraude RIB.
 */
@SpringBootTest
@Transactional
class PaiementServiceTest {

    @Autowired private PaiementService service;
    @Autowired private FacturePaiementPort facturePort;
    @Autowired private JdbcTemplate jdbc;

    private String suffixe;
    private int idTiers;
    private int idBc;
    private int idAdmin;
    private SessionUser finance1;
    private SessionUser finance2;

    @BeforeEach
    void init() {
        suffixe = UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        idAdmin = jdbc.queryForObject("SELECT id FROM \"user\" WHERE login = 'admin'", Integer.class);
        finance1 = creerAgentFinance("fin1");
        finance2 = creerAgentFinance("fin2");
        idTiers = creerFournisseur("A");
        idBc = creerBonCommande(idTiers);
    }

    // ------------------------------------------------------------------ RG-PAY-01..05

    @Test
    void paiementGroupePartielPuisSoldeDesFactures() {
        int f1 = creerFacture(idTiers, "1200.00", "VALIDEE_A_PAYER", finance1.getId());
        int f2 = creerFacture(idTiers, "600.00", "VALIDEE_A_PAYER", finance1.getId());

        PaiementFicheDto p1 = service.enregistrer(paiement(idTiers, "CHEQUE", "1000.00",
                aff(f1, "700.00"), aff(f2, "300.00")), finance2);

        assertTrue(p1.entete().reference().startsWith("PAY-"), p1.entete().reference());
        assertEquals(2, p1.entete().nbFactures());
        assertEquals(new BigDecimal("500.00"), facturePort.resteAPayer(f1));
        assertEquals(new BigDecimal("300.00"), facturePort.resteAPayer(f2));
        assertEquals("PARTIELLEMENT_PAYEE", etat(f1));
        assertEquals("PARTIELLEMENT_PAYEE", etat(f2));

        service.enregistrer(paiement(idTiers, "ESPECES", "800.00", aff(f1, "500.00"), aff(f2, "300.00")), finance2);

        assertEquals("SOLDEE", etat(f1));
        assertEquals("SOLDEE", etat(f2));
        assertEquals(0, facturePort.resteAPayer(f1).signum());
        assertTrue(facturePort.facturesPayables(idTiers).isEmpty(), "Une facture soldée n'est plus payable");
        assertEquals(List.of("PARTIELLEMENT_PAYEE", "SOLDEE"), jdbc.queryForList("""
                SELECT etat_apres FROM histo_etat WHERE type_entite = 'FACTURE_FOURNISSEUR' AND id_entite = ?
                ORDER BY id""", String.class, f1));
    }

    @Test
    void sommeDesAffectationsDoitEgalerLeMontant() {
        int f1 = creerFacture(idTiers, "1200.00", "VALIDEE_A_PAYER", finance1.getId());
        int f2 = creerFacture(idTiers, "600.00", "VALIDEE_A_PAYER", finance1.getId());
        assertThrows(IllegalArgumentException.class, () -> service.enregistrer(
                paiement(idTiers, "CHEQUE", "1000.00", aff(f1, "700.00"), aff(f2, "200.00")), finance2));
        assertThrows(IllegalArgumentException.class, () -> service.enregistrer(
                paiement(idTiers, "CHEQUE", "700.00", aff(f1, "700.00"), aff(f1, "0.00")), finance2));
        assertThrows(IllegalArgumentException.class, () -> service.enregistrer(
                paiement(idTiers, "CHEQUE", "100.001", aff(f1, "100.001")), finance2));
    }

    @Test
    void resteAPayerDeduitLesAvoirsEtInterditUnResteNegatif() {
        int f1 = creerFacture(idTiers, "1200.00", "VALIDEE_A_PAYER", finance1.getId());
        imputerAvoirFinancier(f1, "200.00");
        assertEquals(new BigDecimal("1000.00"), facturePort.resteAPayer(f1));

        assertThrows(IllegalStateException.class, () -> service.enregistrer(
                paiement(idTiers, "CHEQUE", "1000.01", aff(f1, "1000.01")), finance2));

        service.enregistrer(paiement(idTiers, "CHEQUE", "1000.00", aff(f1, "1000.00")), finance2);
        assertEquals("SOLDEE", etat(f1));
    }

    @Test
    void factureNonPayableOuDUnAutreFournisseurRefusee() {
        int saisie = creerFacture(idTiers, "500.00", "SAISIE", finance1.getId());
        int litige = creerFacture(idTiers, "500.00", "BLOQUEE_LITIGE", finance1.getId());
        int autreTiers = creerFournisseur("B");
        int autre = creerFacture(autreTiers, "500.00", "VALIDEE_A_PAYER", finance1.getId(), creerBonCommande(autreTiers));

        assertThrows(IllegalStateException.class, () -> service.enregistrer(
                paiement(idTiers, "CHEQUE", "100.00", aff(saisie, "100.00")), finance2));
        assertThrows(IllegalStateException.class, () -> service.enregistrer(
                paiement(idTiers, "CHEQUE", "100.00", aff(litige, "100.00")), finance2));
        assertThrows(IllegalArgumentException.class, () -> service.enregistrer(
                paiement(idTiers, "CHEQUE", "100.00", aff(autre, "100.00")), finance2));
    }

    @Test
    void seulLeRoleFinancePeutPayer() {
        int f1 = creerFacture(idTiers, "500.00", "VALIDEE_A_PAYER", finance1.getId());
        SessionUser acheteur = new SessionUser();
        acheteur.setId(idAdmin);
        acheteur.setRoles(List.of(Acces.ACHETEUR, Acces.ADMIN));
        assertThrows(AccesRefuseException.class, () -> service.enregistrer(
                paiement(idTiers, "CHEQUE", "100.00", aff(f1, "100.00")), acheteur));
    }

    @Test
    void virementImpossibleSansRibActif() {
        int f1 = creerFacture(idTiers, "500.00", "VALIDEE_A_PAYER", finance1.getId());
        assertThrows(IllegalStateException.class, () -> service.enregistrer(
                paiement(idTiers, "VIREMENT", "100.00", aff(f1, "100.00")), finance2));
    }

    // ------------------------------------------------------------------ RG-DRT-A02 n°3

    @Test
    void auteurSaisieEtDebloqueurDuLitigeNePeutPasPayer() {
        int f1 = creerFacture(idTiers, "500.00", "VALIDEE_A_PAYER", finance1.getId());
        debloquerLitige(f1, finance1.getId());

        assertFalse(facturePort.peutEnregistrerPaiement(f1, finance1.getId()));
        assertThrows(AccesRefuseException.class, () -> service.enregistrer(
                paiement(idTiers, "CHEQUE", "100.00", aff(f1, "100.00")), finance1));
        FacturePayableVue vue = service.facturesPayables(idTiers, finance1).get(0);
        assertFalse(vue.payableParMoi());
        assertNotNull(vue.motifBlocage());

        assertTrue(facturePort.peutEnregistrerPaiement(f1, finance2.getId()));
        service.enregistrer(paiement(idTiers, "CHEQUE", "100.00", aff(f1, "100.00")), finance2);
    }

    @Test
    void conditionEtStricteSaisieParUnDeblocageParLAutre() {
        int f1 = creerFacture(idTiers, "500.00", "VALIDEE_A_PAYER", finance1.getId());
        debloquerLitige(f1, finance2.getId());

        assertTrue(facturePort.peutEnregistrerPaiement(f1, finance1.getId()));
        assertTrue(facturePort.peutEnregistrerPaiement(f1, finance2.getId()));
        service.enregistrer(paiement(idTiers, "CHEQUE", "500.00", aff(f1, "500.00")), finance1);
        assertEquals("SOLDEE", etat(f1));
    }

    // ------------------------------------------------------------------ Garde anti-fraude RIB

    @Test
    void agentAyantSaisiLeRibRecemmentNePeutPasPayerCeFournisseur() {
        int f1 = creerFacture(idTiers, "500.00", "VALIDEE_A_PAYER", idAdmin);
        creerRib(idTiers, finance1.getId(), 2);

        assertNotNull(service.motifBlocageRib(idTiers, finance1.getId()));
        assertThrows(AccesRefuseException.class, () -> service.enregistrer(
                paiement(idTiers, "VIREMENT", "100.00", aff(f1, "100.00")), finance1));
        assertFalse(service.facturesPayables(idTiers, finance1).get(0).payableParMoi());

        PaiementFicheDto ok = service.enregistrer(paiement(idTiers, "VIREMENT", "100.00", aff(f1, "100.00")), finance2);
        assertEquals("VIREMENT", ok.entete().mode());
    }

    @Test
    void gardeRibLeveeApresLeDelai() {
        int f1 = creerFacture(idTiers, "500.00", "VALIDEE_A_PAYER", idAdmin);
        creerRib(idTiers, finance1.getId(), 31);

        assertNull(service.motifBlocageRib(idTiers, finance1.getId()));
        service.enregistrer(paiement(idTiers, "VIREMENT", "100.00", aff(f1, "100.00")), finance1);
    }

    @Test
    void gardeRibInactiveQuandIlNyAQuUnSeulAgentFinance() {
        int f1 = creerFacture(idTiers, "500.00", "VALIDEE_A_PAYER", idAdmin);
        creerRib(idTiers, finance1.getId(), 0);
        jdbc.update("""
                UPDATE "user" SET statut = 'DESACTIVE' WHERE id <> ? AND id IN (
                    SELECT ur.id_user FROM user_role ur JOIN role r ON r.id = ur.id_role WHERE r.libelle = 'Finance')""",
                finance1.getId());

        assertNull(service.motifBlocageRib(idTiers, finance1.getId()));
        service.enregistrer(paiement(idTiers, "VIREMENT", "100.00", aff(f1, "100.00")), finance1);
    }

    // ------------------------------------------------------------------ Fixtures

    private static AffectationRequest aff(int idFacture, String montant) {
        return new AffectationRequest(idFacture, new BigDecimal(montant));
    }

    private static PaiementRequest paiement(int idTiers, String mode, String montant, AffectationRequest... affs) {
        return new PaiementRequest(idTiers, mode, "REF-BANQUE", LocalDate.now(), new BigDecimal(montant),
                "Test paiement", List.of(affs));
    }

    private String etat(int idFacture) {
        return jdbc.queryForObject("SELECT etat FROM facture_fournisseur WHERE id = ?", String.class, idFacture);
    }

    private SessionUser creerAgentFinance(String prefixe) {
        String login = prefixe + "." + suffixe.toLowerCase();
        Integer id = jdbc.queryForObject("""
                INSERT INTO "user" (login, mot_de_passe, statut, nom_complet) VALUES (?, 'x', 'ACTIF', ?) RETURNING id""",
                Integer.class, login, "Agent " + login);
        jdbc.update("INSERT INTO user_role (id_user, id_role) SELECT ?, id FROM role WHERE libelle = 'Finance' LIMIT 1", id);
        SessionUser su = new SessionUser();
        su.setId(id);
        su.setLogin(login);
        su.setRoles(List.of(Acces.FINANCE));
        return su;
    }

    private int creerFournisseur(String variante) {
        return jdbc.queryForObject("""
                INSERT INTO tiers (code, type, raison_sociale) VALUES (?, 'FOURNISSEUR', ?) RETURNING id""",
                Integer.class, "FRS-PAY-" + variante + suffixe, "Fournisseur paiement " + variante + " " + suffixe);
    }

    private int creerBonCommande(int tiers) {
        String cle = suffixe + "-" + tiers;
        int unite = jdbc.queryForObject("SELECT id FROM unite_orga ORDER BY id LIMIT 1", Integer.class);
        int depot = jdbc.queryForObject("SELECT id FROM depot ORDER BY id LIMIT 1", Integer.class);
        int cf = jdbc.queryForObject("""
                INSERT INTO consultation (reference, objet, id_unite_imputation, exercice, nature_budget, id_acheteur,
                                          mode, w_prix, w_delai, w_paiement, w_qualite, derogation, motif_derogation,
                                          justification_derogation, etat)
                VALUES (?, 'Consultation test paiement', ?, 2026, 'APPROVISIONNEMENT', ?, 'GLOBAL', 40, 30, 15, 15,
                        true, 'FOURNISSEUR_UNIQUE', 'Test', 'ARBITREE') RETURNING id""",
                Integer.class, "CF-T-" + cle, unite, idAdmin);
        int pf = jdbc.queryForObject("""
                INSERT INTO proforma (id_consultation, id_tiers, ref_devis, date_devis, delai_livraison, delai_paiement,
                                      note_qualite, montant_total_ht, montant_total_ttc)
                VALUES (?, ?, 'DEV-T', CURRENT_DATE, 5, 30, 12, 5000, 6000) RETURNING id""", Integer.class, cf, tiers);
        int dec = jdbc.queryForObject("""
                INSERT INTO decision_arbitrage (id_consultation, id_proforma, choix, derogation_approuvee, motif,
                                                montant_ht, id_user)
                VALUES (?, ?, 'RECOMMANDE', true, 'Test', 5000, ?) RETURNING id""", Integer.class, cf, pf, idAdmin);
        return jdbc.queryForObject("""
                INSERT INTO bon_commande (reference, id_tiers, id_decision, id_consultation, id_depot, id_unite_imputation,
                                          exercice, montant_ht, montant_tva, montant_ttc, montant_engage_ht, id_acheteur,
                                          etat)
                VALUES (?, ?, ?, ?, ?, ?, 2026, 5000, 1000, 6000, 5000, ?, 'RECU') RETURNING id""",
                Integer.class, "BC-T-" + cle, tiers, dec, cf, depot, unite, idAdmin);
    }

    private int creerFacture(int tiers, String ttc, String etat, int idUserSaisie) {
        return creerFacture(tiers, ttc, etat, idUserSaisie, idBc);
    }

    private int creerFacture(int tiers, String ttc, String etat, int idUserSaisie, int bc) {
        String num = "NF-" + UUID.randomUUID().toString().substring(0, 8);
        return jdbc.queryForObject("""
                INSERT INTO facture_fournisseur (reference, id_tiers, id_bc, numero_fournisseur, date_facture,
                                                 date_echeance, total_ht, total_tva, total_ttc, etat, id_user_saisie)
                VALUES (?, ?, ?, ?, CURRENT_DATE, CURRENT_DATE + 30, ?, 0, ?, ?, ?) RETURNING id""",
                Integer.class, "FAC-T-" + num, tiers, bc, num, new BigDecimal(ttc), new BigDecimal(ttc), etat,
                idUserSaisie);
    }

    private void debloquerLitige(int idFacture, int idUser) {
        jdbc.update("""
                INSERT INTO litige_facture (id_facture, type_ecart, resolution, motif, id_user, date_resolution)
                VALUES (?, 'ECART_PRIX', 'DEBLOQUE_EXCEPTION', 'Exception motivée (test)', ?, now())""",
                idFacture, idUser);
    }

    private void imputerAvoirFinancier(int idFacture, String montant) {
        BigDecimal m = new BigDecimal(montant);
        int idAvoir = jdbc.queryForObject("""
                INSERT INTO avoir_fournisseur (reference, id_tiers, type_avoir, montant_ht, montant_tva, montant_ttc,
                                               etat, id_user)
                VALUES (?, ?, 'FINANCIER', ?, 0, ?, 'IMPUTE', ?) RETURNING id""",
                Integer.class, "AV-T-" + suffixe, idTiers, m, m, idAdmin);
        jdbc.update("INSERT INTO avoir_affectation (id_avoir, id_facture, montant, id_user) VALUES (?, ?, ?, ?)",
                idAvoir, idFacture, m, idAdmin);
    }

    private void creerRib(int tiers, int idUserSaisie, int ilYAJours) {
        jdbc.update("""
                INSERT INTO coordonnees_bancaires_tiers (id_tiers, banque, titulaire, iban, date_debut, actif,
                                                         id_user_saisie, date_saisie)
                VALUES (?, 'Banque test', 'Titulaire test', 'MG4600001000099', CURRENT_DATE - ?, true, ?,
                        now() - make_interval(days => ?))""",
                tiers, ilYAJours, idUserSaisie, ilYAJours);
    }
}
