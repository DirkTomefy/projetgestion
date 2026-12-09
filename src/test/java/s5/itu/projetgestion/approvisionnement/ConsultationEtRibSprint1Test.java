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
import s5.itu.projetgestion.model.approvisionnement.referentiel.CoordonneesBancairesTiers;
import s5.itu.projetgestion.model.approvisionnement.referentiel.Tiers;
import s5.itu.projetgestion.repository.auth.UserRepository;
import s5.itu.projetgestion.service.approvisionnement.consultation.ConsultationService;
import s5.itu.projetgestion.service.approvisionnement.demande.DemandeAchatService;
import s5.itu.projetgestion.err.AccesRefuseException;
import s5.itu.projetgestion.service.approvisionnement.referentiel.ArticleReferentielService;
import s5.itu.projetgestion.service.approvisionnement.referentiel.FournisseurReferentielService;

/**
 * Tests d'intégration Sprint 1 :
 * - préfixe CF sur les consultations (RG-SOC-03) ;
 * - refus 400 (IllegalArgumentException) sur regroupement de lignes DA hétérogènes (RG-ENG-02, critère P3) ;
 * - clôture automatique du RIB actif précédent lors de l'ajout d'un nouveau RIB (RG-REF-A05).
 */
@SpringBootTest
@Transactional
class ConsultationEtRibSprint1Test {

    private static final int UNITE_DEV = 6;   // DEP-DEV
    private static final int UNITE_INFRA = 7; // DEP-INFRA

    @Autowired private DemandeAchatService daService;
    @Autowired private ConsultationService consultationService;
    @Autowired private FournisseurReferentielService fournisseurService;
    @Autowired private ArticleReferentielService articleService;
    @Autowired private UserRepository userRepo;
    @Autowired private JdbcTemplate jdbc;

    private String suffixe;
    private int idArticle;

    @BeforeEach
    void init() {
        suffixe = UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        int idFamille = jdbc.queryForObject(
                "INSERT INTO famille_article (code, libelle) VALUES (?, 'Famille CF') RETURNING id",
                Integer.class, "FAM-" + suffixe);
        int idUnite = jdbc.queryForObject(
                "INSERT INTO unite_mesure (code, libelle) VALUES (?, 'Unité CF') RETURNING id",
                Integer.class, "U-" + suffixe);
        idArticle = jdbc.queryForObject("""
                INSERT INTO article (sku, libelle, id_famille, categorie, id_unite_base)
                VALUES (?, 'Article consultation test', ?, 'MATIERE_PREMIERE', ?) RETURNING id""",
                Integer.class, "SKU-" + suffixe, idFamille, idUnite);
    }

    @Test
    void consultationGenereUneReferencePrefixeeCf() {
        SessionUser acheteur = acheteurTest();
        Integer idLigne = creerLigneDaAAcheter(acheteur, UNITE_DEV, LocalDate.now().plusDays(10));

        ConsultationService.ConsultationDetailDto cf = consultationService.creerConsultation(
                new ConsultationService.CreerConsultationRequest(
                        "Consultation test préfixe CF", "GLOBAL", "EQUILIBRE",
                        null, null, null, null, List.of(idLigne), null),
                acheteur.getId());

        assertTrue(cf.reference().startsWith("CF-"), "Préfixe attendu CF- mais reçu : " + cf.reference());
        assertEquals("OUVERTE", cf.etat());
        assertEquals(1, cf.lignes().size());
    }

    @Test
    void regroupementLignesDaHeterogenesRefuseEn400() {
        SessionUser acheteur = acheteurTest();
        Integer ligneDev2026 = creerLigneDaAAcheter(acheteur, UNITE_DEV, LocalDate.of(2026, 12, 20));
        Integer ligneInfra2026 = creerLigneDaAAcheter(acheteur, UNITE_INFRA, LocalDate.of(2026, 12, 20));
        Integer ligneDev2027 = creerLigneDaAAcheter(acheteur, UNITE_DEV, LocalDate.of(2027, 2, 10));

        // Unités d'imputation différentes → IllegalArgumentException (400 Bad Request)
        assertThrows(IllegalArgumentException.class, () -> consultationService.creerConsultation(
                new ConsultationService.CreerConsultationRequest(
                        "Unités différentes", "GLOBAL", "EQUILIBRE",
                        null, null, null, null, List.of(ligneDev2026, ligneInfra2026), null),
                acheteur.getId()));

        // Exercices différents → IllegalArgumentException (400 Bad Request)
        assertThrows(IllegalArgumentException.class, () -> consultationService.creerConsultation(
                new ConsultationService.CreerConsultationRequest(
                        "Exercices différents", "GLOBAL", "EQUILIBRE",
                        null, null, null, null, List.of(ligneDev2026, ligneDev2027), null),
                acheteur.getId()));
    }

