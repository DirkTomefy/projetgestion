package s5.itu.projetgestion.model.approvisionnement.referentiel;

import jakarta.persistence.*;

@Entity
@Table(name = "entite_legale")
public class EntiteLegale {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(nullable = false, unique = true, length = 30)
    private String code;

    @Column(nullable = false, length = 200)
    private String libelle;

    @Column(length = 50)
    private String nif;

    @Column(length = 50)
    private String stat;

    @Column(nullable = false)
    private boolean actif = true;

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }
    public String getCode() { return code; }
    public void setCode(String code) { this.code = code; }
    public String getLibelle() { return libelle; }
    public void setLibelle(String libelle) { this.libelle = libelle; }
    public String getNif() { return nif; }
    public void setNif(String nif) { this.nif = nif; }
    public String getStat() { return stat; }
    public void setStat(String stat) { this.stat = stat; }
    public boolean isActif() { return actif; }
    public void setActif(boolean actif) { this.actif = actif; }
}
