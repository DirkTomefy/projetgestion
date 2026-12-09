package s5.itu.projetgestion.repository.approvisionnement.reception;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import s5.itu.projetgestion.model.approvisionnement.reception.ReceptionLigne;

public interface ReceptionLigneRepository extends JpaRepository<ReceptionLigne, Integer> {
    List<ReceptionLigne> findByIdReceptionOrderByIdAsc(Integer idReception);
    List<ReceptionLigne> findByIdBcLigneOrderByIdAsc(Integer idBcLigne);
}
