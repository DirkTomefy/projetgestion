package s5.itu.projetgestion.service.approvisionnement.inventaire;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import s5.itu.projetgestion.config.Acces;
import s5.itu.projetgestion.dto.auth.SessionUser;
import s5.itu.projetgestion.err.AccesRefuseException;
import s5.itu.projetgestion.model.approvisionnement.inventaire.Inventaire;
import s5.itu.projetgestion.model.approvisionnement.inventaire.InventaireLigne;
import s5.itu.projetgestion.repository.approvisionnement.inventaire.InventaireLigneRepository;
import s5.itu.projetgestion.repository.approvisionnement.inventaire.InventaireRepository;
import s5.itu.projetgestion.service.approvisionnement.port.AutoriteApproService;
import s5.itu.projetgestion.service.approvisionnement.port.CompteurReferenceService;
import s5.itu.projetgestion.service.approvisionnement.port.HistoEtatService;
import s5.itu.projetgestion.service.approvisionnement.port.PolitiqueApproService;
import s5.itu.projetgestion.service.approvisionnement.port.StockService;
import s5.itu.projetgestion.service.notification.NotificationService;

/**
 * Inventaires (RG-INV-01..06, sprint 3 P1).
 * <pre>
 * OUVERT --demarrer--> EN_COMPTAGE (photo théorique figée)
 *        --rapprocher--> RAPPROCHE (Σ|écart valeur| ≤ seuil)  ou  EN_VALIDATION (> seuil : DG obligatoire)
 *        --valider--> CLOTURE (AJUSTEMENT_INVENTAIRE via C2, une seule fois : stock_impacte + @Version)
 * ANNULE possible avant la clôture.
 * </pre>
 * Validation sous le seuil : ResponsableAppro, Finance ou DG ; au-dessus : DG seul (titulaire ou délégué de poste_dg).
 * Le DG peut donc valider et clôturer tout inventaire. Jamais par le créateur ni un auteur du comptage.
 */
@Service
@Transactional
public class InventaireService {

    public static final String TYPE_ENTITE = "INVENTAIRE";
    private static final String MODULE = "APPROVISIONNEMENT";
    private static final String ACTION_COMPTAGE = "Saisie de comptage";
    private static final BigDecimal SEUIL_DG_DEFAUT = new BigDecimal("500000");
    private static final Set<String> ETATS_ANNULABLES = Set.of(
            Inventaire.ETAT_OUVERT, Inventaire.ETAT_EN_COMPTAGE, Inventaire.ETAT_RAPPROCHE, Inventaire.ETAT_EN_VALIDATION);

    // ------------------------------------------------------------------ DTO

    public record CreerInventaireRequest(Integer idDepot, String perimetre, Boolean comptageAveugle, String commentaire) {}

    public record ComptageRequest(Integer idLigne, BigDecimal qteComptee, String commentaire) {}

    public record AjoutLigneRequest(Integer idArticle, Integer idEmplacement, BigDecimal qteComptee, String commentaire) {}

    public record InventaireResumeDto(Integer id, String reference, Integer idDepot, String depot, String perimetre,
                                      LocalDate dateInventaire, boolean comptageAveugle, String etat,
                                      BigDecimal ecartValeurAbsolu, boolean validationDgRequise, int nbLignes,
                                      String createur) {}

    public record LigneDto(Integer id, Integer idArticle, String sku, String article, String unite,
                           Integer idEmplacement, String emplacement, String typeEmplacement,
                           BigDecimal qteTheorique, BigDecimal valeurTheorique, BigDecimal qteComptee,
                           BigDecimal ecartQte, BigDecimal ecartValeur, boolean mouvementPendantComptage,
                           String commentaire) {}

    public record HistoDto(Integer id, String etatAvant, String etatApres, String auteur, String mentionDelegation,
                           String commentaire, LocalDateTime dateAction) {}

    public record ActionsDto(boolean peutDemarrer, boolean peutCompter, boolean peutRapprocher,
                             boolean peutValider, boolean peutAnnuler) {}

    public record InventaireFicheDto(Integer id, String reference, Integer idDepot, String depot, String perimetre,
                                     LocalDate dateInventaire, boolean comptageAveugle, boolean theoriqueMasque,
                                     String etat, BigDecimal ecartValeurAbsolu, BigDecimal seuilDg,
                                     boolean validationDgRequise, boolean stockImpacte, String createur,
                                     String valideur, String commentaire, LocalDateTime dateCloture,
                                     int nbLignes, int nbComptees, int nbMouvementsPendantComptage,
                                     List<LigneDto> lignes, List<HistoDto> historique,
                                     ActionsDto actions) {}

