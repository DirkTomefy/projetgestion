package s5.itu.projetgestion.repository.approvisionnement.stock;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import s5.itu.projetgestion.model.approvisionnement.stock.ValorisationArticleDepot;

public interface ValorisationArticleDepotRepository extends JpaRepository<ValorisationArticleDepot, Integer> {

    Optional<ValorisationArticleDepot> findByIdArticleAndIdDepot(Integer idArticle, Integer idDepot);
}
