package s5.itu.projetgestion.repository.approvisionnement.socle;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import s5.itu.projetgestion.model.approvisionnement.socle.HistoEtat;

public interface HistoEtatRepository extends JpaRepository<HistoEtat, Integer> {

    List<HistoEtat> findByTypeEntiteAndIdEntiteOrderByDateActionAscIdAsc(String typeEntite, Integer idEntite);
}
