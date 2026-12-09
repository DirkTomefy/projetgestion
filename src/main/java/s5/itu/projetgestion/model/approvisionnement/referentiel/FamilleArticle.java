package s5.itu.projetgestion.model.approvisionnement.referentiel;

import jakarta.persistence.*;

@Entity
@Table(name = "famille_article")
public class FamilleArticle {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(nullable = false, unique = true, length = 30)
    private String code;

    @Column(nullable = false, length = 150)
    private String libelle;

    @Column(name = "arbitrage_dg_obligatoire", nullable = false)
    private boolean arbitrageDgObligatoire = false;

    @Column(nullable = false)
    private boolean actif = true;

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }
    public String getCode() { return code; }
    public void setCode(String code) { this.code = code; }
    public String getLibelle() { return libelle; }
    public void setLibelle(String libelle) { this.libelle = libelle; }
    public boolean isArbitrageDgObligatoire() { return arbitrageDgObligatoire; }
    public void setArbitrageDgObligatoire(boolean arbitrageDgObligatoire) { this.arbitrageDgObligatoire = arbitrageDgObligatoire; }
    public boolean isActif() { return actif; }
    public void setActif(boolean actif) { this.actif = actif; }
}
