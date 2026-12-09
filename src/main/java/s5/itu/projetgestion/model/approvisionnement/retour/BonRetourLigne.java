package s5.itu.projetgestion.model.approvisionnement.retour;

import jakarta.persistence.*;
import java.math.BigDecimal;

@Entity
@Table(name = "bon_retour_ligne")
public class BonRetourLigne {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(name = "id_bon_retour", nullable = false)
    private Integer idBonRetour;

    @Column(name = "id_reception_ligne", nullable = false)
    private Integer idReceptionLigne;

    @Column(name = "id_article", nullable = false)
    private Integer idArticle;

    @Column(nullable = false, precision = 18, scale = 4)
    private BigDecimal quantite;

    @Column(name = "numero_lot", length = 80)
    private String numeroLot;

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }
    public Integer getIdBonRetour() { return idBonRetour; }
    public void setIdBonRetour(Integer idBonRetour) { this.idBonRetour = idBonRetour; }
    public Integer getIdReceptionLigne() { return idReceptionLigne; }
    public void setIdReceptionLigne(Integer idReceptionLigne) { this.idReceptionLigne = idReceptionLigne; }
    public Integer getIdArticle() { return idArticle; }
    public void setIdArticle(Integer idArticle) { this.idArticle = idArticle; }
    public BigDecimal getQuantite() { return quantite; }
    public void setQuantite(BigDecimal quantite) { this.quantite = quantite; }
    public String getNumeroLot() { return numeroLot; }
    public void setNumeroLot(String numeroLot) { this.numeroLot = numeroLot; }
}
