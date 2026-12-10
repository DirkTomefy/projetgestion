package s5.itu.projetgestion.controller.approvisionnement.paiement;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.time.LocalDate;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import s5.itu.projetgestion.config.Acces;
import s5.itu.projetgestion.config.AuditContext;
import s5.itu.projetgestion.dto.auth.SessionUser;
import s5.itu.projetgestion.service.approvisionnement.paiement.PaiementService;
import s5.itu.projetgestion.service.approvisionnement.paiement.PaiementService.*;

/** Bloc A4 — paiements fournisseurs (P3, Sprint 3). Saisie réservée au rôle Finance (RG-DRT-A01). */
@RestController
@RequestMapping("/api/appro/paiements")
public class PaiementController {

    private static final String TYPE_ENTITE = "PAIEMENT_FOURNISSEUR";
    private static final String[] ROLES_LECTURE = {Acces.FINANCE, Acces.DG};

    private final PaiementService service;

    public PaiementController(PaiementService service) {
        this.service = service;
    }

    @GetMapping
    public PagePaiementDto lister(@RequestParam(required = false) Integer idTiers,
                                  @RequestParam(required = false) String mode,
                                  @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate du,
                                  @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate au,
                                  @RequestParam(required = false) String q,
                                  @RequestParam(defaultValue = "0") int page,
                                  @RequestParam(defaultValue = "20") int size,
                                  HttpSession session) {
        Acces.exiger(session, ROLES_LECTURE);
        return service.lister(idTiers, mode, du, au, q, page, size);
    }

    @GetMapping("/{id:\\d+}")
    public PaiementFicheDto fiche(@PathVariable Integer id, HttpSession session) {
        Acces.exiger(session, ROLES_LECTURE);
        return service.fiche(id);
    }

    @GetMapping("/fournisseurs")
    public List<FournisseurPayableDto> fournisseursPayables(HttpSession session) {
        SessionUser su = Acces.exiger(session, Acces.FINANCE);
        return service.fournisseursPayables(su);
    }

    @GetMapping("/factures-payables")
    public List<FacturePayableVue> facturesPayables(@RequestParam Integer idTiers, HttpSession session) {
        SessionUser su = Acces.exiger(session, Acces.FINANCE);
        return service.facturesPayables(idTiers, su);
    }

    @PostMapping
    public ResponseEntity<PaiementFicheDto> enregistrer(@RequestBody PaiementRequest req, HttpSession session,
                                                        HttpServletRequest request) {
        SessionUser su = Acces.exiger(session, Acces.FINANCE);
        PaiementFicheDto dto = service.enregistrer(req, su);
        AuditContext.annoter(request, TYPE_ENTITE, dto.entete().id(),
                "Paiement " + dto.entete().reference() + " (" + dto.entete().montant() + " Ar, "
                        + dto.affectations().size() + " facture(s))");
        return ResponseEntity.status(HttpStatus.CREATED).body(dto);
    }
}
