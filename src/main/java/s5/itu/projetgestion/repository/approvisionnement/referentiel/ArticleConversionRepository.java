package s5.itu.projetgestion.repository.approvisionnement.referentiel;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import s5.itu.projetgestion.model.approvisionnement.referentiel.ArticleConversion;

public interface ArticleConversionRepository extends JpaRepository<ArticleConversion, Integer> {
    List<ArticleConversion> findByIdArticleOrderByIdAsc(Integer idArticle);
    Optional<ArticleConversion> findByIdArticleAndIdUnite(Integer idArticle, Integer idUnite);
}
