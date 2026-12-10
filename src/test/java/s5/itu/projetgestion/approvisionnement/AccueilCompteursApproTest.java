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
import s5.itu.projetgestion.repository.auth.UserRepository;
import s5.itu.projetgestion.service.approvisionnement.demande.DemandeAchatService;
import s5.itu.projetgestion.service.approvisionnement.socle.ApproAccueilService;
import s5.itu.projetgestion.service.approvisionnement.socle.ApproAccueilService.CompteurDto;

/**
 * Sprint 3 P1 : compteurs « à faire » Approvisionnement de l'accueil (GET /api/appro/accueil/compteurs).
 * Chaque acteur ne voit que son travail, et la séparation des tâches (RG-DRT-A02) s'applique aussi aux compteurs.
 * S'appuie sur appro-seed.sql (comptes démo, BC de reprise). Chaque test est annulé en fin d'exécution.
 */
@SpringBootTest
@Transactional
class AccueilCompteursApproTest {

    private static final int UNITE_DEV = 6; // DEP-DEV

    @Autowired private ApproAccueilService service;
    @Autowired private DemandeAchatService demandeService;
    @Autowired private UserRepository userRepo;
    @Autowired private JdbcTemplate jdbc;

    private int idArticle;

    @BeforeEach
    void creerArticle() {
        String s = UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        int idFamille = jdbc.queryForObject("INSERT INTO famille_article (code, libelle) VALUES (?, 'F') RETURNING id", Integer.class, "FAM-" + s);
        int idUnite = jdbc.queryForObject("INSERT INTO unite_mesure (code, libelle) VALUES (?, 'U') RETURNING id", Integer.class, "U-" + s);
        idArticle = jdbc.queryForObject("""
                INSERT INTO article (sku, libelle, id_famille, categorie, id_unite_base)
                VALUES (?, 'Article compteur test', ?, 'FOURNITURE', ?) RETURNING id""", Integer.class, "SKU-" + s, idFamille, idUnite);
    }

    @Test
    void daSoumiseCompteePourLeN1JamaisPourLeDemandeur() {
        long n1Avant = nombre("dsi", "DA_A_VALIDER");
        long demandeurAvant = nombre("manager.dev", "DA_A_VALIDER");

        creerEtSoumettre(su("manager.dev"));

        assertEquals(n1Avant + 1, nombre("dsi", "DA_A_VALIDER"));
        assertEquals(demandeurAvant, nombre("manager.dev", "DA_A_VALIDER"), "RG-DRT-A02 n°1 : jamais sa propre DA");
        CompteurDto c = compteur("dsi", "DA_A_VALIDER");
        assertEquals("/appro/demandes?onglet=a-valider", c.lien());
    }

    @Test
    void daValideeCompteeATraiterPourLesAchatsPasPourLeControleQualite() {
        DemandeAchatFicheDto da = creerEtSoumettre(su("manager.dev"));
        long avant = nombre("acheteur", "DA_A_TRAITER");
        demandeService.validerN1(da.id(), null, su("dsi"));

        assertEquals(avant + 1, nombre("acheteur", "DA_A_TRAITER"));
        assertEquals(avant + 1, nombre("magasinier", "DA_A_TRAITER"));
        assertNull(compteur("cq", "DA_A_TRAITER"));
    }

    @Test
    void daServieSurStockCompteeAConfirmerPourSonSeulDemandeur() {
        DemandeAchatFicheDto da = creerEtSoumettre(su("manager.dev"));
        jdbc.update("UPDATE demande_achat SET etat = 'SERVIE_STOCK' WHERE id = ?", da.id());

        assertEquals(1, nombre("manager.dev", "DA_A_CONFIRMER"));
        assertEquals(0, nombre("dsi", "DA_A_CONFIRMER"));
    }

    @Test
    void avisFinanceReserveAuTitulaireDuPosteDafPasAuComptable() {
        jdbc.update("UPDATE consultation SET etat = 'EN_ATTENTE_FINANCE' WHERE reference = 'CF-REPRISE-2026'");

        assertTrue(nombre("finance.daf", "AVIS_FINANCE") >= 1);
        assertNull(compteur("comptable", "AVIS_FINANCE"), "poste_daf = 2 : le comptable (rôle Finance) n'émet pas l'avis");
        assertNull(compteur("acheteur", "AVIS_FINANCE"));
    }

    @Test
    void arbitrageReserveAuTitulaireDuPosteDg() {
        jdbc.update("UPDATE consultation SET etat = 'EN_ATTENTE_DG' WHERE reference = 'CF-REPRISE-2026'");

        assertTrue(nombre("dg", "ARBITRAGE_DG") >= 1);
        assertNull(compteur("resp.appro", "ARBITRAGE_DG"));
    }

