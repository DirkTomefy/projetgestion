package s5.itu.projetgestion.approvisionnement;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import s5.itu.projetgestion.dto.approvisionnement.demande.DemandeAchatFicheDto;
import s5.itu.projetgestion.dto.approvisionnement.demande.DemandeAchatRequest;
import s5.itu.projetgestion.dto.auth.SessionUser;
import s5.itu.projetgestion.dto.finance.BudgetRequest;
import s5.itu.projetgestion.err.AccesRefuseException;
import s5.itu.projetgestion.model.finance.BudgetUnite;
import s5.itu.projetgestion.repository.auth.UserRepository;
import s5.itu.projetgestion.service.approvisionnement.consultation.ConsultationService;
import s5.itu.projetgestion.service.approvisionnement.demande.DemandeAchatService;
import s5.itu.projetgestion.service.approvisionnement.port.DemandeAchatPort;
import s5.itu.projetgestion.service.approvisionnement.port.StockService;
import s5.itu.projetgestion.service.finance.BudgetService;

/**
 * Critères « Terminé quand » P2 Sprint 1 : circuit N+1 (avec repli si vacant), DA matière première directe,
 * anti-auto-validation même par délégation (RG-DRT-A02). Chaque test est annulé en fin d'exécution.
 */
@SpringBootTest
@Transactional
class DemandeAchatCircuitTest {

    private static final int UNITE_DEV = 6;     // DEP-DEV
    private static final int POSTE_DSI = 4;     // supérieur direct du chef de département dev (poste 8)
    private static final int POSTE_DG = 1;

    @Autowired private DemandeAchatService service;
    @Autowired private ConsultationService consultationService;
    @Autowired private StockService stockService;
    @Autowired private BudgetService budgetService;
    @Autowired private UserRepository userRepo;
    @Autowired private JdbcTemplate jdbc;

    private String suffixe;
    private int idArticle;
    private int idArticleImmo;

    @BeforeEach
    void creerArticle() {
        suffixe = UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        int idFamille = jdbc.queryForObject("INSERT INTO famille_article (code, libelle) VALUES (?, 'F') RETURNING id", Integer.class, "FAM-" + suffixe);
        int idUnite = jdbc.queryForObject("INSERT INTO unite_mesure (code, libelle) VALUES (?, 'U') RETURNING id", Integer.class, "U-" + suffixe);
        idArticle = jdbc.queryForObject("""
                INSERT INTO article (sku, libelle, id_famille, categorie, id_unite_base)
                VALUES (?, 'Article DA test', ?, 'FOURNITURE', ?) RETURNING id""",
                Integer.class, "SKU-" + suffixe, idFamille, idUnite);
        idArticleImmo = jdbc.queryForObject("""
                INSERT INTO article (sku, libelle, id_famille, categorie, id_unite_base)
                VALUES (?, 'Serveur immo test', ?, 'IMMOBILISATION', ?) RETURNING id""",
                Integer.class, "IMM-" + suffixe, idFamille, idUnite);
    }

    @Test
    void daHorsMatierePremierePasseParLeN1PuisAuServiceAchat() {
        DemandeAchatFicheDto da = creerEtSoumettre(su("manager.dev"), "HORS_MATIERE_PREMIERE");
        assertEquals("EN_VALIDATION_N1", da.etat());
        assertEquals(POSTE_DSI, da.idPosteValideurN1());

        DemandeAchatFicheDto validee = service.validerN1(da.id(), "OK", su("dsi"));
        assertEquals("A_TRAITER_ACHAT", validee.etat());
    }

    @Test
    void n1VacantRepliSurLeResponsableDeLUniteMere() {
        // Le poste DSI (supérieur direct) devient vacant : son titulaire quitte le poste hier.
        jdbc.update("UPDATE affectation SET date_fin = CURRENT_DATE - 1 WHERE id_poste = ? AND date_fin IS NULL", POSTE_DSI);

        DemandeAchatFicheDto da = creerEtSoumettre(su("manager.dev"), "HORS_MATIERE_PREMIERE");
        assertEquals("EN_VALIDATION_N1", da.etat());
        // DSI (unité mère, responsable = poste 4) est vacant aussi → on remonte jusqu'à la Direction générale
        assertEquals(POSTE_DG, da.idPosteValideurN1());
    }

