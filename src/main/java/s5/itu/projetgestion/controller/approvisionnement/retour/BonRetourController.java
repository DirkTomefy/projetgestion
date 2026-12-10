package s5.itu.projetgestion.controller.approvisionnement.retour;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import s5.itu.projetgestion.config.Acces;
import s5.itu.projetgestion.config.AuditContext;
import s5.itu.projetgestion.service.approvisionnement.retour.BonRetourService;
import s5.itu.projetgestion.service.approvisionnement.retour.BonRetourService.*;

/** Bloc A3 — bons de retour fournisseur (P4) ; la suite AVOIR crée l'avoir via C7. */
@RestController
@RequestMapping("/api/appro/retours")
public class BonRetourController {

    private static final String[] ROLES_LECTURE = {
            Acces.ACHETEUR, Acces.RESPONSABLE_APPRO, Acces.MAGASINIER, Acces.CONTROLEUR_QUALITE,
            Acces.FINANCE, Acces.DG, Acces.ADMIN
    };
    private static final String TYPE_ENTITE = "BON_RETOUR";

    private final BonRetourService service;

    public BonRetourController(BonRetourService service) {
        this.service = service;
    }

    @GetMapping
    public PageBonRetourDto lister(@RequestParam(required = false) String etat,
                                   @RequestParam(required = false) String suite,
                                   @RequestParam(required = false) Integer idReception,
                                   @RequestParam(required = false) Integer idReclamation,
                                   @RequestParam(required = false) String q,
                                   @RequestParam(defaultValue = "0") int page,
                                   @RequestParam(defaultValue = "20") int size, HttpSession session) {
        Acces.exiger(session, ROLES_LECTURE);
        return service.lister(etat, suite, idReception, idReclamation, q, page, size);
    }

    @GetMapping("/{id:\\d+}")
    public BonRetourFicheDto fiche(@PathVariable Integer id, HttpSession session) {
        Acces.exiger(session, ROLES_LECTURE);
        return service.fiche(id);
    }

    @PostMapping
    public ResponseEntity<BonRetourFicheDto> creer(@RequestBody BonRetourRequest req, HttpSession session,
                                                   HttpServletRequest request) {
        BonRetourFicheDto dto = service.creer(req, Acces.connecte(session));
        AuditContext.annoter(request, TYPE_ENTITE, dto.entete().id(), "Bon de retour " + dto.entete().reference());
        return ResponseEntity.status(HttpStatus.CREATED).body(dto);
    }

    @DeleteMapping("/{id:\\d+}")
    public ResponseEntity<Void> supprimer(@PathVariable Integer id, HttpSession session, HttpServletRequest request) {
        service.supprimerBrouillon(id, Acces.connecte(session));
        AuditContext.annoter(request, TYPE_ENTITE, id, "Suppression brouillon de retour");
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id:\\d+}/valider")
    public BonRetourFicheDto valider(@PathVariable Integer id, @RequestParam(required = false) Integer version,
                                     HttpSession session, HttpServletRequest request) {
        BonRetourFicheDto dto = service.valider(id, version, Acces.connecte(session));
        AuditContext.annoter(request, TYPE_ENTITE, id, "Validation retour " + dto.entete().reference()
                + (dto.entete().referenceAvoir() == null ? "" : " → avoir " + dto.entete().referenceAvoir()));
        return dto;
    }

    @PostMapping("/{id:\\d+}/remplacement")
    public BonRetourFicheDto remplacement(@PathVariable Integer id, @RequestBody Map<String, Integer> body,
                                          HttpSession session, HttpServletRequest request) {
        BonRetourFicheDto dto = service.marquerRemplace(id, body.get("idReception"), Acces.connecte(session));
        AuditContext.annoter(request, TYPE_ENTITE, id, "Retour " + dto.entete().reference() + " remplacé");
        return dto;
    }
}
