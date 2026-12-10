package s5.itu.projetgestion.service.approvisionnement.retour;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import s5.itu.projetgestion.config.Acces;
import s5.itu.projetgestion.dto.auth.SessionUser;
import s5.itu.projetgestion.err.AccesRefuseException;
import s5.itu.projetgestion.model.approvisionnement.retour.ReclamationFournisseur;
import s5.itu.projetgestion.repository.approvisionnement.retour.ReclamationFournisseurRepository;
import s5.itu.projetgestion.service.approvisionnement.port.CompteurReferenceService;
import s5.itu.projetgestion.service.approvisionnement.port.HistoEtatService;
import s5.itu.projetgestion.service.approvisionnement.reception.QualiteFournisseurService;
import s5.itu.projetgestion.service.commun.FileStorageService;
import s5.itu.projetgestion.repository.commun.TypeDocumentRepository;
import org.springframework.web.multipart.MultipartFile;

/**
 * Bloc A3 — P4 : réclamations fournisseur (RG-RET-01..02), typées DEFAUT, MAUVAISE_QUALITE, MANQUANT, AUTRE,
 * rattachées à une réception validée (et éventuellement à une de ses lignes). Cycle OUVERTE → EN_COURS → CLOTUREE.
 * Un MANQUANT doit viser une ligne où qte_bl > qte_recue ; chaque réclamation des 12 derniers mois baisse la note
 * qualité du fournisseur d'un point (recalcul immédiat). Preuve facultative (PREUVE_RECLAMATION).
 */
@Service
@Transactional
public class ReclamationService {

    public static final String PREFIXE = "RCL";
    public static final String TYPE_ENTITE = "RECLAMATION_FOURNISSEUR";
    public static final Set<String> TYPES = Set.of("DEFAUT", "MAUVAISE_QUALITE", "MANQUANT", "AUTRE");
    public static final String[] ROLES_SAISIE = {
            Acces.MAGASINIER, Acces.CONTROLEUR_QUALITE, Acces.ACHETEUR, Acces.RESPONSABLE_APPRO};

    private final ReclamationFournisseurRepository repo;
    private final JdbcTemplate jdbc;
    private final CompteurReferenceService compteur;
    private final HistoEtatService histoEtat;
    private final QualiteFournisseurService qualite;
    private final FileStorageService fileStorage;
    private final TypeDocumentRepository typeDocumentRepo;

    public ReclamationService(ReclamationFournisseurRepository repo, JdbcTemplate jdbc,
                              CompteurReferenceService compteur, HistoEtatService histoEtat,
                              QualiteFournisseurService qualite, FileStorageService fileStorage,
                              TypeDocumentRepository typeDocumentRepo) {
        this.repo = repo;
        this.jdbc = jdbc;
        this.compteur = compteur;
        this.histoEtat = histoEtat;
        this.qualite = qualite;
        this.fileStorage = fileStorage;
        this.typeDocumentRepo = typeDocumentRepo;
    }

    public record ReclamationRequest(Integer idReception, Integer idReceptionLigne, String type, String description) {}

    public record ReclamationDto(Integer id, String reference, Integer idTiers, String fournisseur, Integer idReception,
                                 String referenceReception, String referenceBc, Integer idReceptionLigne,
                                 String article, String type, String description, String statut, String auteur,
                                 LocalDateTime dateCreation, int nbRetours, Integer idDocumentPreuve,
                                 java.math.BigDecimal noteQualiteFournisseur) {}

    public record PageReclamationDto(List<ReclamationDto> content, int page, int size, long totalElements,
                                     int totalPages) {}

    public ReclamationDto creer(ReclamationRequest req, SessionUser su) {
        return creer(req, null, su);
    }

