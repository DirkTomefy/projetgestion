package s5.itu.projetgestion.service.approvisionnement.referentiel;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import s5.itu.projetgestion.model.approvisionnement.referentiel.Article;
import s5.itu.projetgestion.model.approvisionnement.referentiel.Depot;
import s5.itu.projetgestion.model.approvisionnement.referentiel.Emplacement;
import s5.itu.projetgestion.model.approvisionnement.referentiel.EntiteLegale;
import s5.itu.projetgestion.model.approvisionnement.referentiel.SeuilStock;
import s5.itu.projetgestion.model.approvisionnement.referentiel.Site;
import s5.itu.projetgestion.model.approvisionnement.referentiel.UniteMesure;
import s5.itu.projetgestion.repository.approvisionnement.referentiel.ArticleRepository;
import s5.itu.projetgestion.repository.approvisionnement.referentiel.DepotRepository;
import s5.itu.projetgestion.repository.approvisionnement.referentiel.EmplacementRepository;
import s5.itu.projetgestion.repository.approvisionnement.referentiel.EntiteLegaleRepository;
import s5.itu.projetgestion.repository.approvisionnement.referentiel.SeuilStockRepository;
import s5.itu.projetgestion.repository.approvisionnement.referentiel.SiteRepository;
import s5.itu.projetgestion.repository.approvisionnement.referentiel.UniteMesureRepository;

@Service
@Transactional
public class EntrepotReferentielService {

    public static final Set<String> TYPES_EMPLACEMENT = Set.of("DISPONIBLE", "QUARANTAINE", "TRANSIT", "REBUT");
    public static final Set<String> TYPES_OBLIGATOIRES_DEPOT = Set.of("DISPONIBLE", "QUARANTAINE");

    private final EntiteLegaleRepository entiteRepo;
    private final SiteRepository siteRepo;
    private final DepotRepository depotRepo;
    private final EmplacementRepository emplacementRepo;
    private final SeuilStockRepository seuilRepo;
    private final ArticleRepository articleRepo;
    private final UniteMesureRepository uniteRepo;

    public EntrepotReferentielService(EntiteLegaleRepository entiteRepo,
                                      SiteRepository siteRepo,
                                      DepotRepository depotRepo,
                                      EmplacementRepository emplacementRepo,
                                      SeuilStockRepository seuilRepo,
                                      ArticleRepository articleRepo,
                                      UniteMesureRepository uniteRepo) {
        this.entiteRepo = entiteRepo;
        this.siteRepo = siteRepo;
        this.depotRepo = depotRepo;
        this.emplacementRepo = emplacementRepo;
        this.seuilRepo = seuilRepo;
        this.articleRepo = articleRepo;
        this.uniteRepo = uniteRepo;
    }

    // --- DTOs ---

    public record EntiteLegaleRequest(String code, String libelle, String nif, String stat, Boolean actif) {}

    public record SiteRequest(Integer idEntiteLegale, String code, String libelle, String adresse, Boolean actif) {}

    public record SiteDto(
            Integer id,
            Integer idEntiteLegale,
            String entiteLegaleCode,
            String entiteLegaleLibelle,
            String code,
            String libelle,
            String adresse,
            boolean actif
    ) {}

    public record DepotRequest(Integer idSite, String code, String libelle, Boolean actif) {}

    public record DepotDto(
            Integer id,
            Integer idSite,
            String siteCode,
            String siteLibelle,
            Integer idEntiteLegale,
            String entiteLegaleLibelle,
            String code,
            String libelle,
            boolean actif,
            long nbEmplacementsActifs
    ) {}

    public record EmplacementRequest(Integer idDepot, String code, String libelle, String type, Boolean actif) {}

    public record EmplacementDto(
            Integer id,
            Integer idDepot,
            String depotCode,
            String depotLibelle,
            String code,
            String libelle,
            String type,
            boolean actif
    ) {}

    public record SeuilStockRequest(Integer idArticle, Integer idDepot, BigDecimal mini, BigDecimal alerte, BigDecimal maxi) {}

