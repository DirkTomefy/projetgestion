package s5.itu.projetgestion.approvisionnement;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.transaction.support.TransactionTemplate;
import s5.itu.projetgestion.model.approvisionnement.stock.StockSolde;
import s5.itu.projetgestion.repository.approvisionnement.stock.StockSoldeRepository;
import s5.itu.projetgestion.service.approvisionnement.port.StockService;
import s5.itu.projetgestion.service.approvisionnement.port.StockService.EntreeStockCmd;
import s5.itu.projetgestion.service.approvisionnement.port.StockService.SortieStockCmd;
import s5.itu.projetgestion.service.approvisionnement.port.StockService.StockDisponibleDto;

/**
 * Critères « Terminé quand » P5 Sprint 1 (contrat C2) sur la base tovogestion_test.
 * Les données sont créées avec un suffixe unique puis supprimées : les tests ne sont pas @Transactional
 * pour pouvoir vérifier le verrouillage optimiste entre deux transactions réelles.
 */
@SpringBootTest
class StockServiceTest {

    @Autowired private StockService stockService;
    @Autowired private StockSoldeRepository stockSoldeRepo;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private TransactionTemplate tx;

    private String suffixe;
    private int idUser;
    private int idArticle;
    private int idDepot;
    private int idDispo;
    private int idQuarantaine;

    @BeforeEach
    void creerReferentiel() {
        suffixe = UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        idUser = jdbc.queryForObject("SELECT id FROM \"user\" WHERE login = 'admin'", Integer.class);
        int idFamille = inserer("INSERT INTO famille_article (code, libelle) VALUES (?, 'Famille test') RETURNING id", "FAM-" + suffixe);
        int idUnite = inserer("INSERT INTO unite_mesure (code, libelle) VALUES (?, 'Unité test') RETURNING id", "U-" + suffixe);
        idArticle = jdbc.queryForObject("""
                INSERT INTO article (sku, libelle, id_famille, categorie, id_unite_base, valorisation)
                VALUES (?, 'Matière test', ?, 'MATIERE_PREMIERE', ?, 'CUMP') RETURNING id""",
                Integer.class, "SKU-" + suffixe, idFamille, idUnite);
        int idEntite = inserer("INSERT INTO entite_legale (code, libelle) VALUES (?, 'Entité test') RETURNING id", "EL-" + suffixe);
        int idSite = jdbc.queryForObject("INSERT INTO site (id_entite_legale, code, libelle) VALUES (?, ?, 'Site test') RETURNING id",
                Integer.class, idEntite, "SITE-" + suffixe);
        idDepot = jdbc.queryForObject("INSERT INTO depot (id_site, code, libelle) VALUES (?, ?, 'Dépôt test') RETURNING id",
                Integer.class, idSite, "DEP-" + suffixe);
        idDispo = emplacement("DISPO", "DISPONIBLE");
        idQuarantaine = emplacement("QUAR", "QUARANTAINE");
    }

    @AfterEach
    void nettoyer() {
        jdbc.update("DELETE FROM couche_stock_fifo WHERE id_article = ?", idArticle);
        jdbc.update("DELETE FROM mouvement_stock WHERE id_article = ?", idArticle);
        jdbc.update("DELETE FROM stock_solde WHERE id_article = ?", idArticle);
        jdbc.update("DELETE FROM valorisation_article_depot WHERE id_article = ?", idArticle);
        jdbc.update("DELETE FROM emplacement WHERE id_depot = ?", idDepot);
        jdbc.update("DELETE FROM depot WHERE code = ?", "DEP-" + suffixe);
        jdbc.update("DELETE FROM site WHERE code = ?", "SITE-" + suffixe);
        jdbc.update("DELETE FROM entite_legale WHERE code = ?", "EL-" + suffixe);
        jdbc.update("DELETE FROM article WHERE id = ?", idArticle);
        jdbc.update("DELETE FROM famille_article WHERE code = ?", "FAM-" + suffixe);
        jdbc.update("DELETE FROM unite_mesure WHERE code = ?", "U-" + suffixe);
    }

    @Test
    void cumpPondereSurDeuxReceptions() {
        entrer(idDispo, "40", "9000");
        entrer(idDispo, "55", "9500");

        StockDisponibleDto s = stockService.getStockNetDisponible(idArticle, idDepot);
        // (40 × 9 000 + 55 × 9 500) / 95 = 9 289,47368… → 9 289,4737
        assertEquals(new BigDecimal("9289.4737"), s.cump());
        assertEquals(0, new BigDecimal("95").compareTo(s.physiqueDisponible()));
        assertEquals(0, new BigDecimal("95").compareTo(s.netDisponible()));
    }

