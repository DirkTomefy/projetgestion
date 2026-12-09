package s5.itu.projetgestion.model.approvisionnement.referentiel;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
@Table(name = "tiers")
public class Tiers {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(nullable = false, unique = true, length = 50)
    private String code;

    @Column(nullable = false, length = 20)
    private String type = "FOURNISSEUR";

    @Column(name = "raison_sociale", nullable = false, length = 200)
    private String raisonSociale;

    @Column(length = 50)
    private String nif;

    @Column(length = 50)
    private String stat;

    @Column(length = 255)
    private String adresse;

    @Column(length = 150)
    private String email;

    @Column(length = 50)
    private String telephone;

    @Column(name = "delai_paiement", nullable = false)
    private Integer delaiPaiement = 30;

    @Column(nullable = false, length = 10)
    private String devise = "MGA";

    @Column(name = "note_qualite", nullable = false, precision = 4, scale = 2)
    private BigDecimal noteQualite = new BigDecimal("12.00");

    @Column(nullable = false, length = 20)
    private String statut = "ACTIF";

    @Column(name = "date_creation", nullable = false)
    private LocalDateTime dateCreation = LocalDateTime.now();

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }
    public String getCode() { return code; }
    public void setCode(String code) { this.code = code; }
    public String getType() { return type; }
    public void setType(String type) { this.type = type; }
    public String getRaisonSociale() { return raisonSociale; }
    public void setRaisonSociale(String raisonSociale) { this.raisonSociale = raisonSociale; }
    public String getNif() { return nif; }
    public void setNif(String nif) { this.nif = nif; }
    public String getStat() { return stat; }
    public void setStat(String stat) { this.stat = stat; }
    public String getAdresse() { return adresse; }
    public void setAdresse(String adresse) { this.adresse = adresse; }
    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }
    public String getTelephone() { return telephone; }
    public void setTelephone(String telephone) { this.telephone = telephone; }
    public Integer getDelaiPaiement() { return delaiPaiement; }
    public void setDelaiPaiement(Integer delaiPaiement) { this.delaiPaiement = delaiPaiement; }
    public String getDevise() { return devise; }
    public void setDevise(String devise) { this.devise = devise; }
    public BigDecimal getNoteQualite() { return noteQualite; }
    public void setNoteQualite(BigDecimal noteQualite) { this.noteQualite = noteQualite; }
    public String getStatut() { return statut; }
    public void setStatut(String statut) { this.statut = statut; }
    public LocalDateTime getDateCreation() { return dateCreation; }
    public void setDateCreation(LocalDateTime dateCreation) { this.dateCreation = dateCreation; }
}
