package s5.itu.projetgestion.service.approvisionnement.referentiel;

import s5.itu.projetgestion.err.AccesRefuseException;
import jakarta.persistence.criteria.Predicate;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import s5.itu.projetgestion.model.approvisionnement.referentiel.Article;
import s5.itu.projetgestion.model.approvisionnement.referentiel.ArticleConversion;
import s5.itu.projetgestion.model.approvisionnement.referentiel.FamilleArticle;
import s5.itu.projetgestion.model.approvisionnement.referentiel.UniteMesure;
import s5.itu.projetgestion.model.organisation.Affectation;
import s5.itu.projetgestion.model.organisation.Employe;
import s5.itu.projetgestion.repository.approvisionnement.referentiel.ArticleConversionRepository;
import s5.itu.projetgestion.repository.approvisionnement.referentiel.ArticleRepository;
import s5.itu.projetgestion.repository.approvisionnement.referentiel.FamilleArticleRepository;
import s5.itu.projetgestion.repository.approvisionnement.referentiel.UniteMesureRepository;
import s5.itu.projetgestion.repository.organisation.AffectationRepository;
import s5.itu.projetgestion.repository.organisation.EmployeRepository;

@Service
@Transactional
public class ArticleReferentielService {

    public static final Set<String> CATEGORIES = Set.of(
            "MATIERE_PREMIERE", "MARCHANDISE_REVENTE", "FOURNITURE",
            "EQUIPEMENT", "IMMOBILISATION", "SERVICE"
    );
    public static final String TYPE_PRODUIT = "PRODUIT";
    public static final String TYPE_SERVICE = "SERVICE";
    public static final String TYPE_IMMOBILISATION = "IMMOBILISATION";
    public static final Set<String> TYPES = Set.of(TYPE_PRODUIT, TYPE_SERVICE, TYPE_IMMOBILISATION);
    /** Catégories d'usage d'un produit ; un service ou une immobilisation a une catégorie égale à son type. */
    public static final Set<String> CATEGORIES_PRODUIT = Set.of(
            "MATIERE_PREMIERE", "MARCHANDISE_REVENTE", "FOURNITURE", "EQUIPEMENT");
    public static final Set<String> VALORISATIONS = Set.of("CUMP", "FIFO");
    public static final Set<String> TRACABILITES = Set.of("AUCUN", "LOT", "SERIE");

    private final FamilleArticleRepository familleRepo;
    private final UniteMesureRepository uniteRepo;
    private final ArticleRepository articleRepo;
    private final ArticleConversionRepository conversionRepo;
    private final EmployeRepository employeRepo;
    private final AffectationRepository affectationRepo;

    public ArticleReferentielService(FamilleArticleRepository familleRepo,
                                     UniteMesureRepository uniteRepo,
                                     ArticleRepository articleRepo,
                                     ArticleConversionRepository conversionRepo,
                                     EmployeRepository employeRepo,
                                     AffectationRepository affectationRepo) {
        this.familleRepo = familleRepo;
        this.uniteRepo = uniteRepo;
        this.articleRepo = articleRepo;
        this.conversionRepo = conversionRepo;
        this.employeRepo = employeRepo;
        this.affectationRepo = affectationRepo;
    }

    // --- DTOs ---

    public record FamilleRequest(String code, String libelle, Boolean actif, Boolean arbitrageDgObligatoire) {
        public FamilleRequest(String code, String libelle, Boolean actif) {
            this(code, libelle, actif, null);
        }
    }
    public record UniteRequest(String code, String libelle, Boolean actif) {}

