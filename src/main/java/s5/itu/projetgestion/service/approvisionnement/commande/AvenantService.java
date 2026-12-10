package s5.itu.projetgestion.service.approvisionnement.commande;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import s5.itu.projetgestion.config.Acces;
import s5.itu.projetgestion.dto.auth.SessionUser;
import s5.itu.projetgestion.err.AccesRefuseException;
import s5.itu.projetgestion.model.approvisionnement.commande.AvenantBc;
import s5.itu.projetgestion.service.approvisionnement.port.AutoriteApproService;
import s5.itu.projetgestion.service.approvisionnement.port.HistoEtatService;
import s5.itu.projetgestion.service.approvisionnement.port.PolitiqueApproService;
import s5.itu.projetgestion.service.approvisionnement.reception.ReceptionService;
import s5.itu.projetgestion.service.notification.NotificationService;
import tools.jackson.databind.ObjectMapper;

/**
 * Bloc A3 — P4 : avenants de bon de commande (RG-BC-05..07, RG-DRT-A02 n°4).
 * <ul>
 *   <li>champs contractuels figés dès VALIDE : toute modification passe par un avenant (version_contrat + 1,
 *       snapshots JSON avant / après) ;</li>
 *   <li><b>critique</b> si hausse du montant total, hausse de prix ou de quantité d'une ligne, changement des conditions
 *       de paiement ou prolongation de livraison &gt; seuil_avenant_delai_jours (15 j) → avis Finance puis décision DG ;</li>
 *   <li><b>mineur</b> sinon → validé par un ResponsableAppro autre que le créateur ; si le créateur est lui-même
 *       ResponsableAppro, la validation remonte au DG (poste_dg) ;</li>
 *   <li>à l'application, le BC est mis à jour, version_contrat + 1 et l'engagement est recalculé.</li>
 * </ul>
 */
@Service
@Transactional
public class AvenantService {

    public static final String TYPE_ENTITE = "AVENANT_BC";
    private static final String TYPE_ENTITE_BC = "BON_COMMANDE";
    private static final String MODULE = "APPROVISIONNEMENT";
    private static final String CLE_SEUIL_DELAI = "seuil_avenant_delai_jours";
    private static final Set<String> ETATS_BC_MODIFIABLES = Set.of("VALIDE", "ENVOYE", "PARTIELLEMENT_RECU");
    private static final Set<String> ETATS_EN_COURS = Set.of(
            AvenantBc.ETAT_BROUILLON, AvenantBc.ETAT_EN_ATTENTE_FINANCE, AvenantBc.ETAT_EN_ATTENTE_DG);
    private static final BigDecimal CENT = new BigDecimal("100");

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final HistoEtatService histoEtat;
    private final PolitiqueApproService politique;
    private final AutoriteApproService autorite;
    private final NotificationService notifications;
    private final ReceptionService receptionService;

    public AvenantService(JdbcTemplate jdbc, ObjectMapper json, HistoEtatService histoEtat,
                          PolitiqueApproService politique, AutoriteApproService autorite,
                          NotificationService notifications, ReceptionService receptionService) {
        this.jdbc = jdbc;
        this.json = json;
        this.histoEtat = histoEtat;
        this.politique = politique;
        this.autorite = autorite;
        this.notifications = notifications;
        this.receptionService = receptionService;
    }

    // ------------------------------------------------------------------ DTO

    public record LigneRequest(Integer idBcLigne, BigDecimal qteCommandee, BigDecimal prixUnitaireHt) {}

    /** Champs null = inchangés. Les lignes absentes sont inchangées. */
    public record AvenantRequest(String motif, LocalDate dateLivraisonPrevue, Integer conditionsPaiement,
                                 BigDecimal fraisAnnexesHt, List<LigneRequest> lignes) {}

    public record SnapshotLigne(Integer id, String sku, BigDecimal qteCommandee, BigDecimal prixUnitaireHt,
                                BigDecimal tauxTva, BigDecimal montantHt) {}

