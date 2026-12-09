package s5.itu.projetgestion.repository.approvisionnement.socle;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import s5.itu.projetgestion.model.approvisionnement.socle.PolitiqueAppro;

public interface PolitiqueApproRepository extends JpaRepository<PolitiqueAppro, Integer> {

    Optional<PolitiqueAppro> findByCle(String cle);

    List<PolitiqueAppro> findAllByOrderByCleAsc();
}
