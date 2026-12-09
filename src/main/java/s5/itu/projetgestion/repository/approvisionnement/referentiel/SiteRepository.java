package s5.itu.projetgestion.repository.approvisionnement.referentiel;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import s5.itu.projetgestion.model.approvisionnement.referentiel.Site;

public interface SiteRepository extends JpaRepository<Site, Integer> {
    List<Site> findAllByOrderByCodeAsc();
    boolean existsByCodeIgnoreCase(String code);
    boolean existsByCodeIgnoreCaseAndIdNot(String code, Integer id);
}
