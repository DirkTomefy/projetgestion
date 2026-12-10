package s5.itu.projetgestion.service.approvisionnement.retour;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

/** RG-RET-05 : note = clamp(0, 20, 20 × acceptées / reçues − nb réclamations 12 mois). */
class NoteQualiteCalculTest {

    private static void verifier(String attendu, String recues, String acceptees, int recl) {
        assertEquals(0, new BigDecimal(attendu).compareTo(
                NoteQualiteService.calculer(new BigDecimal(recues), new BigDecimal(acceptees), recl)));
    }

    @Test void parfait() { verifier("20", "100", "100", 0); }
    @Test void tauxEtReclamations() { verifier("16", "100", "90", 2); }
    @Test void plancherAZero() { verifier("0", "100", "10", 5); }
    @Test void arrondiDeuxDecimales() { verifier("13.33", "3", "2", 0); }
}
