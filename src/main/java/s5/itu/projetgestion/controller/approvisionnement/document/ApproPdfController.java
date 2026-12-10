package s5.itu.projetgestion.controller.approvisionnement.document;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpSession;
import s5.itu.projetgestion.config.Acces;
import s5.itu.projetgestion.dto.auth.SessionUser;
import s5.itu.projetgestion.service.approvisionnement.document.ApproPdfService;
import s5.itu.projetgestion.service.approvisionnement.document.ApproPdfService.PdfDto;

/**
 * Export PDF des pièces Approvisionnement. Chaque PDF suit les droits de lecture de l'écran correspondant :
 * factures et avoirs (Finance, DG), bons de retour (acteurs Appro, DG, ADMIN), reliquats d'un BC (lecture des BC).
 */
@RestController
public class ApproPdfController {

    private static final String[] LECTURE_FINANCE = {Acces.FINANCE, Acces.DG};
    private static final String[] LECTURE_RETOURS = {
            Acces.ACHETEUR, Acces.RESPONSABLE_APPRO, Acces.MAGASINIER, Acces.CONTROLEUR_QUALITE, Acces.DG, Acces.ADMIN};
    private static final String[] LECTURE_BC = {
            Acces.ACHETEUR, Acces.RESPONSABLE_APPRO, Acces.MAGASINIER, Acces.CONTROLEUR_QUALITE,
            Acces.FINANCE, Acces.DG, Acces.ADMIN};

    private final ApproPdfService service;

    public ApproPdfController(ApproPdfService service) {
        this.service = service;
    }

    @GetMapping("/api/appro/factures/{id:\\d+}/pdf")
    public ResponseEntity<byte[]> facture(@PathVariable Integer id, HttpSession session) {
        SessionUser su = Acces.exiger(session, LECTURE_FINANCE);
        return reponse(service.facture(id, su));
    }

    @GetMapping("/api/appro/avoirs/{id:\\d+}/pdf")
    public ResponseEntity<byte[]> avoir(@PathVariable Integer id, HttpSession session) {
        Acces.exiger(session, LECTURE_FINANCE);
        return reponse(service.avoir(id));
    }

    @GetMapping("/api/appro/retours/{id:\\d+}/pdf")
    public ResponseEntity<byte[]> bonRetour(@PathVariable Integer id, HttpSession session) {
        Acces.exiger(session, LECTURE_RETOURS);
        return reponse(service.bonRetour(id));
    }

    @GetMapping("/api/appro/commandes/{id:\\d+}/reliquats/pdf")
    public ResponseEntity<byte[]> reliquats(@PathVariable Integer id, HttpSession session) {
        Acces.exiger(session, LECTURE_BC);
        return reponse(service.reliquats(id));
    }

    private static ResponseEntity<byte[]> reponse(PdfDto pdf) {
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().filename(pdf.nomFichier()).build().toString())
                .body(pdf.contenu());
    }
}
