package s5.itu.projetgestion.repository.approvisionnement.demande;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import s5.itu.projetgestion.model.approvisionnement.demande.HistoDemandeAchat;

public interface HistoDemandeAchatRepository extends JpaRepository<HistoDemandeAchat, Integer> {

    List<HistoDemandeAchat> findByIdDaOrderByDateActionDescIdDesc(Integer idDa);

    List<HistoDemandeAchat> findByIdDaOrderByDateActionAscIdAsc(Integer idDa);
}