    @Test
    void bcAValiderJamaisCompteASonPropreAcheteur() {
        // RG-DRT-A02 n°4 : l'auteur de l'achat ne valide pas le BC qui en est issu
        jdbc.update("UPDATE bon_commande SET etat = 'BROUILLON', montant_engage_ht = 0 WHERE reference = 'BC-REPRISE-2026'");
        long autre = nombre("resp.appro", "BC_A_VALIDER");
        assertTrue(autre >= 1);

        int idResp = userRepo.findByLogin("resp.appro").orElseThrow().getId();
        jdbc.update("UPDATE bon_commande SET id_acheteur = ? WHERE reference = 'BC-REPRISE-2026'", idResp);
        assertEquals(autre - 1, nombre("resp.appro", "BC_A_VALIDER"));
        assertNull(compteur("acheteur", "BC_A_VALIDER"), "seul le ResponsableAppro valide les BC");
    }

    @Test
    void bcDeRepriseNeSontPasProposesALaReception() {
        assertEquals(0, nombre("magasinier", "BC_A_RECEPTIONNER"));
    }

    @Test
    void seulsLesCompteursNonNulsSontRenvoyes() {
        for (String login : List.of("acheteur", "resp.appro", "magasinier", "cq", "comptable", "finance.daf", "dg", "manager.dev")) {
            for (CompteurDto c : service.compteurs(su(login))) {
                assertTrue(c.nombre() > 0, login + " " + c.cle());
                assertTrue(c.lien().startsWith("/appro/"), c.lien());
            }
        }
    }

    // ------------------------------------------------------------------ utilitaires

    @Test
    void validationsListeesSurLAccueilAvecLeMemePerimetreQueLesCompteurs() {
        DemandeAchatFicheDto da = creerEtSoumettre(su("manager.dev"));
        assertTrue(aValider("dsi", "DA").contains("/appro/demandes/" + da.id()), "le N+1 voit la DA");
        assertFalse(aValider("manager.dev", "DA").contains("/appro/demandes/" + da.id()), "RG-DRT-A02 n°1");

        jdbc.update("UPDATE bon_commande SET etat = 'BROUILLON', montant_engage_ht = 0 WHERE reference = 'BC-REPRISE-2026'");
        int idBc = jdbc.queryForObject("SELECT id FROM bon_commande WHERE reference = 'BC-REPRISE-2026'", Integer.class);
        assertTrue(aValider("resp.appro", "BC").contains("/appro/commandes/" + idBc));
        assertTrue(aValider("acheteur", "BC").isEmpty(), "seul le ResponsableAppro valide les BC");
        jdbc.update("UPDATE bon_commande SET id_acheteur = ? WHERE id = ?", userRepo.findByLogin("resp.appro").orElseThrow().getId(), idBc);
        assertFalse(aValider("resp.appro", "BC").contains("/appro/commandes/" + idBc), "RG-DRT-A02 n°4");

        int idCf = jdbc.queryForObject("SELECT id FROM consultation WHERE reference = 'CF-REPRISE-2026'", Integer.class);
        jdbc.update("UPDATE consultation SET etat = 'EN_ATTENTE_FINANCE' WHERE id = ?", idCf);
        assertTrue(aValider("finance.daf", "AVIS_FINANCE").contains("/appro/consultations/" + idCf));
        assertTrue(aValider("comptable", "AVIS_FINANCE").isEmpty(), "poste_daf seulement");
        jdbc.update("UPDATE consultation SET etat = 'EN_ATTENTE_DG' WHERE id = ?", idCf);
        assertTrue(aValider("dg", "ARBITRAGE_DG").contains("/appro/consultations/" + idCf));
        assertTrue(aValider("resp.appro", "ARBITRAGE_DG").isEmpty());

        // Même nombre d'objets que le compteur (dans la limite par type)
        for (String login : List.of("dsi", "resp.appro", "dg", "finance.daf")) {
            assertEquals(Math.min(nombre(login, "DA_A_VALIDER"), ApproAccueilService.MAX_PAR_TYPE), aValider(login, "DA").size(), login);
        }
    }

    private List<String> aValider(String login, String type) {
        return service.validations(su(login)).stream().filter(v -> type.equals(v.type())).map(ApproAccueilService.ValidationDto::lien).toList();
    }

    private DemandeAchatFicheDto creerEtSoumettre(SessionUser demandeur) {
        DemandeAchatRequest req = new DemandeAchatRequest("HORS_MATIERE_PREMIERE", UNITE_DEV, null, LocalDate.now().plusDays(10),
                "Besoin test compteurs",
                List.of(new DemandeAchatRequest.LigneRequest(idArticle, null, new BigDecimal("20"), null, null)));
        DemandeAchatFicheDto brouillon = demandeService.creerBrouillon(req, demandeur);
        return demandeService.soumettre(brouillon.id(), demandeur);
    }

    private CompteurDto compteur(String login, String cle) {
        return service.compteurs(su(login)).stream().filter(c -> c.cle().equals(cle)).findFirst().orElse(null);
    }

    private long nombre(String login, String cle) {
        CompteurDto c = compteur(login, cle);
        return c == null ? 0 : c.nombre();
    }

    private SessionUser su(String login) {
        return SessionUser.from(userRepo.findByLogin(login).orElseThrow());
    }
}
