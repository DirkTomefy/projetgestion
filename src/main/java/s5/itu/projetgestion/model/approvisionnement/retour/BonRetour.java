package s5.itu.projetgestion.model.approvisionnement.retour;

import jakarta.persistence.*;
import java.time.LocalDate;

@Entity
@Table(name = "bon_retour")
public class BonRetour {

    public static final String ETAT_BROUILLON = "BROUILLON";
    public static final String ETAT_VALIDE = "VALIDE";
    public static final String ETAT_AVOIR_RECU = "AVOIR_RECU";
    public static final String ETAT_REMPLACE = "REMPLACE";

    public static final String SUITE_AVOIR = "AVOIR";
    public static final String SUITE_REMPLACEMENT = "REMPLACEMENT";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(nullable = false, unique = true, length = 50)
    private String reference;

    @Column(name = "id_reception", nullable = false)
    private Integer idReception;

    @Column(name = "id_reclamation")
    private Integer idReclamation;

    @Column(name = "id_tiers", nullable = false)
    private Integer idTiers;

    @Column(name = "date_retour", nullable = false)
    private LocalDate dateRetour = LocalDate.now();

    @Column(nullable = false, length = 20)
    private String suite;

    @Column(name = "id_reception_remplacement")
    private Integer idReceptionRemplacement;

    @Column(nullable = false, length = 20)
    private String etat = ETAT_BROUILLON;

    @Column(name = "stock_impacte", nullable = false)
    private Boolean stockImpacte = Boolean.FALSE;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String motif;

    @Column(name = "id_user", nullable = false)
    private Integer idUser;

    @Version
    @Column(nullable = false)
    private Integer version = 0;

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }
    public String getReference() { return reference; }
    public void setReference(String reference) { this.reference = reference; }
    public Integer getIdReception() { return idReception; }
    public void setIdReception(Integer idReception) { this.idReception = idReception; }
    public Integer getIdReclamation() { return idReclamation; }
    public void setIdReclamation(Integer idReclamation) { this.idReclamation = idReclamation; }
    public Integer getIdTiers() { return idTiers; }
    public void setIdTiers(Integer idTiers) { this.idTiers = idTiers; }
    public LocalDate getDateRetour() { return dateRetour; }
    public void setDateRetour(LocalDate dateRetour) { this.dateRetour = dateRetour; }
    public String getSuite() { return suite; }
    public void setSuite(String suite) { this.suite = suite; }
    public Integer getIdReceptionRemplacement() { return idReceptionRemplacement; }
    public void setIdReceptionRemplacement(Integer idReceptionRemplacement) { this.idReceptionRemplacement = idReceptionRemplacement; }
    public String getEtat() { return etat; }
    public void setEtat(String etat) { this.etat = etat; }
    public Boolean getStockImpacte() { return stockImpacte; }
    public void setStockImpacte(Boolean stockImpacte) { this.stockImpacte = stockImpacte; }
    public String getMotif() { return motif; }
    public void setMotif(String motif) { this.motif = motif; }
    public Integer getIdUser() { return idUser; }
    public void setIdUser(Integer idUser) { this.idUser = idUser; }
    public Integer getVersion() { return version; }
    public void setVersion(Integer version) { this.version = version; }
}
