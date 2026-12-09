package s5.itu.projetgestion.repository.approvisionnement.consultation;

import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import s5.itu.projetgestion.model.approvisionnement.consultation.ProformaLigne;

public interface ProformaLigneRepository extends JpaRepository<ProformaLigne, Integer> {
    List<ProformaLigne> findByIdProformaOrderByIdAsc(Integer idProforma);
    List<ProformaLigne> findByIdProformaInOrderByIdAsc(Collection<Integer> idProformas);
    List<ProformaLigne> findByIdProformaInAndRetenueTrueOrderByIdAsc(Collection<Integer> idProformas);
    void deleteByIdProforma(Integer idProforma);
}