    // ------------------------------------------------------------------ dépendances

    private final InventaireRepository invRepo;
    private final InventaireLigneRepository ligneRepo;
    private final StockService stockService;
    private final CompteurReferenceService compteur;
    private final HistoEtatService histo;
    private final PolitiqueApproService politique;
    private final AutoriteApproService autorite;
    private final NotificationService notifications;
    private final JdbcTemplate jdbc;

    public InventaireService(InventaireRepository invRepo, InventaireLigneRepository ligneRepo, StockService stockService,
                             CompteurReferenceService compteur, HistoEtatService histo, PolitiqueApproService politique,
                             AutoriteApproService autorite, NotificationService notifications, JdbcTemplate jdbc) {
        this.invRepo = invRepo;
        this.ligneRepo = ligneRepo;
        this.stockService = stockService;
        this.compteur = compteur;
        this.histo = histo;
        this.politique = politique;
        this.autorite = autorite;
        this.notifications = notifications;
        this.jdbc = jdbc;
    }

    // ------------------------------------------------------------------ cycle de vie

    public InventaireFicheDto creer(CreerInventaireRequest req, SessionUser su) {
        exigerGestionnaire(su);
        if (req == null || req.idDepot() == null) throw new IllegalArgumentException("Le dépôt est obligatoire.");
        Boolean actif = jdbc.query("SELECT actif FROM depot WHERE id = ?", rs -> rs.next() ? rs.getBoolean(1) : null, req.idDepot());
        if (actif == null) throw new IllegalArgumentException("Dépôt introuvable : " + req.idDepot());
        if (!actif) throw new IllegalArgumentException("Le dépôt est inactif.");
        invRepo.flush();
        if (jdbc.queryForObject("SELECT count(*) FROM inventaire WHERE id_depot = ? AND etat IN ('OUVERT', 'EN_COMPTAGE', 'RAPPROCHE', 'EN_VALIDATION')",
                Integer.class, req.idDepot()) > 0) {
            throw new IllegalStateException("Un inventaire est déjà en cours sur ce dépôt : clôturez-le ou annulez-le d'abord.");
        }

        Inventaire inv = new Inventaire();
        inv.setReference(compteur.suivant("INV"));
        inv.setIdDepot(req.idDepot());
        inv.setPerimetre(propre(req.perimetre()));
        inv.setComptageAveugle(Boolean.TRUE.equals(req.comptageAveugle()));
        inv.setCommentaire(propre(req.commentaire()));
        inv.setIdUserCreateur(su.getId());
        inv = invRepo.save(inv);
        histo.tracer(TYPE_ENTITE, inv.getId(), null, Inventaire.ETAT_OUVERT, su.getId(), null, "Création de l'inventaire");
        return fiche(inv.getId(), su);
    }

    /** RG-INV : photo théorique figée de tout le stock du dépôt (emplacements actifs) au passage EN_COMPTAGE. */
    public InventaireFicheDto demarrerComptage(Integer id, SessionUser su) {
        exigerGestionnaire(su);
        Inventaire inv = charger(id);
        exigerEtat(inv, Inventaire.ETAT_OUVERT);

        List<Map<String, Object>> soldes = jdbc.queryForList("""
                SELECT s.id_article, s.id_emplacement, s.id_lot, s.quantite, e.type,
                       COALESCE(v.cump, 0) AS cump
                FROM stock_solde s
                JOIN emplacement e ON e.id = s.id_emplacement AND e.actif = true
                LEFT JOIN valorisation_article_depot v ON v.id_article = s.id_article AND v.id_depot = e.id_depot
                WHERE e.id_depot = ?
                ORDER BY s.id_article, e.code""", inv.getIdDepot());
        for (Map<String, Object> s : soldes) {
            BigDecimal qte = (BigDecimal) s.get("quantite");
            InventaireLigne l = new InventaireLigne();
            l.setIdInventaire(inv.getId());
            l.setIdArticle((Integer) s.get("id_article"));
            l.setIdEmplacement((Integer) s.get("id_emplacement"));
            l.setIdLot((Integer) s.get("id_lot"));
            l.setQteTheorique(qte4(qte));
            l.setValeurTheorique(valeur(qte, "DISPONIBLE".equals(s.get("type")) ? (BigDecimal) s.get("cump") : BigDecimal.ZERO));
            ligneRepo.save(l);
        }
        changerEtat(inv, Inventaire.ETAT_EN_COMPTAGE, su, "Photo théorique figée : " + soldes.size() + " ligne(s)");
        return fiche(id, su);
    }

