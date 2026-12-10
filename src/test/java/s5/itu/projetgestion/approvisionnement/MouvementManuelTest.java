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
import s5.itu.projetgestion.service.approvisionnement.port.StockService;
import s5.itu.projetgestion.service.approvisionnement.port.StockService.EntreeStockCmd;
import s5.itu.projetgestion.service.approvisionnement.port.StockService.StockDisponibleDto;
import s5.itu.projetgestion.service.approvisionnement.stock.MouvementManuelService;
import s5.itu.projetgestion.service.approvisionnement.stock.MouvementManuelService.RebutRequest;
import s5.itu.projetgestion.service.approvisionnement.stock.MouvementManuelService.TransfertRequest;
import s5.itu.projetgestion.service.approvisionnement.stock.StockServiceImpl;

/**
 * P5 Sprint 2 — modales transfert et rebut (motif obligatoire) et journal relié aux documents d'origine.
 * Référentiel propre (2 dépôts) créé avec un suffixe unique puis supprimé.
 */
@SpringBootTest
class MouvementManuelTest {

    @Autowired private MouvementManuelService manuel;
    @Autowired private StockService stockService;
    @Autowired private StockServiceImpl stockImpl;
    @Autowired private JdbcTemplate jdbc;

    private String suffixe;
    private int idUser;
    private int idArticle;
    private int idSite;
    private int idDepot1;
    private int idDepot2;
    private int dispo1;
    private int quar1;
    private int dispo2;

    @BeforeEach
    void creerReferentiel() {
        suffixe = UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        idUser = jdbc.queryForObject("SELECT id FROM \"user\" WHERE login = 'admin'", Integer.class);
        int idFamille = jdbc.queryForObject("INSERT INTO famille_article (code, libelle) VALUES (?, 'Famille test') RETURNING id",
                Integer.class, "FMM-" + suffixe);
        int idUnite = jdbc.queryForObject("INSERT INTO unite_mesure (code, libelle) VALUES (?, 'Unité test') RETURNING id",
                Integer.class, "UMM-" + suffixe);
        idArticle = jdbc.queryForObject("""
                INSERT INTO article (sku, libelle, id_famille, categorie, id_unite_base, valorisation)
                VALUES (?, 'Composant test', ?, 'MATIERE_PREMIERE', ?, 'CUMP') RETURNING id""",
                Integer.class, "SMM-" + suffixe, idFamille, idUnite);
        int idEntite = jdbc.queryForObject("INSERT INTO entite_legale (code, libelle) VALUES (?, 'Entité test') RETURNING id",
                Integer.class, "EMM-" + suffixe);
        idSite = jdbc.queryForObject("INSERT INTO site (id_entite_legale, code, libelle) VALUES (?, ?, 'Site test') RETURNING id",
                Integer.class, idEntite, "SIMM-" + suffixe);
        idDepot1 = depot("D1MM-");
        idDepot2 = depot("D2MM-");
        dispo1 = emplacement(idDepot1, "DISPO1", "DISPONIBLE");
        quar1 = emplacement(idDepot1, "QUAR1", "QUARANTAINE");
        dispo2 = emplacement(idDepot2, "DISPO2", "DISPONIBLE");
    }

    @AfterEach
    void nettoyer() {
        jdbc.update("DELETE FROM couche_stock_fifo WHERE id_article = ?", idArticle);
        jdbc.update("DELETE FROM mouvement_stock WHERE id_article = ?", idArticle);
        jdbc.update("DELETE FROM stock_solde WHERE id_article = ?", idArticle);
        jdbc.update("DELETE FROM valorisation_article_depot WHERE id_article = ?", idArticle);
        jdbc.update("DELETE FROM emplacement WHERE id_depot IN (?, ?)", idDepot1, idDepot2);
        jdbc.update("DELETE FROM depot WHERE id IN (?, ?)", idDepot1, idDepot2);
        jdbc.update("DELETE FROM site WHERE id = ?", idSite);
        jdbc.update("DELETE FROM entite_legale WHERE code = ?", "EMM-" + suffixe);
        jdbc.update("DELETE FROM article WHERE id = ?", idArticle);
        jdbc.update("DELETE FROM famille_article WHERE code = ?", "FMM-" + suffixe);
        jdbc.update("DELETE FROM unite_mesure WHERE code = ?", "UMM-" + suffixe);
    }

    @Test
    void transfertSansMotifRefuseSansMouvement() {
        entrer(dispo1, "10", "1000");
        assertThrows(IllegalArgumentException.class,
                () -> manuel.transferer(new TransfertRequest(idArticle, dispo1, dispo2, null, new BigDecimal("2"), "  "), idUser));
        assertThrows(IllegalArgumentException.class,
                () -> manuel.mettreAuRebut(new RebutRequest(idArticle, dispo1, null, new BigDecimal("2"), "abc"), idUser));
        assertEquals(0, nbMouvements("TRANSFERT") + nbMouvements("REBUT"));
    }

