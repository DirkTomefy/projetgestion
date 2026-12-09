package s5.itu.projetgestion.repository.approvisionnement.commande;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import s5.itu.projetgestion.model.approvisionnement.commande.BonCommandeLigne;

public interface BonCommandeLigneRepository extends JpaRepository<BonCommandeLigne, Integer> {
    List<BonCommandeLigne> findByIdBcOrderByIdAsc(Integer idBc);
}
