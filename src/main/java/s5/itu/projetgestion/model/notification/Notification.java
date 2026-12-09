package s5.itu.projetgestion.model.notification;

import jakarta.persistence.*;
import s5.itu.projetgestion.model.auth.User;

import java.time.LocalDateTime;

/**
 * Notification dans l'application (cloche du menu). Une ligne par destinataire.
 * lien : route du front Vue à ouvrir (ex. /rh/propositions/12).
 */
@Entity
@Table(name = "notification", indexes = {
        @Index(name = "idx_notification_user_lu", columnList = "id_utilisateur, lu")
})
public class Notification {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "id_utilisateur", nullable = false)
    private User utilisateur;

    @Column(nullable = false, length = 50)
    private String type;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String message;

    @Column(length = 500)
    private String lien;

    @Column(nullable = false)
    private boolean lu = false;

    @Column(name = "date_creation", nullable = false)
    private LocalDateTime dateCreation;

    @Column(length = 30)
    private String module = "RH";

    public Integer getId() {
        return id;
    }

    public void setId(Integer id) {
        this.id = id;
    }

    public User getUtilisateur() {
        return utilisateur;
    }

    public void setUtilisateur(User utilisateur) {
        this.utilisateur = utilisateur;
    }

    public String getType() {
        return type;
    }

    public void setType(String type) {
        this.type = type;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }

    public String getLien() {
        return lien;
    }

    public void setLien(String lien) {
        this.lien = lien;
    }

    public boolean isLu() {
        return lu;
    }

    public void setLu(boolean lu) {
        this.lu = lu;
    }

    public LocalDateTime getDateCreation() {
        return dateCreation;
    }

    public void setDateCreation(LocalDateTime dateCreation) {
        this.dateCreation = dateCreation;
    }

    public String getModule() {
        return module;
    }

    public void setModule(String module) {
        this.module = (module == null || module.isBlank()) ? "RH" : module;
    }

    @PrePersist
    void initializeDateCreation() {
        if (dateCreation == null) {
            dateCreation = LocalDateTime.now();
        }
    }
}