package s5.itu.projetgestion.service.notification;

import java.util.HashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import s5.itu.projetgestion.model.auth.User;
import s5.itu.projetgestion.repository.auth.UserRepository;

/**
 * Doublage par email des notifications du module Approvisionnement (cahier §3 point 8).
 * Le destinataire est le compte notifié (user.email) ; sans adresse, l'email est seulement journalisé.
 * L'envoi passe par EmailService : après commit, en asynchrone, et coupé par app.mail.actif=false.
 */
@Service
public class EmailApproService {

    /** Gabarit, sujet et libellé du bouton pour un type de notification. */
    record Modele(String gabarit, String sujet, String action) {}

    private final EmailService emailService;
    private final UserRepository userRepo;
    private final String frontUrl;

    public EmailApproService(EmailService emailService, UserRepository userRepo,
                             @Value("${app.front.url:http://localhost:5173}") String frontUrl) {
        this.emailService = emailService;
        this.userRepo = userRepo;
        this.frontUrl = frontUrl.endsWith("/") ? frontUrl.substring(0, frontUrl.length() - 1) : frontUrl;
    }

    public void envoyer(Integer idUtilisateur, String type, String message, String lien, boolean delegation) {
        if (idUtilisateur == null) return;
        User u = userRepo.findById(idUtilisateur).orElse(null);
        if (u == null || !"ACTIF".equalsIgnoreCase(u.getStatut())) return;

        Modele m = modelePour(type);
        Map<String, Object> vars = new HashMap<>();
        vars.put("nomDestinataire", u.getNomComplet() != null && !u.getNomComplet().isBlank() ? u.getNomComplet() : u.getLogin());
        vars.put("message", message);
        vars.put("lien", lienAbsolu(lien));
        vars.put("libelleAction", m.action());
        vars.put("delegation", delegation);
        emailService.envoyer(u.getEmail(), m.sujet(), "emails/" + m.gabarit(), vars);
    }

    static Modele modelePour(String type) {
        String t = type == null ? "" : type.trim().toUpperCase();
        return switch (t) {
            case "DA_A_VALIDER" -> new Modele("appro-a-valider", "Demande d'achat à valider", "Examiner la demande");
            case "AVIS_FINANCE_DEMANDE" -> new Modele("appro-a-valider", "Avis budgétaire demandé", "Émettre l'avis");
            case "ARBITRAGE_DG_DEMANDE", "ARBITRAGE_DEMANDE" -> new Modele("appro-a-valider", "Arbitrage d'une consultation demandé", "Arbitrer");
            case "BC_A_VALIDER", "AVENANT_A_VALIDER", "INVENTAIRE_A_VALIDER" ->
                    new Modele("appro-a-valider", "Validation demandée", "Examiner et valider");
            case "DA_A_TRAITER" -> new Modele("appro-a-traiter", "Nouvelle demande d'achat à traiter", "Traiter la demande");
            case "RECEPTION_A_CONTROLER" -> new Modele("appro-a-traiter", "Réception à contrôler", "Contrôler la réception");
            case "DA_REFUSEE" -> new Modele("appro-decision", "Votre demande d'achat a été refusée", "Voir la demande");
            case "DA_ANNULEE" -> new Modele("appro-decision", "Votre demande d'achat a été annulée", "Voir la demande");
            case "DA_SERVIE_STOCK" -> new Modele("appro-servie-stock", "Votre demande d'achat a été servie sur stock", "Confirmer la réception");
            case "POSTE_APPRO_VACANT" -> new Modele("appro-alerte", "Alerte : poste de décision vacant", "Voir le détail");
            case "STOCK_BAS", "BC_EN_RETARD", "FACTURE_ECHEANCE" -> new Modele("appro-alerte", "Alerte Approvisionnement", "Voir le détail");
            default -> new Modele("appro-notification", "Notification Approvisionnement", "Ouvrir dans l’application");
        };
    }

    private String lienAbsolu(String lien) {
        if (lien == null || lien.isBlank()) return null;
        if (lien.startsWith("http://") || lien.startsWith("https://")) return lien;
        return frontUrl + (lien.startsWith("/") ? lien : "/" + lien);
    }
}
