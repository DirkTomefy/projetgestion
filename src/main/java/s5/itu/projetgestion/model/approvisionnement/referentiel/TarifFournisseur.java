package s5.itu.projetgestion.model.approvisionnement.referentiel;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;

@Entity
@Table(name = "tarif_fournisseur")
public class TarifFournisseur {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(name = "id_tiers", nullable = false)
    private Integer idTiers;

    @Column(name = "id_article", nullable = false)
    private Integer idArticle;

    @Column(name = "id_unite", nullable = false)
    private Integer idUnite;

    @Column(name = "prix_ht", nullable = false, precision = 18, scale = 2)
    private BigDecimal prixHt;

    @Column(name = "delai_livraison_jours", nullable = false)
    private Integer delaiLivraisonJours = 0;

    @Column(name = "date_debut", nullable = false)
    private LocalDate dateDebut;

    @Column(name = "date_fin")
    private LocalDate dateFin;

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }
    public Integer getIdTiers() { return idTiers; }
    public void setIdTiers(Integer idTiers) { this.idTiers = idTiers; }
    public Integer getIdArticle() { return idArticle; }
    public void setIdArticle(Integer idArticle) { this.idArticle = idArticle; }
    public Integer getIdUnite() { return idUnite; }
    public void setIdUnite(Integer idUnite) { this.idUnite = idUnite; }
    public BigDecimal getPrixHt() { return prixHt; }
    public void setPrixHt(BigDecimal prixHt) { this.prixHt = prixHt; }
    public Integer getDelaiLivraisonJours() { return delaiLivraisonJours; }
    public void setDelaiLivraisonJours(Integer delaiLivraisonJours) { this.delaiLivraisonJours = delaiLivraisonJours; }
    public LocalDate getDateDebut() { return dateDebut; }
    public void setDateDebut(LocalDate dateDebut) { this.dateDebut = dateDebut; }
    public LocalDate getDateFin() { return dateFin; }
    public void setDateFin(LocalDate dateFin) { this.dateFin = dateFin; }
}
