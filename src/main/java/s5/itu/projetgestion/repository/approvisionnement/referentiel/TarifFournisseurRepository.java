package s5.itu.projetgestion.repository.approvisionnement.referentiel;

import java.time.LocalDate;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import s5.itu.projetgestion.model.approvisionnement.referentiel.TarifFournisseur;

public interface TarifFournisseurRepository extends JpaRepository<TarifFournisseur, Integer> {
    List<TarifFournisseur> findByIdTiersOrderByIdArticleAscDateDebutDesc(Integer idTiers);
    List<TarifFournisseur> findByIdTiersAndIdArticleOrderByDateDebutDesc(Integer idTiers, Integer idArticle);
    List<TarifFournisseur> findByIdTiersAndIdArticleAndIdUnite(Integer idTiers, Integer idArticle, Integer idUnite);

    @Query("""
        SELECT t FROM TarifFournisseur t
        WHERE t.idArticle = :idArticle
          AND t.idUnite = :idUnite
          AND t.dateDebut <= :date
          AND (t.dateFin IS NULL OR t.dateFin >= :date)
          AND t.idTiers IN (SELECT tr.id FROM Tiers tr WHERE tr.statut = 'ACTIF')
        ORDER BY t.prixHt ASC, t.dateDebut DESC
        """)
    List<TarifFournisseur> findActifs(@Param("idArticle") Integer idArticle,
                                      @Param("idUnite") Integer idUnite,
                                      @Param("date") LocalDate date);
}
