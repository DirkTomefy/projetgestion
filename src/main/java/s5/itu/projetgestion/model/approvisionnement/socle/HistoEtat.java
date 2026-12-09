package s5.itu.projetgestion.model.approvisionnement.socle;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "histo_etat")
public class HistoEtat {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(name = "type_entite", nullable = false, length = 40)
    private String typeEntite;

    @Column(name = "id_entite", nullable = false)
    private Integer idEntite;

    @Column(name = "etat_avant", length = 30)
    private String etatAvant;

    @Column(name = "etat_apres", nullable = false, length = 30)
    private String etatApres;

    @Column(name = "id_user")
    private Integer idUser;

    @Column(name = "mention_delegation", length = 200)
    private String mentionDelegation;

    @Column(columnDefinition = "TEXT")
    private String commentaire;

    @Column(name = "date_action", nullable = false)
    private LocalDateTime dateAction = LocalDateTime.now();

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }
    public String getTypeEntite() { return typeEntite; }
    public void setTypeEntite(String typeEntite) { this.typeEntite = typeEntite; }
    public Integer getIdEntite() { return idEntite; }
    public void setIdEntite(Integer idEntite) { this.idEntite = idEntite; }
    public String getEtatAvant() { return etatAvant; }
    public void setEtatAvant(String etatAvant) { this.etatAvant = etatAvant; }
    public String getEtatApres() { return etatApres; }
    public void setEtatApres(String etatApres) { this.etatApres = etatApres; }
    public Integer getIdUser() { return idUser; }
    public void setIdUser(Integer idUser) { this.idUser = idUser; }
    public String getMentionDelegation() { return mentionDelegation; }
    public void setMentionDelegation(String mentionDelegation) { this.mentionDelegation = mentionDelegation; }
    public String getCommentaire() { return commentaire; }
    public void setCommentaire(String commentaire) { this.commentaire = commentaire; }
    public LocalDateTime getDateAction() { return dateAction; }
    public void setDateAction(LocalDateTime dateAction) { this.dateAction = dateAction; }
}
