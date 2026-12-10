package s5.itu.projetgestion.model.approvisionnement.inventaire;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

import jakarta.persistence.*;

/** Inventaire d'un dépôt (RG-INV-01..06) : photo théorique figée, comptage, rapprochement, validation, clôture. */
@Entity
@Table(name = "inventaire")
public class Inventaire {

    public static final String ETAT_OUVERT = "OUVERT";
    public static final String ETAT_EN_COMPTAGE = "EN_COMPTAGE";
    public static final String ETAT_RAPPROCHE = "RAPPROCHE";
    public static final String ETAT_EN_VALIDATION = "EN_VALIDATION";
    public static final String ETAT_CLOTURE = "CLOTURE";
    public static final String ETAT_ANNULE = "ANNULE";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(nullable = false, unique = true, length = 50)
    private String reference;

    @Column(name = "id_depot", nullable = false)
    private Integer idDepot;

    @Column(columnDefinition = "TEXT")
    private String perimetre;

    @Column(name = "date_inventaire", nullable = false)
    private LocalDate dateInventaire = LocalDate.now();

    @Column(name = "comptage_aveugle", nullable = false)
    private Boolean comptageAveugle = Boolean.FALSE;

    @Column(nullable = false, length = 20)
    private String etat = ETAT_OUVERT;

    @Column(name = "ecart_valeur_absolu", nullable = false, precision = 18, scale = 2)
    private BigDecimal ecartValeurAbsolu = BigDecimal.ZERO.setScale(2);

    @Column(name = "validation_dg_requise", nullable = false)
    private Boolean validationDgRequise = Boolean.FALSE;

    @Column(name = "stock_impacte", nullable = false)
    private Boolean stockImpacte = Boolean.FALSE;

    @Column(name = "id_user_createur", nullable = false)
    private Integer idUserCreateur;

    @Column(name = "id_user_valideur")
    private Integer idUserValideur;

    @Column(columnDefinition = "TEXT")
    private String commentaire;

    @Column(name = "date_cloture")
    private LocalDateTime dateCloture;

    @Version
    @Column(nullable = false)
    private Integer version = 0;

    public Integer getId() { return id; }
    public String getReference() { return reference; }
    public void setReference(String reference) { this.reference = reference; }
    public Integer getIdDepot() { return idDepot; }
    public void setIdDepot(Integer idDepot) { this.idDepot = idDepot; }
    public String getPerimetre() { return perimetre; }
    public void setPerimetre(String perimetre) { this.perimetre = perimetre; }
    public LocalDate getDateInventaire() { return dateInventaire; }
    public void setDateInventaire(LocalDate dateInventaire) { this.dateInventaire = dateInventaire; }
    public Boolean getComptageAveugle() { return comptageAveugle; }
    public void setComptageAveugle(Boolean comptageAveugle) { this.comptageAveugle = comptageAveugle; }
    public String getEtat() { return etat; }
    public void setEtat(String etat) { this.etat = etat; }
    public BigDecimal getEcartValeurAbsolu() { return ecartValeurAbsolu; }
    public void setEcartValeurAbsolu(BigDecimal ecartValeurAbsolu) { this.ecartValeurAbsolu = ecartValeurAbsolu; }
    public Boolean getValidationDgRequise() { return validationDgRequise; }
    public void setValidationDgRequise(Boolean validationDgRequise) { this.validationDgRequise = validationDgRequise; }
    public Boolean getStockImpacte() { return stockImpacte; }
    public void setStockImpacte(Boolean stockImpacte) { this.stockImpacte = stockImpacte; }
    public Integer getIdUserCreateur() { return idUserCreateur; }
    public void setIdUserCreateur(Integer idUserCreateur) { this.idUserCreateur = idUserCreateur; }
    public Integer getIdUserValideur() { return idUserValideur; }
    public void setIdUserValideur(Integer idUserValideur) { this.idUserValideur = idUserValideur; }
    public String getCommentaire() { return commentaire; }
    public void setCommentaire(String commentaire) { this.commentaire = commentaire; }
    public LocalDateTime getDateCloture() { return dateCloture; }
    public void setDateCloture(LocalDateTime dateCloture) { this.dateCloture = dateCloture; }
    public Integer getVersion() { return version; }
}
