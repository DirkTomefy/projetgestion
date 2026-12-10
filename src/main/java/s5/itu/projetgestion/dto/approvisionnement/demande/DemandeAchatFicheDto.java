package s5.itu.projetgestion.dto.approvisionnement.demande;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

public record DemandeAchatFicheDto(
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
        String motifRefusAnnulation,
        LocalDateTime dateServieStock,
        LocalDateTime dateReceptionInterne,
        LocalDateTime dateCreation,
        Integer version,
        BigDecimal montantIndicatifTotal,
        List<LigneDto> lignes,
        List<HistoDto> historique,
        ActionsDto actions
) {
    public record LigneDto(
            Integer id,
            Integer idArticle,
            String articleSku,
            String articleLibelle,
            String articleCategorie,
            Integer idUnite,
            String uniteLibelle,
            Integer idUniteBase,
            String uniteBaseLibelle,
            BigDecimal qteDemandee,
            BigDecimal qteBaseDemandee,
            BigDecimal qteServieStock,
            BigDecimal qteAAcheter,
            BigDecimal prixIndicatif,
            String etat,
            String commentaire,
            BigDecimal stockPhysiqueDisponible,
            BigDecimal stockReserve,
            BigDecimal stockNetDisponible,
            BigDecimal stockNetDepotCible,
            boolean peutAnnuler,
            boolean peutServirStock
    ) {}

    public record HistoDto(
            Integer id,
            Integer idLigne,
            String etatAvant,
            String etatApres,
            String action,
            Integer idUser,
            String auteur,
            String mentionDelegation,
            String commentaire,
            LocalDateTime dateAction
    ) {}

    public record ActionsDto(
            boolean peutModifier,
            boolean peutSoumettre,
            boolean peutValiderN1,
            boolean peutRefuserN1,
            boolean peutAnnuler,
            boolean peutConfirmerReception
    ) {}
}
