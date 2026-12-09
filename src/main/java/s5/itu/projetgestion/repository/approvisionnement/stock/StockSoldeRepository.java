package s5.itu.projetgestion.repository.approvisionnement.stock;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import s5.itu.projetgestion.model.approvisionnement.stock.StockSolde;

public interface StockSoldeRepository extends JpaRepository<StockSolde, Integer> {

    Optional<StockSolde> findByIdArticleAndIdEmplacementAndIdLotIsNull(Integer idArticle, Integer idEmplacement);

    Optional<StockSolde> findByIdArticleAndIdEmplacementAndIdLot(Integer idArticle, Integer idEmplacement, Integer idLot);

    List<StockSolde> findByIdArticle(Integer idArticle);

    @Query(value = """
            SELECT
                COALESCE(SUM(CASE WHEN e.type = 'DISPONIBLE' THEN s.quantite ELSE 0 END), 0) AS "physiqueDisponible",
                COALESCE(SUM(CASE WHEN e.type = 'DISPONIBLE' THEN s.qte_reservee ELSE 0 END), 0) AS "reserve",
                COALESCE(SUM(CASE WHEN e.type = 'QUARANTAINE' THEN s.quantite ELSE 0 END), 0) AS "quarantaine"
            FROM stock_solde s
            JOIN emplacement e ON e.id = s.id_emplacement
            WHERE s.id_article = :idArticle AND e.id_depot = :idDepot
            """, nativeQuery = true)
    SommesStockProjection sommesParArticleEtDepot(@Param("idArticle") Integer idArticle, @Param("idDepot") Integer idDepot);

    interface SommesStockProjection {
        BigDecimal getPhysiqueDisponible();
        BigDecimal getReserve();
        BigDecimal getQuarantaine();
    }
}
