package s5.itu.projetgestion.model.approvisionnement.socle;

import jakarta.persistence.*;

@Entity
@Table(name = "compteur_reference")
public class CompteurReference {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(nullable = false, length = 20)
    private String prefixe;

    @Column(nullable = false)
    private Integer annee;

    @Column(name = "dernier_numero", nullable = false)
    private Integer dernierNumero = 0;

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }
    public String getPrefixe() { return prefixe; }
    public void setPrefixe(String prefixe) { this.prefixe = prefixe; }
    public Integer getAnnee() { return annee; }
    public void setAnnee(Integer annee) { this.annee = annee; }
    public Integer getDernierNumero() { return dernierNumero; }
    public void setDernierNumero(Integer dernierNumero) { this.dernierNumero = dernierNumero; }
}
