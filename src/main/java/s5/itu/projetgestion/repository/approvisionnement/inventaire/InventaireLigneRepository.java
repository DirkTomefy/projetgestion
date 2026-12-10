package s5.itu.projetgestion.repository.approvisionnement.inventaire;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

import s5.itu.projetgestion.model.approvisionnement.inventaire.InventaireLigne;

public interface InventaireLigneRepository extends JpaRepository<InventaireLigne, Integer> {

    List<InventaireLigne> findByIdInventaireOrderByIdAsc(Integer idInventaire);

    boolean existsByIdInventaireAndIdArticleAndIdEmplacement(Integer idInventaire, Integer idArticle, Integer idEmplacement);
}