    public record ArticleRequest(
            String sku,
            String libelle,
            String description,
            Integer idFamille,
            String categorie,
            Integer idUniteBase,
            BigDecimal tauxTva,
            String valorisation,
            String tracabilite,
            Boolean estStockable,
            Boolean actif,
            String typeArticle,
            Integer dureeVieMois
    ) {
        public ArticleRequest(String sku, String libelle, String description, Integer idFamille, String categorie,
                              Integer idUniteBase, BigDecimal tauxTva, String valorisation, String tracabilite,
                              Boolean estStockable, Boolean actif, String typeArticle) {
            this(sku, libelle, description, idFamille, categorie, idUniteBase, tauxTva, valorisation, tracabilite,
                    estStockable, actif, typeArticle, null);
        }

        /** Sans type : il est déduit de la catégorie (compatibilité). */
        public ArticleRequest(String sku, String libelle, String description, Integer idFamille, String categorie,
                              Integer idUniteBase, BigDecimal tauxTva, String valorisation, String tracabilite,
                              Boolean estStockable, Boolean actif) {
            this(sku, libelle, description, idFamille, categorie, idUniteBase, tauxTva, valorisation, tracabilite,
                    estStockable, actif, null, null);
        }
    }

    public record ArticleDto(
            Integer id,
            String sku,
            String libelle,
            String description,
            Integer idFamille,
            String familleCode,
            String familleLibelle,
            String typeArticle,
            String categorie,
            Integer idUniteBase,
            String uniteBaseCode,
            String uniteBaseLibelle,
            BigDecimal tauxTva,
            String valorisation,
            String tracabilite,
            boolean estStockable,
            boolean actif,
            boolean utilise,
            LocalDateTime dateCreation,
            Integer dureeVieMois
    ) {}

    public record ConversionRequest(Integer idUnite, BigDecimal facteur) {}

    public record ConversionDto(
            Integer id,
            Integer idArticle,
            Integer idUnite,
            String uniteCode,
            String uniteLibelle,
            BigDecimal facteur
    ) {}

    public record PageResult<T>(
            List<T> items,
            int page,
            int taille,
            long totalElements,
            int totalPages
    ) {}

    public record EmployeOptionDto(
            Integer id,
            String matricule,
            String nomComplet,
            Integer idUniteOrga
    ) {}

    // --- Familles ---

    @Transactional(readOnly = true)
    public List<FamilleArticle> listerFamilles(Boolean actif) {
        if (actif == null) return familleRepo.findAllByOrderByCodeAsc();
        return familleRepo.findByActifOrderByCodeAsc(actif);
    }

    public FamilleArticle creerFamille(FamilleRequest req) {
        if (req == null) throw new IllegalArgumentException("Données de famille requises.");
        String code = normaliserCode(req.code(), "Code famille");
        String libelle = exigerTexte(req.libelle(), "Libellé famille");
        if (familleRepo.existsByCodeIgnoreCase(code)) {
            throw new IllegalArgumentException("Une famille avec le code '" + code + "' existe déjà.");
        }
        FamilleArticle f = new FamilleArticle();
        f.setCode(code);
        f.setLibelle(libelle);
        f.setArbitrageDgObligatoire(Boolean.TRUE.equals(req.arbitrageDgObligatoire()));
        f.setActif(req.actif() == null || req.actif());
        return familleRepo.save(f);
    }

    public FamilleArticle modifierFamille(Integer id, FamilleRequest req) {
        return modifierFamille(id, req, true);
    }

    /**
     * RG-CON-10 : tout rédacteur du référentiel peut marquer une famille sensible, mais seuls le DG et la Finance
     * peuvent retirer ce marquage (sinon un Acheteur pourrait le décocher le temps de sa consultation).
     */
    public FamilleArticle modifierFamille(Integer id, FamilleRequest req, boolean peutRetirerArbitrageDg) {
        if (req == null) throw new IllegalArgumentException("Données de famille requises.");
        FamilleArticle f = familleRepo.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Famille introuvable : " + id));
        String code = normaliserCode(req.code(), "Code famille");
        String libelle = exigerTexte(req.libelle(), "Libellé famille");
        if (familleRepo.existsByCodeIgnoreCaseAndIdNot(code, id)) {
            throw new IllegalArgumentException("Une autre famille porte déjà le code '" + code + "'.");
        }
        f.setCode(code);
        f.setLibelle(libelle);
        if (req.arbitrageDgObligatoire() != null) {
            if (f.isArbitrageDgObligatoire() && !req.arbitrageDgObligatoire() && !peutRetirerArbitrageDg) {
                throw new AccesRefuseException(
                        "Seuls le DG et la Finance peuvent retirer l'arbitrage DG obligatoire d'une famille (RG-CON-10).");
            }
            f.setArbitrageDgObligatoire(req.arbitrageDgObligatoire());
        }
        if (req.actif() != null) f.setActif(req.actif());
        return familleRepo.save(f);
    }

