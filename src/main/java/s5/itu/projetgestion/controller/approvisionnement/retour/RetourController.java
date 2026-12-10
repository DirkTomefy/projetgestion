package s5.itu.projetgestion.controller.approvisionnement.retour;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import s5.itu.projetgestion.config.Acces;
import s5.itu.projetgestion.config.AuditContext;
import s5.itu.projetgestion.dto.auth.SessionUser;
import s5.itu.projetgestion.service.approvisionnement.retour.BonRetourService;

/** Bloc A3 — bons de retour fournisseur (P4). */
@RestController
@RequestMapping("/api/appro/retours")
public class RetourController {

    private static final String[] ROLES_LECTURE = {
            Acces.ACHETEUR, Acces.RESPONSABLE_APPRO, Acces.MAGASINIER, Acces.CONTROLEUR_QUALITE,
            Acces.FINANCE, Acces.DG, Acces.ADMIN
    };
    private static final String[] ROLES_SAISIE = {Acces.ACHETEUR, Acces.RESPONSABLE_APPRO, Acces.MAGASINIER};

    private final BonRetourService service;

    public RetourController(BonRetourService service) {
        this.service = service;
    }

    @GetMapping
    public BonRetourService.PageDto lister(@RequestParam(required = false) String etat,
                                           @RequestParam(required = false) Integer idReception,
                                           @RequestParam(required = false) String q,
                                           @RequestParam(defaultValue = "0") int page,
                                           @RequestParam(defaultValue = "20") int size,
                                           HttpSession session) {
        Acces.exiger(session, ROLES_LECTURE);
        return service.lister(etat, idReception, q, page, size);
    }

    @GetMapping("/{id:\\d+}")
    public BonRetourService.RetourDto fiche(@PathVariable Integer id, HttpSession session) {
        SessionUser su = Acces.exiger(session, ROLES_LECTURE);
        return service.fiche(id, su);
    }

    @PostMapping
    public ResponseEntity<BonRetourService.RetourDto> creer(@RequestBody BonRetourService.RetourRequest req,
                                                            HttpSession session, HttpServletRequest request) {
        SessionUser su = Acces.exiger(session, ROLES_SAISIE);
        var dto = service.creer(req, su);
        AuditContext.annoter(request, BonRetourService.TYPE_RETOUR, dto.id(), "Saisie retour " + dto.reference());
        return ResponseEntity.status(HttpStatus.CREATED).body(dto);
    }

    @PostMapping("/{id:\\d+}/valider")
    public BonRetourService.RetourDto valider(@PathVariable Integer id,
                                              @RequestBody(required = false) BonRetourService.ValidationRequest req,
                                              HttpSession session, HttpServletRequest request) {
        SessionUser su = Acces.exiger(session, ROLES_SAISIE);
        var dto = service.valider(id, req == null ? null : req.version(), su);
        AuditContext.annoter(request, BonRetourService.TYPE_RETOUR, id, "Validation retour " + dto.reference());
        return dto;
    }

    @PostMapping("/{id:\\d+}/remplacement")
    public BonRetourService.RetourDto remplacement(@PathVariable Integer id,
                                                   @RequestBody BonRetourService.RemplacementRequest req,
                                                   HttpSession session, HttpServletRequest request) {
        SessionUser su = Acces.exiger(session, ROLES_SAISIE);
        var dto = service.marquerRemplace(id, req == null ? null : req.idReceptionRemplacement(), su);
        AuditContext.annoter(request, BonRetourService.TYPE_RETOUR, id, "Retour remplacé " + dto.reference());
        return dto;
    }

    @PostMapping("/{id:\\d+}/avoir-recu")
    public BonRetourService.RetourDto avoirRecu(@PathVariable Integer id, HttpSession session,
                                                HttpServletRequest request) {
        SessionUser su = Acces.exiger(session, Acces.FINANCE, Acces.RESPONSABLE_APPRO);
        var dto = service.marquerAvoirRecu(id, su);
        AuditContext.annoter(request, BonRetourService.TYPE_RETOUR, id, "Avoir reçu " + dto.reference());
        return dto;
    }
}
