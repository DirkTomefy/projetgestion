package s5.itu.projetgestion.repository.approvisionnement.commande;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import s5.itu.projetgestion.model.approvisionnement.commande.AvenantBc;

public interface AvenantBcRepository extends JpaRepository<AvenantBc, Integer> {
    List<AvenantBc> findByIdBcOrderByNumeroVersionDesc(Integer idBc);
}
