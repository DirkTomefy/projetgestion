package s5.itu.projetgestion.repository.approvisionnement.commande;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import s5.itu.projetgestion.model.approvisionnement.commande.BonCommande;

public interface BonCommandeRepository extends JpaRepository<BonCommande, Integer>, JpaSpecificationExecutor<BonCommande> {

    Optional<BonCommande> findByReference(String reference);

    List<BonCommande> findByIdConsultationOrderByIdAsc(Integer idConsultation);

    List<BonCommande> findByIdDecisionOrderByIdAsc(Integer idDecision);

    @Query("SELECT COALESCE(SUM(bc.montantEngageHt), 0) FROM BonCommande bc " +
           "WHERE bc.idUniteImputation = :idUnite " +
           "AND bc.exercice = :exercice " +
           "AND bc.natureBudget = :natureBudget " +
           "AND bc.etat NOT IN ('BROUILLON', 'ANNULE')")
    BigDecimal sumMontantEngageHt(@Param("idUnite") Integer idUnite,
                                  @Param("exercice") Integer exercice,
                                  @Param("natureBudget") String natureBudget);
}