    public record SnapshotBc(LocalDate dateLivraisonPrevue, Integer conditionsPaiement, BigDecimal fraisAnnexesHt,
                             BigDecimal montantHt, BigDecimal montantTva, BigDecimal montantTtc,
                             List<SnapshotLigne> lignes) {}

    public record AvenantDto(Integer id, Integer idBc, String referenceBc, Integer numeroVersion, boolean critique,
                             List<String> raisonsCritique, String motif, SnapshotBc avant, SnapshotBc apres,
                             String etat, String createur, Integer idUserCreateur, String finance, String dg,
                             LocalDateTime dateCreation, LocalDateTime dateValidation, String prochainValideur) {}

    // ------------------------------------------------------------------ Classification (pure)

    /** Raisons rendant l'avenant critique (liste vide = avenant mineur). */
    public static List<String> raisonsCritique(SnapshotBc avant, SnapshotBc apres, int seuilDelaiJours) {
        List<String> r = new ArrayList<>();
        if (apres.montantTtc().compareTo(avant.montantTtc()) > 0) {
            r.add("Hausse du montant total (" + avant.montantTtc().toPlainString() + " → " + apres.montantTtc().toPlainString() + " Ar TTC)");
        }
        Map<Integer, SnapshotLigne> avantParId = new HashMap<>();
        avant.lignes().forEach(l -> avantParId.put(l.id(), l));
        for (SnapshotLigne l : apres.lignes()) {
            SnapshotLigne a = avantParId.get(l.id());
            if (a == null) continue;
            if (l.prixUnitaireHt().compareTo(a.prixUnitaireHt()) > 0) r.add("Hausse du prix unitaire de " + l.sku());
            if (l.qteCommandee().compareTo(a.qteCommandee()) > 0) r.add("Hausse de la quantité de " + l.sku());
        }
        if (!Objects.equals(avant.conditionsPaiement(), apres.conditionsPaiement())) {
            r.add("Changement des conditions de paiement (" + avant.conditionsPaiement() + " → " + apres.conditionsPaiement() + " j)");
        }
        if (avant.dateLivraisonPrevue() != null && apres.dateLivraisonPrevue() != null) {
            long jours = ChronoUnit.DAYS.between(avant.dateLivraisonPrevue(), apres.dateLivraisonPrevue());
            if (jours > seuilDelaiJours) r.add("Prolongation de livraison de " + jours + " j (> " + seuilDelaiJours + " j)");
        }
        return r;
    }

    // ------------------------------------------------------------------ Création

