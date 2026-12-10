package s5.itu.projetgestion.repository.approvisionnement.demande;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import s5.itu.projetgestion.model.approvisionnement.demande.DemandeAchatLigne;

public interface DemandeAchatLigneRepository extends JpaRepository<DemandeAchatLigne, Integer> {

    List<DemandeAchatLigne> findByIdDaOrderByIdAsc(Integer idDa);

    List<DemandeAchatLigne> findByIdDaIn(Collection<Integer> idsDa);

    void deleteByIdDa(Integer idDa);

    @Query("""
            SELECT l FROM DemandeAchatLigne l
            WHERE l.etat = 'A_ACHETER' AND l.qteAAcheter > 0
            ORDER BY l.idDa ASC, l.id ASC
            """)
    List<DemandeAchatLigne> findLignesAAcheter();

    /** Verrou pessimiste : deux services sur stock concurrents d'une même ligne sont sérialisés. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT l FROM DemandeAchatLigne l WHERE l.id = :id")
    Optional<DemandeAchatLigne> findByIdPourMiseAJour(@Param("id") Integer id);
}
