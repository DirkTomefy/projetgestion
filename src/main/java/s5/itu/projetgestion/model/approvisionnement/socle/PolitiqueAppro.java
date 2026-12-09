package s5.itu.projetgestion.model.approvisionnement.socle;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "politique_appro")
public class PolitiqueAppro {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(nullable = false, unique = true, length = 80)
    private String cle;

    @Column(length = 255)
    private String valeur;

    @Column(length = 255)
    private String description;

    @Column(name = "date_modification", nullable = false)
    private LocalDateTime dateModification = LocalDateTime.now();

    @Column(name = "id_user_modification")
    private Integer idUserModification;

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }
    public String getCle() { return cle; }
    public void setCle(String cle) { this.cle = cle; }
    public String getValeur() { return valeur; }
    public void setValeur(String valeur) { this.valeur = valeur; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public LocalDateTime getDateModification() { return dateModification; }
    public void setDateModification(LocalDateTime dateModification) { this.dateModification = dateModification; }
    public Integer getIdUserModification() { return idUserModification; }
    public void setIdUserModification(Integer idUserModification) { this.idUserModification = idUserModification; }
}
