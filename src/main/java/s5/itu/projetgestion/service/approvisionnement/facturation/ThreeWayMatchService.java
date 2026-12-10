package s5.itu.projetgestion.service.approvisionnement.facturation;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import s5.itu.projetgestion.service.approvisionnement.port.CommandeFacturationPort;
import s5.itu.projetgestion.service.approvisionnement.port.CommandeFacturationPort.BcLigneInfoDto;
import s5.itu.projetgestion.service.approvisionnement.port.PolitiqueApproService;

/**
 * Bloc A4 — P5 : rapprochement 3 pièces BC / réception / facture (RG-FAC-04, RG-FAC-08).
 * <ul>
 *   <li>ligne ARTICLE : |PU_facture − PU_BC| / PU_BC ≤ tolerance_prix_pct (2 %) ET
 *       qte_facturee_cumulee + qte_nette ≤ qte_acceptee_cumulee × (1 + tolerance_qte_facture_pct (0 %)) ;
 *       qte_nette = qte facturée − quantités des avoirs QUANTITE déjà imputés sur cette facture ;</li>
 *   <li>ligne FRAIS : frais déjà facturés (factures validées du même BC) + montant de la ligne
 *       ≤ frais_annexes_ht du BC × (1 + tolerance_prix_pct) ;</li>
 *   <li>une seule ligne hors tolérance suffit à bloquer la facture.</li>
 * </ul>
 * Les règles sont des fonctions pures, testables sans base ; {@link #rapprocher} lit les données et les applique.
 */
@Service
@Transactional(readOnly = true)
public class ThreeWayMatchService {

    public static final String CLE_TOL_PRIX = "tolerance_prix_pct";
    public static final String CLE_TOL_QTE = "tolerance_qte_facture_pct";
    private static final BigDecimal CENT = new BigDecimal("100");

    private final JdbcTemplate jdbc;
    private final CommandeFacturationPort commande;
    private final PolitiqueApproService politique;

    public ThreeWayMatchService(JdbcTemplate jdbc, CommandeFacturationPort commande, PolitiqueApproService politique) {
        this.jdbc = jdbc;
        this.commande = commande;
        this.politique = politique;
    }

    public enum TypeEcart { ECART_PRIX, ECART_QUANTITE, ECART_PRIX_ET_QTE, AUTRE }

    /** Écart détecté sur une ligne ; ecartPrix en fraction (0.0300 = 3 %), ecartQte en unités d'achat. */
    public record Ecart(Integer idLigneFacture, Integer idBcLigne, TypeEcart type, BigDecimal ecartPrix,
                        BigDecimal ecartQte, String message) {}

    public record Tolerances(BigDecimal prixPct, BigDecimal qtePct) {}

    // ------------------------------------------------------------------ Règles pures

    /** |PU_f − PU_bc| / PU_bc (fraction, échelle 4) ; PU_bc = 0 → 0 si PU_f = 0, sinon 1 (100 %). */
    public static BigDecimal ecartPrixRelatif(BigDecimal puFacture, BigDecimal puBc) {
        if (puBc.signum() == 0) return puFacture.signum() == 0 ? BigDecimal.ZERO.setScale(4) : BigDecimal.ONE.setScale(4);
        return puFacture.subtract(puBc).abs().divide(puBc, 4, RoundingMode.HALF_UP);
    }

    public static boolean prixDansTolerance(BigDecimal puFacture, BigDecimal puBc, BigDecimal tolPct) {
        BigDecimal tol = tolPct.divide(CENT, 6, RoundingMode.HALF_UP);
        if (puBc.signum() == 0) return puFacture.signum() == 0;
        // comparaison exacte (sans arrondi de l'écart) : |PU_f − PU_bc| ≤ PU_bc × tol
        return puFacture.subtract(puBc).abs().compareTo(puBc.multiply(tol)) <= 0;
    }

    /** Quantité facturable restante = qte_acceptee_cumulee × (1 + tol) − qte_facturee_cumulee (peut être négative). */
    public static BigDecimal qteFacturableRestante(BigDecimal accepteeCumulee, BigDecimal factureeCumulee, BigDecimal tolPct) {
        BigDecimal plafond = accepteeCumulee.multiply(BigDecimal.ONE.add(tolPct.divide(CENT, 6, RoundingMode.HALF_UP)));
        return plafond.subtract(factureeCumulee).setScale(4, RoundingMode.HALF_UP);
    }

