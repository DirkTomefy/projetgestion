package s5.itu.projetgestion.model.approvisionnement.commande;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "avenant_bc")
public class AvenantBc {

    public static final String ETAT_BROUILLON = "BROUILLON";
    public static final String ETAT_EN_ATTENTE_FINANCE = "EN_ATTENTE_FINANCE";
    public static final String ETAT_EN_ATTENTE_DG = "EN_ATTENTE_DG";
    public static final String ETAT_APPLIQUE = "APPLIQUE";
    public static final String ETAT_REFUSE = "REFUSE";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(name = "id_bc", nullable = false)
    private Integer idBc;

    @Column(name = "numero_version", nullable = false)
    private Integer numeroVersion;

    @Column(nullable = false)
    private Boolean critique = Boolean.FALSE;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String motif;

    @Column(name = "snapshot_avant", nullable = false, columnDefinition = "TEXT")
    private String snapshotAvant;

    @Column(name = "snapshot_apres", nullable = false, columnDefinition = "TEXT")
    private String snapshotApres;

    @Column(nullable = false, length = 30)
    private String etat = ETAT_BROUILLON;

    @Column(name = "id_user_createur", nullable = false)
    private Integer idUserCreateur;

    @Column(name = "id_user_finance")
    private Integer idUserFinance;

    @Column(name = "id_user_dg")
    private Integer idUserDg;

    @Column(name = "date_creation", nullable = false)
    private LocalDateTime dateCreation = LocalDateTime.now();

    @Column(name = "date_validation")
    private LocalDateTime dateValidation;

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }
    public Integer getIdBc() { return idBc; }
    public void setIdBc(Integer idBc) { this.idBc = idBc; }
    public Integer getNumeroVersion() { return numeroVersion; }
    public void setNumeroVersion(Integer numeroVersion) { this.numeroVersion = numeroVersion; }
    public Boolean getCritique() { return critique; }
    public void setCritique(Boolean critique) { this.critique = critique; }
    public String getMotif() { return motif; }
    public void setMotif(String motif) { this.motif = motif; }
    public String getSnapshotAvant() { return snapshotAvant; }
    public void setSnapshotAvant(String snapshotAvant) { this.snapshotAvant = snapshotAvant; }
    public String getSnapshotApres() { return snapshotApres; }
    public void setSnapshotApres(String snapshotApres) { this.snapshotApres = snapshotApres; }
    public String getEtat() { return etat; }
    public void setEtat(String etat) { this.etat = etat; }
    public Integer getIdUserCreateur() { return idUserCreateur; }
    public void setIdUserCreateur(Integer idUserCreateur) { this.idUserCreateur = idUserCreateur; }
    public Integer getIdUserFinance() { return idUserFinance; }
    public void setIdUserFinance(Integer idUserFinance) { this.idUserFinance = idUserFinance; }
    public Integer getIdUserDg() { return idUserDg; }
    public void setIdUserDg(Integer idUserDg) { this.idUserDg = idUserDg; }
    public LocalDateTime getDateCreation() { return dateCreation; }
    public void setDateCreation(LocalDateTime dateCreation) { this.dateCreation = dateCreation; }
    public LocalDateTime getDateValidation() { return dateValidation; }
    public void setDateValidation(LocalDateTime dateValidation) { this.dateValidation = dateValidation; }
}
