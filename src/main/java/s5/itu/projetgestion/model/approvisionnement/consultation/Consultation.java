package s5.itu.projetgestion.model.approvisionnement.consultation;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
@Table(name = "consultation")
public class Consultation {

    public static final String ETAT_OUVERTE = "OUVERTE";
    public static final String ETAT_COMPAREE = "COMPAREE";
    public static final String ETAT_EN_ATTENTE_FINANCE = "EN_ATTENTE_FINANCE";
    public static final String ETAT_EN_ATTENTE_DG = "EN_ATTENTE_DG";
    public static final String ETAT_ARBITREE = "ARBITREE";
    public static final String ETAT_CLOTUREE = "CLOTUREE";
    public static final String ETAT_REJETEE = "REJETEE";

    public static final String MODE_GLOBAL = "GLOBAL";
    public static final String MODE_ALLOTISSEMENT = "ALLOTISSEMENT";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(nullable = false, unique = true, length = 50)
    private String reference;

    @Column(nullable = false, length = 255)
    private String objet;

    @Column(name = "id_unite_imputation", nullable = false)
    private Integer idUniteImputation;

    @Column(nullable = false)
    private Integer exercice;

    @Column(name = "nature_budget", nullable = false, length = 30)
    private String natureBudget = "APPROVISIONNEMENT";

    @Column(name = "id_acheteur", nullable = false)
    private Integer idAcheteur;

    @Column(nullable = false, length = 20)
    private String mode = MODE_GLOBAL;

    @Column(name = "w_prix", nullable = false, precision = 5, scale = 2)
    private BigDecimal wPrix;

    @Column(name = "w_delai", nullable = false, precision = 5, scale = 2)
    private BigDecimal wDelai;

    @Column(name = "w_paiement", nullable = false, precision = 5, scale = 2)
    private BigDecimal wPaiement;

    @Column(name = "w_qualite", nullable = false, precision = 5, scale = 2)
    private BigDecimal wQualite;

    @Column(nullable = false)
    private Boolean derogation = Boolean.FALSE;

    @Column(name = "motif_derogation", length = 30)
    private String motifDerogation;

    @Column(name = "justification_derogation", columnDefinition = "TEXT")
    private String justificationDerogation;

    @Column(name = "id_document_derogation")
    private Integer idDocumentDerogation;

    @Column(name = "motif_transmission_finance", columnDefinition = "TEXT")
    private String motifTransmissionFinance;

    @Column(name = "exiger_arbitrage_dg", nullable = false)
    private Boolean exigerArbitrageDg = Boolean.FALSE;

    @Column(nullable = false, length = 30)
    private String etat = ETAT_OUVERTE;

    @Column(name = "date_creation", nullable = false)
    private LocalDateTime dateCreation = LocalDateTime.now();

    @Version
    @Column(nullable = false)
    private Integer version = 0;

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }
    public String getReference() { return reference; }
    public void setReference(String reference) { this.reference = reference; }
    public String getObjet() { return objet; }
    public void setObjet(String objet) { this.objet = objet; }
    public Integer getIdUniteImputation() { return idUniteImputation; }
    public void setIdUniteImputation(Integer idUniteImputation) { this.idUniteImputation = idUniteImputation; }
    public Integer getExercice() { return exercice; }
    public void setExercice(Integer exercice) { this.exercice = exercice; }
    public String getNatureBudget() { return natureBudget; }
    public void setNatureBudget(String natureBudget) { this.natureBudget = natureBudget; }
    public Integer getIdAcheteur() { return idAcheteur; }
    public void setIdAcheteur(Integer idAcheteur) { this.idAcheteur = idAcheteur; }
    public String getMode() { return mode; }
    public void setMode(String mode) { this.mode = mode; }
    public BigDecimal getWPrix() { return wPrix; }
    public void setWPrix(BigDecimal wPrix) { this.wPrix = wPrix; }
    public BigDecimal getWDelai() { return wDelai; }
    public void setWDelai(BigDecimal wDelai) { this.wDelai = wDelai; }
    public BigDecimal getWPaiement() { return wPaiement; }
    public void setWPaiement(BigDecimal wPaiement) { this.wPaiement = wPaiement; }
    public BigDecimal getWQualite() { return wQualite; }
    public void setWQualite(BigDecimal wQualite) { this.wQualite = wQualite; }
    public Boolean getDerogation() { return derogation; }
    public void setDerogation(Boolean derogation) { this.derogation = derogation; }
    public String getMotifDerogation() { return motifDerogation; }
    public void setMotifDerogation(String motifDerogation) { this.motifDerogation = motifDerogation; }
    public String getJustificationDerogation() { return justificationDerogation; }
    public void setJustificationDerogation(String justificationDerogation) { this.justificationDerogation = justificationDerogation; }
    public Integer getIdDocumentDerogation() { return idDocumentDerogation; }
    public void setIdDocumentDerogation(Integer idDocumentDerogation) { this.idDocumentDerogation = idDocumentDerogation; }
    public String getMotifTransmissionFinance() { return motifTransmissionFinance; }
    public void setMotifTransmissionFinance(String motifTransmissionFinance) { this.motifTransmissionFinance = motifTransmissionFinance; }
    public Boolean getExigerArbitrageDg() { return exigerArbitrageDg; }
    public void setExigerArbitrageDg(Boolean exigerArbitrageDg) { this.exigerArbitrageDg = exigerArbitrageDg; }
    public String getEtat() { return etat; }
    public void setEtat(String etat) { this.etat = etat; }
    public LocalDateTime getDateCreation() { return dateCreation; }
    public void setDateCreation(LocalDateTime dateCreation) { this.dateCreation = dateCreation; }
    public Integer getVersion() { return version; }
    public void setVersion(Integer version) { this.version = version; }
}
