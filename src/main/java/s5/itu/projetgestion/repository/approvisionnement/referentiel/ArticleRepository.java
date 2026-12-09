package s5.itu.projetgestion.repository.approvisionnement.referentiel;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import s5.itu.projetgestion.model.approvisionnement.referentiel.Article;

public interface ArticleRepository extends JpaRepository<Article, Integer>, JpaSpecificationExecutor<Article> {
    boolean existsBySkuIgnoreCase(String sku);
    boolean existsBySkuIgnoreCaseAndIdNot(String sku, Integer id);
    Optional<Article> findBySkuIgnoreCase(String sku);

    @Query(value = """
        SELECT (
            EXISTS (SELECT 1 FROM demande_achat_ligne WHERE id_article = :id)
            OR EXISTS (SELECT 1 FROM consultation_ligne WHERE id_article = :id)
            OR EXISTS (SELECT 1 FROM bon_commande_ligne WHERE id_article = :id)
            OR EXISTS (SELECT 1 FROM mouvement_stock WHERE id_article = :id)
        )
        """, nativeQuery = true)
    boolean estUtilise(@Param("id") Integer id);
}
