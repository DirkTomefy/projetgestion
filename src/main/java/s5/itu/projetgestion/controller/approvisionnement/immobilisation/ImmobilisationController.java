package s5.itu.projetgestion.controller.approvisionnement.immobilisation;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.time.LocalDate;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;
import s5.itu.projetgestion.config.Acces;
import s5.itu.projetgestion.config.AuditContext;
import s5.itu.projetgestion.dto.auth.SessionUser;
import s5.itu.projetgestion.service.approvisionnement.immobilisation.ImmobilisationService;
import s5.itu.projetgestion.service.approvisionnement.immobilisation.ImmobilisationService.*;

/** Immobilisations (bonus) : fiches issues des réceptions, durée de vie, amortissement linéaire, VNC. */
@RestController
@RequestMapping("/api/appro/immobilisations")
public class ImmobilisationController {

    private static final String[] ROLES_LECTURE = {
            Acces.ADMIN, Acces.DG, Acces.FINANCE, Acces.RESPONSABLE_APPRO, Acces.ACHETEUR,
            Acces.MAGASINIER, Acces.CONTROLEUR_QUALITE};
    /** Mise en service, réforme, cession : décisions patrimoniales. */
    private static final String[] ROLES_DECISION = {Acces.ADMIN, Acces.DG, Acces.RESPONSABLE_APPRO};
    private static final String[] ROLES_AFFECTATION = {
            Acces.ADMIN, Acces.DG, Acces.RESPONSABLE_APPRO, Acces.MAGASINIER};

    private final ImmobilisationService service;

    public ImmobilisationController(ImmobilisationService service) {
        this.service = service;
    }

    @GetMapping
    public List<ImmobilisationDto> lister(@RequestParam(required = false) String statut,
                                          @RequestParam(required = false) Integer idUniteOrga,
                                          @RequestParam(required = false) Integer idArticle,
                                          @RequestParam(required = false) String q, HttpSession session) {
        Acces.exiger(session, ROLES_LECTURE);
        return service.lister(statut, idUniteOrga, idArticle, q);
    }

    @GetMapping("/synthese")
    public SyntheseDto synthese(HttpSession session) {
        Acces.exiger(session, ROLES_LECTURE);
        return service.synthese();
    }

    @GetMapping("/{id}")
    public FicheDto fiche(@PathVariable Integer id, HttpSession session) {
        Acces.exiger(session, ROLES_LECTURE);
        return service.fiche(id);
    }

    @GetMapping("/{id}/plan")
    public List<AmortissementLigneDto> plan(@PathVariable Integer id, HttpSession session) {
        Acces.exiger(session, ROLES_LECTURE);
        return service.plan(id);
    }

    @GetMapping("/{id}/vnc")
    public VncDto vnc(@PathVariable Integer id,
                      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                      HttpSession session) {
        Acces.exiger(session, ROLES_LECTURE);
        return service.vnc(id, date);
    }

    @PostMapping("/{id}/mise-en-service")
    public FicheDto miseEnService(@PathVariable Integer id, @RequestBody MiseEnServiceRequest body,
                                  HttpSession session, HttpServletRequest request) {
        SessionUser su = Acces.exiger(session, ROLES_DECISION);
        FicheDto f = service.mettreEnService(id, body, su);
        AuditContext.annoter(request, "Immobilisation", id, "Mise en service " + f.immobilisation().reference()
                + " — durée " + f.immobilisation().dureeMois() + " mois");
        return f;
    }

    @PostMapping("/{id}/affecter")
    public FicheDto affecter(@PathVariable Integer id, @RequestBody AffectationRequest body,
                             HttpSession session, HttpServletRequest request) {
        SessionUser su = Acces.exiger(session, ROLES_AFFECTATION);
        FicheDto f = service.affecter(id, body, su);
        AuditContext.annoter(request, "Immobilisation", id, "Affectation " + f.immobilisation().reference());
        return f;
    }

    @PostMapping("/{id}/statut")
    public FicheDto statut(@PathVariable Integer id, @RequestBody StatutRequest body,
                           HttpSession session, HttpServletRequest request) {
        Acces.exiger(session, ROLES_AFFECTATION);
        FicheDto f = service.changerStatut(id, body);
        AuditContext.annoter(request, "Immobilisation", id, "Statut " + f.immobilisation().reference() + " → " + body.statut());
        return f;
    }

    @PostMapping("/{id}/reformer")
    public FicheDto reformer(@PathVariable Integer id, @RequestBody SortieRequest body,
                             HttpSession session, HttpServletRequest request) {
        Acces.exiger(session, ROLES_DECISION);
        FicheDto f = service.reformer(id, body);
        AuditContext.annoter(request, "Immobilisation", id, "Réforme " + f.immobilisation().reference());
        return f;
    }

    @PostMapping("/{id}/ceder")
    public FicheDto ceder(@PathVariable Integer id, @RequestBody SortieRequest body,
                          HttpSession session, HttpServletRequest request) {
        Acces.exiger(session, ROLES_DECISION);
        FicheDto f = service.ceder(id, body);
        AuditContext.annoter(request, "Immobilisation", id, "Cession " + f.immobilisation().reference());
        return f;
    }
}
