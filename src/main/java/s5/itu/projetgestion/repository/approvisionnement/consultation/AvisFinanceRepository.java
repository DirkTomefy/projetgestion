package s5.itu.projetgestion.repository.approvisionnement.consultation;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import s5.itu.projetgestion.model.approvisionnement.consultation.AvisFinance;

public interface AvisFinanceRepository extends JpaRepository<AvisFinance, Integer> {
    List<AvisFinance> findByIdConsultationOrderByDateAvisDescIdDesc(Integer idConsultation);
    Optional<AvisFinance> findFirstByIdConsultationOrderByDateAvisDescIdDesc(Integer idConsultation);
}
