package s5.itu.projetgestion.service.approvisionnement.commande;

import java.math.BigDecimal;
import java.math.RoundingMode;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import s5.itu.projetgestion.repository.approvisionnement.commande.BonCommandeRepository;
import s5.itu.projetgestion.service.approvisionnement.port.EngagementAchatPort;

/**
 * Contrat C9 (P4 -> P1) et formule unique de l'engagé d'un BC (RG-ENG-05), calculée en base pour rester juste
 * quelle que soit la voie de mise à jour des cumuls (JPA ou JDBC sous verrou) :
 * <ul>
 *   <li>BROUILLON, ANNULE : 0 (imposé par le CHECK ck_bc_engage_etat) ;</li>
 *   <li>VALIDE, ENVOYE, PARTIELLEMENT_RECU, RECU : Σ max(qte_commandee, qte_acceptee_cumulee) × PU + frais
 *       (le surplus accepté, RG-REC-05, augmente donc l'engagé) ;</li>
 *   <li>CLOTURE : Σ qte_acceptee_cumulee × PU + frais (le non-livré libère le budget).</li>
 * </ul>
 */
@Service
@Transactional
public class EngagementAchatService implements EngagementAchatPort {

    /** Expression SQL de l'engagé pour l'alias {@code bc} et un état donné (paramètre positionnel). */
    private static final String FORMULE = """
            CASE WHEN ? IN ('BROUILLON', 'ANNULE') THEN 0
                 ELSE ROUND(bc.frais_annexes_ht + COALESCE((
                        SELECT SUM(CASE WHEN ? = 'CLOTURE' THEN l.qte_acceptee_cumulee
                                        ELSE GREATEST(l.qte_commandee, l.qte_acceptee_cumulee) END * l.prix_unitaire_ht)
                        FROM bon_commande_ligne l WHERE l.id_bc = bc.id), 0), 2)
            END""";

    private final BonCommandeRepository bcRepo;
    private final JdbcTemplate jdbc;

    public EngagementAchatService(BonCommandeRepository bcRepo, JdbcTemplate jdbc) {
        this.bcRepo = bcRepo;
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(readOnly = true)
    public BigDecimal montantEngage(Integer idUnite, int exercice, String natureBudget) {
        BigDecimal v = bcRepo.sumMontantEngageHt(idUnite, exercice,
                natureBudget == null || natureBudget.isBlank() ? "APPROVISIONNEMENT" : natureBudget);
        return (v == null ? BigDecimal.ZERO : v).setScale(2, RoundingMode.HALF_UP);
    }

    /** Engagé qu'aurait le BC s'il était à l'état {@code etat} (sans rien écrire). */
    @Transactional(readOnly = true)
    public BigDecimal calculerMontantEngage(Integer idBc, String etat) {
        BigDecimal v = jdbc.queryForObject("SELECT " + FORMULE + " FROM bon_commande bc WHERE bc.id = ?",
                BigDecimal.class, etat, etat, idBc);
        return (v == null ? BigDecimal.ZERO : v).setScale(2, RoundingMode.HALF_UP);
    }

    /**
     * Recalcule montant_engage_ht selon l'état courant du BC en base. Écrit en JDBC (version + 1) :
     * l'appelant qui manipule l'entité JPA doit l'avoir flushée avant et la rafraîchir après.
     */
    public BigDecimal recalculerMontantEngage(Integer idBc) {
        String etat = jdbc.queryForObject("SELECT etat FROM bon_commande WHERE id = ?", String.class, idBc);
        BigDecimal v = calculerMontantEngage(idBc, etat);
        jdbc.update("""
                UPDATE bon_commande SET montant_engage_ht = ?, version = version + 1
                WHERE id = ? AND montant_engage_ht IS DISTINCT FROM ?""", v, idBc, v);
        return v;
    }
}