    @Test
    void daMatierePremiereDirectementAuServiceAchat() {
        SessionUser acheteur = su("dev.senior");
        acheteur.setRoles(List.of("Acheteur"));
        DemandeAchatFicheDto da = creerEtSoumettre(acheteur, "MATIERE_PREMIERE");
        assertEquals("A_TRAITER_ACHAT", da.etat());
        assertNull(da.idPosteValideurN1());
    }

    @Test
    void daMatierePremiereInterditeAUnDemandeurSansRoleAchat() {
        SessionUser manager = su("manager.dev");
        DemandeAchatRequest req = requete("MATIERE_PREMIERE");
        assertThrows(AccesRefuseException.class, () -> service.creerBrouillon(req, manager));
    }

    @Test
    void demandeurDelegueDeSonN1NePeutPasValiderSaPropreDa() {
        int idManager = userRepo.findByLogin("manager.dev").orElseThrow().getId();
        int idDsi = userRepo.findByLogin("dsi").orElseThrow().getId();
        jdbc.update("""
                INSERT INTO delegation (id_user_delegant, id_user_delegue, date_debut, date_fin, perimetre)
                VALUES (?, ?, CURRENT_DATE, CURRENT_DATE + 5, 'APPROVISIONNEMENT')""", idDsi, idManager);

        DemandeAchatFicheDto da = creerEtSoumettre(su("manager.dev"), "HORS_MATIERE_PREMIERE");
        assertThrows(AccesRefuseException.class, () -> service.validerN1(da.id(), null, su("manager.dev")));
        assertThrows(AccesRefuseException.class, () -> service.refuserN1(da.id(), "non", su("manager.dev")));
    }

    @Test
    void unUtilisateurQuiNOccupePasLePosteN1NePeutPasValider() {
        DemandeAchatFicheDto da = creerEtSoumettre(su("manager.dev"), "HORS_MATIERE_PREMIERE");
        assertThrows(AccesRefuseException.class, () -> service.validerN1(da.id(), null, su("chef.infra")));
    }

    @Test
    void ficheDaRefuseeAuxUtilisateursHorsPerimetreEtAutoriseeAuDemandeurEtN1() {
        DemandeAchatFicheDto da = creerEtSoumettre(su("manager.dev"), "HORS_MATIERE_PREMIERE");
        assertDoesNotThrow(() -> service.fiche(da.id(), su("manager.dev")));
        assertDoesNotThrow(() -> service.fiche(da.id(), su("dsi")));
        assertThrows(AccesRefuseException.class, () -> service.fiche(da.id(), su("chef.infra")));
    }

    @Test
    void immobilisationSeReplieSurApprovisionnementSansBudgetInvestissementValide() {
        int exerciceFutur = 2031;
        DemandeAchatRequest req = new DemandeAchatRequest(
                "HORS_MATIERE_PREMIERE", UNITE_DEV, null, LocalDate.of(exerciceFutur, 6, 15),
                "Serveur test RG-ENG-02",
                List.of(new DemandeAchatRequest.LigneRequest(idArticleImmo, null, new BigDecimal("2"), null, null)));
        DemandeAchatFicheDto brouillon = service.creerBrouillon(req, su("manager.dev"));
        service.soumettre(brouillon.id(), su("manager.dev"));
        DemandeAchatFicheDto validee = service.validerN1(brouillon.id(), "OK", su("dsi"));
        Integer idLigne = validee.lignes().get(0).id();

        // Sans budget INVESTISSEMENT validé → repli sur APPROVISIONNEMENT (RG-ENG-02)
        DemandeAchatPort.LigneDaAAcheterDto avant = service.lireLigne(idLigne);
        assertEquals(BudgetUnite.NATURE_APPRO, avant.natureBudget());

        // Avec un budget INVESTISSEMENT validé par le DG → bascule sur INVESTISSEMENT
        budgetService.enregistrer(null,
                new BudgetRequest(UNITE_DEV, exerciceFutur, new BigDecimal("20000000"), BudgetUnite.NATURE_INVEST),
                su("dg"));
        DemandeAchatPort.LigneDaAAcheterDto apres = service.lireLigne(idLigne);
        assertEquals(BudgetUnite.NATURE_INVEST, apres.natureBudget());
    }

