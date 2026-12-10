package s5.itu.projetgestion.controller.approvisionnement.retour;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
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
    private final ObjectMapper objectMapper;

    public ReclamationController(ReclamationService service, ObjectMapper objectMapper) {
        this.service = service;
        this.objectMapper = objectMapper;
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

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ReclamationDto> creer(@RequestBody ReclamationRequest req, HttpSession session,
                                                HttpServletRequest request) {
        return creer(req, null, session, request);
    }

    /** Multipart : {@code data} (JSON de la réclamation) + {@code fichier} (preuve, facultative). */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ReclamationDto> creerAvecPreuve(@RequestPart("data") String data,
                                                          @RequestPart(value = "fichier", required = false) MultipartFile fichier,
                                                          HttpSession session, HttpServletRequest request) {
        ReclamationRequest req;
        try {
            req = objectMapper.readValue(data, ReclamationRequest.class);
        } catch (JacksonException e) {
            throw new IllegalArgumentException("Données de réclamation JSON invalides : " + e.getMessage());
        }
        return creer(req, fichier, session, request);
    }

    private ResponseEntity<ReclamationDto> creer(ReclamationRequest req, MultipartFile fichier, HttpSession session,
                                                 HttpServletRequest request) {
        ReclamationDto dto = service.creer(req, fichier, Acces.connecte(session));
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
