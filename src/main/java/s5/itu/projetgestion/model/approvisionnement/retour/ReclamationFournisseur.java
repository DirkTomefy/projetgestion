package s5.itu.projetgestion.model.approvisionnement.retour;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "reclamation_fournisseur")
public class ReclamationFournisseur {

    public static final String STATUT_OUVERTE = "OUVERTE";
    public static final String STATUT_EN_COURS = "EN_COURS";
    public static final String STATUT_CLOTUREE = "CLOTUREE";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(nullable = false, unique = true, length = 50)
    private String reference;

    @Column(name = "id_tiers", nullable = false)
    private Integer idTiers;

    @Column(name = "id_reception", nullable = false)
    private Integer idReception;

    @Column(name = "id_reception_ligne")
    private Integer idReceptionLigne;

    @Column(nullable = false, length = 30)
    private String type;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String description;

    @Column(name = "id_document_preuve")
    private Integer idDocumentPreuve;

    @Column(nullable = false, length = 20)
    private String statut = STATUT_OUVERTE;

    @Column(name = "id_user", nullable = false)
    private Integer idUser;

    @Column(name = "date_creation", nullable = false)
    private LocalDateTime dateCreation = LocalDateTime.now();

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }
    public String getReference() { return reference; }
    public void setReference(String reference) { this.reference = reference; }
    public Integer getIdTiers() { return idTiers; }
    public void setIdTiers(Integer idTiers) { this.idTiers = idTiers; }
    public Integer getIdReception() { return idReception; }
    public void setIdReception(Integer idReception) { this.idReception = idReception; }
    public Integer getIdReceptionLigne() { return idReceptionLigne; }
    public void setIdReceptionLigne(Integer idReceptionLigne) { this.idReceptionLigne = idReceptionLigne; }
    public String getType() { return type; }
    public void setType(String type) { this.type = type; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public Integer getIdDocumentPreuve() { return idDocumentPreuve; }
    public void setIdDocumentPreuve(Integer idDocumentPreuve) { this.idDocumentPreuve = idDocumentPreuve; }
    public String getStatut() { return statut; }
    public void setStatut(String statut) { this.statut = statut; }
    public Integer getIdUser() { return idUser; }
    public void setIdUser(Integer idUser) { this.idUser = idUser; }
    public LocalDateTime getDateCreation() { return dateCreation; }
    public void setDateCreation(LocalDateTime dateCreation) { this.dateCreation = dateCreation; }
}