    public AvenantDto creer(Integer idBc, AvenantRequest req, SessionUser su) {
        if (!Acces.aRole(su, Acces.ACHETEUR, Acces.RESPONSABLE_APPRO)) {
            throw new AccesRefuseException("Seuls l'Acheteur et le Responsable Appro peuvent proposer un avenant.");
        }
        if (req == null || req.motif() == null || req.motif().isBlank()) {
            throw new IllegalArgumentException("Le motif de l'avenant est obligatoire.");
        }
        Map<String, Object> bc = verrouillerBc(idBc);
        if (!ETATS_BC_MODIFIABLES.contains((String) bc.get("etat"))) {
            throw new IllegalStateException("Le BC " + bc.get("reference") + " n'accepte pas d'avenant (état " + bc.get("etat") + ").");
        }
        Integer enCours = jdbc.queryForObject(
                "SELECT COUNT(*) FROM avenant_bc WHERE id_bc = ? AND etat IN ('BROUILLON', 'EN_ATTENTE_FINANCE', 'EN_ATTENTE_DG')",
                Integer.class, idBc);
        if (enCours != null && enCours > 0) {
            throw new IllegalStateException("Un avenant est déjà en cours de validation sur le BC " + bc.get("reference") + ".");
        }
        SnapshotBc avant = snapshot(idBc);
        SnapshotBc apres = appliquerDemande(idBc, avant, req);
        if (apres.equals(avant)) throw new IllegalArgumentException("L'avenant ne modifie aucun champ contractuel.");
        List<String> raisons = raisonsCritique(avant, apres, politique.getEntier(CLE_SEUIL_DELAI, 15));
        boolean critique = !raisons.isEmpty();
        String etat = critique ? AvenantBc.ETAT_EN_ATTENTE_FINANCE : AvenantBc.ETAT_BROUILLON;
        int version = ((Number) bc.get("version_contrat")).intValue() + 1;
        Integer id = jdbc.queryForObject("""
                INSERT INTO avenant_bc (id_bc, numero_version, critique, motif, snapshot_avant, snapshot_apres, etat,
                                        id_user_createur)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?) RETURNING id""", Integer.class,
                idBc, version, critique, req.motif().trim(), json.writeValueAsString(avant),
                json.writeValueAsString(apres), etat, su.getId());
        histoEtat.tracer(TYPE_ENTITE, id, null, etat, su.getId(), null,
                critique ? "Critique : " + String.join(" ; ", raisons) : "Mineur");
        String msg = "Avenant v" + version + " du BC " + bc.get("reference");
        if (critique) {
            notifications.notifierRoleModule(Acces.FINANCE, MODULE, NotificationService.VALIDATION_EN_ATTENTE,
                    msg + " (critique) : avis Finance attendu.", lien(idBc));
        } else if (Acces.aRole(su, Acces.RESPONSABLE_APPRO)) {
            notifierDg(msg + " créé par le Responsable Appro : validation DG attendue.", idBc);
        } else {
            notifications.notifierRoleModule(Acces.RESPONSABLE_APPRO, MODULE, NotificationService.VALIDATION_EN_ATTENTE,
                    msg + " (mineur) : validation attendue.", lien(idBc));
        }
        return lire(id);
    }

    // ------------------------------------------------------------------ Décisions

    /** Avenant mineur : ResponsableAppro autre que le créateur ; repli DG si le créateur est ResponsableAppro. */
    public AvenantDto validerMineur(Integer id, boolean approuve, String commentaire, SessionUser su) {
        Map<String, Object> av = verrouiller(id);
        exigerEtat(av, AvenantBc.ETAT_BROUILLON);
        exigerAutreQueCreateur(av, su);
        boolean createurResp = aRoleUtilisateur((Integer) av.get("id_user_createur"), Acces.RESPONSABLE_APPRO);
        String mention = null;
        if (createurResp || !Acces.aRole(su, Acces.RESPONSABLE_APPRO)) {
            mention = exigerDg(su, createurResp
                    ? "L'avenant a été créé par un Responsable Appro : sa validation revient au DG."
                    : "Validation réservée au Responsable Appro (ou au DG).");
        }
        return decider(av, approuve, commentaire, su, mention, false);
    }

    /** Avenant critique, étape 1 : avis Finance (favorable → EN_ATTENTE_DG, défavorable → REFUSE). */
    public AvenantDto avisFinance(Integer id, boolean favorable, String commentaire, SessionUser su) {
        Map<String, Object> av = verrouiller(id);
        exigerEtat(av, AvenantBc.ETAT_EN_ATTENTE_FINANCE);
        exigerAutreQueCreateur(av, su);
        String mention = exigerFinance(su);
        if (!favorable) return decider(av, false, commentaire, su, mention, true);
        jdbc.update("UPDATE avenant_bc SET etat = ?, id_user_finance = ? WHERE id = ?",
                AvenantBc.ETAT_EN_ATTENTE_DG, su.getId(), id);
        histoEtat.tracer(TYPE_ENTITE, id, AvenantBc.ETAT_EN_ATTENTE_FINANCE, AvenantBc.ETAT_EN_ATTENTE_DG, su.getId(),
                mention, texte("Avis Finance favorable", commentaire));
        notifierDg("Avenant critique v" + av.get("numero_version") + " : avis Finance favorable, décision DG attendue.",
                (Integer) av.get("id_bc"));
        return lire(id);
    }

