package s5.itu.projetgestion.model.approvisionnement.consultation;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
@Table(name = "decision_arbitrage")
public class DecisionArbitrage {

    public static final String CHOIX_RECOMMANDE = "RECOMMANDE";
    public static final String CHOIX_AUTRE = "AUTRE";
    public static final String CHOIX_RENVOI = "RENVOI";
    public static final String CHOIX_REJET = "REJET";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(name = "id_consultation", nullable = false)
    private Integer idConsultation;

    @Column(name = "id_proforma")
    private Integer idProforma;

    @Column(nullable = false, length = 20)
    private String choix;

    @Column(name = "derogation_approuvee")
    private Boolean derogationApprouvee;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String motif;

    @Column(name = "montant_ht", precision = 18, scale = 2)
    private BigDecimal montantHt;

    @Column(name = "scores_snapshot", columnDefinition = "TEXT")
    private String scoresSnapshot;

    @Column(name = "id_user", nullable = false)
    private Integer idUser;

    @Column(name = "mention_delegation", length = 200)
    private String mentionDelegation;

    @Column(name = "date_decision", nullable = false)
    private LocalDateTime dateDecision = LocalDateTime.now();

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }
    public Integer getIdConsultation() { return idConsultation; }
    public void setIdConsultation(Integer idConsultation) { this.idConsultation = idConsultation; }
    public Integer getIdProforma() { return idProforma; }
    public void setIdProforma(Integer idProforma) { this.idProforma = idProforma; }
    public String getChoix() { return choix; }
    public void setChoix(String choix) { this.choix = choix; }
    public Boolean getDerogationApprouvee() { return derogationApprouvee; }
    public void setDerogationApprouvee(Boolean derogationApprouvee) { this.derogationApprouvee = derogationApprouvee; }
    public String getMotif() { return motif; }
    public void setMotif(String motif) { this.motif = motif; }
    public BigDecimal getMontantHt() { return montantHt; }
    public void setMontantHt(BigDecimal montantHt) { this.montantHt = montantHt; }
    public String getScoresSnapshot() { return scoresSnapshot; }
    public void setScoresSnapshot(String scoresSnapshot) { this.scoresSnapshot = scoresSnapshot; }
    public Integer getIdUser() { return idUser; }
    public void setIdUser(Integer idUser) { this.idUser = idUser; }
    public String getMentionDelegation() { return mentionDelegation; }
    public void setMentionDelegation(String mentionDelegation) { this.mentionDelegation = mentionDelegation; }
    public LocalDateTime getDateDecision() { return dateDecision; }
    public void setDateDecision(LocalDateTime dateDecision) { this.dateDecision = dateDecision; }
}