    public ReclamationDto creer(ReclamationRequest req, MultipartFile preuve, SessionUser su) {
        exigerSaisie(su);
        if (req == null || req.idReception() == null) throw new IllegalArgumentException("La réception est obligatoire.");
        String type = req.type() == null ? "" : req.type().trim().toUpperCase();
        if (!TYPES.contains(type)) {
            throw new IllegalArgumentException("Type de réclamation invalide (attendus : DEFAUT, MAUVAISE_QUALITE, MANQUANT, AUTRE).");
        }
        if (req.description() == null || req.description().isBlank()) {
            throw new IllegalArgumentException("La description de la réclamation est obligatoire.");
        }
        List<Map<String, Object>> rec = jdbc.queryForList("""
                SELECT r.reference, r.etat, bc.id_tiers FROM reception r JOIN bon_commande bc ON bc.id = r.id_bc
                WHERE r.id = ?""", req.idReception());
        if (rec.isEmpty()) throw new IllegalArgumentException("Réception introuvable : #" + req.idReception());
        if (!"VALIDEE".equals(rec.get(0).get("etat"))) {
            throw new IllegalStateException("Une réclamation ne porte que sur une réception validée ("
                    + rec.get(0).get("reference") + " est " + rec.get(0).get("etat") + ").");
        }
        if (req.idReceptionLigne() != null) {
            List<Map<String, Object>> ligne = jdbc.queryForList(
                    "SELECT qte_bl, qte_recue FROM reception_ligne WHERE id = ? AND id_reception = ?",
                    req.idReceptionLigne(), req.idReception());
            if (ligne.isEmpty()) {
                throw new IllegalArgumentException("La ligne #" + req.idReceptionLigne() + " n'appartient pas à la réception.");
            }
            if ("MANQUANT".equals(type) && ((java.math.BigDecimal) ligne.get(0).get("qte_bl"))
                    .compareTo((java.math.BigDecimal) ligne.get(0).get("qte_recue")) <= 0) {
                throw new IllegalArgumentException("Aucun manquant sur cette ligne : la quantité du BL n'excède pas la quantité reçue.");
            }
        } else if ("MANQUANT".equals(type)) {
            throw new IllegalArgumentException("Une réclamation MANQUANT doit viser une ligne de réception.");
        }
        ReclamationFournisseur r = new ReclamationFournisseur();
        r.setReference(compteur.suivant(PREFIXE));
        r.setIdTiers((Integer) rec.get(0).get("id_tiers"));
        r.setIdReception(req.idReception());
        r.setIdReceptionLigne(req.idReceptionLigne());
        r.setType(type);
        r.setDescription(req.description().trim());
        r.setIdUser(su.getId());
        if (preuve != null && !preuve.isEmpty()) {
            Integer idType = typeDocumentRepo.findByLibelle("PREUVE_RECLAMATION")
                    .orElseThrow(() -> new IllegalStateException("Type de document introuvable : PREUVE_RECLAMATION")).getId();
            r.setIdDocumentPreuve(fileStorage.saveUpload(preuve, idType).getId());
        }
        r = repo.saveAndFlush(r);
        histoEtat.tracer(TYPE_ENTITE, r.getId(), null, r.getStatut(), su.getId(), null, type);
        qualite.recalculerNoteQualite(r.getIdTiers());
        return lire(r.getId());
    }

    /** OUVERTE → EN_COURS → CLOTUREE (pas de retour arrière ; une réclamation clôturée est figée). */
    public ReclamationDto changerStatut(Integer id, String statut, String commentaire, SessionUser su) {
        exigerSaisie(su);
        ReclamationFournisseur r = repo.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Réclamation introuvable : #" + id));
        String cible = statut == null ? "" : statut.trim().toUpperCase();
        int rangAvant = rang(r.getStatut());
        int rangApres = rang(cible);
        if (rangApres < 0) throw new IllegalArgumentException("Statut invalide : " + statut);
        if (rangApres <= rangAvant) {
            throw new IllegalStateException("La réclamation " + r.getReference() + " est déjà " + r.getStatut() + ".");
        }
        String avant = r.getStatut();
        r.setStatut(cible);
        repo.saveAndFlush(r);
        histoEtat.tracer(TYPE_ENTITE, id, avant, cible, su.getId(), null,
                commentaire == null || commentaire.isBlank() ? null : commentaire.trim());
        return lire(id);
    }

    /** Appelé par BonRetourService : un bon de retour validé fait passer la réclamation OUVERTE en EN_COURS. */
    void prendreEnCharge(Integer id, Integer idUser, String refRetour) {
        int n = jdbc.update("UPDATE reclamation_fournisseur SET statut = 'EN_COURS' WHERE id = ? AND statut = 'OUVERTE'", id);
        if (n > 0) histoEtat.tracer(TYPE_ENTITE, id, "OUVERTE", "EN_COURS", idUser, null, "Bon de retour " + refRetour);
    }

    // ------------------------------------------------------------------ Lecture

