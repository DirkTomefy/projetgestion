package s5.itu.projetgestion.model.approvisionnement.demande;

import jakarta.persistence.*;
import java.math.BigDecimal;

@Entity
@Table(name = "demande_achat_ligne")
public class DemandeAchatLigne {

    public static final String ETAT_A_TRAITER = "A_TRAITER";
    public static final String ETAT_SERVIE_STOCK = "SERVIE_STOCK";
    public static final String ETAT_A_ACHETER = "A_ACHETER";
    public static final String ETAT_EN_CONSULTATION = "EN_CONSULTATION";
    public static final String ETAT_COMMANDEE = "COMMANDEE";
    public static final String ETAT_ANNULEE = "ANNULEE";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(name = "id_da", nullable = false)
    private Integer idDa;

    @Column(name = "id_article", nullable = false)
    private Integer idArticle;

    @Column(name = "id_unite", nullable = false)
    private Integer idUnite;

    @Column(name = "qte_demandee", nullable = false, precision = 18, scale = 4)
    private BigDecimal qteDemandee;

    @Column(name = "qte_base_demandee", nullable = false, precision = 18, scale = 4)
    private BigDecimal qteBaseDemandee;

    @Column(name = "qte_servie_stock", nullable = false, precision = 18, scale = 4)
    private BigDecimal qteServieStock = BigDecimal.ZERO;

    @Column(name = "qte_a_acheter", nullable = false, precision = 18, scale = 4)
    private BigDecimal qteAAcheter = BigDecimal.ZERO;

    @Column(name = "prix_indicatif", precision = 18, scale = 2)
    private BigDecimal prixIndicatif;

    @Column(nullable = false, length = 30)
    private String etat = ETAT_A_TRAITER;

    @Column(length = 255)
    private String commentaire;

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }

    public Integer getIdDa() { return idDa; }
    public void setIdDa(Integer idDa) { this.idDa = idDa; }

    public Integer getIdArticle() { return idArticle; }
    public void setIdArticle(Integer idArticle) { this.idArticle = idArticle; }

    public Integer getIdUnite() { return idUnite; }
    public void setIdUnite(Integer idUnite) { this.idUnite = idUnite; }

    public BigDecimal getQteDemandee() { return qteDemandee; }
    public void setQteDemandee(BigDecimal qteDemandee) { this.qteDemandee = qteDemandee; }

    public BigDecimal getQteBaseDemandee() { return qteBaseDemandee; }
    public void setQteBaseDemandee(BigDecimal qteBaseDemandee) { this.qteBaseDemandee = qteBaseDemandee; }

    public BigDecimal getQteServieStock() { return qteServieStock; }
    public void setQteServieStock(BigDecimal qteServieStock) { this.qteServieStock = qteServieStock; }

    public BigDecimal getQteAAcheter() { return qteAAcheter; }
    public void setQteAAcheter(BigDecimal qteAAcheter) { this.qteAAcheter = qteAAcheter; }

    public BigDecimal getPrixIndicatif() { return prixIndicatif; }
    public void setPrixIndicatif(BigDecimal prixIndicatif) { this.prixIndicatif = prixIndicatif; }

    public String getEtat() { return etat; }
    public void setEtat(String etat) { this.etat = etat; }

    public String getCommentaire() { return commentaire; }
    public void setCommentaire(String commentaire) { this.commentaire = commentaire; }
}
