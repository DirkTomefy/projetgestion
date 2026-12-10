package s5.itu.projetgestion.controller.approvisionnement.demande;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import s5.itu.projetgestion.config.Acces;
import s5.itu.projetgestion.config.AuditContext;
import s5.itu.projetgestion.dto.approvisionnement.demande.ApercuCircuitDto;
import s5.itu.projetgestion.dto.approvisionnement.demande.DemandeAchatFicheDto;
import s5.itu.projetgestion.dto.approvisionnement.demande.DemandeAchatRequest;
import s5.itu.projetgestion.dto.approvisionnement.demande.DemandeAchatResumeDto;
import s5.itu.projetgestion.dto.approvisionnement.demande.FormulaireDaOptionsDto;
import s5.itu.projetgestion.dto.approvisionnement.demande.PageDto;
import s5.itu.projetgestion.dto.auth.SessionUser;
import s5.itu.projetgestion.service.approvisionnement.demande.DemandeAchatService;

/**
 * Bloc A1 — Demandes d'achat (P2). Les droits fins (nature MP, N+1, anti-auto-validation RG-DRT-A02)
 * sont contrôlés dans {@link DemandeAchatService} ; ici on exige seulement une session valide.
 */
@RestController
@RequestMapping("/api/appro/demandes")
public class DemandeAchatController {

    private static final String TYPE_ENTITE = "DEMANDE_ACHAT";

    private final DemandeAchatService service;

    public DemandeAchatController(DemandeAchatService service) {
        this.service = service;
    }

    public record CommentaireRequest(String commentaire) {}

    public record MotifRequest(String motif) {}

    @GetMapping
    public PageDto<DemandeAchatResumeDto> lister(@RequestParam(defaultValue = "mes-demandes") String onglet,
                                                 @RequestParam(required = false) String etat,
                                                 @RequestParam(required = false) String q,
                                                 @RequestParam(defaultValue = "0") int page,
                                                 @RequestParam(defaultValue = "20") int size,
                                                 HttpSession session) {
        SessionUser su = Acces.connecte(session);
        return service.lister(su, onglet, etat, q, page, size);
    }

    @GetMapping("/options")
    public FormulaireDaOptionsDto options(HttpSession session) {
        return service.optionsFormulaire(Acces.connecte(session));
    }

    @GetMapping("/apercu-circuit")
    public ApercuCircuitDto apercuCircuit(@RequestParam(required = false) String nature, HttpSession session) {
        SessionUser su = Acces.connecte(session);
        return service.apercuCircuit(nature, su.getId());
    }

    @GetMapping("/{id:\\d+}")
    public DemandeAchatFicheDto fiche(@PathVariable Integer id, HttpSession session) {
        return service.fiche(id, Acces.connecte(session));
    }

    @PostMapping
    public ResponseEntity<DemandeAchatFicheDto> creer(@RequestBody DemandeAchatRequest req,
                                                      HttpSession session, HttpServletRequest request) {
        DemandeAchatFicheDto dto = service.creerBrouillon(req, Acces.connecte(session));
        AuditContext.annoter(request, TYPE_ENTITE, dto.id(), "Création brouillon " + dto.reference());
        return ResponseEntity.status(HttpStatus.CREATED).body(dto);
    }

    @PutMapping("/{id:\\d+}")
    public DemandeAchatFicheDto modifier(@PathVariable Integer id, @RequestBody DemandeAchatRequest req,
                                         HttpSession session, HttpServletRequest request) {
        DemandeAchatFicheDto dto = service.modifierBrouillon(id, req, Acces.connecte(session));
        AuditContext.annoter(request, TYPE_ENTITE, id, "Modification brouillon " + dto.reference());
        return dto;
    }

    @PostMapping("/{id:\\d+}/soumettre")
    public DemandeAchatFicheDto soumettre(@PathVariable Integer id, HttpSession session, HttpServletRequest request) {
        DemandeAchatFicheDto dto = service.soumettre(id, Acces.connecte(session));
        AuditContext.annoter(request, TYPE_ENTITE, id, "Soumission " + dto.reference() + " → " + dto.etat());
        return dto;
    }