    // --- Unités de mesure ---

    @Transactional(readOnly = true)
    public List<UniteMesure> listerUnites(Boolean actif) {
        if (actif == null) return uniteRepo.findAllByOrderByCodeAsc();
        return uniteRepo.findByActifOrderByCodeAsc(actif);
    }

    public UniteMesure creerUnite(UniteRequest req) {
        if (req == null) throw new IllegalArgumentException("Données d'unité requises.");
        String code = normaliserCode(req.code(), "Code unité");
        String libelle = exigerTexte(req.libelle(), "Libellé unité");
        if (uniteRepo.existsByCodeIgnoreCase(code)) {
            throw new IllegalArgumentException("Une unité de mesure avec le code '" + code + "' existe déjà.");
        }
        UniteMesure u = new UniteMesure();
        u.setCode(code);
        u.setLibelle(libelle);
        u.setActif(req.actif() == null || req.actif());
        return uniteRepo.save(u);
    }

    public UniteMesure modifierUnite(Integer id, UniteRequest req) {
        if (req == null) throw new IllegalArgumentException("Données d'unité requises.");
        UniteMesure u = uniteRepo.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Unité introuvable : " + id));
        String code = normaliserCode(req.code(), "Code unité");
        String libelle = exigerTexte(req.libelle(), "Libellé unité");
        if (uniteRepo.existsByCodeIgnoreCaseAndIdNot(code, id)) {
            throw new IllegalArgumentException("Une autre unité porte déjà le code '" + code + "'.");
        }
        u.setCode(code);
        u.setLibelle(libelle);
        if (req.actif() != null) u.setActif(req.actif());
        return uniteRepo.save(u);
    }

    // --- Articles ---

    @Transactional(readOnly = true)
    public PageResult<ArticleDto> rechercherArticles(String q, String typeArticle, String categorie, Integer idFamille,
                                                     Boolean actif, int page, int taille) {
        int pageIndex = Math.max(0, page);
        int pageSize = Math.min(Math.max(1, taille), 100);

        Specification<Article> spec = (root, query, cb) -> {
            List<Predicate> preds = new ArrayList<>();
            if (q != null && !q.isBlank()) {
                String pattern = "%" + q.trim().toLowerCase(Locale.ROOT) + "%";
                preds.add(cb.or(
                        cb.like(cb.lower(root.get("sku")), pattern),
                        cb.like(cb.lower(root.get("libelle")), pattern)
                ));
            }
            if (typeArticle != null && !typeArticle.isBlank()) {
                preds.add(cb.equal(root.get("typeArticle"), typeArticle.trim().toUpperCase(Locale.ROOT)));
            }
            if (categorie != null && !categorie.isBlank()) {
                preds.add(cb.equal(root.get("categorie"), categorie.trim().toUpperCase(Locale.ROOT)));
            }
            if (idFamille != null) {
                preds.add(cb.equal(root.get("idFamille"), idFamille));
            }
            if (actif != null) {
                preds.add(cb.equal(root.get("actif"), actif));
            }
            return cb.and(preds.toArray(new Predicate[0]));
        };

        Page<Article> res = articleRepo.findAll(spec, PageRequest.of(pageIndex, pageSize, Sort.by("sku").ascending()));
        Map<Integer, FamilleArticle> familles = familleRepo.findAll().stream()
                .collect(Collectors.toMap(FamilleArticle::getId, Function.identity()));
        Map<Integer, UniteMesure> unites = uniteRepo.findAll().stream()
                .collect(Collectors.toMap(UniteMesure::getId, Function.identity()));

        List<ArticleDto> items = res.getContent().stream()
                .map(a -> toArticleDto(a, familles.get(a.getIdFamille()), unites.get(a.getIdUniteBase()), articleRepo.estUtilise(a.getId())))
                .toList();

        return new PageResult<>(items, res.getNumber(), res.getSize(), res.getTotalElements(), res.getTotalPages());
    }

