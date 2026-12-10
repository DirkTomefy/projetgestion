package s5.itu.projetgestion.controller.approvisionnement.commande;

import jakarta.servlet.http.HttpSession;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import s5.itu.projetgestion.config.Acces;
import s5.itu.projetgestion.service.approvisionnement.commande.ServiceAchatService;

/** Historique des services achetés (pendant de l'état des stocks pour les services). */
@RestController
@RequestMapping("/api/appro/services-achetes")
public class ServiceAchatController {

    /** Mêmes lecteurs que les bons de commande : service Appro, Finance et direction. */
    private static final String[] ROLES_LECTURE = {
            Acces.ACHETEUR, Acces.RESPONSABLE_APPRO, Acces.MAGASINIER, Acces.CONTROLEUR_QUALITE,
            Acces.FINANCE, Acces.DG, Acces.ADMIN
    };

    private final ServiceAchatService service;

    public ServiceAchatController(ServiceAchatService service) {
        this.service = service;
    }

    @GetMapping
    public ServiceAchatService.PageAchatServiceDto historique(@RequestParam(required = false) Integer idArticle,
                                                              @RequestParam(required = false) Integer exercice,
                                                              @RequestParam(required = false) Integer idTiers,
                                                              @RequestParam(required = false) String q,
                                                              @RequestParam(defaultValue = "0") int page,
                                                              @RequestParam(defaultValue = "20") int size,
                                                              HttpSession session) {
        Acces.exiger(session, ROLES_LECTURE);
        return service.historique(idArticle, exercice, idTiers, q, page, size);
    }
}
