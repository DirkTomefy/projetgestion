package s5.itu.projetgestion.model.approvisionnement.consultation;

import jakarta.persistence.*;
import java.math.BigDecimal;

@Entity
@Table(name = "consultation_ligne")
public class ConsultationLigne {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(name = "id_consultation", nullable = false)
    private Integer idConsultation;

    @Column(name = "id_da_ligne", nullable = false)
    private Integer idDaLigne;

    @Column(name = "id_article", nullable = false)
    private Integer idArticle;

    @Column(name = "id_unite", nullable = false)
    private Integer idUnite;

    @Column(nullable = false, precision = 18, scale = 4)
    private BigDecimal quantite;

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }
    public Integer getIdConsultation() { return idConsultation; }
    public void setIdConsultation(Integer idConsultation) { this.idConsultation = idConsultation; }
    public Integer getIdDaLigne() { return idDaLigne; }
    public void setIdDaLigne(Integer idDaLigne) { this.idDaLigne = idDaLigne; }
    public Integer getIdArticle() { return idArticle; }
    public void setIdArticle(Integer idArticle) { this.idArticle = idArticle; }
    public Integer getIdUnite() { return idUnite; }
    public void setIdUnite(Integer idUnite) { this.idUnite = idUnite; }
    public BigDecimal getQuantite() { return quantite; }
    public void setQuantite(BigDecimal quantite) { this.quantite = quantite; }
}