    public record SeuilStockDto(
            Integer id,
            Integer idArticle,
            String articleSku,
            String articleLibelle,
            String uniteBaseCode,
            Integer idDepot,
            String depotCode,
            String depotLibelle,
            BigDecimal mini,
            BigDecimal alerte,
            BigDecimal maxi
    ) {}

    // --- Entités légales ---

    @Transactional(readOnly = true)
    public List<EntiteLegale> listerEntitesLegales(Boolean actif) {
        if (actif == null) return entiteRepo.findAllByOrderByCodeAsc();
        return entiteRepo.findByActifOrderByCodeAsc(actif);
    }

    public EntiteLegale creerEntiteLegale(EntiteLegaleRequest req) {
        if (req == null) throw new IllegalArgumentException("Données d'entité légale requises.");
        String code = normaliserCode(req.code(), "Code entité légale");
        String libelle = exigerTexte(req.libelle(), "Libellé entité légale");
        if (entiteRepo.existsByCodeIgnoreCase(code)) {
            throw new IllegalArgumentException("Une entité légale avec le code '" + code + "' existe déjà.");
        }
        EntiteLegale e = new EntiteLegale();
        e.setCode(code);
        e.setLibelle(libelle);
        e.setNif(trimNullable(req.nif()));
        e.setStat(trimNullable(req.stat()));
        e.setActif(req.actif() == null || req.actif());
        return entiteRepo.save(e);
    }

    public EntiteLegale modifierEntiteLegale(Integer id, EntiteLegaleRequest req) {
        if (req == null) throw new IllegalArgumentException("Données d'entité légale requises.");
        EntiteLegale e = entiteRepo.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Entité légale introuvable : " + id));
        String code = normaliserCode(req.code(), "Code entité légale");
        String libelle = exigerTexte(req.libelle(), "Libellé entité légale");
        if (entiteRepo.existsByCodeIgnoreCaseAndIdNot(code, id)) {
            throw new IllegalArgumentException("Une autre entité légale porte déjà le code '" + code + "'.");
        }
        e.setCode(code);
        e.setLibelle(libelle);
        e.setNif(trimNullable(req.nif()));
        e.setStat(trimNullable(req.stat()));
        if (req.actif() != null) e.setActif(req.actif());
        return entiteRepo.save(e);
    }

    // --- Sites ---

    @Transactional(readOnly = true)
    public List<SiteDto> listerSites(Integer idEntiteLegale, Boolean actif) {
        Map<Integer, EntiteLegale> entites = entiteRepo.findAll().stream()
                .collect(Collectors.toMap(EntiteLegale::getId, Function.identity()));
        return siteRepo.findAllByOrderByCodeAsc().stream()
                .filter(s -> idEntiteLegale == null || Objects.equals(s.getIdEntiteLegale(), idEntiteLegale))
                .filter(s -> actif == null || s.isActif() == actif)
                .map(s -> toSiteDto(s, entites.get(s.getIdEntiteLegale())))
                .toList();
    }

    public SiteDto creerSite(SiteRequest req) {
        if (req == null) throw new IllegalArgumentException("Données de site requises.");
        EntiteLegale entite = exigerEntiteLegale(req.idEntiteLegale());
        String code = normaliserCode(req.code(), "Code site");
        String libelle = exigerTexte(req.libelle(), "Libellé site");
        if (siteRepo.existsByCodeIgnoreCase(code)) {
            throw new IllegalArgumentException("Un site avec le code '" + code + "' existe déjà.");
        }
        Site s = new Site();
        s.setIdEntiteLegale(entite.getId());
        s.setCode(code);
        s.setLibelle(libelle);
        s.setAdresse(trimNullable(req.adresse()));
        s.setActif(req.actif() == null || req.actif());
        return toSiteDto(siteRepo.save(s), entite);
    }

    public SiteDto modifierSite(Integer id, SiteRequest req) {
        if (req == null) throw new IllegalArgumentException("Données de site requises.");
        Site s = siteRepo.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Site introuvable : " + id));
        EntiteLegale entite = exigerEntiteLegale(req.idEntiteLegale() != null ? req.idEntiteLegale() : s.getIdEntiteLegale());
        String code = normaliserCode(req.code(), "Code site");
        String libelle = exigerTexte(req.libelle(), "Libellé site");
        if (siteRepo.existsByCodeIgnoreCaseAndIdNot(code, id)) {
            throw new IllegalArgumentException("Un autre site porte déjà le code '" + code + "'.");
        }
        s.setIdEntiteLegale(entite.getId());
        s.setCode(code);
        s.setLibelle(libelle);
        s.setAdresse(trimNullable(req.adresse()));
        if (req.actif() != null) s.setActif(req.actif());
        return toSiteDto(siteRepo.save(s), entite);
    }