    public InventaireFicheDto saisirComptage(Integer id, List<ComptageRequest> comptages, SessionUser su) {
        exigerGestionnaire(su);
        Inventaire inv = charger(id);
        exigerEtat(inv, Inventaire.ETAT_EN_COMPTAGE);
        if (comptages == null || comptages.isEmpty()) throw new IllegalArgumentException("Aucun comptage à enregistrer.");

        Map<Integer, InventaireLigne> lignes = ligneRepo.findByIdInventaireOrderByIdAsc(id).stream()
                .collect(Collectors.toMap(InventaireLigne::getId, Function.identity()));
        for (ComptageRequest c : comptages) {
            InventaireLigne l = lignes.get(c.idLigne());
            if (l == null) throw new IllegalArgumentException("La ligne #" + c.idLigne() + " n'appartient pas à cet inventaire.");
            if (c.qteComptee() != null && c.qteComptee().signum() < 0) {
                throw new IllegalArgumentException("Une quantité comptée ne peut pas être négative.");
            }
            l.setQteComptee(c.qteComptee() == null ? null : qte4(c.qteComptee()));
            if (c.commentaire() != null) l.setCommentaire(tronquer(propre(c.commentaire())));
            ligneRepo.save(l);
        }
        // Trace de l'auteur du comptage (il ne pourra pas valider : séparation des tâches)
        histo.tracer(TYPE_ENTITE, id, inv.getEtat(), inv.getEtat(), su.getId(), null, ACTION_COMPTAGE);
        return fiche(id, su);
    }

    /** Article trouvé sur un emplacement du dépôt mais absent de la photo : ligne à théorique 0. */
    public InventaireFicheDto ajouterLigne(Integer id, AjoutLigneRequest req, SessionUser su) {
        exigerGestionnaire(su);
        Inventaire inv = charger(id);
        exigerEtat(inv, Inventaire.ETAT_EN_COMPTAGE);
        if (req == null || req.idArticle() == null || req.idEmplacement() == null) {
            throw new IllegalArgumentException("L'article et l'emplacement sont obligatoires.");
        }
        Integer depotEmpl = jdbc.query("SELECT id_depot FROM emplacement WHERE id = ? AND actif = true",
                rs -> rs.next() ? rs.getInt(1) : null, req.idEmplacement());
        if (!inv.getIdDepot().equals(depotEmpl)) throw new IllegalArgumentException("L'emplacement doit être actif et appartenir au dépôt inventorié.");
        Boolean stockable = jdbc.query("SELECT est_stockable AND actif FROM article WHERE id = ?",
                rs -> rs.next() ? rs.getBoolean(1) : null, req.idArticle());
        if (!Boolean.TRUE.equals(stockable)) throw new IllegalArgumentException("L'article doit être actif et stockable.");
        if (ligneRepo.existsByIdInventaireAndIdArticleAndIdEmplacement(id, req.idArticle(), req.idEmplacement())) {
            throw new IllegalArgumentException("Cet article figure déjà sur cet emplacement dans l'inventaire.");
        }
        if (req.qteComptee() != null && req.qteComptee().signum() < 0) {
            throw new IllegalArgumentException("Une quantité comptée ne peut pas être négative.");
        }
        InventaireLigne l = new InventaireLigne();
        l.setIdInventaire(id);
        l.setIdArticle(req.idArticle());
        l.setIdEmplacement(req.idEmplacement());
        l.setQteTheorique(qte4(BigDecimal.ZERO));
        l.setValeurTheorique(valeur(BigDecimal.ZERO, BigDecimal.ZERO));
        l.setQteComptee(req.qteComptee() == null ? null : qte4(req.qteComptee()));
        l.setCommentaire(tronquer(propre(req.commentaire())));
        ligneRepo.save(l);
        histo.tracer(TYPE_ENTITE, id, inv.getEtat(), inv.getEtat(), su.getId(), null, ACTION_COMPTAGE);
        return fiche(id, su);
    }