    /** Avenant critique, étape 2 : décision du DG (poste_dg). */
    public AvenantDto decisionDg(Integer id, boolean approuve, String commentaire, SessionUser su) {
        Map<String, Object> av = verrouiller(id);
        exigerEtat(av, AvenantBc.ETAT_EN_ATTENTE_DG);
        exigerAutreQueCreateur(av, su);
        String mention = exigerDg(su, "Décision réservée au DG (poste_dg) ou à son délégué.");
        return decider(av, approuve, commentaire, su, mention, false);
    }

    private AvenantDto decider(Map<String, Object> av, boolean approuve, String commentaire, SessionUser su,
                               String mention, boolean parFinance) {
        Integer id = (Integer) av.get("id");
        String avant = (String) av.get("etat");
        if (!approuve && (commentaire == null || commentaire.isBlank())) {
            throw new IllegalArgumentException("Le motif du refus est obligatoire.");
        }
        String apres = approuve ? AvenantBc.ETAT_APPLIQUE : AvenantBc.ETAT_REFUSE;
        if (approuve) appliquer(av, su.getId());
        jdbc.update("UPDATE avenant_bc SET etat = ?, date_validation = now(), "
                + (parFinance ? "id_user_finance" : "id_user_dg") + " = ? WHERE id = ?", apres, su.getId(), id);
        histoEtat.tracer(TYPE_ENTITE, id, avant, apres, su.getId(), mention, texte(approuve ? "Appliqué" : "Refusé", commentaire));
        notifications.notifierModule((Integer) av.get("id_user_createur"), MODULE, NotificationService.VALIDATION_EN_ATTENTE,
                "Avenant v" + av.get("numero_version") + " " + (approuve ? "appliqué" : "refusé")
                        + (commentaire == null || commentaire.isBlank() ? "" : " : " + commentaire.trim()),
                lien((Integer) av.get("id_bc")));
        return lire(id);
    }

    /** Applique le snapshot après au BC, à condition qu'il n'ait pas changé depuis la création de l'avenant. */
    private void appliquer(Map<String, Object> av, Integer idUser) {
        Integer idBc = (Integer) av.get("id_bc");
        Map<String, Object> bc = verrouillerBc(idBc);
        if (!ETATS_BC_MODIFIABLES.contains((String) bc.get("etat"))) {
            throw new IllegalStateException("Le BC " + bc.get("reference") + " n'est plus modifiable (état " + bc.get("etat") + ").");
        }
        int version = ((Number) av.get("numero_version")).intValue();
        if (((Number) bc.get("version_contrat")).intValue() != version - 1) {
            throw new IllegalStateException("Le BC a changé de version contractuelle depuis la création de l'avenant : recréez-le.");
        }
        SnapshotBc apres = json.readValue((String) av.get("snapshot_apres"), SnapshotBc.class);
        for (SnapshotLigne l : apres.lignes()) {
            Map<String, Object> cumul = jdbc.queryForMap(
                    "SELECT qte_acceptee_cumulee, qte_facturee_cumulee FROM bon_commande_ligne WHERE id = ? FOR UPDATE", l.id());
            exigerQteSuffisante(l, (BigDecimal) cumul.get("qte_acceptee_cumulee"), (BigDecimal) cumul.get("qte_facturee_cumulee"));
            jdbc.update("""
                    UPDATE bon_commande_ligne SET qte_commandee = ?, prix_unitaire_ht = ?, montant_ht = ?, version = version + 1
                    WHERE id = ?""", l.qteCommandee(), l.prixUnitaireHt(), l.montantHt(), l.id());
        }
        jdbc.update("""
                UPDATE bon_commande SET date_livraison_prevue = ?, conditions_paiement = ?, frais_annexes_ht = ?,
                       montant_ht = ?, montant_tva = ?, montant_ttc = ?, version_contrat = ?, version = version + 1
                WHERE id = ?""", apres.dateLivraisonPrevue(), apres.conditionsPaiement(), apres.fraisAnnexesHt(),
                apres.montantHt(), apres.montantTva(), apres.montantTtc(), version, idBc);
        receptionService.recalculerMontantEngage(idBc);
        histoEtat.tracer(TYPE_ENTITE_BC, idBc, (String) bc.get("etat"), (String) bc.get("etat"), idUser, null,
                "Avenant v" + version + " appliqué");
    }

