package s5.itu.projetgestion.service.approvisionnement.retour;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import s5.itu.projetgestion.config.Acces;
import s5.itu.projetgestion.dto.auth.SessionUser;
import s5.itu.projetgestion.err.AccesRefuseException;
import s5.itu.projetgestion.model.approvisionnement.demande.DemandeAchat;
import s5.itu.projetgestion.repository.commun.TypeDocumentRepository;
import s5.itu.projetgestion.service.approvisionnement.demande.DemandeAchatService;
import s5.itu.projetgestion.service.approvisionnement.port.CompteurReferenceService;
import s5.itu.projetgestion.service.approvisionnement.port.HistoEtatService;
import s5.itu.projetgestion.service.approvisionnement.port.ReferentielLookupPort;
import s5.itu.projetgestion.service.approvisionnement.port.StockService;
import s5.itu.projetgestion.service.commun.FileStorageService;
import s5.itu.projetgestion.service.notification.NotificationService;

/**
 * Défaut découvert par le demandeur après avoir été servi.
 * <ol>
 *   <li>Le demandeur signale le défaut sur une ligne de sa DA (quantité ≤ servie − déjà signalée) : SIGNALE.</li>
 *   <li>Le service Appro le classe sans suite (CLASSE) ou réintègre l'article rapporté (REINTEGRE) :
 *       entrée RETOUR_INTERNE en QUARANTAINE à coût nul (RG-STK-05) et besoin du demandeur rouvert.</li>
 *   <li>Rattaché à une ligne de réception, l'article réintégré s'ajoute à sa quarantaine
 *       ({@code reception_ligne.qte_reintegree}) : réclamation puis bon de retour, comme un refus à réception.
 *       Sans réception, il ne peut qu'être mis au rebut depuis la quarantaine.</li>
 * </ol>
 */
@Service
@Transactional
public class SignalementDefautService {

    public static final String TYPE_ENTITE = "SIGNALEMENT_DEFAUT";
    public static final String STATUT_SIGNALE = "SIGNALE";
    public static final String STATUT_REINTEGRE = "REINTEGRE";
    public static final String STATUT_CLASSE = "CLASSE";
    private static final String PREFIXE = "SD";
    private static final String MODULE_APPRO = "APPROVISIONNEMENT";
    private static final String LIEN_APPRO = "/appro/reclamations?vue=defauts";

    /** Traitement par le service Appro (mêmes rôles que les réclamations fournisseur). */
    public static final String[] ROLES_TRAITEMENT = ReclamationService.ROLES_SAISIE;
    public static final String[] ROLES_LECTURE = {
            Acces.MAGASINIER, Acces.CONTROLEUR_QUALITE, Acces.ACHETEUR, Acces.RESPONSABLE_APPRO, Acces.DG, Acces.ADMIN};

    public record SignalementRequest(BigDecimal quantite, String description) {}

    /** {@code idReceptionLigne} facultatif ; {@code reclamer} ouvre une réclamation DEFAUT sur cette ligne de réception. */
    public record ReintegrationRequest(Integer idReceptionLigne, Boolean reclamer, String commentaire) {}

    public record ClassementRequest(String motif) {}

    public record SignalementDto(Integer id, String reference, Integer idDa, String referenceDa, Integer idDaLigne,
                                 Integer idArticle, String sku, String article, String uniteBase, BigDecimal quantite,
                                 String description, Integer idDocumentPreuve, String statut, String demandeur,
                                 LocalDateTime dateSignalement, String traitePar, LocalDateTime dateTraitement,
                                 String commentaireTraitement, Integer idReception, String referenceReception) {}

    public record PageSignalementDto(List<SignalementDto> content, int page, int size, long totalElements, int totalPages) {}

    /** Ligne de réception à laquelle rattacher l'article réintégré (celles du BC de la DA d'abord). */
    public record OrigineCandidateDto(Integer idReceptionLigne, Integer idReception, String referenceReception,
                                      String referenceBc, String fournisseur, LocalDate dateReception, String unite,
                                      BigDecimal facteur, String numeroLot, boolean lieeALaDemande) {}