    // --- Dépôts ---

    @Transactional(readOnly = true)
    public List<DepotDto> listerDepots(Integer idSite, Boolean actif) {
        Map<Integer, Site> sites = siteRepo.findAll().stream()
                .collect(Collectors.toMap(Site::getId, Function.identity()));
        Map<Integer, EntiteLegale> entites = entiteRepo.findAll().stream()
                .collect(Collectors.toMap(EntiteLegale::getId, Function.identity()));
        Map<Integer, Long> nbEmplacements = emplacementRepo.findAll().stream()
                .filter(Emplacement::isActif)
                .collect(Collectors.groupingBy(Emplacement::getIdDepot, Collectors.counting()));

        return depotRepo.findAllByOrderByCodeAsc().stream()
                .filter(d -> idSite == null || Objects.equals(d.getIdSite(), idSite))
                .filter(d -> actif == null || d.isActif() == actif)
                .map(d -> {
                    Site s = sites.get(d.getIdSite());
                    EntiteLegale el = s != null ? entites.get(s.getIdEntiteLegale()) : null;
                    return toDepotDto(d, s, el, nbEmplacements.getOrDefault(d.getId(), 0L));
                })
                .toList();
    }

    public DepotDto creerDepot(DepotRequest req) {
        if (req == null) throw new IllegalArgumentException("Données de dépôt requises.");
        Site site = exigerSite(req.idSite());
        String code = normaliserCode(req.code(), "Code dépôt");
        String libelle = exigerTexte(req.libelle(), "Libellé dépôt");
        if (depotRepo.existsByCodeIgnoreCase(code)) {
            throw new IllegalArgumentException("Un dépôt avec le code '" + code + "' existe déjà.");
        }

        Depot d = new Depot();
        d.setIdSite(site.getId());
        d.setCode(code);
        d.setLibelle(libelle);
        d.setActif(req.actif() == null || req.actif());
        Depot saved = depotRepo.saveAndFlush(d);

        // RG-REF-A07 : création automatique des emplacements DISP (DISPONIBLE) et QUAR (QUARANTAINE)
        Emplacement disp = new Emplacement();
        disp.setIdDepot(saved.getId());
        disp.setCode("DISP");
        disp.setLibelle("Stock disponible");
        disp.setType("DISPONIBLE");
        disp.setActif(true);
        emplacementRepo.save(disp);

        Emplacement quar = new Emplacement();
        quar.setIdDepot(saved.getId());
        quar.setCode("QUAR");
        quar.setLibelle("Zone de quarantaine");
        quar.setType("QUARANTAINE");
        quar.setActif(true);
        emplacementRepo.save(quar);

        EntiteLegale el = entiteRepo.findById(site.getIdEntiteLegale()).orElse(null);
        return toDepotDto(saved, site, el, 2L);
    }

    public DepotDto modifierDepot(Integer id, DepotRequest req) {
        if (req == null) throw new IllegalArgumentException("Données de dépôt requises.");
        Depot d = depotRepo.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Dépôt introuvable : " + id));
        Site site = exigerSite(req.idSite() != null ? req.idSite() : d.getIdSite());
        String code = normaliserCode(req.code(), "Code dépôt");
        String libelle = exigerTexte(req.libelle(), "Libellé dépôt");
        if (depotRepo.existsByCodeIgnoreCaseAndIdNot(code, id)) {
            throw new IllegalArgumentException("Un autre dépôt porte déjà le code '" + code + "'.");
        }
        boolean nouvelActif = req.actif() != null ? req.actif() : d.isActif();
        if (nouvelActif && !d.isActif()) {
            for (String typeReq : TYPES_OBLIGATOIRES_DEPOT) {
                if (emplacementRepo.countByIdDepotAndTypeAndActifTrue(id, typeReq) == 0) {
                    throw new IllegalStateException(
                            "Impossible d'activer le dépôt : aucun emplacement actif de type " + typeReq + " (RG-REF-A07).");
                }
            }
        }
        d.setIdSite(site.getId());
        d.setCode(code);
        d.setLibelle(libelle);
        d.setActif(nouvelActif);
        Depot saved = depotRepo.save(d);

        long nbActifs = emplacementRepo.findByIdDepotOrderByCodeAsc(id).stream().filter(Emplacement::isActif).count();
        EntiteLegale el = entiteRepo.findById(site.getIdEntiteLegale()).orElse(null);
        return toDepotDto(saved, site, el, nbActifs);
    }

