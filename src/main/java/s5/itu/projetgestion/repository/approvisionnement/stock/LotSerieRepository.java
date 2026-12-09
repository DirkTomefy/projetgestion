package s5.itu.projetgestion.repository.approvisionnement.stock;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import s5.itu.projetgestion.model.approvisionnement.stock.LotSerie;

public interface LotSerieRepository extends JpaRepository<LotSerie, Integer> {

    Optional<LotSerie> findByIdArticleAndNumero(Integer idArticle, String numero);

    List<LotSerie> findByIdArticleAndActifTrueOrderByDateExpirationAscIdAsc(Integer idArticle);
}