    @Test
    void nouveauRibActifClotureAutomatiquementLePrecedent() {
        Tiers tiers = fournisseurService.creerTiers(new FournisseurReferentielService.TiersRequest(
                "FRS-" + suffixe, "FOURNISSEUR", "Fournisseur RIB Test " + suffixe,
                null, null, null, null, null, 30, "MGA", new BigDecimal("14.00"), "ACTIF"));

        LocalDate d1 = LocalDate.of(2026, 1, 1);
        LocalDate d2 = LocalDate.of(2026, 6, 1);
        Integer idFinance = userRepo.findByLogin("admin").orElseThrow().getId();

        CoordonneesBancairesTiers rib1 = fournisseurService.creerRib(tiers.getId(),
                new FournisseurReferentielService.RibRequest(
                        "BNI Madagascar", "Analakely", tiers.getRaisonSociale(), "MG4600001000001", d1, null, true),
                idFinance);
        assertTrue(rib1.isActif());
        assertEquals(idFinance, rib1.getIdUserSaisie());
        assertNotNull(rib1.getDateSaisie());

        CoordonneesBancairesTiers rib2 = fournisseurService.creerRib(tiers.getId(),
                new FournisseurReferentielService.RibRequest(
                        "BFV-SG", "Antaninarenina", tiers.getRaisonSociale(), "MG4600002000002", d2, null, true),
                idFinance);
        assertTrue(rib2.isActif());
        assertEquals(idFinance, rib2.getIdUserSaisie());

        List<CoordonneesBancairesTiers> liste = fournisseurService.listerRibs(tiers.getId());
        assertEquals(2, liste.size());
        CoordonneesBancairesTiers ancien = liste.stream().filter(r -> r.getId().equals(rib1.getId())).findFirst().orElseThrow();
        assertFalse(ancien.isActif(), "L'ancien RIB doit être désactivé");
        assertEquals(d2, ancien.getDateFin(), "La date de fin de l'ancien RIB doit valoir la date de début du nouveau");
    }

    @Test
    void objetSensibleActiveAutomatiquementArbitrageDgQuelQueSoitLeMontant() {
        SessionUser acheteur = acheteurTest();
        int idUnite = jdbc.queryForObject(
                "INSERT INTO unite_mesure (code, libelle) VALUES (?, 'Unité DG') RETURNING id",
                Integer.class, "UDG-" + suffixe);

        // 1. Famille sensible (arbitrage_dg_obligatoire = true) sur une simple FOURNITURE
        int idFamSensible = jdbc.queryForObject(
                "INSERT INTO famille_article (code, libelle, arbitrage_dg_obligatoire) VALUES (?, 'Sécurité & Accès', true) RETURNING id",
                Integer.class, "FSEC-" + suffixe);
        int idArtFamSensible = jdbc.queryForObject("""
                INSERT INTO article (sku, libelle, id_famille, categorie, id_unite_base)
                VALUES (?, 'Serrure coffre-fort', ?, 'FOURNITURE', ?) RETURNING id""",
                Integer.class, "SEC-" + suffixe, idFamSensible, idUnite);

        Integer ligneFamSensible = creerLigneDaPourArticle(acheteur, idArtFamSensible, UNITE_DEV, LocalDate.now().plusDays(10));
        ConsultationService.ConsultationDetailDto cfFam = consultationService.creerConsultation(
                new ConsultationService.CreerConsultationRequest(
                        "Achat serrure sensible", "GLOBAL", "EQUILIBRE",
                        null, null, null, null, List.of(ligneFamSensible), null, false),
                acheteur.getId());
        assertTrue(Boolean.TRUE.equals(cfFam.exigerArbitrageDg()),
                "Une famille sensible doit imposer l'arbitrage DG même si non coché");

        // 2. Catégorie IMMOBILISATION (dans categories_arbitrage_dg) sur famille ordinaire
        int idFamNormale = jdbc.queryForObject(
                "INSERT INTO famille_article (code, libelle, arbitrage_dg_obligatoire) VALUES (?, 'Informatique', false) RETURNING id",
                Integer.class, "FINF-" + suffixe);
        int idArtImmo = jdbc.queryForObject("""
                INSERT INTO article (sku, libelle, id_famille, categorie, id_unite_base)
                VALUES (?, 'Petit switch immobilisé', ?, 'IMMOBILISATION', ?) RETURNING id""",
                Integer.class, "IMO-" + suffixe, idFamNormale, idUnite);

        Integer ligneImmo = creerLigneDaPourArticle(acheteur, idArtImmo, UNITE_DEV, LocalDate.now().plusDays(10));
        ConsultationService.ConsultationDetailDto cfImmo = consultationService.creerConsultation(
                new ConsultationService.CreerConsultationRequest(
                        "Achat immobilisation", "GLOBAL", "EQUILIBRE",
                        null, null, null, null, List.of(ligneImmo), null, false),
                acheteur.getId());
        assertTrue(Boolean.TRUE.equals(cfImmo.exigerArbitrageDg()),
                "La catégorie IMMOBILISATION doit imposer l'arbitrage DG (categories_arbitrage_dg)");

        // 3. Fourniture ordinaire : false par défaut, true si escalade explicite sur l'objet
        Integer ligneOrdinaire = creerLigneDaPourArticle(acheteur, idArticle, UNITE_DEV, LocalDate.now().plusDays(10));
        ConsultationService.ConsultationDetailDto cfEscalade = consultationService.creerConsultation(
                new ConsultationService.CreerConsultationRequest(
                        "Objet ponctuel sensible", "GLOBAL", "EQUILIBRE",
                        null, null, null, null, List.of(ligneOrdinaire), null, true),
                acheteur.getId());
        assertTrue(Boolean.TRUE.equals(cfEscalade.exigerArbitrageDg()));
    }

