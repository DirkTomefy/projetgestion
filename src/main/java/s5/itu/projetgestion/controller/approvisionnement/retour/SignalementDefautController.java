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
import s5.itu.projetgestion.service.approvisionnement.retour.SignalementDefautService;
import s5.itu.projetgestion.service.approvisionnement.retour.SignalementDefautService.*;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/** Défauts découverts par le demandeur après avoir été servi : signalement (demandeur) puis traitement (Appro). */
@RestController
@RequestMapping("/api/appro")
public class SignalementDefautController {

    private final SignalementDefautService service;
    private final ObjectMapper objectMapper;

    public SignalementDefautController(SignalementDefautService service, ObjectMapper objectMapper) {
        this.service = service;
        this.objectMapper = objectMapper;
    }

    // ------------------------------------------------------------------ Côté demandeur (sur sa DA)

    @GetMapping("/demandes/{idDa:\\d+}/signalements")
    public List<SignalementDto> parDemande(@PathVariable Integer idDa, HttpSession session) {
        return service.parDemande(idDa, Acces.connecte(session));
    }

    @PostMapping(value = "/demandes/{idDa:\\d+}/lignes/{idLigne:\\d+}/signalements", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<SignalementDto> signaler(@PathVariable Integer idDa, @PathVariable Integer idLigne,
                                                   @RequestBody SignalementRequest req, HttpSession session,
                                                   HttpServletRequest request) {
        return signaler(idDa, idLigne, req, null, session, request);
    }

    /** Multipart : {@code data} (JSON du signalement) + {@code fichier} (photo du défaut, facultative). */
    @PostMapping(value = "/demandes/{idDa:\\d+}/lignes/{idLigne:\\d+}/signalements", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<SignalementDto> signalerAvecPreuve(@PathVariable Integer idDa, @PathVariable Integer idLigne,
                                                             @RequestPart("data") String data,
                                                             @RequestPart(value = "fichier", required = false) MultipartFile fichier,
                                                             HttpSession session, HttpServletRequest request) {
        SignalementRequest req;
        try {
            req = objectMapper.readValue(data, SignalementRequest.class);
        } catch (JacksonException e) {
            throw new IllegalArgumentException("Données du signalement JSON invalides : " + e.getMessage());
        }
        return signaler(idDa, idLigne, req, fichier, session, request);
    }

    private ResponseEntity<SignalementDto> signaler(Integer idDa, Integer idLigne, SignalementRequest req, MultipartFile fichier,
                                                    HttpSession session, HttpServletRequest request) {
        SignalementDto dto = service.signaler(idDa, idLigne, req, fichier, Acces.connecte(session));
        AuditContext.annoter(request, SignalementDefautService.TYPE_ENTITE, dto.id(),
                "Défaut " + dto.reference() + " signalé sur " + dto.referenceDa());
        return ResponseEntity.status(HttpStatus.CREATED).body(dto);
    }

    // ------------------------------------------------------------------ Côté service Appro

    @GetMapping("/signalements")
    public PageSignalementDto lister(@RequestParam(required = false) String statut,
                                     @RequestParam(required = false) String q,
                                     @RequestParam(defaultValue = "0") int page,
                                     @RequestParam(defaultValue = "20") int size, HttpSession session) {
        Acces.exiger(session, SignalementDefautService.ROLES_LECTURE);
        return service.lister(statut, q, page, size);
    }

    @GetMapping("/signalements/{id:\\d+}/origines")
    public List<OrigineCandidateDto> origines(@PathVariable Integer id, HttpSession session) {
        Acces.exiger(session, SignalementDefautService.ROLES_TRAITEMENT);
        return service.originesPossibles(id);
    }

    @PostMapping("/signalements/{id:\\d+}/reintegrer")
    public SignalementDto reintegrer(@PathVariable Integer id, @RequestBody(required = false) ReintegrationRequest req,
                                     HttpSession session, HttpServletRequest request) {
        SignalementDto dto = service.reintegrer(id, req, Acces.connecte(session));
        AuditContext.annoter(request, SignalementDefautService.TYPE_ENTITE, id, "Défaut " + dto.reference() + " réintégré en quarantaine");
        return dto;
    }

    @PostMapping("/signalements/{id:\\d+}/classer")
    public SignalementDto classer(@PathVariable Integer id, @RequestBody ClassementRequest req,
                                  HttpSession session, HttpServletRequest request) {
        SignalementDto dto = service.classer(id, req, Acces.connecte(session));
        AuditContext.annoter(request, SignalementDefautService.TYPE_ENTITE, id, "Défaut " + dto.reference() + " classé sans suite");
        return dto;
    }
}
