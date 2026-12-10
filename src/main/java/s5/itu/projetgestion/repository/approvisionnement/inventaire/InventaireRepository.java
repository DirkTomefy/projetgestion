package s5.itu.projetgestion.repository.approvisionnement.inventaire;

import org.springframework.data.jpa.repository.JpaRepository;

import s5.itu.projetgestion.model.approvisionnement.inventaire.Inventaire;

public interface InventaireRepository extends JpaRepository<Inventaire, Integer> {
}
