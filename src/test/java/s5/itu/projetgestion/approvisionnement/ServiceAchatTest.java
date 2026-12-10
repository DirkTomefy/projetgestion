package s5.itu.projetgestion.approvisionnement;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import s5.itu.projetgestion.service.approvisionnement.commande.ServiceAchatService;

/** Historique des services achetés : quantités par ligne de BC, BC non engagés et produits exclus, filtres. */
@SpringBootTest
@Transactional
class ServiceAchatTest {

    @Autowired private ServiceAchatService service;
    @Autowired private JdbcTemplate jdbc;

    private int idBc;
    private int idService;

    @BeforeEach
    void preparer() {
        // BC de reprise du seed (ENVOYE, exercice 2026) + une ligne de maintenance : 3 unités à 150 000, 2 réalisées, 1 facturée
        idBc = jdbc.queryForObject("SELECT id FROM bon_commande WHERE reference = 'BC-REPRISE-2026'", Integer.class);
        idService = jdbc.queryForObject("SELECT id FROM article WHERE sku = 'SRV-MAINT-01'", Integer.class);
        ajouterLigne(idBc, idService, 3, 150000, 2, 1);
    }

    private void ajouterLigne(int bc, int article, int qte, int pu, int acceptee, int facturee) {
        jdbc.update("""
                INSERT INTO bon_commande_ligne (id_bc, id_article, id_unite, qte_commandee, prix_unitaire_ht, taux_tva,
                                                montant_ht, qte_acceptee_cumulee, qte_facturee_cumulee)
                SELECT ?, a.id, a.id_unite_base, ?, ?, 20, ?, ?, ? FROM article a WHERE a.id = ?""",
                bc, qte, pu, qte * pu, acceptee, facturee, article);
    }

    @Test
    void historiqueDonneCommandeRealiseEtFacture() {
        var h = service.historique(idService, 2026, null, null, 0, 20);
        assertEquals(1, h.totalElements());
        var l = h.content().get(0);
        assertEquals("BC-REPRISE-2026", l.referenceBc());
        assertEquals(0, new BigDecimal("3").compareTo(l.qteCommandee()));
        assertEquals(0, new BigDecimal("2").compareTo(l.qteRealisee()));
        assertEquals(0, new BigDecimal("1").compareTo(l.qteFacturee()));
        assertEquals(0, new BigDecimal("450000").compareTo(l.montantHt()));
        assertNotNull(l.fournisseur());
    }

    @Test
    void filtreExerciceEtBcNonEngagesExclus() {
        assertEquals(0, service.historique(idService, 2027, null, null, 0, 20).totalElements(), "la ligne est sur 2026");
        jdbc.update("UPDATE bon_commande SET etat = 'ANNULE', montant_engage_ht = 0 WHERE id = ?", idBc);
        assertEquals(0, service.historique(idService, null, null, null, 0, 20).totalElements());
    }

    @Test
    void historiqueParServiceAvecRechercheEtPagination() {
        int bc2027 = jdbc.queryForObject("SELECT id FROM bon_commande WHERE reference = 'BC-REPRISE-2027'", Integer.class);
        ajouterLigne(bc2027, idService, 1, 160000, 0, 0);
        var h = service.historique(idService, null, null, null, 0, 1);
        assertEquals(2, h.totalElements());
        assertEquals(2, h.totalPages());
        assertEquals(1, h.content().size());
        assertTrue(h.content().stream().allMatch(x -> x.idArticle() == idService));
        assertEquals(1, service.historique(idService, null, null, "BC-REPRISE-2027", 0, 20).totalElements());
        assertEquals(0, service.historique(idService, 2025, null, null, 0, 20).totalElements());
        assertTrue(service.historique(null, null, null, null, 0, 20).content().stream()
                .noneMatch(x -> x.sku().equals("MP-FIL-002")));
    }
}
