package s5.itu.projetgestion.controller.approvisionnement.socle;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpSession;
import s5.itu.projetgestion.config.Acces;
import s5.itu.projetgestion.service.approvisionnement.socle.ApproAccueilService;

/** Compteurs « à faire » Approvisionnement de l'accueil : tout utilisateur connecté (le service filtre par acteur). */
@RestController
public class ApproAccueilController {

    private final ApproAccueilService service;

    public ApproAccueilController(ApproAccueilService service) {
        this.service = service;
    }

    @GetMapping("/api/appro/accueil/compteurs")
    public List<ApproAccueilService.CompteurDto> compteurs(HttpSession session) {
        return service.compteurs(Acces.connecte(session));
    }
}
