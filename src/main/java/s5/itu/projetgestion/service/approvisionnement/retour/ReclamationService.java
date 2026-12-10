package s5.itu.projetgestion.service.approvisionnement.retour;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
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
import s5.itu.projetgestion.model.approvisionnement.commande.BonCommande;
import s5.itu.projetgestion.model.approvisionnement.reception.Reception;
import s5.itu.projetgestion.model.approvisionnement.reception.ReceptionLigne;
import s5.itu.projetgestion.model.approvisionnement.retour.ReclamationFournisseur;
import s5.itu.projetgestion.model.commun.TypeDocument;
import s5.itu.projetgestion.repository.approvisionnement.commande.BonCommandeRepository;
import s5.itu.projetgestion.repository.approvisionnement.reception.ReceptionLigneRepository;
import s5.itu.projetgestion.repository.approvisionnement.reception.ReceptionRepository;
import s5.itu.projetgestion.repository.approvisionnement.retour.ReclamationFournisseurRepository;
import s5.itu.projetgestion.repository.commun.TypeDocumentRepository;
import s5.itu.projetgestion.service.approvisionnement.port.CompteurReferenceService;
import s5.itu.projetgestion.service.approvisionnement.port.HistoEtatService;
import s5.itu.projetgestion.service.approvisionnement.reception.QualiteFournisseurService;
import s5.itu.projetgestion.service.commun.FileStorageService;
import s5.itu.projetgestion.service.notification.NotificationService;

/**
 * Bloc A3 — réclamations fournisseur (DEFAUT, MAUVAISE_QUALITE, MANQUANT, AUTRE) sur une réception validée.
 * Chaque réclamation des 12 derniers mois baisse la note qualité du fournisseur d'un point.
 */
@Service
@Transactional
public class ReclamationService {

    public static final String TYPE_RECLAMATION = "RECLAMATION_FOURNISSEUR";
    private static final String MODULE_APPRO = "APPROVISIONNEMENT";
    private static final String TYPE_DOC_PREUVE = "PREUVE_RECLAMATION";
    private static final Set<String> TYPES = Set.of("DEFAUT", "MAUVAISE_QUALITE", "MANQUANT", "AUTRE");

    private final ReclamationFournisseurRepository repo;
    private final ReceptionRepository receptionRepo;
    private final ReceptionLigneRepository receptionLigneRepo;
    private final BonCommandeRepository bcRepo;
    private final QualiteFournisseurService qualite;
    private final CompteurReferenceService compteur;
    private final HistoEtatService histo;
    private final ObjectProvider<NotificationService> notifications;
    private final FileStorageService fileStorage;
    private final TypeDocumentRepository typeDocumentRepo;
    private final JdbcTemplate jdbc;

    public ReclamationService(ReclamationFournisseurRepository repo, ReceptionRepository receptionRepo,
                              ReceptionLigneRepository receptionLigneRepo, BonCommandeRepository bcRepo,
                              QualiteFournisseurService qualite, CompteurReferenceService compteur,
                              HistoEtatService histo, ObjectProvider<NotificationService> notifications,
                              FileStorageService fileStorage, TypeDocumentRepository typeDocumentRepo,
                              JdbcTemplate jdbc) {
        this.repo = repo;
        this.receptionRepo = receptionRepo;
        this.receptionLigneRepo = receptionLigneRepo;
        this.bcRepo = bcRepo;
        this.qualite = qualite;
        this.compteur = compteur;
        this.histo = histo;
        this.notifications = notifications;
        this.fileStorage = fileStorage;
        this.typeDocumentRepo = typeDocumentRepo;
        this.jdbc = jdbc;
    }

    public record ReclamationRequest(Integer idReception, Integer idReceptionLigne, String type, String description) {}

    public record StatutRequest(String statut, String commentaire) {}

    public record ReclamationDto(Integer id, String reference, Integer idTiers, String fournisseur, Integer idReception,
                                 String refReception, Integer idReceptionLigne, String article, String type,
                                 String description, Integer idDocumentPreuve, String statut, String auteur,
                                 LocalDateTime dateCreation, BigDecimal noteQualiteFournisseur) {}

