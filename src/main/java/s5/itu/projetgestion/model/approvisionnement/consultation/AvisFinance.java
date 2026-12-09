package s5.itu.projetgestion.model.approvisionnement.consultation;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
@Table(name = "avis_finance")
public class AvisFinance {

    public static final String AVIS_FAVORABLE = "FAVORABLE";
    public static final String AVIS_FAVORABLE_SOUS_RESERVE = "FAVORABLE_SOUS_RESERVE";
    public static final String AVIS_DEFAVORABLE = "DEFAVORABLE";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(name = "id_consultation", nullable = false)
    private Integer idConsultation;

    @Column(nullable = false, length = 30)
    private String avis;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String motif;

    @Column(precision = 18, scale = 2)
    private BigDecimal budget;

    @Column(nullable = false, precision = 18, scale = 2)
    private BigDecimal engage = BigDecimal.ZERO.setScale(2);

    @Column(name = "disponible_avant", precision = 18, scale = 2)
    private BigDecimal disponibleAvant;

    @Column(name = "montant_achat_ht", nullable = false, precision = 18, scale = 2)
    private BigDecimal montantAchatHt;

    @Column(name = "disponible_apres", precision = 18, scale = 2)
    private BigDecimal disponibleApres;

    @Column(name = "id_user", nullable = false)
    private Integer idUser;

    @Column(name = "mention_delegation", length = 200)
    private String mentionDelegation;

    @Column(name = "date_avis", nullable = false)
    private LocalDateTime dateAvis = LocalDateTime.now();

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }
    public Integer getIdConsultation() { return idConsultation; }
    public void setIdConsultation(Integer idConsultation) { this.idConsultation = idConsultation; }
    public String getAvis() { return avis; }
    public void setAvis(String avis) { this.avis = avis; }
    public String getMotif() { return motif; }
    public void setMotif(String motif) { this.motif = motif; }
    public BigDecimal getBudget() { return budget; }
    public void setBudget(BigDecimal budget) { this.budget = budget; }
    public BigDecimal getEngage() { return engage; }
    public void setEngage(BigDecimal engage) { this.engage = engage; }
    public BigDecimal getDisponibleAvant() { return disponibleAvant; }
    public void setDisponibleAvant(BigDecimal disponibleAvant) { this.disponibleAvant = disponibleAvant; }
    public BigDecimal getMontantAchatHt() { return montantAchatHt; }
    public void setMontantAchatHt(BigDecimal montantAchatHt) { this.montantAchatHt = montantAchatHt; }
    public BigDecimal getDisponibleApres() { return disponibleApres; }
    public void setDisponibleApres(BigDecimal disponibleApres) { this.disponibleApres = disponibleApres; }
    public Integer getIdUser() { return idUser; }
    public void setIdUser(Integer idUser) { this.idUser = idUser; }
    public String getMentionDelegation() { return mentionDelegation; }
    public void setMentionDelegation(String mentionDelegation) { this.mentionDelegation = mentionDelegation; }
    public LocalDateTime getDateAvis() { return dateAvis; }
    public void setDateAvis(LocalDateTime dateAvis) { this.dateAvis = dateAvis; }
}
