package s5.itu.projetgestion.service.approvisionnement.stock;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.*;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import s5.itu.projetgestion.model.approvisionnement.stock.CoucheStockFifo;
import s5.itu.projetgestion.model.approvisionnement.stock.MouvementStock;
import s5.itu.projetgestion.model.approvisionnement.stock.StockSolde;
import s5.itu.projetgestion.model.approvisionnement.stock.ValorisationArticleDepot;
import s5.itu.projetgestion.repository.approvisionnement.stock.CoucheStockFifoRepository;
import s5.itu.projetgestion.repository.approvisionnement.stock.MouvementStockRepository;
import s5.itu.projetgestion.repository.approvisionnement.stock.StockSoldeRepository;
import s5.itu.projetgestion.repository.approvisionnement.stock.ValorisationArticleDepotRepository;
import s5.itu.projetgestion.service.approvisionnement.port.CompteurReferenceService;
import s5.itu.projetgestion.service.approvisionnement.port.ReferentielLookupPort;
import s5.itu.projetgestion.service.approvisionnement.port.StockService;

@Service
@Transactional
public class StockServiceImpl implements StockService {

    private static final int SCALE_QTE = 4;
    private static final int SCALE_COUT = 4;
    private static final int SCALE_VALEUR = 2;
    private static final BigDecimal ZERO_4 = BigDecimal.ZERO.setScale(SCALE_QTE, RoundingMode.HALF_UP);
    private static final BigDecimal ZERO_2 = BigDecimal.ZERO.setScale(SCALE_VALEUR, RoundingMode.HALF_UP);

    private static final String EMPL_DISPONIBLE = "DISPONIBLE";
    private static final String EMPL_QUARANTAINE = "QUARANTAINE";
    private static final String VALO_FIFO = "FIFO";

    private final StockSoldeRepository stockSoldeRepo;
    private final ValorisationArticleDepotRepository valorisationRepo;
    private final MouvementStockRepository mouvementRepo;
    private final CoucheStockFifoRepository coucheFifoRepo;
    private final CompteurReferenceService compteur;
    private final ReferentielLookupPort referentiel;
    private final JdbcTemplate jdbc;

