package s5.itu.projetgestion.model.approvisionnement.commande;

import jakarta.persistence.*;
import java.math.BigDecimal;

@Entity
@Table(name = "bon_commande_ligne")
public class BonCommandeLigne {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(name = "id_bc", nullable = false)
    private Integer idBc;

    @Column(name = "id_da_ligne")
    private Integer idDaLigne;

    @Column(name = "id_proforma_ligne")
    private Integer idProformaLigne;

    @Column(name = "id_article", nullable = false)
    private Integer idArticle;

    @Column(name = "id_unite", nullable = false)
    private Integer idUnite;

    @Column(name = "qte_commandee", nullable = false, precision = 18, scale = 4)
    private BigDecimal qteCommandee;

    @Column(name = "prix_unitaire_ht", nullable = false, precision = 18, scale = 2)
    private BigDecimal prixUnitaireHt;

    @Column(name = "taux_tva", nullable = false, precision = 5, scale = 2)
    private BigDecimal tauxTva;

    @Column(name = "montant_ht", nullable = false, precision = 18, scale = 2)
    private BigDecimal montantHt;

    @Column(name = "qte_acceptee_cumulee", nullable = false, precision = 18, scale = 4)
    private BigDecimal qteAccepteeCumulee = BigDecimal.ZERO.setScale(4);

    @Column(name = "qte_facturee_cumulee", nullable = false, precision = 18, scale = 4)
    private BigDecimal qteFactureeCumulee = BigDecimal.ZERO.setScale(4);

    @Version
    @Column(nullable = false)
    private Integer version = 0;

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }
    public Integer getIdBc() { return idBc; }
    public void setIdBc(Integer idBc) { this.idBc = idBc; }
    public Integer getIdDaLigne() { return idDaLigne; }
    public void setIdDaLigne(Integer idDaLigne) { this.idDaLigne = idDaLigne; }
    public Integer getIdProformaLigne() { return idProformaLigne; }
    public void setIdProformaLigne(Integer idProformaLigne) { this.idProformaLigne = idProformaLigne; }
    public Integer getIdArticle() { return idArticle; }
    public void setIdArticle(Integer idArticle) { this.idArticle = idArticle; }
    public Integer getIdUnite() { return idUnite; }
    public void setIdUnite(Integer idUnite) { this.idUnite = idUnite; }
    public BigDecimal getQteCommandee() { return qteCommandee; }
    public void setQteCommandee(BigDecimal qteCommandee) { this.qteCommandee = qteCommandee; }
    public BigDecimal getPrixUnitaireHt() { return prixUnitaireHt; }
    public void setPrixUnitaireHt(BigDecimal prixUnitaireHt) { this.prixUnitaireHt = prixUnitaireHt; }
    public BigDecimal getTauxTva() { return tauxTva; }
    public void setTauxTva(BigDecimal tauxTva) { this.tauxTva = tauxTva; }
    public BigDecimal getMontantHt() { return montantHt; }
    public void setMontantHt(BigDecimal montantHt) { this.montantHt = montantHt; }
    public BigDecimal getQteAccepteeCumulee() { return qteAccepteeCumulee; }
    public void setQteAccepteeCumulee(BigDecimal qteAccepteeCumulee) { this.qteAccepteeCumulee = qteAccepteeCumulee; }
    public BigDecimal getQteFactureeCumulee() { return qteFactureeCumulee; }
    public void setQteFactureeCumulee(BigDecimal qteFactureeCumulee) { this.qteFactureeCumulee = qteFactureeCumulee; }
    public Integer getVersion() { return version; }
    public void setVersion(Integer version) { this.version = version; }
}
