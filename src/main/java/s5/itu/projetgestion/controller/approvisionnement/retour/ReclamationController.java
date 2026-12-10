package s5.itu.projetgestion.controller.approvisionnement.retour;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import s5.itu.projetgestion.config.Acces;
import s5.itu.projetgestion.config.AuditContext;
import s5.itu.projetgestion.dto.auth.SessionUser;
import s5.itu.projetgestion.service.approvisionnement.retour.ReclamationService;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/** Bloc A3 — réclamations fournisseur (P4). */
@RestController
@RequestMapping("/api/appro/reclamations")
public class ReclamationController {

    private static final String[] ROLES_LECTURE = {
            Acces.ACHETEUR, Acces.RESPONSABLE_APPRO, Acces.MAGASINIER, Acces.CONTROLEUR_QUALITE,
            Acces.FINANCE, Acces.DG, Acces.ADMIN
    };
    private static final String[] ROLES_SAISIE = {
            Acces.ACHETEUR, Acces.RESPONSABLE_APPRO, Acces.MAGASINIER, Acces.CONTROLEUR_QUALITE
    };

    private final ReclamationService service;
    private final ObjectMapper objectMapper;

    public ReclamationController(ReclamationService service, ObjectMapper objectMapper) {
        this.service = service;
        this.objectMapper = objectMapper;
    }

    @GetMapping
    public List<ReclamationService.ReclamationDto> lister(@RequestParam(required = false) String statut,
                                                          @RequestParam(required = false) Integer idTiers,
                                                          @RequestParam(required = false) Integer idReception,
                                                          HttpSession session) {
        Acces.exiger(session, ROLES_LECTURE);
        return service.lister(statut, idTiers, idReception);
    }

    @GetMapping("/{id:\\d+}")
    public ReclamationService.ReclamationDto lire(@PathVariable Integer id, HttpSession session) {
        Acces.exiger(session, ROLES_LECTURE);
        return service.lire(id, null);
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ReclamationService.ReclamationDto> creerJson(@RequestBody ReclamationService.ReclamationRequest req,
                                                                       HttpSession session, HttpServletRequest request) {
        return creer(req, null, session, request);
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ReclamationService.ReclamationDto> creerMultipart(
            @RequestPart("data") String data,
            @RequestPart(value = "fichier", required = false) MultipartFile fichier,
            HttpSession session, HttpServletRequest request) {
        ReclamationService.ReclamationRequest req;
        try {
            req = objectMapper.readValue(data, ReclamationService.ReclamationRequest.class);
        } catch (JacksonException e) {
            throw new IllegalArgumentException("Données de réclamation JSON invalides : " + e.getMessage());
        }
        return creer(req, fichier, session, request);
    }

    @PutMapping("/{id:\\d+}/statut")
    public ReclamationService.ReclamationDto statut(@PathVariable Integer id,
                                                    @RequestBody ReclamationService.StatutRequest req,
                                                    HttpSession session, HttpServletRequest request) {
        SessionUser su = Acces.exiger(session, Acces.ACHETEUR, Acces.RESPONSABLE_APPRO);
        var dto = service.changerStatut(id, req, su);
        AuditContext.annoter(request, ReclamationService.TYPE_RECLAMATION, id,
                "Réclamation " + dto.reference() + " → " + dto.statut());
        return dto;
    }

    private ResponseEntity<ReclamationService.ReclamationDto> creer(ReclamationService.ReclamationRequest req,
                                                                    MultipartFile fichier, HttpSession session,
                                                                    HttpServletRequest request) {
        SessionUser su = Acces.exiger(session, ROLES_SAISIE);
        var dto = service.creer(req, fichier, su);
        AuditContext.annoter(request, ReclamationService.TYPE_RECLAMATION, dto.id(), "Réclamation " + dto.reference());
        return ResponseEntity.status(HttpStatus.CREATED).body(dto);
    }
}
