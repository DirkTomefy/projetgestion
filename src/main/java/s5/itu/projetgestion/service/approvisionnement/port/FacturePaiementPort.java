package s5.itu.projetgestion.service.approvisionnement.port;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** Contrat C8 (P5 -> P3) : factures payables et séparation saisie / paiement (RG-PAY-01..05, RG-DRT-A02 n°3). */
public interface FacturePaiementPort {

    /** Factures VALIDEE_A_PAYER ou PARTIELLEMENT_PAYEE du fournisseur (tous fournisseurs si idTiers est null). */
    List<FacturePayableDto> facturesPayables(Integer idTiers);

    /** Reste = TTC − Σ avoirs imputés − Σ paiements affectés. */
    BigDecimal resteAPayer(Integer idFacture);

    /** Recalcule PARTIELLEMENT_PAYEE / SOLDEE à partir du total payé affecté à la facture. */
    void mettreAJourReglement(Integer idFacture, BigDecimal totalPayeAffecte);

    /** RG-DRT-A02 n°3 : false ssi l'utilisateur a saisi la facture ET débloqué son litige. */
    boolean peutEnregistrerPaiement(Integer idFacture, Integer idUser);

    record FacturePayableDto(Integer idFacture, String reference, String numeroFournisseur,
                             LocalDate dateEcheance, BigDecimal totalTtc, BigDecimal resteAPayer, String etat) {}
}
