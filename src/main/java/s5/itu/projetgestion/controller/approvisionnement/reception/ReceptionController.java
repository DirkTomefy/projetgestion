package s5.itu.projetgestion.controller.approvisionnement.reception;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import s5.itu.projetgestion.config.Acces;
import s5.itu.projetgestion.config.AuditContext;
import s5.itu.projetgestion.dto.auth.SessionUser;
import s5.itu.projetgestion.service.approvisionnement.reception.ReceptionLectureService;
import s5.itu.projetgestion.service.approvisionnement.reception.ReceptionService;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/** Bloc A3 — réceptions fournisseur (P4) : saisie, contrôle qualité, validation (stock), requalification. */
@RestController
@RequestMapping("/api/appro/receptions")
public class ReceptionController {

    private static final String[] ROLES_LECTURE = {
            Acces.ACHETEUR, Acces.RESPONSABLE_APPRO, Acces.MAGASINIER, Acces.CONTROLEUR_QUALITE,
            Acces.FINANCE, Acces.DG, Acces.ADMIN
    };
    private static final String[] ROLES_SAISIE = {Acces.MAGASINIER, Acces.RESPONSABLE_APPRO};
    private static final String[] ROLES_TERRAIN = {Acces.MAGASINIER, Acces.RESPONSABLE_APPRO, Acces.CONTROLEUR_QUALITE};

    private final ReceptionService service;
    private final ReceptionLectureService lecture;
    private final ObjectMapper objectMapper;

    public ReceptionController(ReceptionService service, ReceptionLectureService lecture, ObjectMapper objectMapper) {
        this.service = service;
        this.lecture = lecture;
        this.objectMapper = objectMapper;
    }

    @GetMapping
    public ReceptionLectureService.PageDto lister(@RequestParam(required = false) String etat,
                                                  @RequestParam(required = false) Integer idBc,
                                                  @RequestParam(required = false) String q,
                                                  @RequestParam(defaultValue = "0") int page,
                                                  @RequestParam(defaultValue = "20") int size,
                                                  HttpSession session) {
        Acces.exiger(session, ROLES_LECTURE);
        return lecture.lister(etat, idBc, q, page, size);
    }

    @GetMapping("/{id:\\d+}")
    public ReceptionLectureService.ReceptionFicheDto fiche(@PathVariable Integer id, HttpSession session) {
        SessionUser su = Acces.exiger(session, ROLES_LECTURE);
        return lecture.fiche(id, su);
    }

