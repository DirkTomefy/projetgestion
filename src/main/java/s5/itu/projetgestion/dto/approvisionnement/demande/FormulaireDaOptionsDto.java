package s5.itu.projetgestion.dto.approvisionnement.demande;

import java.math.BigDecimal;
import java.util.List;

public record FormulaireDaOptionsDto(
        Integer idUniteDefaut,
        boolean peutCreerMatierePremiere,
        List<UniteOption> unitesOrga,
        List<DepotOption> depots,
        List<ArticleOption> articles,
        boolean peutChoisirImputation
) {
    public record UniteOption(Integer id, String code, String libelle, String type, String uniteMere) {}

    public record DepotOption(Integer id, String code, String libelle) {}

    public record ArticleOption(
            Integer id,
            String sku,
            String libelle,
            String typeArticle,
            String categorie,
            Integer idUniteBase,
            String uniteBaseCode,
            String uniteBaseLibelle,
            List<UniteConversionOption> unites
    ) {}

    public record UniteConversionOption(
            Integer idUnite,
            String code,
            String libelle,
            BigDecimal facteur
    ) {}
}