    public ReclamationDto creer(ReclamationRequest req, MultipartFile preuve, SessionUser su) {
        if (!Acces.aRole(su, Acces.ACHETEUR, Acces.RESPONSABLE_APPRO, Acces.MAGASINIER, Acces.CONTROLEUR_QUALITE)) {
            throw new AccesRefuseException("Réclamation réservée aux acteurs de l'approvisionnement.");
        }
        if (req == null || req.idReception() == null) throw new IllegalArgumentException("La réception est obligatoire.");
        String type = req.type() == null ? "" : req.type().trim().toUpperCase();
        if (!TYPES.contains(type)) {
            throw new IllegalArgumentException("Type de réclamation invalide (attendus : DEFAUT, MAUVAISE_QUALITE, MANQUANT, AUTRE).");
        }
        if (req.description() == null || req.description().isBlank()) {
            throw new IllegalArgumentException("La description de la réclamation est obligatoire.");
        }
        Reception r = receptionRepo.findById(req.idReception())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Réception introuvable : #" + req.idReception()));
        if (!Reception.ETAT_VALIDEE.equals(r.getEtat())) {
            throw new IllegalStateException("Réclamation possible uniquement sur une réception validée.");
        }
        ReceptionLigne ligne = null;
        if (req.idReceptionLigne() != null) {
            ligne = receptionLigneRepo.findById(req.idReceptionLigne())
                    .filter(l -> l.getIdReception().equals(r.getId()))
                    .orElseThrow(() -> new IllegalArgumentException("La ligne #" + req.idReceptionLigne()
                            + " n'appartient pas à la réception " + r.getReference() + "."));
        }
        if ("MANQUANT".equals(type)) {
            if (ligne == null) throw new IllegalArgumentException("Une réclamation MANQUANT doit viser une ligne de réception.");
            if (ligne.getQteBl().compareTo(ligne.getQteRecue()) <= 0) {
                throw new IllegalArgumentException("Aucun manquant sur cette ligne : quantité BL (" + nb(ligne.getQteBl())
                        + ") ≤ quantité reçue (" + nb(ligne.getQteRecue()) + ").");
            }
        }
        BonCommande bc = bcRepo.findById(r.getIdBc()).orElseThrow();

        ReclamationFournisseur rec = new ReclamationFournisseur();
        rec.setReference(compteur.suivant("RCL"));
        rec.setIdTiers(bc.getIdTiers());
        rec.setIdReception(r.getId());
        rec.setIdReceptionLigne(ligne == null ? null : ligne.getId());
        rec.setType(type);
        rec.setDescription(req.description().trim());
        rec.setStatut(ReclamationFournisseur.STATUT_OUVERTE);
        rec.setIdUser(su.getId());
        if (preuve != null && !preuve.isEmpty()) {
            TypeDocument td = typeDocumentRepo.findByLibelle(TYPE_DOC_PREUVE)
                    .orElseThrow(() -> new IllegalStateException("Type de document introuvable : " + TYPE_DOC_PREUVE));
            rec.setIdDocumentPreuve(fileStorage.saveUpload(preuve, td.getId()).getId());
        }
        rec = repo.saveAndFlush(rec);
        BigDecimal note = qualite.recalculerNoteQualite(bc.getIdTiers());
        histo.tracer(TYPE_RECLAMATION, rec.getId(), null, rec.getStatut(), su.getId(), null,
                type + " sur réception " + r.getReference());
        NotificationService ns = notifications.getIfAvailable();
        if (ns != null) {
            String msg = "Réclamation " + rec.getReference() + " (" + type + ") sur la réception " + r.getReference() + ".";
            if (bc.getIdAcheteur() != null) ns.notifierModule(bc.getIdAcheteur(), MODULE_APPRO, "RECLAMATION_CREEE", msg, lien(r.getId()));
            ns.notifierRoleModule(Acces.RESPONSABLE_APPRO, MODULE_APPRO, "RECLAMATION_CREEE", msg, lien(r.getId()));
        }
        return lire(rec.getId(), note);
    }

