package s5.itu.projetgestion.approvisionnement;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import s5.itu.projetgestion.service.approvisionnement.consultation.ComparateurService;
import s5.itu.projetgestion.service.approvisionnement.consultation.ComparateurService.OffreComparaison;
import s5.itu.projetgestion.service.approvisionnement.consultation.ComparateurService.Poids;
import s5.itu.projetgestion.service.approvisionnement.consultation.ComparateurService.ProfilPonderation;
import s5.itu.projetgestion.service.approvisionnement.consultation.ComparateurService.ResultatOffre;

/** Critère « Terminé quand » P3 Sprint 1 : test oracle A/B/C exact (RG-CON-04..06), sans Spring ni base. */
class ComparateurServiceTest {

    private final ComparateurService comparateur = new ComparateurService();

    /** Fil rouge : 100 unités, A = 10 000 / 2 j / 15 j / 16, B = 9 500 / 14 j / 30 j / 16, C = 9 800 / 7 j / 30 j / 12. */
    private static List<OffreComparaison> offresFilRouge() {
        return List.of(
                new OffreComparaison(1, 101, "A", new BigDecimal("1000000"), 2, 15, new BigDecimal("16")),
                new OffreComparaison(2, 102, "B", new BigDecimal("950000"), 14, 30, new BigDecimal("16")),
                new OffreComparaison(3, 103, "C", new BigDecimal("980000"), 7, 30, new BigDecimal("12")));
    }

    private Map<String, ResultatOffre> comparer(ProfilPonderation profil) {
        return comparateur.comparer(offresFilRouge(), profil).stream()
                .collect(Collectors.toMap(ResultatOffre::fournisseur, Function.identity()));
    }

    private static void verifierScores(Map<String, ResultatOffre> r, String a, String b, String c, String gagnant) {
        assertEquals(new BigDecimal(a), r.get("A").scoreGlobal());
        assertEquals(new BigDecimal(b), r.get("B").scoreGlobal());
        assertEquals(new BigDecimal(c), r.get("C").scoreGlobal());
        assertTrue(r.get(gagnant).recommandee(), "L'offre " + gagnant + " doit être recommandée");
        assertEquals(1, r.get(gagnant).rang());
        assertEquals(1, r.values().stream().filter(ResultatOffre::recommandee).count());
    }

    @Test
    void oracleProfilUrgenceRecommandeA() {
        verifierScores(comparer(ProfilPonderation.URGENCE), "58.00", "48.00", "57.17", "A");
    }

    @Test
    void oracleProfilPrixRecommandeB() {
        verifierScores(comparer(ProfilPonderation.PRIX), "28.00", "78.00", "51.67", "B");
    }

    @Test
    void oracleProfilEquilibreRecommandeB() {
        verifierScores(comparer(ProfilPonderation.EQUILIBRE), "42.00", "67.00", "57.50", "B");
    }

    @Test
    void oracleProfilTresorerieRecommandeB() {
        verifierScores(comparer(ProfilPonderation.TRESORERIE), "28.00", "78.00", "69.67", "B");
    }

    @Test
    void sommeDesPoidsDifferenteDeCentRefusee() {
        Poids faux = new Poids(new BigDecimal("50"), new BigDecimal("30"), new BigDecimal("10"), new BigDecimal("5"));
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> comparateur.comparer(offresFilRouge(), faux));
        assertTrue(e.getMessage().contains("100.00"));
    }

    @Test
    void offresIdentiquesValentToutesCentPointsSurLesCriteresMinMax() {
        List<OffreComparaison> offres = List.of(
                new OffreComparaison(1, 1, "X", new BigDecimal("500"), 5, 30, new BigDecimal("20")),
                new OffreComparaison(2, 2, "Y", new BigDecimal("500"), 5, 30, new BigDecimal("20")));
        List<ResultatOffre> r = comparateur.comparer(offres, ProfilPonderation.EQUILIBRE);
        // pire == meilleur → S = 1 sur prix, délai et paiement ; qualité 20/20 → score 100
        assertEquals(new BigDecimal("100.00"), r.get(0).scoreGlobal());
        assertEquals(new BigDecimal("100.00"), r.get(1).scoreGlobal());
        assertEquals(1, r.stream().filter(ResultatOffre::recommandee).count());
    }

    @Test
    void egaliteDeScoreDepartageeParCoutGlobalLePlusBas() {
        // Même score possible seulement si mêmes critères : on force l'égalité via des poids 100 % qualité.
        Poids qualiteSeule = new Poids(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("100"));
        List<OffreComparaison> offres = List.of(
                new OffreComparaison(1, 1, "Chere", new BigDecimal("1200"), 3, 30, new BigDecimal("15")),
                new OffreComparaison(2, 2, "Moins chere", new BigDecimal("1000"), 9, 30, new BigDecimal("15")));
        List<ResultatOffre> r = comparateur.comparer(offres, qualiteSeule);
        assertEquals(r.get(0).scoreGlobal(), r.get(1).scoreGlobal());
        assertEquals("Moins chere", r.get(0).fournisseur());
        assertTrue(r.get(0).recommandee());
    }
}