    @Test
    void stockDisponibleMaintientLigneATraiterPuisServir12Sur20Laisse8AAcheter() {
        int[] depotEtEmpl = creerDepotAvecStockInitial(new BigDecimal("12"));
        int idDepot = depotEtEmpl[0];
        int idEmplDispo = depotEtEmpl[1];

        // Étapes 1 & 2 démo : DA de 20 unités validée par le N+1
        DemandeAchatRequest req = new DemandeAchatRequest("HORS_MATIERE_PREMIERE", UNITE_DEV, idDepot,
                LocalDate.now().plusDays(10), "Besoin étape 3 démo",
                List.of(new DemandeAchatRequest.LigneRequest(idArticle, null, new BigDecimal("20"), null, null)));
        DemandeAchatFicheDto brouillon = service.creerBrouillon(req, su("manager.dev"));
        service.soumettre(brouillon.id(), su("manager.dev"));
        DemandeAchatFicheDto validee = service.validerN1(brouillon.id(), "OK", su("dsi"));

        assertEquals("A_TRAITER_ACHAT", validee.etat());
        DemandeAchatFicheDto.LigneDto ligne = validee.lignes().get(0);
        // Stock net = 12 > 0 → la ligne reste A_TRAITER (qteAAcheter = 0)
        assertEquals("A_TRAITER", ligne.etat());
        assertEquals(0, BigDecimal.ZERO.compareTo(ligne.qteAAcheter()));

        // Impossible de lancer une consultation tant que le stock n'a pas été arbitré
        SessionUser acheteur = su("dev.senior");
        acheteur.setRoles(List.of("Acheteur"));
        assertThrows(IllegalArgumentException.class, () -> consultationService.creerConsultation(
                new ConsultationService.CreerConsultationRequest(
                        "Tentative avant service stock", "GLOBAL", "EQUILIBRE",
                        null, null, null, null, List.of(ligne.id()), null),
                acheteur.getId()));

        // Étape 3 démo : servir 12 unités sur stock → SORTIE_INTERNE 12, reliquat 8 en A_ACHETER
        DemandeAchatFicheDto apresService = service.servirLigneSurStock(
                validee.id(), ligne.id(),
                new DemandeAchatService.ServirStockRequest(idEmplDispo, new BigDecimal("12"), true, "Service sur stock"),
                acheteur);

        DemandeAchatFicheDto.LigneDto ligneApres = apresService.lignes().get(0);
        assertEquals("A_ACHETER", ligneApres.etat());
        assertEquals(0, new BigDecimal("12").compareTo(ligneApres.qteServieStock()));
        assertEquals(0, new BigDecimal("8").compareTo(ligneApres.qteAAcheter()));
        assertEquals(0, BigDecimal.ZERO.compareTo(stockService.getStockNetDisponible(idArticle, idDepot).netDisponible()));

        // La consultation peut maintenant être lancée pour le reliquat exact de 8 unités
        ConsultationService.ConsultationDetailDto cf = consultationService.creerConsultation(
                new ConsultationService.CreerConsultationRequest(
                        "Achat reliquat 8 unités", "GLOBAL", "EQUILIBRE",
                        null, null, null, null, List.of(ligne.id()), null),
                acheteur.getId());
        assertEquals(0, new BigDecimal("8").compareTo(cf.lignes().get(0).quantite()));

        // Une fois EN_CONSULTATION, la ligne ne peut plus être annulée ni son reliquat abandonné (409)
        assertThrows(IllegalStateException.class,
                () -> service.annulerLigne(validee.id(), ligne.id(), "Tentative pendant consultation", acheteur));
    }

