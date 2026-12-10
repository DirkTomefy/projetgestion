package s5.itu.projetgestion.service.approvisionnement.stock;

import java.math.BigDecimal;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import s5.itu.projetgestion.service.approvisionnement.port.ReferentielLookupPort;
import s5.itu.projetgestion.service.approvisionnement.port.StockService;

/**
 * Mouvements de stock manuels (P5, sprint 2) : transfert entre emplacements et mise au rebut.
 * Ils ne viennent d'aucun document (DA, réception, retour) : le motif écrit est leur seule justification
 * et il est obligatoire (RG-STK-01..08). Les calculs (CUMP, stock négatif 409, quarantaine sans valeur)
 * restent dans le moteur C2.
 */
@Service
@Transactional
public class MouvementManuelService {

    static final int MOTIF_MIN = 5;
    private static final String DISPONIBLE = "DISPONIBLE";
    private static final String QUARANTAINE = "QUARANTAINE";

    private final StockService stock;
    private final ReferentielLookupPort referentiel;

    public MouvementManuelService(StockService stock, ReferentielLookupPort referentiel) {
        this.stock = stock;
        this.referentiel = referentiel;
    }

    public record TransfertRequest(Integer idArticle, Integer idEmplacementSource, Integer idEmplacementDestination,
                                   Integer idLot, BigDecimal quantite, String motif) {}

    public record RebutRequest(Integer idArticle, Integer idEmplacementSource, Integer idLot,
                               BigDecimal quantite, String motif) {}

    /**
     * Transfert depuis un emplacement DISPONIBLE vers un emplacement DISPONIBLE (même dépôt ou autre dépôt)
     * ou QUARANTAINE. La sortie de quarantaine vers le stock disponible n'est pas un transfert libre :
     * elle passe par la requalification sur la réception (RG-REC-08), qui fixe le coût au prix du BC.
     */
    public Integer transferer(TransfertRequest req, Integer idUser) {
        if (req == null) throw new IllegalArgumentException("Données du transfert manquantes.");
        String motif = exigerMotif(req.motif());
        ReferentielLookupPort.EmplacementInfoDto src = lireEmplacement(req.idEmplacementSource(), "de départ");
        ReferentielLookupPort.EmplacementInfoDto dest = lireEmplacement(req.idEmplacementDestination(), "d'arrivée");
        if (QUARANTAINE.equals(src.type()) && DISPONIBLE.equals(dest.type())) {
            throw new IllegalArgumentException(
                    "La remise en stock disponible d'un article en quarantaine se fait par requalification sur la réception (RG-REC-08).");
        }
        if (!DISPONIBLE.equals(src.type())) {
            throw new IllegalArgumentException("Un transfert part d'un emplacement Disponible (emplacement de départ : " + src.type() + ").");
        }
        if (!DISPONIBLE.equals(dest.type()) && !QUARANTAINE.equals(dest.type())) {
            throw new IllegalArgumentException(
                    "Un transfert arrive dans un emplacement Disponible ou Quarantaine ; pour détruire, utilisez la mise au rebut.");
        }
        return stock.transferer(new StockService.TransfertStockCmd(
                req.idArticle(), src.id(), dest.id(), req.idLot(), req.quantite(), null,
                "TRANSFERT", 0, motif, idUser));
    }

    /** Mise au rebut depuis un emplacement DISPONIBLE (perte valorisée au CUMP) ou QUARANTAINE (valeur nulle). */
    public Integer mettreAuRebut(RebutRequest req, Integer idUser) {
        if (req == null) throw new IllegalArgumentException("Données de la mise au rebut manquantes.");
        String motif = exigerMotif(req.motif());
        ReferentielLookupPort.EmplacementInfoDto src = lireEmplacement(req.idEmplacementSource(), "de départ");
        if (!DISPONIBLE.equals(src.type()) && !QUARANTAINE.equals(src.type())) {
            throw new IllegalArgumentException("La mise au rebut part d'un emplacement Disponible ou Quarantaine.");
        }
        return stock.enregistrerSortie(new StockService.SortieStockCmd(
                "REBUT", req.idArticle(), src.id(), req.idLot(), req.quantite(),
                "REBUT", 0, motif, idUser));
    }

    private static String exigerMotif(String motif) {
        String m = motif == null ? "" : motif.trim();
        if (m.length() < MOTIF_MIN) {
            throw new IllegalArgumentException("Le motif est obligatoire (" + MOTIF_MIN + " caractères minimum).");
        }
        return m;
    }

    private ReferentielLookupPort.EmplacementInfoDto lireEmplacement(Integer id, String role) {
        if (id == null) throw new IllegalArgumentException("L'emplacement " + role + " est obligatoire.");
        ReferentielLookupPort.EmplacementInfoDto e = referentiel.lireEmplacement(id);
        if (e == null) throw new IllegalArgumentException("Emplacement " + role + " introuvable : " + id);
        return e;
    }
}
