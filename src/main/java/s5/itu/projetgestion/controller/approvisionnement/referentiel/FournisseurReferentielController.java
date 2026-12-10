package s5.itu.projetgestion.controller.approvisionnement.referentiel;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.*;
import s5.itu.projetgestion.config.Acces;
import s5.itu.projetgestion.config.AuditContext;
import s5.itu.projetgestion.dto.auth.SessionUser;
import s5.itu.projetgestion.model.approvisionnement.referentiel.CoordonneesBancairesTiers;
import s5.itu.projetgestion.model.approvisionnement.referentiel.Tiers;
import s5.itu.projetgestion.service.approvisionnement.referentiel.FournisseurReferentielService;

@RestController
@RequestMapping("/api/appro/referentiels/fournisseurs")
public class FournisseurReferentielController {

    private static final String[] ROLES_LECTURE = {
            Acces.ADMIN, Acces.DG, Acces.FINANCE, Acces.RESPONSABLE_APPRO,
            Acces.ACHETEUR, Acces.MAGASINIER, Acces.CONTROLEUR_QUALITE
    };
    private static final String[] ROLES_ECRITURE_TIERS = {
            Acces.ADMIN, Acces.DG, Acces.FINANCE, Acces.RESPONSABLE_APPRO, Acces.ACHETEUR
    };
    private static final String[] ROLES_ECRITURE_RIB = {
            Acces.FINANCE
    };

    private final FournisseurReferentielService service;

    public FournisseurReferentielController(FournisseurReferentielService service) {
        this.service = service;
    }

    // --- Tiers ---

    @GetMapping
    public List<Tiers> lister(@RequestParam(required = false) String q,
                              @RequestParam(required = false) String type,
                              @RequestParam(required = false) String statut,
                              HttpSession session) {
        Acces.exiger(session, ROLES_LECTURE);
        return service.listerTiers(q, type, statut);
    }

    @GetMapping("/{id}")
    public Tiers lire(@PathVariable Integer id, HttpSession session) {
        Acces.exiger(session, ROLES_LECTURE);
        return service.lireTiers(id);
    }

    @PostMapping
    public Tiers creer(@RequestBody FournisseurReferentielService.TiersRequest body,
                       HttpSession session, HttpServletRequest request) {
        Acces.exiger(session, ROLES_ECRITURE_TIERS);
        Tiers t = service.creerTiers(body);
        AuditContext.annoter(request, "TIERS", t.getId(), "Création tiers " + t.getCode());
        return t;
    }

    @PutMapping("/{id}")
    public Tiers modifier(@PathVariable Integer id,
                          @RequestBody FournisseurReferentielService.TiersRequest body,
                          HttpSession session, HttpServletRequest request) {
        Acces.exiger(session, ROLES_ECRITURE_TIERS);
        Tiers t = service.modifierTiers(id, body);
        AuditContext.annoter(request, "TIERS", t.getId(), "Modification tiers " + t.getCode());
        return t;
    }

    @PutMapping("/{id}/statut")
    public Tiers changerStatut(@PathVariable Integer id,
                               @RequestBody Map<String, String> body,
                               HttpSession session, HttpServletRequest request) {
        Acces.exiger(session, ROLES_ECRITURE_TIERS);
        String statut = body == null ? null : body.get("statut");
        Tiers t = service.changerStatut(id, statut);
        AuditContext.annoter(request, "TIERS", t.getId(), "Changement statut tiers " + t.getCode() + " -> " + t.getStatut());
        return t;
    }

    // --- Coordonnées bancaires / RIB (RG-REF-A05 : écriture strictement réservée au rôle Finance, jamais ADMIN) ---

    @GetMapping("/{id}/ribs")
    public List<FournisseurReferentielService.RibDto> listerRibs(@PathVariable Integer id, HttpSession session) {
        SessionUser su = Acces.exiger(session, Acces.ADMIN, Acces.DG, Acces.FINANCE, Acces.RESPONSABLE_APPRO, Acces.ACHETEUR);
        // IBAN complet pour la Finance (saisie, paiement) ; masqué pour les autres lecteurs
        return service.listerRibs(id, Acces.aRole(su, Acces.FINANCE));
    }

    @PostMapping("/{id}/ribs")
    public CoordonneesBancairesTiers creerRib(@PathVariable Integer id,
                                              @RequestBody FournisseurReferentielService.RibRequest body,
                                              HttpSession session, HttpServletRequest request) {
        SessionUser su = Acces.exiger(session, ROLES_ECRITURE_RIB);
        CoordonneesBancairesTiers rib = service.creerRib(id, body, su.getId());
        AuditContext.annoter(request, "RIB_TIERS", rib.getId(), "Ajout RIB tiers #" + id);
        return rib;
    }

    @PutMapping("/{id}/ribs/{idRib}")
    public CoordonneesBancairesTiers modifierRib(@PathVariable Integer id,
                                                 @PathVariable Integer idRib,
                                                 @RequestBody FournisseurReferentielService.RibRequest body,
                                                 HttpSession session, HttpServletRequest request) {
        SessionUser su = Acces.exiger(session, ROLES_ECRITURE_RIB);
        CoordonneesBancairesTiers rib = service.modifierRib(id, idRib, body, su.getId());
        AuditContext.annoter(request, "RIB_TIERS", rib.getId(), "Modification RIB #" + idRib + " tiers #" + id);
        return rib;
    }

    // --- Tarifs fournisseur ---

    @GetMapping("/{id}/tarifs")
    public List<FournisseurReferentielService.TarifDto> listerTarifs(@PathVariable Integer id,
                                                                     @RequestParam(required = false) Integer idArticle,
                                                                     HttpSession session) {
        Acces.exiger(session, ROLES_LECTURE);
        return service.listerTarifs(id, idArticle);
    }

    @PostMapping("/{id}/tarifs")
    public FournisseurReferentielService.TarifDto creerTarif(@PathVariable Integer id,
                                                             @RequestBody FournisseurReferentielService.TarifRequest body,
                                                             HttpSession session, HttpServletRequest request) {
        Acces.exiger(session, ROLES_ECRITURE_TIERS);
        var dto = service.creerTarif(id, body);
        AuditContext.annoter(request, "TARIF_FOURNISSEUR", dto.id(),
                "Ajout tarif fournisseur #" + id + " article #" + dto.idArticle());
        return dto;
    }

    @PutMapping("/{id}/tarifs/{idTarif}")
    public FournisseurReferentielService.TarifDto modifierTarif(@PathVariable Integer id,
                                                                @PathVariable Integer idTarif,
                                                                @RequestBody FournisseurReferentielService.TarifRequest body,
                                                                HttpSession session, HttpServletRequest request) {
        Acces.exiger(session, ROLES_ECRITURE_TIERS);
        var dto = service.modifierTarif(id, idTarif, body);
        AuditContext.annoter(request, "TARIF_FOURNISSEUR", dto.id(),
                "Modification tarif #" + idTarif + " fournisseur #" + id);
        return dto;
    }

    @DeleteMapping("/{id}/tarifs/{idTarif}")
    public void supprimerTarif(@PathVariable Integer id,
                               @PathVariable Integer idTarif,
                               HttpSession session, HttpServletRequest request) {
        Acces.exiger(session, ROLES_ECRITURE_TIERS);
        service.supprimerTarif(id, idTarif);
        AuditContext.annoter(request, "TARIF_FOURNISSEUR", idTarif,
                "Suppression tarif #" + idTarif + " fournisseur #" + id);
    }
}
