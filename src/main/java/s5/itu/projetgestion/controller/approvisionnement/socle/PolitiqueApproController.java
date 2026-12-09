package s5.itu.projetgestion.controller.approvisionnement.socle;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.*;
import s5.itu.projetgestion.config.Acces;
import s5.itu.projetgestion.err.AccesRefuseException;
import s5.itu.projetgestion.service.approvisionnement.socle.PolitiqueApproServiceImpl;
import s5.itu.projetgestion.config.AuditContext;
import s5.itu.projetgestion.dto.auth.SessionUser;
import s5.itu.projetgestion.service.approvisionnement.port.PolitiqueApproService;

@RestController
@RequestMapping("/api/appro/politique")
public class PolitiqueApproController {

    private final PolitiqueApproService service;

    public PolitiqueApproController(PolitiqueApproService service) {
        this.service = service;
    }

    @GetMapping
    public List<PolitiqueApproService.ParametrePolitiqueDto> lister(HttpSession session) {
        Acces.exiger(session, Acces.ADMIN, Acces.DG, Acces.FINANCE, Acces.RESPONSABLE_APPRO, Acces.ACHETEUR);
        return service.lister();
    }

    @PutMapping("/{cle}")
    public PolitiqueApproService.ParametrePolitiqueDto modifier(@PathVariable String cle,
                                                                @RequestBody Map<String, String> body,
                                                                HttpSession session,
                                                                HttpServletRequest request) {
        SessionUser su = Acces.exiger(session, Acces.ADMIN, Acces.DG, Acces.FINANCE);
        if (PolitiqueApproServiceImpl.CLES_RESERVEES_DG.contains(cle) && !Acces.aRole(su, Acces.DG)) {
            throw new AccesRefuseException("Seul le DG peut modifier « " + cle + " » : ce paramètre encadre son propre arbitrage (RG-REF-A08).");
        }
        String valeur = body == null ? null : body.get("valeur");
        var dto = service.modifier(cle, valeur, su.getId());
        AuditContext.annoter(request, "POLITIQUE_APPRO", dto.id(), "Modification politique " + cle);
        return dto;
    }
}
