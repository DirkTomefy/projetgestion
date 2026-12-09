package s5.itu.projetgestion.model.approvisionnement.referentiel;

import jakarta.persistence.*;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Entity
@Table(name = "coordonnees_bancaires_tiers")
public class CoordonneesBancairesTiers {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(name = "id_tiers", nullable = false)
    private Integer idTiers;

    @Column(nullable = false, length = 150)
    private String banque;

    @Column(length = 150)
    private String agence;

    @Column(nullable = false, length = 200)
    private String titulaire;

    @Column(nullable = false, length = 50)
    private String iban;

    @Column(name = "date_debut", nullable = false)
    private LocalDate dateDebut = LocalDate.now();

    @Column(name = "date_fin")
    private LocalDate dateFin;

    @Column(nullable = false)
    private boolean actif = true;

    @Column(name = "id_user_saisie")
    private Integer idUserSaisie;

    @Column(name = "date_saisie", nullable = false)
    private LocalDateTime dateSaisie = LocalDateTime.now();

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }
    public Integer getIdTiers() { return idTiers; }
    public void setIdTiers(Integer idTiers) { this.idTiers = idTiers; }
    public String getBanque() { return banque; }
    public void setBanque(String banque) { this.banque = banque; }
    public String getAgence() { return agence; }
    public void setAgence(String agence) { this.agence = agence; }
    public String getTitulaire() { return titulaire; }
    public void setTitulaire(String titulaire) { this.titulaire = titulaire; }
    public String getIban() { return iban; }
    public void setIban(String iban) { this.iban = iban; }
    public LocalDate getDateDebut() { return dateDebut; }
    public void setDateDebut(LocalDate dateDebut) { this.dateDebut = dateDebut; }
    public LocalDate getDateFin() { return dateFin; }
    public void setDateFin(LocalDate dateFin) { this.dateFin = dateFin; }
    public boolean isActif() { return actif; }
    public void setActif(boolean actif) { this.actif = actif; }
    public Integer getIdUserSaisie() { return idUserSaisie; }
    public void setIdUserSaisie(Integer idUserSaisie) { this.idUserSaisie = idUserSaisie; }
    public LocalDateTime getDateSaisie() { return dateSaisie; }
    public void setDateSaisie(LocalDateTime dateSaisie) { this.dateSaisie = dateSaisie; }
}
