package s5.itu.projetgestion.dto.approvisionnement.demande;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public record DemandeAchatRequest(
        String nature,
        Integer idUniteImputation,
        Integer idDepotCible,
        LocalDate dateSouhaitee,
        String justification,
        List<LigneRequest> lignes
) {
    public record LigneRequest(
            Integer idArticle,
            Integer idUnite,
            BigDecimal qteDemandee,
            BigDecimal prixIndicatif,
            String commentaire
    ) {}
}
