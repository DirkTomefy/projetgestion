package s5.itu.projetgestion.repository.approvisionnement.consultation;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import s5.itu.projetgestion.model.approvisionnement.consultation.Consultation;

public interface ConsultationRepository extends JpaRepository<Consultation, Integer>, JpaSpecificationExecutor<Consultation> {
    Optional<Consultation> findByReference(String reference);
}
