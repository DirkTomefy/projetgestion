package s5.itu.projetgestion.service.approvisionnement.port;

import java.math.BigDecimal;
import java.time.LocalDate;

/** Port de lecture des référentiels A0 (implémenté par P1, consommé par P2, P3, P4, P5 sans couplage JPA). */
public interface ReferentielLookupPort {

    ArticleInfoDto lireArticle(Integer idArticle);

    BigDecimal facteurConversion(Integer idArticle, Integer idUnite);

    EmplacementInfoDto lireEmplacement(Integer idEmplacement);

    TiersInfoDto lireTiers(Integer idTiers);

    BigDecimal prixIndicatifActif(Integer idArticle, Integer idUnite, LocalDate date);

    String libelleUnite(Integer idUnite);

    String libelleDepot(Integer idDepot);

    /** Vrai si la famille de l'article impose un arbitrage DG quel que soit le montant (RG-CON-10). */
    default boolean familleExigeArbitrageDg(Integer idArticle) {
        return false;
    }

    record ArticleInfoDto(
            Integer id,
            String sku,
            String libelle,
            String categorie,
            Integer idUniteBase,
            BigDecimal tauxTva,
            String valorisation,
            String tracabilite,
            boolean estStockable,
            boolean actif,
            String typeArticle
    ) {
        public boolean estService() { return "SERVICE".equals(typeArticle); }
    }

    record EmplacementInfoDto(
            Integer id,
            Integer idDepot,
            String code,
            String libelle,
            String type,
            boolean actif
    ) {}

    record TiersInfoDto(
            Integer id,
            String code,
            String raisonSociale,
            String statut,
            Integer delaiPaiement,
            BigDecimal noteQualite,
            String adresse,
            String nif,
            String stat
    ) {}
}
