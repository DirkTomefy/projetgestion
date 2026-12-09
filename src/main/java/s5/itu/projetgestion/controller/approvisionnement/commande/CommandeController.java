package s5.itu.projetgestion.controller.approvisionnement.commande;

import jakarta.servlet.http.HttpSession;
import org.springframework.web.bind.annotation.*;
import s5.itu.projetgestion.config.Acces;
import s5.itu.projetgestion.service.approvisionnement.commande.CommandeLectureService;

/** Bloc A3 — bons de commande, lecture seule au sprint 1 (P4). */
@RestController
@RequestMapping("/api/appro/commandes")
public class CommandeController {

    private static final String[] ROLES_LECTURE = {
            Acces.ACHETEUR, Acces.RESPONSABLE_APPRO, Acces.MAGASINIER, Acces.CONTROLEUR_QUALITE,
            Acces.FINANCE, Acces.DG, Acces.ADMIN
    };

    private final CommandeLectureService service;

    public CommandeController(CommandeLectureService service) {
        this.service = service;
    }

    @GetMapping
    public CommandeLectureService.PageBcDto lister(@RequestParam(required = false) String etat,
                                                   @RequestParam(required = false) String q,
                                                   @RequestParam(defaultValue = "0") int page,
                                                   @RequestParam(defaultValue = "20") int size,
                                                   HttpSession session) {
        Acces.exiger(session, ROLES_LECTURE);
        return service.lister(etat, q, page, size);
    }

    @GetMapping("/{id:\\d+}")
    public CommandeLectureService.BcFicheDto fiche(@PathVariable Integer id, HttpSession session) {
        Acces.exiger(session, ROLES_LECTURE);
        return service.fiche(id);
    }
}
