package s5.itu.projetgestion.model.approvisionnement.referentiel;

import jakarta.persistence.*;
import java.math.BigDecimal;

@Entity
@Table(name = "seuil_stock")
public class SeuilStock {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(name = "id_article", nullable = false)
    private Integer idArticle;

    @Column(name = "id_depot", nullable = false)
    private Integer idDepot;

    @Column(nullable = false, precision = 18, scale = 4)
    private BigDecimal mini = BigDecimal.ZERO;

    @Column(nullable = false, precision = 18, scale = 4)
    private BigDecimal alerte = BigDecimal.ZERO;

    @Column(precision = 18, scale = 4)
    private BigDecimal maxi;

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }
    public Integer getIdArticle() { return idArticle; }
    public void setIdArticle(Integer idArticle) { this.idArticle = idArticle; }
    public Integer getIdDepot() { return idDepot; }
    public void setIdDepot(Integer idDepot) { this.idDepot = idDepot; }
    public BigDecimal getMini() { return mini; }
    public void setMini(BigDecimal mini) { this.mini = mini; }
    public BigDecimal getAlerte() { return alerte; }
    public void setAlerte(BigDecimal alerte) { this.alerte = alerte; }
    public BigDecimal getMaxi() { return maxi; }
    public void setMaxi(BigDecimal maxi) { this.maxi = maxi; }
}