    @Transactional(readOnly = true)
    public ArticleDto lireArticle(Integer id) {
        Article a = articleRepo.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Article introuvable : " + id));
        FamilleArticle f = familleRepo.findById(a.getIdFamille()).orElse(null);
        UniteMesure u = uniteRepo.findById(a.getIdUniteBase()).orElse(null);
        return toArticleDto(a, f, u, articleRepo.estUtilise(a.getId()));
    }

    public ArticleDto creerArticle(ArticleRequest req) {
        if (req == null) throw new IllegalArgumentException("Données d'article requises.");
        String sku = normaliserCode(req.sku(), "SKU article");
        String libelle = exigerTexte(req.libelle(), "Libellé article");
        if (articleRepo.existsBySkuIgnoreCase(sku)) {
            throw new IllegalArgumentException("Un article avec le SKU '" + sku + "' existe déjà.");
        }
        FamilleArticle famille = exigerFamille(req.idFamille());
        UniteMesure uniteBase = exigerUnite(req.idUniteBase());
        String[] typeEtCategorie = resoudreTypeEtCategorie(req.typeArticle(), req.categorie());
        String type = typeEtCategorie[0];
        String categorie = typeEtCategorie[1];
        String valorisation = validerEnum(
                req.valorisation() == null || req.valorisation().isBlank() ? "CUMP" : req.valorisation(),
                VALORISATIONS, "Valorisation");
        String tracabilite = validerEnum(
                req.tracabilite() == null || req.tracabilite().isBlank() ? "AUCUN" : req.tracabilite(),
                TRACABILITES, "Traçabilité");
        BigDecimal tva = validerTva(req.tauxTva());
        boolean estStockable = validerStockable(categorie, req.estStockable());
        validerTracabiliteService(type, tracabilite);

        Article a = new Article();
        a.setSku(sku);
        a.setLibelle(libelle);
        a.setDescription(trimNullable(req.description()));
        a.setIdFamille(famille.getId());
        a.setTypeArticle(type);
        a.setCategorie(categorie);
        a.setIdUniteBase(uniteBase.getId());
        a.setTauxTva(tva);
        a.setValorisation(valorisation);
        a.setTracabilite(tracabilite);
        a.setEstStockable(estStockable);
        a.setDureeVieMois(validerDureeVie(type, req.dureeVieMois()));
        a.setActif(req.actif() == null || req.actif());
        a.setDateCreation(LocalDateTime.now());

        Article saved = articleRepo.save(a);
        return toArticleDto(saved, famille, uniteBase, false);
    }