    @Test
    void daServiePartiellementNePeutPlusEtreAnnuleeEnBlocMaisLeReliquatPeutEtreAbandonne() {
        int[] depotEtEmpl = creerDepotAvecStockInitial(new BigDecimal("12"));
        DemandeAchatRequest req = new DemandeAchatRequest("HORS_MATIERE_PREMIERE", UNITE_DEV, depotEtEmpl[0],
                LocalDate.now().plusDays(10), "Besoin servi en partie",
                List.of(new DemandeAchatRequest.LigneRequest(idArticle, null, new BigDecimal("20"), null, null)));
        DemandeAchatFicheDto brouillon = service.creerBrouillon(req, su("manager.dev"));
        service.soumettre(brouillon.id(), su("manager.dev"));
        DemandeAchatFicheDto validee = service.validerN1(brouillon.id(), "OK", su("dsi"));
        Integer idLigne = validee.lignes().get(0).id();

        SessionUser acheteur = su("dev.senior");
        acheteur.setRoles(List.of("Acheteur"));
        DemandeAchatFicheDto servie = service.servirLigneSurStock(validee.id(), idLigne,
                new DemandeAchatService.ServirStockRequest(depotEtEmpl[1], new BigDecimal("12"), true, "Service partiel"),
                acheteur);
        assertEquals("A_ACHETER", servie.lignes().get(0).etat());
        assertFalse(servie.actions().peutAnnuler());

        // 12 unités déjà remises : l'annulation en bloc est refusée (409)
        assertThrows(IllegalStateException.class, () -> service.annuler(validee.id(), "Plus besoin", acheteur));

        // Annuler la ligne n'abandonne que le reliquat : la ligne reste SERVIE_STOCK (12) et la DA attend la confirmation
        DemandeAchatFicheDto apres = service.annulerLigne(validee.id(), idLigne, "Reliquat inutile", acheteur);
        assertEquals("SERVIE_STOCK", apres.lignes().get(0).etat());
        assertEquals(0, new BigDecimal("12").compareTo(apres.lignes().get(0).qteServieStock()));
        assertEquals(0, BigDecimal.ZERO.compareTo(apres.lignes().get(0).qteAAcheter()));
        assertEquals("SERVIE_STOCK", apres.etat());
    }

    @Test
    void daServieIntegralementSurStockPuisConfirmeeParDemandeurPasseCloturee() {
        int[] depotEtEmpl = creerDepotAvecStockInitial(new BigDecimal("10"));
        int idDepot = depotEtEmpl[0];
        int idEmplDispo = depotEtEmpl[1];

        DemandeAchatRequest req = new DemandeAchatRequest("HORS_MATIERE_PREMIERE", UNITE_DEV, idDepot,
                LocalDate.now().plusDays(5), "Besoin servi intégralement",
                List.of(new DemandeAchatRequest.LigneRequest(idArticle, null, new BigDecimal("5"), null, null)));
        DemandeAchatFicheDto brouillon = service.creerBrouillon(req, su("manager.dev"));
        service.soumettre(brouillon.id(), su("manager.dev"));
        DemandeAchatFicheDto validee = service.validerN1(brouillon.id(), "OK", su("dsi"));
        Integer idLigne = validee.lignes().get(0).id();

        SessionUser magasinier = su("support");
        magasinier.setRoles(List.of("Magasinier"));
        DemandeAchatFicheDto servie = service.servirLigneSurStock(
                validee.id(), idLigne,
                new DemandeAchatService.ServirStockRequest(idEmplDispo, new BigDecimal("5"), true, "Sortie complète"),
                magasinier);
        assertEquals("SERVIE_STOCK", servie.etat());
        assertEquals("SERVIE_STOCK", servie.lignes().get(0).etat());
        assertNotNull(servie.dateServieStock());

        DemandeAchatFicheDto cloturee = service.confirmerReceptionInterne(validee.id(), su("manager.dev"));
        assertEquals("CLOTUREE", cloturee.etat());
        assertNotNull(cloturee.dateReceptionInterne());
    }