    @PostMapping("/{id:\\d+}/valider")
    public DemandeAchatFicheDto valider(@PathVariable Integer id,
                                        @RequestBody(required = false) CommentaireRequest body,
                                        HttpSession session, HttpServletRequest request) {
        DemandeAchatFicheDto dto = service.validerN1(id, body == null ? null : body.commentaire(), Acces.connecte(session));
        AuditContext.annoter(request, TYPE_ENTITE, id, "Validation N+1 " + dto.reference());
        return dto;
    }

    @PostMapping("/{id:\\d+}/refuser")
    public DemandeAchatFicheDto refuser(@PathVariable Integer id, @RequestBody MotifRequest body,
                                        HttpSession session, HttpServletRequest request) {
        DemandeAchatFicheDto dto = service.refuserN1(id, body == null ? null : body.motif(), Acces.connecte(session));
        AuditContext.annoter(request, TYPE_ENTITE, id, "Refus N+1 " + dto.reference());
        return dto;
    }

    @PostMapping("/{id:\\d+}/annuler")
    public DemandeAchatFicheDto annuler(@PathVariable Integer id, @RequestBody MotifRequest body,
                                        HttpSession session, HttpServletRequest request) {
        DemandeAchatFicheDto dto = service.annuler(id, body == null ? null : body.motif(), Acces.connecte(session));
        AuditContext.annoter(request, TYPE_ENTITE, id, "Annulation " + dto.reference());
        return dto;
    }

    @PostMapping("/{id:\\d+}/lignes/{idLigne:\\d+}/annuler")
    public DemandeAchatFicheDto annulerLigne(@PathVariable Integer id, @PathVariable Integer idLigne,
                                             @RequestBody MotifRequest body,
                                             HttpSession session, HttpServletRequest request) {
        DemandeAchatFicheDto dto = service.annulerLigne(id, idLigne, body == null ? null : body.motif(),
                Acces.connecte(session));
        AuditContext.annoter(request, TYPE_ENTITE, id, "Annulation ligne #" + idLigne + " de " + dto.reference());
        return dto;
    }

    /** Stock temps réel (C2) des lignes : physique, réservé, net tous dépôts et net du dépôt cible. */
    @GetMapping("/{id:\\d+}/stock")
    public List<DemandeAchatService.StockLigneDto> stockTempsReel(@PathVariable Integer id, HttpSession session) {
        return service.stockTempsReel(id, Acces.connecte(session));
    }

    @GetMapping("/{id:\\d+}/lignes/{idLigne:\\d+}/emplacements-stock")
    public List<DemandeAchatService.EmplacementStockDispoDto> emplacementsStock(
            @PathVariable Integer id, @PathVariable Integer idLigne, HttpSession session) {
        return service.listerEmplacementsStockLigne(id, idLigne, Acces.connecte(session));
    }

    @PostMapping("/{id:\\d+}/lignes/{idLigne:\\d+}/servir-stock")
    public DemandeAchatFicheDto servirSurStock(@PathVariable Integer id, @PathVariable Integer idLigne,
                                               @RequestBody DemandeAchatService.ServirStockRequest body,
                                               HttpSession session, HttpServletRequest request) {
        DemandeAchatFicheDto dto = service.servirLigneSurStock(id, idLigne, body, Acces.connecte(session));
        AuditContext.annoter(request, TYPE_ENTITE, id, "Service sur stock ligne #" + idLigne + " de " + dto.reference());
        return dto;
    }

    @PostMapping("/{id:\\d+}/confirmer-reception")
    public DemandeAchatFicheDto confirmerReception(@PathVariable Integer id, HttpSession session,
                                                   HttpServletRequest request) {
        DemandeAchatFicheDto dto = service.confirmerReceptionInterne(id, Acces.connecte(session));
        AuditContext.annoter(request, TYPE_ENTITE, id, "Confirmation réception interne " + dto.reference());
        return dto;
    }
}
