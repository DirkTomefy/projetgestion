package s5.itu.projetgestion.controller.approvisionnement.consultation;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import s5.itu.projetgestion.config.Acces;
import s5.itu.projetgestion.err.AccesRefuseException;
import s5.itu.projetgestion.config.AuditContext;
import s5.itu.projetgestion.dto.auth.SessionUser;
import s5.itu.projetgestion.service.approvisionnement.consultation.ArbitrageConsultationService;
import s5.itu.projetgestion.service.approvisionnement.consultation.ConsultationService;

@RestController
@RequestMapping("/api/appro/consultations")
public class ConsultationController {

    private final ConsultationService service;
    private final ArbitrageConsultationService arbitrage;
    private final ObjectMapper objectMapper;

    public ConsultationController(ConsultationService service, ArbitrageConsultationService arbitrage,
                                  ObjectMapper objectMapper) {
        this.service = service;
        this.arbitrage = arbitrage;
        this.objectMapper = objectMapper;
    }

    @GetMapping("/lignes-eligibles")
    public List<ConsultationService.LigneEligibleDto> lignesEligibles(
            @RequestParam(required = false) Integer idUniteImputation,
            @RequestParam(required = false) Integer exercice,
            @RequestParam(required = false) String natureBudget,
            HttpSession session) {
        lecture(session);
        return service.lignesEligibles(idUniteImputation, exercice, natureBudget);
    }

    @GetMapping
    public ConsultationService.PageDto<ConsultationService.ConsultationListeDto> lister(
            @RequestParam(required = false) String etat,
            @RequestParam(required = false) Integer idUnite,
            @RequestParam(required = false) Integer exercice,
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            HttpSession session) {
        lecture(session);
        return service.lister(etat, idUnite, exercice, q, page, size);
    }

    @GetMapping("/{id}")
    public ConsultationService.ConsultationDetailDto detail(@PathVariable Integer id, HttpSession session) {
        SessionUser su = lecture(session);
        return service.detail(id).avecWorkflow(arbitrage.workflow(id, su));
    }

    @PostMapping
    public ResponseEntity<ConsultationService.ConsultationDetailDto> creer(
            @RequestBody ConsultationService.CreerConsultationRequest req,
            HttpSession session,
            HttpServletRequest request) {
        SessionUser su = ecriture(session);
        var dto = service.creerConsultation(req, su.getId());
        AuditContext.annoter(request, "CONSULTATION", dto.id(), "Création consultation " + dto.reference());
        return ResponseEntity.status(HttpStatus.CREATED).body(dto);
    }

