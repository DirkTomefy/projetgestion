package s5.itu.projetgestion.service.approvisionnement.reception;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import s5.itu.projetgestion.model.approvisionnement.reception.ReceptionLigne;
import s5.itu.projetgestion.repository.approvisionnement.retour.ReclamationFournisseurRepository;

/**
 * Outils partagés réception / réclamation / retour :
 * note qualité fournisseur (RG-RET-01..05) et quantités encore en quarantaine pour une ligne de réception.
 */
@Service
@Transactional
public class QualiteFournisseurService {

    private static final BigDecimal VINGT = new BigDecimal("20");

    private final JdbcTemplate jdbc;
    private final ReclamationFournisseurRepository reclamationRepo;

    public QualiteFournisseurService(JdbcTemplate jdbc, ReclamationFournisseurRepository reclamationRepo) {
        this.jdbc = jdbc;
        this.reclamationRepo = reclamationRepo;
    }

    /**
     * note = clamp(0, 20, 20 × (acceptées + requalifiées) / reçues − nb réclamations des 12 derniers mois),
     * sur les réceptions VALIDEE du fournisseur. Sans aucune quantité reçue, la note actuelle est conservée
     * (seules les réclamations la font baisser). L'appelant doit avoir flushé ses écritures JPA.
     */
    public BigDecimal recalculerNoteQualite(Integer idTiers) {
        if (idTiers == null) return null;
        BigDecimal[] sommes = jdbc.query("""
                SELECT COALESCE(SUM(rl.qte_recue), 0), COALESCE(SUM(rl.qte_acceptee + rl.qte_requalifiee), 0)
                FROM reception_ligne rl
                JOIN reception r ON r.id = rl.id_reception
                JOIN bon_commande bc ON bc.id = r.id_bc
                WHERE bc.id_tiers = ? AND r.etat = 'VALIDEE'""",
                rs -> { rs.next(); return new BigDecimal[]{rs.getBigDecimal(1), rs.getBigDecimal(2)}; }, idTiers);
        long nbReclamations = reclamationRepo.countByIdTiersAndDateCreationAfter(idTiers, LocalDateTime.now().minusMonths(12));
        BigDecimal base;
        if (sommes[0].signum() > 0) {
            base = VINGT.multiply(sommes[1]).divide(sommes[0], 4, RoundingMode.HALF_UP);
        } else {
            BigDecimal actuelle = jdbc.queryForObject("SELECT note_qualite FROM tiers WHERE id = ?", BigDecimal.class, idTiers);
            if (nbReclamations == 0) return actuelle;
            base = VINGT; // pas encore de livraison mesurée : on part du maximum
        }
        BigDecimal note = base.subtract(BigDecimal.valueOf(nbReclamations))
                .max(BigDecimal.ZERO).min(VINGT).setScale(2, RoundingMode.HALF_UP);
        jdbc.update("UPDATE tiers SET note_qualite = ? WHERE id = ?", note, idTiers);
        return note;
    }

    /** Quantité (unité d'achat) déjà engagée dans des bons de retour pour cette ligne de réception. */
    @Transactional(readOnly = true)
    public BigDecimal quantiteRetournee(Integer idReceptionLigne) {
        BigDecimal v = jdbc.queryForObject(
                "SELECT COALESCE(SUM(quantite), 0) FROM bon_retour_ligne WHERE id_reception_ligne = ?",
                BigDecimal.class, idReceptionLigne);
        return v == null ? BigDecimal.ZERO : v;
    }

    /** Quantité encore en quarantaine (ni requalifiée, ni retournée) : base de la requalification et du retour. */
    @Transactional(readOnly = true)
    public BigDecimal quantiteEnQuarantaine(ReceptionLigne l) {
        return l.getQteRefusee().subtract(l.getQteRequalifiee()).subtract(quantiteRetournee(l.getId()))
                .max(BigDecimal.ZERO);
    }
}
