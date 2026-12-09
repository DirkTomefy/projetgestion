package s5.itu.projetgestion.repository.approvisionnement.demande;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import s5.itu.projetgestion.model.approvisionnement.demande.DemandeAchat;

public interface DemandeAchatRepository extends JpaRepository<DemandeAchat, Integer> {

    Optional<DemandeAchat> findByReference(String reference);

    @Query("""
            SELECT d FROM DemandeAchat d
            WHERE d.idDemandeur = :idUser
              AND (:etat = '' OR d.etat = :etat)
              AND (:q = '' OR lower(concat(d.reference, ' ', d.justification)) LIKE concat('%', :q, '%'))
            """)
    Page<DemandeAchat> findMesDemandes(@Param("idUser") Integer idUser,
                                       @Param("etat") String etat,
                                       @Param("q") String q,
                                       Pageable pageable);

    @Query("""
            SELECT d FROM DemandeAchat d
            WHERE d.etat = 'EN_VALIDATION_N1'
              AND d.idPosteValideurN1 IN :postes
              AND d.idDemandeur <> :idUser
              AND (:etat = '' OR d.etat = :etat)
              AND (:q = '' OR lower(concat(d.reference, ' ', d.justification)) LIKE concat('%', :q, '%'))
            """)
    Page<DemandeAchat> findAValider(@Param("postes") Collection<Integer> postes,
                                    @Param("idUser") Integer idUser,
                                    @Param("etat") String etat,
                                    @Param("q") String q,
                                    Pageable pageable);

    @Query("""
            SELECT d FROM DemandeAchat d
            WHERE d.etat IN :etatsATraiter
              AND (:etat = '' OR d.etat = :etat)
              AND (:q = '' OR lower(concat(d.reference, ' ', d.justification)) LIKE concat('%', :q, '%'))
            """)
    Page<DemandeAchat> findATraiter(@Param("etatsATraiter") Collection<String> etatsATraiter,
                                    @Param("etat") String etat,
                                    @Param("q") String q,
                                    Pageable pageable);

    @Query("""
            SELECT d FROM DemandeAchat d
            WHERE (:etat = '' OR d.etat = :etat)
              AND (:q = '' OR lower(concat(d.reference, ' ', d.justification)) LIKE concat('%', :q, '%'))
            """)
    Page<DemandeAchat> findToutes(@Param("etat") String etat,
                                  @Param("q") String q,
                                  Pageable pageable);

    @Query("""
            SELECT d FROM DemandeAchat d
            WHERE (d.idDemandeur = :idUser OR d.idPosteValideurN1 IN :postes OR d.idUniteEmettrice = :idUnite)
              AND (:etat = '' OR d.etat = :etat)
              AND (:q = '' OR lower(concat(d.reference, ' ', d.justification)) LIKE concat('%', :q, '%'))
            """)
    Page<DemandeAchat> findVisiblesParUtilisateur(@Param("idUser") Integer idUser,
                                                  @Param("postes") Collection<Integer> postes,
                                                  @Param("idUnite") Integer idUnite,
                                                  @Param("etat") String etat,
                                                  @Param("q") String q,
                                                  Pageable pageable);

    @Query("""
            SELECT d FROM DemandeAchat d
            WHERE (d.idDemandeur = :idUser OR d.idUniteEmettrice = :idUnite)
              AND (:etat = '' OR d.etat = :etat)
              AND (:q = '' OR lower(concat(d.reference, ' ', d.justification)) LIKE concat('%', :q, '%'))
            """)
    Page<DemandeAchat> findVisiblesSansPostes(@Param("idUser") Integer idUser,
                                              @Param("idUnite") Integer idUnite,
                                              @Param("etat") String etat,
                                              @Param("q") String q,
                                              Pageable pageable);

    @Query("""
            SELECT d FROM DemandeAchat d
            WHERE d.etat = 'SERVIE_STOCK'
              AND d.dateReceptionInterne IS NULL
              AND d.dateServieStock IS NOT NULL
              AND d.dateServieStock <= :limite
            """)
    List<DemandeAchat> findReceptionsInternesEchues(@Param("limite") LocalDateTime limite);
}