    private final JdbcTemplate jdbc;
    private final DemandeAchatService demandes;
    private final StockService stock;
    private final ReferentielLookupPort referentiel;
    private final CompteurReferenceService compteur;
    private final HistoEtatService histoEtat;
    private final ReclamationService reclamations;
    private final FileStorageService fileStorage;
    private final TypeDocumentRepository typeDocumentRepo;
    private final ObjectProvider<NotificationService> notifications;

    public SignalementDefautService(JdbcTemplate jdbc, DemandeAchatService demandes, StockService stock,
                                    ReferentielLookupPort referentiel, CompteurReferenceService compteur,
                                    HistoEtatService histoEtat, ReclamationService reclamations,
                                    FileStorageService fileStorage, TypeDocumentRepository typeDocumentRepo,
                                    ObjectProvider<NotificationService> notifications) {
        this.jdbc = jdbc;
        this.demandes = demandes;
        this.stock = stock;
        this.referentiel = referentiel;
        this.compteur = compteur;
        this.histoEtat = histoEtat;
        this.reclamations = reclamations;
        this.fileStorage = fileStorage;
        this.typeDocumentRepo = typeDocumentRepo;
        this.notifications = notifications;
    }

    // ------------------------------------------------------------------ Signalement (demandeur)

    public SignalementDto signaler(Integer idDa, Integer idLigne, SignalementRequest req, MultipartFile preuve, SessionUser su) {
        DemandeAchat da = demandes.chargerPourLecture(idDa, su);
        if (!su.getId().equals(da.getIdDemandeur())) {
            throw new AccesRefuseException("Seul le demandeur peut signaler un défaut sur sa demande d'achat.");
        }
        if (req == null || req.quantite() == null || req.quantite().signum() <= 0) {
            throw new IllegalArgumentException("La quantité défectueuse doit être strictement positive.");
        }
        if (req.description() == null || req.description().isBlank()) {
            throw new IllegalArgumentException("Décrivez le défaut constaté.");
        }
        List<Map<String, Object>> lignes = jdbc.queryForList(
                "SELECT id, id_da, qte_servie_stock FROM demande_achat_ligne WHERE id = ? FOR UPDATE", idLigne);
        if (lignes.isEmpty() || !idDa.equals(lignes.get(0).get("id_da"))) {
            throw new IllegalArgumentException("La ligne #" + idLigne + " n'appartient pas à la demande " + da.getReference() + ".");
        }
        BigDecimal qte = q4(req.quantite());
        BigDecimal servie = (BigDecimal) lignes.get(0).get("qte_servie_stock");
        BigDecimal dejaSignale = jdbc.queryForObject(
                "SELECT COALESCE(SUM(quantite), 0) FROM signalement_defaut WHERE id_da_ligne = ? AND statut = 'SIGNALE'",
                BigDecimal.class, idLigne);
        BigDecimal signalable = servie.subtract(dejaSignale).max(BigDecimal.ZERO);
        if (qte.compareTo(signalable) > 0) {
            throw new IllegalArgumentException(signalable.signum() == 0
                    ? "Aucune quantité ne peut être signalée : rien ne vous a encore été remis sur cette ligne (ou tout est déjà signalé)."
                    : "Vous ne pouvez signaler que ce qui vous a été remis : " + plain(signalable) + " au plus sur cette ligne.");
        }
        Integer idDoc = null;
        if (preuve != null && !preuve.isEmpty()) {
            Integer idType = typeDocumentRepo.findByLibelle("PREUVE_RECLAMATION")
                    .orElseThrow(() -> new IllegalStateException("Type de document introuvable : PREUVE_RECLAMATION")).getId();
            idDoc = fileStorage.saveUpload(preuve, idType).getId();
        }
        String reference = compteur.suivant(PREFIXE);
        Integer id = jdbc.queryForObject("""
                INSERT INTO signalement_defaut (reference, id_da_ligne, quantite, description, id_document_preuve, id_user)
                VALUES (?, ?, ?, ?, ?, ?) RETURNING id""", Integer.class,
                reference, idLigne, qte, req.description().trim(), idDoc, su.getId());
        histoEtat.tracer(TYPE_ENTITE, id, null, STATUT_SIGNALE, su.getId(), null, req.description().trim());
        SignalementDto dto = lire(id);
        notifierAppro("DEFAUT_SIGNALE", "Défaut signalé par " + dto.demandeur() + " sur " + da.getReference() + " : "
                + plain(qte) + " " + dto.uniteBase() + " de " + dto.article() + " (" + reference + ").");
        return dto;
    }