    /** Écarts : ecart_qte = comptée − théorique ; ecart_valeur = ecart_qte × CUMP du jour (0 hors DISPONIBLE). */
    public InventaireFicheDto rapprocher(Integer id, SessionUser su) {
        exigerGestionnaire(su);
        Inventaire inv = charger(id);
        exigerEtat(inv, Inventaire.ETAT_EN_COMPTAGE);
        List<InventaireLigne> lignes = ligneRepo.findByIdInventaireOrderByIdAsc(id);
        long nonComptees = lignes.stream().filter(l -> l.getQteComptee() == null).count();
        if (nonComptees > 0) {
            throw new IllegalArgumentException(nonComptees + " ligne(s) n'ont pas encore de quantité comptée.");
        }
        LocalDateTime photo = datePassage(id, Inventaire.ETAT_EN_COMPTAGE);

        BigDecimal total = BigDecimal.ZERO;
        for (InventaireLigne l : lignes) {
            Map<String, Object> e = jdbc.queryForMap("SELECT type, id_depot FROM emplacement WHERE id = ?", l.getIdEmplacement());
            BigDecimal cumpJour = "DISPONIBLE".equals(e.get("type"))
                    ? stockService.getStockNetDisponible(l.getIdArticle(), (Integer) e.get("id_depot")).cump()
                    : BigDecimal.ZERO;
            BigDecimal ecart = qte4(l.getQteComptee().subtract(l.getQteTheorique()));
            l.setEcartQte(ecart);
            l.setEcartValeur(valeur(ecart, cumpJour));
            // Mouvement concurrent : solde actuel différent de la photo, ou mouvement daté après la photo
            BigDecimal soldeActuel = jdbc.queryForObject("""
                    SELECT COALESCE(sum(quantite), 0) FROM stock_solde
                    WHERE id_article = ? AND id_emplacement = ? AND id_lot IS NOT DISTINCT FROM ?""",
                    BigDecimal.class, l.getIdArticle(), l.getIdEmplacement(), l.getIdLot());
            l.setMouvementPendantComptage(soldeActuel.compareTo(l.getQteTheorique()) != 0 || (photo != null && jdbc.queryForObject("""
                    SELECT count(*) FROM mouvement_stock
                    WHERE id_article = ? AND (source = ? OR destination = ?) AND date_mouvement > ?""",
                    Integer.class, l.getIdArticle(), l.getIdEmplacement(), l.getIdEmplacement(), photo) > 0));
            ligneRepo.save(l);
            total = total.add(l.getEcartValeur().abs());
        }
        BigDecimal seuil = seuilDg();
        inv.setEcartValeurAbsolu(total.setScale(2, RoundingMode.HALF_UP));
        inv.setValidationDgRequise(total.compareTo(seuil) > 0);
        if (inv.getValidationDgRequise()) {
            changerEtat(inv, Inventaire.ETAT_EN_VALIDATION, su, "Écart " + total.toPlainString() + " Ar > seuil " + seuil.toPlainString() + " Ar : validation DG");
            int idPosteDg = politique.getEntier("poste_dg", 0);
            if (idPosteDg > 0) {
                notifications.notifierModule(autorite.utilisateursDuPosteOuDelegues(idPosteDg, MODULE), MODULE, "INVENTAIRE_A_VALIDER",
                        "L'inventaire " + inv.getReference() + " présente " + total.toPlainString() + " Ar d'écarts : votre validation est requise.",
                        "/appro/inventaires/" + inv.getId());
            }
        } else {
            changerEtat(inv, Inventaire.ETAT_RAPPROCHE, su, "Écart " + total.toPlainString() + " Ar ≤ seuil " + seuil.toPlainString() + " Ar");
        }
        return fiche(id, su);
    }

