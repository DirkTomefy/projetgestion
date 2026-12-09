package s5.itu.projetgestion.model.approvisionnement.demande;

import jakarta.persistence.*;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Entity
@Table(name = "demande_achat")
public class DemandeAchat {

    public static final String NATURE_MATIERE_PREMIERE = "MATIERE_PREMIERE";
    public static final String NATURE_HORS_MATIERE_PREMIERE = "HORS_MATIERE_PREMIERE";

    public static final String ETAT_BROUILLON = "BROUILLON";
    public static final String ETAT_EN_VALIDATION_N1 = "EN_VALIDATION_N1";
    public static final String ETAT_A_TRAITER_ACHAT = "A_TRAITER_ACHAT";
    public static final String ETAT_EN_COURS_ACHAT = "EN_COURS_ACHAT";
    public static final String ETAT_SERVIE_STOCK = "SERVIE_STOCK";
    public static final String ETAT_COMMANDEE = "COMMANDEE";
    public static final String ETAT_CLOTUREE = "CLOTUREE";
    public static final String ETAT_REFUSEE = "REFUSEE";
    public static final String ETAT_ANNULEE = "ANNULEE";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(nullable = false, unique = true, length = 50)
    private String reference;

    @Column(nullable = false, length = 30)
    private String nature;

    @Column(name = "id_unite_emettrice", nullable = false)
    private Integer idUniteEmettrice;

    @Column(name = "id_unite_imputation", nullable = false)
    private Integer idUniteImputation;

    @Column(name = "id_demandeur", nullable = false)
    private Integer idDemandeur;

    @Column(name = "id_poste_valideur_n1")
    private Integer idPosteValideurN1;

    @Column(name = "id_depot_cible")
    private Integer idDepotCible;

    @Column(name = "date_souhaitee", nullable = false)
    private LocalDate dateSouhaitee;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String justification;

    @Column(nullable = false, length = 30)
    private String etat = ETAT_BROUILLON;

    @Column(name = "motif_refus_annulation", columnDefinition = "TEXT")
    private String motifRefusAnnulation;

    @Column(name = "date_servie_stock")
    private LocalDateTime dateServieStock;

    @Column(name = "date_reception_interne")
    private LocalDateTime dateReceptionInterne;

    @Column(name = "date_creation", nullable = false)
    private LocalDateTime dateCreation = LocalDateTime.now();

    @Version
    @Column(nullable = false)
    private Integer version = 0;

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }

    public String getReference() { return reference; }
    public void setReference(String reference) { this.reference = reference; }

    public String getNature() { return nature; }
    public void setNature(String nature) { this.nature = nature; }

    public Integer getIdUniteEmettrice() { return idUniteEmettrice; }
    public void setIdUniteEmettrice(Integer idUniteEmettrice) { this.idUniteEmettrice = idUniteEmettrice; }

    public Integer getIdUniteImputation() { return idUniteImputation; }
    public void setIdUniteImputation(Integer idUniteImputation) { this.idUniteImputation = idUniteImputation; }

    public Integer getIdDemandeur() { return idDemandeur; }
    public void setIdDemandeur(Integer idDemandeur) { this.idDemandeur = idDemandeur; }

    public Integer getIdPosteValideurN1() { return idPosteValideurN1; }
    public void setIdPosteValideurN1(Integer idPosteValideurN1) { this.idPosteValideurN1 = idPosteValideurN1; }

    public Integer getIdDepotCible() { return idDepotCible; }
    public void setIdDepotCible(Integer idDepotCible) { this.idDepotCible = idDepotCible; }

    public LocalDate getDateSouhaitee() { return dateSouhaitee; }
    public void setDateSouhaitee(LocalDate dateSouhaitee) { this.dateSouhaitee = dateSouhaitee; }

    public String getJustification() { return justification; }
    public void setJustification(String justification) { this.justification = justification; }

    public String getEtat() { return etat; }
    public void setEtat(String etat) { this.etat = etat; }

    public String getMotifRefusAnnulation() { return motifRefusAnnulation; }
    public void setMotifRefusAnnulation(String motifRefusAnnulation) { this.motifRefusAnnulation = motifRefusAnnulation; }

    public LocalDateTime getDateServieStock() { return dateServieStock; }
    public void setDateServieStock(LocalDateTime dateServieStock) { this.dateServieStock = dateServieStock; }

    public LocalDateTime getDateReceptionInterne() { return dateReceptionInterne; }
    public void setDateReceptionInterne(LocalDateTime dateReceptionInterne) { this.dateReceptionInterne = dateReceptionInterne; }

    public LocalDateTime getDateCreation() { return dateCreation; }
    public void setDateCreation(LocalDateTime dateCreation) { this.dateCreation = dateCreation; }

    public Integer getVersion() { return version; }
    public void setVersion(Integer version) { this.version = version; }
}
