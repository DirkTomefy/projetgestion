package s5.itu.projetgestion.controller.approvisionnement.reception;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import s5.itu.projetgestion.config.Acces;
import s5.itu.projetgestion.config.AuditContext;
import s5.itu.projetgestion.service.approvisionnement.reception.ReceptionService;
import s5.itu.projetgestion.service.approvisionnement.reception.ReceptionService.*;

/** Bloc A3 — réceptions fournisseur (P4). Les droits fins sont contrôlés dans le service. */
@RestController
@RequestMapping("/api/appro/receptions")
public class ReceptionController {

    static final String[] ROLES_LECTURE = {
            Acces.ACHETEUR, Acces.RESPONSABLE_APPRO, Acces.MAGASINIER, Acces.CONTROLEUR_QUALITE,
            Acces.DG, Acces.ADMIN
    };
    private static final String TYPE_ENTITE = "RECEPTION";

    private final ReceptionService service;

    public ReceptionController(ReceptionService service) {
        this.service = service;
    }

    @GetMapping
    public PageReceptionDto lister(@RequestParam(required = false) String etat,
                                   @RequestParam(required = false) Integer idBc,
                                   @RequestParam(required = false) String q,
                                   @RequestParam(defaultValue = "0") int page,
                                   @RequestParam(defaultValue = "20") int size, HttpSession session) {
        Acces.exiger(session, ROLES_LECTURE);
        return service.lister(etat, idBc, q, page, size);
    }

    @GetMapping("/{id:\\d+}")
    public ReceptionFicheDto fiche(@PathVariable Integer id, HttpSession session) {
        var su = Acces.connecte(session);
        // Hors service Appro : le demandeur lit le service fait de ses propres demandes
        return Acces.aRole(su, ROLES_LECTURE) ? service.fiche(id, su) : service.ficheDemandeur(id, su);
    }

    /** Services de mes demandes à constater (« service fait » attesté par le demandeur). */
    @GetMapping("/services-a-attester")
    public java.util.List<ServiceAAttesterDto> servicesAAttester(@RequestParam(required = false) Integer idDa,
                                                                 HttpSession session) {
        return service.servicesAAttester(idDa, Acces.connecte(session));
    }

    /** Lignes du BC avec leur reliquat, pour préremplir le formulaire de réception. */
    @GetMapping("/bc/{idBc:\\d+}/preparation")
    public PreparationDto preparation(@PathVariable Integer idBc, HttpSession session) {
        var su = Acces.connecte(session);
        return Acces.aRole(su, ROLES_LECTURE) ? service.preparation(idBc) : service.preparationDemandeur(idBc, su);
    }

    @PostMapping
    public ResponseEntity<ReceptionFicheDto> creer(@RequestBody ReceptionRequest req, HttpSession session,
                                                   HttpServletRequest request) {
        ReceptionFicheDto dto = service.creer(req, Acces.connecte(session));
        AuditContext.annoter(request, TYPE_ENTITE, dto.entete().id(), "Saisie réception " + dto.entete().reference());
        return ResponseEntity.status(HttpStatus.CREATED).body(dto);
    }

    /** BROUILLON : magasinier ; CONTROLE_QUALITE : contrôleur qualité (autre que le magasinier). */
    @PutMapping("/{id:\\d+}")
    public ReceptionFicheDto modifier(@PathVariable Integer id, @RequestParam(required = false) Integer version,
                                      @RequestBody ReceptionRequest req, HttpSession session, HttpServletRequest request) {
        ReceptionFicheDto dto = service.modifier(id, version, req, Acces.connecte(session));
        AuditContext.annoter(request, TYPE_ENTITE, id, "Modification réception " + dto.entete().reference());
        return dto;
    }

    /** RG-REC-08 : requalification QUARANTAINE → DISPONIBLE d'une partie des quantités refusées d'une ligne. */
    @PostMapping("/lignes/{idLigne:\\d+}/requalifier")
    public ReceptionFicheDto requalifier(@PathVariable Integer idLigne, @RequestBody RequalificationRequest req,
                                         HttpSession session, HttpServletRequest request) {
        ReceptionFicheDto dto = service.requalifier(idLigne, req, Acces.connecte(session));
        AuditContext.annoter(request, TYPE_ENTITE, dto.entete().id(),
                "Requalification ligne #" + idLigne + " (" + dto.entete().reference() + ")");
        return dto;
    }

    @PostMapping("/{id:\\d+}/controle-qualite")
    public ReceptionFicheDto envoyerAuControle(@PathVariable Integer id, @RequestParam(required = false) Integer version,
                                               HttpSession session, HttpServletRequest request) {
        ReceptionFicheDto dto = service.envoyerAuControle(id, version, Acces.connecte(session));
        AuditContext.annoter(request, TYPE_ENTITE, id, "Transmission au contrôle qualité " + dto.entete().reference());
        return dto;
    }

    @PostMapping("/{id:\\d+}/valider")
    public ReceptionFicheDto valider(@PathVariable Integer id, @RequestParam(required = false) Integer version,
                                     HttpSession session, HttpServletRequest request) {
        ReceptionFicheDto dto = service.valider(id, version, Acces.connecte(session));
        AuditContext.annoter(request, TYPE_ENTITE, id, "Validation réception " + dto.entete().reference());
        return dto;
    }

    @PostMapping("/{id:\\d+}/annuler")
    public ReceptionFicheDto annuler(@PathVariable Integer id, @RequestParam(required = false) Integer version,
                                     @RequestBody(required = false) Map<String, String> body,
                                     HttpSession session, HttpServletRequest request) {
        ReceptionFicheDto dto = service.annuler(id, version, body == null ? null : body.get("motif"), Acces.connecte(session));
        AuditContext.annoter(request, TYPE_ENTITE, id, "Annulation réception " + dto.entete().reference());
        return dto;
    }
}