    // ------------------------------------------------------------------ Traitement (service Appro)

    public SignalementDto classer(Integer id, ClassementRequest req, SessionUser su) {
        exigerTraitement(su);
        if (req == null || req.motif() == null || req.motif().isBlank()) {
            throw new IllegalArgumentException("Le motif du classement sans suite est obligatoire.");
        }
        verrouillerSignale(id);
        jdbc.update("""
                UPDATE signalement_defaut SET statut = 'CLASSE', id_user_traitement = ?, date_traitement = now(),
                       commentaire_traitement = ? WHERE id = ?""", su.getId(), req.motif().trim(), id);
        histoEtat.tracer(TYPE_ENTITE, id, STATUT_SIGNALE, STATUT_CLASSE, su.getId(), null, req.motif().trim());
        SignalementDto dto = lire(id);
        notifierDemandeur(id, "DEFAUT_CLASSE", "Votre signalement " + dto.reference() + " (" + dto.article()
                + ") a été classé sans suite : " + req.motif().trim(), dto.idDa());
        return dto;
    }

    public SignalementDto reintegrer(Integer id, ReintegrationRequest req, SessionUser su) {
        exigerTraitement(su);
        Map<String, Object> sd = verrouillerSignale(id);
        Integer idLigneDa = (Integer) sd.get("id_da_ligne");
        BigDecimal qte = (BigDecimal) sd.get("quantite");
        Map<String, Object> ligne = jdbc.queryForMap("""
                SELECT dal.id_article, da.id AS id_da, da.reference, da.id_depot_cible
                FROM demande_achat_ligne dal JOIN demande_achat da ON da.id = dal.id_da WHERE dal.id = ?""", idLigneDa);
        Integer idArticle = (Integer) ligne.get("id_article");
        Integer idReceptionLigne = req == null ? null : req.idReceptionLigne();
        boolean reclamer = req != null && Boolean.TRUE.equals(req.reclamer());
        if (reclamer && idReceptionLigne == null) {
            throw new IllegalArgumentException("Choisissez la réception d'origine pour ouvrir une réclamation fournisseur.");
        }

        Integer idDepot;
        Integer idReception = null;
        BigDecimal qteAchat = null;
        if (idReceptionLigne != null) {
            List<Map<String, Object>> rls = jdbc.queryForList("""
                    SELECT rl.id_article, rl.id_unite, rl.id_reception, r.etat, r.id_depot, r.reference
                    FROM reception_ligne rl JOIN reception r ON r.id = rl.id_reception
                    WHERE rl.id = ? FOR UPDATE OF rl""", idReceptionLigne);
            if (rls.isEmpty()) throw new IllegalArgumentException("Ligne de réception introuvable : #" + idReceptionLigne);
            Map<String, Object> rl = rls.get(0);
            if (!idArticle.equals(rl.get("id_article"))) {
                throw new IllegalArgumentException("La réception " + rl.get("reference") + " ne porte pas sur cet article.");
            }
            if (!"VALIDEE".equals(rl.get("etat"))) {
                throw new IllegalStateException("La réception " + rl.get("reference") + " n'est pas validée.");
            }
            BigDecimal facteur = referentiel.facteurConversion(idArticle, (Integer) rl.get("id_unite"));
            qteAchat = qte.divide(facteur, 4, RoundingMode.HALF_UP);
            if (qteAchat.multiply(facteur).compareTo(qte) != 0) {
                throw new IllegalArgumentException("La quantité signalée (" + plain(qte) + ") ne correspond pas à un nombre exact "
                        + "d'unités d'achat de la réception " + rl.get("reference") + " : réintégrez-la sans réception d'origine.");
            }
            idDepot = (Integer) rl.get("id_depot");
            idReception = (Integer) rl.get("id_reception");
        } else {
            idDepot = depotDeService(idLigneDa, (Integer) ligne.get("id_depot_cible"));
        }

        Integer idMouvement = stock.enregistrerEntree(new StockService.EntreeStockCmd(
                "RETOUR_INTERNE", idArticle, emplacementQuarantaine(idDepot), null, qte, BigDecimal.ZERO,
                TYPE_ENTITE, id, "Défaut " + sd.get("reference") + " rapporté (" + ligne.get("reference") + ")", su.getId()));
        if (idReceptionLigne != null) {
            jdbc.update("UPDATE reception_ligne SET qte_reintegree = qte_reintegree + ? WHERE id = ?", qteAchat, idReceptionLigne);
        }
        demandes.reouvrirBesoinApresDefaut(idLigneDa, qte, su.getId(), (String) sd.get("reference"));

        String commentaire = req == null || req.commentaire() == null || req.commentaire().isBlank() ? null : req.commentaire().trim();
        if (reclamer) {
            var rc = reclamations.creer(new ReclamationService.ReclamationRequest(idReception, idReceptionLigne, "DEFAUT",
                    "Défaut signalé par le demandeur (" + sd.get("reference") + ") : " + sd.get("description")), su);
            commentaire = (commentaire == null ? "" : commentaire + " — ") + "Réclamation " + rc.reference();
        }
        jdbc.update("""
                UPDATE signalement_defaut SET statut = 'REINTEGRE', id_user_traitement = ?, date_traitement = now(),
                       commentaire_traitement = ?, id_reception_ligne = ?, id_mouvement = ? WHERE id = ?""",
                su.getId(), commentaire, idReceptionLigne, idMouvement, id);
        histoEtat.tracer(TYPE_ENTITE, id, STATUT_SIGNALE, STATUT_REINTEGRE, su.getId(), null,
                "Réintégré en quarantaine" + (commentaire == null ? "" : " — " + commentaire));
        SignalementDto dto = lire(id);
        notifierDemandeur(id, "DEFAUT_REINTEGRE", "Votre signalement " + dto.reference() + " (" + dto.article()
                + ") est pris en compte : l'article est repris et votre besoin est rouvert pour vous le remplacer.", dto.idDa());
        return dto;
    }

