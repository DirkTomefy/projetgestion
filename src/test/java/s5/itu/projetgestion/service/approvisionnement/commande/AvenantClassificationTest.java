package s5.itu.projetgestion.service.approvisionnement.commande;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import s5.itu.projetgestion.service.approvisionnement.commande.AvenantService.SnapshotBc;
import s5.itu.projetgestion.service.approvisionnement.commande.AvenantService.SnapshotLigne;

/** RG-BC-06 : classification critique / mineur d'un avenant. */
class AvenantClassificationTest {

    private static final LocalDate LIV = LocalDate.of(2026, 12, 1);

    private static SnapshotLigne ligne(String qte, String pu) {
        BigDecimal q = new BigDecimal(qte), p = new BigDecimal(pu);
        return new SnapshotLigne(1, "SKU-1", q, p, new BigDecimal("20.00"), q.multiply(p));
    }

    private static SnapshotBc bc(LocalDate liv, int conditions, String ttc, SnapshotLigne l) {
        return new SnapshotBc(liv, conditions, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal(ttc), List.of(l));
    }

    private static final SnapshotBc AVANT = bc(LIV, 30, "1200.00", ligne("10", "100"));

    @Test
    void baisseDeQuantiteEtDeMontantEstMineure() {
        assertTrue(AvenantService.raisonsCritique(AVANT, bc(LIV, 30, "960.00", ligne("8", "100")), 15).isEmpty());
    }

    @Test
    void hausseDePrixEstCritique() {
        List<String> r = AvenantService.raisonsCritique(AVANT, bc(LIV, 30, "1212.00", ligne("10", "101")), 15);
        assertTrue(r.stream().anyMatch(s -> s.contains("prix")));
        assertTrue(r.stream().anyMatch(s -> s.contains("montant total")));
    }

    @Test
    void hausseDeQuantiteCritiqueMemeAMontantEgal() {
        assertFalse(AvenantService.raisonsCritique(AVANT, bc(LIV, 30, "1200.00", ligne("12", "83.33")), 15).isEmpty());
    }

    @Test
    void changementDesConditionsDePaiementEstCritique() {
        assertFalse(AvenantService.raisonsCritique(AVANT, bc(LIV, 45, "1200.00", ligne("10", "100")), 15).isEmpty());
    }

    @Test
    void prolongationDe15JoursResteMineure16Critique() {
        assertTrue(AvenantService.raisonsCritique(AVANT, bc(LIV.plusDays(15), 30, "1200.00", ligne("10", "100")), 15).isEmpty());
        assertFalse(AvenantService.raisonsCritique(AVANT, bc(LIV.plusDays(16), 30, "1200.00", ligne("10", "100")), 15).isEmpty());
    }

    @Test
    void avancementDeLivraisonEstMineur() {
        assertTrue(AvenantService.raisonsCritique(AVANT, bc(LIV.minusDays(30), 30, "1200.00", ligne("10", "100")), 15).isEmpty());
    }
}
