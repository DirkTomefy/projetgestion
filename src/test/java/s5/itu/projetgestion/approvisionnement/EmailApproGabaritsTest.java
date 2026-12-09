package s5.itu.projetgestion.approvisionnement;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.thymeleaf.ITemplateEngine;
import org.thymeleaf.context.Context;

/** Chaque gabarit emails/appro-*.html se compile et affiche le message, le destinataire et le lien d'action. */
@SpringBootTest
class EmailApproGabaritsTest {

    @Autowired private ITemplateEngine templateEngine;

    @Test
    void tousLesGabaritsApproSAffichent() {
        for (String gabarit : new String[]{"appro-a-valider", "appro-a-traiter", "appro-decision",
                "appro-servie-stock", "appro-alerte", "appro-notification"}) {
            Context ctx = new Context();
            ctx.setVariables(Map.of(
                    "sujet", "Sujet test",
                    "nomDestinataire", "Hery Rakoto",
                    "message", "La demande d'achat DA-2026-0001 attend votre validation N+1.",
                    "lien", "http://localhost:5173/appro/demandes/1",
                    "libelleAction", "Examiner la demande",
                    "delegation", true));
            String html = templateEngine.process("emails/" + gabarit, ctx);
            assertTrue(html.contains("Hery Rakoto"), gabarit);
            assertTrue(html.contains("DA-2026-0001"), gabarit);
            assertTrue(html.contains("href=\"http://localhost:5173/appro/demandes/1\""), gabarit);
            assertTrue(html.contains("au titre d&#39;une délégation") || html.contains("au titre d'une délégation"), gabarit);
        }
    }
}
