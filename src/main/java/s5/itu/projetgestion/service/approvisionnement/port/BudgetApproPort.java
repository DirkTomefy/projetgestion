package s5.itu.projetgestion.service.approvisionnement.port;

import java.math.BigDecimal;

/** Contrat C1 (P1 -> tous) : situation budgétaire APPROVISIONNEMENT / INVESTISSEMENT d'une unité. */
public interface BudgetApproPort {

    SituationBudgetDto situationAppro(Integer idUnite, int exercice, String natureBudget);

    default SituationBudgetDto situationAppro(Integer idUnite, int exercice) {
        return situationAppro(idUnite, exercice, "APPROVISIONNEMENT");
    }

    record SituationBudgetDto(
            BigDecimal budgetValide,
            BigDecimal engage,
            BigDecimal disponible,
            boolean budgetExistant,
            String natureRetenue
    ) {}
}