    @PostMapping(value = "/{id}/proformas", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ConsultationService.ProformaDto> ajouterProformaJson(
            @PathVariable Integer id,
            @RequestBody ConsultationService.ProformaRequest req,
            HttpSession session,
            HttpServletRequest request) {
        SessionUser su = ecriture(session);
        var dto = service.ajouterProforma(id, req, null, su.getId());
        AuditContext.annoter(request, "PROFORMA", dto.id(), "Saisie pro-forma consultation #" + id);
        return ResponseEntity.status(HttpStatus.CREATED).body(dto);
    }

    @PostMapping(value = "/{id}/proformas", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ConsultationService.ProformaDto> ajouterProformaMultipart(
            @PathVariable Integer id,
            @RequestPart("data") String dataJson,
            @RequestPart(value = "fichier", required = false) MultipartFile fichier,
            HttpSession session,
            HttpServletRequest request) {
        SessionUser su = ecriture(session);
        ConsultationService.ProformaRequest req = lireProformaJson(dataJson);
        var dto = service.ajouterProforma(id, req, fichier, su.getId());
        AuditContext.annoter(request, "PROFORMA", dto.id(), "Saisie pro-forma consultation #" + id);
        return ResponseEntity.status(HttpStatus.CREATED).body(dto);
    }

    @PutMapping(value = "/{id}/proformas/{idProforma}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ConsultationService.ProformaDto modifierProformaJson(
            @PathVariable Integer id,
            @PathVariable Integer idProforma,
            @RequestBody ConsultationService.ProformaRequest req,
            HttpSession session,
            HttpServletRequest request) {
        SessionUser su = ecriture(session);
        var dto = service.modifierProforma(id, idProforma, req, null, su.getId());
        AuditContext.annoter(request, "PROFORMA", dto.id(), "Modification pro-forma #" + idProforma);
        return dto;
    }

    @PutMapping(value = "/{id}/proformas/{idProforma}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ConsultationService.ProformaDto modifierProformaMultipart(
            @PathVariable Integer id,
            @PathVariable Integer idProforma,
            @RequestPart("data") String dataJson,
            @RequestPart(value = "fichier", required = false) MultipartFile fichier,
            HttpSession session,
            HttpServletRequest request) {
        SessionUser su = ecriture(session);
        ConsultationService.ProformaRequest req = lireProformaJson(dataJson);
        var dto = service.modifierProforma(id, idProforma, req, fichier, su.getId());
        AuditContext.annoter(request, "PROFORMA", dto.id(), "Modification pro-forma #" + idProforma);
        return dto;
    }

    @DeleteMapping("/{id}/proformas/{idProforma}")
    public ResponseEntity<Void> supprimerProforma(
            @PathVariable Integer id,
            @PathVariable Integer idProforma,
            HttpSession session,
            HttpServletRequest request) {
        SessionUser su = ecriture(session);
        service.supprimerProforma(id, idProforma, su.getId());
        AuditContext.annoter(request, "PROFORMA", idProforma, "Suppression pro-forma #" + idProforma);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/comparer")
    public ConsultationService.ComparaisonResponseDto comparer(
            @PathVariable Integer id,
            @RequestBody(required = false) ConsultationService.ComparerRequest req,
            HttpSession session,
            HttpServletRequest request) {
        SessionUser su = ecriture(session);
        var dto = service.comparer(id, req, su.getId());
        AuditContext.annoter(request, "CONSULTATION", id, "Comparaison des pro-formas " + dto.reference());
        return dto;
    }

    @PutMapping("/{id}/arbitrage-dg")
    public ConsultationService.ConsultationDetailDto definirArbitrageDg(
            @PathVariable Integer id,
            @RequestBody ConsultationService.ArbitrageDgRequest req,
            HttpSession session,
            HttpServletRequest request) {
        SessionUser su = Acces.exiger(session, Acces.ACHETEUR, Acces.RESPONSABLE_APPRO, Acces.FINANCE, Acces.DG);
        boolean exiger = req != null && Boolean.TRUE.equals(req.exiger());
        String motif = req == null ? null : req.motif();
        service.definirExigerArbitrageDg(id, exiger, motif, Acces.aRole(su, Acces.DG), su.getId());
        if (exiger) {
            arbitrage.escaladerSiAvisEmis(id, su.getId());
        }
        var dto = service.detail(id).avecWorkflow(arbitrage.workflow(id, su));
        AuditContext.annoter(request, "CONSULTATION", id,
                (exiger ? "Escalade arbitrage DG sur " : "Levée arbitrage DG sur ") + dto.reference());
        return dto;
    }

    // --- P3 : comparateur global, dérogation, avis Finance, arbitrage ---

    @GetMapping("/{id}/comparateur")
    public ArbitrageConsultationService.ComparateurGlobalDto comparateur(@PathVariable Integer id, HttpSession session) {
        SessionUser su = lecture(session);
        return arbitrage.comparateur(id, su);
    }

    @GetMapping("/{id}/workflow")
    public ArbitrageConsultationService.WorkflowDto workflow(@PathVariable Integer id, HttpSession session) {
        SessionUser su = lecture(session);
        return arbitrage.workflow(id, su);
    }

    @PutMapping(value = "/{id}/derogation", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ConsultationService.ConsultationDetailDto derogationJson(
            @PathVariable Integer id,
            @RequestBody ArbitrageConsultationService.DerogationRequest req,
            HttpSession session,
            HttpServletRequest request) {
        SessionUser su = ecriture(session);
        return apresDerogation(id, req, null, su, request);
    }

    @PutMapping(value = "/{id}/derogation", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ConsultationService.ConsultationDetailDto derogationMultipart(
            @PathVariable Integer id,
            @RequestPart("data") String dataJson,
            @RequestPart(value = "fichier", required = false) MultipartFile fichier,
            HttpSession session,
            HttpServletRequest request) {
        SessionUser su = ecriture(session);
        ArbitrageConsultationService.DerogationRequest req;
        try {
            req = objectMapper.readValue(dataJson, ArbitrageConsultationService.DerogationRequest.class);
        } catch (JacksonException e) {
            throw new IllegalArgumentException("Données de dérogation JSON invalides : " + e.getMessage());
        }
        return apresDerogation(id, req, fichier, su, request);
    }

    @PostMapping("/{id}/transmettre-finance")
    public ConsultationService.ConsultationDetailDto transmettreFinance(
            @PathVariable Integer id,
            @RequestBody(required = false) ArbitrageConsultationService.TransmissionFinanceRequest req,
            HttpSession session,
            HttpServletRequest request) {
        SessionUser su = ecriture(session);
        arbitrage.transmettreFinance(id, req, su.getId());
        var dto = service.detail(id).avecWorkflow(arbitrage.workflow(id, su));
        AuditContext.annoter(request, "CONSULTATION", id, "Transmission Finance " + dto.reference());
        return dto;
    }

    @PostMapping("/{id}/avis-finance")
    public ConsultationService.ConsultationDetailDto avisFinance(
            @PathVariable Integer id,
            @RequestBody ArbitrageConsultationService.AvisFinanceRequest req,
            HttpSession session,
            HttpServletRequest request) {
        SessionUser su = Acces.connecte(session); // DAF titulaire ou délégué : contrôle dans le service
        arbitrage.emettreAvisFinance(id, req, su);
        var dto = service.detail(id).avecWorkflow(arbitrage.workflow(id, su));
        AuditContext.annoter(request, "CONSULTATION", id, "Avis Finance sur " + dto.reference());
        return dto;
    }

    @PostMapping("/{id}/arbitrer")
    public ArbitrageConsultationService.ArbitrageResultatDto arbitrer(
            @PathVariable Integer id,
            @RequestBody ArbitrageConsultationService.ArbitrageRequest req,
            HttpSession session,
            HttpServletRequest request) {
        SessionUser su = Acces.connecte(session); // Resp. Appro ou DG (titulaire/délégué) : contrôle fin dans le service
        var res = arbitrage.arbitrer(id, req, su);
        AuditContext.annoter(request, "CONSULTATION", id,
                "Arbitrage " + res.decision().getChoix() + " sur " + res.reference());
        return res;
    }

    private ConsultationService.ConsultationDetailDto apresDerogation(
            Integer id, ArbitrageConsultationService.DerogationRequest req, MultipartFile fichier,
            SessionUser su, HttpServletRequest request) {
        arbitrage.definirDerogation(id, req, fichier, su.getId());
        var dto = service.detail(id).avecWorkflow(arbitrage.workflow(id, su));
        AuditContext.annoter(request, "CONSULTATION", id,
                (Boolean.TRUE.equals(dto.derogation()) ? "Dérogation " : "Retrait dérogation ") + dto.reference());
        return dto;
    }

    private ConsultationService.ProformaRequest lireProformaJson(String json) {
        try {
            return objectMapper.readValue(json, ConsultationService.ProformaRequest.class);
        } catch (JacksonException e) {
            throw new IllegalArgumentException("Données pro-forma JSON invalides : " + e.getMessage());
        }
    }

    /**
     * Lecture : rôles Appro, Finance, DG et ADMIN ; plus le DAF ou son délégué, qui doit ouvrir la consultation
     * pour émettre l'avis budgétaire même sans rôle Finance.
     */
    private SessionUser lecture(HttpSession session) {
        SessionUser su = Acces.connecte(session);
        if (Acces.aRole(su, Acces.ADMIN, Acces.DG, Acces.FINANCE, Acces.RESPONSABLE_APPRO, Acces.ACHETEUR)
                || arbitrage.estAutoriteAvisFinance(su.getId())) {
            return su;
        }
        throw new AccesRefuseException("Accès réservé aux acteurs Approvisionnement, à la Finance et au DG.");
    }

    /** Matrice §2.2 : consultation et pro-formas par l'Acheteur (●) ou le Responsable Appro (○) — pas l'ADMIN technique. */
    private static SessionUser ecriture(HttpSession session) {
        return Acces.exiger(session, Acces.RESPONSABLE_APPRO, Acces.ACHETEUR);
    }
}
