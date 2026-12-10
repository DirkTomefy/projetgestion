package s5.itu.projetgestion.service.approvisionnement.commande;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Historique des services achetés (les services ne se stockent pas) : lignes de BC engagés (hors BROUILLON et ANNULE)
 * portant sur un article de type SERVICE. « Réalisé » = quantité acceptée à la réception, « facturé » = quantité facturée.
 */
@Service
@Transactional(readOnly = true)
public class ServiceAchatService {

    private static final String BC_ENGAGE = "bc.etat NOT IN ('BROUILLON', 'ANNULE')";

    private final JdbcTemplate jdbc;

    public ServiceAchatService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record AchatServiceDto(Integer idBc, String referenceBc, String etatBc, LocalDate dateCommande,
                                  Integer exercice, Integer idTiers, String fournisseur, Integer idArticle, String sku,
                                  String service, String unite, BigDecimal qteCommandee, BigDecimal qteRealisee,
                                  BigDecimal qteFacturee, BigDecimal prixUnitaireHt, BigDecimal montantHt,
                                  String uniteImputation, Integer idDa, String referenceDa) {}

    public record PageAchatServiceDto(List<AchatServiceDto> content, int page, int size, long totalElements,
                                      int totalPages) {}

    /** Historique : une ligne par ligne de BC engagé portant sur un service, la plus récente d'abord. */
    public PageAchatServiceDto historique(Integer idArticle, Integer exercice, Integer idTiers, String q, int page, int size) {
        int p = Math.max(0, page);
        int s = Math.min(Math.max(1, size), 100);
        List<Object> args = new ArrayList<>();
        StringBuilder where = new StringBuilder(" WHERE a.type_article = 'SERVICE' AND " + BC_ENGAGE
                + filtreBc(exercice, idTiers, args));
        if (idArticle != null) { where.append(" AND a.id = ?"); args.add(idArticle); }
        if (q != null && !q.isBlank()) {
            where.append(" AND (a.sku ILIKE ? OR a.libelle ILIKE ? OR bc.reference ILIKE ? OR t.raison_sociale ILIKE ?)");
            String m = "%" + q.trim() + "%";
            for (int i = 0; i < 4; i++) args.add(m);
        }
        String from = """

                FROM bon_commande_ligne bcl
                JOIN bon_commande bc ON bc.id = bcl.id_bc
                JOIN article a ON a.id = bcl.id_article
                JOIN tiers t ON t.id = bc.id_tiers
                JOIN unite_mesure u ON u.id = bcl.id_unite
                JOIN unite_orga uo ON uo.id = bc.id_unite_imputation
                LEFT JOIN demande_achat_ligne dal ON dal.id = bcl.id_da_ligne
                LEFT JOIN demande_achat da ON da.id = dal.id_da
                """;
        Long total = jdbc.queryForObject("SELECT COUNT(*)" + from + where, Long.class, args.toArray());
        List<Object> a = new ArrayList<>(args);
        a.add(s);
        a.add((long) p * s);
        List<AchatServiceDto> contenu = jdbc.query("""
                SELECT bc.id AS id_bc, bc.reference AS ref_bc, bc.etat, bc.date_commande, bc.exercice, t.id AS id_tiers,
                       t.raison_sociale, a.id AS id_article, a.sku, a.libelle, u.libelle AS unite,
                       bcl.qte_commandee, bcl.qte_acceptee_cumulee, bcl.qte_facturee_cumulee, bcl.prix_unitaire_ht,
                       bcl.montant_ht, uo.libelle AS unite_imputation, da.id AS id_da, da.reference AS ref_da""" + from + where
                        + " ORDER BY bc.date_commande DESC, bc.id DESC, bcl.id LIMIT ? OFFSET ?",
                (rs, i) -> new AchatServiceDto(rs.getInt("id_bc"), rs.getString("ref_bc"), rs.getString("etat"),
                        rs.getDate("date_commande").toLocalDate(), rs.getInt("exercice"), rs.getInt("id_tiers"),
                        rs.getString("raison_sociale"), rs.getInt("id_article"), rs.getString("sku"),
                        rs.getString("libelle"), rs.getString("unite"), rs.getBigDecimal("qte_commandee"),
                        rs.getBigDecimal("qte_acceptee_cumulee"), rs.getBigDecimal("qte_facturee_cumulee"),
                        rs.getBigDecimal("prix_unitaire_ht"), rs.getBigDecimal("montant_ht"),
                        rs.getString("unite_imputation"), (Integer) rs.getObject("id_da"), rs.getString("ref_da")),
                a.toArray());
        long tot = total == null ? 0 : total;
        return new PageAchatServiceDto(contenu, p, s, tot, (int) ((tot + s - 1) / s));
    }

    private static String filtreBc(Integer exercice, Integer idTiers, List<Object> args) {
        StringBuilder f = new StringBuilder();
        if (exercice != null) { f.append(" AND bc.exercice = ?"); args.add(exercice); }
        if (idTiers != null) { f.append(" AND bc.id_tiers = ?"); args.add(idTiers); }
        return f.toString();
    }
}
