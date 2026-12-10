package s5.itu.projetgestion.controller.approvisionnement.retour;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import s5.itu.projetgestion.config.Acces;
import s5.itu.projetgestion.config.AuditContext;
import s5.itu.projetgestion.service.approvisionnement.retour.ReclamationService;
import s5.itu.projetgestion.service.approvisionnement.retour.ReclamationService.*;

/** Bloc A3 — réclamations fournisseur (P4). */
@RestController
@RequestMapping("/api/appro/reclamations")
public class ReclamationController {

    private static final String[] ROLES_LECTURE = {
            Acces.ACHETEUR, Acces.RESPONSABLE_APPRO, Acces.MAGASINIER, Acces.CONTROLEUR_QUALITE,
            Acces.FINANCE, Acces.DG, Acces.ADMIN
    };
    private static final String TYPE_ENTITE = "RECLAMATION_FOURNISSEUR";

    private final ReclamationService service;

    public ReclamationController(ReclamationService service) {
        this.service = service;
    }

    @GetMapping
    public PageReclamationDto lister(@RequestParam(required = false) String statut,
                                     @RequestParam(required = false) String type,
                                     @RequestParam(required = false) Integer idTiers,
                                     @RequestParam(required = false) Integer idReception,
                                     @RequestParam(required = false) String q,
                                     @RequestParam(defaultValue = "0") int page,
                                     @RequestParam(defaultValue = "20") int size, HttpSession session) {
        Acces.exiger(session, ROLES_LECTURE);
        return service.lister(statut, type, idTiers, idReception, q, page, size);
    }

    @GetMapping("/{id:\\d+}")
    public ReclamationDto lire(@PathVariable Integer id, HttpSession session) {
        Acces.exiger(session, ROLES_LECTURE);
        return service.lire(id);
    }

    @PostMapping
    public ResponseEntity<ReclamationDto> creer(@RequestBody ReclamationRequest req, HttpSession session,
                                                HttpServletRequest request) {
        ReclamationDto dto = service.creer(req, Acces.connecte(session));
        AuditContext.annoter(request, TYPE_ENTITE, dto.id(), "Réclamation " + dto.reference() + " (" + dto.type() + ")");
        return ResponseEntity.status(HttpStatus.CREATED).body(dto);
    }

    @PostMapping("/{id:\\d+}/statut")
    public ReclamationDto changerStatut(@PathVariable Integer id, @RequestBody Map<String, String> body,
                                        HttpSession session, HttpServletRequest request) {
        ReclamationDto dto = service.changerStatut(id, body.get("statut"), body.get("commentaire"), Acces.connecte(session));
        AuditContext.annoter(request, TYPE_ENTITE, id, "Réclamation " + dto.reference() + " → " + dto.statut());
        return dto;
    }
}
