package s5.itu.projetgestion.repository.approvisionnement.referentiel;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import s5.itu.projetgestion.model.approvisionnement.referentiel.UniteMesure;

public interface UniteMesureRepository extends JpaRepository<UniteMesure, Integer> {
    List<UniteMesure> findAllByOrderByCodeAsc();
    List<UniteMesure> findByActifOrderByCodeAsc(boolean actif);
    boolean existsByCodeIgnoreCase(String code);
    boolean existsByCodeIgnoreCaseAndIdNot(String code, Integer id);
}
