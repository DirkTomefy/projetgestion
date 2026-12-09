package s5.itu.projetgestion.service.approvisionnement.port;

import java.math.BigDecimal;

/** Contrat C9 (P4 -> P1) : montant HT engagé sur les BC hors BROUILLON et ANNULE. */
public interface EngagementAchatPort {

    BigDecimal montantEngage(Integer idUnite, int exercice, String natureBudget);
}
