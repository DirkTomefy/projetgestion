package s5.itu.projetgestion.repository.approvisionnement.referentiel;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import s5.itu.projetgestion.model.approvisionnement.referentiel.Emplacement;

public interface EmplacementRepository extends JpaRepository<Emplacement, Integer> {
    List<Emplacement> findAllByOrderByIdDepotAscCodeAsc();
    List<Emplacement> findByIdDepotOrderByCodeAsc(Integer idDepot);
    boolean existsByIdDepotAndCodeIgnoreCase(Integer idDepot, String code);
    boolean existsByIdDepotAndCodeIgnoreCaseAndIdNot(Integer idDepot, String code, Integer id);
    long countByIdDepotAndTypeAndActifTrue(Integer idDepot, String type);
    Optional<Emplacement> findFirstByIdDepotAndTypeAndActifTrueOrderByIdAsc(Integer idDepot, String type);
    long countByIdDepotAndTypeAndActifTrueAndIdNot(Integer idDepot, String type, Integer id);
}
