package s5.itu.projetgestion.repository.approvisionnement.consultation;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import s5.itu.projetgestion.model.approvisionnement.consultation.Proforma;

public interface ProformaRepository extends JpaRepository<Proforma, Integer> {
    List<Proforma> findByIdConsultationOrderByIdAsc(Integer idConsultation);
    Optional<Proforma> findByIdConsultationAndIdTiers(Integer idConsultation, Integer idTiers);
    boolean existsByIdConsultationAndIdTiers(Integer idConsultation, Integer idTiers);
    long countByIdConsultation(Integer idConsultation);
}