    // --- Emplacements ---

    @Transactional(readOnly = true)
    public List<EmplacementDto> listerEmplacements(Integer idDepot, String type, Boolean actif) {
        String filtreType = type == null || type.isBlank() ? null : type.trim().toUpperCase(Locale.ROOT);
        Map<Integer, Depot> depots = depotRepo.findAll().stream()
                .collect(Collectors.toMap(Depot::getId, Function.identity()));
        List<Emplacement> source = idDepot != null
                ? emplacementRepo.findByIdDepotOrderByCodeAsc(idDepot)
                : emplacementRepo.findAllByOrderByIdDepotAscCodeAsc();
        return source.stream()
                .filter(e -> filtreType == null || filtreType.equals(e.getType()))
                .filter(e -> actif == null || e.isActif() == actif)
                .map(e -> toEmplacementDto(e, depots.get(e.getIdDepot())))
                .toList();
    }

    public EmplacementDto creerEmplacement(EmplacementRequest req) {
        if (req == null) throw new IllegalArgumentException("Données d'emplacement requises.");
        Depot depot = exigerDepot(req.idDepot());
        String code = normaliserCode(req.code(), "Code emplacement");
        String libelle = exigerTexte(req.libelle(), "Libellé emplacement");
        String type = validerTypeEmplacement(req.type());
        if (emplacementRepo.existsByIdDepotAndCodeIgnoreCase(depot.getId(), code)) {
            throw new IllegalArgumentException("Un emplacement '" + code + "' existe déjà dans le dépôt " + depot.getCode() + ".");
        }
        Emplacement e = new Emplacement();
        e.setIdDepot(depot.getId());
        e.setCode(code);
        e.setLibelle(libelle);
        e.setType(type);
        e.setActif(req.actif() == null || req.actif());
        return toEmplacementDto(emplacementRepo.save(e), depot);
    }

    public EmplacementDto modifierEmplacement(Integer id, EmplacementRequest req) {
        if (req == null) throw new IllegalArgumentException("Données d'emplacement requises.");
        Emplacement e = emplacementRepo.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Emplacement introuvable : " + id));
        Depot ancienDepot = exigerDepot(e.getIdDepot());
        Depot nouveauDepot = exigerDepot(req.idDepot() != null ? req.idDepot() : e.getIdDepot());
        String code = normaliserCode(req.code(), "Code emplacement");
        String libelle = exigerTexte(req.libelle(), "Libellé emplacement");
        String nouveauType = req.type() != null && !req.type().isBlank()
                ? validerTypeEmplacement(req.type())
                : e.getType();
        boolean nouvelActif = req.actif() != null ? req.actif() : e.isActif();

        if (emplacementRepo.existsByIdDepotAndCodeIgnoreCaseAndIdNot(nouveauDepot.getId(), code, id)) {
            throw new IllegalArgumentException("Un autre emplacement '" + code + "' existe déjà dans le dépôt " + nouveauDepot.getCode() + ".");
        }

        // RG-REF-A07 : interdire de désactiver (ou changer de type/dépôt) le dernier emplacement DISPONIBLE ou QUARANTAINE actif d'un dépôt actif
        if (ancienDepot.isActif() && e.isActif() && TYPES_OBLIGATOIRES_DEPOT.contains(e.getType())) {
            boolean retireDuRole = !nouvelActif
                    || !Objects.equals(e.getType(), nouveauType)
                    || !Objects.equals(e.getIdDepot(), nouveauDepot.getId());
            if (retireDuRole) {
                long autresActifs = emplacementRepo.countByIdDepotAndTypeAndActifTrueAndIdNot(
                        ancienDepot.getId(), e.getType(), id);
                if (autresActifs == 0) {
                    throw new IllegalStateException(
                            "Impossible de désactiver ou modifier le dernier emplacement actif de type "
                                    + e.getType() + " du dépôt actif " + ancienDepot.getCode() + " (RG-REF-A07).");
                }
            }
        }

        e.setIdDepot(nouveauDepot.getId());
        e.setCode(code);
        e.setLibelle(libelle);
        e.setType(nouveauType);
        e.setActif(nouvelActif);
        return toEmplacementDto(emplacementRepo.save(e), nouveauDepot);
    }