    public ArticleDto modifierArticle(Integer id, ArticleRequest req) {
        if (req == null) throw new IllegalArgumentException("Données d'article requises.");
        Article a = articleRepo.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Article introuvable : " + id));
        String sku = normaliserCode(req.sku(), "SKU article");
        String libelle = exigerTexte(req.libelle(), "Libellé article");
        if (articleRepo.existsBySkuIgnoreCaseAndIdNot(sku, id)) {
            throw new IllegalArgumentException("Un autre article porte déjà le SKU '" + sku + "'.");
        }
        FamilleArticle famille = exigerFamille(req.idFamille());
        UniteMesure uniteBase = exigerUnite(req.idUniteBase());
        String[] typeEtCategorie = resoudreTypeEtCategorie(req.typeArticle(), req.categorie());
        String type = typeEtCategorie[0];
        String categorie = typeEtCategorie[1];
        String valorisation = validerEnum(
                req.valorisation() == null || req.valorisation().isBlank() ? a.getValorisation() : req.valorisation(),
                VALORISATIONS, "Valorisation");
        String tracabilite = validerEnum(
                req.tracabilite() == null || req.tracabilite().isBlank() ? a.getTracabilite() : req.tracabilite(),
                TRACABILITES, "Traçabilité");
        BigDecimal tva = validerTva(req.tauxTva() != null ? req.tauxTva() : a.getTauxTva());
        boolean estStockable = validerStockable(categorie, req.estStockable());
        validerTracabiliteService(type, tracabilite);

        // RG-REF-A02 : blocage du changement d'idUniteBase / valorisation / tracabilite si l'article est référencé
        boolean utilise = articleRepo.estUtilise(id);
        if (utilise) {
            if (!Objects.equals(a.getTypeArticle(), type)) {
                throw new IllegalStateException(
                        "Impossible de changer le type (produit, service, immobilisation) : l'article est déjà utilisé dans des transactions.");
            }
            // RG-CON-10 : la catégorie pilote l'arbitrage DG et la nature budgétaire → figée une fois l'article utilisé
            if (!Objects.equals(a.getCategorie(), categorie)) {
                throw new IllegalStateException(
                        "Impossible de modifier la catégorie : l'article est déjà utilisé dans des transactions (RG-REF-A02, RG-CON-10).");
            }
            // Sortir un article utilisé d'une famille sensible vers une famille non sensible contournerait le DG
            if (!Objects.equals(a.getIdFamille(), famille.getId()) && !famille.isArbitrageDgObligatoire()) {
                FamilleArticle ancienne = familleRepo.findById(a.getIdFamille()).orElse(null);
                if (ancienne != null && ancienne.isArbitrageDgObligatoire()) {
                    throw new IllegalStateException(
                            "Impossible de sortir un article déjà utilisé d'une famille soumise à l'arbitrage DG (RG-CON-10).");
                }
            }
            if (!Objects.equals(a.getIdUniteBase(), uniteBase.getId())) {
                throw new IllegalStateException(
                        "Impossible de modifier l'unité de base : l'article est déjà utilisé dans des transactions (RG-REF-A02).");
            }
            if (!Objects.equals(a.getValorisation(), valorisation)) {
                throw new IllegalStateException(
                        "Impossible de modifier la méthode de valorisation : l'article est déjà utilisé dans des transactions (RG-REF-A02).");
            }
            if (!Objects.equals(a.getTracabilite(), tracabilite)) {
                throw new IllegalStateException(
                        "Impossible de modifier la traçabilité : l'article est déjà utilisé dans des transactions (RG-REF-A02).");
            }
        }

        a.setSku(sku);
        a.setLibelle(libelle);
        a.setDescription(trimNullable(req.description()));
        a.setIdFamille(famille.getId());
        a.setTypeArticle(type);
        a.setCategorie(categorie);
        a.setIdUniteBase(uniteBase.getId());
        a.setTauxTva(tva);
        a.setValorisation(valorisation);
        a.setTracabilite(tracabilite);
        a.setEstStockable(estStockable);
        a.setDureeVieMois(validerDureeVie(type, req.dureeVieMois()));
        if (req.actif() != null) a.setActif(req.actif());

        Article saved = articleRepo.save(a);
        return toArticleDto(saved, famille, uniteBase, utilise);
    }

    // --- Conversions d'unités ---

    @Transactional(readOnly = true)
    public List<ConversionDto> listerConversions(Integer idArticle) {
        if (!articleRepo.existsById(idArticle)) {
            throw new IllegalArgumentException("Article introuvable : " + idArticle);
        }
        Map<Integer, UniteMesure> unites = uniteRepo.findAll().stream()
                .collect(Collectors.toMap(UniteMesure::getId, Function.identity()));
        return conversionRepo.findByIdArticleOrderByIdAsc(idArticle).stream()
                .map(c -> toConversionDto(c, unites.get(c.getIdUnite())))
                .toList();
    }

    public ConversionDto enregistrerConversion(Integer idArticle, ConversionRequest req) {
        if (req == null) throw new IllegalArgumentException("Données de conversion requises.");
        Article article = articleRepo.findById(idArticle)
                .orElseThrow(() -> new IllegalArgumentException("Article introuvable : " + idArticle));
        UniteMesure unite = exigerUnite(req.idUnite());
        if (unite.getId().equals(article.getIdUniteBase())) {
            throw new IllegalArgumentException("L'unité de conversion doit être différente de l'unité de base de l'article.");
        }
        if (req.facteur() == null || req.facteur().compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("Le facteur de conversion doit être strictement positif (RG-REF-A03).");
        }

        ArticleConversion conv = conversionRepo.findByIdArticleAndIdUnite(idArticle, unite.getId())
                .orElseGet(ArticleConversion::new);
        conv.setIdArticle(idArticle);
        conv.setIdUnite(unite.getId());
        conv.setFacteur(req.facteur().setScale(6, RoundingMode.HALF_UP));

        return toConversionDto(conversionRepo.save(conv), unite);
    }