    /** Lignes du BC avec leur reliquat, pour préremplir le formulaire de réception. */
    @GetMapping("/bc/{idBc:\\d+}/preparation")
    public ReceptionLectureService.PreparationDto preparation(@PathVariable Integer idBc, HttpSession session) {
        Acces.exiger(session, ROLES_LECTURE);
        return lecture.preparation(idBc);
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ReceptionService.ResultatDto> creerJson(@RequestBody ReceptionService.ReceptionRequest req,
                                                                  HttpSession session, HttpServletRequest request) {
        return creer(req, null, session, request);
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ReceptionService.ResultatDto> creerMultipart(
            @RequestPart("data") String data,
            @RequestPart(value = "fichier", required = false) MultipartFile fichier,
            HttpSession session, HttpServletRequest request) {
        return creer(lire(data), fichier, session, request);
    }

    @PutMapping(value = "/{id:\\d+}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ReceptionService.ResultatDto modifierJson(@PathVariable Integer id,
                                                     @RequestBody ReceptionService.ReceptionRequest req,
                                                     HttpSession session, HttpServletRequest request) {
        return modifier(id, req, null, session, request);
    }

    @PutMapping(value = "/{id:\\d+}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ReceptionService.ResultatDto modifierMultipart(@PathVariable Integer id,
                                                          @RequestPart(value = "data", required = false) String data,
                                                          @RequestPart(value = "fichier", required = false) MultipartFile fichier,
                                                          HttpSession session, HttpServletRequest request) {
        return modifier(id, data == null ? null : lire(data), fichier, session, request);
    }

    @PostMapping("/{id:\\d+}/soumettre-controle")
    public ReceptionService.ResultatDto soumettreControle(@PathVariable Integer id, HttpSession session,
                                                          HttpServletRequest request) {
        SessionUser su = Acces.exiger(session, ROLES_SAISIE);
        var dto = service.soumettreControle(id, su);
        AuditContext.annoter(request, ReceptionService.TYPE_RECEPTION, id, "Soumission CQ " + dto.reference());
        return dto;
    }

    /** {@code version} : version lue par le client (double clic / concurrence → 409). */
    @PostMapping("/{id:\\d+}/valider")
    public ReceptionService.ResultatDto valider(@PathVariable Integer id,
                                                @RequestBody(required = false) ReceptionService.ValidationRequest req,
                                                HttpSession session, HttpServletRequest request) {
        SessionUser su = Acces.exiger(session, ROLES_TERRAIN);
        var dto = service.valider(id, req == null ? null : req.version(), su);
        AuditContext.annoter(request, ReceptionService.TYPE_RECEPTION, id, "Validation réception " + dto.reference());
        return dto;
    }

    @PostMapping("/{id:\\d+}/annuler")
    public ReceptionService.ResultatDto annuler(@PathVariable Integer id,
                                                @RequestBody(required = false) ReceptionService.AnnulationRequest req,
                                                HttpSession session, HttpServletRequest request) {
        SessionUser su = Acces.exiger(session, ROLES_SAISIE);
        var dto = service.annuler(id, req == null ? null : req.motif(), su);
        AuditContext.annoter(request, ReceptionService.TYPE_RECEPTION, id, "Annulation réception " + dto.reference());
        return dto;
    }

    /** RG-REC-08 : requalification QUARANTAINE → DISPONIBLE d'une partie des quantités refusées. */
    @PostMapping("/lignes/{idLigne:\\d+}/requalifier")
    public ReceptionService.ResultatDto requalifier(@PathVariable Integer idLigne,
                                                    @RequestBody ReceptionService.RequalificationRequest req,
                                                    HttpSession session, HttpServletRequest request) {
        SessionUser su = Acces.exiger(session, Acces.CONTROLEUR_QUALITE, Acces.RESPONSABLE_APPRO);
        var dto = service.requalifier(idLigne, req, su);
        AuditContext.annoter(request, ReceptionService.TYPE_RECEPTION, dto.id(),
                "Requalification ligne #" + idLigne + " (" + dto.reference() + ")");
        return dto;
    }

    // ------------------------------------------------------------------

    private ResponseEntity<ReceptionService.ResultatDto> creer(ReceptionService.ReceptionRequest req, MultipartFile fichier,
                                                               HttpSession session, HttpServletRequest request) {
        SessionUser su = Acces.exiger(session, ROLES_SAISIE);
        var dto = service.creer(req, fichier, su);
        AuditContext.annoter(request, ReceptionService.TYPE_RECEPTION, dto.id(), "Saisie réception " + dto.reference());
        return ResponseEntity.status(HttpStatus.CREATED).body(dto);
    }

    private ReceptionService.ResultatDto modifier(Integer id, ReceptionService.ReceptionRequest req, MultipartFile fichier,
                                                  HttpSession session, HttpServletRequest request) {
        SessionUser su = Acces.exiger(session, ROLES_TERRAIN);
        var dto = service.modifier(id, req, fichier, su);
        AuditContext.annoter(request, ReceptionService.TYPE_RECEPTION, id, "Modification réception " + dto.reference());
        return dto;
    }

    private ReceptionService.ReceptionRequest lire(String json) {
        try {
            return objectMapper.readValue(json, ReceptionService.ReceptionRequest.class);
        } catch (JacksonException e) {
            throw new IllegalArgumentException("Données de réception JSON invalides : " + e.getMessage());
        }
    }
}
