package s5.itu.projetgestion.model.approvisionnement.commande;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Entity
@Table(name = "bon_commande")
public class BonCommande {

    public static final String ETAT_BROUILLON = "BROUILLON";
    public static final String ETAT_VALIDE = "VALIDE";
    public static final String ETAT_ENVOYE = "ENVOYE";
    public static final String ETAT_PARTIELLEMENT_RECU = "PARTIELLEMENT_RECU";
    public static final String ETAT_RECU = "RECU";
    public static final String ETAT_CLOTURE = "CLOTURE";
    public static final String ETAT_ANNULE = "ANNULE";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(nullable = false, unique = true, length = 50)
    private String reference;

    @Column(name = "id_tiers", nullable = false)
    private Integer idTiers;

    @Column(name = "id_decision", nullable = false)
    private Integer idDecision;

    @Column(name = "id_consultation")
    private Integer idConsultation;

    @Column(name = "id_depot", nullable = false)
    private Integer idDepot;

    @Column(name = "id_unite_imputation", nullable = false)
    private Integer idUniteImputation;

    @Column(nullable = false)
    private Integer exercice;

    @Column(name = "nature_budget", nullable = false, length = 30)
    private String natureBudget = "APPROVISIONNEMENT";

    @Column(name = "date_commande", nullable = false)
    private LocalDate dateCommande = LocalDate.now();

    @Column(name = "date_livraison_prevue")
    private LocalDate dateLivraisonPrevue;

    @Column(name = "conditions_paiement", nullable = false)
    private Integer conditionsPaiement = 30;

    @Column(name = "frais_annexes_ht", nullable = false, precision = 18, scale = 2)
    private BigDecimal fraisAnnexesHt = BigDecimal.ZERO.setScale(2);

    @Column(name = "montant_ht", nullable = false, precision = 18, scale = 2)
    private BigDecimal montantHt = BigDecimal.ZERO.setScale(2);

    @Column(name = "montant_tva", nullable = false, precision = 18, scale = 2)
    private BigDecimal montantTva = BigDecimal.ZERO.setScale(2);

    @Column(name = "montant_ttc", nullable = false, precision = 18, scale = 2)
    private BigDecimal montantTtc = BigDecimal.ZERO.setScale(2);

    @Column(name = "montant_engage_ht", nullable = false, precision = 18, scale = 2)
    private BigDecimal montantEngageHt = BigDecimal.ZERO.setScale(2);

    @Column(name = "version_contrat", nullable = false)
    private Integer versionContrat = 1;

    @Column(name = "id_document_pdf")
    private Integer idDocumentPdf;

    @Column(name = "id_acheteur", nullable = false)
    private Integer idAcheteur;

    @Column(name = "id_valideur")
    private Integer idValideur;

    @Column(nullable = false, length = 30)
    private String etat = ETAT_BROUILLON;

    @Column(name = "motif_cloture_annulation", columnDefinition = "TEXT")
    private String motifClotureAnnulation;

    @Column(name = "date_creation", nullable = false)
    private LocalDateTime dateCreation = LocalDateTime.now();

    @Version
    @Column(nullable = false)
    private Integer version = 0;

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }
    public String getReference() { return reference; }
    public void setReference(String reference) { this.reference = reference; }
    public Integer getIdTiers() { return idTiers; }
    public void setIdTiers(Integer idTiers) { this.idTiers = idTiers; }
    public Integer getIdDecision() { return idDecision; }
    public void setIdDecision(Integer idDecision) { this.idDecision = idDecision; }
    public Integer getIdConsultation() { return idConsultation; }
    public void setIdConsultation(Integer idConsultation) { this.idConsultation = idConsultation; }
    public Integer getIdDepot() { return idDepot; }
    public void setIdDepot(Integer idDepot) { this.idDepot = idDepot; }
    public Integer getIdUniteImputation() { return idUniteImputation; }
    public void setIdUniteImputation(Integer idUniteImputation) { this.idUniteImputation = idUniteImputation; }
    public Integer getExercice() { return exercice; }
    public void setExercice(Integer exercice) { this.exercice = exercice; }
    public String getNatureBudget() { return natureBudget; }
    public void setNatureBudget(String natureBudget) { this.natureBudget = natureBudget; }
    public LocalDate getDateCommande() { return dateCommande; }
    public void setDateCommande(LocalDate dateCommande) { this.dateCommande = dateCommande; }
    public LocalDate getDateLivraisonPrevue() { return dateLivraisonPrevue; }
    public void setDateLivraisonPrevue(LocalDate dateLivraisonPrevue) { this.dateLivraisonPrevue = dateLivraisonPrevue; }
    public Integer getConditionsPaiement() { return conditionsPaiement; }
    public void setConditionsPaiement(Integer conditionsPaiement) { this.conditionsPaiement = conditionsPaiement; }
    public BigDecimal getFraisAnnexesHt() { return fraisAnnexesHt; }
    public void setFraisAnnexesHt(BigDecimal fraisAnnexesHt) { this.fraisAnnexesHt = fraisAnnexesHt; }
    public BigDecimal getMontantHt() { return montantHt; }
    public void setMontantHt(BigDecimal montantHt) { this.montantHt = montantHt; }
    public BigDecimal getMontantTva() { return montantTva; }
    public void setMontantTva(BigDecimal montantTva) { this.montantTva = montantTva; }
    public BigDecimal getMontantTtc() { return montantTtc; }
    public void setMontantTtc(BigDecimal montantTtc) { this.montantTtc = montantTtc; }
    public BigDecimal getMontantEngageHt() { return montantEngageHt; }
    public void setMontantEngageHt(BigDecimal montantEngageHt) { this.montantEngageHt = montantEngageHt; }
    public Integer getVersionContrat() { return versionContrat; }
    public void setVersionContrat(Integer versionContrat) { this.versionContrat = versionContrat; }
    public Integer getIdDocumentPdf() { return idDocumentPdf; }
    public void setIdDocumentPdf(Integer idDocumentPdf) { this.idDocumentPdf = idDocumentPdf; }
    public Integer getIdAcheteur() { return idAcheteur; }
    public void setIdAcheteur(Integer idAcheteur) { this.idAcheteur = idAcheteur; }
    public Integer getIdValideur() { return idValideur; }
    public void setIdValideur(Integer idValideur) { this.idValideur = idValideur; }
    public String getEtat() { return etat; }
    public void setEtat(String etat) { this.etat = etat; }
    public String getMotifClotureAnnulation() { return motifClotureAnnulation; }
    public void setMotifClotureAnnulation(String motifClotureAnnulation) { this.motifClotureAnnulation = motifClotureAnnulation; }
    public LocalDateTime getDateCreation() { return dateCreation; }
    public void setDateCreation(LocalDateTime dateCreation) { this.dateCreation = dateCreation; }
    public Integer getVersion() { return version; }
    public void setVersion(Integer version) { this.version = version; }
}
