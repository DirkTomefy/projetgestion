package s5.itu.projetgestion.repository.approvisionnement.socle;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import s5.itu.projetgestion.model.approvisionnement.socle.CompteurReference;

public interface CompteurReferenceRepository extends JpaRepository<CompteurReference, Integer> {

    @Query(nativeQuery = true, value = """
            INSERT INTO compteur_reference (prefixe, annee, dernier_numero)
            VALUES (:prefixe, :annee, 1)
            ON CONFLICT (prefixe, annee)
            DO UPDATE SET dernier_numero = compteur_reference.dernier_numero + 1
            RETURNING dernier_numero
            """)
    Integer incrementerAtomique(@Param("prefixe") String prefixe, @Param("annee") int annee);
}
