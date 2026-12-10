package s5.itu.projetgestion.controller.approvisionnement.facturation;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import s5.itu.projetgestion.config.Acces;
import s5.itu.projetgestion.config.AuditContext;
import s5.itu.projetgestion.dto.auth.SessionUser;
import s5.itu.projetgestion.service.approvisionnement.facturation.FactureService;
import s5.itu.projetgestion.service.approvisionnement.facturation.FactureService.*;

/** Bloc A4 — factures fournisseur (P5, Sprint 3) : saisie, rapprochement 3 pièces, déblocage de litige, annulation. */
@RestController
@RequestMapping("/api/appro/factures")
public class FactureController {

    private static final String TYPE_ENTITE = FactureService.TYPE_ENTITE;
    /** Documents comptables : Finance et DG ; le service Appro n'y a pas accès. */
    private static final String[] ROLES_LECTURE = {Acces.FINANCE, Acces.DG};

    private final FactureService service;

    public FactureController(FactureService service) {
        this.service = service;
    }

    public record MotifRequest(String motif) {}

    @GetMapping
    public PageFactureDto lister(@RequestParam(required = false) String etat,
                                 @RequestParam(required = false) Integer idTiers,
                                 @RequestParam(required = false) Integer idBc,
                                 @RequestParam(required = false) Boolean echeanceProche,
                                 @RequestParam(required = false) String q,
                                 @RequestParam(defaultValue = "0") int page,
                                 @RequestParam(defaultValue = "20") int size,
                                 HttpSession session) {
        Acces.exiger(session, ROLES_LECTURE);
        return service.lister(etat, idTiers, idBc, echeanceProche, q, page, size);
    }

    @GetMapping("/{id:\\d+}")
    public FactureFicheDto fiche(@PathVariable Integer id, HttpSession session) {
        SessionUser su = Acces.exiger(session, ROLES_LECTURE);
        return service.fiche(id, su);
    }

    @GetMapping("/bc-facturables")
    public List<BcFacturableDto> bcFacturables(@RequestParam(required = false) String q, HttpSession session) {
        Acces.exiger(session, Acces.FINANCE);
        return service.bcFacturables(q);
    }

    @PostMapping
    public ResponseEntity<FactureFicheDto> saisir(@RequestBody FactureRequest req, HttpSession session,
                                                  HttpServletRequest request) {
        FactureFicheDto dto = service.saisir(req, Acces.connecte(session));
        AuditContext.annoter(request, TYPE_ENTITE, dto.entete().id(), "Saisie facture " + dto.entete().reference()
                + " (n° fournisseur " + dto.entete().numeroFournisseur() + ")");
        return ResponseEntity.status(HttpStatus.CREATED).body(dto);
    }

    @PostMapping("/{id:\\d+}/rapprocher")
    public FactureFicheDto rapprocher(@PathVariable Integer id, HttpSession session, HttpServletRequest request) {
        FactureFicheDto dto = service.rapprocher(id, Acces.connecte(session));
        AuditContext.annoter(request, TYPE_ENTITE, id, "Rapprochement 3 pièces " + dto.entete().reference()
                + " → " + dto.entete().etat());
        return dto;
    }

    @PostMapping(value = "/{id:\\d+}/debloquer", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public FactureFicheDto debloquer(@PathVariable Integer id, @RequestParam String mode,
                                     @RequestParam(required = false) String motif,
                                     @RequestParam(required = false) MultipartFile justificatif,
                                     HttpSession session, HttpServletRequest request) {
        FactureFicheDto dto = service.debloquer(id, new DeblocageRequest(mode, motif), justificatif, Acces.connecte(session));
        AuditContext.annoter(request, TYPE_ENTITE, id, "Déblocage litige " + dto.entete().reference() + " (" + mode + ")");
        return dto;
    }

    @PostMapping("/{id:\\d+}/annuler")
    public FactureFicheDto annuler(@PathVariable Integer id, @RequestBody MotifRequest req, HttpSession session,
                                   HttpServletRequest request) {
        FactureFicheDto dto = service.annuler(id, req.motif(), Acces.connecte(session));
        AuditContext.annoter(request, TYPE_ENTITE, id, "Annulation facture " + dto.entete().reference());
        return dto;
    }
}
