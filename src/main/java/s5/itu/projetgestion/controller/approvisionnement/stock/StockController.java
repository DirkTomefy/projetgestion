package s5.itu.projetgestion.controller.approvisionnement.stock;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.math.BigDecimal;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import s5.itu.projetgestion.config.Acces;
import s5.itu.projetgestion.config.AuditContext;
import s5.itu.projetgestion.dto.auth.SessionUser;
import s5.itu.projetgestion.service.approvisionnement.port.StockService;
import s5.itu.projetgestion.service.approvisionnement.stock.MouvementManuelService;
import s5.itu.projetgestion.service.approvisionnement.stock.StockServiceImpl;

/**
 * Bloc A5 — Moteur de stock (P5) : consultation de l'état, du disponible net et du journal des mouvements.
 * Les mouvements métier (sortie sur DA, réception, retour, inventaire) passent par les services des autres
 * domaines via le contrat C2 ; sont exposés ici la reprise de stock initial (ENTREE_INITIALE) et les mouvements
 * manuels motivés : transfert et mise au rebut.
 */
@RestController
@RequestMapping("/api/appro")
public class StockController {

    private static final String[] ROLES_LECTURE = {
            Acces.MAGASINIER, Acces.CONTROLEUR_QUALITE, Acces.ACHETEUR, Acces.RESPONSABLE_APPRO,
            Acces.FINANCE, Acces.DG, Acces.ADMIN
    };
    private static final String[] ROLES_STOCK_INITIAL = {Acces.ADMIN, Acces.RESPONSABLE_APPRO};
    /** Mouvements physiques manuels : le magasinier qui déplace ou détruit, le Responsable Appro qui supervise. */
    private static final String[] ROLES_MOUVEMENT_MANUEL = {Acces.MAGASINIER, Acces.RESPONSABLE_APPRO};

    private final StockServiceImpl stockService;
    private final MouvementManuelService mouvementManuel;

    public StockController(StockServiceImpl stockService, MouvementManuelService mouvementManuel) {
        this.stockService = stockService;
        this.mouvementManuel = mouvementManuel;
    }

    public record EntreeInitialeRequest(Integer idArticle, Integer idEmplacement, BigDecimal quantite,
                                        BigDecimal coutUnitaire, String motif) {}

    @GetMapping("/stocks")
    public List<StockServiceImpl.StockEtatLigneDto> etat(@RequestParam(required = false) Integer idDepot,
                                                         @RequestParam(required = false) Integer idArticle,
                                                         @RequestParam(required = false) String q,
                                                         HttpSession session) {
        Acces.exiger(session, ROLES_LECTURE);
        return stockService.listerEtatStock(idDepot, idArticle, q);
    }

    @GetMapping("/stocks/options")
    public StockServiceImpl.OptionsStockDto options(HttpSession session) {
        Acces.exiger(session, ROLES_LECTURE);
        return stockService.listerOptionsReferentiels();
    }

    /** Disponible temps réel (physique, réservé, net, quarantaine, CUMP) — utilisé par les écrans DA (RG-DA-05). */
    @GetMapping("/stocks/disponible")
    public StockService.StockDisponibleDto disponible(@RequestParam Integer idArticle, @RequestParam Integer idDepot,
                                                      HttpSession session) {
        Acces.connecte(session);
        return stockService.getStockNetDisponible(idArticle, idDepot);
    }

    @PostMapping("/stocks/entree-initiale")
    public ResponseEntity<Integer> entreeInitiale(@RequestBody EntreeInitialeRequest req,
                                                  HttpSession session, HttpServletRequest request) {
        SessionUser su = Acces.exiger(session, ROLES_STOCK_INITIAL);
        if (req == null) throw new IllegalArgumentException("Données de stock initial manquantes.");
        if (req.motif() == null || req.motif().isBlank()) {
            throw new IllegalArgumentException("Le motif de la reprise de stock initial est obligatoire.");
        }
        Integer idMvt = stockService.enregistrerEntree(new StockService.EntreeStockCmd(
                "ENTREE_INITIALE", req.idArticle(), req.idEmplacement(), null,
                req.quantite(), req.coutUnitaire(), "STOCK_INITIAL",
                req.idArticle(), // convention v1.5 : id_origine = id_article pour une reprise
                req.motif().trim(), su.getId()));
        AuditContext.annoter(request, "MOUVEMENT_STOCK", idMvt, "Reprise de stock initial article #" + req.idArticle());
        return ResponseEntity.status(HttpStatus.CREATED).body(idMvt);
    }

    @PostMapping("/stocks/transfert")
    public ResponseEntity<Integer> transfert(@RequestBody MouvementManuelService.TransfertRequest req,
                                             HttpSession session, HttpServletRequest request) {
        SessionUser su = Acces.exiger(session, ROLES_MOUVEMENT_MANUEL);
        Integer idMvt = mouvementManuel.transferer(req, su.getId());
        AuditContext.annoter(request, "MOUVEMENT_STOCK", idMvt, "Transfert de stock article #" + req.idArticle());
        return ResponseEntity.status(HttpStatus.CREATED).body(idMvt);
    }

    @PostMapping("/stocks/rebut")
    public ResponseEntity<Integer> rebut(@RequestBody MouvementManuelService.RebutRequest req,
                                         HttpSession session, HttpServletRequest request) {
        SessionUser su = Acces.exiger(session, ROLES_MOUVEMENT_MANUEL);
        Integer idMvt = mouvementManuel.mettreAuRebut(req, su.getId());
        AuditContext.annoter(request, "MOUVEMENT_STOCK", idMvt, "Mise au rebut article #" + req.idArticle());
        return ResponseEntity.status(HttpStatus.CREATED).body(idMvt);
    }

    @GetMapping("/mouvements")
    public StockServiceImpl.PageMouvementsDto mouvements(@RequestParam(required = false) Integer idArticle,
                                                         @RequestParam(required = false) String type,
                                                         @RequestParam(defaultValue = "0") int page,
                                                         @RequestParam(defaultValue = "20") int size,
                                                         HttpSession session) {
        Acces.exiger(session, ROLES_LECTURE);
        return stockService.listerMouvements(idArticle, type, page, size);
    }
}
