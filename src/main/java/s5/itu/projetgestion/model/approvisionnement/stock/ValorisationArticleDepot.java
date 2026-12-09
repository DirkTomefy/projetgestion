package s5.itu.projetgestion.model.approvisionnement.stock;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;

@Entity
@Table(name = "valorisation_article_depot")
public class ValorisationArticleDepot {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(name = "id_article", nullable = false)
    private Integer idArticle;

    @Column(name = "id_depot", nullable = false)
    private Integer idDepot;

    @Column(name = "qte_valorisee", nullable = false, precision = 18, scale = 4)
    private BigDecimal qteValorisee = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);

    @Column(nullable = false, precision = 18, scale = 4)
    private BigDecimal cump = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);

    @Column(name = "date_maj", nullable = false)
    private LocalDateTime dateMaj = LocalDateTime.now();

    @Version
    @Column(nullable = false)
    private Integer version = 0;

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }
    public Integer getIdArticle() { return idArticle; }
    public void setIdArticle(Integer idArticle) { this.idArticle = idArticle; }
    public Integer getIdDepot() { return idDepot; }
    public void setIdDepot(Integer idDepot) { this.idDepot = idDepot; }
    public BigDecimal getQteValorisee() { return qteValorisee; }
    public void setQteValorisee(BigDecimal qteValorisee) { this.qteValorisee = qteValorisee; }
    public BigDecimal getCump() { return cump; }
    public void setCump(BigDecimal cump) { this.cump = cump; }
    public LocalDateTime getDateMaj() { return dateMaj; }
    public void setDateMaj(LocalDateTime dateMaj) { this.dateMaj = dateMaj; }
    public Integer getVersion() { return version; }
    public void setVersion(Integer version) { this.version = version; }
}