    @Test
    void confirmationReceptionInterneReserveeAuDemandeurEtNonRejouable() {
        int[] depotEtEmpl = creerDepotAvecStockInitial(new BigDecimal("10"));
        DemandeAchatFicheDto validee = daValideeDe(new BigDecimal("4"), depotEtEmpl[0]);
        SessionUser magasinier = su("support");
        magasinier.setRoles(List.of("Magasinier"));
        service.servirLigneSurStock(validee.id(), validee.lignes().get(0).id(),
                new DemandeAchatService.ServirStockRequest(depotEtEmpl[1], new BigDecimal("4"), true, null), magasinier);

        // RG-DA-07 : seul le demandeur confirme
        assertThrows(AccesRefuseException.class, () -> service.confirmerReceptionInterne(validee.id(), su("dsi")));
        assertEquals("CLOTUREE", service.confirmerReceptionInterne(validee.id(), su("manager.dev")).etat());
        // 2e confirmation → 409
        assertThrows(IllegalStateException.class, () -> service.confirmerReceptionInterne(validee.id(), su("manager.dev")));

        // Chaque changement d'état est aussi tracé dans histo_etat (règle d'or 11)
        Integer traces = jdbc.queryForObject(
                "SELECT count(*) FROM histo_etat WHERE type_entite = 'DEMANDE_ACHAT' AND id_entite = ? AND etat_apres = 'CLOTUREE'",
                Integer.class, validee.id());
        assertEquals(1, traces);
    }

    @Test
    void autoConfirmationApresDelaiClotureLaDa() {
        int[] depotEtEmpl = creerDepotAvecStockInitial(new BigDecimal("10"));
        DemandeAchatFicheDto validee = daValideeDe(new BigDecimal("3"), depotEtEmpl[0]);
        SessionUser acheteur = su("dev.senior");
        acheteur.setRoles(List.of("Acheteur"));
        service.servirLigneSurStock(validee.id(), validee.lignes().get(0).id(),
                new DemandeAchatService.ServirStockRequest(depotEtEmpl[1], new BigDecimal("3"), true, null), acheteur);
        jdbc.update("UPDATE demande_achat SET date_servie_stock = now() - interval '4 days' WHERE id = ?", validee.id());

        assertTrue(service.confirmerReceptionsInternesEchues(3) >= 1);
        assertEquals("CLOTUREE", service.fiche(validee.id(), su("manager.dev")).etat());
    }

    @Test
    void stockPrisDansUnAutreDepotPasseParUnTransfertPuisUneSortieInterne() {
        int[] depotCible = creerDepotAvecStockInitial(BigDecimal.ZERO, "C");
        int[] depotSource = creerDepotAvecStockInitial(new BigDecimal("12"), "S");
        DemandeAchatFicheDto validee = daValideeDe(new BigDecimal("20"), depotCible[0]);
        Integer idLigne = validee.lignes().get(0).id();

        // Stock temps réel : 12 tous dépôts, 0 dans le dépôt cible, 12 servables
        DemandeAchatService.StockLigneDto stock = service.stockTempsReel(validee.id(), su("manager.dev")).get(0);
        assertEquals(0, new BigDecimal("12").compareTo(stock.netDisponible()));
        assertEquals(0, BigDecimal.ZERO.compareTo(stock.netDepotCible()));
        assertEquals(0, new BigDecimal("12").compareTo(stock.qteServableMax()));

        SessionUser acheteur = su("dev.senior");
        acheteur.setRoles(List.of("Acheteur"));
        DemandeAchatFicheDto apres = service.servirLigneSurStock(validee.id(), idLigne,
                new DemandeAchatService.ServirStockRequest(depotSource[1], new BigDecimal("12"), true, null), acheteur);
        assertEquals("A_ACHETER", apres.lignes().get(0).etat());
        assertEquals(0, new BigDecimal("8").compareTo(apres.lignes().get(0).qteAAcheter()));

        List<String> types = jdbc.queryForList(
                "SELECT type FROM mouvement_stock WHERE type_origine = 'DEMANDE_ACHAT' AND id_origine = ? ORDER BY id",
                String.class, idLigne);
        assertEquals(List.of("TRANSFERT", "SORTIE_INTERNE"), types);
        assertEquals(0, BigDecimal.ZERO.compareTo(stockService.getStockNetDisponible(idArticle, depotSource[0]).netDisponible()));
        assertEquals(0, BigDecimal.ZERO.compareTo(stockService.getStockNetDisponible(idArticle, depotCible[0]).netDisponible()));
    }

