package s5.itu.projetgestion.service.approvisionnement.commande;

import java.math.BigDecimal;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import s5.itu.projetgestion.repository.approvisionnement.reception.ReceptionRepository;
import s5.itu.projetgestion.service.approvisionnement.port.CommandeFacturationPort;

/**
 * Contrat C4 (P4 → P5) : lecture des lignes de BC, cumul facturé (dans l'unité d'achat du BC) et séparation
 * réception / déblocage de litige (RG-DRT-A02 n°2).
 */
@Service
@Transactional
public class CommandeFacturationPortImpl implements CommandeFacturationPort {

    private final JdbcTemplate jdbc;
    private final ReceptionRepository receptionRepo;

    public CommandeFacturationPortImpl(JdbcTemplate jdbc, ReceptionRepository receptionRepo) {
        this.jdbc = jdbc;
        this.receptionRepo = receptionRepo;
    }

    @Override
    @Transactional(readOnly = true)
    public BcLigneInfoDto lireLigne(Integer idBcLigne) {
        List<BcLigneInfoDto> r = jdbc.query("""
                SELECT l.id_bc, l.id, l.id_article, l.prix_unitaire_ht, l.taux_tva, l.qte_commandee,
                       l.qte_acceptee_cumulee, l.qte_facturee_cumulee, bc.frais_annexes_ht,
                       (a.categorie = 'SERVICE') AS est_service
                FROM bon_commande_ligne l
                JOIN bon_commande bc ON bc.id = l.id_bc
                JOIN article a ON a.id = l.id_article
                WHERE l.id = ?""", (rs, i) -> new BcLigneInfoDto(rs.getInt("id_bc"), rs.getInt("id"),
                rs.getInt("id_article"), rs.getBigDecimal("prix_unitaire_ht"), rs.getBigDecimal("taux_tva"),
                rs.getBigDecimal("qte_commandee"), rs.getBigDecimal("qte_acceptee_cumulee"),
                rs.getBigDecimal("qte_facturee_cumulee"), rs.getBigDecimal("frais_annexes_ht"),
                rs.getBoolean("est_service")), idBcLigne);
        if (r.isEmpty()) throw new IllegalArgumentException("Ligne de BC introuvable : #" + idBcLigne);
        return r.get(0);
    }

    @Override
    public void ajouterQuantiteFacturee(Integer idBcLigne, BigDecimal qteNette) {
        if (qteNette == null || qteNette.signum() < 0) {
            throw new IllegalArgumentException("La quantité facturée nette doit être positive ou nulle.");
        }
        if (qteNette.signum() == 0) return;
        int n = jdbc.update("""
                UPDATE bon_commande_ligne SET qte_facturee_cumulee = qte_facturee_cumulee + ?, version = version + 1
                WHERE id = ?""", qteNette, idBcLigne);
        if (n == 0) throw new IllegalArgumentException("Ligne de BC introuvable : #" + idBcLigne);
    }

    @Override
    public void retirerQuantiteFacturee(Integer idBcLigne, BigDecimal qte) {
        if (qte == null || qte.signum() < 0) throw new IllegalArgumentException("La quantité retirée doit être positive.");
        if (qte.signum() == 0) return;
        int n = jdbc.update("""
                UPDATE bon_commande_ligne SET qte_facturee_cumulee = qte_facturee_cumulee - ?, version = version + 1
                WHERE id = ? AND qte_facturee_cumulee >= ?""", qte, idBcLigne, qte);
        if (n == 0) {
            throw new IllegalStateException("Impossible de retirer " + qte.stripTrailingZeros().toPlainString()
                    + " du cumul facturé de la ligne de BC #" + idBcLigne + " (cumul insuffisant).");
        }
    }

    @Override
    @Transactional(readOnly = true)
    public boolean aValideReceptionSurBc(Integer idBc, Integer idUser) {
        return receptionRepo.existsReceptionValideeParUtilisateur(idBc, idUser);
    }
}