    public void supprimerConversion(Integer idArticle, Integer idConversion) {
        ArticleConversion conv = conversionRepo.findById(idConversion)
                .orElseThrow(() -> new IllegalArgumentException("Conversion introuvable : " + idConversion));
        if (!Objects.equals(conv.getIdArticle(), idArticle)) {
            throw new IllegalArgumentException("Cette conversion n'appartient pas à l'article #" + idArticle);
        }
        conversionRepo.delete(conv);
    }

    // --- Employés options sans données RH sensibles (RG-DRT-A05) ---

    @Transactional(readOnly = true)
    public List<EmployeOptionDto> listerEmployesOptions(String q) {
        String filtre = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        Map<Integer, Integer> uniteParEmploye = new HashMap<>();
        for (Affectation a : affectationRepo.findPersonnelEnPoste("")) {
            if (a.getEmploye() != null && a.getPoste() != null && a.getPoste().getUniteOrga() != null) {
                uniteParEmploye.putIfAbsent(a.getEmploye().getId(), a.getPoste().getUniteOrga().getId());
            }
        }
        return employeRepo.findAll().stream()
                .sorted(Comparator.comparing(Employe::getNom, Comparator.nullsLast(String::compareToIgnoreCase))
                        .thenComparing(Employe::getPrenoms, Comparator.nullsLast(String::compareToIgnoreCase)))
                .map(e -> {
                    String nomComplet = ((e.getNom() == null ? "" : e.getNom()) + " " +
                            (e.getPrenoms() == null ? "" : e.getPrenoms())).trim();
                    return new EmployeOptionDto(e.getId(), e.getMatricule(), nomComplet, uniteParEmploye.get(e.getId()));
                })
                .filter(opt -> filtre.isEmpty()
                        || (opt.nomComplet() != null && opt.nomComplet().toLowerCase(Locale.ROOT).contains(filtre))
                        || (opt.matricule() != null && opt.matricule().toLowerCase(Locale.ROOT).contains(filtre)))
                .toList();
    }

    // --- Helpers de validation ---

    private FamilleArticle exigerFamille(Integer idFamille) {
        if (idFamille == null) throw new IllegalArgumentException("La famille d'article est obligatoire.");
        return familleRepo.findById(idFamille)
                .orElseThrow(() -> new IllegalArgumentException("Famille introuvable : " + idFamille));
    }

    private UniteMesure exigerUnite(Integer idUnite) {
        if (idUnite == null) throw new IllegalArgumentException("L'unité de mesure est obligatoire.");
        return uniteRepo.findById(idUnite)
                .orElseThrow(() -> new IllegalArgumentException("Unité de mesure introuvable : " + idUnite));
    }

    /**
     * Type et catégorie cohérents : un produit a une catégorie d'usage ; un service ou une immobilisation a une
     * catégorie égale à son type (catégorie facultative dans la requête). Sans type, il est déduit de la catégorie.
     */
    /** La durée de vie n'a de sens que pour une immobilisation (amortissement) ; elle doit alors être > 0. */
    private Integer validerDureeVie(String type, Integer duree) {
        if (duree == null) return null;
        if (!TYPE_IMMOBILISATION.equals(type)) {
            throw new IllegalArgumentException("La durée de vie ne s'applique qu'aux articles de type IMMOBILISATION.");
        }
        if (duree <= 0) throw new IllegalArgumentException("La durée de vie doit être strictement positive (mois).");
        return duree;
    }

