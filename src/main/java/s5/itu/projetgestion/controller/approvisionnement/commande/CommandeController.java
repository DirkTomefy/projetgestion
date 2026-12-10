package s5.itu.projetgestion.controller.approvisionnement.commande;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import s5.itu.projetgestion.config.Acces;
import s5.itu.projetgestion.config.AuditContext;
import s5.itu.projetgestion.dto.auth.SessionUser;
import s5.itu.projetgestion.service.approvisionnement.commande.CommandeLectureService;
import s5.itu.projetgestion.service.approvisionnement.commande.CommandeWorkflowService;

/** Bloc A3 — bons de commande (P4) : lecture, validation, envoi, annulation, clôture, PDF. */
@RestController
@RequestMapping("/api/appro/commandes")
public class CommandeController {

    private static final String[] ROLES_LECTURE = {
            Acces.ACHETEUR, Acces.RESPONSABLE_APPRO, Acces.MAGASINIER, Acces.CONTROLEUR_QUALITE,
            Acces.FINANCE, Acces.DG, Acces.ADMIN
    };

    private final CommandeLectureService service;
    private final CommandeWorkflowService workflow;

    public CommandeController(CommandeLectureService service, CommandeWorkflowService workflow) {
        this.service = service;
        this.workflow = workflow;
    }

    public record MotifRequest(String motif) {}

    @GetMapping
    public CommandeLectureService.PageBcDto lister(@RequestParam(required = false) String etat,
                                                   @RequestParam(required = false) String q,
                                                   @RequestParam(defaultValue = "0") int page,
                                                   @RequestParam(defaultValue = "20") int size,
                                                   HttpSession session) {
        Acces.exiger(session, ROLES_LECTURE);
        return service.lister(etat, q, page, size);
    }

    @GetMapping("/{id:\\d+}")
    public CommandeLectureService.BcFicheDto fiche(@PathVariable Integer id, HttpSession session) {
        SessionUser su = Acces.exiger(session, ROLES_LECTURE);
        return service.fiche(id).avecActions(workflow.actions(id, su));
    }

    @GetMapping("/{id:\\d+}/pdf")
    public ResponseEntity<byte[]> pdf(@PathVariable Integer id, HttpSession session) {
        Acces.exiger(session, ROLES_LECTURE);
        CommandeWorkflowService.PdfBcDto pdf = workflow.pdf(id);
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.inline().filename(pdf.nomFichier()).build().toString())
                .body(pdf.contenu());
    }

    /** Resp. Appro (hors auteur, RG-DRT-A02 n°4) ou DG / délégué : contrôle fin dans le service. */
    @PostMapping("/{id:\\d+}/valider")
    public CommandeWorkflowService.TransitionBcDto valider(@PathVariable Integer id, HttpSession session,
                                                           HttpServletRequest request) {
        SessionUser su = Acces.connecte(session);
        var dto = workflow.valider(id, su);
        AuditContext.annoter(request, CommandeWorkflowService.TYPE_BC, id, "Validation BC " + dto.reference());
        return dto;
    }

    @PostMapping("/{id:\\d+}/envoyer")
    public CommandeWorkflowService.TransitionBcDto envoyer(@PathVariable Integer id, HttpSession session,
                                                           HttpServletRequest request) {
        SessionUser su = Acces.exiger(session, Acces.ACHETEUR, Acces.RESPONSABLE_APPRO);
        var dto = workflow.envoyer(id, su);
        AuditContext.annoter(request, CommandeWorkflowService.TYPE_BC, id, "Envoi BC " + dto.reference());
        return dto;
    }

    @PostMapping("/{id:\\d+}/annuler")
    public CommandeWorkflowService.TransitionBcDto annuler(@PathVariable Integer id,
                                                           @RequestBody(required = false) MotifRequest req,
                                                           HttpSession session, HttpServletRequest request) {
        SessionUser su = Acces.exiger(session, Acces.ACHETEUR, Acces.RESPONSABLE_APPRO);
        var dto = workflow.annuler(id, req == null ? null : req.motif(), su);
        AuditContext.annoter(request, CommandeWorkflowService.TYPE_BC, id, "Annulation BC " + dto.reference());
        return dto;
    }

    @PostMapping("/{id:\\d+}/cloturer")
    public CommandeWorkflowService.TransitionBcDto cloturer(@PathVariable Integer id,
                                                            @RequestBody(required = false) MotifRequest req,
                                                            HttpSession session, HttpServletRequest request) {
        SessionUser su = Acces.exiger(session, Acces.RESPONSABLE_APPRO);
        var dto = workflow.cloturer(id, req == null ? null : req.motif(), su);
        AuditContext.annoter(request, CommandeWorkflowService.TYPE_BC, id, "Clôture BC " + dto.reference());
        return dto;
    }
}
