package s5.itu.projetgestion.approvisionnement;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import s5.itu.projetgestion.config.SessionKeys;
import s5.itu.projetgestion.dto.auth.SessionUser;
import s5.itu.projetgestion.config.GlobalExceptionHandler;
import s5.itu.projetgestion.repository.auth.UserRepository;
import s5.itu.projetgestion.repository.reporting.IndicateurRepository;
import s5.itu.projetgestion.service.reporting.AccueilService;

/**
 * Sprint 3 P1 : non-régression du socle SIRH après l'ajout du module Approvisionnement
 * (checklist §3 du cahier : budgets par nature, délégations scopées sur l'accueil, 409, cloisonnement RH,
 * sélecteur d'employés non confidentiel). Chaque test est annulé en fin d'exécution.
 *  @author DirkLeBg
 */
@SpringBootTest
@Transactional
class NonRegressionSirhTest {

    private static final int EXERCICE = 2026;

    @Autowired private WebApplicationContext wac;
    @Autowired private IndicateurRepository indicateurs;
    @Autowired private AccueilService accueilService;
    @Autowired private UserRepository userRepo;
    @Autowired private JdbcTemplate jdbc;
    private final ObjectMapper json = new ObjectMapper();
    private MockMvc mvc;

    @BeforeEach
    void init() {
        mvc = MockMvcBuilders.webAppContextSetup(wac).build();
    }

    // ------------------------------------------------------------------ §3.1 Budgets & reporting RH

    @Test
    void pilotageRhNAdditionneQueLesBudgetsRh() {
        BigDecimal rh = jdbc.queryForObject(
                "SELECT COALESCE(SUM(montant), 0) FROM budget_unite WHERE exercice = ? AND nature = 'RH'", BigDecimal.class, EXERCICE);
        BigDecimal toutesNatures = jdbc.queryForObject(
                "SELECT COALESCE(SUM(montant), 0) FROM budget_unite WHERE exercice = ?", BigDecimal.class, EXERCICE);
        assertTrue(toutesNatures.compareTo(rh) > 0, "Le jeu de données doit contenir des budgets non RH");
        assertEquals(0, rh.compareTo(indicateurs.budgetTotal(EXERCICE)));
    }

    @Test
    void budgetParUniteNePlantePasQuandUneUniteADeuxNatures() {
        // DEP-DEV a un budget RH et un budget APPROVISIONNEMENT : sans filtre nature, « more than one row returned by a subquery »
        Integer idDev = jdbc.queryForObject("SELECT id FROM unite_orga WHERE code = 'DEP-DEV'", Integer.class);
        BigDecimal rhDev = jdbc.queryForObject(
                "SELECT montant FROM budget_unite WHERE id_unite_orga = ? AND exercice = ? AND nature = 'RH'", BigDecimal.class, idDev, EXERCICE);
        assertEquals(2, jdbc.queryForObject(
                "SELECT count(*) FROM budget_unite WHERE id_unite_orga = ? AND exercice = ?", Integer.class, idDev, EXERCICE));

        var lignes = assertDoesNotThrow(() -> indicateurs.parUnite(EXERCICE));
        var dev = lignes.stream().filter(l -> idDev.equals(l.getIdUnite())).findFirst().orElseThrow();
        assertEquals(0, rhDev.compareTo(dev.getBudget()));
    }

    // ------------------------------------------------------------------ §3.2 Délégations sur l'accueil

    @Test
    void accueilAfficheLePerimetreDesDelegationsRecues() {
        int idDsi = userRepo.findByLogin("dsi").orElseThrow().getId();
        int idManager = userRepo.findByLogin("manager.dev").orElseThrow().getId();
        jdbc.update("""
                INSERT INTO delegation (id_user_delegant, id_user_delegue, date_debut, date_fin, perimetre)
                VALUES (?, ?, ?, ?, 'APPROVISIONNEMENT')""", idDsi, idManager, LocalDate.now(), LocalDate.now().plusDays(3));

        List<String> recues = accueilService.accueil(su("manager.dev")).delegationsRecues();
        assertTrue(recues.stream().anyMatch(d -> d.contains("(APPROVISIONNEMENT)")), recues.toString());
    }

    // ------------------------------------------------------------------ §3.3 Conflits -> 409

    @Test
    void conflitsDeVersionEtDIntegriteRenvoient409() {
        GlobalExceptionHandler h = new GlobalExceptionHandler();
        assertEquals(HttpStatus.CONFLICT, h.conflitVersion(new ObjectOptimisticLockingFailureException(Object.class, 1)).getStatusCode());
        assertEquals(HttpStatus.CONFLICT, h.integrite(new DataIntegrityViolationException("doublon")).getStatusCode());
        assertEquals(HttpStatus.CONFLICT, h.regle(new IllegalStateException("etat")).getStatusCode());
    }

    // ------------------------------------------------------------------ §3.5 Cloisonnement des contrats (RG-DRT-A05)

    @Test
    void contratsReservesAuxRhEtAuDg() throws Exception {
        List<String> urls = List.of("/api/rh/contrats/employe/1", "/api/rh/contrats/1", "/api/rh/contrats/echeances");
        for (String role : List.of("Acheteur", "ResponsableAppro", "Magasinier", "ControleurQualite", "Manager", "Employe")) {
            for (String url : urls) {
                assertEquals(403, appel(get(url), role).getStatus(), role + " " + url);
            }
        }
        for (String role : List.of("RH", "DG")) {
            for (String url : urls) {
                assertNotEquals(403, appel(get(url), role).getStatus(), role + " " + url);
            }
        }
    }

    // ------------------------------------------------------------------ §3.6 Sélecteur d'employés non confidentiel

    @Test
    void selecteurEmployesNExposeQueQuatreChamps() throws Exception {
        MockHttpServletResponse r = appel(get("/api/appro/referentiels/employes-options"), "Magasinier");
        assertEquals(200, r.getStatus());
        JsonNode liste = json.readTree(r.getContentAsString());
        assertTrue(liste.size() > 0);
        for (JsonNode e : liste) {
            List<String> champs = json.convertValue(e, Map.class).keySet().stream().map(Object::toString).sorted().toList();
            assertEquals(List.of("id", "idUniteOrga", "matricule", "nomComplet"), champs);
        }
        assertEquals(403, appel(get("/api/appro/referentiels/employes-options"), "Employe").getStatus());
    }

    // ------------------------------------------------------------------ utilitaires

    private SessionUser su(String login) {
        return SessionUser.from(userRepo.findByLogin(login).orElseThrow());
    }

    private MockHttpServletResponse appel(MockHttpServletRequestBuilder req, String... roles) throws Exception {
        SessionUser su = new SessionUser();
        su.setId(10);
        su.setLogin("test.sirh");
        su.setIdEmploye(11);
        su.setNomComplet("Test SIRH");
        su.setRoles(List.of(roles));
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(SessionKeys.CURRENT_USER, su);
        return mvc.perform(req.session(session)).andReturn().getResponse();
    }
}
