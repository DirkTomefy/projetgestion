package s5.itu.projetgestion.service.approvisionnement.port;

import java.math.BigDecimal;

/** Contrat C2 (P5 -> P1, P2, P4) : moteur de stock, CUMP, FIFO et mouvements immuables. */
public interface StockService {

    StockDisponibleDto getStockNetDisponible(Integer idArticle, Integer idDepot);

    Integer enregistrerEntree(EntreeStockCmd cmd);

    Integer enregistrerSortie(SortieStockCmd cmd);

    Integer transferer(TransfertStockCmd cmd);

    Integer ajuster(AjustementInventaireCmd cmd);

    record StockDisponibleDto(
            BigDecimal physiqueDisponible,
            BigDecimal reserve,
            BigDecimal netDisponible,
            BigDecimal quarantaine,
            BigDecimal cump
    ) {}

    record EntreeStockCmd(
            String type,          // ENTREE_INITIALE, RECEPTION ou RETOUR_INTERNE (défaut signalé, vers QUARANTAINE)
            Integer idArticle,
            Integer idEmplacementDestination,
            Integer idLot,
            BigDecimal quantiteBase,
            BigDecimal coutUnitaireBase,
            String typeOrigine,   // STOCK_INITIAL, RECEPTION ou SIGNALEMENT_DEFAUT
            Integer idOrigine,
            String motif,
            Integer idUser
    ) {}

    record SortieStockCmd(
            String type,          // SORTIE_INTERNE, RETOUR_FOURNISSEUR, REBUT
            Integer idArticle,
            Integer idEmplacementSource,
            Integer idLot,
            BigDecimal quantiteBase,
            String typeOrigine,   // DEMANDE_ACHAT, BON_RETOUR, REBUT
            Integer idOrigine,
            String motif,
            Integer idUser
    ) {}

    record TransfertStockCmd(
            Integer idArticle,
            Integer idEmplacementSource,
            Integer idEmplacementDestination,
            Integer idLot,
            BigDecimal quantiteBase,
            BigDecimal coutUnitaireRequalification, // requis uniquement pour QUARANTAINE -> DISPONIBLE
            String typeOrigine,   // TRANSFERT, DEMANDE_ACHAT, REQUALIFICATION
            Integer idOrigine,
            String motif,
            Integer idUser
    ) {}

    record AjustementInventaireCmd(
            Integer idArticle,
            Integer idEmplacement,
            Integer idLot,
            BigDecimal ecartQuantiteBase, // > 0 = entrée, < 0 = sortie
            Integer idInventaire,
            String motif,
            Integer idUser
    ) {}
}
