package s5.itu.projetgestion.approvisionnement;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import s5.itu.projetgestion.dto.auth.SessionUser;
import s5.itu.projetgestion.err.AccesRefuseException;
import s5.itu.projetgestion.repository.auth.UserRepository;
import s5.itu.projetgestion.service.approvisionnement.inventaire.InventaireService;
import s5.itu.projetgestion.service.approvisionnement.inventaire.InventaireService.ComptageRequest;
import s5.itu.projetgestion.service.approvisionnement.inventaire.InventaireService.CreerInventaireRequest;
import s5.itu.projetgestion.service.approvisionnement.inventaire.InventaireService.InventaireFicheDto;
import s5.itu.projetgestion.service.approvisionnement.inventaire.InventaireService.LigneDto;
import s5.itu.projetgestion.service.approvisionnement.port.StockService;
import s5.itu.projetgestion.service.approvisionnement.socle.ApproAccueilService;

/**
 * Sprint 3 P1 — InventaireService (RG-INV-01..06) : photo figée, écarts valorisés au CUMP, seuil DG de 500 000 Ar,
 * validation hors auteur du comptage, clôture idempotente via C2. Étape 14 de la démo : 55 théoriques, 50 comptées.
 * Chaque test travaille sur un dépôt et un article dédiés, annulés en fin d'exécution.
 */
@SpringBootTest
@Transactional
class InventaireServiceTest {

    private static final BigDecimal CUMP = new BigDecimal("9500");

    @Autowired private InventaireService service;
    @Autowired private StockService stockService;
    @Autowired private UserRepository userRepo;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ApproAccueilService accueil;

    private int idDepot;
    private int idDispo;
    private int idArticle;

    @BeforeEach
    void creerDepotEtStock() {
        String s = UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        int idSite = jdbc.queryForObject("SELECT id FROM site WHERE code = 'SITE-TNR'", Integer.class);
        idDepot = jdbc.queryForObject("INSERT INTO depot (id_site, code, libelle) VALUES (?, ?, 'Depot inventaire test') RETURNING id",
                Integer.class, idSite, "DEP-" + s);
        idDispo = jdbc.queryForObject("INSERT INTO emplacement (id_depot, code, libelle, type) VALUES (?, 'DISP', 'Dispo', 'DISPONIBLE') RETURNING id",
                Integer.class, idDepot);
        jdbc.update("INSERT INTO emplacement (id_depot, code, libelle, type) VALUES (?, 'QUAR', 'Quarantaine', 'QUARANTAINE')", idDepot);
        int idFamille = jdbc.queryForObject("INSERT INTO famille_article (code, libelle) VALUES (?, 'F') RETURNING id", Integer.class, "FAM-" + s);
        int idUnite = jdbc.queryForObject("INSERT INTO unite_mesure (code, libelle) VALUES (?, 'U') RETURNING id", Integer.class, "U-" + s);
        idArticle = jdbc.queryForObject("""
                INSERT INTO article (sku, libelle, id_famille, categorie, id_unite_base)
                VALUES (?, 'Composant inventaire test', ?, 'MATIERE_PREMIERE', ?) RETURNING id""",
                Integer.class, "SKU-" + s, idFamille, idUnite);
        stockService.enregistrerEntree(new StockService.EntreeStockCmd("ENTREE_INITIALE", idArticle, idDispo, null,
                new BigDecimal("55"), CUMP, "STOCK_INITIAL", idArticle, "Stock test", id("resp.appro")));
    }

