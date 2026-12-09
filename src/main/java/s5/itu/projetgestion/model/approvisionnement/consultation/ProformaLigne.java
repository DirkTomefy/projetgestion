package s5.itu.projetgestion.model.approvisionnement.consultation;

import jakarta.persistence.*;
import java.math.BigDecimal;

@Entity
@Table(name = "proforma_ligne")
public class ProformaLigne {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(name = "id_proforma", nullable = false)
    private Integer idProforma;

    @Column(name = "id_consultation_ligne", nullable = false)
    private Integer idConsultationLigne;

    @Column(name = "prix_unitaire_ht", nullable = false, precision = 18, scale = 2)
    private BigDecimal prixUnitaireHt;

    @Column(name = "taux_tva", nullable = false, precision = 5, scale = 2)
    private BigDecimal tauxTva = new BigDecimal("20.00");

    @Column(name = "montant_ht", nullable = false, precision = 18, scale = 2)
    private BigDecimal montantHt;

    @Column(name = "score_ligne", precision = 6, scale = 2)
    private BigDecimal scoreLigne;

    @Column(nullable = false)
    private Boolean retenue = Boolean.FALSE;

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }
    public Integer getIdProforma() { return idProforma; }
    public void setIdProforma(Integer idProforma) { this.idProforma = idProforma; }
    public Integer getIdConsultationLigne() { return idConsultationLigne; }
    public void setIdConsultationLigne(Integer idConsultationLigne) { this.idConsultationLigne = idConsultationLigne; }
    public BigDecimal getPrixUnitaireHt() { return prixUnitaireHt; }
    public void setPrixUnitaireHt(BigDecimal prixUnitaireHt) { this.prixUnitaireHt = prixUnitaireHt; }
    public BigDecimal getTauxTva() { return tauxTva; }
    public void setTauxTva(BigDecimal tauxTva) { this.tauxTva = tauxTva; }
    public BigDecimal getMontantHt() { return montantHt; }
    public void setMontantHt(BigDecimal montantHt) { this.montantHt = montantHt; }
    public BigDecimal getScoreLigne() { return scoreLigne; }
    public void setScoreLigne(BigDecimal scoreLigne) { this.scoreLigne = scoreLigne; }
    public Boolean getRetenue() { return retenue; }
    public void setRetenue(Boolean retenue) { this.retenue = retenue; }
}
