package s5.itu.projetgestion.service.approvisionnement.retour;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import s5.itu.projetgestion.config.Acces;
import s5.itu.projetgestion.dto.auth.SessionUser;
import s5.itu.projetgestion.err.AccesRefuseException;
import s5.itu.projetgestion.model.approvisionnement.commande.BonCommande;
import s5.itu.projetgestion.model.approvisionnement.reception.Reception;
import s5.itu.projetgestion.model.approvisionnement.reception.ReceptionLigne;
import s5.itu.projetgestion.model.approvisionnement.retour.BonRetour;
import s5.itu.projetgestion.model.approvisionnement.retour.BonRetourLigne;
import s5.itu.projetgestion.model.approvisionnement.retour.ReclamationFournisseur;
import s5.itu.projetgestion.repository.approvisionnement.commande.BonCommandeRepository;
import s5.itu.projetgestion.repository.approvisionnement.reception.ReceptionLigneRepository;
import s5.itu.projetgestion.repository.approvisionnement.reception.ReceptionRepository;
import s5.itu.projetgestion.repository.approvisionnement.retour.BonRetourLigneRepository;
import s5.itu.projetgestion.repository.approvisionnement.retour.BonRetourRepository;
import s5.itu.projetgestion.repository.approvisionnement.retour.ReclamationFournisseurRepository;
import s5.itu.projetgestion.service.approvisionnement.port.*;
import s5.itu.projetgestion.service.approvisionnement.reception.QualiteFournisseurService;
import s5.itu.projetgestion.service.approvisionnement.reception.ReceptionService;
import s5.itu.projetgestion.service.notification.NotificationService;

/**
 * Bloc A3 — bons de retour fournisseur (RG-RET-01..05) :
 * BROUILLON → VALIDE (sortie RETOUR_FOURNISSEUR depuis la quarantaine, à coût 0) → AVOIR_RECU ou REMPLACE.
 * Le reliquat du BC n'est jamais modifié par un retour (seule la quarantaine est vidée).
 */
@Service
@Transactional
public class BonRetourService {

    public static final String TYPE_RETOUR = "BON_RETOUR";
    private static final String MODULE_APPRO = "APPROVISIONNEMENT";
    private static final String[] ROLES_SAISIE = {Acces.ACHETEUR, Acces.RESPONSABLE_APPRO, Acces.MAGASINIER};

    private final BonRetourRepository repo;
    private final BonRetourLigneRepository ligneRepo;
    private final ReceptionRepository receptionRepo;
    private final ReceptionLigneRepository receptionLigneRepo;
    private final ReclamationFournisseurRepository reclamationRepo;
    private final BonCommandeRepository bcRepo;
    private final ReceptionService receptionService;
    private final QualiteFournisseurService qualite;
    private final StockService stock;
    private final ReferentielLookupPort referentiel;
    private final CompteurReferenceService compteur;
    private final HistoEtatService histo;
    private final ObjectProvider<NotificationService> notifications;
    private final JdbcTemplate jdbc;

    public BonRetourService(BonRetourRepository repo, BonRetourLigneRepository ligneRepo,
                            ReceptionRepository receptionRepo, ReceptionLigneRepository receptionLigneRepo,
                            ReclamationFournisseurRepository reclamationRepo, BonCommandeRepository bcRepo,
                            ReceptionService receptionService, QualiteFournisseurService qualite, StockService stock,
                            ReferentielLookupPort referentiel, CompteurReferenceService compteur, HistoEtatService histo,
                            ObjectProvider<NotificationService> notifications, JdbcTemplate jdbc) {
        this.repo = repo;
        this.ligneRepo = ligneRepo;
        this.receptionRepo = receptionRepo;
        this.receptionLigneRepo = receptionLigneRepo;
        this.reclamationRepo = reclamationRepo;
        this.bcRepo = bcRepo;
        this.receptionService = receptionService;
        this.qualite = qualite;
        this.stock = stock;
        this.referentiel = referentiel;
        this.compteur = compteur;
        this.histo = histo;
        this.notifications = notifications;
        this.jdbc = jdbc;
    }

    // ------------------------------------------------------------------ DTO

    public record RetourLigneRequest(Integer idReceptionLigne, BigDecimal quantite) {}

    public record RetourRequest(Integer idReception, Integer idReclamation, String suite, String motif,
                                LocalDate dateRetour, List<RetourLigneRequest> lignes) {}