    // ------------------------------------------------------------------ Lecture

    @Transactional(readOnly = true)
    public List<AvenantDto> lister(Integer idBc) {
        return jdbc.queryForList("SELECT id FROM avenant_bc WHERE id_bc = ? ORDER BY numero_version DESC", Integer.class, idBc)
                .stream().map(this::lire).toList();
    }

    @Transactional(readOnly = true)
    public AvenantDto lire(Integer id) {
        List<Map<String, Object>> r = jdbc.queryForList("""
                SELECT a.*, bc.reference AS ref_bc, COALESCE(uc.nom_complet, uc.login) AS createur,
                       COALESCE(uf.nom_complet, uf.login) AS finance, COALESCE(ud.nom_complet, ud.login) AS dg
                FROM avenant_bc a JOIN bon_commande bc ON bc.id = a.id_bc
                JOIN "user" uc ON uc.id = a.id_user_createur
                LEFT JOIN "user" uf ON uf.id = a.id_user_finance
                LEFT JOIN "user" ud ON ud.id = a.id_user_dg
                WHERE a.id = ?""", id);
        if (r.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Avenant introuvable : #" + id);
        Map<String, Object> a = r.get(0);
        SnapshotBc avant = json.readValue((String) a.get("snapshot_avant"), SnapshotBc.class);
        SnapshotBc apres = json.readValue((String) a.get("snapshot_apres"), SnapshotBc.class);
        String etat = (String) a.get("etat");
        Integer idCreateur = (Integer) a.get("id_user_createur");
        String prochain = switch (etat) {
            case AvenantBc.ETAT_EN_ATTENTE_FINANCE -> "Finance";
            case AvenantBc.ETAT_EN_ATTENTE_DG -> "DG";
            case AvenantBc.ETAT_BROUILLON -> aRoleUtilisateur(idCreateur, Acces.RESPONSABLE_APPRO) ? "DG" : "ResponsableAppro";
            default -> null;
        };
        return new AvenantDto(id, (Integer) a.get("id_bc"), (String) a.get("ref_bc"),
                ((Number) a.get("numero_version")).intValue(), (Boolean) a.get("critique"),
                raisonsCritique(avant, apres, politique.getEntier(CLE_SEUIL_DELAI, 15)), (String) a.get("motif"),
                avant, apres, etat, (String) a.get("createur"), idCreateur, (String) a.get("finance"), (String) a.get("dg"),
                ((java.sql.Timestamp) a.get("date_creation")).toLocalDateTime(),
                a.get("date_validation") == null ? null : ((java.sql.Timestamp) a.get("date_validation")).toLocalDateTime(),
                prochain);
    }

    // ------------------------------------------------------------------ Snapshots

    private SnapshotBc snapshot(Integer idBc) {
        Map<String, Object> bc = jdbc.queryForMap("""
                SELECT date_livraison_prevue, conditions_paiement, frais_annexes_ht, montant_ht, montant_tva, montant_ttc
                FROM bon_commande WHERE id = ?""", idBc);
        List<SnapshotLigne> lignes = jdbc.query("""
                SELECT l.id, a.sku, l.qte_commandee, l.prix_unitaire_ht, l.taux_tva, l.montant_ht
                FROM bon_commande_ligne l JOIN article a ON a.id = l.id_article WHERE l.id_bc = ? ORDER BY l.id""",
                (rs, i) -> new SnapshotLigne(rs.getInt("id"), rs.getString("sku"), q4(rs.getBigDecimal("qte_commandee")),
                        m2(rs.getBigDecimal("prix_unitaire_ht")), m2(rs.getBigDecimal("taux_tva")),
                        m2(rs.getBigDecimal("montant_ht"))), idBc);
        java.sql.Date d = (java.sql.Date) bc.get("date_livraison_prevue");
        return new SnapshotBc(d == null ? null : d.toLocalDate(), ((Number) bc.get("conditions_paiement")).intValue(),
                m2((BigDecimal) bc.get("frais_annexes_ht")), m2((BigDecimal) bc.get("montant_ht")),
                m2((BigDecimal) bc.get("montant_tva")), m2((BigDecimal) bc.get("montant_ttc")), lignes);
    }

    private SnapshotBc appliquerDemande(Integer idBc, SnapshotBc avant, AvenantRequest req) {
        Map<Integer, LigneRequest> demandes = new HashMap<>();
        if (req.lignes() != null) {
            for (LigneRequest l : req.lignes()) {
                if (l == null || l.idBcLigne() == null) throw new IllegalArgumentException("Ligne de BC manquante.");
                if (demandes.put(l.idBcLigne(), l) != null) {
                    throw new IllegalArgumentException("La ligne de BC #" + l.idBcLigne() + " est modifiée deux fois.");
                }
            }
        }
        List<SnapshotLigne> lignes = new ArrayList<>();
        BigDecimal ht = BigDecimal.ZERO;
        BigDecimal tva = BigDecimal.ZERO;
        for (SnapshotLigne a : avant.lignes()) {
            LigneRequest d = demandes.remove(a.id());
            BigDecimal qte = d == null || d.qteCommandee() == null ? a.qteCommandee() : q4(d.qteCommandee());
            BigDecimal pu = d == null || d.prixUnitaireHt() == null ? a.prixUnitaireHt() : m2(d.prixUnitaireHt());
            if (qte.signum() <= 0) throw new IllegalArgumentException("La quantité commandée de " + a.sku() + " doit rester positive.");
            if (pu.signum() < 0) throw new IllegalArgumentException("Le prix unitaire de " + a.sku() + " doit être positif.");
            SnapshotLigne n = new SnapshotLigne(a.id(), a.sku(), qte, pu, a.tauxTva(), m2(qte.multiply(pu)));
            if (d != null) {
                Map<String, Object> cumul = jdbc.queryForMap(
                        "SELECT qte_acceptee_cumulee, qte_facturee_cumulee FROM bon_commande_ligne WHERE id = ?", a.id());
                exigerQteSuffisante(n, (BigDecimal) cumul.get("qte_acceptee_cumulee"), (BigDecimal) cumul.get("qte_facturee_cumulee"));
            }
            lignes.add(n);
            ht = ht.add(n.montantHt());
            tva = tva.add(m2(n.montantHt().multiply(n.tauxTva()).divide(CENT, 6, RoundingMode.HALF_UP)));
        }
        if (!demandes.isEmpty()) {
            throw new IllegalArgumentException("Ligne(s) " + demandes.keySet() + " absente(s) du BC #" + idBc + ".");
        }
        BigDecimal frais = req.fraisAnnexesHt() == null ? avant.fraisAnnexesHt() : m2(req.fraisAnnexesHt());
        if (frais.signum() < 0) throw new IllegalArgumentException("Les frais annexes doivent être positifs.");
        Integer conditions = req.conditionsPaiement() == null ? avant.conditionsPaiement() : req.conditionsPaiement();
        if (conditions < 0) throw new IllegalArgumentException("Les conditions de paiement doivent être positives.");
        LocalDate livraison = req.dateLivraisonPrevue() == null ? avant.dateLivraisonPrevue() : req.dateLivraisonPrevue();
        BigDecimal montantHt = m2(ht.add(frais));
        return new SnapshotBc(livraison, conditions, frais, montantHt, m2(tva), m2(montantHt.add(tva)), lignes);
    }

    private static void exigerQteSuffisante(SnapshotLigne l, BigDecimal acceptee, BigDecimal facturee) {
        BigDecimal mini = acceptee.max(facturee);
        if (l.qteCommandee().compareTo(mini) < 0) {
            throw new IllegalStateException("La quantité de " + l.sku() + " ne peut pas descendre sous "
                    + mini.stripTrailingZeros().toPlainString() + " (déjà reçu ou facturé).");
        }
    }

    // ------------------------------------------------------------------ Droits & utilitaires

    private String exigerFinance(SessionUser su) {
        if (Acces.aRole(su, Acces.FINANCE)) return null;
        int posteDaf = politique.getEntier("poste_daf", 0);
        if (posteDaf > 0) {
            AutoriteApproService.ResolutionPosteDto res = autorite.verifierTitulaireOuDelegue(posteDaf, su.getId(), MODULE);
            if (res.autorise()) return res.mentionDelegation();
        }
        throw new AccesRefuseException("Avis réservé à la Finance (rôle Finance ou poste_daf).");
    }

    private String exigerDg(SessionUser su, String message) {
        if (Acces.aRole(su, Acces.DG)) return null;
        int posteDg = politique.getEntier("poste_dg", 0);
        if (posteDg > 0) {
            AutoriteApproService.ResolutionPosteDto res = autorite.verifierTitulaireOuDelegue(posteDg, su.getId(), MODULE);
            if (res.autorise()) return res.mentionDelegation();
        }
        throw new AccesRefuseException(message);
    }

    private void notifierDg(String message, Integer idBc) {
        int posteDg = politique.getEntier("poste_dg", 0);
        if (posteDg > 0) {
            notifications.notifierPoste(posteDg, MODULE, MODULE, NotificationService.VALIDATION_EN_ATTENTE, message, lien(idBc));
        } else {
            notifications.notifierRoleModule(Acces.DG, MODULE, NotificationService.VALIDATION_EN_ATTENTE, message, lien(idBc));
        }
    }

    private static void exigerAutreQueCreateur(Map<String, Object> av, SessionUser su) {
        if (su == null) throw new AccesRefuseException("Vous devez être connecté");
        if (su.getId().equals(av.get("id_user_createur"))) {
            throw new AccesRefuseException("Le créateur d'un avenant ne peut pas le valider lui-même (RG-DRT-A02).");
        }
    }

    private static void exigerEtat(Map<String, Object> av, String attendu) {
        if (!attendu.equals(av.get("etat"))) {
            throw new IllegalStateException("L'avenant v" + av.get("numero_version") + " est " + av.get("etat")
                    + " (attendu : " + attendu + ").");
        }
    }

    private boolean aRoleUtilisateur(Integer idUser, String role) {
        Integer n = jdbc.queryForObject("""
                SELECT COUNT(*) FROM user_role ur JOIN role r ON r.id = ur.id_role WHERE ur.id_user = ? AND r.libelle = ?""",
                Integer.class, idUser, role);
        return n != null && n > 0;
    }

    private Map<String, Object> verrouiller(Integer id) {
        List<Map<String, Object>> r = jdbc.queryForList("SELECT * FROM avenant_bc WHERE id = ? FOR UPDATE", id);
        if (r.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Avenant introuvable : #" + id);
        return r.get(0);
    }

    private Map<String, Object> verrouillerBc(Integer idBc) {
        List<Map<String, Object>> r = jdbc.queryForList(
                "SELECT id, reference, etat, version_contrat FROM bon_commande WHERE id = ? FOR UPDATE", idBc);
        if (r.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Bon de commande introuvable : #" + idBc);
        return r.get(0);
    }

    private static String lien(Integer idBc) {
        return "/appro/commandes/" + idBc;
    }

    private static String texte(String action, String commentaire) {
        return commentaire == null || commentaire.isBlank() ? action : action + " — " + commentaire.trim();
    }

    private static BigDecimal q4(BigDecimal v) {
        return v.setScale(4, RoundingMode.HALF_UP);
    }

    private static BigDecimal m2(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_UP);
    }
}
