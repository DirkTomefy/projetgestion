package s5.itu.projetgestion.service.approvisionnement.commande;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import s5.itu.projetgestion.model.approvisionnement.commande.BonCommande;
import s5.itu.projetgestion.model.approvisionnement.commande.BonCommandeLigne;
import s5.itu.projetgestion.repository.approvisionnement.commande.BonCommandeLigneRepository;
import s5.itu.projetgestion.repository.approvisionnement.commande.BonCommandeRepository;
import s5.itu.projetgestion.service.approvisionnement.port.EngagementAchatPort;

/**
 * Contrat C9 (P4 -> P1) et formule unique de l'engagé d'un BC (RG-ENG-05).
 * <ul>
 *   <li>BROUILLON, ANNULE : 0 (imposé par le CHECK ck_bc_engage_etat) ;</li>
 *   <li>VALIDE, ENVOYE, PARTIELLEMENT_RECU, RECU : Σ max(qte_commandee, qte_acceptee_cumulee) × PU + frais ;</li>
 *   <li>CLOTURE : Σ qte_acceptee_cumulee × PU + frais (le non-livré libère le budget).</li>
 * </ul>
 */
@Service
@Transactional
public class EngagementAchatService implements EngagementAchatPort {

    private final BonCommandeRepository bcRepo;
    private final BonCommandeLigneRepository bcLigneRepo;

    public EngagementAchatService(BonCommandeRepository bcRepo, BonCommandeLigneRepository bcLigneRepo) {
        this.bcRepo = bcRepo;
        this.bcLigneRepo = bcLigneRepo;
    }

    @Override
    @Transactional(readOnly = true)
    public BigDecimal montantEngage(Integer idUnite, int exercice, String natureBudget) {
        BigDecimal v = bcRepo.sumMontantEngageHt(idUnite, exercice,
                natureBudget == null || natureBudget.isBlank() ? "APPROVISIONNEMENT" : natureBudget);
        return (v == null ? BigDecimal.ZERO : v).setScale(2, RoundingMode.HALF_UP);
    }

    /** Calcule l'engagé du BC selon son état courant, sans le persister. */
    @Transactional(readOnly = true)
    public BigDecimal calculerMontantEngage(BonCommande bc) {
        return calculer(bc.getEtat(), bc.getFraisAnnexesHt(), bcLigneRepo.findByIdBcOrderByIdAsc(bc.getId()));
    }

    /** Recalcule et affecte montant_engage_ht (l'appelant sauvegarde le BC). */
    public BigDecimal recalculerMontantEngage(BonCommande bc) {
        BigDecimal v = calculerMontantEngage(bc);
        bc.setMontantEngageHt(v);
        return v;
    }

    static BigDecimal calculer(String etat, BigDecimal frais, List<BonCommandeLigne> lignes) {
        if (etat == null || BonCommande.ETAT_BROUILLON.equals(etat) || BonCommande.ETAT_ANNULE.equals(etat)) {
            return BigDecimal.ZERO.setScale(2);
        }
        boolean cloture = BonCommande.ETAT_CLOTURE.equals(etat);
        BigDecimal total = frais == null ? BigDecimal.ZERO : frais;
        for (BonCommandeLigne l : lignes) {
            BigDecimal acceptee = l.getQteAccepteeCumulee() == null ? BigDecimal.ZERO : l.getQteAccepteeCumulee();
            BigDecimal qte = cloture ? acceptee : l.getQteCommandee().max(acceptee);
            total = total.add(qte.multiply(l.getPrixUnitaireHt()));
        }
        return total.setScale(2, RoundingMode.HALF_UP);
    }
}
