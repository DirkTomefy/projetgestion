package s5.itu.projetgestion.repository.approvisionnement.referentiel;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import s5.itu.projetgestion.model.approvisionnement.referentiel.SeuilStock;

public interface SeuilStockRepository extends JpaRepository<SeuilStock, Integer> {
    List<SeuilStock> findAllByOrderByIdDepotAscIdArticleAsc();
    Optional<SeuilStock> findByIdArticleAndIdDepot(Integer idArticle, Integer idDepot);
    boolean existsByIdArticleAndIdDepotAndIdNot(Integer idArticle, Integer idDepot, Integer id);
}
