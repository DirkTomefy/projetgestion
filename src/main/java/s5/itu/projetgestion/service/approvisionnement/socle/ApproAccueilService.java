package s5.itu.projetgestion.service.approvisionnement.socle;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import s5.itu.projetgestion.config.Acces;
import s5.itu.projetgestion.dto.auth.SessionUser;
import s5.itu.projetgestion.service.approvisionnement.demande.DemandeAchatService;
import s5.itu.projetgestion.service.approvisionnement.port.AutoriteApproService;
import s5.itu.projetgestion.service.approvisionnement.port.PolitiqueApproService;

/**
 * Compteurs « à faire » du module Approvisionnement affichés sur l'accueil (GET /api/appro/accueil/compteurs).
 * Chaque compteur n'est calculé que pour les acteurs concernés (rôle, ou titulaire / délégué de poste_daf / poste_dg)
 * et seuls les compteurs non nuls sont renvoyés.
 */
@Service
public class ApproAccueilService {

    /** Un travail en attente : nombre, libellé, écran de destination et pictogramme. */
    public record CompteurDto(String cle, long nombre, String texte, String lien, String icone) {}

    /** Un objet précis que l'utilisateur peut valider : il ouvre sa fiche, où la validation se fait. */
    public record ValidationDto(String type, String libelleType, Integer id, String reference, String detail,
                                BigDecimal montant, LocalDateTime depuis, String lien) {}

    /** Nombre maximal d'objets listés par type dans le panneau « Validations » de l'accueil. */
    public static final int MAX_PAR_TYPE = 5;

    // Conditions partagées entre les compteurs et la liste des validations (elles ne doivent jamais diverger)
    /** RG-DRT-A02 n°4 : on ne valide pas un BC dont on est l'acheteur. Paramètre : utilisateur. */
    private static final String BC_A_VALIDER = "b.etat = 'BROUILLON' AND b.id_acheteur <> ?";
    /** RG-INV : sous le seuil, jamais par le créateur ni un auteur du comptage. Paramètres : utilisateur ×2. */
    private static final String INV_RAPPROCHE_A_VALIDER = """
            i.etat = 'RAPPROCHE' AND i.id_user_createur <> ?
            AND NOT EXISTS (SELECT 1 FROM histo_etat h WHERE h.type_entite = 'INVENTAIRE' AND h.id_entite = i.id
                            AND h.id_user = ? AND h.commentaire = 'Saisie de comptage')""";

    private final JdbcTemplate jdbc;
    private final DemandeAchatService demandeService;
    private final AutoriteApproService autorite;
    private final PolitiqueApproService politique;

    public ApproAccueilService(JdbcTemplate jdbc, DemandeAchatService demandeService,
                               AutoriteApproService autorite, PolitiqueApproService politique) {
        this.jdbc = jdbc;
        this.demandeService = demandeService;
        this.autorite = autorite;
        this.politique = politique;
    }

