package s5.itu.projetgestion.model.approvisionnement.stock;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;

@Entity
@Table(name = "stock_solde")
public class StockSolde {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(name = "id_article", nullable = false)
    private Integer idArticle;

    @Column(name = "id_emplacement", nullable = false)
    private Integer idEmplacement;

    @Column(name = "id_lot")
    private Integer idLot;

    @Column(nullable = false, precision = 18, scale = 4)
    private BigDecimal quantite = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);

    @Column(name = "qte_reservee", nullable = false, precision = 18, scale = 4)
    private BigDecimal qteReservee = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);

    @Column(name = "date_maj", nullable = false)
    private LocalDateTime dateMaj = LocalDateTime.now();

    @Version
    @Column(nullable = false)
    private Integer version = 0;

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }
    public Integer getIdArticle() { return idArticle; }
    public void setIdArticle(Integer idArticle) { this.idArticle = idArticle; }
    public Integer getIdEmplacement() { return idEmplacement; }
    public void setIdEmplacement(Integer idEmplacement) { this.idEmplacement = idEmplacement; }
    public Integer getIdLot() { return idLot; }
    public void setIdLot(Integer idLot) { this.idLot = idLot; }
    public BigDecimal getQuantite() { return quantite; }
    public void setQuantite(BigDecimal quantite) { this.quantite = quantite; }
    public BigDecimal getQteReservee() { return qteReservee; }
    public void setQteReservee(BigDecimal qteReservee) { this.qteReservee = qteReservee; }
    public LocalDateTime getDateMaj() { return dateMaj; }
    public void setDateMaj(LocalDateTime dateMaj) { this.dateMaj = dateMaj; }
    public Integer getVersion() { return version; }
    public void setVersion(Integer version) { this.version = version; }
}
