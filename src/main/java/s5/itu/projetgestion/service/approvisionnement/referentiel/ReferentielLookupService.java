package s5.itu.projetgestion.service.approvisionnement.referentiel;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import s5.itu.projetgestion.model.approvisionnement.referentiel.Article;
import s5.itu.projetgestion.model.approvisionnement.referentiel.ArticleConversion;
import s5.itu.projetgestion.model.approvisionnement.referentiel.Depot;
import s5.itu.projetgestion.model.approvisionnement.referentiel.Emplacement;
import s5.itu.projetgestion.model.approvisionnement.referentiel.FamilleArticle;
import s5.itu.projetgestion.model.approvisionnement.referentiel.TarifFournisseur;
import s5.itu.projetgestion.model.approvisionnement.referentiel.Tiers;
import s5.itu.projetgestion.model.approvisionnement.referentiel.UniteMesure;
import s5.itu.projetgestion.repository.approvisionnement.referentiel.ArticleConversionRepository;
import s5.itu.projetgestion.repository.approvisionnement.referentiel.ArticleRepository;
import s5.itu.projetgestion.repository.approvisionnement.referentiel.DepotRepository;
import s5.itu.projetgestion.repository.approvisionnement.referentiel.EmplacementRepository;
import s5.itu.projetgestion.repository.approvisionnement.referentiel.FamilleArticleRepository;
import s5.itu.projetgestion.repository.approvisionnement.referentiel.TarifFournisseurRepository;
import s5.itu.projetgestion.repository.approvisionnement.referentiel.TiersRepository;
import s5.itu.projetgestion.repository.approvisionnement.referentiel.UniteMesureRepository;
import s5.itu.projetgestion.service.approvisionnement.port.ReferentielLookupPort;

@Service
@Transactional(readOnly = true)
public class ReferentielLookupService implements ReferentielLookupPort {

    private static final BigDecimal UN = new BigDecimal("1.000000");

    private final ArticleRepository articleRepo;
    private final FamilleArticleRepository familleRepo;
    private final ArticleConversionRepository conversionRepo;
    private final EmplacementRepository emplacementRepo;
    private final TiersRepository tiersRepo;
    private final TarifFournisseurRepository tarifRepo;
    private final UniteMesureRepository uniteRepo;
    private final DepotRepository depotRepo;

    public ReferentielLookupService(ArticleRepository articleRepo,
                                    FamilleArticleRepository familleRepo,
                                    ArticleConversionRepository conversionRepo,
                                    EmplacementRepository emplacementRepo,
                                    TiersRepository tiersRepo,
                                    TarifFournisseurRepository tarifRepo,
                                    UniteMesureRepository uniteRepo,
                                    DepotRepository depotRepo) {
        this.articleRepo = articleRepo;
        this.familleRepo = familleRepo;
        this.conversionRepo = conversionRepo;
        this.emplacementRepo = emplacementRepo;
        this.tiersRepo = tiersRepo;
        this.tarifRepo = tarifRepo;
        this.uniteRepo = uniteRepo;
        this.depotRepo = depotRepo;
    }

    @Override
    public ArticleInfoDto lireArticle(Integer idArticle) {
        if (idArticle == null) throw new IllegalArgumentException("Identifiant article requis.");
        Article a = articleRepo.findById(idArticle)
                .orElseThrow(() -> new IllegalArgumentException("Article introuvable : " + idArticle));
        return new ArticleInfoDto(
                a.getId(), a.getSku(), a.getLibelle(), a.getCategorie(),
                a.getIdUniteBase(), a.getTauxTva(), a.getValorisation(),
                a.getTracabilite(), a.isEstStockable(), a.isActif(), a.getTypeArticle()
        );
    }

    @Override
    public BigDecimal facteurConversion(Integer idArticle, Integer idUnite) {
        if (idArticle == null) throw new IllegalArgumentException("Identifiant article requis.");
        Article a = articleRepo.findById(idArticle)
                .orElseThrow(() -> new IllegalArgumentException("Article introuvable : " + idArticle));
        if (idUnite == null || idUnite.equals(a.getIdUniteBase())) {
            return UN;
        }
        ArticleConversion conv = conversionRepo.findByIdArticleAndIdUnite(idArticle, idUnite)
                .orElseThrow(() -> new IllegalArgumentException(
                        "Aucune conversion définie pour l'article " + a.getSku() + " vers l'unité #" + idUnite));
        return conv.getFacteur();
    }

    @Override
    public EmplacementInfoDto lireEmplacement(Integer idEmplacement) {
        if (idEmplacement == null) throw new IllegalArgumentException("Identifiant emplacement requis.");
        Emplacement e = emplacementRepo.findById(idEmplacement)
                .orElseThrow(() -> new IllegalArgumentException("Emplacement introuvable : " + idEmplacement));
        return new EmplacementInfoDto(e.getId(), e.getIdDepot(), e.getCode(), e.getLibelle(), e.getType(), e.isActif());
    }

    @Override
    public TiersInfoDto lireTiers(Integer idTiers) {
        if (idTiers == null) throw new IllegalArgumentException("Identifiant tiers requis.");
        Tiers t = tiersRepo.findById(idTiers)
                .orElseThrow(() -> new IllegalArgumentException("Tiers introuvable : " + idTiers));
        return new TiersInfoDto(
                t.getId(), t.getCode(), t.getRaisonSociale(), t.getStatut(),
                t.getDelaiPaiement(), t.getNoteQualite(), t.getAdresse(), t.getNif(), t.getStat()
        );
    }

    @Override
    public BigDecimal prixIndicatifActif(Integer idArticle, Integer idUnite, LocalDate date) {
        if (idArticle == null) return null;
        Article article = articleRepo.findById(idArticle).orElse(null);
        if (article == null) return null;

        LocalDate refDate = date != null ? date : LocalDate.now();
        Integer uniteCible = idUnite != null ? idUnite : article.getIdUniteBase();

        List<TarifFournisseur> directs = tarifRepo.findActifs(idArticle, uniteCible, refDate);
        if (!directs.isEmpty()) {
            return directs.get(0).getPrixHt();
        }

        if (!uniteCible.equals(article.getIdUniteBase())) {
            List<TarifFournisseur> enBase = tarifRepo.findActifs(idArticle, article.getIdUniteBase(), refDate);
            if (!enBase.isEmpty()) {
                return conversionRepo.findByIdArticleAndIdUnite(idArticle, uniteCible)
                        .map(c -> enBase.get(0).getPrixHt().multiply(c.getFacteur()).setScale(2, RoundingMode.HALF_UP))
                        .orElse(null);
            }
        }
        return null;
    }

    @Override
    public String libelleUnite(Integer idUnite) {
        if (idUnite == null) return null;
        return uniteRepo.findById(idUnite).map(UniteMesure::getLibelle).orElse(null);
    }

    @Override
    public String libelleDepot(Integer idDepot) {
        if (idDepot == null) return null;
        return depotRepo.findById(idDepot).map(Depot::getLibelle).orElse(null);
    }

    @Override
    public boolean familleExigeArbitrageDg(Integer idArticle) {
        if (idArticle == null) return false;
        return articleRepo.findById(idArticle)
                .map(Article::getIdFamille)
                .flatMap(familleRepo::findById)
                .map(FamilleArticle::isArbitrageDgObligatoire)
                .orElse(false);
    }
}
