package s5.itu.projetgestion.service.approvisionnement.socle;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import s5.itu.projetgestion.service.approvisionnement.port.AvoirPort;
import s5.itu.projetgestion.service.approvisionnement.port.CompteurReferenceService;

/**
 * Implémentation provisoire du contrat C7 (côté P5) : crée l'avoir QUANTITE d'un bon de retour suite = AVOIR,
 * une ligne par ligne retournée, valorisée au prix et au taux de TVA de la ligne de BC (RG-RET-04).
 * À supprimer quand l'AvoirService de P5 fournit sa propre implémentation de {@link AvoirPort}.
 */
@Service
@ConditionalOnMissingBean(AvoirPort.class)
@Transactional
public class AvoirPortJdbc implements AvoirPort {

    private static final BigDecimal CENT = new BigDecimal("100");

    private final JdbcTemplate jdbc;
    private final CompteurReferenceService compteur;

    public AvoirPortJdbc(JdbcTemplate jdbc, CompteurReferenceService compteur) {
        this.jdbc = jdbc;
        this.compteur = compteur;
    }

    @Override
    public Integer creerDepuisRetour(Integer idBonRetour, Integer idUser) {
        List<Map<String, Object>> br = jdbc.queryForList(
                "SELECT id, reference, id_tiers, suite FROM bon_retour WHERE id = ? FOR UPDATE", idBonRetour);
        if (br.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Bon de retour introuvable : #" + idBonRetour);
        }
        if (!"AVOIR".equals(br.get(0).get("suite"))) {
            throw new IllegalStateException("Le bon de retour " + br.get(0).get("reference") + " n'attend pas d'avoir.");
        }
        List<Integer> existant = jdbc.queryForList(
                "SELECT id FROM avoir_fournisseur WHERE id_bon_retour = ? AND etat <> 'ANNULE' ORDER BY id",
                Integer.class, idBonRetour);
        if (!existant.isEmpty()) return existant.get(0);

        List<Map<String, Object>> lignes = jdbc.queryForList("""
                SELECT rl.id_bc_ligne, brl.quantite, bcl.prix_unitaire_ht, bcl.taux_tva
                FROM bon_retour_ligne brl
                JOIN reception_ligne rl ON rl.id = brl.id_reception_ligne
                JOIN bon_commande_ligne bcl ON bcl.id = rl.id_bc_ligne
                WHERE brl.id_bon_retour = ? ORDER BY brl.id""", idBonRetour);
        if (lignes.isEmpty()) {
            throw new IllegalStateException("Le bon de retour " + br.get(0).get("reference") + " n'a aucune ligne.");
        }
        BigDecimal totalHt = BigDecimal.ZERO;
        BigDecimal totalTva = BigDecimal.ZERO;
        for (Map<String, Object> l : lignes) {
            BigDecimal ht = montantHt(l);
            totalHt = totalHt.add(ht);
            totalTva = totalTva.add(ht.multiply((BigDecimal) l.get("taux_tva")).divide(CENT, 2, RoundingMode.HALF_UP));
        }
        Integer idAvoir = jdbc.queryForObject("""
                INSERT INTO avoir_fournisseur (reference, id_tiers, type_avoir, id_bon_retour, montant_ht, montant_tva,
                                               montant_ttc, etat, id_user)
                VALUES (?, ?, 'QUANTITE', ?, ?, ?, ?, 'NON_IMPUTE', ?) RETURNING id""", Integer.class,
                compteur.suivant("AV"), br.get(0).get("id_tiers"), idBonRetour, totalHt, totalTva,
                totalHt.add(totalTva), idUser);
        for (Map<String, Object> l : lignes) {
            jdbc.update("""
                    INSERT INTO avoir_fournisseur_ligne (id_avoir, id_bc_ligne, qte, prix_unitaire_ht, taux_tva, montant_ht)
                    VALUES (?, ?, ?, ?, ?, ?)""", idAvoir, l.get("id_bc_ligne"), l.get("quantite"),
                    l.get("prix_unitaire_ht"), l.get("taux_tva"), montantHt(l));
        }
        return idAvoir;
    }

    private static BigDecimal montantHt(Map<String, Object> l) {
        return ((BigDecimal) l.get("quantite")).multiply((BigDecimal) l.get("prix_unitaire_ht"))
                .setScale(2, RoundingMode.HALF_UP);
    }
}