    @Test
    void leveeArbitrageDgReserveeAuDgAvecMotifEtInterditeSurObjetSensible() {
        SessionUser acheteur = acheteurTest();
        Integer ligne = creerLigneDaAAcheter(acheteur, UNITE_DEV, LocalDate.now().plusDays(10));
        ConsultationService.ConsultationDetailDto cf = consultationService.creerConsultation(
                new ConsultationService.CreerConsultationRequest(
                        "Escalade manuelle", "GLOBAL", "EQUILIBRE",
                        null, null, null, null, List.of(ligne), null, true),
                acheteur.getId());
        assertTrue(Boolean.TRUE.equals(cf.exigerArbitrageDg()));

        // L'Acheteur (ou la Finance) peut escalader mais pas lever
        assertThrows(AccesRefuseException.class,
                () -> consultationService.definirExigerArbitrageDg(cf.id(), false, "Pas utile", false, acheteur.getId()));
        // Le DG doit motiver la levée
        assertThrows(IllegalArgumentException.class,
                () -> consultationService.definirExigerArbitrageDg(cf.id(), false, "  ", true, 1));
        var levee = consultationService.definirExigerArbitrageDg(cf.id(), false, "Achat courant", true, 1);
        assertFalse(Boolean.TRUE.equals(levee.exigerArbitrageDg()));

        // Objet sensible (famille marquée) : même le DG ne peut pas lever
        int idUnite = jdbc.queryForObject("SELECT id_unite_base FROM article WHERE id = ?", Integer.class, idArticle);
        int idFam = jdbc.queryForObject(
                "INSERT INTO famille_article (code, libelle, arbitrage_dg_obligatoire) VALUES (?, 'Sensible', true) RETURNING id",
                Integer.class, "FSL-" + suffixe);
        int idArt = jdbc.queryForObject("""
                INSERT INTO article (sku, libelle, id_famille, categorie, id_unite_base)
                VALUES (?, 'Badge accès', ?, 'FOURNITURE', ?) RETURNING id""", Integer.class, "BDG-" + suffixe, idFam, idUnite);
        Integer ligneSensible = creerLigneDaPourArticle(acheteur, idArt, UNITE_DEV, LocalDate.now().plusDays(10));
        ConsultationService.ConsultationDetailDto cfSensible = consultationService.creerConsultation(
                new ConsultationService.CreerConsultationRequest(
                        "Objet sensible", "GLOBAL", "EQUILIBRE",
                        null, null, null, null, List.of(ligneSensible), null, false),
                acheteur.getId());
        assertThrows(IllegalStateException.class,
                () -> consultationService.definirExigerArbitrageDg(cfSensible.id(), false, "Essai", true, 1));
    }

