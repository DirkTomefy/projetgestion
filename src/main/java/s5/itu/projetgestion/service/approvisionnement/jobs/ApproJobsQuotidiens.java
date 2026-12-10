package s5.itu.projetgestion.service.approvisionnement.jobs;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import s5.itu.projetgestion.config.Acces;
import s5.itu.projetgestion.service.approvisionnement.port.DemandeAchatPort;
import s5.itu.projetgestion.service.approvisionnement.port.PolitiqueApproService;
import s5.itu.projetgestion.service.notification.NotificationService;

/**
 * Tâches quotidiennes du module Approvisionnement (P5, Sprint 3), exécutées aussi au démarrage pour rattraper
 * les nuits où l'application était arrêtée. Chaque alerte n'est envoyée qu'une fois par jour et par destinataire.
 * <ul>
 *   <li>00:30 — stock bas : disponible (emplacements DISPONIBLE, hors réservé) ≤ seuil_stock.alerte ;</li>
 *   <li>00:35 — BC en retard : ENVOYE / PARTIELLEMENT_RECU dont la date de livraison prévue est passée ;</li>
 *   <li>00:40 — échéances : factures VALIDEE_A_PAYER / PARTIELLEMENT_PAYEE échues ou à moins de
 *       preavis_echeance_facture_jours ;</li>
 *   <li>00:45 — confirmation automatique des réceptions internes de DA échues (3 jours, C1).</li>
 * </ul>
 */
@Component
public class ApproJobsQuotidiens {

    private static final Logger log = LoggerFactory.getLogger(ApproJobsQuotidiens.class);
    private static final String MODULE = NotificationService.MODULE_APPRO;
    public static final String TYPE_STOCK_BAS = "STOCK_BAS";
    public static final String TYPE_BC_RETARD = "BC_EN_RETARD";
    public static final String TYPE_ECHEANCE = "ECHEANCE_FACTURE";
    public static final int DELAI_CONFIRMATION_INTERNE_JOURS = 3;

    private final JdbcTemplate jdbc;
    private final NotificationService notifications;
    private final PolitiqueApproService politique;
    private final DemandeAchatPort demandesAchat;
    private final s5.itu.projetgestion.service.approvisionnement.immobilisation.ImmobilisationService immobilisations;

    public ApproJobsQuotidiens(JdbcTemplate jdbc, NotificationService notifications, PolitiqueApproService politique,
                               DemandeAchatPort demandesAchat,
                               s5.itu.projetgestion.service.approvisionnement.immobilisation.ImmobilisationService immobilisations) {
        this.jdbc = jdbc;
        this.notifications = notifications;
        this.politique = politique;
        this.demandesAchat = demandesAchat;
        this.immobilisations = immobilisations;
    }

    // ------------------------------------------------------------------ 00:30 stock bas

    @Scheduled(cron = "${app.appro.cron.stock-bas:0 30 0 * * *}")
    public void planifStockBas() {
        executer("stock bas", this::alerterStockBas);
    }

    /** Retourne le nombre de couples article / dépôt sous le seuil d'alerte. */
    public int alerterStockBas() {
        List<Map<String, Object>> bas = jdbc.queryForList("""
                SELECT s.id_article, s.id_depot, a.sku, a.libelle, d.libelle AS depot, s.alerte,
                       COALESCE((SELECT SUM(ss.quantite - ss.qte_reservee) FROM stock_solde ss
                                 JOIN emplacement e ON e.id = ss.id_emplacement
                                 WHERE ss.id_article = s.id_article AND e.id_depot = s.id_depot
                                   AND e.type = 'DISPONIBLE'), 0) AS disponible
                FROM seuil_stock s JOIN article a ON a.id = s.id_article JOIN depot d ON d.id = s.id_depot
                WHERE s.alerte > 0""");
        int n = 0;
        LocalDateTime depuis = debutJournee();
        for (Map<String, Object> r : bas) {
            BigDecimal dispo = (BigDecimal) r.get("disponible");
            if (dispo.compareTo((BigDecimal) r.get("alerte")) > 0) continue;
            n++;
            String msg = "Stock bas : " + r.get("sku") + " " + r.get("libelle") + " au dépôt " + r.get("depot") + " — "
                    + dispo.stripTrailingZeros().toPlainString() + " disponible(s) ≤ seuil d'alerte "
                    + ((BigDecimal) r.get("alerte")).stripTrailingZeros().toPlainString();
            String lien = "/appro/stocks?article=" + r.get("id_article") + "&depot=" + r.get("id_depot");
            for (String role : List.of(Acces.RESPONSABLE_APPRO, Acces.MAGASINIER)) {
                notifications.notifierRoleModuleDepuis(role, MODULE, TYPE_STOCK_BAS, msg, lien, depuis);
            }
        }
        return n;
    }

    // ------------------------------------------------------------------ 00:35 BC en retard

    @Scheduled(cron = "${app.appro.cron.bc-retard:0 35 0 * * *}")
    public void planifBcEnRetard() {
        executer("BC en retard", this::alerterBcEnRetard);
    }

