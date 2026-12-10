package s5.itu.projetgestion.controller.approvisionnement.inventaire;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import s5.itu.projetgestion.config.Acces;
import s5.itu.projetgestion.config.AuditContext;
import s5.itu.projetgestion.service.approvisionnement.inventaire.InventaireService;
import s5.itu.projetgestion.service.approvisionnement.inventaire.InventaireService.*;

/** Inventaires (P1, sprint 3) : les droits fins (rôles, poste_dg, auteur du comptage) sont contrôlés par le service. */
@RestController
@RequestMapping("/api/appro/inventaires")
public class InventaireController {

    public record MotifRequest(String motif) {}

    public record CommentaireRequest(String commentaire) {}

    private final InventaireService service;

    public InventaireController(InventaireService service) {
        this.service = service;
    }

    @GetMapping
    public List<InventaireResumeDto> lister(@RequestParam(required = false) String etat,
                                            @RequestParam(required = false) Integer idDepot, HttpSession session) {
        return service.lister(etat == null || etat.isBlank() ? null : etat.trim().toUpperCase(), idDepot, Acces.connecte(session));
    }

    @GetMapping("/{id:\\d+}")
    public InventaireFicheDto fiche(@PathVariable Integer id, HttpSession session) {
        return service.fiche(id, Acces.connecte(session));
    }

    @PostMapping
    public ResponseEntity<InventaireFicheDto> creer(@RequestBody CreerInventaireRequest req, HttpSession session,
                                                    HttpServletRequest request) {
        InventaireFicheDto f = service.creer(req, Acces.connecte(session));
        AuditContext.annoter(request, InventaireService.TYPE_ENTITE, f.id(), "Création de l'inventaire " + f.reference());
        return ResponseEntity.status(HttpStatus.CREATED).body(f);
    }

    @PostMapping("/{id:\\d+}/demarrer")
    public InventaireFicheDto demarrer(@PathVariable Integer id, HttpSession session, HttpServletRequest request) {
        InventaireFicheDto f = service.demarrerComptage(id, Acces.connecte(session));
        AuditContext.annoter(request, InventaireService.TYPE_ENTITE, id, "Début du comptage " + f.reference() + " (photo figée)");
        return f;
    }

    @PutMapping("/{id:\\d+}/comptages")
    public InventaireFicheDto compter(@PathVariable Integer id, @RequestBody List<ComptageRequest> comptages,
                                      HttpSession session, HttpServletRequest request) {
        InventaireFicheDto f = service.saisirComptage(id, comptages, Acces.connecte(session));
        AuditContext.annoter(request, InventaireService.TYPE_ENTITE, id, "Saisie de comptage " + f.reference());
        return f;
    }

    @PostMapping("/{id:\\d+}/lignes")
    public InventaireFicheDto ajouterLigne(@PathVariable Integer id, @RequestBody AjoutLigneRequest req,
                                           HttpSession session, HttpServletRequest request) {
        InventaireFicheDto f = service.ajouterLigne(id, req, Acces.connecte(session));
        AuditContext.annoter(request, InventaireService.TYPE_ENTITE, id, "Ajout d'une ligne hors photo " + f.reference());
        return f;
    }

    @PostMapping("/{id:\\d+}/rapprocher")
    public InventaireFicheDto rapprocher(@PathVariable Integer id, HttpSession session, HttpServletRequest request) {
        InventaireFicheDto f = service.rapprocher(id, Acces.connecte(session));
        AuditContext.annoter(request, InventaireService.TYPE_ENTITE, id, "Rapprochement " + f.reference() + " : écart " + f.ecartValeurAbsolu() + " Ar");
        return f;
    }

    @PostMapping("/{id:\\d+}/valider")
    public InventaireFicheDto valider(@PathVariable Integer id, @RequestBody(required = false) CommentaireRequest body,
                                      HttpSession session, HttpServletRequest request) {
        InventaireFicheDto f = service.valider(id, body == null ? null : body.commentaire(), Acces.connecte(session));
        AuditContext.annoter(request, InventaireService.TYPE_ENTITE, id, "Validation et clôture de l'inventaire " + f.reference());
        return f;
    }

    @PostMapping("/{id:\\d+}/annuler")
    public InventaireFicheDto annuler(@PathVariable Integer id, @RequestBody MotifRequest body,
                                      HttpSession session, HttpServletRequest request) {
        InventaireFicheDto f = service.annuler(id, body == null ? null : body.motif(), Acces.connecte(session));
        AuditContext.annoter(request, InventaireService.TYPE_ENTITE, id, "Annulation de l'inventaire " + f.reference());
        return f;
    }
}