    public record ValidationRequest(Integer version) {}

    public record RemplacementRequest(Integer idReceptionRemplacement) {}

    public record RetourLigneDto(Integer id, Integer idReceptionLigne, Integer idArticle, String sku, String article,
                                 String unite, BigDecimal quantite, String numeroLot) {}

    public record ActionsRetourDto(boolean peutValider, boolean peutMarquerRemplace, boolean peutMarquerAvoirRecu) {}

    public record RetourDto(Integer id, String reference, Integer idReception, String refReception, Integer idBc,
                            String refBc, Integer idReclamation, String refReclamation, Integer idTiers,
                            String fournisseur, LocalDate dateRetour, String suite, Integer idReceptionRemplacement,
                            String refReceptionRemplacement, String etat, boolean stockImpacte, String motif,
                            String auteur, Integer version, List<RetourLigneDto> lignes, ActionsRetourDto actions) {}

    public record RetourResumeDto(Integer id, String reference, String refReception, String refBc, String fournisseur,
                                  LocalDate dateRetour, String suite, String etat) {}

    public record PageDto(List<RetourResumeDto> content, int page, int size, long totalElements, int totalPages) {}

    // ------------------------------------------------------------------ Écritures

    public RetourDto creer(RetourRequest req, SessionUser su) {
        if (!Acces.aRole(su, ROLES_SAISIE)) {
            throw new AccesRefuseException("Saisie d'un bon de retour réservée à l'Acheteur, au Responsable Appro ou au Magasinier.");
        }
        if (req == null || req.idReception() == null) throw new IllegalArgumentException("La réception d'origine est obligatoire.");
        Reception r = receptionRepo.findById(req.idReception())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Réception introuvable : #" + req.idReception()));
        if (!Reception.ETAT_VALIDEE.equals(r.getEtat())) {
            throw new IllegalStateException("Retour possible uniquement depuis une réception validée.");
        }
        String suite = req.suite() == null ? "" : req.suite().trim().toUpperCase();
        if (!BonRetour.SUITE_AVOIR.equals(suite) && !BonRetour.SUITE_REMPLACEMENT.equals(suite)) {
            throw new IllegalArgumentException("Suite du retour invalide (attendus : AVOIR, REMPLACEMENT).");
        }
        if (req.motif() == null || req.motif().isBlank()) throw new IllegalArgumentException("Le motif du retour est obligatoire.");
        if (req.lignes() == null || req.lignes().isEmpty()) throw new IllegalArgumentException("Au moins une ligne de retour est requise.");
        BonCommande bc = bcRepo.findById(r.getIdBc()).orElseThrow();
        if (req.idReclamation() != null) {
            ReclamationFournisseur rec = reclamationRepo.findById(req.idReclamation())
                    .orElseThrow(() -> new IllegalArgumentException("Réclamation introuvable : #" + req.idReclamation()));
            if (!rec.getIdReception().equals(r.getId())) {
                throw new IllegalArgumentException("La réclamation " + rec.getReference() + " ne porte pas sur cette réception.");
            }
        }

        BonRetour br = new BonRetour();
        br.setReference(compteur.suivant("RET"));
        br.setIdReception(r.getId());
        br.setIdReclamation(req.idReclamation());
        br.setIdTiers(bc.getIdTiers());
        if (req.dateRetour() != null) br.setDateRetour(req.dateRetour());
        br.setSuite(suite);
        br.setEtat(BonRetour.ETAT_BROUILLON);
        br.setMotif(req.motif().trim());
        br.setIdUser(su.getId());
        br = repo.saveAndFlush(br);

        Set<Integer> vues = new HashSet<>();
        for (RetourLigneRequest lr : req.lignes()) {
            if (lr == null || lr.idReceptionLigne() == null) throw new IllegalArgumentException("Ligne de réception manquante.");
            if (!vues.add(lr.idReceptionLigne())) throw new IllegalArgumentException("Ligne #" + lr.idReceptionLigne() + " saisie deux fois.");
            if (lr.quantite() == null || lr.quantite().signum() <= 0) {
                throw new IllegalArgumentException("Les quantités retournées doivent être strictement positives.");
            }
            ReceptionLigne l = receptionLigneRepo.findById(lr.idReceptionLigne())
                    .filter(x -> x.getIdReception().equals(r.getId()))
                    .orElseThrow(() -> new IllegalArgumentException("La ligne #" + lr.idReceptionLigne()
                            + " n'appartient pas à la réception " + r.getReference() + "."));
            BigDecimal qte = lr.quantite().setScale(4, RoundingMode.HALF_UP);
            BigDecimal retournable = qualite.quantiteEnQuarantaine(l);
            if (qte.compareTo(retournable) > 0) {
                throw new IllegalArgumentException("Ligne #" + l.getId() + " : quantité retournée (" + nb(qte)
                        + ") supérieure à la quantité encore en quarantaine (" + nb(retournable) + ").");
            }
            BonRetourLigne bl = new BonRetourLigne();
            bl.setIdBonRetour(br.getId());
            bl.setIdReceptionLigne(l.getId());
            bl.setIdArticle(l.getIdArticle());
            bl.setQuantite(qte);
            bl.setNumeroLot(l.getNumeroLot());
            ligneRepo.saveAndFlush(bl);
        }
        histo.tracer(TYPE_RETOUR, br.getId(), null, BonRetour.ETAT_BROUILLON, su.getId(), null,
                suite + " — réception " + r.getReference());
        return fiche(br.getId(), su);
    }

