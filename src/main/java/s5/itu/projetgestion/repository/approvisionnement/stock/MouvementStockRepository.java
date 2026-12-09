package s5.itu.projetgestion.repository.approvisionnement.stock;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import s5.itu.projetgestion.model.approvisionnement.stock.MouvementStock;

public interface MouvementStockRepository extends JpaRepository<MouvementStock, Integer> {

    Page<MouvementStock> findAllByOrderByDateMouvementDescIdDesc(Pageable pageable);

    Page<MouvementStock> findByIdArticleOrderByDateMouvementDescIdDesc(Integer idArticle, Pageable pageable);

    Page<MouvementStock> findByTypeOrderByDateMouvementDescIdDesc(String type, Pageable pageable);

    Page<MouvementStock> findByIdArticleAndTypeOrderByDateMouvementDescIdDesc(Integer idArticle, String type, Pageable pageable);
}
