package s5.itu.projetgestion.service.approvisionnement.commande;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * Bloc A3 — lecture des bons de commande (P4, sprint 1 : écrans liste et fiche squelette).
 * Les transitions (validation, envoi, annulation, clôture) sont dans {@link CommandeWorkflowService}.
 */
@Service
@Transactional(readOnly = true)
public class CommandeLectureService {

    private final JdbcTemplate jdbc;

    public CommandeLectureService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record BcResumeDto(Integer id, String reference, Integer idTiers, String fournisseur, String depot,
                              String uniteImputation, Integer exercice, LocalDate dateCommande,
                              LocalDate dateLivraisonPrevue, BigDecimal montantHt, BigDecimal montantTtc,
                              String etat, Integer versionContrat) {}

    public record BcLigneDto(Integer id, Integer idArticle, String sku, String article, String unite,
                             BigDecimal qteCommandee, BigDecimal prixUnitaireHt, BigDecimal tauxTva,
                             BigDecimal montantHt, BigDecimal qteAccepteeCumulee, BigDecimal qteFactureeCumulee,
                             Integer idDaLigne, String refDa) {}

    public record BcFicheDto(BcResumeDto entete, String consultation, String acheteur, String valideur,
                             Integer conditionsPaiement, BigDecimal fraisAnnexesHt, BigDecimal montantTva,
                             BigDecimal montantEngageHt, String motifClotureAnnulation, LocalDateTime dateCreation,
                             List<BcLigneDto> lignes, Integer idDocumentPdf, List<BcReceptionDto> receptions,
                             CommandeWorkflowService.ActionsBcDto actions) {

        public BcFicheDto avecActions(CommandeWorkflowService.ActionsBcDto a) {
            return new BcFicheDto(entete, consultation, acheteur, valideur, conditionsPaiement, fraisAnnexesHt, montantTva,
                    montantEngageHt, motifClotureAnnulation, dateCreation, lignes, idDocumentPdf, receptions, a);
        }
    }

    public record BcReceptionDto(Integer id, String reference, String numBl, LocalDate dateReception, String etat) {}

    public record PageBcDto(List<BcResumeDto> content, int page, int size, long totalElements, int totalPages) {}

    private static final String SELECT_RESUME = """
            SELECT bc.id, bc.reference, bc.id_tiers, t.raison_sociale, d.libelle AS depot, u.libelle AS unite,
                   bc.exercice, bc.date_commande, bc.date_livraison_prevue, bc.montant_ht, bc.montant_ttc,
                   bc.etat, bc.version_contrat
            FROM bon_commande bc
            JOIN tiers t ON t.id = bc.id_tiers
            JOIN depot d ON d.id = bc.id_depot
            JOIN unite_orga u ON u.id = bc.id_unite_imputation
            """;

    public PageBcDto lister(String etat, String q, int page, int size) {
        int p = Math.max(0, page);
        int s = Math.min(Math.max(1, size), 100);
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        List<Object> args = new ArrayList<>();
        if (etat != null && !etat.isBlank()) {
            where.append(" AND bc.etat = ?");
            args.add(etat.trim());
        }
        if (q != null && !q.isBlank()) {
            where.append(" AND (bc.reference ILIKE ? OR t.raison_sociale ILIKE ?)");
            String motif = "%" + q.trim() + "%";
            args.add(motif);
            args.add(motif);
        }
        Long total = jdbc.queryForObject("""
                SELECT COUNT(*) FROM bon_commande bc JOIN tiers t ON t.id = bc.id_tiers""" + where,
                Long.class, args.toArray());
        List<Object> argsPage = new ArrayList<>(args);
        argsPage.add(s);
        argsPage.add((long) p * s);
        List<BcResumeDto> contenu = jdbc.query(SELECT_RESUME + where + " ORDER BY bc.date_creation DESC, bc.id DESC LIMIT ? OFFSET ?",
                (rs, i) -> resume(rs), argsPage.toArray());
        long tot = total == null ? 0 : total;
        return new PageBcDto(contenu, p, s, tot, (int) ((tot + s - 1) / s));
    }

