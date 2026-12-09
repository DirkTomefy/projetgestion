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
import s5.itu.projetgestion.repository.auth.UserRepository;
import s5.itu.projetgestion.service.approvisionnement.demande.DemandeAchatService;

/**
 * Critères « Terminé quand » P2 Sprint 1 : circuit N+1 (avec repli si vacant), DA matière première directe,
 * anti-auto-validation même par délégation (RG-DRT-A02). Chaque test est annulé en fin d'exécution.
 */
@SpringBootTest
@Transactional
class DemandeAchatCircuitTest {

    private static final int UNITE_DEV = 6;     // DEP-DEV
    private static final int POSTE_DSI = 4;     // supérieur direct du chef de département dev (poste 8)
    private static final int POSTE_DG = 1;

    @Autowired private DemandeAchatService service;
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
                VALUES (?, 'Article DA test', ?, 'FOURNITURE', ?) RETURNING id""",
                Integer.class, "SKU-" + s, idFamille, idUnite);
    }

    @Test
    void daHorsMatierePremierePasseParLeN1PuisAuServiceAchat() {
        DemandeAchatFicheDto da = creerEtSoumettre(su("manager.dev"), "HORS_MATIERE_PREMIERE");
        assertEquals("EN_VALIDATION_N1", da.etat());
        assertEquals(POSTE_DSI, da.idPosteValideurN1());

        DemandeAchatFicheDto validee = service.validerN1(da.id(), "OK", su("dsi"));
        assertEquals("A_TRAITER_ACHAT", validee.etat());
    }

    @Test
    void n1VacantRepliSurLeResponsableDeLUniteMere() {
        // Le poste DSI (supérieur direct) devient vacant : son titulaire quitte le poste hier.
        jdbc.update("UPDATE affectation SET date_fin = CURRENT_DATE - 1 WHERE id_poste = ? AND date_fin IS NULL", POSTE_DSI);

        DemandeAchatFicheDto da = creerEtSoumettre(su("manager.dev"), "HORS_MATIERE_PREMIERE");
        assertEquals("EN_VALIDATION_N1", da.etat());
        // DSI (unité mère, responsable = poste 4) est vacant aussi → on remonte jusqu'à la Direction générale
        assertEquals(POSTE_DG, da.idPosteValideurN1());
    }

    @Test
    void daMatierePremiereDirectementAuServiceAchat() {
        SessionUser acheteur = su("dev.senior");
        acheteur.setRoles(List.of("Acheteur"));
        DemandeAchatFicheDto da = creerEtSoumettre(acheteur, "MATIERE_PREMIERE");
        assertEquals("A_TRAITER_ACHAT", da.etat());
        assertNull(da.idPosteValideurN1());
    }

    @Test
    void daMatierePremiereInterditeAUnDemandeurSansRoleAchat() {
        SessionUser manager = su("manager.dev");
        DemandeAchatRequest req = requete("MATIERE_PREMIERE");
        assertThrows(AccesRefuseException.class, () -> service.creerBrouillon(req, manager));
    }

    @Test
    void demandeurDelegueDeSonN1NePeutPasValiderSaPropreDa() {
        int idManager = userRepo.findByLogin("manager.dev").orElseThrow().getId();
        int idDsi = userRepo.findByLogin("dsi").orElseThrow().getId();
        jdbc.update("""
                INSERT INTO delegation (id_user_delegant, id_user_delegue, date_debut, date_fin, perimetre)
                VALUES (?, ?, CURRENT_DATE, CURRENT_DATE + 5, 'APPROVISIONNEMENT')""", idDsi, idManager);

        DemandeAchatFicheDto da = creerEtSoumettre(su("manager.dev"), "HORS_MATIERE_PREMIERE");
        assertThrows(AccesRefuseException.class, () -> service.validerN1(da.id(), null, su("manager.dev")));
        assertThrows(AccesRefuseException.class, () -> service.refuserN1(da.id(), "non", su("manager.dev")));
    }

    @Test
    void unUtilisateurQuiNOccupePasLePosteN1NePeutPasValider() {
        DemandeAchatFicheDto da = creerEtSoumettre(su("manager.dev"), "HORS_MATIERE_PREMIERE");
        assertThrows(AccesRefuseException.class, () -> service.validerN1(da.id(), null, su("chef.infra")));
    }

    // ------------------------------------------------------------------ utilitaires

    private DemandeAchatFicheDto creerEtSoumettre(SessionUser demandeur, String nature) {
        DemandeAchatFicheDto brouillon = service.creerBrouillon(requete(nature), demandeur);
        assertEquals("BROUILLON", brouillon.etat());
        assertTrue(brouillon.reference().startsWith("DA-"));
        return service.soumettre(brouillon.id(), demandeur);
    }

    private DemandeAchatRequest requete(String nature) {
        return new DemandeAchatRequest(nature, UNITE_DEV, null, LocalDate.now().plusDays(10), "Besoin test",
                List.of(new DemandeAchatRequest.LigneRequest(idArticle, null, new BigDecimal("20"), null, null)));
    }

    private SessionUser su(String login) {
        return SessionUser.from(userRepo.findByLogin(login).orElseThrow());
    }
}