    // --- Seuils de stock ---

    @Transactional(readOnly = true)
    public List<SeuilStockDto> listerSeuils(Integer idDepot, Integer idArticle) {
        Map<Integer, Article> articles = articleRepo.findAll().stream()
                .collect(Collectors.toMap(Article::getId, Function.identity()));
        Map<Integer, Depot> depots = depotRepo.findAll().stream()
                .collect(Collectors.toMap(Depot::getId, Function.identity()));
        Map<Integer, UniteMesure> unites = uniteRepo.findAll().stream()
                .collect(Collectors.toMap(UniteMesure::getId, Function.identity()));

        return seuilRepo.findAllByOrderByIdDepotAscIdArticleAsc().stream()
                .filter(s -> idDepot == null || Objects.equals(s.getIdDepot(), idDepot))
                .filter(s -> idArticle == null || Objects.equals(s.getIdArticle(), idArticle))
                .map(s -> {
                    Article a = articles.get(s.getIdArticle());
                    UniteMesure u = a != null ? unites.get(a.getIdUniteBase()) : null;
                    return toSeuilDto(s, a, u, depots.get(s.getIdDepot()));
                })
                .toList();
    }

    public SeuilStockDto creerSeuil(SeuilStockRequest req) {
        if (req == null) throw new IllegalArgumentException("Données de seuil requises.");
        Article article = exigerArticle(req.idArticle());
        Depot depot = exigerDepot(req.idDepot());
        BigDecimal mini = normaliserQuantite(req.mini(), BigDecimal.ZERO, "Seuil minimum");
        BigDecimal alerte = normaliserQuantite(req.alerte(), BigDecimal.ZERO, "Seuil d'alerte");
        BigDecimal maxi = req.maxi() != null ? normaliserQuantite(req.maxi(), null, "Seuil maximum") : null;
        if (maxi != null && maxi.compareTo(alerte) < 0) {
            throw new IllegalArgumentException("Le seuil maximum doit être supérieur ou égal au seuil d'alerte.");
        }

        SeuilStock seuil = seuilRepo.findByIdArticleAndIdDepot(article.getId(), depot.getId())
                .orElseGet(SeuilStock::new);
        seuil.setIdArticle(article.getId());
        seuil.setIdDepot(depot.getId());
        seuil.setMini(mini);
        seuil.setAlerte(alerte);
        seuil.setMaxi(maxi);

        UniteMesure u = uniteRepo.findById(article.getIdUniteBase()).orElse(null);
        return toSeuilDto(seuilRepo.save(seuil), article, u, depot);
    }

    public SeuilStockDto modifierSeuil(Integer id, SeuilStockRequest req) {
        if (req == null) throw new IllegalArgumentException("Données de seuil requises.");
        SeuilStock seuil = seuilRepo.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Seuil de stock introuvable : " + id));
        Article article = exigerArticle(req.idArticle() != null ? req.idArticle() : seuil.getIdArticle());
        Depot depot = exigerDepot(req.idDepot() != null ? req.idDepot() : seuil.getIdDepot());
        if (seuilRepo.existsByIdArticleAndIdDepotAndIdNot(article.getId(), depot.getId(), id)) {
            throw new IllegalArgumentException("Un seuil existe déjà pour cet article dans ce dépôt.");
        }
        BigDecimal mini = normaliserQuantite(req.mini(), BigDecimal.ZERO, "Seuil minimum");
        BigDecimal alerte = normaliserQuantite(req.alerte(), BigDecimal.ZERO, "Seuil d'alerte");
        BigDecimal maxi = req.maxi() != null ? normaliserQuantite(req.maxi(), null, "Seuil maximum") : null;
        if (maxi != null && maxi.compareTo(alerte) < 0) {
            throw new IllegalArgumentException("Le seuil maximum doit être supérieur ou égal au seuil d'alerte.");
        }

        seuil.setIdArticle(article.getId());
        seuil.setIdDepot(depot.getId());
        seuil.setMini(mini);
        seuil.setAlerte(alerte);
        seuil.setMaxi(maxi);

        UniteMesure u = uniteRepo.findById(article.getIdUniteBase()).orElse(null);
        return toSeuilDto(seuilRepo.save(seuil), article, u, depot);
    }

