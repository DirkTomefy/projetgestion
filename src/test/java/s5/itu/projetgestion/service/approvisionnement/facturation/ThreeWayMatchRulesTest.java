package s5.itu.projetgestion.service.approvisionnement.facturation;

import static org.junit.jupiter.api.Assertions.*;
import static s5.itu.projetgestion.service.approvisionnement.facturation.ThreeWayMatchService.*;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

/** Règles pures du rapprochement 3 pièces (RG-FAC-04 / RG-FAC-08) : ±2 % prix, 0 % quantité, FRAIS. */
class ThreeWayMatchRulesTest {

    private static BigDecimal d(String s) { return new BigDecimal(s); }
    private static final BigDecimal DEUX = d("2");
    private static final BigDecimal ZERO = BigDecimal.ZERO;

    @Test
    void prixExactementA2PourcentEstAccepte() {
        assertTrue(prixDansTolerance(d("102.00"), d("100.00"), DEUX));
        assertTrue(prixDansTolerance(d("98.00"), d("100.00"), DEUX));
    }

    @Test
    void prixJusteAuDelaDe2PourcentEstRefuse() {
        assertFalse(prixDansTolerance(d("102.01"), d("100.00"), DEUX));
        assertFalse(prixDansTolerance(d("97.99"), d("100.00"), DEUX));
    }

    @Test
    void prixSurPetitMontantSansArrondiTrompeur() {
        // 1.02 / 1.00 = +2 % pile ; 1.03 = +3 %
        assertTrue(prixDansTolerance(d("1.02"), d("1.00"), DEUX));
        assertFalse(prixDansTolerance(d("1.03"), d("1.00"), DEUX));
    }

    @Test
    void prixBcNulExigePrixFactureNul() {
        assertTrue(prixDansTolerance(d("0"), d("0"), DEUX));
        assertFalse(prixDansTolerance(d("0.01"), d("0"), DEUX));
        assertEquals(0, ecartPrixRelatif(d("5"), d("0")).compareTo(BigDecimal.ONE));
    }

    @Test
    void ecartPrixRelatifEnFraction() {
        assertEquals(0, ecartPrixRelatif(d("103"), d("100")).compareTo(d("0.03")));
        assertEquals(0, ecartPrixRelatif(d("97"), d("100")).compareTo(d("0.03")));
    }

    @Test
    void quantiteToleranceZeroPourcent() {
        // accepté 10, déjà facturé 4 → 6 facturables
        assertTrue(qteDansTolerance(d("6"), d("10"), d("4"), ZERO));
        assertFalse(qteDansTolerance(d("6.0001"), d("10"), d("4"), ZERO));
        assertEquals(0, qteFacturableRestante(d("10"), d("4"), ZERO).compareTo(d("6")));
    }

    @Test
    void quantiteRienAccepteRienFacturable() {
        assertFalse(qteDansTolerance(d("1"), d("0"), d("0"), ZERO));
    }

    @Test
    void quantiteAvecToleranceParametree() {
        // tolérance 5 % : 10 acceptés → 10.5 facturables
        assertTrue(qteDansTolerance(d("10.5"), d("10"), d("0"), d("5")));
        assertFalse(qteDansTolerance(d("10.51"), d("10"), d("0"), d("5")));
    }

    @Test
    void fraisCumulesDansLaTolerance() {
        // prévu 1000 → plafond 1020
        assertTrue(fraisDansTolerance(d("600"), d("420"), d("1000"), DEUX));
        assertFalse(fraisDansTolerance(d("600"), d("420.01"), d("1000"), DEUX));
    }

    @Test
    void fraisNonPrevusAuBcSontHorsTolerance() {
        assertFalse(fraisDansTolerance(ZERO, d("0.01"), ZERO, DEUX));
    }
}
