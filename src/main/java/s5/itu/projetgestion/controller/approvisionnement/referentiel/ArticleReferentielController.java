package s5.itu.projetgestion.controller.approvisionnement.referentiel;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.util.List;
import org.springframework.web.bind.annotation.*;
import s5.itu.projetgestion.config.Acces;
import s5.itu.projetgestion.dto.auth.SessionUser;
import s5.itu.projetgestion.config.AuditContext;
import s5.itu.projetgestion.model.approvisionnement.referentiel.FamilleArticle;
import s5.itu.projetgestion.model.approvisionnement.referentiel.UniteMesure;
import s5.itu.projetgestion.service.approvisionnement.referentiel.ArticleReferentielService;

@RestController
@RequestMapping("/api/appro/referentiels")
public class ArticleReferentielController {

    private static final String[] ROLES_LECTURE = {
            Acces.ADMIN, Acces.DG, Acces.RESPONSABLE_APPRO,
            Acces.ACHETEUR, Acces.MAGASINIER, Acces.CONTROLEUR_QUALITE,
            Acces.FINANCE   // consultation seule du catalogue (produits, services, immobilisations)
    };
    private static final String[] ROLES_ECRITURE = {
            Acces.ADMIN, Acces.DG, Acces.RESPONSABLE_APPRO, Acces.ACHETEUR
    };

    private final ArticleReferentielService service;

    public ArticleReferentielController(ArticleReferentielService service) {
        this.service = service;
    }

    // --- Familles d'articles ---

    @GetMapping("/familles")
    public List<FamilleArticle> listerFamilles(@RequestParam(required = false) Boolean actif,
                                               HttpSession session) {
        Acces.exiger(session, ROLES_LECTURE);
        return service.listerFamilles(actif);
    }

    @PostMapping("/familles")
    public FamilleArticle creerFamille(@RequestBody ArticleReferentielService.FamilleRequest body,
                                       HttpSession session, HttpServletRequest request) {
        Acces.exiger(session, ROLES_ECRITURE);
        FamilleArticle f = service.creerFamille(body);
        AuditContext.annoter(request, "FAMILLE_ARTICLE", f.getId(), "Création famille article " + f.getCode());
        return f;
    }

    @PutMapping("/familles/{id}")
    public FamilleArticle modifierFamille(@PathVariable Integer id,
                                          @RequestBody ArticleReferentielService.FamilleRequest body,
                                          HttpSession session, HttpServletRequest request) {
        SessionUser su = Acces.exiger(session, ROLES_ECRITURE);
        FamilleArticle f = service.modifierFamille(id, body, Acces.aRole(su, Acces.DG, Acces.FINANCE));
        AuditContext.annoter(request, "FAMILLE_ARTICLE", f.getId(), "Modification famille article " + f.getCode());
        return f;
    }

    // --- Unités de mesure ---

    @GetMapping("/unites")
    public List<UniteMesure> listerUnites(@RequestParam(required = false) Boolean actif,
                                          HttpSession session) {
        Acces.exiger(session, ROLES_LECTURE);
        return service.listerUnites(actif);
    }

    @PostMapping("/unites")
    public UniteMesure creerUnite(@RequestBody ArticleReferentielService.UniteRequest body,
                                  HttpSession session, HttpServletRequest request) {
        Acces.exiger(session, ROLES_ECRITURE);
        UniteMesure u = service.creerUnite(body);
        AuditContext.annoter(request, "UNITE_MESURE", u.getId(), "Création unité de mesure " + u.getCode());
        return u;
    }

    @PutMapping("/unites/{id}")
    public UniteMesure modifierUnite(@PathVariable Integer id,
                                     @RequestBody ArticleReferentielService.UniteRequest body,
                                     HttpSession session, HttpServletRequest request) {
        Acces.exiger(session, ROLES_ECRITURE);
        UniteMesure u = service.modifierUnite(id, body);
        AuditContext.annoter(request, "UNITE_MESURE", u.getId(), "Modification unité de mesure " + u.getCode());
        return u;
    }

    // --- Articles ---

    @GetMapping("/articles")
    public ArticleReferentielService.PageResult<ArticleReferentielService.ArticleDto> rechercherArticles(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String typeArticle,
            @RequestParam(required = false) String categorie,
            @RequestParam(required = false) Integer idFamille,
            @RequestParam(required = false) Boolean actif,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int taille,
            HttpSession session) {
        Acces.exiger(session, ROLES_LECTURE);
        return service.rechercherArticles(q, typeArticle, categorie, idFamille, actif, page, taille);
    }

    @GetMapping("/articles/{id}")
    public ArticleReferentielService.ArticleDto lireArticle(@PathVariable Integer id, HttpSession session) {
        Acces.exiger(session, ROLES_LECTURE);
        return service.lireArticle(id);
    }

    @PostMapping("/articles")
    public ArticleReferentielService.ArticleDto creerArticle(
            @RequestBody ArticleReferentielService.ArticleRequest body,
            HttpSession session, HttpServletRequest request) {
        Acces.exiger(session, ROLES_ECRITURE);
        var dto = service.creerArticle(body);
        AuditContext.annoter(request, "ARTICLE", dto.id(), "Création article " + dto.sku());
        return dto;
    }

    @PutMapping("/articles/{id}")
    public ArticleReferentielService.ArticleDto modifierArticle(
            @PathVariable Integer id,
            @RequestBody ArticleReferentielService.ArticleRequest body,
            HttpSession session, HttpServletRequest request) {
        Acces.exiger(session, ROLES_ECRITURE);
        var dto = service.modifierArticle(id, body);
        AuditContext.annoter(request, "ARTICLE", dto.id(), "Modification article " + dto.sku());
        return dto;
    }

    // --- Conversions d'unités ---

    @GetMapping("/articles/{id}/conversions")
    public List<ArticleReferentielService.ConversionDto> listerConversions(@PathVariable Integer id,
                                                                           HttpSession session) {
        Acces.exiger(session, ROLES_LECTURE);
        return service.listerConversions(id);
    }

    @PostMapping("/articles/{id}/conversions")
    public ArticleReferentielService.ConversionDto enregistrerConversion(
            @PathVariable Integer id,
            @RequestBody ArticleReferentielService.ConversionRequest body,
            HttpSession session, HttpServletRequest request) {
        Acces.exiger(session, ROLES_ECRITURE);
        var dto = service.enregistrerConversion(id, body);
        AuditContext.annoter(request, "ARTICLE_CONVERSION", dto.id(),
                "Enregistrement conversion article #" + id + " (" + dto.uniteCode() + ")");
        return dto;
    }

    @DeleteMapping("/articles/{id}/conversions/{idConversion}")
    public void supprimerConversion(@PathVariable Integer id,
                                    @PathVariable Integer idConversion,
                                    HttpSession session, HttpServletRequest request) {
        Acces.exiger(session, ROLES_ECRITURE);
        service.supprimerConversion(id, idConversion);
        AuditContext.annoter(request, "ARTICLE_CONVERSION", idConversion,
                "Suppression conversion #" + idConversion + " de l'article #" + id);
    }

    // --- Options employés sans données RH sensibles (RG-DRT-A05) ---

    @GetMapping("/employes-options")
    public List<ArticleReferentielService.EmployeOptionDto> employesOptions(
            @RequestParam(required = false) String q, HttpSession session) {
        Acces.exiger(session, ROLES_LECTURE);
        return service.listerEmployesOptions(q);
    }
}
