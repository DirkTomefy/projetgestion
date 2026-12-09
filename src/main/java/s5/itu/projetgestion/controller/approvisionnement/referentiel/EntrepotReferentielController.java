package s5.itu.projetgestion.controller.approvisionnement.referentiel;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.util.List;
import org.springframework.web.bind.annotation.*;
import s5.itu.projetgestion.config.Acces;
import s5.itu.projetgestion.config.AuditContext;
import s5.itu.projetgestion.model.approvisionnement.referentiel.EntiteLegale;
import s5.itu.projetgestion.service.approvisionnement.referentiel.EntrepotReferentielService;

@RestController
@RequestMapping("/api/appro/referentiels")
public class EntrepotReferentielController {

    private static final String[] ROLES_LECTURE = {
            Acces.ADMIN, Acces.DG, Acces.FINANCE, Acces.RESPONSABLE_APPRO,
            Acces.ACHETEUR, Acces.MAGASINIER, Acces.CONTROLEUR_QUALITE
    };
    private static final String[] ROLES_ECRITURE = {
            Acces.ADMIN, Acces.DG, Acces.RESPONSABLE_APPRO, Acces.MAGASINIER
    };

    private final EntrepotReferentielService service;

    public EntrepotReferentielController(EntrepotReferentielService service) {
        this.service = service;
    }

    // --- Entités légales ---

    @GetMapping("/entites-legales")
    public List<EntiteLegale> listerEntitesLegales(@RequestParam(required = false) Boolean actif,
                                                   HttpSession session) {
        Acces.exiger(session, ROLES_LECTURE);
        return service.listerEntitesLegales(actif);
    }

    @PostMapping("/entites-legales")
    public EntiteLegale creerEntiteLegale(@RequestBody EntrepotReferentielService.EntiteLegaleRequest body,
                                          HttpSession session, HttpServletRequest request) {
        Acces.exiger(session, Acces.ADMIN, Acces.DG, Acces.RESPONSABLE_APPRO);
        EntiteLegale e = service.creerEntiteLegale(body);
        AuditContext.annoter(request, "ENTITE_LEGALE", e.getId(), "Création entité légale " + e.getCode());
        return e;
    }

    @PutMapping("/entites-legales/{id}")
    public EntiteLegale modifierEntiteLegale(@PathVariable Integer id,
                                             @RequestBody EntrepotReferentielService.EntiteLegaleRequest body,
                                             HttpSession session, HttpServletRequest request) {
        Acces.exiger(session, Acces.ADMIN, Acces.DG, Acces.RESPONSABLE_APPRO);
        EntiteLegale e = service.modifierEntiteLegale(id, body);
        AuditContext.annoter(request, "ENTITE_LEGALE", e.getId(), "Modification entité légale " + e.getCode());
        return e;
    }

    // --- Sites ---

    @GetMapping("/sites")
    public List<EntrepotReferentielService.SiteDto> listerSites(
            @RequestParam(required = false) Integer idEntiteLegale,
            @RequestParam(required = false) Boolean actif,
            HttpSession session) {
        Acces.exiger(session, ROLES_LECTURE);
        return service.listerSites(idEntiteLegale, actif);
    }

    @PostMapping("/sites")
    public EntrepotReferentielService.SiteDto creerSite(
            @RequestBody EntrepotReferentielService.SiteRequest body,
            HttpSession session, HttpServletRequest request) {
        Acces.exiger(session, ROLES_ECRITURE);
        var dto = service.creerSite(body);
        AuditContext.annoter(request, "SITE", dto.id(), "Création site " + dto.code());
        return dto;
    }

    @PutMapping("/sites/{id}")
    public EntrepotReferentielService.SiteDto modifierSite(
            @PathVariable Integer id,
            @RequestBody EntrepotReferentielService.SiteRequest body,
            HttpSession session, HttpServletRequest request) {
        Acces.exiger(session, ROLES_ECRITURE);
        var dto = service.modifierSite(id, body);
        AuditContext.annoter(request, "SITE", dto.id(), "Modification site " + dto.code());
        return dto;
    }

    // --- Dépôts ---

    @GetMapping("/depots")
    public List<EntrepotReferentielService.DepotDto> listerDepots(
            @RequestParam(required = false) Integer idSite,
            @RequestParam(required = false) Boolean actif,
            HttpSession session) {
        Acces.exiger(session, ROLES_LECTURE);
        return service.listerDepots(idSite, actif);
    }

