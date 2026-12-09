package s5.itu.projetgestion.repository.approvisionnement.retour;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import s5.itu.projetgestion.model.approvisionnement.retour.BonRetour;

public interface BonRetourRepository extends JpaRepository<BonRetour, Integer> {
    Optional<BonRetour> findByReference(String reference);
    List<BonRetour> findByIdReceptionOrderByDateRetourDescIdDesc(Integer idReception);
}