    @Test
    void etape14_55Theoriques50ComptesEcartSousLeSeuilValideParLeResponsableAppro() {
        InventaireFicheDto inv = service.creer(new CreerInventaireRequest(idDepot, "Matières premières", false, null), su("magasinier"));
        assertEquals("OUVERT", inv.etat());
        assertTrue(inv.reference().startsWith("INV-"));

        inv = service.demarrerComptage(inv.id(), su("magasinier"));
        assertEquals("EN_COMPTAGE", inv.etat());
        LigneDto l = ligne(inv);
        assertEquals(0, new BigDecimal("55").compareTo(l.qteTheorique()));
        assertEquals(0, new BigDecimal("522500").compareTo(l.valeurTheorique()));

        service.saisirComptage(inv.id(), List.of(new ComptageRequest(l.id(), new BigDecimal("50"), null)), su("magasinier"));
        inv = service.rapprocher(inv.id(), su("magasinier"));
        l = ligne(inv);
        assertEquals("RAPPROCHE", inv.etat());
        assertEquals(0, new BigDecimal("-5").compareTo(l.ecartQte()));
        assertEquals(0, new BigDecimal("-47500").compareTo(l.ecartValeur()));
        assertEquals(0, new BigDecimal("47500").compareTo(inv.ecartValeurAbsolu()));
        assertFalse(inv.validationDgRequise());
        assertFalse(l.mouvementPendantComptage());

        int idInv = inv.id();
        assertThrows(AccesRefuseException.class, () -> service.valider(idInv, null, su("magasinier")));
        inv = service.valider(idInv, null, su("resp.appro"));
        assertEquals("CLOTURE", inv.etat());
        assertTrue(inv.stockImpacte());
        assertEquals(0, new BigDecimal("50").compareTo(stockService.getStockNetDisponible(idArticle, idDepot).netDisponible()));
        assertEquals(1, jdbc.queryForObject("""
                SELECT count(*) FROM mouvement_stock WHERE type = 'AJUSTEMENT_INVENTAIRE' AND type_origine = 'INVENTAIRE'
                AND id_origine = ? AND id_article = ? AND quantite = 5 AND source = ?""", Integer.class, idInv, idArticle, idDispo));

        // Clôture idempotente : une 2e validation est refusée (409) et ne repasse aucun ajustement
        assertThrows(IllegalStateException.class, () -> service.valider(idInv, null, su("resp.appro")));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM mouvement_stock WHERE type = 'AJUSTEMENT_INVENTAIRE' AND id_origine = ?",
                Integer.class, idInv));
    }

    @Test
    void lAuteurDuComptageNePeutPasValiderMaisLaFinanceLePeut() {
        InventaireFicheDto inv = compterPuisRapprocher(su("resp.appro"), "50");
        int idInv = inv.id();
        assertThrows(AccesRefuseException.class, () -> service.valider(idInv, null, su("resp.appro")));
        assertFalse(inv.actions().peutValider());
        assertEquals("CLOTURE", service.valider(idInv, null, su("comptable")).etat());
    }

    @Test
    void ecartAuDessusDuSeuilExigeLeDg() {
        // 0 compté pour 55 : |−55 × 9 500| = 522 500 Ar > 500 000 Ar
        InventaireFicheDto inv = compterPuisRapprocher(su("magasinier"), "0");
        assertEquals("EN_VALIDATION", inv.etat());
        assertTrue(inv.validationDgRequise());
        int idInv = inv.id();
        assertThrows(AccesRefuseException.class, () -> service.valider(idInv, null, su("resp.appro")));
        assertThrows(AccesRefuseException.class, () -> service.valider(idInv, null, su("comptable")));
        assertEquals("CLOTURE", service.valider(idInv, "Perte constatée", su("dg")).etat());
        assertEquals(0, BigDecimal.ZERO.compareTo(stockService.getStockNetDisponible(idArticle, idDepot).netDisponible()));
    }

    @Test
    void leDgPeutValiderEtCloturerUnInventaireSousLeSeuil() {
        // Sous le seuil : le DG valide aussi
        InventaireFicheDto inv = compterPuisRapprocher(su("magasinier"), "50");
        assertTrue(service.fiche(inv.id(), su("dg")).actions().peutValider());
        inv = service.valider(inv.id(), null, su("dg"));
        assertEquals("CLOTURE", inv.etat());
        assertEquals(0, new BigDecimal("50").compareTo(stockService.getStockNetDisponible(idArticle, idDepot).netDisponible()));
        // Le DG ne compte pas lui-même (ouverture et comptage : ResponsableAppro / Magasinier)
        assertThrows(AccesRefuseException.class,
                () -> service.creer(new CreerInventaireRequest(idDepot, null, false, null), su("dg")));
    }

    @Test
    void comptageAveugleMasqueLeTheoriqueJusquAuRapprochement() {
        InventaireFicheDto inv = service.creer(new CreerInventaireRequest(idDepot, null, true, null), su("magasinier"));
        inv = service.demarrerComptage(inv.id(), su("magasinier"));
        assertTrue(inv.theoriqueMasque());
        assertNull(ligne(inv).qteTheorique());
        service.saisirComptage(inv.id(), List.of(new ComptageRequest(ligne(inv).id(), new BigDecimal("55"), null)), su("magasinier"));
        inv = service.rapprocher(inv.id(), su("magasinier"));
        assertFalse(inv.theoriqueMasque());
        assertEquals(0, new BigDecimal("55").compareTo(ligne(inv).qteTheorique()));
        assertEquals(0, BigDecimal.ZERO.compareTo(inv.ecartValeurAbsolu()));
    }

    @Test
    void mouvementPendantLeComptageEstSignale() {
        InventaireFicheDto inv = service.creer(new CreerInventaireRequest(idDepot, null, false, null), su("magasinier"));
        inv = service.demarrerComptage(inv.id(), su("magasinier"));
        stockService.enregistrerSortie(new StockService.SortieStockCmd("SORTIE_INTERNE", idArticle, idDispo, null,
                new BigDecimal("3"), "DEMANDE_ACHAT", 0, "Sortie pendant le comptage", id("magasinier")));
        service.saisirComptage(inv.id(), List.of(new ComptageRequest(ligne(inv).id(), new BigDecimal("52"), null)), su("magasinier"));
        inv = service.rapprocher(inv.id(), su("magasinier"));
        assertTrue(ligne(inv).mouvementPendantComptage());
        assertEquals(1, inv.nbMouvementsPendantComptage());
    }

    @Test
    void reglesDeCycleDeVie() {
        InventaireFicheDto inv = service.creer(new CreerInventaireRequest(idDepot, null, false, null), su("magasinier"));
        int idInv = inv.id();
        // Un seul inventaire en cours par dépôt
        assertThrows(IllegalStateException.class,
                () -> service.creer(new CreerInventaireRequest(idDepot, null, false, null), su("resp.appro")));
        // Pas de rapprochement avant le comptage, ni avec des lignes non comptées
        assertThrows(IllegalStateException.class, () -> service.rapprocher(idInv, su("magasinier")));
        service.demarrerComptage(idInv, su("magasinier"));
        assertThrows(IllegalArgumentException.class, () -> service.rapprocher(idInv, su("magasinier")));
        // Quantité négative refusée ; acheteur sans droit de comptage
        Integer idLigne = ligne(service.fiche(idInv, su("magasinier"))).id();
        assertThrows(IllegalArgumentException.class,
                () -> service.saisirComptage(idInv, List.of(new ComptageRequest(idLigne, new BigDecimal("-1"), null)), su("magasinier")));
        assertThrows(AccesRefuseException.class,
                () -> service.saisirComptage(idInv, List.of(new ComptageRequest(idLigne, BigDecimal.ONE, null)), su("acheteur")));
        // Annulation : ResponsableAppro avec motif ; ensuite plus rien n'est possible
        assertThrows(AccesRefuseException.class, () -> service.annuler(idInv, "x", su("magasinier")));
        assertThrows(IllegalArgumentException.class, () -> service.annuler(idInv, " ", su("resp.appro")));
        assertEquals("ANNULE", service.annuler(idInv, "Erreur de périmètre", su("resp.appro")).etat());
        assertThrows(IllegalStateException.class, () -> service.annuler(idInv, "encore", su("resp.appro")));
        assertThrows(IllegalStateException.class, () -> service.valider(idInv, null, su("resp.appro")));
        // Le dépôt est libéré : un nouvel inventaire peut être ouvert
        assertDoesNotThrow(() -> service.creer(new CreerInventaireRequest(idDepot, null, false, null), su("magasinier")));
    }

    @Test
    void compteursAccueilSuiventLeValideurAttendu() {
        // Sous le seuil : ResponsableAppro et Finance, jamais l'auteur du comptage
        InventaireFicheDto inv = compterPuisRapprocher(su("magasinier"), "50");
        assertEquals(1, compteur("resp.appro", "INVENTAIRES_A_VALIDER"));
        assertEquals(1, compteur("comptable", "INVENTAIRES_A_VALIDER"));
        assertEquals(0, compteur("magasinier", "INVENTAIRES_A_VALIDER"));
        assertEquals(0, compteur("dg", "INVENTAIRES_A_VALIDER_DG"));
        assertEquals(1, compteur("dg", "INVENTAIRES_A_VALIDER"), "le DG peut aussi valider sous le seuil");
        service.annuler(inv.id(), "test", su("resp.appro"));

        // Au-delà du seuil : uniquement le titulaire de poste_dg
        compterPuisRapprocher(su("magasinier"), "0");
        assertEquals(1, compteur("dg", "INVENTAIRES_A_VALIDER_DG"));
        assertEquals(0, compteur("resp.appro", "INVENTAIRES_A_VALIDER_DG"));
        assertEquals(0, compteur("resp.appro", "INVENTAIRES_A_VALIDER"));
        assertTrue(accueil.compteurs(su("dg")).stream().anyMatch(c -> "/appro/inventaires?etat=EN_VALIDATION".equals(c.lien())));
    }

    @Test
    void validationsDInventaireListeesSurLAccueil() {
        InventaireFicheDto inv = compterPuisRapprocher(su("magasinier"), "50");
        String lien = "/appro/inventaires/" + inv.id();
        assertTrue(liens("resp.appro", "INVENTAIRE").contains(lien));
        assertTrue(liens("comptable", "INVENTAIRE").contains(lien));
        assertTrue(liens("magasinier", "INVENTAIRE").isEmpty(), "jamais l'auteur du comptage");
        assertTrue(liens("dg", "INVENTAIRE_DG").isEmpty());
        assertTrue(liens("dg", "INVENTAIRE").contains(lien), "le DG voit aussi les inventaires sous le seuil");
        service.annuler(inv.id(), "test", su("resp.appro"));
        assertTrue(liens("resp.appro", "INVENTAIRE").isEmpty(), "un inventaire annulé n'est plus à valider");

        inv = compterPuisRapprocher(su("magasinier"), "0");
        lien = "/appro/inventaires/" + inv.id();
        assertTrue(liens("dg", "INVENTAIRE_DG").contains(lien));
        assertTrue(liens("resp.appro", "INVENTAIRE").isEmpty() && liens("resp.appro", "INVENTAIRE_DG").isEmpty());
        assertEquals(0, new BigDecimal("522500").compareTo(accueil.validations(su("dg")).stream()
                .filter(v -> v.lien().equals("/appro/inventaires/" + idInventaire(v))).findFirst().orElseThrow().montant()));
    }

    private int idInventaire(ApproAccueilService.ValidationDto v) {
        return v.id();
    }

    private List<String> liens(String login, String type) {
        return accueil.validations(su(login)).stream().filter(v -> type.equals(v.type())).map(ApproAccueilService.ValidationDto::lien).toList();
    }

    private long compteur(String login, String cle) {
        return accueil.compteurs(su(login)).stream().filter(c -> cle.equals(c.cle())).mapToLong(ApproAccueilService.CompteurDto::nombre).sum();
    }

    // ------------------------------------------------------------------ utilitaires

    private InventaireFicheDto compterPuisRapprocher(SessionUser compteur, String qte) {
        InventaireFicheDto inv = service.creer(new CreerInventaireRequest(idDepot, null, false, null), compteur);
        inv = service.demarrerComptage(inv.id(), compteur);
        service.saisirComptage(inv.id(), List.of(new ComptageRequest(ligne(inv).id(), new BigDecimal(qte), null)), compteur);
        return service.rapprocher(inv.id(), compteur);
    }

    private LigneDto ligne(InventaireFicheDto inv) {
        return inv.lignes().stream().filter(l -> l.idArticle() == idArticle).findFirst().orElseThrow();
    }

    private int id(String login) {
        return userRepo.findByLogin(login).orElseThrow().getId();
    }

    private SessionUser su(String login) {
        return SessionUser.from(userRepo.findByLogin(login).orElseThrow());
    }
}
