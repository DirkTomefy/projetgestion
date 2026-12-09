package s5.itu.projetgestion.repository.approvisionnement.reception;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import s5.itu.projetgestion.model.approvisionnement.reception.Reception;

public interface ReceptionRepository extends JpaRepository<Reception, Integer> {

    Optional<Reception> findByReference(String reference);

    List<Reception> findByIdBcOrderByDateReceptionDescIdDesc(Integer idBc);

    @Query("SELECT CASE WHEN COUNT(r) > 0 THEN true ELSE false END FROM Reception r " +
           "WHERE r.idBc = :idBc AND r.etat = 'VALIDEE' " +
           "AND (r.idMagasinier = :idUser OR r.idControleurQualite = :idUser)")
    boolean existsReceptionValideeParUtilisateur(@Param("idBc") Integer idBc, @Param("idUser") Integer idUser);
}
