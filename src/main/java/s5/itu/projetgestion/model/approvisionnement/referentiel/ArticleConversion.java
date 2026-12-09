package s5.itu.projetgestion.model.approvisionnement.referentiel;

import jakarta.persistence.*;
import java.math.BigDecimal;

@Entity
@Table(name = "article_conversion")
public class ArticleConversion {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(name = "id_article", nullable = false)
    private Integer idArticle;

    @Column(name = "id_unite", nullable = false)
    private Integer idUnite;

    @Column(nullable = false, precision = 18, scale = 6)
    private BigDecimal facteur;

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }
    public Integer getIdArticle() { return idArticle; }
    public void setIdArticle(Integer idArticle) { this.idArticle = idArticle; }
    public Integer getIdUnite() { return idUnite; }
    public void setIdUnite(Integer idUnite) { this.idUnite = idUnite; }
    public BigDecimal getFacteur() { return facteur; }
    public void setFacteur(BigDecimal facteur) { this.facteur = facteur; }
}