    public RetourDto valider(Integer id, Integer versionClient, SessionUser su) {
        if (!Acces.aRole(su, ROLES_SAISIE)) {
            throw new AccesRefuseException("Validation d'un bon de retour réservée à l'Acheteur, au Responsable Appro ou au Magasinier.");
        }
        BonRetour br = charger(id);
        if (Boolean.TRUE.equals(br.getStockImpacte()) || !BonRetour.ETAT_BROUILLON.equals(br.getEtat())) {
            throw new IllegalStateException("Bon de retour " + br.getReference() + " déjà validé : le stock a déjà été impacté.");
        }
        if (versionClient != null && !versionClient.equals(br.getVersion())) {
            throw new IllegalStateException("Le bon de retour " + br.getReference() + " a été modifié entre-temps : rechargez-le.");
        }
        Reception r = receptionRepo.findById(br.getIdReception()).orElseThrow();
        List<BonRetourLigne> lignes = ligneRepo.findByIdBonRetourOrderByIdAsc(br.getId());

        // Verrou d'idempotence avant les mouvements (un 2e clic concurrent échoue sur @Version → 409)
        br.setStockImpacte(true);
        br.setEtat(BonRetour.ETAT_VALIDE);
        br = repo.saveAndFlush(br);

        Integer idQuar = null;
        String motif = "Retour " + br.getReference() + " (" + br.getSuite() + ") : " + br.getMotif();
        for (BonRetourLigne bl : lignes) {
            ReceptionLigne l = receptionLigneRepo.findById(bl.getIdReceptionLigne()).orElseThrow();
            ReferentielLookupPort.ArticleInfoDto art = referentiel.lireArticle(l.getIdArticle());
            if (!art.estStockable()) continue; // service / immobilisation : pas de stock en quarantaine
            if (idQuar == null) idQuar = receptionService.emplacement(r.getIdDepot(), ReceptionService.EMPL_QUARANTAINE);
            if ("SERIE".equals(art.tracabilite())) {
                int n = bl.getQuantite().stripTrailingZeros().intValueExact();
                for (Integer idLot : receptionService.seriesEnQuarantaine(l, idQuar, n)) {
                    stock.enregistrerSortie(new StockService.SortieStockCmd("RETOUR_FOURNISSEUR", l.getIdArticle(),
                            idQuar, idLot, BigDecimal.ONE, "BON_RETOUR", br.getId(), motif, su.getId()));
                }
            } else {
                stock.enregistrerSortie(new StockService.SortieStockCmd("RETOUR_FOURNISSEUR", l.getIdArticle(), idQuar,
                        receptionService.idLot(l, art), bl.getQuantite().multiply(receptionService.facteur(l)),
                        "BON_RETOUR", br.getId(), motif, su.getId()));
            }
        }
        histo.tracer(TYPE_RETOUR, br.getId(), BonRetour.ETAT_BROUILLON, BonRetour.ETAT_VALIDE, su.getId(), null,
                "Sortie RETOUR_FOURNISSEUR depuis la quarantaine");
        BonCommande bc = bcRepo.findById(r.getIdBc()).orElseThrow();
        NotificationService ns = notifications.getIfAvailable();
        if (ns != null && bc.getIdAcheteur() != null) {
            ns.notifierModule(bc.getIdAcheteur(), MODULE_APPRO, "RETOUR_VALIDE",
                    "Bon de retour " + br.getReference() + " validé (" + br.getSuite() + ") — BC " + bc.getReference() + ".",
                    lien(br.getId()));
        }
        return fiche(br.getId(), su);
    }

