package s5.itu.projetgestion.repository.approvisionnement.consultation;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import s5.itu.projetgestion.model.approvisionnement.consultation.ConsultationLigne;

public interface ConsultationLigneRepository extends JpaRepository<ConsultationLigne, Integer> {
    List<ConsultationLigne> findByIdConsultationOrderByIdAsc(Integer idConsultation);
    boolean existsByIdConsultationAndIdDaLigne(Integer idConsultation, Integer idDaLigne);
    long countByIdConsultation(Integer idConsultation);
}