    /** Validation et clôture : génère les AJUSTEMENT_INVENTAIRE une seule fois (stock_impacte + @Version). */
    public InventaireFicheDto valider(Integer id, String commentaire, SessionUser su) {
        Inventaire inv = charger(id);
        String mention = null;
        if (Inventaire.ETAT_RAPPROCHE.equals(inv.getEtat())) {
            if (!Acces.aRole(su, Acces.RESPONSABLE_APPRO, Acces.FINANCE)) {
                // Le DG (titulaire ou délégué de poste_dg) peut aussi valider sous le seuil
                if (!estDg(su)) {
                    throw new AccesRefuseException("La validation d'un inventaire sous le seuil est réservée au ResponsableAppro, à la Finance ou au DG.");
                }
                mention = autorite.exigerTitulaireOuDelegue(politique.getEntier("poste_dg", 0), su, MODULE).mentionDelegation();
            }
        } else if (Inventaire.ETAT_EN_VALIDATION.equals(inv.getEtat())) {
            mention = autorite.exigerTitulaireOuDelegue(politique.getEntier("poste_dg", 0), su, MODULE).mentionDelegation();
        } else {
            throw new IllegalStateException("Seul un inventaire rapproché ou en validation peut être validé (état : " + inv.getEtat() + ").");
        }
        if (auteursDuComptage(inv).contains(su.getId())) {
            throw new AccesRefuseException("L'auteur du comptage ne peut pas valider son propre inventaire.");
        }
        if (Boolean.TRUE.equals(inv.getStockImpacte())) {
            throw new IllegalStateException("Les ajustements de cet inventaire ont déjà été passés.");
        }
        inv.setStockImpacte(true);
        inv.setIdUserValideur(su.getId());
        inv.setDateCloture(LocalDateTime.now());
        if (commentaire != null && !commentaire.isBlank()) inv.setCommentaire(commentaire.trim());
        invRepo.saveAndFlush(inv); // @Version : une 2e validation concurrente échoue en 409

        int nbAjustements = 0;
        for (InventaireLigne l : ligneRepo.findByIdInventaireOrderByIdAsc(id)) {
            if (l.getEcartQte() == null || l.getEcartQte().signum() == 0) continue;
            stockService.ajuster(new StockService.AjustementInventaireCmd(l.getIdArticle(), l.getIdEmplacement(), l.getIdLot(),
                    l.getEcartQte(), inv.getId(), "Inventaire " + inv.getReference(), su.getId()));
            nbAjustements++;
        }
        String etatAvant = inv.getEtat();
        inv.setEtat(Inventaire.ETAT_CLOTURE);
        invRepo.save(inv);
        histo.tracer(TYPE_ENTITE, id, etatAvant, Inventaire.ETAT_CLOTURE, su.getId(), mention,
                "Validé et clôturé : " + nbAjustements + " ajustement(s) de stock");
        return fiche(id, su);
    }

    public InventaireFicheDto annuler(Integer id, String motif, SessionUser su) {
        if (!Acces.aRole(su, Acces.RESPONSABLE_APPRO)) throw new AccesRefuseException("Seul le ResponsableAppro peut annuler un inventaire.");
        if (motif == null || motif.isBlank()) throw new IllegalArgumentException("Le motif d'annulation est obligatoire.");
        Inventaire inv = charger(id);
        if (!ETATS_ANNULABLES.contains(inv.getEtat())) {
            throw new IllegalStateException("Un inventaire à l'état " + inv.getEtat() + " ne peut plus être annulé.");
        }
        changerEtat(inv, Inventaire.ETAT_ANNULE, su, motif.trim());
        return fiche(id, su);
    }

    // ------------------------------------------------------------------ lecture

    @Transactional(readOnly = true)
    public List<InventaireResumeDto> lister(String etat, Integer idDepot, SessionUser su) {
        exigerLecteur(su);
        invRepo.flush();
        return jdbc.query("""
                SELECT i.id, i.reference, i.id_depot, d.code || ' — ' || d.libelle AS depot, i.perimetre, i.date_inventaire,
                       i.comptage_aveugle, i.etat, i.ecart_valeur_absolu, i.validation_dg_requise,
                       (SELECT count(*) FROM inventaire_ligne l WHERE l.id_inventaire = i.id) AS nb,
                       COALESCE(u.nom_complet, u.login) AS createur
                FROM inventaire i JOIN depot d ON d.id = i.id_depot JOIN "user" u ON u.id = i.id_user_createur
                WHERE (? = '' OR i.etat = ?) AND (? = 0 OR i.id_depot = ?)
                ORDER BY i.id DESC""",
                (rs, n) -> new InventaireResumeDto(rs.getInt("id"), rs.getString("reference"), rs.getInt("id_depot"),
                        rs.getString("depot"), rs.getString("perimetre"), rs.getObject("date_inventaire", LocalDate.class),
                        rs.getBoolean("comptage_aveugle"), rs.getString("etat"), rs.getBigDecimal("ecart_valeur_absolu"),
                        rs.getBoolean("validation_dg_requise"), rs.getInt("nb"), rs.getString("createur")),
                etat == null ? "" : etat, etat == null ? "" : etat, idDepot == null ? 0 : idDepot, idDepot == null ? 0 : idDepot);
    }