    public RetourDto marquerRemplace(Integer id, Integer idReceptionRemplacement, SessionUser su) {
        if (!Acces.aRole(su, ROLES_SAISIE)) throw new AccesRefuseException("Action réservée aux acteurs de l'approvisionnement.");
        BonRetour br = charger(id);
        if (!BonRetour.ETAT_VALIDE.equals(br.getEtat()) || !BonRetour.SUITE_REMPLACEMENT.equals(br.getSuite())) {
            throw new IllegalStateException("Seul un retour VALIDE avec suite REMPLACEMENT peut être marqué remplacé.");
        }
        if (idReceptionRemplacement == null) throw new IllegalArgumentException("La réception de remplacement est obligatoire.");
        Reception origine = receptionRepo.findById(br.getIdReception()).orElseThrow();
        Reception rempl = receptionRepo.findById(idReceptionRemplacement)
                .orElseThrow(() -> new IllegalArgumentException("Réception introuvable : #" + idReceptionRemplacement));
        if (!rempl.getIdBc().equals(origine.getIdBc()) || !Reception.ETAT_VALIDEE.equals(rempl.getEtat())
                || rempl.getId().equals(origine.getId())) {
            throw new IllegalArgumentException("La réception de remplacement doit être une autre réception VALIDEE du même BC.");
        }
        br.setIdReceptionRemplacement(rempl.getId());
        br.setEtat(BonRetour.ETAT_REMPLACE);
        repo.saveAndFlush(br);
        histo.tracer(TYPE_RETOUR, br.getId(), BonRetour.ETAT_VALIDE, BonRetour.ETAT_REMPLACE, su.getId(), null,
                "Remplacé par la réception " + rempl.getReference());
        return fiche(br.getId(), su);
    }

    /** Point d'entrée du contrat C7 (avoir QUANTITE citant le bon de retour) ou marquage manuel. */
    public RetourDto marquerAvoirRecu(Integer id, SessionUser su) {
        if (!Acces.aRole(su, Acces.FINANCE, Acces.RESPONSABLE_APPRO)) {
            throw new AccesRefuseException("Action réservée à la Finance ou au Responsable Appro.");
        }
        BonRetour br = charger(id);
        if (!BonRetour.ETAT_VALIDE.equals(br.getEtat()) || !BonRetour.SUITE_AVOIR.equals(br.getSuite())) {
            throw new IllegalStateException("Seul un retour VALIDE avec suite AVOIR peut être marqué « avoir reçu ».");
        }
        br.setEtat(BonRetour.ETAT_AVOIR_RECU);
        repo.saveAndFlush(br);
        histo.tracer(TYPE_RETOUR, br.getId(), BonRetour.ETAT_VALIDE, BonRetour.ETAT_AVOIR_RECU, su.getId(), null, null);
        return fiche(br.getId(), su);
    }

    // ------------------------------------------------------------------ Lecture

