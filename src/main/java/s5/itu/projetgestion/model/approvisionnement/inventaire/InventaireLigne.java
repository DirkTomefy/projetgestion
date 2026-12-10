package s5.itu.projetgestion.model.approvisionnement.inventaire;

import java.math.BigDecimal;

import jakarta.persistence.*;

/** Ligne d'inventaire : un article sur un emplacement, quantité théorique figée, comptée et écart. */
@Entity
@Table(name = "inventaire_ligne")
public class InventaireLigne {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(name = "id_inventaire", nullable = false)
    private Integer idInventaire;

    @Column(name = "id_article", nullable = false)
    private Integer idArticle;

    @Column(name = "id_emplacement", nullable = false)
    private Integer idEmplacement;

    @Column(name = "id_lot")
    private Integer idLot;

    @Column(name = "qte_theorique", nullable = false, precision = 18, scale = 4)
    private BigDecimal qteTheorique;

    @Column(name = "valeur_theorique", nullable = false, precision = 18, scale = 2)
    private BigDecimal valeurTheorique;

    @Column(name = "qte_comptee", precision = 18, scale = 4)
    private BigDecimal qteComptee;

    @Column(name = "ecart_qte", precision = 18, scale = 4)
    private BigDecimal ecartQte;

    @Column(name = "ecart_valeur", precision = 18, scale = 2)
    private BigDecimal ecartValeur;

    @Column(name = "mouvement_pendant_comptage", nullable = false)
    private Boolean mouvementPendantComptage = Boolean.FALSE;

    @Column(length = 255)
    private String commentaire;

    public Integer getId() { return id; }
    public Integer getIdInventaire() { return idInventaire; }
    public void setIdInventaire(Integer idInventaire) { this.idInventaire = idInventaire; }
    public Integer getIdArticle() { return idArticle; }
    public void setIdArticle(Integer idArticle) { this.idArticle = idArticle; }
    public Integer getIdEmplacement() { return idEmplacement; }
    public void setIdEmplacement(Integer idEmplacement) { this.idEmplacement = idEmplacement; }
    public Integer getIdLot() { return idLot; }
    public void setIdLot(Integer idLot) { this.idLot = idLot; }
    public BigDecimal getQteTheorique() { return qteTheorique; }
    public void setQteTheorique(BigDecimal qteTheorique) { this.qteTheorique = qteTheorique; }
    public BigDecimal getValeurTheorique() { return valeurTheorique; }
    public void setValeurTheorique(BigDecimal valeurTheorique) { this.valeurTheorique = valeurTheorique; }
    public BigDecimal getQteComptee() { return qteComptee; }
    public void setQteComptee(BigDecimal qteComptee) { this.qteComptee = qteComptee; }
    public BigDecimal getEcartQte() { return ecartQte; }
    public void setEcartQte(BigDecimal ecartQte) { this.ecartQte = ecartQte; }
    public BigDecimal getEcartValeur() { return ecartValeur; }
    public void setEcartValeur(BigDecimal ecartValeur) { this.ecartValeur = ecartValeur; }
    public Boolean getMouvementPendantComptage() { return mouvementPendantComptage; }
    public void setMouvementPendantComptage(Boolean mouvementPendantComptage) { this.mouvementPendantComptage = mouvementPendantComptage; }
    public String getCommentaire() { return commentaire; }
    public void setCommentaire(String commentaire) { this.commentaire = commentaire; }
}