    @Transactional(readOnly = true)
    public InventaireFicheDto fiche(Integer id, SessionUser su) {
        exigerLecteur(su);
        invRepo.flush(); // les lectures JDBC ci-dessous doivent voir les modifications JPA de la transaction
        Inventaire inv = charger(id);
        // Comptage aveugle : la quantité théorique n'est pas montrée tant que le comptage est en cours
        boolean masque = Boolean.TRUE.equals(inv.getComptageAveugle()) && Inventaire.ETAT_EN_COMPTAGE.equals(inv.getEtat());
        List<LigneDto> lignes = jdbc.query("""
                SELECT l.*, a.sku, a.libelle AS article, um.code AS unite, e.code || ' — ' || e.libelle AS emplacement, e.type
                FROM inventaire_ligne l
                JOIN article a ON a.id = l.id_article
                JOIN unite_mesure um ON um.id = a.id_unite_base
                JOIN emplacement e ON e.id = l.id_emplacement
                WHERE l.id_inventaire = ? ORDER BY a.sku, e.code, l.id""",
                (rs, n) -> new LigneDto(rs.getInt("id"), rs.getInt("id_article"), rs.getString("sku"), rs.getString("article"),
                        rs.getString("unite"), rs.getInt("id_emplacement"), rs.getString("emplacement"), rs.getString("type"),
                        masque ? null : rs.getBigDecimal("qte_theorique"), masque ? null : rs.getBigDecimal("valeur_theorique"),
                        rs.getBigDecimal("qte_comptee"), rs.getBigDecimal("ecart_qte"), rs.getBigDecimal("ecart_valeur"),
                        rs.getBoolean("mouvement_pendant_comptage"), rs.getString("commentaire")), id);

        String etat = inv.getEtat();
        boolean gestionnaire = Acces.aRole(su, Acces.RESPONSABLE_APPRO, Acces.MAGASINIER);
        boolean auteur = auteursDuComptage(inv).contains(su.getId());
        boolean dg = estDg(su);
        boolean peutValider = !auteur && (
                (Inventaire.ETAT_RAPPROCHE.equals(etat) && (dg || Acces.aRole(su, Acces.RESPONSABLE_APPRO, Acces.FINANCE)))
                || (Inventaire.ETAT_EN_VALIDATION.equals(etat) && dg));
        ActionsDto actions = new ActionsDto(
                gestionnaire && Inventaire.ETAT_OUVERT.equals(etat),
                gestionnaire && Inventaire.ETAT_EN_COMPTAGE.equals(etat),
                gestionnaire && Inventaire.ETAT_EN_COMPTAGE.equals(etat),
                peutValider,
                Acces.aRole(su, Acces.RESPONSABLE_APPRO) && ETATS_ANNULABLES.contains(etat));

        return new InventaireFicheDto(inv.getId(), inv.getReference(), inv.getIdDepot(), libelleDepot(inv.getIdDepot()),
                inv.getPerimetre(), inv.getDateInventaire(), Boolean.TRUE.equals(inv.getComptageAveugle()), masque, etat,
                inv.getEcartValeurAbsolu(), seuilDg(), Boolean.TRUE.equals(inv.getValidationDgRequise()),
                Boolean.TRUE.equals(inv.getStockImpacte()), nomUser(inv.getIdUserCreateur()), nomUser(inv.getIdUserValideur()),
                inv.getCommentaire(), inv.getDateCloture(), lignes.size(),
                (int) lignes.stream().filter(l -> l.qteComptee() != null).count(),
                (int) lignes.stream().filter(LigneDto::mouvementPendantComptage).count(),
                lignes, historique(id), actions);
    }

    // ------------------------------------------------------------------ utilitaires

