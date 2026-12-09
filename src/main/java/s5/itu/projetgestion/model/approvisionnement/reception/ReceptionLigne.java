package s5.itu.projetgestion.model.approvisionnement.reception;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;

@Entity
@Table(name = "reception_ligne")
public class ReceptionLigne {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(name = "id_reception", nullable = false)
    private Integer idReception;

    @Column(name = "id_bc_ligne", nullable = false)
    private Integer idBcLigne;

    @Column(name = "id_article", nullable = false)
    private Integer idArticle;

    @Column(name = "id_unite", nullable = false)
    private Integer idUnite;

    @Column(name = "qte_bl", nullable = false, precision = 18, scale = 4)
    private BigDecimal qteBl;

    @Column(name = "qte_recue", nullable = false, precision = 18, scale = 4)
    private BigDecimal qteRecue;

    @Column(name = "qte_acceptee", nullable = false, precision = 18, scale = 4)
    private BigDecimal qteAcceptee;

    @Column(name = "qte_refusee", nullable = false, precision = 18, scale = 4)
    private BigDecimal qteRefusee;

    @Column(name = "qte_requalifiee", nullable = false, precision = 18, scale = 4)
    private BigDecimal qteRequalifiee = BigDecimal.ZERO.setScale(4);

    @Column(name = "numero_lot", length = 80)
    private String numeroLot;

    @Column(name = "date_expiration")
    private LocalDate dateExpiration;

    @Column(name = "numeros_serie", columnDefinition = "TEXT")
    private String numerosSerie;

    @Column(name = "motif_refus", length = 255)
    private String motifRefus;

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }
    public Integer getIdReception() { return idReception; }
    public void setIdReception(Integer idReception) { this.idReception = idReception; }
    public Integer getIdBcLigne() { return idBcLigne; }
    public void setIdBcLigne(Integer idBcLigne) { this.idBcLigne = idBcLigne; }
    public Integer getIdArticle() { return idArticle; }
    public void setIdArticle(Integer idArticle) { this.idArticle = idArticle; }
    public Integer getIdUnite() { return idUnite; }
    public void setIdUnite(Integer idUnite) { this.idUnite = idUnite; }
    public BigDecimal getQteBl() { return qteBl; }
    public void setQteBl(BigDecimal qteBl) { this.qteBl = qteBl; }
    public BigDecimal getQteRecue() { return qteRecue; }
    public void setQteRecue(BigDecimal qteRecue) { this.qteRecue = qteRecue; }
    public BigDecimal getQteAcceptee() { return qteAcceptee; }
    public void setQteAcceptee(BigDecimal qteAcceptee) { this.qteAcceptee = qteAcceptee; }
    public BigDecimal getQteRefusee() { return qteRefusee; }
    public void setQteRefusee(BigDecimal qteRefusee) { this.qteRefusee = qteRefusee; }
    public BigDecimal getQteRequalifiee() { return qteRequalifiee; }
    public void setQteRequalifiee(BigDecimal qteRequalifiee) { this.qteRequalifiee = qteRequalifiee; }
    public String getNumeroLot() { return numeroLot; }
    public void setNumeroLot(String numeroLot) { this.numeroLot = numeroLot; }
    public LocalDate getDateExpiration() { return dateExpiration; }
    public void setDateExpiration(LocalDate dateExpiration) { this.dateExpiration = dateExpiration; }
    public String getNumerosSerie() { return numerosSerie; }
    public void setNumerosSerie(String numerosSerie) { this.numerosSerie = numerosSerie; }
    public String getMotifRefus() { return motifRefus; }
    public void setMotifRefus(String motifRefus) { this.motifRefus = motifRefus; }
}
