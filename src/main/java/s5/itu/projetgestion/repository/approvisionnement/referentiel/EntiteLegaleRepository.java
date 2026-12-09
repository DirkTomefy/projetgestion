package s5.itu.projetgestion.repository.approvisionnement.referentiel;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import s5.itu.projetgestion.model.approvisionnement.referentiel.EntiteLegale;

public interface EntiteLegaleRepository extends JpaRepository<EntiteLegale, Integer> {
    List<EntiteLegale> findAllByOrderByCodeAsc();
    List<EntiteLegale> findByActifOrderByCodeAsc(boolean actif);
    boolean existsByCodeIgnoreCase(String code);
    boolean existsByCodeIgnoreCaseAndIdNot(String code, Integer id);
}