    @PostMapping("/depots")
    public EntrepotReferentielService.DepotDto creerDepot(
            @RequestBody EntrepotReferentielService.DepotRequest body,
            HttpSession session, HttpServletRequest request) {
        Acces.exiger(session, ROLES_ECRITURE);
        var dto = service.creerDepot(body);
        AuditContext.annoter(request, "DEPOT", dto.id(), "Création dépôt " + dto.code());
        return dto;
    }

    @PutMapping("/depots/{id}")
    public EntrepotReferentielService.DepotDto modifierDepot(
            @PathVariable Integer id,
            @RequestBody EntrepotReferentielService.DepotRequest body,
            HttpSession session, HttpServletRequest request) {
        Acces.exiger(session, ROLES_ECRITURE);
        var dto = service.modifierDepot(id, body);
        AuditContext.annoter(request, "DEPOT", dto.id(), "Modification dépôt " + dto.code());
        return dto;
    }

    // --- Emplacements ---

    @GetMapping("/emplacements")
    public List<EntrepotReferentielService.EmplacementDto> listerEmplacements(
            @RequestParam(required = false) Integer idDepot,
            @RequestParam(required = false) String type,
            @RequestParam(required = false) Boolean actif,
            HttpSession session) {
        Acces.exiger(session, ROLES_LECTURE);
        return service.listerEmplacements(idDepot, type, actif);
    }

    @PostMapping("/emplacements")
    public EntrepotReferentielService.EmplacementDto creerEmplacement(
            @RequestBody EntrepotReferentielService.EmplacementRequest body,
            HttpSession session, HttpServletRequest request) {
        Acces.exiger(session, ROLES_ECRITURE);
        var dto = service.creerEmplacement(body);
        AuditContext.annoter(request, "EMPLACEMENT", dto.id(),
                "Création emplacement " + dto.code() + " (dépôt #" + dto.idDepot() + ")");
        return dto;
    }

    @PutMapping("/emplacements/{id}")
    public EntrepotReferentielService.EmplacementDto modifierEmplacement(
            @PathVariable Integer id,
            @RequestBody EntrepotReferentielService.EmplacementRequest body,
            HttpSession session, HttpServletRequest request) {
        Acces.exiger(session, ROLES_ECRITURE);
        var dto = service.modifierEmplacement(id, body);
        AuditContext.annoter(request, "EMPLACEMENT", dto.id(),
                "Modification emplacement " + dto.code() + " (dépôt #" + dto.idDepot() + ")");
        return dto;
    }

    // --- Seuils de stock ---

    @GetMapping("/seuils")
    public List<EntrepotReferentielService.SeuilStockDto> listerSeuils(
            @RequestParam(required = false) Integer idDepot,
            @RequestParam(required = false) Integer idArticle,
            HttpSession session) {
        Acces.exiger(session, ROLES_LECTURE);
        return service.listerSeuils(idDepot, idArticle);
    }

    @PostMapping("/seuils")
    public EntrepotReferentielService.SeuilStockDto creerSeuil(
            @RequestBody EntrepotReferentielService.SeuilStockRequest body,
            HttpSession session, HttpServletRequest request) {
        Acces.exiger(session, ROLES_ECRITURE);
        var dto = service.creerSeuil(body);
        AuditContext.annoter(request, "SEUIL_STOCK", dto.id(),
                "Enregistrement seuil article #" + dto.idArticle() + " dépôt #" + dto.idDepot());
        return dto;
    }

    @PutMapping("/seuils/{id}")
    public EntrepotReferentielService.SeuilStockDto modifierSeuil(
            @PathVariable Integer id,
            @RequestBody EntrepotReferentielService.SeuilStockRequest body,
            HttpSession session, HttpServletRequest request) {
        Acces.exiger(session, ROLES_ECRITURE);
        var dto = service.modifierSeuil(id, body);
        AuditContext.annoter(request, "SEUIL_STOCK", dto.id(),
                "Modification seuil #" + dto.id());
        return dto;
    }

    @DeleteMapping("/seuils/{id}")
    public void supprimerSeuil(@PathVariable Integer id,
                               HttpSession session, HttpServletRequest request) {
        Acces.exiger(session, ROLES_ECRITURE);
        service.supprimerSeuil(id);
        AuditContext.annoter(request, "SEUIL_STOCK", id, "Suppression seuil #" + id);
    }
}
