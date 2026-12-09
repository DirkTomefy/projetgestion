package s5.itu.projetgestion.model.approvisionnement.consultation;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;

@Entity
@Table(name = "proforma")
public class Proforma {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(name = "id_consultation", nullable = false)
    private Integer idConsultation;

    @Column(name = "id_tiers", nullable = false)
    private Integer idTiers;

    @Column(name = "ref_devis", length = 80)
    private String refDevis;

    @Column(name = "date_devis", nullable = false)
    private LocalDate dateDevis;

    @Column(name = "date_validite")
    private LocalDate dateValidite;

    @Column(name = "delai_livraison", nullable = false)
    private Integer delaiLivraison;

    @Column(name = "delai_paiement", nullable = false)
    private Integer delaiPaiement;

    @Column(name = "frais_annexes", nullable = false, precision = 18, scale = 2)
    private BigDecimal fraisAnnexes = BigDecimal.ZERO.setScale(2);

    @Column(name = "note_qualite", nullable = false, precision = 4, scale = 2)
    private BigDecimal noteQualite;

    @Column(name = "motif_note_qualite", columnDefinition = "TEXT")
    private String motifNoteQualite;

    @Column(name = "montant_total_ht", nullable = false, precision = 18, scale = 2)
    private BigDecimal montantTotalHt = BigDecimal.ZERO.setScale(2);

    @Column(name = "montant_total_ttc", nullable = false, precision = 18, scale = 2)
    private BigDecimal montantTotalTtc = BigDecimal.ZERO.setScale(2);

    @Column(name = "score_global", precision = 6, scale = 2)
    private BigDecimal scoreGlobal;

    @Column(name = "avantages_inconvenients", columnDefinition = "TEXT")
    private String avantagesInconvenients;

    @Column(name = "id_document")
    private Integer idDocument;

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }
    public Integer getIdConsultation() { return idConsultation; }
    public void setIdConsultation(Integer idConsultation) { this.idConsultation = idConsultation; }
    public Integer getIdTiers() { return idTiers; }
    public void setIdTiers(Integer idTiers) { this.idTiers = idTiers; }
    public String getRefDevis() { return refDevis; }
    public void setRefDevis(String refDevis) { this.refDevis = refDevis; }
    public LocalDate getDateDevis() { return dateDevis; }
    public void setDateDevis(LocalDate dateDevis) { this.dateDevis = dateDevis; }
    public LocalDate getDateValidite() { return dateValidite; }
    public void setDateValidite(LocalDate dateValidite) { this.dateValidite = dateValidite; }
    public Integer getDelaiLivraison() { return delaiLivraison; }
    public void setDelaiLivraison(Integer delaiLivraison) { this.delaiLivraison = delaiLivraison; }
    public Integer getDelaiPaiement() { return delaiPaiement; }
    public void setDelaiPaiement(Integer delaiPaiement) { this.delaiPaiement = delaiPaiement; }
    public BigDecimal getFraisAnnexes() { return fraisAnnexes; }
    public void setFraisAnnexes(BigDecimal fraisAnnexes) { this.fraisAnnexes = fraisAnnexes; }
    public BigDecimal getNoteQualite() { return noteQualite; }
    public void setNoteQualite(BigDecimal noteQualite) { this.noteQualite = noteQualite; }
    public String getMotifNoteQualite() { return motifNoteQualite; }
    public void setMotifNoteQualite(String motifNoteQualite) { this.motifNoteQualite = motifNoteQualite; }
    public BigDecimal getMontantTotalHt() { return montantTotalHt; }
    public void setMontantTotalHt(BigDecimal montantTotalHt) { this.montantTotalHt = montantTotalHt; }
    public BigDecimal getMontantTotalTtc() { return montantTotalTtc; }
    public void setMontantTotalTtc(BigDecimal montantTotalTtc) { this.montantTotalTtc = montantTotalTtc; }
    public BigDecimal getScoreGlobal() { return scoreGlobal; }
    public void setScoreGlobal(BigDecimal scoreGlobal) { this.scoreGlobal = scoreGlobal; }
    public String getAvantagesInconvenients() { return avantagesInconvenients; }
    public void setAvantagesInconvenients(String avantagesInconvenients) { this.avantagesInconvenients = avantagesInconvenients; }
    public Integer getIdDocument() { return idDocument; }
    public void setIdDocument(Integer idDocument) { this.idDocument = idDocument; }
}
