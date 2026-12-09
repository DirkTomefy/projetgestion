package s5.itu.projetgestion.repository.approvisionnement.stock;

import java.math.BigDecimal;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import s5.itu.projetgestion.model.approvisionnement.stock.CoucheStockFifo;

public interface CoucheStockFifoRepository extends JpaRepository<CoucheStockFifo, Integer> {

    List<CoucheStockFifo> findByIdArticleAndIdDepotAndQteRestanteGreaterThanOrderByDateEntreeAscIdAsc(
            Integer idArticle, Integer idDepot, BigDecimal zero);

    List<CoucheStockFifo> findByIdArticleAndIdDepotAndIdLotAndQteRestanteGreaterThanOrderByDateEntreeAscIdAsc(
            Integer idArticle, Integer idDepot, Integer idLot, BigDecimal zero);
}
