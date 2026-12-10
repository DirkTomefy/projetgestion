package s5.itu.projetgestion.repository.approvisionnement.retour;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import s5.itu.projetgestion.model.approvisionnement.retour.ReclamationFournisseur;

public interface ReclamationFournisseurRepository extends JpaRepository<ReclamationFournisseur, Integer> {
    Optional<ReclamationFournisseur> findByReference(String reference);
    List<ReclamationFournisseur> findByIdReceptionOrderByDateCreationDesc(Integer idReception);
    long countByIdTiersAndDateCreationAfter(Integer idTiers, LocalDateTime depuis);
}