    public void supprimerSeuil(Integer id) {
        if (!seuilRepo.existsById(id)) {
            throw new IllegalArgumentException("Seuil de stock introuvable : " + id);
        }
        seuilRepo.deleteById(id);
    }

    // --- Helpers ---

    private EntiteLegale exigerEntiteLegale(Integer id) {
        if (id == null) throw new IllegalArgumentException("L'entité légale est obligatoire.");
        return entiteRepo.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Entité légale introuvable : " + id));
    }

    private Site exigerSite(Integer id) {
        if (id == null) throw new IllegalArgumentException("Le site est obligatoire.");
        return siteRepo.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Site introuvable : " + id));
    }

    private Depot exigerDepot(Integer id) {
        if (id == null) throw new IllegalArgumentException("Le dépôt est obligatoire.");
        return depotRepo.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Dépôt introuvable : " + id));
    }

    private Article exigerArticle(Integer id) {
        if (id == null) throw new IllegalArgumentException("L'article est obligatoire.");
        return articleRepo.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Article introuvable : " + id));
    }

    private String validerTypeEmplacement(String type) {
        if (type == null || type.isBlank()) throw new IllegalArgumentException("Type d'emplacement obligatoire.");
        String norm = type.trim().toUpperCase(Locale.ROOT);
        if (!TYPES_EMPLACEMENT.contains(norm)) {
            throw new IllegalArgumentException("Type d'emplacement invalide : " + type);
        }
        return norm;
    }

    private BigDecimal normaliserQuantite(BigDecimal val, BigDecimal defaut, String champ) {
        BigDecimal v = val != null ? val : defaut;
        if (v == null || v.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException(champ + " doit être positif ou nul.");
        }
        return v.setScale(4, RoundingMode.HALF_UP);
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

    private SiteDto toSiteDto(Site s, EntiteLegale el) {
        return new SiteDto(
                s.getId(), s.getIdEntiteLegale(),
                el != null ? el.getCode() : null, el != null ? el.getLibelle() : null,
                s.getCode(), s.getLibelle(), s.getAdresse(), s.isActif()
        );
    }

    private DepotDto toDepotDto(Depot d, Site s, EntiteLegale el, long nbEmplacementsActifs) {
        return new DepotDto(
                d.getId(), d.getIdSite(),
                s != null ? s.getCode() : null, s != null ? s.getLibelle() : null,
                el != null ? el.getId() : null, el != null ? el.getLibelle() : null,
                d.getCode(), d.getLibelle(), d.isActif(), nbEmplacementsActifs
        );
    }

    private EmplacementDto toEmplacementDto(Emplacement e, Depot d) {
        return new EmplacementDto(
                e.getId(), e.getIdDepot(),
                d != null ? d.getCode() : null, d != null ? d.getLibelle() : null,
                e.getCode(), e.getLibelle(), e.getType(), e.isActif()
        );
    }

    private SeuilStockDto toSeuilDto(SeuilStock s, Article a, UniteMesure u, Depot d) {
        return new SeuilStockDto(
                s.getId(), s.getIdArticle(),
                a != null ? a.getSku() : null, a != null ? a.getLibelle() : null,
                u != null ? u.getCode() : null,
                s.getIdDepot(), d != null ? d.getCode() : null, d != null ? d.getLibelle() : null,
                s.getMini(), s.getAlerte(), s.getMaxi()
        );
    }
}