    public ReclamationDto changerStatut(Integer id, StatutRequest req, SessionUser su) {
        if (!Acces.aRole(su, Acces.ACHETEUR, Acces.RESPONSABLE_APPRO)) {
            throw new AccesRefuseException("Suivi des réclamations réservé à l'Acheteur ou au Responsable Appro.");
        }
        ReclamationFournisseur rec = repo.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Réclamation introuvable : #" + id));
        String cible = req == null || req.statut() == null ? "" : req.statut().trim().toUpperCase();
        String avant = rec.getStatut();
        boolean ok = (ReclamationFournisseur.STATUT_OUVERTE.equals(avant)
                        && (ReclamationFournisseur.STATUT_EN_COURS.equals(cible) || ReclamationFournisseur.STATUT_CLOTUREE.equals(cible)))
                || (ReclamationFournisseur.STATUT_EN_COURS.equals(avant) && ReclamationFournisseur.STATUT_CLOTUREE.equals(cible));
        if (!ok) throw new IllegalStateException("Transition de réclamation impossible : " + avant + " → " + cible + ".");
        if (ReclamationFournisseur.STATUT_CLOTUREE.equals(cible) && (req.commentaire() == null || req.commentaire().isBlank())) {
            throw new IllegalArgumentException("Un commentaire de clôture est obligatoire.");
        }
        rec.setStatut(cible);
        repo.saveAndFlush(rec);
        histo.tracer(TYPE_RECLAMATION, rec.getId(), avant, cible, su.getId(), null,
                req.commentaire() == null ? null : req.commentaire().trim());
        return lire(rec.getId(), null);
    }

    @Transactional(readOnly = true)
    public List<ReclamationDto> lister(String statut, Integer idTiers, Integer idReception) {
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        List<Object> args = new ArrayList<>();
        if (statut != null && !statut.isBlank()) { where.append(" AND rc.statut = ?"); args.add(statut.trim()); }
        if (idTiers != null) { where.append(" AND rc.id_tiers = ?"); args.add(idTiers); }
        if (idReception != null) { where.append(" AND rc.id_reception = ?"); args.add(idReception); }
        return jdbc.query(SELECT + where + " ORDER BY rc.date_creation DESC, rc.id DESC LIMIT 500",
                (rs, i) -> dto(rs, null), args.toArray());
    }

    @Transactional(readOnly = true)
    public ReclamationDto lire(Integer id, BigDecimal note) {
        List<ReclamationDto> l = jdbc.query(SELECT + " WHERE rc.id = ?", (rs, i) -> dto(rs, note), id);
        if (l.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Réclamation introuvable : #" + id);
        return l.get(0);
    }

    private static final String SELECT = """
            SELECT rc.*, t.raison_sociale, t.note_qualite, r.reference AS ref_reception, a.libelle AS article,
                   COALESCE(u.nom_complet, u.login) AS auteur
            FROM reclamation_fournisseur rc
            JOIN tiers t ON t.id = rc.id_tiers
            JOIN reception r ON r.id = rc.id_reception
            LEFT JOIN reception_ligne rl ON rl.id = rc.id_reception_ligne
            LEFT JOIN article a ON a.id = rl.id_article
            JOIN "user" u ON u.id = rc.id_user
            """;

    private static ReclamationDto dto(java.sql.ResultSet rs, BigDecimal note) throws java.sql.SQLException {
        return new ReclamationDto(rs.getInt("id"), rs.getString("reference"), rs.getInt("id_tiers"),
                rs.getString("raison_sociale"), rs.getInt("id_reception"), rs.getString("ref_reception"),
                (Integer) rs.getObject("id_reception_ligne"), rs.getString("article"), rs.getString("type"),
                rs.getString("description"), (Integer) rs.getObject("id_document_preuve"), rs.getString("statut"),
                rs.getString("auteur"), rs.getTimestamp("date_creation").toLocalDateTime(),
                note != null ? note : rs.getBigDecimal("note_qualite"));
    }

    private static String nb(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }

    private static String lien(Integer idReception) {
        return "/appro/receptions/" + idReception;
    }
}
