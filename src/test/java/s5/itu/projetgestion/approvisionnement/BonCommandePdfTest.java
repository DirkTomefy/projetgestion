package s5.itu.projetgestion.approvisionnement;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import s5.itu.projetgestion.service.approvisionnement.commande.CommandeLectureService;
import s5.itu.projetgestion.service.commun.PdfService;

/** Critère P4 Sprint 1 : le gabarit templates/appro/bon-commande.html se rend en PDF (XHTML bien formé). */
@SpringBootTest
class BonCommandePdfTest {

    @Autowired private PdfService pdf;
    @Autowired private CommandeLectureService commandes;

    @Test
    void lectureDesCommandesExecuteSesRequetesSansErreur() {
        var page = commandes.lister("BROUILLON", "BC", 0, 20);
        assertNotNull(page.content());
        assertEquals(0, page.page());
        assertThrows(org.springframework.web.server.ResponseStatusException.class, () -> commandes.fiche(-1));
    }

    @Test
    void gabaritBonCommandeProduitUnPdf() {
        Map<String, Object> bc = new HashMap<>();
        bc.put("reference", "BC-2026-0001");
        bc.put("versionContrat", 2);
        bc.put("dateCommande", LocalDate.of(2026, 12, 8));
        bc.put("dateLivraisonPrevue", LocalDate.of(2026, 12, 20));
        bc.put("conditionsPaiement", 30);
        bc.put("uniteImputation", "Production");
        bc.put("exercice", 2026);
        bc.put("depot", "Dépôt central");
        bc.put("adresseLivraison", "Lot II A 12, Antananarivo");
        bc.put("acheteur", "Acheteur test");
        bc.put("valideur", null);
        bc.put("consultation", "CON-2026-0001");
        bc.put("fraisAnnexesHt", new BigDecimal("15000.00"));
        bc.put("montantHt", new BigDecimal("965000.00"));
        bc.put("montantTva", new BigDecimal("193000.00"));
        bc.put("montantTtc", new BigDecimal("1158000.00"));

        Map<String, Object> fournisseur = new HashMap<>();
        fournisseur.put("raisonSociale", "Fournisseur B & Cie");
        fournisseur.put("adresse", "Zone industrielle");
        fournisseur.put("nif", "1234567890");
        fournisseur.put("stat", null);
        fournisseur.put("email", "contact@fournisseur-b.test");
        fournisseur.put("telephone", null);

        Map<String, Object> entreprise = new HashMap<>();
        entreprise.put("raisonSociale", "Entreprise test");
        entreprise.put("adresse", "Antananarivo");
        entreprise.put("nif", null);
        entreprise.put("stat", null);

        Map<String, Object> ligne = Map.of("sku", "MP-001", "libelle", "Farine T55 <sac 50 kg>", "unite", "sac",
                "qteCommandee", new BigDecimal("100.0000"), "prixUnitaireHt", new BigDecimal("9500.00"),
                "tauxTva", new BigDecimal("20.00"), "montantHt", new BigDecimal("950000.00"));

        Map<String, Object> vars = Map.of("bc", bc, "fournisseur", fournisseur, "entreprise", entreprise,
                "lignes", List.of(ligne));

        String html = pdf.html("appro/bon-commande", vars);
        assertTrue(html.contains("BC-2026-0001"));
        assertTrue(html.contains("950 000,00"), "Montant formaté à la française");
        assertTrue(html.contains("&lt;sac 50 kg&gt;"), "Libellé échappé");

        byte[] octets = pdf.generer("appro/bon-commande", vars);
        assertTrue(octets.length > 1000);
        assertEquals("%PDF", new String(octets, 0, 4, StandardCharsets.US_ASCII));
    }
}
