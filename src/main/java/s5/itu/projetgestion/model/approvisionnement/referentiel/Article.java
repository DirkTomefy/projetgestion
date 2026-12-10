package s5.itu.projetgestion.model.approvisionnement.referentiel;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
@Table(name = "article")
public class Article {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(nullable = false, unique = true, length = 50)
    private String sku;

    @Column(nullable = false, length = 200)
    private String libelle;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Column(name = "id_famille", nullable = false)
    private Integer idFamille;

    /** PRODUIT | SERVICE | IMMOBILISATION : nature de l'article, distincte de sa catégorie d'usage. */
    @Column(name = "type_article", nullable = false, length = 20)
    private String typeArticle = "PRODUIT";

    @Column(nullable = false, length = 30)
    private String categorie;

    @Column(name = "id_unite_base", nullable = false)
    private Integer idUniteBase;

    @Column(name = "taux_tva", nullable = false, precision = 5, scale = 2)
    private BigDecimal tauxTva = new BigDecimal("20.00");

    @Column(nullable = false, length = 10)
    private String valorisation = "CUMP";

    @Column(nullable = false, length = 10)
    private String tracabilite = "AUCUN";

    @Column(name = "est_stockable", nullable = false)
    private boolean estStockable = true;

    @Column(nullable = false)
    private boolean actif = true;

    @Column(name = "date_creation", nullable = false)
    private LocalDateTime dateCreation = LocalDateTime.now();

    /** Durée de vie (mois) proposée par défaut pour les fiches d'immobilisation de cet article. */
    @Column(name = "duree_vie_mois")
    private Integer dureeVieMois;

    public Integer getDureeVieMois() { return dureeVieMois; }
    public void setDureeVieMois(Integer dureeVieMois) { this.dureeVieMois = dureeVieMois; }

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }
    public String getSku() { return sku; }
    public void setSku(String sku) { this.sku = sku; }
    public String getLibelle() { return libelle; }
    public void setLibelle(String libelle) { this.libelle = libelle; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public Integer getIdFamille() { return idFamille; }
    public void setIdFamille(Integer idFamille) { this.idFamille = idFamille; }
    public String getTypeArticle() { return typeArticle; }
    public void setTypeArticle(String typeArticle) { this.typeArticle = typeArticle; }
    public String getCategorie() { return categorie; }
    public void setCategorie(String categorie) { this.categorie = categorie; }
    public Integer getIdUniteBase() { return idUniteBase; }
    public void setIdUniteBase(Integer idUniteBase) { this.idUniteBase = idUniteBase; }
    public BigDecimal getTauxTva() { return tauxTva; }
    public void setTauxTva(BigDecimal tauxTva) { this.tauxTva = tauxTva; }
    public String getValorisation() { return valorisation; }
    public void setValorisation(String valorisation) { this.valorisation = valorisation; }
    public String getTracabilite() { return tracabilite; }
    public void setTracabilite(String tracabilite) { this.tracabilite = tracabilite; }
    public boolean isEstStockable() { return estStockable; }
    public void setEstStockable(boolean estStockable) { this.estStockable = estStockable; }
    public boolean isActif() { return actif; }
    public void setActif(boolean actif) { this.actif = actif; }
    public LocalDateTime getDateCreation() { return dateCreation; }
    public void setDateCreation(LocalDateTime dateCreation) { this.dateCreation = dateCreation; }
}