    @Test
    void transfertSuperieurAuStockRefuseEn409() {
        entrer(dispo1, "10", "1000");
        assertThrows(IllegalStateException.class,
                () -> manuel.transferer(new TransfertRequest(idArticle, dispo1, dispo2, null, new BigDecimal("11"), "Réassort site 2"), idUser));
        assertEquals(0, nbMouvements("TRANSFERT"));
    }

    @Test
    void transfertInterDepotsRecalculeLeCumpDArrivee() {
        entrer(dispo1, "10", "1000");
        entrer(dispo2, "10", "2000");

        manuel.transferer(new TransfertRequest(idArticle, dispo1, dispo2, null, new BigDecimal("10"), "Réassort site 2"), idUser);

        StockDisponibleDto d1 = stockService.getStockNetDisponible(idArticle, idDepot1);
        StockDisponibleDto d2 = stockService.getStockNetDisponible(idArticle, idDepot2);
        assertEquals(0, BigDecimal.ZERO.compareTo(d1.physiqueDisponible()));
        assertEquals(0, new BigDecimal("20").compareTo(d2.physiqueDisponible()));
        // (10 × 1 000 + 10 × 2 000) / 20 = 1 500
        assertEquals(0, new BigDecimal("1500").compareTo(d2.cump()));
        String motif = jdbc.queryForObject("SELECT motif FROM mouvement_stock WHERE id_article = ? AND type = 'TRANSFERT'",
                String.class, idArticle);
        assertEquals("Réassort site 2", motif);
    }

    @Test
    void sortieDeQuarantaineParTransfertRefusee() {
        stockService.enregistrerEntree(new EntreeStockCmd("RECEPTION", idArticle, quar1, null,
                new BigDecimal("5"), BigDecimal.ZERO, "RECEPTION", 0, "Refus qualité", idUser));
        assertThrows(IllegalArgumentException.class,
                () -> manuel.transferer(new TransfertRequest(idArticle, quar1, dispo1, null, new BigDecimal("5"), "Remise en stock"), idUser));
    }

    @Test
    void rebutBaisseStockEtValeurAuCump() {
        entrer(dispo1, "10", "1000");
        manuel.mettreAuRebut(new RebutRequest(idArticle, dispo1, null, new BigDecimal("3"), "Écrans cassés"), idUser);

        StockDisponibleDto d1 = stockService.getStockNetDisponible(idArticle, idDepot1);
        assertEquals(0, new BigDecimal("7").compareTo(d1.physiqueDisponible()));
        BigDecimal valeur = jdbc.queryForObject("SELECT valeur FROM mouvement_stock WHERE id_article = ? AND type = 'REBUT'",
                BigDecimal.class, idArticle);
        assertEquals(0, new BigDecimal("3000").compareTo(valeur));
    }

    @Test
    void rebutDepuisQuarantaineSansValeur() {
        stockService.enregistrerEntree(new EntreeStockCmd("RECEPTION", idArticle, quar1, null,
                new BigDecimal("5"), BigDecimal.ZERO, "RECEPTION", 0, "Refus qualité", idUser));
        manuel.mettreAuRebut(new RebutRequest(idArticle, quar1, null, new BigDecimal("5"), "Pièces irréparables"), idUser);

        assertEquals(0, BigDecimal.ZERO.compareTo(stockService.getStockNetDisponible(idArticle, idDepot1).quarantaine()));
    }

    @Test
    void journalRelieAuDocumentDOrigine() {
        entrer(dispo1, "10", "1000");
        manuel.mettreAuRebut(new RebutRequest(idArticle, dispo1, null, new BigDecimal("1"), "Casse manutention"), idUser);

        var page = stockImpl.listerMouvements(idArticle, null, 0, 20);
        var rebut = page.content().stream().filter(m -> "REBUT".equals(m.type())).findFirst().orElseThrow();
        // Mouvement manuel : pas de document à ouvrir, le motif fait foi
        assertNull(rebut.origineDocType());
        assertEquals("Casse manutention", rebut.motif());
    }

    private void entrer(int idEmplacement, String qte, String cout) {
        stockService.enregistrerEntree(new EntreeStockCmd("RECEPTION", idArticle, idEmplacement, null,
                new BigDecimal(qte), new BigDecimal(cout), "RECEPTION", 0, "Entrée test", idUser));
    }

    private int nbMouvements(String type) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM mouvement_stock WHERE id_article = ? AND type = ?",
                Integer.class, idArticle, type);
    }

    private int depot(String prefixe) {
        return jdbc.queryForObject("INSERT INTO depot (id_site, code, libelle) VALUES (?, ?, ?) RETURNING id",
                Integer.class, idSite, prefixe + suffixe, prefixe + suffixe);
    }

    private int emplacement(int idDepot, String code, String type) {
        return jdbc.queryForObject("INSERT INTO emplacement (id_depot, code, libelle, type) VALUES (?, ?, ?, ?) RETURNING id",
                Integer.class, idDepot, code, code, type);
    }
}