    private List<HistoDto> historique(Integer id) {
        return jdbc.query("""
                SELECT h.id, h.etat_avant, h.etat_apres, COALESCE(u.nom_complet, u.login) AS auteur, h.mention_delegation,
                       h.commentaire, h.date_action
                FROM histo_etat h LEFT JOIN "user" u ON u.id = h.id_user
                WHERE h.type_entite = ? AND h.id_entite = ? ORDER BY h.date_action DESC, h.id DESC""",
                (rs, n) -> new HistoDto(rs.getInt("id"), rs.getString("etat_avant"), rs.getString("etat_apres"), rs.getString("auteur"),
                        rs.getString("mention_delegation"), rs.getString("commentaire"),
                        rs.getObject("date_action", LocalDateTime.class)), TYPE_ENTITE, id);
    }

    /** Titulaire ou délégué (périmètre Approvisionnement) du poste désigné par poste_dg. */
    private boolean estDg(SessionUser su) {
        int idPosteDg = politique.getEntier("poste_dg", 0);
        return idPosteDg > 0 && autorite.verifierTitulaireOuDelegue(idPosteDg, su.getId(), MODULE).autorise();
    }

    private Inventaire charger(Integer id) {
        return invRepo.findById(id).orElseThrow(() -> new IllegalArgumentException("Inventaire introuvable : " + id));
    }

    private static void exigerEtat(Inventaire inv, String attendu) {
        if (!attendu.equals(inv.getEtat())) {
            throw new IllegalStateException("Action impossible : l'inventaire " + inv.getReference() + " est à l'état " + inv.getEtat() + ".");
        }
    }

    private static void exigerGestionnaire(SessionUser su) {
        if (!Acces.aRole(su, Acces.RESPONSABLE_APPRO, Acces.MAGASINIER)) {
            throw new AccesRefuseException("Action réservée au ResponsableAppro ou au Magasinier.");
        }
    }

    private static void exigerLecteur(SessionUser su) {
        if (!Acces.aRole(su, Acces.ADMIN, Acces.DG, Acces.FINANCE, Acces.RESPONSABLE_APPRO, Acces.ACHETEUR,
                Acces.MAGASINIER, Acces.CONTROLEUR_QUALITE)) {
            throw new AccesRefuseException("Consultation des inventaires réservée aux acteurs Approvisionnement.");
        }
    }

    private void changerEtat(Inventaire inv, String nouvelEtat, SessionUser su, String commentaire) {
        String avant = inv.getEtat();
        inv.setEtat(nouvelEtat);
        invRepo.saveAndFlush(inv);
        histo.tracer(TYPE_ENTITE, inv.getId(), avant, nouvelEtat, su.getId(), null, commentaire);
    }

    /** Créateur et toute personne ayant saisi un comptage (RG-INV : validation hors auteur du comptage). */
    private Set<Integer> auteursDuComptage(Inventaire inv) {
        Set<Integer> s = new HashSet<>();
        s.add(inv.getIdUserCreateur());
        histo.lister(TYPE_ENTITE, inv.getId()).stream()
                .filter(h -> ACTION_COMPTAGE.equals(h.commentaire()))
                .forEach(h -> s.add(h.idUser()));
        return s;
    }

    private LocalDateTime datePassage(Integer id, String etat) {
        return histo.lister(TYPE_ENTITE, id).stream()
                .filter(h -> etat.equals(h.etatApres()) && !etat.equals(h.etatAvant()))
                .map(HistoEtatService.HistoEtatDto::dateAction)
                .reduce((a, b) -> b).orElse(null);
    }

    private BigDecimal seuilDg() {
        int s = politique.getEntier("seuil_ecart_inventaire_dg_ar", SEUIL_DG_DEFAUT.intValue());
        return BigDecimal.valueOf(s);
    }

    private String libelleDepot(Integer idDepot) {
        return jdbc.queryForObject("SELECT code || ' — ' || libelle FROM depot WHERE id = ?", String.class, idDepot);
    }

    private String nomUser(Integer idUser) {
        if (idUser == null) return null;
        return jdbc.query("SELECT COALESCE(nom_complet, login) FROM \"user\" WHERE id = ?", rs -> rs.next() ? rs.getString(1) : null, idUser);
    }

    private static BigDecimal qte4(BigDecimal q) {
        return q.setScale(4, RoundingMode.HALF_UP);
    }

    private static BigDecimal valeur(BigDecimal qte, BigDecimal cump) {
        return qte.multiply(cump == null ? BigDecimal.ZERO : cump).setScale(2, RoundingMode.HALF_UP);
    }

    private static String propre(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String tronquer(String s) {
        return s == null || s.length() <= 255 ? s : s.substring(0, 255);
    }
}