    private DemandeAchatFicheDto daValideeDe(BigDecimal qte, int idDepot) {
        DemandeAchatRequest req = new DemandeAchatRequest("HORS_MATIERE_PREMIERE", UNITE_DEV, idDepot,
                LocalDate.now().plusDays(5), "Besoin test",
                List.of(new DemandeAchatRequest.LigneRequest(idArticle, null, qte, null, null)));
        DemandeAchatFicheDto brouillon = service.creerBrouillon(req, su("manager.dev"));
        service.soumettre(brouillon.id(), su("manager.dev"));
        return service.validerN1(brouillon.id(), "OK", su("dsi"));
    }

    private int[] creerDepotAvecStockInitial(BigDecimal qte) {
        return creerDepotAvecStockInitial(qte, "");
    }

    private int[] creerDepotAvecStockInitial(BigDecimal qte, String variante) {
        String code = suffixe + variante;
        int idEntite = jdbc.queryForObject("INSERT INTO entite_legale (code, libelle) VALUES (?, 'EL DA') RETURNING id",
                Integer.class, "EL-" + code);
        int idSite = jdbc.queryForObject("INSERT INTO site (id_entite_legale, code, libelle) VALUES (?, ?, 'Site DA') RETURNING id",
                Integer.class, idEntite, "ST-" + code);
        int idDepot = jdbc.queryForObject("INSERT INTO depot (id_site, code, libelle) VALUES (?, ?, 'Dépôt DA') RETURNING id",
                Integer.class, idSite, "DP-" + code);
        int idDispo = jdbc.queryForObject(
                "INSERT INTO emplacement (id_depot, code, libelle, type) VALUES (?, 'DISP', 'Disponible', 'DISPONIBLE') RETURNING id",
                Integer.class, idDepot);
        jdbc.update("INSERT INTO emplacement (id_depot, code, libelle, type) VALUES (?, 'QUAR', 'Quarantaine', 'QUARANTAINE')", idDepot);
        if (qte.signum() == 0) return new int[]{idDepot, idDispo};
        int idAdmin = userRepo.findByLogin("admin").orElseThrow().getId();
        stockService.enregistrerEntree(new StockService.EntreeStockCmd(
                "ENTREE_INITIALE", idArticle, idDispo, null, qte, new BigDecimal("5000.00"),
                "STOCK_INITIAL", idArticle, "Stock initial test DA", idAdmin));
        return new int[]{idDepot, idDispo};
    }

    // ------------------------------------------------------------------ utilitaires

    private DemandeAchatFicheDto creerEtSoumettre(SessionUser demandeur, String nature) {
        DemandeAchatFicheDto brouillon = service.creerBrouillon(requete(nature), demandeur);
        assertEquals("BROUILLON", brouillon.etat());
        assertTrue(brouillon.reference().startsWith("DA-"));
        return service.soumettre(brouillon.id(), demandeur);
    }

    private DemandeAchatRequest requete(String nature) {
        return new DemandeAchatRequest(nature, UNITE_DEV, null, LocalDate.now().plusDays(10), "Besoin test",
                List.of(new DemandeAchatRequest.LigneRequest(idArticle, null, new BigDecimal("20"), null, null)));
    }

    private SessionUser su(String login) {
        return SessionUser.from(userRepo.findByLogin(login).orElseThrow());
    }
}
