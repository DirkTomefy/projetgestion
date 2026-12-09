package s5.itu.projetgestion.repository.approvisionnement.retour;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import s5.itu.projetgestion.model.approvisionnement.retour.BonRetourLigne;

public interface BonRetourLigneRepository extends JpaRepository<BonRetourLigne, Integer> {
    List<BonRetourLigne> findByIdBonRetourOrderByIdAsc(Integer idBonRetour);
}
