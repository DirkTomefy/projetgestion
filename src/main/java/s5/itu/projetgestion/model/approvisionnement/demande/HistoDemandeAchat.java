package s5.itu.projetgestion.model.approvisionnement.demande;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "histo_demande_achat")
public class HistoDemandeAchat {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(name = "id_da", nullable = false)
    private Integer idDa;

    @Column(name = "id_ligne")
    private Integer idLigne;

    @Column(name = "etat_avant", length = 30)
    private String etatAvant;

    @Column(name = "etat_apres", nullable = false, length = 30)
    private String etatApres;

    @Column(nullable = false, length = 50)
    private String action;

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

    public Integer getIdDa() { return idDa; }
    public void setIdDa(Integer idDa) { this.idDa = idDa; }

    public Integer getIdLigne() { return idLigne; }
    public void setIdLigne(Integer idLigne) { this.idLigne = idLigne; }

    public String getEtatAvant() { return etatAvant; }
    public void setEtatAvant(String etatAvant) { this.etatAvant = etatAvant; }

    public String getEtatApres() { return etatApres; }
    public void setEtatApres(String etatApres) { this.etatApres = etatApres; }

    public String getAction() { return action; }
    public void setAction(String action) { this.action = action; }

    public Integer getIdUser() { return idUser; }
    public void setIdUser(Integer idUser) { this.idUser = idUser; }

    public String getMentionDelegation() { return mentionDelegation; }
    public void setMentionDelegation(String mentionDelegation) { this.mentionDelegation = mentionDelegation; }

    public String getCommentaire() { return commentaire; }
    public void setCommentaire(String commentaire) { this.commentaire = commentaire; }

    public LocalDateTime getDateAction() { return dateAction; }
    public void setDateAction(LocalDateTime dateAction) { this.dateAction = dateAction; }
}
