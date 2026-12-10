package s5.itu.projetgestion.service.approvisionnement.retour;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * RG-RET-05 (P4) : note qualité fournisseur recalculée à chaque réception (BR) validée et à chaque réclamation.
 * <pre>note = clamp(0, 20, 20 × (acceptées / reçues) − nb_réclamations_12_mois)</pre>
 * acceptées = acceptées + requalifiées, reçues = reçues, sur toutes les réceptions validées du fournisseur.
 * Sans aucune réception validée, la note n'est pas modifiée (le fournisseur garde note_qualite_defaut).
 */
@Service
@Transactional
public class NoteQualiteService {

    private static final BigDecimal VINGT = new BigDecimal("20");

    private final JdbcTemplate jdbc;

    public NoteQualiteService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Formule pure (testable sans base). */
    public static BigDecimal calculer(BigDecimal recues, BigDecimal acceptees, long nbReclamations12Mois) {
        if (recues == null || recues.signum() <= 0) {
            throw new IllegalArgumentException("Aucune quantité reçue : note non calculable.");
        }
        BigDecimal acc = acceptees == null ? BigDecimal.ZERO : acceptees.min(recues).max(BigDecimal.ZERO);
        BigDecimal brut = VINGT.multiply(acc).divide(recues, 10, RoundingMode.HALF_UP)
                .subtract(BigDecimal.valueOf(Math.max(0, nbReclamations12Mois)));
        return brut.max(BigDecimal.ZERO).min(VINGT).setScale(2, RoundingMode.HALF_UP);
    }

    /** Recalcule et enregistre tiers.note_qualite ; renvoie la nouvelle note, ou l'actuelle si rien n'est reçu. */
    public BigDecimal recalculer(Integer idTiers) {
        Map<String, Object> q = jdbc.queryForMap("""
                SELECT COALESCE(SUM(rl.qte_recue), 0) AS recues,
                       COALESCE(SUM(rl.qte_acceptee + rl.qte_requalifiee), 0) AS acceptees
                FROM reception_ligne rl
                JOIN reception r ON r.id = rl.id_reception
                JOIN bon_commande bc ON bc.id = r.id_bc
                WHERE bc.id_tiers = ? AND r.etat = 'VALIDEE'""", idTiers);
        BigDecimal recues = (BigDecimal) q.get("recues");
        if (recues.signum() <= 0) {
            return jdbc.queryForObject("SELECT note_qualite FROM tiers WHERE id = ?", BigDecimal.class, idTiers);
        }
        Long nb = jdbc.queryForObject("""
                SELECT COUNT(*) FROM reclamation_fournisseur
                WHERE id_tiers = ? AND date_creation >= now() - INTERVAL '12 months'""", Long.class, idTiers);
        BigDecimal note = calculer(recues, (BigDecimal) q.get("acceptees"), nb == null ? 0 : nb);
        jdbc.update("UPDATE tiers SET note_qualite = ? WHERE id = ?", note, idTiers);
        return note;
    }
}
