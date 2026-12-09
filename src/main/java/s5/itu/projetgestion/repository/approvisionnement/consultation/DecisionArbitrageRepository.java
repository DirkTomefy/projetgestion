package s5.itu.projetgestion.repository.approvisionnement.consultation;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import s5.itu.projetgestion.model.approvisionnement.consultation.DecisionArbitrage;

public interface DecisionArbitrageRepository extends JpaRepository<DecisionArbitrage, Integer> {
    List<DecisionArbitrage> findByIdConsultationOrderByDateDecisionDescIdDesc(Integer idConsultation);
    Optional<DecisionArbitrage> findFirstByIdConsultationOrderByDateDecisionDescIdDesc(Integer idConsultation);
}