    public BcFicheDto fiche(Integer id) {
        List<BcFicheDto> res = jdbc.query("""
                SELECT bc.id, bc.reference, bc.id_tiers, t.raison_sociale, d.libelle AS depot, u.libelle AS unite,
                       bc.exercice, bc.date_commande, bc.date_livraison_prevue, bc.montant_ht, bc.montant_ttc,
                       bc.etat, bc.version_contrat, c.reference AS consultation,
                       COALESCE(ua.nom_complet, ua.login) AS acheteur, COALESCE(uv.nom_complet, uv.login) AS valideur,
                       bc.conditions_paiement, bc.frais_annexes_ht, bc.montant_tva, bc.montant_engage_ht,
                       bc.motif_cloture_annulation, bc.date_creation, bc.id_document_pdf
                FROM bon_commande bc
                JOIN tiers t ON t.id = bc.id_tiers
                JOIN depot d ON d.id = bc.id_depot
                JOIN unite_orga u ON u.id = bc.id_unite_imputation
                LEFT JOIN consultation c ON c.id = bc.id_consultation
                JOIN "user" ua ON ua.id = bc.id_acheteur
                LEFT JOIN "user" uv ON uv.id = bc.id_valideur
                WHERE bc.id = ?""", (rs, i) -> new BcFicheDto(
                resume(rs), rs.getString("consultation"), rs.getString("acheteur"), rs.getString("valideur"),
                rs.getInt("conditions_paiement"), rs.getBigDecimal("frais_annexes_ht"), rs.getBigDecimal("montant_tva"),
                rs.getBigDecimal("montant_engage_ht"), rs.getString("motif_cloture_annulation"),
                rs.getTimestamp("date_creation").toLocalDateTime(), List.of(), (Integer) rs.getObject("id_document_pdf"),
                List.of(), null), id);
        if (res.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Bon de commande introuvable : #" + id);
        BcFicheDto f = res.get(0);
        List<BcLigneDto> lignes = jdbc.query("""
                SELECT l.id, l.id_article, a.sku, a.libelle, um.libelle AS unite, l.qte_commandee, l.prix_unitaire_ht,
                       l.taux_tva, l.montant_ht, l.qte_acceptee_cumulee, l.qte_facturee_cumulee, l.id_da_ligne,
                       da.reference AS ref_da
                FROM bon_commande_ligne l
                JOIN article a ON a.id = l.id_article
                JOIN unite_mesure um ON um.id = l.id_unite
                LEFT JOIN demande_achat_ligne dl ON dl.id = l.id_da_ligne
                LEFT JOIN demande_achat da ON da.id = dl.id_da
                WHERE l.id_bc = ? ORDER BY l.id""", (rs, i) -> new BcLigneDto(
                rs.getInt("id"), rs.getInt("id_article"), rs.getString("sku"), rs.getString("libelle"),
                rs.getString("unite"), rs.getBigDecimal("qte_commandee"), rs.getBigDecimal("prix_unitaire_ht"),
                rs.getBigDecimal("taux_tva"), rs.getBigDecimal("montant_ht"), rs.getBigDecimal("qte_acceptee_cumulee"),
                rs.getBigDecimal("qte_facturee_cumulee"), (Integer) rs.getObject("id_da_ligne"), rs.getString("ref_da")), id);
        List<BcReceptionDto> receptions = jdbc.query(
                "SELECT id, reference, num_bl, date_reception, etat FROM reception WHERE id_bc = ? ORDER BY date_reception DESC, id DESC",
                (rs, i) -> new BcReceptionDto(rs.getInt(1), rs.getString(2), rs.getString(3), rs.getDate(4).toLocalDate(),
                        rs.getString(5)), id);
        return new BcFicheDto(f.entete(), f.consultation(), f.acheteur(), f.valideur(), f.conditionsPaiement(),
                f.fraisAnnexesHt(), f.montantTva(), f.montantEngageHt(), f.motifClotureAnnulation(), f.dateCreation(), lignes,
                f.idDocumentPdf(), receptions, null);
    }

    private static BcResumeDto resume(java.sql.ResultSet rs) throws java.sql.SQLException {
        java.sql.Date liv = rs.getDate("date_livraison_prevue");
        return new BcResumeDto(rs.getInt("id"), rs.getString("reference"), rs.getInt("id_tiers"),
                rs.getString("raison_sociale"), rs.getString("depot"), rs.getString("unite"), rs.getInt("exercice"),
                rs.getDate("date_commande").toLocalDate(), liv == null ? null : liv.toLocalDate(),
                rs.getBigDecimal("montant_ht"), rs.getBigDecimal("montant_ttc"), rs.getString("etat"),
                rs.getInt("version_contrat"));
    }
}