    public int alerterBcEnRetard() {
        List<Map<String, Object>> bcs = jdbc.queryForList("""
                SELECT bc.id, bc.reference, bc.id_acheteur, bc.date_livraison_prevue, t.raison_sociale
                FROM bon_commande bc JOIN tiers t ON t.id = bc.id_tiers
                WHERE bc.etat IN ('ENVOYE', 'PARTIELLEMENT_RECU') AND bc.date_livraison_prevue < CURRENT_DATE
                ORDER BY bc.date_livraison_prevue""");
        LocalDateTime depuis = debutJournee();
        for (Map<String, Object> bc : bcs) {
            LocalDate prevue = ((java.sql.Date) bc.get("date_livraison_prevue")).toLocalDate();
            long jours = java.time.temporal.ChronoUnit.DAYS.between(prevue, LocalDate.now());
            String msg = "BC " + bc.get("reference") + " (" + bc.get("raison_sociale") + ") en retard de " + jours
                    + " jour(s) : livraison prévue le " + prevue;
            String lien = "/appro/commandes/" + bc.get("id");
            notifications.notifierModuleDepuis(List.of((Integer) bc.get("id_acheteur")), MODULE, TYPE_BC_RETARD, msg, lien, depuis);
            notifications.notifierRoleModuleDepuis(Acces.RESPONSABLE_APPRO, MODULE, TYPE_BC_RETARD, msg, lien, depuis);
        }
        return bcs.size();
    }

    // ------------------------------------------------------------------ 00:40 échéances factures

    @Scheduled(cron = "${app.appro.cron.echeances:0 40 0 * * *}")
    public void planifEcheances() {
        executer("échéances factures", this::alerterEcheances);
    }

    public int alerterEcheances() {
        int preavis = politique.getEntier("preavis_echeance_facture_jours", 7);
        List<Map<String, Object>> fs = jdbc.queryForList("""
                SELECT f.id, f.reference, f.numero_fournisseur, f.date_echeance, t.raison_sociale,
                       f.total_ttc
                         - COALESCE((SELECT SUM(aa.montant) FROM avoir_affectation aa JOIN avoir_fournisseur av ON av.id = aa.id_avoir
                                     WHERE aa.id_facture = f.id AND av.etat <> 'ANNULE'), 0)
                         - COALESCE((SELECT SUM(pa.montant) FROM paiement_affectation pa WHERE pa.id_facture = f.id), 0) AS reste
                FROM facture_fournisseur f JOIN tiers t ON t.id = f.id_tiers
                WHERE f.etat IN ('VALIDEE_A_PAYER', 'PARTIELLEMENT_PAYEE') AND f.date_echeance <= CURRENT_DATE + ?
                ORDER BY f.date_echeance""", preavis);
        LocalDateTime depuis = debutJournee();
        for (Map<String, Object> f : fs) {
            LocalDate echeance = ((java.sql.Date) f.get("date_echeance")).toLocalDate();
            boolean echue = echeance.isBefore(LocalDate.now());
            String msg = "Facture " + f.get("reference") + " (" + f.get("raison_sociale") + ", n° " + f.get("numero_fournisseur")
                    + ") " + (echue ? "échue depuis le " : "à échéance le ") + echeance + " — reste à payer "
                    + ((BigDecimal) f.get("reste")).toPlainString() + " Ar";
            notifications.notifierRoleModuleDepuis(Acces.FINANCE, MODULE, TYPE_ECHEANCE, msg,
                    "/appro/factures/" + f.get("id"), depuis);
        }
        return fs.size();
    }

    // ------------------------------------------------------------------ 00:45 réceptions internes DA

    @Scheduled(cron = "${app.appro.cron.receptions-internes:0 45 0 * * *}")
    public void planifReceptionsInternes() {
        executer("confirmation des réceptions internes", this::confirmerReceptionsInternes);
    }

    public int confirmerReceptionsInternes() {
        return demandesAchat.confirmerReceptionsInternesEchues(DELAI_CONFIRMATION_INTERNE_JOURS);
    }

    // ------------------------------------------------------------------ 1er du mois 01:00 amortissements

    @Scheduled(cron = "${app.appro.cron.amortissements:0 0 1 1 * *}")
    public void planifAmortissements() {
        executer("amortissements des immobilisations", this::comptabiliserAmortissements);
    }

    /** Comptabilise les dotations échues jusqu'au mois courant (idempotent, rattrape les mois manqués). */
    public int comptabiliserAmortissements() {
        return immobilisations.comptabiliserJusqua(java.time.YearMonth.now());
    }

    // ------------------------------------------------------------------ Démarrage

    @EventListener(ApplicationReadyEvent.class)
    public void auDemarrage() {
        planifStockBas();
        planifBcEnRetard();
        planifEcheances();
        planifReceptionsInternes();
        planifAmortissements();
    }

    private static void executer(String nom, java.util.function.IntSupplier tache) {
        try {
            int n = tache.getAsInt();
            log.info("Tâche quotidienne appro « {} » : {} élément(s) traité(s)", nom, n);
        } catch (RuntimeException e) {
            log.error("Échec de la tâche quotidienne appro « {} »", nom, e);
        }
    }

    private static LocalDateTime debutJournee() {
        return LocalDate.now().atStartOfDay();
    }
}
