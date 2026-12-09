package s5.itu.projetgestion.dto.approvisionnement.demande;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

public record DemandeAchatResumeDto(
        Integer id,
        String reference,
        String nature,
        Integer idUniteEmettrice,
        String uniteEmettrice,
        Integer idUniteImputation,
        String uniteImputation,
        Integer idDemandeur,
        String demandeur,
        Integer idPosteValideurN1,
        String posteValideurN1,
        Integer idDepotCible,
        String depotCible,
        LocalDate dateSouhaitee,
        String justification,
        String etat,
        int nbLignes,
        BigDecimal montantIndicatifTotal,
        LocalDateTime dateCreation,
        boolean peutValiderN1
) {}
