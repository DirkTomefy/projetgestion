package s5.itu.projetgestion.controller.approvisionnement.commande;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import s5.itu.projetgestion.config.Acces;
import s5.itu.projetgestion.config.AuditContext;
import s5.itu.projetgestion.service.approvisionnement.commande.AvenantService;
import s5.itu.projetgestion.service.approvisionnement.commande.AvenantService.AvenantDto;
import s5.itu.projetgestion.service.approvisionnement.commande.AvenantService.AvenantRequest;

/** Bloc A3 — avenants de BC (P4) : mineurs (Responsable Appro, repli DG) et critiques (Finance puis DG). */
@RestController
@RequestMapping("/api/appro")
public class AvenantController {

    private static final String[] ROLES_LECTURE = {
            Acces.ACHETEUR, Acces.RESPONSABLE_APPRO, Acces.MAGASINIER, Acces.CONTROLEUR_QUALITE,
            Acces.FINANCE, Acces.DG, Acces.ADMIN
    };
    private static final String TYPE_ENTITE = "AVENANT_BC";

    private final AvenantService service;

    public AvenantController(AvenantService service) {
        this.service = service;
    }

    public record DecisionRequest(Boolean approuve, String commentaire) {}

    @GetMapping("/commandes/{idBc:\\d+}/avenants")
    public List<AvenantDto> lister(@PathVariable Integer idBc, HttpSession session) {
        Acces.exiger(session, ROLES_LECTURE);
        return service.lister(idBc);
    }

    @PostMapping("/commandes/{idBc:\\d+}/avenants")
    public ResponseEntity<AvenantDto> creer(@PathVariable Integer idBc, @RequestBody AvenantRequest req,
                                            HttpSession session, HttpServletRequest request) {
        AvenantDto dto = service.creer(idBc, req, Acces.connecte(session));
        AuditContext.annoter(request, TYPE_ENTITE, dto.id(), "Avenant v" + dto.numeroVersion() + " du BC "
                + dto.referenceBc() + (dto.critique() ? " (critique)" : " (mineur)"));
        return ResponseEntity.status(HttpStatus.CREATED).body(dto);
    }

    @GetMapping("/avenants/{id:\\d+}")
    public AvenantDto lire(@PathVariable Integer id, HttpSession session) {
        Acces.exiger(session, ROLES_LECTURE);
        return service.lire(id);
    }

    @PostMapping("/avenants/{id:\\d+}/valider")
    public AvenantDto validerMineur(@PathVariable Integer id, @RequestBody DecisionRequest d,
                                    HttpSession session, HttpServletRequest request) {
        AvenantDto dto = service.validerMineur(id, Boolean.TRUE.equals(d.approuve()), d.commentaire(), Acces.connecte(session));
        AuditContext.annoter(request, TYPE_ENTITE, id, "Avenant mineur v" + dto.numeroVersion() + " → " + dto.etat());
        return dto;
    }

    @PostMapping("/avenants/{id:\\d+}/avis-finance")
    public AvenantDto avisFinance(@PathVariable Integer id, @RequestBody DecisionRequest d,
                                  HttpSession session, HttpServletRequest request) {
        AvenantDto dto = service.avisFinance(id, Boolean.TRUE.equals(d.approuve()), d.commentaire(), Acces.connecte(session));
        AuditContext.annoter(request, TYPE_ENTITE, id, "Avis Finance avenant v" + dto.numeroVersion() + " → " + dto.etat());
        return dto;
    }

    @PostMapping("/avenants/{id:\\d+}/decision-dg")
    public AvenantDto decisionDg(@PathVariable Integer id, @RequestBody DecisionRequest d,
                                 HttpSession session, HttpServletRequest request) {
        AvenantDto dto = service.decisionDg(id, Boolean.TRUE.equals(d.approuve()), d.commentaire(), Acces.connecte(session));
        AuditContext.annoter(request, TYPE_ENTITE, id, "Décision DG avenant v" + dto.numeroVersion() + " → " + dto.etat());
        return dto;
    }
}