    @Transactional(readOnly = true)
    public List<CompteurDto> compteurs(SessionUser su) {
        List<CompteurDto> l = new ArrayList<>();
        Integer moi = su.getId();

        // Tout salarié : DA à valider comme N+1 (titulaire ou délégué, jamais les siennes — RG-DRT-A02 n°1)
        ajouter(l, "DA_A_VALIDER", demandeService.lister(su, "a-valider", null, null, 0, 1).totalElements(),
                "demande(s) d'achat attendent votre validation", "/appro/demandes?onglet=a-valider", "cart");
        // Tout demandeur : DA servies sur stock dont il doit confirmer la réception (RG-DA-07)
        ajouter(l, "DA_A_CONFIRMER", compter(
                        "SELECT count(*) FROM demande_achat WHERE id_demandeur = ? AND etat = 'SERVIE_STOCK'", moi),
                "de vos demandes servies sur stock attendent votre confirmation de réception", "/appro/demandes", "check");

        if (Acces.aRole(su, Acces.ACHETEUR, Acces.RESPONSABLE_APPRO, Acces.MAGASINIER)) {
            ajouter(l, "DA_A_TRAITER", compter("SELECT count(*) FROM demande_achat WHERE etat = 'A_TRAITER_ACHAT'"),
                    "demande(s) d'achat à traiter (stock ou achat)", "/appro/demandes?onglet=a-traiter", "inbox");
        }
        if (Acces.aRole(su, Acces.RESPONSABLE_APPRO)) {
            // RG-DRT-A02 n°4 : on ne valide pas un BC dont on est l'acheteur
            ajouter(l, "BC_A_VALIDER", compter("SELECT count(*) FROM bon_commande b WHERE " + BC_A_VALIDER, moi),
                    "bon(s) de commande à valider", "/appro/commandes", "truck");
        }
        if (Acces.aRole(su, Acces.ACHETEUR, Acces.RESPONSABLE_APPRO)) {
            ajouter(l, "BC_A_ENVOYER", compter("SELECT count(*) FROM bon_commande WHERE etat = 'VALIDE'"),
                    "bon(s) de commande validé(s) à envoyer au fournisseur", "/appro/commandes", "send");
        }
        if (Acces.aRole(su, Acces.MAGASINIER)) {
            ajouter(l, "BC_A_RECEPTIONNER", compter(
                            "SELECT count(*) FROM bon_commande WHERE etat IN ('ENVOYE', 'PARTIELLEMENT_RECU') AND reference NOT LIKE '%-REPRISE-%'"),
                    "commande(s) en attente de livraison", "/appro/commandes", "box");
        }
        if (Acces.aRole(su, Acces.CONTROLEUR_QUALITE, Acces.RESPONSABLE_APPRO)) {
            ajouter(l, "RECEPTIONS_A_CONTROLER", compter("SELECT count(*) FROM reception WHERE etat = 'CONTROLE_QUALITE'"),
                    "réception(s) en contrôle qualité", "/appro/commandes", "clipboard");
        }
        if (occupe(su, "poste_daf", "FINANCE")) {
            ajouter(l, "AVIS_FINANCE", compter("SELECT count(*) FROM consultation WHERE etat = 'EN_ATTENTE_FINANCE'"),
                    "consultation(s) attendent l'avis budgétaire de la Finance", "/appro/consultations", "wallet");
        }
        if (occupe(su, "poste_dg", "APPROVISIONNEMENT")) {
            ajouter(l, "ARBITRAGE_DG", compter("SELECT count(*) FROM consultation WHERE etat = 'EN_ATTENTE_DG'"),
                    "consultation(s) attendent votre arbitrage", "/appro/consultations", "scale");
        }
        if (Acces.aRole(su, Acces.FINANCE)) {
            ajouter(l, "FACTURES_LITIGE", compter("SELECT count(*) FROM facture_fournisseur WHERE etat = 'BLOQUEE_LITIGE'"),
                    "facture(s) fournisseur bloquée(s) en litige", "/appro/commandes", "alert");
            ajouter(l, "FACTURES_A_PAYER", compter(
                            "SELECT count(*) FROM facture_fournisseur WHERE etat IN ('VALIDEE_A_PAYER', 'PARTIELLEMENT_PAYEE')"),
                    "facture(s) fournisseur à payer", "/appro/commandes", "wallet");
        }
        // Inventaires : sous le seuil, ResponsableAppro, Finance ou DG hors auteurs du comptage ; au-delà, poste_dg seul (RG-INV)
        if (Acces.aRole(su, Acces.RESPONSABLE_APPRO, Acces.FINANCE) || occupe(su, "poste_dg", "APPROVISIONNEMENT")) {
            ajouter(l, "INVENTAIRES_A_VALIDER", compter("SELECT count(*) FROM inventaire i WHERE " + INV_RAPPROCHE_A_VALIDER, moi, moi),
                    "inventaire(s) rapproché(s) à valider", "/appro/inventaires?etat=RAPPROCHE", "clipboard");
        }
        if (occupe(su, "poste_dg", "APPROVISIONNEMENT")) {
            ajouter(l, "INVENTAIRES_A_VALIDER_DG", compter("SELECT count(*) FROM inventaire WHERE etat = 'EN_VALIDATION'"),
                    "inventaire(s) au-delà du seuil attendent votre validation", "/appro/inventaires?etat=EN_VALIDATION", "clipboard");
        }
        return l;
    }

