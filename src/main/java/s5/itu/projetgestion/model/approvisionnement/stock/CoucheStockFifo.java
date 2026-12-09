package s5.itu.projetgestion.model.approvisionnement.stock;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
@Table(name = "couche_stock_fifo")
public class CoucheStockFifo {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(name = "id_article", nullable = false)
    private Integer idArticle;

    @Column(name = "id_depot", nullable = false)
    private Integer idDepot;

    @Column(name = "id_emplacement", nullable = false)
    private Integer idEmplacement;

    @Column(name = "id_lot")
    private Integer idLot;

    @Column(name = "date_entree", nullable = false)
    private LocalDateTime dateEntree = LocalDateTime.now();

    @Column(name = "qte_initiale", nullable = false, precision = 18, scale = 4)
    private BigDecimal qteInitiale;

    @Column(name = "qte_restante", nullable = false, precision = 18, scale = 4)
    private BigDecimal qteRestante;

    @Column(name = "cout_unitaire", nullable = false, precision = 18, scale = 4)
    private BigDecimal coutUnitaire;

    @Column(name = "id_mouvement_entree")
    private Integer idMouvementEntree;

    @Version
    @Column(nullable = false)
    private Integer version = 0;

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }
    public Integer getIdArticle() { return idArticle; }
    public void setIdArticle(Integer idArticle) { this.idArticle = idArticle; }
    public Integer getIdDepot() { return idDepot; }
    public void setIdDepot(Integer idDepot) { this.idDepot = idDepot; }
    public Integer getIdEmplacement() { return idEmplacement; }
    public void setIdEmplacement(Integer idEmplacement) { this.idEmplacement = idEmplacement; }
    public Integer getIdLot() { return idLot; }
    public void setIdLot(Integer idLot) { this.idLot = idLot; }
    public LocalDateTime getDateEntree() { return dateEntree; }
    public void setDateEntree(LocalDateTime dateEntree) { this.dateEntree = dateEntree; }
    public BigDecimal getQteInitiale() { return qteInitiale; }
    public void setQteInitiale(BigDecimal qteInitiale) { this.qteInitiale = qteInitiale; }
    public BigDecimal getQteRestante() { return qteRestante; }
    public void setQteRestante(BigDecimal qteRestante) { this.qteRestante = qteRestante; }
    public BigDecimal getCoutUnitaire() { return coutUnitaire; }
    public void setCoutUnitaire(BigDecimal coutUnitaire) { this.coutUnitaire = coutUnitaire; }
    public Integer getIdMouvementEntree() { return idMouvementEntree; }
    public void setIdMouvementEntree(Integer idMouvementEntree) { this.idMouvementEntree = idMouvementEntree; }
    public Integer getVersion() { return version; }
    public void setVersion(Integer version) { this.version = version; }
}
