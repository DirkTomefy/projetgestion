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
import s5.itu.projetgestion.dto.approvisionnement.demande.DemandeAchatRequest;
import s5.itu.projetgestion.dto.approvisionnement.demande.FormulaireDaOptionsDto;
import s5.itu.projetgestion.dto.auth.SessionUser;
import s5.itu.projetgestion.repository.auth.UserRepository;
import s5.itu.projetgestion.service.approvisionnement.demande.DemandeAchatService;
import s5.itu.projetgestion.service.approvisionnement.referentiel.ArticleReferentielService;
import s5.itu.projetgestion.service.approvisionnement.referentiel.ArticleReferentielService.ArticleDto;
import s5.itu.projetgestion.service.approvisionnement.referentiel.ArticleReferentielService.ArticleRequest;

/**
 * Séparation produits / services : type d'article distinct de la catégorie d'usage, règles propres aux services
 * (jamais stockés, sans lot ni série), filtrage par type et exclusion des services des DA Matière première.
 */
@SpringBootTest
@Transactional
class TypeArticleTest {

    private static final int UNITE_DEV = 6;

    @Autowired private ArticleReferentielService articles;
    @Autowired private DemandeAchatService demandes;
    @Autowired private UserRepository userRepo;
    @Autowired private JdbcTemplate jdbc;

    private String suffixe;
    private int idFamille;
    private int idUnite;

    @BeforeEach
    void init() {
        suffixe = UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        idFamille = jdbc.queryForObject("INSERT INTO famille_article (code, libelle) VALUES (?, 'F') RETURNING id", Integer.class, "FAM-" + suffixe);
        idUnite = jdbc.queryForObject("INSERT INTO unite_mesure (code, libelle) VALUES (?, 'heure') RETURNING id", Integer.class, "H-" + suffixe);
    }

    @Test
    void serviceCreeSansCategorieNiStock() {
        ArticleDto s = articles.creerArticle(requete("SRV", "SERVICE", null, null, null));
        assertEquals("SERVICE", s.typeArticle());
        assertEquals("SERVICE", s.categorie(), "La catégorie d'un service est figée par son type");
        assertFalse(s.estStockable());
        assertEquals("AUCUN", s.tracabilite());

        assertThrows(IllegalArgumentException.class, () -> articles.creerArticle(requete("SRV2", "SERVICE", null, true, null)),
                "Un service n'est jamais stocké");
        assertThrows(IllegalArgumentException.class, () -> articles.creerArticle(requete("SRV3", "SERVICE", null, null, "LOT")),
                "Un service n'a pas de lot");
        assertThrows(IllegalArgumentException.class, () -> articles.creerArticle(requete("SRV4", "SERVICE", "FOURNITURE", null, null)),
                "Catégorie de produit incompatible avec un service");
    }

    @Test
    void produitExigeUneCategorieDUsage() {
        ArticleDto p = articles.creerArticle(requete("PRD", "PRODUIT", "FOURNITURE", null, null));
        assertEquals("PRODUIT", p.typeArticle());
        assertTrue(p.estStockable());
        assertThrows(IllegalArgumentException.class, () -> articles.creerArticle(requete("PRD2", "PRODUIT", null, null, null)));
        assertThrows(IllegalArgumentException.class, () -> articles.creerArticle(requete("PRD3", "PRODUIT", "SERVICE", null, null)));
        assertThrows(IllegalArgumentException.class, () -> articles.creerArticle(requete("PRD4", "INCONNU", "FOURNITURE", null, null)));
    }

    @Test
    void sansTypeIlEstDeduitDeLaCategorie() {
        assertEquals("SERVICE", articles.creerArticle(requete("OLD1", null, "SERVICE", null, null)).typeArticle());
        assertEquals("IMMOBILISATION", articles.creerArticle(requete("OLD2", null, "IMMOBILISATION", null, null)).typeArticle());
        assertEquals("PRODUIT", articles.creerArticle(requete("OLD3", null, "MATIERE_PREMIERE", null, null)).typeArticle());
        // Les insertions SQL sans type (seed, scripts) passent par le même calcul
        int id = jdbc.queryForObject("""
                INSERT INTO article (sku, libelle, id_famille, categorie, id_unite_base, est_stockable)
                VALUES (?, 'Nettoyage', ?, 'SERVICE', ?, false) RETURNING id""", Integer.class, "SQL-" + suffixe, idFamille, idUnite);
        assertEquals("SERVICE", jdbc.queryForObject("SELECT type_article FROM article WHERE id = ?", String.class, id));
        // Un changement de catégorie en SQL sans préciser le type le recalcule
        jdbc.update("UPDATE article SET categorie = 'FOURNITURE', est_stockable = true WHERE id = ?", id);
        assertEquals("PRODUIT", jdbc.queryForObject("SELECT type_article FROM article WHERE id = ?", String.class, id));
    }

    @Test
    void lesPagesProduitsEtServicesNeSeMelangentPas() {
        articles.creerArticle(requete("PRD", "PRODUIT", "FOURNITURE", null, null));
        articles.creerArticle(requete("SRV", "SERVICE", null, null, null));
        List<ArticleDto> services = articles.rechercherArticles(suffixe, "SERVICE", null, null, null, 0, 50).items();
        List<ArticleDto> produits = articles.rechercherArticles(suffixe, "PRODUIT", null, null, null, 0, 50).items();
        assertEquals(List.of("SERVICE"), services.stream().map(ArticleDto::typeArticle).distinct().toList());
        assertEquals(List.of("PRODUIT"), produits.stream().map(ArticleDto::typeArticle).distinct().toList());
        assertEquals(1, services.size());
        assertEquals(1, produits.size());
    }

    @Test
    void unServiceNeVaPasDansUneDaMatierePremiere() {
        int idService = articles.creerArticle(requete("SRV", "SERVICE", null, null, null)).id();
        SessionUser acheteur = SessionUser.from(userRepo.findByLogin("dev.senior").orElseThrow());
        acheteur.setRoles(List.of("Acheteur"));

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> demandes.creerBrouillon(da("MATIERE_PREMIERE", idService), acheteur));
        assertTrue(e.getMessage().contains("Matière première"), e.getMessage());

        assertNotNull(demandes.creerBrouillon(da("HORS_MATIERE_PREMIERE", idService), acheteur).id());

        FormulaireDaOptionsDto.ArticleOption opt = demandes.optionsFormulaire(acheteur).articles().stream()
                .filter(a -> a.id() == idService).findFirst().orElseThrow();
        assertEquals("SERVICE", opt.typeArticle());
    }

    // ------------------------------------------------------------------ Fixtures

    private ArticleRequest requete(String sku, String type, String categorie, Boolean stockable, String tracabilite) {
        return new ArticleRequest(sku + "-" + suffixe, "Article " + sku, null, idFamille, categorie, idUnite,
                new BigDecimal("20"), null, tracabilite, stockable, true, type);
    }

    private static DemandeAchatRequest da(String nature, int idArticle) {
        return new DemandeAchatRequest(nature, UNITE_DEV, null, LocalDate.now().plusDays(10), "Besoin test",
                List.of(new DemandeAchatRequest.LigneRequest(idArticle, null, new BigDecimal("4"), null, null)));
    }
}