    @Test
    void familleSensibleNeSeDecochePasParLAcheteurEtCategorieFigeeApresUsage() {
        int idFam = jdbc.queryForObject(
                "INSERT INTO famille_article (code, libelle, arbitrage_dg_obligatoire) VALUES (?, 'Juridique', true) RETURNING id",
                Integer.class, "FJU-" + suffixe);
        var decocher = new ArticleReferentielService.FamilleRequest("FJU-" + suffixe, "Juridique", true, false);
        assertThrows(AccesRefuseException.class, () -> articleService.modifierFamille(idFam, decocher, false));
        assertFalse(articleService.modifierFamille(idFam, decocher, true).isArbitrageDgObligatoire());

        // Article utilisé dans une DA : sa catégorie ne peut plus changer (sinon il sortirait du circuit DG)
        creerLigneDaAAcheter(acheteurTest(), UNITE_DEV, LocalDate.now().plusDays(10));
        var a = articleService.lireArticle(idArticle);
        var req = new ArticleReferentielService.ArticleRequest(a.sku(), a.libelle(), a.description(), a.idFamille(),
                "FOURNITURE", a.idUniteBase(), a.tauxTva(), a.valorisation(), a.tracabilite(), a.estStockable(), a.actif());
        assertThrows(IllegalStateException.class, () -> articleService.modifierArticle(idArticle, req));
    }

    @Test
    void unCartonDe12UnitesCouvreUnBesoinDe8UnitesArrondiAuCartonSuperieur() {
        // Référentiel (RG-REF-A01) : 1 CARTON = 12 UNITE, facteur > 0 obligatoire
        int idCarton = jdbc.queryForObject(
                "INSERT INTO unite_mesure (code, libelle) VALUES (?, 'Carton de 12') RETURNING id",
                Integer.class, "CRT-" + suffixe);
        assertThrows(IllegalArgumentException.class, () -> articleService.enregistrerConversion(idArticle,
                new ArticleReferentielService.ConversionRequest(idCarton, BigDecimal.ZERO)));
        articleService.enregistrerConversion(idArticle, new ArticleReferentielService.ConversionRequest(idCarton, new BigDecimal("12")));
        assertEquals(1, articleService.listerConversions(idArticle).size());

        // Besoin de 8 UNITE consulté en CARTON : CEILING(8 / 12) = 1 carton (cahier §4.4)
        SessionUser acheteur = acheteurTest();
        Integer ligne = creerLigneDaPourArticle(acheteur, idArticle, UNITE_DEV, LocalDate.now().plusDays(10), new BigDecimal("8"));
        ConsultationService.ConsultationDetailDto cf = consultationService.creerConsultation(
                new ConsultationService.CreerConsultationRequest(
                        "Achat au carton", "GLOBAL", "EQUILIBRE", null, null, null, null, null,
                        List.of(new ConsultationService.LigneConsultationRequest(ligne, idCarton)), false),
                acheteur.getId());
        assertEquals(idCarton, cf.lignes().get(0).idUnite());
        assertEquals(0, BigDecimal.ONE.compareTo(cf.lignes().get(0).quantite()));

        // Un besoin de 13 UNITE demande 2 cartons (24 unités, reliquat de 11 en stock après réception)
        Integer ligne13 = creerLigneDaPourArticle(acheteur, idArticle, UNITE_DEV, LocalDate.now().plusDays(10), new BigDecimal("13"));
        ConsultationService.ConsultationDetailDto cf13 = consultationService.creerConsultation(
                new ConsultationService.CreerConsultationRequest(
                        "Achat au carton (13)", "GLOBAL", "EQUILIBRE", null, null, null, null, null,
                        List.of(new ConsultationService.LigneConsultationRequest(ligne13, idCarton)), false),
                acheteur.getId());
        assertEquals(0, new BigDecimal("2").compareTo(cf13.lignes().get(0).quantite()));
    }

    private SessionUser acheteurTest() {
        SessionUser su = SessionUser.from(userRepo.findByLogin("dev.senior").orElseThrow());
        su.setRoles(List.of("Acheteur"));
        return su;
    }

    private Integer creerLigneDaAAcheter(SessionUser acheteur, int idUniteImputation, LocalDate dateSouhaitee) {
        return creerLigneDaPourArticle(acheteur, idArticle, idUniteImputation, dateSouhaitee);
    }

    private Integer creerLigneDaPourArticle(SessionUser acheteur, int idArt, int idUniteImputation, LocalDate dateSouhaitee) {
        return creerLigneDaPourArticle(acheteur, idArt, idUniteImputation, dateSouhaitee, new BigDecimal("10"));
    }

    private Integer creerLigneDaPourArticle(SessionUser acheteur, int idArt, int idUniteImputation, LocalDate dateSouhaitee,
                                            BigDecimal quantite) {
        DemandeAchatRequest req = new DemandeAchatRequest(
                "MATIERE_PREMIERE", idUniteImputation, null, dateSouhaitee, "Besoin consultation test",
                List.of(new DemandeAchatRequest.LigneRequest(idArt, null, quantite, null, null)));
        DemandeAchatFicheDto brouillon = daService.creerBrouillon(req, acheteur);
        DemandeAchatFicheDto soumise = daService.soumettre(brouillon.id(), acheteur);
        return soumise.lignes().get(0).id();
    }
}