    // ------------------------------------------------------------------ Lecture

    @Transactional(readOnly = true)
    public SignalementDto lire(Integer id) {
        List<SignalementDto> l = jdbc.query(SELECT + " WHERE sd.id = ?", (rs, i) -> map(rs), id);
        if (l.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Signalement introuvable : #" + id);
        return l.get(0);
    }

    /** Signalements d'une DA : visibles par qui peut consulter la DA. */
    @Transactional(readOnly = true)
    public List<SignalementDto> parDemande(Integer idDa, SessionUser su) {
        demandes.chargerPourLecture(idDa, su);
        return jdbc.query(SELECT + " WHERE da.id = ? ORDER BY sd.date_signalement DESC, sd.id DESC", (rs, i) -> map(rs), idDa);
    }

    @Transactional(readOnly = true)
    public PageSignalementDto lister(String statut, String q, int page, int size) {
        int p = Math.max(page, 0);
        int s = Math.min(Math.max(size, 1), 100);
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        List<Object> args = new ArrayList<>();
        if (statut != null && !statut.isBlank()) { where.append(" AND sd.statut = ?"); args.add(statut.trim()); }
        if (q != null && !q.isBlank()) {
            where.append(" AND (sd.reference ILIKE ? OR da.reference ILIKE ? OR a.sku ILIKE ? OR a.libelle ILIKE ?)");
            String like = "%" + q.trim() + "%";
            for (int i = 0; i < 4; i++) args.add(like);
        }
        long total = jdbc.queryForObject("SELECT COUNT(*)\n" + FROM + where, Long.class, args.toArray());
        List<Object> argsPage = new ArrayList<>(args);
        argsPage.add(s);
        argsPage.add(p * s);
        List<SignalementDto> contenu = jdbc.query(SELECT + where + "\n"
                + " ORDER BY (sd.statut = 'SIGNALE') DESC, sd.date_signalement DESC, sd.id DESC LIMIT ? OFFSET ?",
                (rs, i) -> map(rs), argsPage.toArray());
        return new PageSignalementDto(contenu, p, s, total, (int) ((total + s - 1) / s));
    }

    /** Réceptions validées de l'article, celles du BC de la DA en premier (traçabilité de l'origine). */
    @Transactional(readOnly = true)
    public List<OrigineCandidateDto> originesPossibles(Integer id) {
        SignalementDto sd = lire(id);
        return jdbc.query("""
                SELECT rl.id AS id_rl, r.id AS id_r, r.reference AS ref_r, bc.reference AS ref_bc, t.raison_sociale,
                       r.date_reception, rl.id_unite, um.libelle AS unite, rl.numero_lot,
                       (bcl.id_da_ligne IS NOT DISTINCT FROM ?) AS liee
                FROM reception_ligne rl
                JOIN reception r ON r.id = rl.id_reception
                JOIN bon_commande_ligne bcl ON bcl.id = rl.id_bc_ligne
                JOIN bon_commande bc ON bc.id = r.id_bc
                JOIN tiers t ON t.id = bc.id_tiers
                JOIN unite_mesure um ON um.id = rl.id_unite
                WHERE rl.id_article = ? AND r.etat = 'VALIDEE'
                ORDER BY liee DESC, r.date_reception DESC, r.id DESC LIMIT 20""", (rs, i) -> new OrigineCandidateDto(
                rs.getInt("id_rl"), rs.getInt("id_r"), rs.getString("ref_r"), rs.getString("ref_bc"),
                rs.getString("raison_sociale"), rs.getDate("date_reception") == null ? null : rs.getDate("date_reception").toLocalDate(),
                rs.getString("unite"), referentiel.facteurConversion(sd.idArticle(), rs.getInt("id_unite")),
                rs.getString("numero_lot"), rs.getBoolean("liee")), sd.idDaLigne(), sd.idArticle());
    }

    // ------------------------------------------------------------------ Interne

    private static final String FROM = """
             FROM signalement_defaut sd
             JOIN demande_achat_ligne dal ON dal.id = sd.id_da_ligne
             JOIN demande_achat da ON da.id = dal.id_da
             JOIN article a ON a.id = dal.id_article
             JOIN unite_mesure ub ON ub.id = a.id_unite_base
             JOIN "user" u ON u.id = sd.id_user
             LEFT JOIN "user" ut ON ut.id = sd.id_user_traitement
             LEFT JOIN reception_ligne rl ON rl.id = sd.id_reception_ligne
             LEFT JOIN reception r ON r.id = rl.id_reception""";

    private static final String SELECT = """
            SELECT sd.id, sd.reference, da.id AS id_da, da.reference AS ref_da, sd.id_da_ligne, a.id AS id_article, a.sku,
                   a.libelle, ub.libelle AS unite_base, sd.quantite, sd.description, sd.id_document_preuve, sd.statut,
                   COALESCE(u.nom_complet, u.login) AS demandeur, sd.date_signalement,
                   COALESCE(ut.nom_complet, ut.login) AS traite_par, sd.date_traitement, sd.commentaire_traitement,
                   r.id AS id_reception, r.reference AS ref_reception
            """ + FROM;

    private static SignalementDto map(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new SignalementDto(rs.getInt("id"), rs.getString("reference"), rs.getInt("id_da"), rs.getString("ref_da"),
                rs.getInt("id_da_ligne"), rs.getInt("id_article"), rs.getString("sku"), rs.getString("libelle"),
                rs.getString("unite_base"), rs.getBigDecimal("quantite"), rs.getString("description"),
                (Integer) rs.getObject("id_document_preuve"), rs.getString("statut"), rs.getString("demandeur"),
                ts(rs.getTimestamp("date_signalement")), rs.getString("traite_par"), ts(rs.getTimestamp("date_traitement")),
                rs.getString("commentaire_traitement"), (Integer) rs.getObject("id_reception"), rs.getString("ref_reception"));
    }

    private Map<String, Object> verrouillerSignale(Integer id) {
        List<Map<String, Object>> l = jdbc.queryForList(
                "SELECT id, reference, id_da_ligne, quantite, description, statut FROM signalement_defaut WHERE id = ? FOR UPDATE", id);
        if (l.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Signalement introuvable : #" + id);
        if (!STATUT_SIGNALE.equals(l.get(0).get("statut"))) {
            throw new IllegalStateException("Le signalement " + l.get(0).get("reference") + " a déjà été traité.");
        }
        return l.get(0);
    }

    /** Dépôt d'où l'article a été remis au demandeur (dernière sortie de la ligne), à défaut le dépôt cible de la DA. */
    private Integer depotDeService(Integer idLigneDa, Integer idDepotCible) {
        List<Integer> depots = jdbc.queryForList("""
                SELECT e.id_depot FROM mouvement_stock m JOIN emplacement e ON e.id = m.source
                WHERE m.type = 'SORTIE_INTERNE' AND m.type_origine = 'DEMANDE_ACHAT' AND m.id_origine = ?
                ORDER BY m.id DESC LIMIT 1""", Integer.class, idLigneDa);
        if (!depots.isEmpty()) return depots.get(0);
        if (idDepotCible != null) return idDepotCible;
        throw new IllegalStateException("Impossible de déterminer le dépôt de réintégration : choisissez une réception d'origine.");
    }

    private Integer emplacementQuarantaine(Integer idDepot) {
        List<Integer> ids = jdbc.queryForList(
                "SELECT id FROM emplacement WHERE id_depot = ? AND type = 'QUARANTAINE' AND actif = true ORDER BY id",
                Integer.class, idDepot);
        if (ids.isEmpty()) throw new IllegalStateException("Le dépôt n'a aucun emplacement QUARANTAINE actif.");
        return ids.get(0);
    }

    private void notifierAppro(String type, String message) {
        NotificationService n = notifications.getIfAvailable();
        if (n == null) return;
        for (String role : new String[]{Acces.MAGASINIER, Acces.ACHETEUR, Acces.RESPONSABLE_APPRO}) {
            n.notifierRoleModule(role, MODULE_APPRO, type, message, LIEN_APPRO);
        }
    }

    private void notifierDemandeur(Integer id, String type, String message, Integer idDa) {
        NotificationService n = notifications.getIfAvailable();
        if (n == null) return;
        Integer idUser = jdbc.queryForObject("SELECT id_user FROM signalement_defaut WHERE id = ?", Integer.class, id);
        n.notifierModule(idUser, MODULE_APPRO, type, message, "/appro/demandes/" + idDa);
    }

    private static void exigerTraitement(SessionUser su) {
        if (su == null || !Acces.aRole(su, ROLES_TRAITEMENT)) {
            throw new AccesRefuseException("Traitement des défauts signalés réservé au service Appro.");
        }
    }

    private static BigDecimal q4(BigDecimal v) {
        return v.setScale(4, RoundingMode.HALF_UP);
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }

    private static LocalDateTime ts(java.sql.Timestamp t) {
        return t == null ? null : t.toLocalDateTime();
    }
}