    public static boolean qteDansTolerance(BigDecimal qteNette, BigDecimal accepteeCumulee, BigDecimal factureeCumulee,
                                           BigDecimal tolPct) {
        return qteNette.compareTo(qteFacturableRestante(accepteeCumulee, factureeCumulee, tolPct)) <= 0;
    }

    /** FRAIS : déjà facturé + ligne ≤ frais_annexes_ht du BC × (1 + tol_prix). */
    public static boolean fraisDansTolerance(BigDecimal fraisDejaFactures, BigDecimal montantLigne,
                                             BigDecimal fraisAnnexesBc, BigDecimal tolPrixPct) {
        BigDecimal plafond = fraisAnnexesBc.multiply(BigDecimal.ONE.add(tolPrixPct.divide(CENT, 6, RoundingMode.HALF_UP)));
        return fraisDejaFactures.add(montantLigne).compareTo(plafond) <= 0;
    }

    // ------------------------------------------------------------------ Rapprochement d'une facture

    public Tolerances tolerances() {
        return new Tolerances(politique.getDecimal(CLE_TOL_PRIX, new BigDecimal("2")),
                politique.getDecimal(CLE_TOL_QTE, BigDecimal.ZERO));
    }

    /** Écarts de la facture (liste vide = conforme). Les lignes de BC doivent avoir été verrouillées par l'appelant. */
    public List<Ecart> rapprocher(Integer idFacture) {
        Tolerances tol = tolerances();
        Map<String, Object> f = jdbc.queryForMap("SELECT id_bc FROM facture_fournisseur WHERE id = ?", idFacture);
        Integer idBc = (Integer) f.get("id_bc");
        Map<Integer, BigDecimal> avoirsQte = quantitesAvoirsImputees(idFacture);
        List<Map<String, Object>> lignes = jdbc.queryForList("""
                SELECT id, type_ligne, id_bc_ligne, qte, prix_unitaire_ht, montant_ht, libelle
                FROM facture_fournisseur_ligne WHERE id_facture = ? ORDER BY id""", idFacture);

        List<Ecart> ecarts = new ArrayList<>();
        Map<Integer, BigDecimal> qteParLigneBc = new HashMap<>();
        BigDecimal fraisFacture = BigDecimal.ZERO;
        for (Map<String, Object> l : lignes) {
            if ("FRAIS".equals(l.get("type_ligne"))) {
                fraisFacture = fraisFacture.add((BigDecimal) l.get("montant_ht"));
                continue;
            }
            Integer idBcLigne = (Integer) l.get("id_bc_ligne");
            qteParLigneBc.merge(idBcLigne, (BigDecimal) l.get("qte"), BigDecimal::add);
        }
        // Prix : ligne par ligne ; quantité : cumul des lignes de la facture sur une même ligne de BC
        Map<Integer, Boolean> qteKo = new HashMap<>();
        Map<Integer, BigDecimal> ecartQteParLigneBc = new HashMap<>();
        for (Map.Entry<Integer, BigDecimal> e : qteParLigneBc.entrySet()) {
            BcLigneInfoDto bcl = commande.lireLigne(e.getKey());
            BigDecimal nette = e.getValue().subtract(avoirsQte.getOrDefault(e.getKey(), BigDecimal.ZERO)).max(BigDecimal.ZERO);
            boolean ok = qteDansTolerance(nette, bcl.qteAccepteeCumulee(), bcl.qteFactureeCumulee(), tol.qtePct());
            qteKo.put(e.getKey(), !ok);
            if (!ok) {
                ecartQteParLigneBc.put(e.getKey(), nette.subtract(
                        qteFacturableRestante(bcl.qteAccepteeCumulee(), bcl.qteFactureeCumulee(), tol.qtePct())));
            }
        }
        Map<Integer, Boolean> qteSignalee = new HashMap<>();
        for (Map<String, Object> l : lignes) {
            if ("FRAIS".equals(l.get("type_ligne"))) continue;
            Integer idLigne = (Integer) l.get("id");
            Integer idBcLigne = (Integer) l.get("id_bc_ligne");
            BcLigneInfoDto bcl = commande.lireLigne(idBcLigne);
            BigDecimal pu = (BigDecimal) l.get("prix_unitaire_ht");
            boolean prixKo = !prixDansTolerance(pu, bcl.prixUnitaireHt(), tol.prixPct());
            boolean qKo = qteKo.get(idBcLigne) && qteSignalee.putIfAbsent(idBcLigne, true) == null;
            if (!prixKo && !qKo) continue;
            TypeEcart type = prixKo && qKo ? TypeEcart.ECART_PRIX_ET_QTE : prixKo ? TypeEcart.ECART_PRIX : TypeEcart.ECART_QUANTITE;
            List<String> msg = new ArrayList<>();
            if (prixKo) {
                msg.add("prix " + pu.toPlainString() + " vs BC " + bcl.prixUnitaireHt().toPlainString() + " (écart "
                        + ecartPrixRelatif(pu, bcl.prixUnitaireHt()).multiply(CENT).setScale(2, RoundingMode.HALF_UP)
                        + " % > " + tol.prixPct().stripTrailingZeros().toPlainString() + " %)");
            }
            if (qKo) {
                msg.add("quantité facturée au-delà de l'accepté de " + ecartQteParLigneBc.get(idBcLigne).stripTrailingZeros().toPlainString());
            }
            ecarts.add(new Ecart(idLigne, idBcLigne, type, prixKo ? ecartPrixRelatif(pu, bcl.prixUnitaireHt()) : null,
                    qKo ? ecartQteParLigneBc.get(idBcLigne) : null, String.join(" ; ", msg)));
        }
        if (fraisFacture.signum() > 0) {
            BigDecimal fraisBc = jdbc.queryForObject("SELECT frais_annexes_ht FROM bon_commande WHERE id = ?", BigDecimal.class, idBc);
            BigDecimal deja = jdbc.queryForObject("""
                    SELECT COALESCE(SUM(l.montant_ht), 0) FROM facture_fournisseur_ligne l
                    JOIN facture_fournisseur f ON f.id = l.id_facture
                    WHERE f.id_bc = ? AND f.id <> ? AND l.type_ligne = 'FRAIS'
                      AND f.etat IN ('VALIDEE_A_PAYER', 'PARTIELLEMENT_PAYEE', 'SOLDEE')""",
                    BigDecimal.class, idBc, idFacture);
            if (!fraisDansTolerance(deja, fraisFacture, fraisBc, tol.prixPct())) {
                Integer idLigneFrais = lignes.stream().filter(l -> "FRAIS".equals(l.get("type_ligne")))
                        .map(l -> (Integer) l.get("id")).findFirst().orElse(null);
                ecarts.add(new Ecart(idLigneFrais, null, TypeEcart.AUTRE, null, null,
                        "Frais annexes facturés " + deja.add(fraisFacture).toPlainString() + " Ar HT > prévus au BC "
                                + fraisBc.toPlainString() + " Ar HT (+" + tol.prixPct().stripTrailingZeros().toPlainString() + " %)"));
            }
        }
        return ecarts;
    }

    /** Σ quantités des avoirs QUANTITE imputés sur la facture, par ligne de BC. */
    public Map<Integer, BigDecimal> quantitesAvoirsImputees(Integer idFacture) {
        Map<Integer, BigDecimal> res = new HashMap<>();
        jdbc.query("""
                SELECT al.id_bc_ligne, SUM(al.qte) FROM avoir_affectation aa
                JOIN avoir_fournisseur a ON a.id = aa.id_avoir
                JOIN avoir_fournisseur_ligne al ON al.id_avoir = a.id
                WHERE aa.id_facture = ? AND a.type_avoir = 'QUANTITE' AND a.etat <> 'ANNULE' AND al.id_bc_ligne IS NOT NULL
                GROUP BY al.id_bc_ligne""", rs -> { res.put(rs.getInt(1), rs.getBigDecimal(2)); }, idFacture);
        return res;
    }
}
