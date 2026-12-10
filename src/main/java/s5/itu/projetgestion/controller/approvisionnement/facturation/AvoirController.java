package s5.itu.projetgestion.controller.approvisionnement.facturation;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import s5.itu.projetgestion.config.Acces;
import s5.itu.projetgestion.config.AuditContext;
import s5.itu.projetgestion.service.approvisionnement.facturation.AvoirService;
import s5.itu.projetgestion.service.approvisionnement.facturation.AvoirService.*;

/** Bloc A4 — avoirs fournisseur (P5, Sprint 3) : QUANTITE (100 %, une facture) et FINANCIER (fractionnable). */
@RestController
@RequestMapping("/api/appro/avoirs")
public class AvoirController {

    private static final String TYPE_ENTITE = AvoirService.TYPE_ENTITE;
    /** Documents comptables : Finance et DG ; le service Appro n'y a pas accès. */
    private static final String[] ROLES_LECTURE = {Acces.FINANCE, Acces.DG};

    private final AvoirService service;

    public AvoirController(AvoirService service) {
        this.service = service;
    }

    public record MotifRequest(String motif) {}

    @GetMapping
    public PageAvoirDto lister(@RequestParam(required = false) String type,
                               @RequestParam(required = false) String etat,
                               @RequestParam(required = false) Integer idTiers,
                               @RequestParam(required = false) Boolean imputables,
                               @RequestParam(required = false) String q,
                               @RequestParam(defaultValue = "0") int page,
                               @RequestParam(defaultValue = "20") int size,
                               HttpSession session) {
        Acces.exiger(session, ROLES_LECTURE);
        return service.lister(type, etat, idTiers, imputables, q, page, size);
    }

    @GetMapping("/{id:\\d+}")
    public AvoirFicheDto fiche(@PathVariable Integer id, HttpSession session) {
        Acces.exiger(session, ROLES_LECTURE);
        return service.fiche(id);
    }

    @PostMapping
    public ResponseEntity<AvoirFicheDto> creer(@RequestBody AvoirRequest req, HttpSession session, HttpServletRequest request) {
        AvoirFicheDto dto = service.creer(req, Acces.connecte(session));
        AuditContext.annoter(request, TYPE_ENTITE, dto.entete().id(), "Avoir " + dto.entete().typeAvoir() + " "
                + dto.entete().reference());
        return ResponseEntity.status(HttpStatus.CREATED).body(dto);
    }

    @PostMapping("/{id:\\d+}/imputer")
    public AvoirFicheDto imputer(@PathVariable Integer id, @RequestBody ImputationRequest req, HttpSession session,
                                 HttpServletRequest request) {
        AvoirFicheDto dto = service.imputer(id, req, Acces.connecte(session));
        AuditContext.annoter(request, TYPE_ENTITE, id, "Imputation avoir " + dto.entete().reference() + " sur facture #"
                + req.idFacture());
        return dto;
    }

    @PostMapping("/{id:\\d+}/annuler")
    public AvoirFicheDto annuler(@PathVariable Integer id, @RequestBody MotifRequest req, HttpSession session,
                                 HttpServletRequest request) {
        AvoirFicheDto dto = service.annuler(id, req.motif(), Acces.connecte(session));
        AuditContext.annoter(request, TYPE_ENTITE, id, "Annulation avoir " + dto.entete().reference());
        return dto;
    }
}
