package s5.itu.projetgestion.repository.approvisionnement.referentiel;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import s5.itu.projetgestion.model.approvisionnement.referentiel.CoordonneesBancairesTiers;

public interface CoordonneesBancairesTiersRepository extends JpaRepository<CoordonneesBancairesTiers, Integer> {
    List<CoordonneesBancairesTiers> findByIdTiersOrderByActifDescDateDebutDescIdDesc(Integer idTiers);
    List<CoordonneesBancairesTiers> findByIdTiersAndActifTrue(Integer idTiers);
}
