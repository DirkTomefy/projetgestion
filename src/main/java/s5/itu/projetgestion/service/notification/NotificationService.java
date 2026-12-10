package s5.itu.projetgestion.service.notification;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import s5.itu.projetgestion.dto.notification.NotificationDto;
import s5.itu.projetgestion.err.PropositionException;
import s5.itu.projetgestion.model.notification.Notification;
import s5.itu.projetgestion.repository.auth.UserRepository;
import s5.itu.projetgestion.repository.notification.NotificationRepository;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Service commun de notification dans l'application (P4), appelé par chaque membre aux moments clés.
 * Il s'exécute dans la transaction de l'appelant : la notification n'existe que si l'action est enregistrée.
 *
 * <pre>
 * // P3 : une demande attend votre validation (étape = poste valideur de workflow_validation)
 * notificationService.notifierPoste(idPosteValideur, NotificationService.VALIDATION_EN_ATTENTE,
 *         "Le besoin " + ref + " attend votre validation", "/validations/" + idBesoin);
 * // P5 : une nouvelle candidature est arrivée
 * notificationService.notifierRole("RH", NotificationService.CANDIDATURE_RECUE,
 *         "Nouvelle candidature de " + nom + " pour l'offre " + refOffre, "/rh/offres/" + idOffre + "/candidatures");
 * // P2 : un contrat arrive à échéance (une seule fois par contrat : notifierUneFois)
 * notificationService.notifierRoleUneFois("RH", NotificationService.CONTRAT_ECHEANCE, message, "/contrats/" + idContrat);
 * // P1 : une tâche d'onboarding vous est assignée (poste responsable de la tâche)
 * notificationService.notifierPoste(idPosteResponsable, NotificationService.ONBOARDING_TACHE, message, "/onboarding/" + id);
 * </pre>
 */
@Service
@Transactional
public class NotificationService {

    public static final String VALIDATION_EN_ATTENTE = "VALIDATION_EN_ATTENTE";
    public static final String CANDIDATURE_RECUE = "CANDIDATURE_RECUE";
    public static final String PROPOSITION_REPONSE = "PROPOSITION_REPONSE";
    public static final String PROPOSITION_EXPIREE = "PROPOSITION_EXPIREE";
    public static final String CONTRAT_ECHEANCE = "CONTRAT_ECHEANCE";
    public static final String ONBOARDING_TACHE = "ONBOARDING_TACHE";

    private static final int MESSAGE_MAX = 2000;
    private static final int LIEN_MAX = 500;
    private static final int LIMITE_MAX = 100;

    public static final String MODULE_APPRO = "APPROVISIONNEMENT";

    private final NotificationRepository notificationRepo;
    private final UserRepository userRepo;
    private final ObjectProvider<EmailApproService> emailAppro;

    public NotificationService(NotificationRepository notificationRepo, UserRepository userRepo,
                               ObjectProvider<EmailApproService> emailAppro) {
        this.notificationRepo = notificationRepo;
        this.userRepo = userRepo;
        this.emailAppro = emailAppro;
    }

    // ------------------------------------------------------------------ envoi

    /** Une notification pour un utilisateur (module RH par défaut). */
    public Notification notifier(Integer idUtilisateur, String type, String message, String lien) {
        return notifierModule(idUtilisateur, "RH", type, message, lien);
    }

    /** Une notification pour un utilisateur sur un module explicite (RH ou APPROVISIONNEMENT). */
    public Notification notifierModule(Integer idUtilisateur, String module, String type, String message, String lien) {
        return creer(idUtilisateur, module, type, message, lien, false);
    }

    /** Crée la notification ; pour le module Approvisionnement, la double d'un email (gabarits emails/appro-*). */
    private Notification creer(Integer idUtilisateur, String module, String type, String message, String lien,
                               boolean delegation) {
        if (idUtilisateur == null) throw new IllegalArgumentException("Destinataire de notification manquant");
        if (type == null || type.isBlank()) throw new IllegalArgumentException("Type de notification manquant");
        if (message == null || message.isBlank()) throw new IllegalArgumentException("Message de notification manquant");
        Notification n = new Notification();
        n.setUtilisateur(userRepo.getReferenceById(idUtilisateur));
        n.setModule(module);
        n.setType(type.trim());
        n.setMessage(couper(message.trim(), MESSAGE_MAX));
        n.setLien(lien == null || lien.isBlank() ? null : couper(lien.trim(), LIEN_MAX));
        n.setLu(false);
        Notification enregistree = notificationRepo.save(n);
        if (MODULE_APPRO.equals(module)) {
            EmailApproService mail = emailAppro.getIfAvailable();
            if (mail != null) mail.envoyer(idUtilisateur, n.getType(), n.getMessage(), n.getLien(), delegation);
        }
        return enregistree;
    }

    /** Une notification pour chaque utilisateur. Retourne le nombre de notifications créées. */
    public int notifier(Iterable<Integer> idsUtilisateurs, String type, String message, String lien) {
        return notifierModule(idsUtilisateurs, "RH", type, message, lien);
    }

