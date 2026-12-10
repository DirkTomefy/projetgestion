package s5.itu.projetgestion.service.approvisionnement.socle;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import s5.itu.projetgestion.service.approvisionnement.port.FacturePaiementPort;

/**
 * Implémentation provisoire du contrat C8 en lecture/écriture JDBC directe sur facture_fournisseur,
 * avoir_affectation, paiement_affectation et litige_facture.
 * À supprimer quand le service facturation de P5 fournit sa propre implémentation de {@link FacturePaiementPort}.
 */
@Service
@ConditionalOnMissingBean(FacturePaiementPort.class)
@Transactional
public class FacturePaiementPortJdbc implements FacturePaiementPort {

    public static final String VALIDEE_A_PAYER = "VALIDEE_A_PAYER";
    public static final String PARTIELLEMENT_PAYEE = "PARTIELLEMENT_PAYEE";
    public static final String SOLDEE = "SOLDEE";

    /** Reste à payer calculé en SQL (RG-PAY-05). */
    private static final String RESTE_SQL = """
            (f.total_ttc
             - COALESCE((SELECT SUM(aa.montant) FROM avoir_affectation aa
                         JOIN avoir_fournisseur av ON av.id = aa.id_avoir
                         WHERE aa.id_facture = f.id AND av.etat <> 'ANNULE'), 0)
             - COALESCE((SELECT SUM(pa.montant) FROM paiement_affectation pa WHERE pa.id_facture = f.id), 0))""";

    private final JdbcTemplate jdbc;

    public FacturePaiementPortJdbc(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(readOnly = true)
    public List<FacturePayableDto> facturesPayables(Integer idTiers) {
        String sql = "SELECT f.id, f.reference, f.numero_fournisseur, f.date_echeance, f.total_ttc, "
                + RESTE_SQL + " AS reste, f.etat FROM facture_fournisseur f "
                + "WHERE f.etat IN ('" + VALIDEE_A_PAYER + "', '" + PARTIELLEMENT_PAYEE + "')"
                + (idTiers == null ? "" : " AND f.id_tiers = ?")
                + " ORDER BY f.date_echeance, f.id";
        Object[] args = idTiers == null ? new Object[0] : new Object[]{idTiers};
        return jdbc.query(sql, (rs, i) -> new FacturePayableDto(
                rs.getInt("id"), rs.getString("reference"), rs.getString("numero_fournisseur"),
                rs.getDate("date_echeance").toLocalDate(), rs.getBigDecimal("total_ttc"),
                rs.getBigDecimal("reste").setScale(2, RoundingMode.HALF_UP), rs.getString("etat")), args);
    }

    @Override
    @Transactional(readOnly = true)
    public BigDecimal resteAPayer(Integer idFacture) {
        List<BigDecimal> r = jdbc.queryForList(
                "SELECT " + RESTE_SQL + " FROM facture_fournisseur f WHERE f.id = ?", BigDecimal.class, idFacture);
        if (r.isEmpty()) throw introuvable(idFacture);
        return r.get(0).setScale(2, RoundingMode.HALF_UP);
    }

    @Override
    public void mettreAJourReglement(Integer idFacture, BigDecimal totalPayeAffecte) {
        List<BigDecimal[]> r = jdbc.query("""
                SELECT f.total_ttc,
                       COALESCE((SELECT SUM(aa.montant) FROM avoir_affectation aa
                                 JOIN avoir_fournisseur av ON av.id = aa.id_avoir
                                 WHERE aa.id_facture = f.id AND av.etat <> 'ANNULE'), 0) AS avoirs
                FROM facture_fournisseur f WHERE f.id = ? AND f.etat IN (?, ?, ?)""",
                (rs, i) -> new BigDecimal[]{rs.getBigDecimal(1), rs.getBigDecimal(2)},
                idFacture, VALIDEE_A_PAYER, PARTIELLEMENT_PAYEE, SOLDEE);
        if (r.isEmpty()) {
            throw new IllegalStateException("La facture #" + idFacture + " n'est pas dans un état réglable.");
        }
        BigDecimal paye = totalPayeAffecte == null ? BigDecimal.ZERO : totalPayeAffecte;
        BigDecimal reste = r.get(0)[0].subtract(r.get(0)[1]).subtract(paye).setScale(2, RoundingMode.HALF_UP);
        if (reste.signum() < 0) {
            throw new IllegalStateException("Le reste à payer de la facture #" + idFacture + " deviendrait négatif.");
        }
        String etat = reste.signum() == 0 ? SOLDEE : paye.signum() > 0 ? PARTIELLEMENT_PAYEE : VALIDEE_A_PAYER;
        jdbc.update("UPDATE facture_fournisseur SET etat = ?, version = version + 1 WHERE id = ? AND etat <> ?",
                etat, idFacture, etat);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean peutEnregistrerPaiement(Integer idFacture, Integer idUser) {
        List<Boolean> r = jdbc.queryForList("""
                SELECT f.id_user_saisie = ? AND EXISTS (
                           SELECT 1 FROM litige_facture l
                           WHERE l.id_facture = f.id AND l.id_user = ?
                             AND l.resolution IN ('RESOLU_AVOIR', 'DEBLOQUE_EXCEPTION'))
                FROM facture_fournisseur f WHERE f.id = ?""", Boolean.class, idUser, idUser, idFacture);
        if (r.isEmpty()) throw introuvable(idFacture);
        return !Boolean.TRUE.equals(r.get(0));
    }

    private static ResponseStatusException introuvable(Integer idFacture) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Facture introuvable : #" + idFacture);
    }
}