    private String[] resoudreTypeEtCategorie(String typeDemande, String categorieDemandee) {
        String categorie = categorieDemandee == null || categorieDemandee.isBlank() ? null
                : validerEnum(categorieDemandee, CATEGORIES, "Catégorie article");
        String type;
        if (typeDemande == null || typeDemande.isBlank()) {
            if (categorie == null) throw new IllegalArgumentException("Le type ou la catégorie de l'article est obligatoire.");
            type = TYPES.contains(categorie) ? categorie : TYPE_PRODUIT;
        } else {
            type = validerEnum(typeDemande, TYPES, "Type d'article");
        }
        if (TYPE_PRODUIT.equals(type)) {
            if (categorie == null || !CATEGORIES_PRODUIT.contains(categorie)) {
                throw new IllegalArgumentException("La catégorie d'un produit est obligatoire : matière première, "
                        + "marchandise de revente, fourniture ou équipement.");
            }
            return new String[]{type, categorie};
        }
        if (categorie != null && !categorie.equals(type)) {
            throw new IllegalArgumentException("Catégorie " + categorie + " incompatible avec le type " + type + ".");
        }
        return new String[]{type, type};
    }

    private static void validerTracabiliteService(String type, String tracabilite) {
        if (TYPE_SERVICE.equals(type) && !"AUCUN".equals(tracabilite)) {
            throw new IllegalArgumentException("Un service n'a ni lot ni numéro de série.");
        }
    }

    private boolean validerStockable(String categorie, Boolean estStockable) {
        if ("SERVICE".equals(categorie)) {
            if (Boolean.TRUE.equals(estStockable)) {
                throw new IllegalArgumentException("Un article de catégorie SERVICE ne peut pas être stockable (RG-REF-A01).");
            }
            return false;
        }
        return estStockable == null || estStockable;
    }

    private BigDecimal validerTva(BigDecimal tauxTva) {
        BigDecimal val = tauxTva == null ? new BigDecimal("20.00") : tauxTva;
        if (val.compareTo(BigDecimal.ZERO) < 0 || val.compareTo(new BigDecimal("100")) > 0) {
            throw new IllegalArgumentException("Le taux de TVA doit être compris entre 0 et 100.");
        }
        return val.setScale(2, RoundingMode.HALF_UP);
    }

    private String validerEnum(String valeur, Set<String> autorises, String champ) {
        if (valeur == null || valeur.isBlank()) {
            throw new IllegalArgumentException(champ + " obligatoire.");
        }
        String norm = valeur.trim().toUpperCase(Locale.ROOT);
        if (!autorises.contains(norm)) {
            throw new IllegalArgumentException(champ + " invalide : " + valeur + " (attendu : " + String.join(", ", autorises) + ").");
        }
        return norm;
    }

    private String normaliserCode(String code, String champ) {
        if (code == null || code.isBlank()) throw new IllegalArgumentException(champ + " obligatoire.");
        return code.trim().toUpperCase(Locale.ROOT);
    }

    private String exigerTexte(String val, String champ) {
        if (val == null || val.isBlank()) throw new IllegalArgumentException(champ + " obligatoire.");
        return val.trim();
    }

    private String trimNullable(String val) {
        return val == null || val.isBlank() ? null : val.trim();
    }

    private ArticleDto toArticleDto(Article a, FamilleArticle f, UniteMesure u, boolean utilise) {
        return new ArticleDto(
                a.getId(), a.getSku(), a.getLibelle(), a.getDescription(),
                a.getIdFamille(), f != null ? f.getCode() : null, f != null ? f.getLibelle() : null,
                a.getTypeArticle(), a.getCategorie(),
                a.getIdUniteBase(), u != null ? u.getCode() : null, u != null ? u.getLibelle() : null,
                a.getTauxTva(), a.getValorisation(), a.getTracabilite(),
                a.isEstStockable(), a.isActif(), utilise, a.getDateCreation(), a.getDureeVieMois()
        );
    }

    private ConversionDto toConversionDto(ArticleConversion c, UniteMesure u) {
        return new ConversionDto(
                c.getId(), c.getIdArticle(), c.getIdUnite(),
                u != null ? u.getCode() : null, u != null ? u.getLibelle() : null,
                c.getFacteur()
        );
    }
}
