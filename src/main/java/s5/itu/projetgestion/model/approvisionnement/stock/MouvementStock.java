package s5.itu.projetgestion.model.approvisionnement.stock;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;

@Entity
@Table(name = "mouvement_stock")
public class MouvementStock {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(nullable = false, unique = true, length = 50)
    private String reference;

    @Column(nullable = false, length = 30)
    private String type;

    @Column(name = "id_article", nullable = false)
    private Integer idArticle;

    @Column(name = "source")
    private Integer source;

    @Column(name = "destination")
    private Integer destination;

    @Column(nullable = false, precision = 18, scale = 4)
    private BigDecimal quantite;

    @Column(name = "cout_unitaire", nullable = false, precision = 18, scale = 4)
    private BigDecimal coutUnitaire = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);

    @Column(nullable = false, precision = 18, scale = 2)
    private BigDecimal valeur = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);

    @Column(name = "id_lot")
    private Integer idLot;

    @Column(name = "type_origine", nullable = false, length = 40)
    private String typeOrigine;

    @Column(name = "id_origine", nullable = false)
    private Integer idOrigine;

    @Column(columnDefinition = "TEXT")
    private String motif;

    @Column(name = "id_user", nullable = false)
    private Integer idUser;

    @Column(name = "date_mouvement", nullable = false)
    private LocalDateTime dateMouvement = LocalDateTime.now();

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }
    public String getReference() { return reference; }
    public void setReference(String reference) { this.reference = reference; }
    public String getType() { return type; }
    public void setType(String type) { this.type = type; }
    public Integer getIdArticle() { return idArticle; }
    public void setIdArticle(Integer idArticle) { this.idArticle = idArticle; }
    public Integer getSource() { return source; }
    public void setSource(Integer source) { this.source = source; }
    public Integer getDestination() { return destination; }
    public void setDestination(Integer destination) { this.destination = destination; }
    public BigDecimal getQuantite() { return quantite; }
    public void setQuantite(BigDecimal quantite) { this.quantite = quantite; }
    public BigDecimal getCoutUnitaire() { return coutUnitaire; }
    public void setCoutUnitaire(BigDecimal coutUnitaire) { this.coutUnitaire = coutUnitaire; }
    public BigDecimal getValeur() { return valeur; }
    public void setValeur(BigDecimal valeur) { this.valeur = valeur; }
    public Integer getIdLot() { return idLot; }
    public void setIdLot(Integer idLot) { this.idLot = idLot; }
    public String getTypeOrigine() { return typeOrigine; }
    public void setTypeOrigine(String typeOrigine) { this.typeOrigine = typeOrigine; }
    public Integer getIdOrigine() { return idOrigine; }
    public void setIdOrigine(Integer idOrigine) { this.idOrigine = idOrigine; }
    public String getMotif() { return motif; }
    public void setMotif(String motif) { this.motif = motif; }
    public Integer getIdUser() { return idUser; }
    public void setIdUser(Integer idUser) { this.idUser = idUser; }
    public LocalDateTime getDateMouvement() { return dateMouvement; }
    public void setDateMouvement(LocalDateTime dateMouvement) { this.dateMouvement = dateMouvement; }
}