    public StockServiceImpl(StockSoldeRepository stockSoldeRepo,
                            ValorisationArticleDepotRepository valorisationRepo,
                            MouvementStockRepository mouvementRepo,
                            CoucheStockFifoRepository coucheFifoRepo,
                            CompteurReferenceService compteur,
                            ReferentielLookupPort referentiel,
                            JdbcTemplate jdbc) {
        this.stockSoldeRepo = stockSoldeRepo;
        this.valorisationRepo = valorisationRepo;
        this.mouvementRepo = mouvementRepo;
        this.coucheFifoRepo = coucheFifoRepo;
        this.compteur = compteur;
        this.referentiel = referentiel;
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(readOnly = true)
    public StockDisponibleDto getStockNetDisponible(Integer idArticle, Integer idDepot) {
        if (idArticle == null || idDepot == null) {
            throw new IllegalArgumentException("L'article et le dépôt sont obligatoires.");
        }
        StockSoldeRepository.SommesStockProjection sommes = stockSoldeRepo.sommesParArticleEtDepot(idArticle, idDepot);
        BigDecimal physique = sommes == null || sommes.getPhysiqueDisponible() == null ? ZERO_4 : qte(sommes.getPhysiqueDisponible());
        BigDecimal reserve = sommes == null || sommes.getReserve() == null ? ZERO_4 : qte(sommes.getReserve());
        BigDecimal quarantaine = sommes == null || sommes.getQuarantaine() == null ? ZERO_4 : qte(sommes.getQuarantaine());
        BigDecimal net = qte(physique.subtract(reserve));
        BigDecimal cump = valorisationRepo.findByIdArticleAndIdDepot(idArticle, idDepot)
                .map(v -> cout(v.getCump()))
                .orElse(ZERO_4);
        return new StockDisponibleDto(physique, reserve, net, quarantaine, cump);
    }

    @Override
    public Integer enregistrerEntree(EntreeStockCmd cmd) {
        if (cmd == null) {
            throw new IllegalArgumentException("La commande d'entrée de stock est obligatoire.");
        }
        if (!"ENTREE_INITIALE".equals(cmd.type()) && !"RECEPTION".equals(cmd.type()) && !"RETOUR_INTERNE".equals(cmd.type())) {
            throw new IllegalArgumentException("Type de mouvement d'entrée invalide : " + cmd.type());
        }
        if (cmd.idUser() == null) {
            throw new IllegalArgumentException("L'utilisateur est obligatoire.");
        }
        if (cmd.quantiteBase() == null || cmd.quantiteBase().compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("La quantité d'entrée doit être strictement positive.");
        }
        if (cmd.coutUnitaireBase() != null && cmd.coutUnitaireBase().compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("Le coût unitaire doit être supérieur ou égal à 0.");
        }

        ReferentielLookupPort.ArticleInfoDto art = exigerArticleStockable(cmd.idArticle());
        ReferentielLookupPort.EmplacementInfoDto dest = exigerEmplacementActif(cmd.idEmplacementDestination(), "destination");

        BigDecimal qteEntree = qte(cmd.quantiteBase());
        boolean estDisponible = EMPL_DISPONIBLE.equals(dest.type());
        // Article rapporté par le demandeur (défaut signalé) : il ne revient qu'en quarantaine, à coût nul
        if ("RETOUR_INTERNE".equals(cmd.type()) && !EMPL_QUARANTAINE.equals(dest.type())) {
            throw new IllegalArgumentException("Un retour interne ne peut entrer qu'en emplacement QUARANTAINE.");
        }

        BigDecimal coutMvt;
        BigDecimal valeurMvt;
        if (estDisponible) {
            if (cmd.coutUnitaireBase() == null) {
                throw new IllegalArgumentException("Le coût unitaire est obligatoire pour une entrée en emplacement DISPONIBLE.");
            }
            coutMvt = cout(cmd.coutUnitaireBase());
            valeurMvt = val(qteEntree.multiply(coutMvt));
            appliquerEntreeValorisation(art.id(), dest.idDepot(), qteEntree, coutMvt);
        } else {
            // RG-STK-05 : QUARANTAINE (et autres emplacements non valorisés) -> coût 0, valeur 0, CUMP/FIFO inchangés
            coutMvt = ZERO_4;
            valeurMvt = ZERO_2;
        }

        crediterSolde(art.id(), dest.id(), cmd.idLot(), qteEntree);

        String typeOrigine = (cmd.typeOrigine() == null || cmd.typeOrigine().isBlank())
                ? ("ENTREE_INITIALE".equals(cmd.type()) ? "STOCK_INITIAL" : "RECEPTION")
                : cmd.typeOrigine();
        int idOrigine = cmd.idOrigine() == null ? 0 : cmd.idOrigine();

        MouvementStock mvt = creerMouvement(
                cmd.type(), art.id(), null, dest.id(),
                qteEntree, coutMvt, valeurMvt,
                cmd.idLot(), typeOrigine, idOrigine, cmd.motif(), cmd.idUser()
        );

        if (estDisponible && VALO_FIFO.equals(art.valorisation())) {
            creerCoucheFifo(art.id(), dest.idDepot(), dest.id(), cmd.idLot(), qteEntree, coutMvt, mvt.getId(), mvt.getDateMouvement());
        }

        return mvt.getId();
    }

    @Override
    public Integer enregistrerSortie(SortieStockCmd cmd) {
        if (cmd == null) {
            throw new IllegalArgumentException("La commande de sortie de stock est obligatoire.");
        }
        if (!"SORTIE_INTERNE".equals(cmd.type())
                && !"RETOUR_FOURNISSEUR".equals(cmd.type())
                && !"REBUT".equals(cmd.type())) {
            throw new IllegalArgumentException("Type de mouvement de sortie invalide : " + cmd.type());
        }
        if (cmd.idUser() == null) {
            throw new IllegalArgumentException("L'utilisateur est obligatoire.");
        }
        if (cmd.quantiteBase() == null || cmd.quantiteBase().compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("La quantité de sortie doit être strictement positive.");
        }

        ReferentielLookupPort.ArticleInfoDto art = exigerArticleStockable(cmd.idArticle());
        ReferentielLookupPort.EmplacementInfoDto src = exigerEmplacementActif(cmd.idEmplacementSource(), "source");

        BigDecimal qteSortie = qte(cmd.quantiteBase());
        boolean estDisponible = EMPL_DISPONIBLE.equals(src.type());

        debiterSolde(art, src, cmd.idLot(), qteSortie, estDisponible);

        CoutValeur cv;
        if (estDisponible) {
            cv = appliquerSortieValorisation(art, src.idDepot(), cmd.idLot(), qteSortie);
        } else {
            // Source QUARANTAINE (ou non valorisée) : coût 0, pas d'impact sur valorisation_article_depot ni FIFO
            cv = new CoutValeur(ZERO_4, ZERO_2);
        }

        String typeOrigine = (cmd.typeOrigine() == null || cmd.typeOrigine().isBlank())
                ? switch (cmd.type()) {
                    case "RETOUR_FOURNISSEUR" -> "BON_RETOUR";
                    case "REBUT" -> "REBUT";
                    default -> "DEMANDE_ACHAT";
                }
                : cmd.typeOrigine();
        int idOrigine = cmd.idOrigine() == null ? 0 : cmd.idOrigine();

        MouvementStock mvt = creerMouvement(
                cmd.type(), art.id(), src.id(), null,
                qteSortie, cv.coutUnitaire(), cv.valeur(),
                cmd.idLot(), typeOrigine, idOrigine, cmd.motif(), cmd.idUser()
        );
        return mvt.getId();
    }

    @Override
    public Integer transferer(TransfertStockCmd cmd) {
        if (cmd == null) {
            throw new IllegalArgumentException("La commande de transfert de stock est obligatoire.");
        }
        if (cmd.idUser() == null) {
            throw new IllegalArgumentException("L'utilisateur est obligatoire.");
        }
        if (cmd.idEmplacementSource() == null || cmd.idEmplacementDestination() == null) {
            throw new IllegalArgumentException("Les emplacements source et destination sont obligatoires.");
        }
        if (cmd.idEmplacementSource().equals(cmd.idEmplacementDestination())) {
            throw new IllegalArgumentException("L'emplacement source et l'emplacement destination doivent être différents.");
        }
        if (cmd.quantiteBase() == null || cmd.quantiteBase().compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("La quantité transférée doit être strictement positive.");
        }

        ReferentielLookupPort.ArticleInfoDto art = exigerArticleStockable(cmd.idArticle());
        ReferentielLookupPort.EmplacementInfoDto src = exigerEmplacementActif(cmd.idEmplacementSource(), "source");
        ReferentielLookupPort.EmplacementInfoDto dest = exigerEmplacementActif(cmd.idEmplacementDestination(), "destination");

        BigDecimal qteTransf = qte(cmd.quantiteBase());
        boolean srcDispo = EMPL_DISPONIBLE.equals(src.type());
        boolean destDispo = EMPL_DISPONIBLE.equals(dest.type());
        boolean srcQuar = EMPL_QUARANTAINE.equals(src.type());
        boolean memeDepot = Objects.equals(src.idDepot(), dest.idDepot());

        // Vérifie et débite la source (lève IllegalStateException 409 si insuffisant)
        debiterSolde(art, src, cmd.idLot(), qteTransf, srcDispo);
        crediterSolde(art.id(), dest.id(), cmd.idLot(), qteTransf);

        BigDecimal coutMvt;
        BigDecimal valeurMvt;
        boolean creerCoucheDestFifo = false;

        if (srcDispo && destDispo && memeDepot) {
            // Intra-dépôt DISPONIBLE -> DISPONIBLE : neutre sur le CUMP et sur les couches FIFO du dépôt
            coutMvt = lireCumpCourant(art.id(), src.idDepot());
            valeurMvt = val(qteTransf.multiply(coutMvt));
        } else if (srcQuar && destDispo) {
            // Requalification RG-REC-08 : QUARANTAINE -> DISPONIBLE
            if (cmd.coutUnitaireRequalification() == null
                    || cmd.coutUnitaireRequalification().compareTo(BigDecimal.ZERO) < 0) {
                throw new IllegalArgumentException("Le coût unitaire de requalification (>= 0) est obligatoire pour un transfert QUARANTAINE -> DISPONIBLE.");
            }
            coutMvt = cout(cmd.coutUnitaireRequalification());
            valeurMvt = val(qteTransf.multiply(coutMvt));
            appliquerEntreeValorisation(art.id(), dest.idDepot(), qteTransf, coutMvt);
            creerCoucheDestFifo = VALO_FIFO.equals(art.valorisation());
        } else if (srcDispo && destDispo) {
            // Inter-dépôts D1 -> D2 (DISPONIBLE -> DISPONIBLE)
            CoutValeur sortieD1 = appliquerSortieValorisation(art, src.idDepot(), cmd.idLot(), qteTransf);
            coutMvt = sortieD1.coutUnitaire();
            valeurMvt = sortieD1.valeur();
            appliquerEntreeValorisation(art.id(), dest.idDepot(), qteTransf, coutMvt);
            creerCoucheDestFifo = VALO_FIFO.equals(art.valorisation());
        } else if (srcDispo) {
            // DISPONIBLE -> QUARANTAINE / TRANSIT / REBUT : quitte le stock valorisé du dépôt source
            CoutValeur sortieSrc = appliquerSortieValorisation(art, src.idDepot(), cmd.idLot(), qteTransf);
            coutMvt = sortieSrc.coutUnitaire();
            valeurMvt = sortieSrc.valeur();
        } else if (destDispo) {
            // Autre non-disponible (ex. TRANSIT) -> DISPONIBLE
            BigDecimal c = cmd.coutUnitaireRequalification() != null
                    ? cout(cmd.coutUnitaireRequalification())
                    : lireCumpCourant(art.id(), dest.idDepot());
            if (c.compareTo(BigDecimal.ZERO) < 0) {
                throw new IllegalArgumentException("Le coût unitaire doit être supérieur ou égal à 0.");
            }
            coutMvt = c;
            valeurMvt = val(qteTransf.multiply(coutMvt));
            appliquerEntreeValorisation(art.id(), dest.idDepot(), qteTransf, coutMvt);
            creerCoucheDestFifo = VALO_FIFO.equals(art.valorisation());
        } else {
            // Non-disponible -> Non-disponible
            coutMvt = ZERO_4;
            valeurMvt = ZERO_2;
        }

        String typeOrigine = (cmd.typeOrigine() == null || cmd.typeOrigine().isBlank())
                ? (srcQuar && destDispo ? "REQUALIFICATION" : "TRANSFERT")
                : cmd.typeOrigine();
        int idOrigine = cmd.idOrigine() == null ? 0 : cmd.idOrigine();

        MouvementStock mvt = creerMouvement(
                "TRANSFERT", art.id(), src.id(), dest.id(),
                qteTransf, coutMvt, valeurMvt,
                cmd.idLot(), typeOrigine, idOrigine, cmd.motif(), cmd.idUser()
        );

        if (creerCoucheDestFifo) {
            creerCoucheFifo(art.id(), dest.idDepot(), dest.id(), cmd.idLot(), qteTransf, coutMvt, mvt.getId(), mvt.getDateMouvement());
        }

        return mvt.getId();
    }

    @Override
    public Integer ajuster(AjustementInventaireCmd cmd) {
        if (cmd == null) {
            throw new IllegalArgumentException("La commande d'ajustement d'inventaire est obligatoire.");
        }
        if (cmd.idUser() == null) {
            throw new IllegalArgumentException("L'utilisateur est obligatoire.");
        }
        if (cmd.ecartQuantiteBase() == null || cmd.ecartQuantiteBase().compareTo(BigDecimal.ZERO) == 0) {
            throw new IllegalArgumentException("L'écart d'inventaire ne peut pas être nul.");
        }

        ReferentielLookupPort.ArticleInfoDto art = exigerArticleStockable(cmd.idArticle());
        ReferentielLookupPort.EmplacementInfoDto empl = exigerEmplacementActif(cmd.idEmplacement(), "inventaire");

        boolean estDisponible = EMPL_DISPONIBLE.equals(empl.type());
        boolean estEntree = cmd.ecartQuantiteBase().compareTo(BigDecimal.ZERO) > 0;
        BigDecimal qteAbs = qte(cmd.ecartQuantiteBase().abs());
        int idOrigine = cmd.idInventaire() == null ? 0 : cmd.idInventaire();

        if (estEntree) {
            BigDecimal cumpJour = estDisponible ? lireCumpCourant(art.id(), empl.idDepot()) : ZERO_4;
            BigDecimal valeurMvt = estDisponible ? val(qteAbs.multiply(cumpJour)) : ZERO_2;

            crediterSolde(art.id(), empl.id(), cmd.idLot(), qteAbs);
            if (estDisponible) {
                appliquerEntreeValorisation(art.id(), empl.idDepot(), qteAbs, cumpJour);
            }

            MouvementStock mvt = creerMouvement(
                    "AJUSTEMENT_INVENTAIRE", art.id(), null, empl.id(),
                    qteAbs, cumpJour, valeurMvt,
                    cmd.idLot(), "INVENTAIRE", idOrigine, cmd.motif(), cmd.idUser()
            );

            if (estDisponible && VALO_FIFO.equals(art.valorisation())) {
                creerCoucheFifo(art.id(), empl.idDepot(), empl.id(), cmd.idLot(), qteAbs, cumpJour, mvt.getId(), mvt.getDateMouvement());
            }
            return mvt.getId();
        } else {
            debiterSolde(art, empl, cmd.idLot(), qteAbs, estDisponible);
            CoutValeur cv = estDisponible
                    ? appliquerSortieValorisation(art, empl.idDepot(), cmd.idLot(), qteAbs)
                    : new CoutValeur(ZERO_4, ZERO_2);

            MouvementStock mvt = creerMouvement(
                    "AJUSTEMENT_INVENTAIRE", art.id(), empl.id(), null,
                    qteAbs, cv.coutUnitaire(), cv.valeur(),
                    cmd.idLot(), "INVENTAIRE", idOrigine, cmd.motif(), cmd.idUser()
            );
            return mvt.getId();
        }
    }

    // =========================================================================
    // Consultations écran StockEtat.vue
    // =========================================================================

    @Transactional(readOnly = true)
    public List<StockEtatLigneDto> listerEtatStock(Integer idDepot, Integer idArticle, String q) {
        StringBuilder sql = new StringBuilder("""
                SELECT
                    a.id AS id_article,
                    a.sku,
                    a.libelle AS libelle_article,
                    a.categorie,
                    a.valorisation,
                    u.code AS unite_base,
                    d.id AS id_depot,
                    d.code AS code_depot,
                    d.libelle AS libelle_depot,
                    COALESCE(SUM(CASE WHEN e.type = 'DISPONIBLE' THEN s.quantite ELSE 0 END), 0) AS physique_dispo,
                    COALESCE(SUM(CASE WHEN e.type = 'DISPONIBLE' THEN s.qte_reservee ELSE 0 END), 0) AS reserve,
                    COALESCE(SUM(CASE WHEN e.type = 'QUARANTAINE' THEN s.quantite ELSE 0 END), 0) AS quarantaine,
                    COALESCE(v.cump, 0) AS cump,
                    se.alerte AS seuil_alerte
                FROM stock_solde s
                JOIN emplacement e ON e.id = s.id_emplacement
                JOIN depot d ON d.id = e.id_depot
                JOIN article a ON a.id = s.id_article
                JOIN unite_mesure u ON u.id = a.id_unite_base
                LEFT JOIN valorisation_article_depot v ON v.id_article = a.id AND v.id_depot = d.id
                LEFT JOIN seuil_stock se ON se.id_article = a.id AND se.id_depot = d.id
                WHERE 1 = 1
                """);
        List<Object> params = new ArrayList<>();
        if (idDepot != null) {
            sql.append(" AND d.id = ?");
            params.add(idDepot);
        }
        if (idArticle != null) {
            sql.append(" AND a.id = ?");
            params.add(idArticle);
        }
        if (q != null && !q.isBlank()) {
            String motif = "%" + q.trim().toLowerCase(Locale.ROOT) + "%";
            sql.append(" AND (LOWER(a.sku) LIKE ? OR LOWER(a.libelle) LIKE ?)");
            params.add(motif);
            params.add(motif);
        }
        sql.append("""
                 GROUP BY a.id, a.sku, a.libelle, a.categorie, a.valorisation, u.code,
                          d.id, d.code, d.libelle, v.cump, se.alerte
                 ORDER BY d.code ASC, a.sku ASC
                """);

        return jdbc.query(sql.toString(), (rs, rowNum) -> {
            BigDecimal physique = qte(rs.getBigDecimal("physique_dispo"));
            BigDecimal reserve = qte(rs.getBigDecimal("reserve"));
            BigDecimal net = qte(physique.subtract(reserve));
            BigDecimal quarantaine = qte(rs.getBigDecimal("quarantaine"));
            BigDecimal cump = cout(rs.getBigDecimal("cump"));
            BigDecimal valeurTotale = val(physique.multiply(cump));
            BigDecimal seuil = rs.getBigDecimal("seuil_alerte");
            return new StockEtatLigneDto(
                    rs.getInt("id_article"),
                    rs.getString("sku"),
                    rs.getString("libelle_article"),
                    rs.getString("categorie"),
                    rs.getString("valorisation"),
                    rs.getString("unite_base"),
                    rs.getInt("id_depot"),
                    rs.getString("code_depot"),
                    rs.getString("libelle_depot"),
                    physique,
                    reserve,
                    net,
                    quarantaine,
                    cump,
                    valeurTotale,
                    seuil == null ? null : qte(seuil)
            );
        }, params.toArray());
    }

    @Transactional(readOnly = true)
    public PageMouvementsDto listerMouvements(Integer idArticle, String type, int page, int taille) {
        int pageSafe = Math.max(0, page);
        int tailleSafe = Math.max(1, Math.min(taille <= 0 ? 20 : taille, 100));
        PageRequest pageable = PageRequest.of(pageSafe, tailleSafe);

        boolean filtreType = type != null && !type.isBlank();
        Page<MouvementStock> p;
        if (idArticle != null && filtreType) {
            p = mouvementRepo.findByIdArticleAndTypeOrderByDateMouvementDescIdDesc(idArticle, type.trim(), pageable);
        } else if (idArticle != null) {
            p = mouvementRepo.findByIdArticleOrderByDateMouvementDescIdDesc(idArticle, pageable);
        } else if (filtreType) {
            p = mouvementRepo.findByTypeOrderByDateMouvementDescIdDesc(type.trim(), pageable);
        } else {
            p = mouvementRepo.findAllByOrderByDateMouvementDescIdDesc(pageable);
        }

        List<MouvementStock> rows = p.getContent();
        if (rows.isEmpty()) {
            return new PageMouvementsDto(List.of(), p.getNumber(), p.getSize(), p.getTotalElements(), p.getTotalPages());
        }

        Map<Integer, String[]> articlesMap = chargerArticles(rows);
        Map<Integer, String> emplacementsMap = chargerEmplacements(rows);
        Map<Integer, String> usersMap = chargerUsers(rows);
        Map<String, OrigineDocDto> origines = chargerOrigines(rows);

        List<MouvementStockDto> dtos = rows.stream().map(m -> {
            String[] artInfo = articlesMap.getOrDefault(m.getIdArticle(), new String[]{"#" + m.getIdArticle(), ""});
            OrigineDocDto doc = origines.get(m.getTypeOrigine() + ":" + m.getIdOrigine());
            return new MouvementStockDto(
                    m.getId(),
                    m.getReference(),
                    m.getType(),
                    m.getIdArticle(),
                    artInfo[0],
                    artInfo[1],
                    m.getSource(),
                    m.getSource() == null ? null : emplacementsMap.getOrDefault(m.getSource(), "#" + m.getSource()),
                    m.getDestination(),
                    m.getDestination() == null ? null : emplacementsMap.getOrDefault(m.getDestination(), "#" + m.getDestination()),
                    qte(m.getQuantite()),
                    cout(m.getCoutUnitaire()),
                    val(m.getValeur()),
                    m.getIdLot(),
                    m.getTypeOrigine(),
                    m.getIdOrigine(),
                    m.getMotif(),
                    m.getIdUser(),
                    usersMap.getOrDefault(m.getIdUser(), "#" + m.getIdUser()),
                    m.getDateMouvement(),
                    doc == null ? null : doc.type(),
                    doc == null ? null : doc.id(),
                    doc == null ? null : doc.reference()
            );
        }).toList();

        return new PageMouvementsDto(dtos, p.getNumber(), p.getSize(), p.getTotalElements(), p.getTotalPages());
    }

    /**
     * Résout le document d'origine de chaque mouvement de la page, par type (une requête par type présent) :
     * DEMANDE_ACHAT → id_origine est une ligne de DA ; RECEPTION → la réception ; REQUALIFICATION → une ligne
     * de réception ; BON_RETOUR → le bon de retour ; INVENTAIRE → l'inventaire. Clé : "TYPE:id_origine".
     */
    private Map<String, OrigineDocDto> chargerOrigines(List<MouvementStock> rows) {
        Map<String, java.util.Set<Integer>> parType = new java.util.HashMap<>();
        for (MouvementStock m : rows) {
            if (m.getIdOrigine() != null && m.getIdOrigine() > 0) {
                parType.computeIfAbsent(m.getTypeOrigine(), k -> new java.util.LinkedHashSet<>()).add(m.getIdOrigine());
            }
        }
        Map<String, OrigineDocDto> res = new java.util.HashMap<>();
        parType.forEach((type, ids) -> {
            String sql = switch (type) {
                case "DEMANDE_ACHAT" -> "SELECT dal.id AS cle, da.id, da.reference FROM demande_achat_ligne dal "
                        + "JOIN demande_achat da ON da.id = dal.id_da WHERE dal.id = ANY(?)";
                case "RECEPTION" -> "SELECT id AS cle, id, reference FROM reception WHERE id = ANY(?)";
                case "REQUALIFICATION" -> "SELECT rl.id AS cle, r.id, r.reference FROM reception_ligne rl "
                        + "JOIN reception r ON r.id = rl.id_reception WHERE rl.id = ANY(?)";
                case "BON_RETOUR" -> "SELECT id AS cle, id, reference FROM bon_retour WHERE id = ANY(?)";
                case "INVENTAIRE" -> "SELECT id AS cle, id, reference FROM inventaire WHERE id = ANY(?)";
                case "SIGNALEMENT_DEFAUT" -> "SELECT sd.id AS cle, da.id, da.reference FROM signalement_defaut sd "
                        + "JOIN demande_achat_ligne dal ON dal.id = sd.id_da_ligne "
                        + "JOIN demande_achat da ON da.id = dal.id_da WHERE sd.id = ANY(?)";
                default -> null;
            };
            if (sql == null) return;
            String typeDoc = "REQUALIFICATION".equals(type) ? "RECEPTION"
                    : "SIGNALEMENT_DEFAUT".equals(type) ? "DEMANDE_ACHAT" : type;
            jdbc.query(con -> {
                var ps = con.prepareStatement(sql);
                ps.setArray(1, con.createArrayOf("integer", ids.toArray()));
                return ps;
            }, rs -> {
                res.put(type + ":" + rs.getInt("cle"), new OrigineDocDto(typeDoc, rs.getInt("id"), rs.getString("reference")));
            });
        });
        return res;
    }

    @Transactional(readOnly = true)
    public OptionsStockDto listerOptionsReferentiels() {
        List<OptionArticleDto> articles = jdbc.query("""
                SELECT a.id, a.sku, a.libelle, a.valorisation, u.code AS unite_base
                FROM article a
                JOIN unite_mesure u ON u.id = a.id_unite_base
                WHERE a.actif = true AND a.est_stockable = true
                ORDER BY a.sku ASC
                """, (rs, i) -> new OptionArticleDto(
                rs.getInt("id"),
                rs.getString("sku"),
                rs.getString("libelle"),
                rs.getString("valorisation"),
                rs.getString("unite_base")));

        List<OptionDepotDto> depots = jdbc.query("""
                SELECT id, code, libelle
                FROM depot
                WHERE actif = true
                ORDER BY code ASC
                """, (rs, i) -> new OptionDepotDto(
                rs.getInt("id"),
                rs.getString("code"),
                rs.getString("libelle")));

        List<OptionEmplacementDto> emplacements = jdbc.query("""
                SELECT e.id, e.id_depot, d.code AS code_depot, e.code, e.libelle, e.type
                FROM emplacement e
                JOIN depot d ON d.id = e.id_depot
                WHERE e.actif = true AND d.actif = true
                ORDER BY d.code ASC, e.code ASC
                """, (rs, i) -> new OptionEmplacementDto(
                rs.getInt("id"),
                rs.getInt("id_depot"),
                rs.getString("code_depot"),
                rs.getString("code"),
                rs.getString("libelle"),
                rs.getString("type")));

        return new OptionsStockDto(articles, depots, emplacements);
    }

    // =========================================================================
    // Méthodes privées métier
    // =========================================================================

    private ReferentielLookupPort.ArticleInfoDto exigerArticleStockable(Integer idArticle) {
        if (idArticle == null) {
            throw new IllegalArgumentException("L'article est obligatoire.");
        }
        ReferentielLookupPort.ArticleInfoDto art = referentiel.lireArticle(idArticle);
        if (art == null) {
            throw new IllegalArgumentException("Article introuvable : " + idArticle);
        }
        if (!art.actif()) {
            throw new IllegalStateException("L'article " + art.sku() + " est inactif.");
        }
        if (!art.estStockable()) {
            throw new IllegalArgumentException("L'article " + art.sku() + " n'est pas stockable.");
        }
        return art;
    }

    private ReferentielLookupPort.EmplacementInfoDto exigerEmplacementActif(Integer idEmplacement, String role) {
        if (idEmplacement == null) {
            throw new IllegalArgumentException("L'emplacement (" + role + ") est obligatoire.");
        }
        ReferentielLookupPort.EmplacementInfoDto empl = referentiel.lireEmplacement(idEmplacement);
        if (empl == null) {
            throw new IllegalArgumentException("Emplacement (" + role + ") introuvable : " + idEmplacement);
        }
        if (!empl.actif()) {
            throw new IllegalStateException("L'emplacement " + empl.code() + " (" + role + ") est inactif.");
        }
        return empl;
    }

    private Optional<StockSolde> trouverSolde(Integer idArticle, Integer idEmplacement, Integer idLot) {
        if (idLot == null) {
            return stockSoldeRepo.findByIdArticleAndIdEmplacementAndIdLotIsNull(idArticle, idEmplacement);
        }
        return stockSoldeRepo.findByIdArticleAndIdEmplacementAndIdLot(idArticle, idEmplacement, idLot);
    }

    private void crediterSolde(Integer idArticle, Integer idEmplacement, Integer idLot, BigDecimal qteAjout) {
        StockSolde solde = trouverSolde(idArticle, idEmplacement, idLot).orElseGet(() -> {
            StockSolde s = new StockSolde();
            s.setIdArticle(idArticle);
            s.setIdEmplacement(idEmplacement);
            s.setIdLot(idLot);
            s.setQuantite(ZERO_4);
            s.setQteReservee(ZERO_4);
            return s;
        });
        solde.setQuantite(qte(solde.getQuantite().add(qteAjout)));
        solde.setDateMaj(LocalDateTime.now());
        stockSoldeRepo.save(solde);
    }

    private void debiterSolde(ReferentielLookupPort.ArticleInfoDto art,
                              ReferentielLookupPort.EmplacementInfoDto src,
                              Integer idLot,
                              BigDecimal qteSortie,
                              boolean verifierReserve) {
        StockSolde solde = trouverSolde(art.id(), src.id(), idLot).orElse(null);
        BigDecimal disponible = solde == null
                ? ZERO_4
                : (verifierReserve ? qte(solde.getQuantite().subtract(solde.getQteReservee())) : qte(solde.getQuantite()));
        if (disponible.compareTo(qteSortie) < 0) {
            throw new IllegalStateException(
                    "Stock insuffisant pour l'article " + art.sku() + " sur l'emplacement " + src.code()
                            + " (disponible : " + disponible.stripTrailingZeros().toPlainString()
                            + ", demandé : " + qteSortie.stripTrailingZeros().toPlainString() + ").");
        }
        solde.setQuantite(qte(solde.getQuantite().subtract(qteSortie)));
        solde.setDateMaj(LocalDateTime.now());
        stockSoldeRepo.save(solde);
    }

    private BigDecimal lireCumpCourant(Integer idArticle, Integer idDepot) {
        return valorisationRepo.findByIdArticleAndIdDepot(idArticle, idDepot)
                .map(v -> cout(v.getCump()))
                .orElse(ZERO_4);
    }

    private void appliquerEntreeValorisation(Integer idArticle, Integer idDepot, BigDecimal qteEntree, BigDecimal coutEntree) {
        ValorisationArticleDepot valo = valorisationRepo.findByIdArticleAndIdDepot(idArticle, idDepot)
                .orElseGet(() -> {
                    ValorisationArticleDepot v = new ValorisationArticleDepot();
                    v.setIdArticle(idArticle);
                    v.setIdDepot(idDepot);
                    v.setQteValorisee(ZERO_4);
                    v.setCump(ZERO_4);
                    return v;
                });

        BigDecimal qteOld = valo.getQteValorisee() == null ? ZERO_4 : valo.getQteValorisee();
        BigDecimal cumpOld = valo.getCump() == null ? ZERO_4 : valo.getCump();
        BigDecimal qteNew = qte(qteOld.add(qteEntree));
        BigDecimal cumpNew;
        if (qteNew.compareTo(BigDecimal.ZERO) > 0) {
            BigDecimal numerateur = qteOld.multiply(cumpOld).add(qteEntree.multiply(coutEntree));
            cumpNew = numerateur.divide(qteNew, SCALE_COUT, RoundingMode.HALF_UP);
        } else {
            cumpNew = ZERO_4;
        }
        valo.setQteValorisee(qteNew);
        valo.setCump(cumpNew);
        valo.setDateMaj(LocalDateTime.now());
        valorisationRepo.save(valo);
    }

    private CoutValeur appliquerSortieValorisation(ReferentielLookupPort.ArticleInfoDto art,
                                                   Integer idDepot,
                                                   Integer idLot,
                                                   BigDecimal qteSortie) {
        ValorisationArticleDepot valo = valorisationRepo.findByIdArticleAndIdDepot(art.id(), idDepot).orElse(null);
        BigDecimal cumpCourant = valo == null ? ZERO_4 : cout(valo.getCump());

        BigDecimal coutSortie;
        BigDecimal valeurSortie;

        if (VALO_FIFO.equals(art.valorisation())) {
            List<CoucheStockFifo> couches = (idLot != null)
                    ? coucheFifoRepo.findByIdArticleAndIdDepotAndIdLotAndQteRestanteGreaterThanOrderByDateEntreeAscIdAsc(
                            art.id(), idDepot, idLot, BigDecimal.ZERO)
                    : coucheFifoRepo.findByIdArticleAndIdDepotAndQteRestanteGreaterThanOrderByDateEntreeAscIdAsc(
                            art.id(), idDepot, BigDecimal.ZERO);

            if (couches.isEmpty() && idLot != null) {
                couches = coucheFifoRepo.findByIdArticleAndIdDepotAndQteRestanteGreaterThanOrderByDateEntreeAscIdAsc(
                        art.id(), idDepot, BigDecimal.ZERO);
            }

            BigDecimal reste = qteSortie;
            BigDecimal valeurTotale = BigDecimal.ZERO;
            for (CoucheStockFifo couche : couches) {
                if (reste.compareTo(BigDecimal.ZERO) <= 0) {
                    break;
                }
                BigDecimal prise = reste.min(couche.getQteRestante());
                couche.setQteRestante(qte(couche.getQteRestante().subtract(prise)));
                coucheFifoRepo.save(couche);
                valeurTotale = valeurTotale.add(prise.multiply(couche.getCoutUnitaire()));
                reste = reste.subtract(prise);
            }
            if (reste.compareTo(BigDecimal.ZERO) > 0) {
                valeurTotale = valeurTotale.add(reste.multiply(cumpCourant));
            }
            coutSortie = valeurTotale.divide(qteSortie, SCALE_COUT, RoundingMode.HALF_UP);
            valeurSortie = val(valeurTotale);
        } else {
            coutSortie = cumpCourant;
            valeurSortie = val(qteSortie.multiply(coutSortie));
        }

        if (valo != null) {
            BigDecimal qteRestante = valo.getQteValorisee().subtract(qteSortie);
            if (qteRestante.compareTo(BigDecimal.ZERO) <= 0) {
                valo.setQteValorisee(ZERO_4);
                valo.setCump(ZERO_4);
            } else {
                valo.setQteValorisee(qte(qteRestante));
                if (VALO_FIFO.equals(art.valorisation())) {
                    BigDecimal cumpFifoRestant = calculerCumpDepuisCouchesFifo(art.id(), idDepot);
                    if (cumpFifoRestant != null) {
                        valo.setCump(cumpFifoRestant);
                    }
                }
            }
            valo.setDateMaj(LocalDateTime.now());
            valorisationRepo.save(valo);
        }

        return new CoutValeur(coutSortie, valeurSortie);
    }

    private BigDecimal calculerCumpDepuisCouchesFifo(Integer idArticle, Integer idDepot) {
        List<CoucheStockFifo> restantes = coucheFifoRepo
                .findByIdArticleAndIdDepotAndQteRestanteGreaterThanOrderByDateEntreeAscIdAsc(idArticle, idDepot, BigDecimal.ZERO);
        if (restantes.isEmpty()) {
            return null;
        }
        BigDecimal totalQte = BigDecimal.ZERO;
        BigDecimal totalVal = BigDecimal.ZERO;
        for (CoucheStockFifo c : restantes) {
            totalQte = totalQte.add(c.getQteRestante());
            totalVal = totalVal.add(c.getQteRestante().multiply(c.getCoutUnitaire()));
        }
        if (totalQte.compareTo(BigDecimal.ZERO) <= 0) {
            return ZERO_4;
        }
        return totalVal.divide(totalQte, SCALE_COUT, RoundingMode.HALF_UP);
    }

    private void creerCoucheFifo(Integer idArticle, Integer idDepot, Integer idEmplacement,
                                 Integer idLot, BigDecimal qteEntree, BigDecimal coutUnitaire,
                                 Integer idMouvementEntree, LocalDateTime dateEntree) {
        CoucheStockFifo couche = new CoucheStockFifo();
        couche.setIdArticle(idArticle);
        couche.setIdDepot(idDepot);
        couche.setIdEmplacement(idEmplacement);
        couche.setIdLot(idLot);
        couche.setDateEntree(dateEntree);
        couche.setQteInitiale(qte(qteEntree));
        couche.setQteRestante(qte(qteEntree));
        couche.setCoutUnitaire(cout(coutUnitaire));
        couche.setIdMouvementEntree(idMouvementEntree);
        coucheFifoRepo.save(couche);
    }

    private MouvementStock creerMouvement(String type, Integer idArticle, Integer source, Integer destination,
                                          BigDecimal quantite, BigDecimal coutUnitaire, BigDecimal valeur,
                                          Integer idLot, String typeOrigine, Integer idOrigine,
                                          String motif, Integer idUser) {
        MouvementStock mvt = new MouvementStock();
        mvt.setReference(compteur.suivant("MVT"));
        mvt.setType(type);
        mvt.setIdArticle(idArticle);
        mvt.setSource(source);
        mvt.setDestination(destination);
        mvt.setQuantite(qte(quantite));
        mvt.setCoutUnitaire(cout(coutUnitaire));
        mvt.setValeur(val(valeur));
        mvt.setIdLot(idLot);
        mvt.setTypeOrigine(typeOrigine);
        mvt.setIdOrigine(idOrigine);
        mvt.setMotif(motif);
        mvt.setIdUser(idUser);
        mvt.setDateMouvement(LocalDateTime.now());
        return mouvementRepo.save(mvt);
    }

    private Map<Integer, String[]> chargerArticles(List<MouvementStock> rows) {
        List<Integer> ids = rows.stream().map(MouvementStock::getIdArticle).filter(Objects::nonNull).distinct().toList();
        Map<Integer, String[]> map = new HashMap<>();
        if (ids.isEmpty()) return map;
        String placeholders = String.join(",", Collections.nCopies(ids.size(), "?"));
        jdbc.query("SELECT id, sku, libelle FROM article WHERE id IN (" + placeholders + ")",
                rs -> { map.put(rs.getInt("id"), new String[]{rs.getString("sku"), rs.getString("libelle")}); },
                ids.toArray());
        return map;
    }

    private Map<Integer, String> chargerEmplacements(List<MouvementStock> rows) {
        Set<Integer> ids = new HashSet<>();
        for (MouvementStock m : rows) {
            if (m.getSource() != null) ids.add(m.getSource());
            if (m.getDestination() != null) ids.add(m.getDestination());
        }
        Map<Integer, String> map = new HashMap<>();
        if (ids.isEmpty()) return map;
        List<Integer> idList = new ArrayList<>(ids);
        String placeholders = String.join(",", Collections.nCopies(idList.size(), "?"));
        jdbc.query("""
                SELECT e.id, d.code || ' / ' || e.code || ' (' || e.type || ')' AS label
                FROM emplacement e
                JOIN depot d ON d.id = e.id_depot
                WHERE e.id IN (""" + placeholders + ")",
                rs -> { map.put(rs.getInt("id"), rs.getString("label")); },
                idList.toArray());
        return map;
    }

    private Map<Integer, String> chargerUsers(List<MouvementStock> rows) {
        List<Integer> ids = rows.stream().map(MouvementStock::getIdUser).filter(Objects::nonNull).distinct().toList();
        Map<Integer, String> map = new HashMap<>();
        if (ids.isEmpty()) return map;
        String placeholders = String.join(",", Collections.nCopies(ids.size(), "?"));
        jdbc.query("SELECT id, login FROM \"user\" WHERE id IN (" + placeholders + ")",
                rs -> { map.put(rs.getInt("id"), rs.getString("login")); },
                ids.toArray());
        return map;
    }

    private static BigDecimal qte(BigDecimal v) {
        return v == null ? ZERO_4 : v.setScale(SCALE_QTE, RoundingMode.HALF_UP);
    }

    private static BigDecimal cout(BigDecimal v) {
        return v == null ? ZERO_4 : v.setScale(SCALE_COUT, RoundingMode.HALF_UP);
    }

    private static BigDecimal val(BigDecimal v) {
        return v == null ? ZERO_2 : v.setScale(SCALE_VALEUR, RoundingMode.HALF_UP);
    }

    private record CoutValeur(BigDecimal coutUnitaire, BigDecimal valeur) {}

    public record StockEtatLigneDto(
            Integer idArticle,
            String sku,
            String libelleArticle,
            String categorie,
            String valorisation,
            String uniteBase,
            Integer idDepot,
            String codeDepot,
            String libelleDepot,
            BigDecimal physiqueDisponible,
            BigDecimal reserve,
            BigDecimal netDisponible,
            BigDecimal quarantaine,
            BigDecimal cump,
            BigDecimal valeurTotale,
            BigDecimal seuilAlerte
    ) {}

    public record MouvementStockDto(
            Integer id,
            String reference,
            String type,
            Integer idArticle,
            String sku,
            String libelleArticle,
            Integer source,
            String sourceLibelle,
            Integer destination,
            String destinationLibelle,
            BigDecimal quantite,
            BigDecimal coutUnitaire,
            BigDecimal valeur,
            Integer idLot,
            String typeOrigine,
            Integer idOrigine,
            String motif,
            Integer idUser,
            String auteurLogin,
            LocalDateTime dateMouvement,
            /** Document à ouvrir : DEMANDE_ACHAT, RECEPTION, BON_RETOUR, INVENTAIRE ; null si aucun (reprise, transfert, rebut). */
            String origineDocType,
            Integer origineDocId,
            String origineDocReference
    ) {}

    /** Document d'origine d'un mouvement, résolu à partir de (type_origine, id_origine). */
    public record OrigineDocDto(String type, Integer id, String reference) {}

    public record PageMouvementsDto(
            List<MouvementStockDto> content,
            int page,
            int taille,
            long totalElements,
            int totalPages
    ) {}

    public record OptionArticleDto(Integer id, String sku, String libelle, String valorisation, String uniteBase) {}
    public record OptionDepotDto(Integer id, String code, String libelle) {}
    public record OptionEmplacementDto(Integer id, Integer idDepot, String codeDepot, String code, String libelle, String type) {}
    public record OptionsStockDto(List<OptionArticleDto> articles, List<OptionDepotDto> depots, List<OptionEmplacementDto> emplacements) {}
}