    @Transactional(readOnly = true)
    public PageDto lister(String etat, Integer idReception, String q, int page, int size) {
        int p = Math.max(0, page);
        int s = Math.min(Math.max(1, size), 100);
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        List<Object> args = new ArrayList<>();
        if (etat != null && !etat.isBlank()) { where.append(" AND br.etat = ?"); args.add(etat.trim()); }
        if (idReception != null) { where.append(" AND br.id_reception = ?"); args.add(idReception); }
        if (q != null && !q.isBlank()) {
            where.append(" AND (br.reference ILIKE ? OR r.reference ILIKE ? OR bc.reference ILIKE ? OR t.raison_sociale ILIKE ?)");
            String m = "%" + q.trim() + "%";
            args.add(m); args.add(m); args.add(m); args.add(m);
        }
        String from = """
                FROM bon_retour br JOIN reception r ON r.id = br.id_reception
                JOIN bon_commande bc ON bc.id = r.id_bc JOIN tiers t ON t.id = br.id_tiers
                """;
        Long total = jdbc.queryForObject("SELECT COUNT(*) " + from + where, Long.class, args.toArray());
        List<Object> a2 = new ArrayList<>(args);
        a2.add(s);
        a2.add((long) p * s);
        List<RetourResumeDto> contenu = jdbc.query("""
                SELECT br.id, br.reference, r.reference AS ref_r, bc.reference AS ref_bc, t.raison_sociale,
                       br.date_retour, br.suite, br.etat """ + " " + from + where
                        + " ORDER BY br.date_retour DESC, br.id DESC LIMIT ? OFFSET ?",
                (rs, i) -> new RetourResumeDto(rs.getInt(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getDate(6).toLocalDate(), rs.getString(7), rs.getString(8)), a2.toArray());
        long tot = total == null ? 0 : total;
        return new PageDto(contenu, p, s, tot, (int) ((tot + s - 1) / s));
    }

    @Transactional(readOnly = true)
    public RetourDto fiche(Integer id, SessionUser su) {
        List<RetourDto> res = jdbc.query("""
                SELECT br.*, r.reference AS ref_r, r.id_bc, bc.reference AS ref_bc, rc.reference AS ref_rec,
                       t.raison_sociale, rr.reference AS ref_rempl, COALESCE(u.nom_complet, u.login) AS auteur
                FROM bon_retour br
                JOIN reception r ON r.id = br.id_reception
                JOIN bon_commande bc ON bc.id = r.id_bc
                JOIN tiers t ON t.id = br.id_tiers
                LEFT JOIN reclamation_fournisseur rc ON rc.id = br.id_reclamation
                LEFT JOIN reception rr ON rr.id = br.id_reception_remplacement
                JOIN "user" u ON u.id = br.id_user
                WHERE br.id = ?""", (rs, i) -> new RetourDto(rs.getInt("id"), rs.getString("reference"),
                rs.getInt("id_reception"), rs.getString("ref_r"), rs.getInt("id_bc"), rs.getString("ref_bc"),
                (Integer) rs.getObject("id_reclamation"), rs.getString("ref_rec"), rs.getInt("id_tiers"),
                rs.getString("raison_sociale"), rs.getDate("date_retour").toLocalDate(), rs.getString("suite"),
                (Integer) rs.getObject("id_reception_remplacement"), rs.getString("ref_rempl"), rs.getString("etat"),
                rs.getBoolean("stock_impacte"), rs.getString("motif"), rs.getString("auteur"), rs.getInt("version"),
                List.of(), null), id);
        if (res.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Bon de retour introuvable : #" + id);
        RetourDto d = res.get(0);
        List<RetourLigneDto> lignes = jdbc.query("""
                SELECT bl.id, bl.id_reception_ligne, bl.id_article, a.sku, a.libelle, u.libelle AS unite, bl.quantite, bl.numero_lot
                FROM bon_retour_ligne bl JOIN reception_ligne rl ON rl.id = bl.id_reception_ligne
                JOIN article a ON a.id = bl.id_article JOIN unite_mesure u ON u.id = rl.id_unite
                WHERE bl.id_bon_retour = ? ORDER BY bl.id""",
                (rs, i) -> new RetourLigneDto(rs.getInt(1), rs.getInt(2), rs.getInt(3), rs.getString(4), rs.getString(5),
                        rs.getString(6), rs.getBigDecimal(7), rs.getString(8)), id);
        boolean saisie = Acces.aRole(su, ROLES_SAISIE);
        ActionsRetourDto actions = new ActionsRetourDto(
                saisie && BonRetour.ETAT_BROUILLON.equals(d.etat()),
                saisie && BonRetour.ETAT_VALIDE.equals(d.etat()) && BonRetour.SUITE_REMPLACEMENT.equals(d.suite()),
                Acces.aRole(su, Acces.FINANCE, Acces.RESPONSABLE_APPRO) && BonRetour.ETAT_VALIDE.equals(d.etat())
                        && BonRetour.SUITE_AVOIR.equals(d.suite()));
        return new RetourDto(d.id(), d.reference(), d.idReception(), d.refReception(), d.idBc(), d.refBc(),
                d.idReclamation(), d.refReclamation(), d.idTiers(), d.fournisseur(), d.dateRetour(), d.suite(),
                d.idReceptionRemplacement(), d.refReceptionRemplacement(), d.etat(), d.stockImpacte(), d.motif(),
                d.auteur(), d.version(), lignes, actions);
    }

    // ------------------------------------------------------------------ Interne

    private BonRetour charger(Integer id) {
        return repo.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Bon de retour introuvable : #" + id));
    }

    private static String nb(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }

    private static String lien(Integer id) {
        return "/appro/retours/" + id;
    }
}