    @Test
    void quarantaineSansValeurNeChangePasLeCump() {
        entrer(idDispo, "55", "9500");
        // Refus qualité : entrée en QUARANTAINE à coût nul (RG-STK-05)
        stockService.enregistrerEntree(new EntreeStockCmd("RECEPTION", idArticle, idQuarantaine, null,
                new BigDecimal("5"), BigDecimal.ZERO, "RECEPTION", 0, "Refus qualité test", idUser));

        StockDisponibleDto s = stockService.getStockNetDisponible(idArticle, idDepot);
        assertEquals(new BigDecimal("9500.0000"), s.cump());
        assertEquals(0, new BigDecimal("55").compareTo(s.physiqueDisponible()));
        assertEquals(0, new BigDecimal("5").compareTo(s.quarantaine()));
    }

    @Test
    void sortieSuperieureAuStockRefuseeEn409SansMouvement() {
        entrer(idDispo, "10", "1000");
        SortieStockCmd trop = new SortieStockCmd("SORTIE_INTERNE", idArticle, idDispo, null,
                new BigDecimal("11"), "DEMANDE_ACHAT", 0, "Sortie test", idUser);

        // IllegalStateException → 409 Conflict via GlobalExceptionHandler
        assertThrows(IllegalStateException.class, () -> stockService.enregistrerSortie(trop));

        Integer nbSorties = jdbc.queryForObject(
                "SELECT COUNT(*) FROM mouvement_stock WHERE id_article = ? AND type = 'SORTIE_INTERNE'",
                Integer.class, idArticle);
        assertEquals(0, nbSorties);
        assertEquals(0, new BigDecimal("10").compareTo(stockService.getStockNetDisponible(idArticle, idDepot).physiqueDisponible()));
    }

    @Test
    void sortieValoriseeAuCumpEtStockDiminue() {
        entrer(idDispo, "40", "9000");
        entrer(idDispo, "55", "9500");
        stockService.enregistrerSortie(new SortieStockCmd("SORTIE_INTERNE", idArticle, idDispo, null,
                new BigDecimal("12"), "DEMANDE_ACHAT", 0, "Servie sur stock test", idUser));

        StockDisponibleDto s = stockService.getStockNetDisponible(idArticle, idDepot);
        assertEquals(0, new BigDecimal("83").compareTo(s.physiqueDisponible()));
        assertEquals(new BigDecimal("9289.4737"), s.cump(), "Une sortie ne modifie pas le CUMP");
        BigDecimal valeur = jdbc.queryForObject(
                "SELECT valeur FROM mouvement_stock WHERE id_article = ? AND type = 'SORTIE_INTERNE'",
                BigDecimal.class, idArticle);
        assertEquals(new BigDecimal("111473.68"), valeur); // 12 × 9 289,4737
    }

    @Test
    void ecritureConcurrenteSurUnSoldeDetecteeParVersion() {
        entrer(idDispo, "10", "1000");
        // Transaction 1 lit le solde (version n)…
        StockSolde perime = tx.execute(st -> stockSoldeRepo
                .findByIdArticleAndIdEmplacementAndIdLotIsNull(idArticle, idDispo).orElseThrow());
        // … pendant qu'une transaction 2 le modifie (version n + 1)
        entrer(idDispo, "1", "1000");
        // La transaction 1 tente d'écrire sa copie périmée → ObjectOptimisticLockingFailureException → 409
        perime.setQuantite(new BigDecimal("999"));
        assertThrows(ObjectOptimisticLockingFailureException.class,
                () -> tx.executeWithoutResult(st -> stockSoldeRepo.saveAndFlush(perime)));
        assertEquals(0, new BigDecimal("11").compareTo(stockService.getStockNetDisponible(idArticle, idDepot).physiqueDisponible()));
    }

    // ------------------------------------------------------------------ utilitaires

    private void entrer(int idEmplacement, String qte, String cout) {
        stockService.enregistrerEntree(new EntreeStockCmd("RECEPTION", idArticle, idEmplacement, null,
                new BigDecimal(qte), new BigDecimal(cout), "RECEPTION", 0, "Entrée test", idUser));
    }

    private int emplacement(String code, String type) {
        return jdbc.queryForObject("INSERT INTO emplacement (id_depot, code, libelle, type) VALUES (?, ?, ?, ?) RETURNING id",
                Integer.class, idDepot, code, code, type);
    }

    private int inserer(String sql, String code) {
        return jdbc.queryForObject(sql, Integer.class, code);
    }
}
