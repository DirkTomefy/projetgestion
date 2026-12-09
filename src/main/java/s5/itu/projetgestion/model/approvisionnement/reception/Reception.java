package s5.itu.projetgestion.model.approvisionnement.reception;

import jakarta.persistence.*;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Entity
@Table(name = "reception")
public class Reception {

    public static final String ETAT_BROUILLON = "BROUILLON";
    public static final String ETAT_CONTROLE_QUALITE = "CONTROLE_QUALITE";
    public static final String ETAT_VALIDEE = "VALIDEE";
    public static final String ETAT_ANNULEE = "ANNULEE";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(nullable = false, unique = true, length = 50)
    private String reference;

    @Column(name = "id_bc", nullable = false)
    private Integer idBc;

    @Column(name = "id_depot", nullable = false)
    private Integer idDepot;

    @Column(name = "num_bl", nullable = false, length = 80)
    private String numBl;

    @Column(name = "date_reception", nullable = false)
    private LocalDate dateReception = LocalDate.now();

    @Column(name = "id_document_bl")
    private Integer idDocumentBl;

    @Column(name = "autoriser_surplus", nullable = false)
    private Boolean autoriserSurplus = Boolean.FALSE;

    @Column(name = "motif_surplus", columnDefinition = "TEXT")
    private String motifSurplus;

    @Column(name = "stock_impacte", nullable = false)
    private Boolean stockImpacte = Boolean.FALSE;

    @Column(nullable = false, length = 30)
    private String etat = ETAT_BROUILLON;

    @Column(name = "id_magasinier", nullable = false)
    private Integer idMagasinier;

    @Column(name = "id_controleur_qualite")
    private Integer idControleurQualite;

    @Column(name = "date_validation")
    private LocalDateTime dateValidation;

    @Version
    @Column(nullable = false)
    private Integer version = 0;

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }
    public String getReference() { return reference; }
    public void setReference(String reference) { this.reference = reference; }
    public Integer getIdBc() { return idBc; }
    public void setIdBc(Integer idBc) { this.idBc = idBc; }
    public Integer getIdDepot() { return idDepot; }
    public void setIdDepot(Integer idDepot) { this.idDepot = idDepot; }
    public String getNumBl() { return numBl; }
    public void setNumBl(String numBl) { this.numBl = numBl; }
    public LocalDate getDateReception() { return dateReception; }
    public void setDateReception(LocalDate dateReception) { this.dateReception = dateReception; }
    public Integer getIdDocumentBl() { return idDocumentBl; }
    public void setIdDocumentBl(Integer idDocumentBl) { this.idDocumentBl = idDocumentBl; }
    public Boolean getAutoriserSurplus() { return autoriserSurplus; }
    public void setAutoriserSurplus(Boolean autoriserSurplus) { this.autoriserSurplus = autoriserSurplus; }
    public String getMotifSurplus() { return motifSurplus; }
    public void setMotifSurplus(String motifSurplus) { this.motifSurplus = motifSurplus; }
    public Boolean getStockImpacte() { return stockImpacte; }
    public void setStockImpacte(Boolean stockImpacte) { this.stockImpacte = stockImpacte; }
    public String getEtat() { return etat; }
    public void setEtat(String etat) { this.etat = etat; }
    public Integer getIdMagasinier() { return idMagasinier; }
    public void setIdMagasinier(Integer idMagasinier) { this.idMagasinier = idMagasinier; }
    public Integer getIdControleurQualite() { return idControleurQualite; }
    public void setIdControleurQualite(Integer idControleurQualite) { this.idControleurQualite = idControleurQualite; }
    public LocalDateTime getDateValidation() { return dateValidation; }
    public void setDateValidation(LocalDateTime dateValidation) { this.dateValidation = dateValidation; }
    public Integer getVersion() { return version; }
    public void setVersion(Integer version) { this.version = version; }
}
