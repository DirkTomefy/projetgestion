package s5.itu.projetgestion.approvisionnement;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import s5.itu.projetgestion.service.approvisionnement.consultation.ComparateurService;
import s5.itu.projetgestion.service.approvisionnement.consultation.ComparateurService.OffreComparaison;
import s5.itu.projetgestion.service.approvisionnement.consultation.ComparateurService.Poids;
import s5.itu.projetgestion.service.approvisionnement.consultation.ComparateurService.ProfilPonderation;
import s5.itu.projetgestion.service.approvisionnement.consultation.ComparateurService.ResultatOffre;

/** Sprint 3 P3 — cas limites du comparateur pondéré (RG-CON-04..06), sans Spring ni base. */
class ComparateurLimitesTest {

    private final ComparateurService comparateur = new ComparateurService();

    private static OffreComparaison offre(int id, String nom, String cout, int delai, int paiement, String note) {
        return new OffreComparaison(id, id, nom, new BigDecimal(cout), delai, paiement, new BigDecimal(note));
    }

    private static Poids poids(String prix, String delai, String paiement, String qualite) {
        return new Poids(new BigDecimal(prix), new BigDecimal(delai), new BigDecimal(paiement), new BigDecimal(qualite));
    }

    // ------------------------------------------------------------------ Listes d'offres

    @Test
    void listeVideOuNulleRenvoieUnClassementVide() {
        assertTrue(comparateur.comparer(List.of(), ProfilPonderation.PRIX).isEmpty());
        assertTrue(comparateur.comparer(null, ProfilPonderation.PRIX).isEmpty());
    }

    @Test
    void offreUniqueEstRecommandeeEtSeuleLaQualiteLaPenalise() {
        List<ResultatOffre> r = comparateur.comparer(
                List.of(offre(1, "Seule", "1000", 10, 30, "12")), ProfilPonderation.EQUILIBRE);
        assertEquals(1, r.size());
        // S_prix = S_délai = S_paiement = 1 (pire == meilleur) ; S_qualité = 12/20 → 40 + 30 + 15 + 15 × 0,6 = 94,00
        assertEquals(new BigDecimal("94.00"), r.get(0).scoreGlobal());
        assertEquals(1, r.get(0).rang());
        assertTrue(r.get(0).recommandee());
    }

    @Test
    void meilleureOffreSurTousLesCriteresAtteintCentEtLaPireZero() {
        List<ResultatOffre> r = comparateur.comparer(List.of(
                offre(1, "Top", "100", 1, 60, "20"),
                offre(2, "Flop", "900", 30, 0, "0")), ProfilPonderation.TRESORERIE);
        assertEquals("Top", r.get(0).fournisseur());
        assertEquals(new BigDecimal("100.00"), r.get(0).scoreGlobal());
        assertEquals(new BigDecimal("0.00"), r.get(1).scoreGlobal());
    }

    @Test
    void scoresToujoursDansLIntervalleZeroCentAvecRangsConsecutifs() {
        List<OffreComparaison> offres = new ArrayList<>();
        for (int i = 1; i <= 12; i++) {
            offres.add(offre(i, "O" + i, String.valueOf(1000 + (i * 37) % 500), (i * 7) % 20, (i * 11) % 60,
                    String.valueOf(i % 21)));
        }
        for (ProfilPonderation profil : ProfilPonderation.values()) {
            List<ResultatOffre> r = comparateur.comparer(offres, profil);
            assertEquals(12, r.size());
            for (int i = 0; i < r.size(); i++) {
                ResultatOffre o = r.get(i);
                assertEquals(i + 1, o.rang());
                assertEquals(2, o.scoreGlobal().scale());
                assertTrue(o.scoreGlobal().compareTo(BigDecimal.ZERO) >= 0, profil + " score < 0");
                assertTrue(o.scoreGlobal().compareTo(new BigDecimal("100")) <= 0, profil + " score > 100");
                if (i > 0) assertTrue(r.get(i - 1).scoreGlobal().compareTo(o.scoreGlobal()) >= 0, "Tri décroissant");
            }
            assertEquals(1, r.stream().filter(ResultatOffre::recommandee).count());
        }
    }

