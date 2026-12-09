package s5.itu.projetgestion.repository.approvisionnement.referentiel;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import s5.itu.projetgestion.model.approvisionnement.referentiel.FamilleArticle;

public interface FamilleArticleRepository extends JpaRepository<FamilleArticle, Integer> {
    List<FamilleArticle> findAllByOrderByCodeAsc();
    List<FamilleArticle> findByActifOrderByCodeAsc(boolean actif);
    boolean existsByCodeIgnoreCase(String code);
    boolean existsByCodeIgnoreCaseAndIdNot(String code, Integer id);
}