    private static final String SELECT = """
            SELECT rc.id, rc.reference, rc.id_tiers, t.raison_sociale, rc.id_reception, r.reference AS ref_rec,
                   bc.reference AS ref_bc, rc.id_reception_ligne, a.libelle AS article, rc.type, rc.description,
                   rc.statut, COALESCE(u.nom_complet, u.login) AS auteur, rc.date_creation,
                   (SELECT COUNT(*) FROM bon_retour br WHERE br.id_reclamation = rc.id) AS nb_retours,
                   rc.id_document_preuve, t.note_qualite
            FROM reclamation_fournisseur rc
            JOIN tiers t ON t.id = rc.id_tiers
            JOIN reception r ON r.id = rc.id_reception
            JOIN bon_commande bc ON bc.id = r.id_bc
            JOIN "user" u ON u.id = rc.id_user
            LEFT JOIN reception_ligne rl ON rl.id = rc.id_reception_ligne
            LEFT JOIN article a ON a.id = rl.id_article
            """;

    @Transactional(readOnly = true)
    public PageReclamationDto lister(String statut, String type, Integer idTiers, Integer idReception, String q,
                                     int page, int size) {
        int p = Math.max(0, page);
        int s = Math.min(Math.max(1, size), 100);
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        List<Object> args = new ArrayList<>();
        if (statut != null && !statut.isBlank()) { where.append(" AND rc.statut = ?"); args.add(statut.trim()); }
        if (type != null && !type.isBlank()) { where.append(" AND rc.type = ?"); args.add(type.trim()); }
        if (idTiers != null) { where.append(" AND rc.id_tiers = ?"); args.add(idTiers); }
        if (idReception != null) { where.append(" AND rc.id_reception = ?"); args.add(idReception); }
        if (q != null && !q.isBlank()) {
            where.append(" AND (rc.reference ILIKE ? OR r.reference ILIKE ? OR bc.reference ILIKE ? OR t.raison_sociale ILIKE ?"
                    + " OR rc.description ILIKE ?)");
            String m = "%" + q.trim() + "%";
            for (int i = 0; i < 5; i++) args.add(m);
        }
        Long total = jdbc.queryForObject("""
                SELECT COUNT(*) FROM reclamation_fournisseur rc JOIN tiers t ON t.id = rc.id_tiers
                JOIN reception r ON r.id = rc.id_reception JOIN bon_commande bc ON bc.id = r.id_bc""" + where,
                Long.class, args.toArray());
        List<Object> a = new ArrayList<>(args);
        a.add(s);
        a.add((long) p * s);
        List<ReclamationDto> contenu = jdbc.query(SELECT + where + " ORDER BY rc.date_creation DESC, rc.id DESC LIMIT ? OFFSET ?",
                (rs, i) -> dto(rs), a.toArray());
        long tot = total == null ? 0 : total;
        return new PageReclamationDto(contenu, p, s, tot, (int) ((tot + s - 1) / s));
    }

    @Transactional(readOnly = true)
    public ReclamationDto lire(Integer id) {
        List<ReclamationDto> r = jdbc.query(SELECT + " WHERE rc.id = ?", (rs, i) -> dto(rs), id);
        if (r.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Réclamation introuvable : #" + id);
        return r.get(0);
    }

    private static int rang(String statut) {
        return switch (statut) {
            case ReclamationFournisseur.STATUT_OUVERTE -> 0;
            case ReclamationFournisseur.STATUT_EN_COURS -> 1;
            case ReclamationFournisseur.STATUT_CLOTUREE -> 2;
            default -> -1;
        };
    }

    private static void exigerSaisie(SessionUser su) {
        if (su == null || !Acces.aRole(su, ROLES_SAISIE)) {
            throw new AccesRefuseException("Vous n'êtes pas habilité à gérer les réclamations fournisseur.");
        }
    }

    private static ReclamationDto dto(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new ReclamationDto(rs.getInt("id"), rs.getString("reference"), rs.getInt("id_tiers"),
                rs.getString("raison_sociale"), rs.getInt("id_reception"), rs.getString("ref_rec"),
                rs.getString("ref_bc"), (Integer) rs.getObject("id_reception_ligne"), rs.getString("article"),
                rs.getString("type"), rs.getString("description"), rs.getString("statut"), rs.getString("auteur"),
                rs.getTimestamp("date_creation").toLocalDateTime(), rs.getInt("nb_retours"),
                (Integer) rs.getObject("id_document_preuve"), rs.getBigDecimal("note_qualite"));
    }
}