    @Test
    void coutNulAccepteSansDivisionParZeroDansLeBilan() {
        List<ResultatOffre> r = comparateur.comparer(List.of(
                offre(1, "Gratuit", "0", 5, 30, "10"),
                offre(2, "Payant", "500", 5, 30, "10")), ProfilPonderation.PRIX);
        assertEquals("Gratuit", r.get(0).fournisseur());
        assertTrue(r.get(1).avantagesInconvenients().contains("Surcoût"));
        assertFalse(r.get(1).avantagesInconvenients().contains("%"), "Pas de pourcentage quand le meilleur coût vaut 0");
    }

    @Test
    void tresGrandsMontantsSansPerteDePrecision() {
        List<ResultatOffre> r = comparateur.comparer(List.of(
                offre(1, "A", "999999999999.99", 5, 30, "10"),
                offre(2, "B", "999999999999.98", 5, 30, "10")), poids("100", "0", "0", "0"));
        assertEquals("B", r.get(0).fournisseur());
        assertEquals(new BigDecimal("100.00"), r.get(0).scoreGlobal());
        assertEquals(new BigDecimal("0.00"), r.get(1).scoreGlobal());
    }

    // ------------------------------------------------------------------ Validation des offres

    @Test
    void noteQualiteBornesZeroEtVingtAcceptees() {
        List<ResultatOffre> r = comparateur.comparer(List.of(
                offre(1, "Zero", "100", 5, 30, "0"),
                offre(2, "Vingt", "100", 5, 30, "20")), poids("0", "0", "0", "100"));
        assertEquals("Vingt", r.get(0).fournisseur());
        assertEquals(new BigDecimal("100.00"), r.get(0).scoreGlobal());
        assertEquals(new BigDecimal("0.00"), r.get(1).scoreGlobal());
    }

    @Test
    void offresInvalidesRefusees() {
        List<OffreComparaison> noteTropHaute = List.of(offre(1, "X", "100", 5, 30, "20.01"));
        List<OffreComparaison> noteNegative = List.of(offre(1, "X", "100", 5, 30, "-0.01"));
        List<OffreComparaison> noteNulle = List.of(new OffreComparaison(1, 1, "X", BigDecimal.TEN, 5, 30, null));
        List<OffreComparaison> coutNegatif = List.of(offre(1, "X", "-1", 5, 30, "10"));
        List<OffreComparaison> coutNul = List.of(new OffreComparaison(1, 1, "X", null, 5, 30, BigDecimal.TEN));
        List<OffreComparaison> delaiNegatif = List.of(offre(1, "X", "100", -1, 30, "10"));
        List<OffreComparaison> paiementNegatif = List.of(offre(1, "X", "100", 5, -1, "10"));
        for (List<OffreComparaison> offres : List.of(noteTropHaute, noteNegative, noteNulle, coutNegatif, coutNul,
                delaiNegatif, paiementNegatif)) {
            assertThrows(IllegalArgumentException.class, () -> comparateur.comparer(offres, ProfilPonderation.PRIX));
        }
    }

    // ------------------------------------------------------------------ Poids

    @Test
    void poidsExtremesAcceptes() {
        assertDoesNotThrow(() -> comparateur.validerPoids(poids("100", "0", "0", "0")));
        assertDoesNotThrow(() -> comparateur.validerPoids(poids("0", "0", "0", "100")));
        assertDoesNotThrow(() -> comparateur.validerPoids(poids("33.33", "33.33", "33.34", "0")));
    }

    @Test
    void poidsInvalidesRefuses() {
        assertThrows(IllegalArgumentException.class, () -> comparateur.validerPoids(null));
        assertThrows(IllegalArgumentException.class,
                () -> comparateur.validerPoids(new Poids(null, BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("100"))));
        assertThrows(IllegalArgumentException.class, () -> comparateur.validerPoids(poids("-10", "50", "30", "30")));
        assertThrows(IllegalArgumentException.class, () -> comparateur.validerPoids(poids("110", "-10", "0", "0")));
        assertThrows(IllegalArgumentException.class, () -> comparateur.validerPoids(poids("33.33", "33.33", "33.33", "0")));
        assertThrows(IllegalArgumentException.class, () -> comparateur.validerPoids(poids("40.01", "30", "15", "15")));
    }