    /**
     * Objets que l'utilisateur peut valider, les plus anciens d'abord (GET /api/appro/accueil/validations) :
     * DA (N+1), BC (ResponsableAppro hors acheteur), inventaires (sous le seuil : ResponsableAppro / Finance / DG hors
     * auteurs du comptage ; au-delà : poste_dg), avis Finance (poste_daf) et arbitrages (poste_dg).
     * Même périmètre que les compteurs ; au plus {@link #MAX_PAR_TYPE} objets par type.
     */
    @Transactional(readOnly = true)
    public List<ValidationDto> validations(SessionUser su) {
        List<ValidationDto> l = new ArrayList<>();
        Integer moi = su.getId();
        boolean dg = occupe(su, "poste_dg", "APPROVISIONNEMENT");

        demandeService.lister(su, "a-valider", null, null, 0, MAX_PAR_TYPE).content().forEach(d -> l.add(new ValidationDto(
                "DA", "Demande d'achat", d.id(), d.reference(),
                d.demandeur() + " · " + d.uniteImputation() + " · " + d.nbLignes() + " ligne(s)",
                d.montantIndicatifTotal(), d.dateCreation(), "/appro/demandes/" + d.id())));

        if (Acces.aRole(su, Acces.RESPONSABLE_APPRO)) {
            l.addAll(lister("BC", "Bon de commande", """
                    SELECT b.id, b.reference, t.raison_sociale AS detail, b.montant_ttc AS montant,
                           b.date_creation AS depuis
                    FROM bon_commande b JOIN tiers t ON t.id = b.id_tiers
                    WHERE""" + " " + BC_A_VALIDER + " ORDER BY b.date_creation, b.id LIMIT " + MAX_PAR_TYPE,
                    "/appro/commandes/", moi));
        }
        if (dg || Acces.aRole(su, Acces.RESPONSABLE_APPRO, Acces.FINANCE)) {
            l.addAll(lister("INVENTAIRE", "Inventaire", INVENTAIRE_SELECT + INV_RAPPROCHE_A_VALIDER
                    + " ORDER BY i.id LIMIT " + MAX_PAR_TYPE, "/appro/inventaires/", moi, moi));
        }
        if (dg) {
            l.addAll(lister("INVENTAIRE_DG", "Inventaire (au-delà du seuil)", INVENTAIRE_SELECT
                    + "i.etat = 'EN_VALIDATION' ORDER BY i.id LIMIT " + MAX_PAR_TYPE, "/appro/inventaires/"));
            l.addAll(lister("ARBITRAGE_DG", "Arbitrage de consultation", CONSULTATION_SELECT
                    + "c.etat = 'EN_ATTENTE_DG' ORDER BY c.date_creation, c.id LIMIT " + MAX_PAR_TYPE, "/appro/consultations/"));
        }
        if (occupe(su, "poste_daf", "FINANCE")) {
            l.addAll(lister("AVIS_FINANCE", "Avis Finance sur consultation", CONSULTATION_SELECT
                    + "c.etat = 'EN_ATTENTE_FINANCE' ORDER BY c.date_creation, c.id LIMIT " + MAX_PAR_TYPE, "/appro/consultations/"));
        }
        l.sort(Comparator.comparing(ValidationDto::depuis, Comparator.nullsLast(Comparator.naturalOrder())));
        return l;
    }

    private static final String INVENTAIRE_SELECT = """
            SELECT i.id, i.reference, d.code || ' — ' || d.libelle || ' (écart absolu)' AS detail,
                   i.ecart_valeur_absolu AS montant,
                   COALESCE((SELECT max(h.date_action) FROM histo_etat h
                             WHERE h.type_entite = 'INVENTAIRE' AND h.id_entite = i.id), i.date_inventaire::timestamp) AS depuis
            FROM inventaire i JOIN depot d ON d.id = i.id_depot
            WHERE
            """;

    private static final String CONSULTATION_SELECT = """
            SELECT c.id, c.reference, c.objet AS detail, NULL::numeric AS montant, c.date_creation AS depuis
            FROM consultation c
            WHERE
            """;

    private List<ValidationDto> lister(String type, String libelleType, String sql, String prefixeLien, Object... args) {
        return jdbc.query(sql, (rs, n) -> new ValidationDto(type, libelleType, rs.getInt("id"), rs.getString("reference"),
                rs.getString("detail"), rs.getBigDecimal("montant"), rs.getObject("depuis", LocalDateTime.class),
                prefixeLien + rs.getInt("id")), args);
    }

    /** Titulaire actif ou délégué en cours du poste désigné par la politique (RG-DRT-A03). */
    private boolean occupe(SessionUser su, String clePoste, String perimetre) {
        int idPoste = politique.getEntier(clePoste, 0);
        return idPoste > 0 && autorite.utilisateursDuPosteOuDelegues(idPoste, perimetre).contains(su.getId());
    }

    private long compter(String sql, Object... args) {
        Long n = jdbc.queryForObject(sql, Long.class, args);
        return n == null ? 0 : n;
    }

    private static void ajouter(List<CompteurDto> l, String cle, long n, String texte, String lien, String icone) {
        if (n > 0) l.add(new CompteurDto(cle, n, texte, lien, icone));
    }
}