    public int notifierModule(Iterable<Integer> idsUtilisateurs, String module, String type, String message, String lien) {
        Set<Integer> ids = new LinkedHashSet<>();
        idsUtilisateurs.forEach(ids::add);
        ids.forEach(id -> notifierModule(id, module, type, message, lien));
        return ids.size();
    }

    /** Tous les utilisateurs d'un rôle (ex. "RH"). */
    public int notifierRole(String role, String type, String message, String lien) {
        return notifierRoleModule(role, "RH", type, message, lien);
    }

    public int notifierRoleModule(String role, String module, String type, String message, String lien) {
        return notifierModule(notificationRepo.findIdsUtilisateursParRole(role), module, type, message, lien);
    }

    /**
     * Les occupants actuels d'un poste (affectation en cours), et leurs délégués pendant une délégation en cours
     * sur le périmètre RH (ou TOUT).
     */
    public int notifierPoste(Integer idPoste, String type, String message, String lien) {
        return notifierPoste(idPoste, "RH", "RH", type, message, lien);
    }

    public int notifierPoste(Integer idPoste, String perimetreDelegation, String module,
                             String type, String message, String lien) {
        List<Integer> titulaires = notificationRepo.findIdsUtilisateursParPoste(idPoste);
        int nb = notifierModule(titulaires, module, type, message, lien);
        if (!titulaires.isEmpty()) {
            for (NotificationRepository.DelegationRow d : notificationRepo.findDelegationsEnCours(titulaires, perimetreDelegation)) {
                if (titulaires.contains(d.getIdDelegue())) continue;
                creer(d.getIdDelegue(), module, type, message + " (par délégation de " + d.getDelegant() + ")", lien, true);
                nb++;
            }
        }
        return nb;
    }

    /** Comme notifierRole, sans doublon : un utilisateur déjà notifié pour ce type et ce lien ne l'est pas deux fois. */
    public int notifierRoleUneFois(String role, String type, String message, String lien) {
        List<Integer> ids = new ArrayList<>();
        for (Integer id : notificationRepo.findIdsUtilisateursParRole(role)) {
            if (!notificationRepo.existsByUtilisateur_IdAndTypeAndLien(id, type, lien)) ids.add(id);
        }
        return notifier(ids, type, message, lien);
    }

    /**
     * Comme notifierModule pour des destinataires donnés, sans doublon depuis {@code depuis} : un utilisateur déjà notifié
     * pour ce type et ce lien depuis cette date ne l'est pas à nouveau (tâches quotidiennes rejouées au démarrage).
     */
    public int notifierModuleDepuis(Iterable<Integer> idsUtilisateurs, String module, String type, String message,
                                    String lien, java.time.LocalDateTime depuis) {
        Set<Integer> ids = new LinkedHashSet<>();
        for (Integer id : idsUtilisateurs) {
            if (!notificationRepo.existsByUtilisateur_IdAndTypeAndLienAndDateCreationGreaterThanEqual(id, type, lien, depuis)) {
                ids.add(id);
            }
        }
        ids.forEach(id -> notifierModule(id, module, type, message, lien));
        return ids.size();
    }

    public int notifierRoleModuleDepuis(String role, String module, String type, String message, String lien,
                                        java.time.LocalDateTime depuis) {
        return notifierModuleDepuis(notificationRepo.findIdsUtilisateursParRole(role), module, type, message, lien, depuis);
    }

    // ------------------------------------------------------------------ lecture (cloche)

    @Transactional(readOnly = true)
    public List<NotificationDto> lister(Integer idUtilisateur, boolean nonLuesSeulement, int limite) {
        int taille = Math.max(1, Math.min(limite, LIMITE_MAX));
        return notificationRepo.findPourUtilisateur(idUtilisateur, nonLuesSeulement, PageRequest.of(0, taille))
                .stream().map(NotificationService::toDto).toList();
    }

    @Transactional(readOnly = true)
    public long compterNonLues(Integer idUtilisateur) {
        return notificationRepo.countByUtilisateur_IdAndLuFalse(idUtilisateur);
    }

    /** Seul le destinataire peut marquer sa notification comme lue. */
    public NotificationDto marquerLue(Integer idNotification, Integer idUtilisateur) {
        Notification n = notificationRepo.findByIdAndUtilisateur_Id(idNotification, idUtilisateur)
                .orElseThrow(() -> PropositionException.introuvable("Notification introuvable : " + idNotification));
        n.setLu(true);
        return toDto(n);
    }

    public int marquerToutLu(Integer idUtilisateur) {
        return notificationRepo.marquerToutLu(idUtilisateur);
    }

    private static NotificationDto toDto(Notification n) {
        return new NotificationDto(n.getId(), n.getType(), n.getMessage(), n.getLien(), n.isLu(), n.getDateCreation());
    }

    private static String couper(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }
}