    @Test
    void poidsArrondisADeuxDecimalesHalfUp() {
        Poids p = comparateur.validerPoids(poids("39.995", "30.005", "15", "14.99"));
        assertEquals(new BigDecimal("40.00"), p.prix());
        assertEquals(new BigDecimal("30.01"), p.delai());
        // 40.00 + 30.01 + 15 + 15 = 100.01 → refusé : l'arrondi ne doit pas masquer une somme fausse
        assertThrows(IllegalArgumentException.class, () -> comparateur.validerPoids(poids("40.004", "30.005", "15", "15")));
    }

    // ------------------------------------------------------------------ Profils

    @Test
    void profilParDefautEtInsensibleALaCasse() {
        assertEquals(ProfilPonderation.EQUILIBRE.poids(), comparateur.poidsDuProfil(null));
        assertEquals(ProfilPonderation.EQUILIBRE.poids(), comparateur.poidsDuProfil("  "));
        assertEquals(ProfilPonderation.URGENCE.poids(), comparateur.poidsDuProfil(" urgence "));
        assertThrows(IllegalArgumentException.class, () -> comparateur.poidsDuProfil("RAPIDE"));
        assertThrows(IllegalArgumentException.class,
                () -> comparateur.comparer(List.of(offre(1, "X", "1", 1, 1, "1")), (ProfilPonderation) null));
    }

    @Test
    void chaqueProfilSommeACent() {
        for (ProfilPonderation profil : ProfilPonderation.values()) {
            Poids p = profil.poids();
            assertEquals(0, p.prix().add(p.delai()).add(p.paiement()).add(p.qualite()).compareTo(new BigDecimal("100")),
                    profil.name());
        }
    }

    // ------------------------------------------------------------------ Départage RG-CON-06

    @Test
    void egaliteScoreEtCoutDepartageeParLeDelaiLePlusCourt() {
        // 100 % paiement, délais de paiement identiques → tous à 100
        List<ResultatOffre> r = comparateur.comparer(List.of(
                offre(1, "Lent", "1000", 20, 30, "10"),
                offre(2, "Rapide", "1000", 3, 30, "10")), poids("0", "0", "100", "0"));
        assertEquals(r.get(0).scoreGlobal(), r.get(1).scoreGlobal());
        assertEquals("Rapide", r.get(0).fournisseur());
    }

    @Test
    void egaliteScoreCoutEtDelaiDepartageeParLaMeilleureQualite() {
        List<ResultatOffre> r = comparateur.comparer(List.of(
                offre(1, "Moyen", "1000", 5, 30, "11"),
                offre(2, "Bon", "1000", 5, 30, "17")), poids("0", "0", "100", "0"));
        assertEquals("Bon", r.get(0).fournisseur());
        assertTrue(r.get(0).recommandee());
    }

    @Test
    void egaliteTotaleDepartageeParIdentifiantDeProforma() {
        List<ResultatOffre> r = comparateur.comparer(List.of(
                offre(9, "Neuf", "1000", 5, 30, "12"),
                offre(4, "Quatre", "1000", 5, 30, "12")), ProfilPonderation.EQUILIBRE);
        assertEquals("Quatre", r.get(0).fournisseur());
        assertEquals(2, r.get(1).rang());
        assertFalse(r.get(1).recommandee());
    }

    @Test
    void arrondiFinalHalfUpADeuxDecimales() {
        // Prix seul à 100 % ; A = 1000 (meilleur), C = 1300 (pire), B = 1200 → S = 100/300 = 0,333… → 33,33
        List<ResultatOffre> r = comparateur.comparer(List.of(
                offre(1, "A", "1000", 5, 30, "10"),
                offre(2, "B", "1200", 5, 30, "10"),
                offre(3, "C", "1300", 5, 30, "10")), poids("100", "0", "0", "0"));
        assertEquals(new BigDecimal("33.33"), r.get(1).scoreGlobal());
        // B = 1100 → S = 200/300 = 0,666… → 66,67 (HALF_UP)
        List<ResultatOffre> r2 = comparateur.comparer(List.of(
                offre(1, "A", "1000", 5, 30, "10"),
                offre(2, "B", "1100", 5, 30, "10"),
                offre(3, "C", "1300", 5, 30, "10")), poids("100", "0", "0", "0"));
        assertEquals(new BigDecimal("66.67"), r2.get(1).scoreGlobal());
    }
}
