package s5.itu.projetgestion.service.approvisionnement.reception;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import s5.itu.projetgestion.config.Acces;
import s5.itu.projetgestion.dto.auth.SessionUser;
import s5.itu.projetgestion.model.approvisionnement.reception.Reception;
import s5.itu.projetgestion.service.approvisionnement.port.PolitiqueApproService;

/** Bloc A3 — lecture des réceptions (liste, fiche avec actions, préparation depuis un BC). */
@Service
@Transactional(readOnly = true)
public class ReceptionLectureService {

    private final JdbcTemplate jdbc;
    private final PolitiqueApproService politique;

    public ReceptionLectureService(JdbcTemplate jdbc, PolitiqueApproService politique) {
        this.jdbc = jdbc;
        this.politique = politique;
    }

    public record ReceptionResumeDto(Integer id, String reference, Integer idBc, String refBc, String fournisseur,
                                     String numBl, LocalDate dateReception, String etat, String magasinier,
                                     String depot) {}

    public record PageDto(List<ReceptionResumeDto> content, int page, int size, long totalElements, int totalPages) {}

    public record ReceptionLigneDto(Integer id, Integer idBcLigne, Integer idArticle, String sku, String article,
                                    String categorie, String tracabilite, String unite, BigDecimal qteCommandee,
                                    BigDecimal qteAccepteeCumuleeBc, BigDecimal reliquatBc, BigDecimal qteBl,
                                    BigDecimal qteRecue, BigDecimal qteAcceptee, BigDecimal qteRefusee,
                                    BigDecimal qteRequalifiee, BigDecimal qteRetournee, BigDecimal qteEnQuarantaine,
                                    boolean manquant, String numeroLot, LocalDate dateExpiration, String numerosSerie,
                                    String motifRefus, BigDecimal prixUnitaireHt) {}

    public record DocumentLieDto(Integer id, String reference, String type, String etat, LocalDateTime date) {}

    public record ActionsReceptionDto(boolean peutModifier, boolean peutSoumettre, boolean peutValider,
                                      boolean peutAnnuler, boolean peutRequalifier, boolean peutReclamer,
                                      boolean peutRetourner) {}

    public record ReceptionFicheDto(Integer id, String reference, Integer idBc, String refBc, String etatBc,
                                    Integer idTiers, String fournisseur, Integer idDepot, String depot, String numBl,
                                    LocalDate dateReception, Integer idDocumentBl, boolean autoriserSurplus,
                                    String motifSurplus, BigDecimal plafondSurplusPct, boolean stockImpacte,
                                    String etat, Integer idMagasinier, String magasinier, Integer idControleurQualite,
                                    String controleurQualite, LocalDateTime dateValidation, Integer version,
                                    List<ReceptionLigneDto> lignes, List<DocumentLieDto> reclamations,
                                    List<DocumentLieDto> retours, ActionsReceptionDto actions) {}

    public record LignePreparationDto(Integer idBcLigne, Integer idArticle, String sku, String article,
                                      String categorie, String tracabilite, String unite, BigDecimal qteCommandee,
                                      BigDecimal qteAccepteeCumulee, BigDecimal reliquat, BigDecimal prixUnitaireHt) {}

    public record PreparationDto(Integer idBc, String refBc, String etatBc, String fournisseur, Integer idDepot,
                                 String depot, BigDecimal plafondSurplusPct, List<LignePreparationDto> lignes) {}

    private static final String FROM_LISTE = """
            FROM reception r
            JOIN bon_commande bc ON bc.id = r.id_bc
            JOIN tiers t ON t.id = bc.id_tiers
            JOIN depot d ON d.id = r.id_depot
            JOIN "user" um ON um.id = r.id_magasinier
            """;

    public PageDto lister(String etat, Integer idBc, String q, int page, int size) {
        int p = Math.max(0, page);
        int s = Math.min(Math.max(1, size), 100);
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        List<Object> args = new ArrayList<>();
        if (etat != null && !etat.isBlank()) { where.append(" AND r.etat = ?"); args.add(etat.trim()); }
        if (idBc != null) { where.append(" AND r.id_bc = ?"); args.add(idBc); }
        if (q != null && !q.isBlank()) {
            where.append(" AND (r.reference ILIKE ? OR r.num_bl ILIKE ? OR bc.reference ILIKE ? OR t.raison_sociale ILIKE ?)");
            String m = "%" + q.trim() + "%";
            args.add(m); args.add(m); args.add(m); args.add(m);
        }
        Long total = jdbc.queryForObject("SELECT COUNT(*) " + FROM_LISTE + where, Long.class, args.toArray());
        List<Object> a2 = new ArrayList<>(args);
        a2.add(s);
        a2.add((long) p * s);
        List<ReceptionResumeDto> contenu = jdbc.query("""
                SELECT r.id, r.reference, r.id_bc, bc.reference AS ref_bc, t.raison_sociale, r.num_bl, r.date_reception,
                       r.etat, COALESCE(um.nom_complet, um.login) AS magasinier, d.libelle AS depot
                """ + FROM_LISTE + where + " ORDER BY r.date_reception DESC, r.id DESC LIMIT ? OFFSET ?",
                (rs, i) -> new ReceptionResumeDto(rs.getInt("id"), rs.getString("reference"), rs.getInt("id_bc"),
                        rs.getString("ref_bc"), rs.getString("raison_sociale"), rs.getString("num_bl"),
                        rs.getDate("date_reception").toLocalDate(), rs.getString("etat"), rs.getString("magasinier"),
                        rs.getString("depot")), a2.toArray());
        long tot = total == null ? 0 : total;
        return new PageDto(contenu, p, s, tot, (int) ((tot + s - 1) / s));
    }

    public List<ReceptionResumeDto> parBc(Integer idBc) {
        return lister(null, idBc, null, 0, 100).content();
    }

    public ReceptionFicheDto fiche(Integer id, SessionUser su) {
        List<ReceptionFicheDto> res = jdbc.query("""
                SELECT r.*, bc.reference AS ref_bc, bc.etat AS etat_bc, bc.id_tiers, t.raison_sociale, d.libelle AS depot,
                       COALESCE(um.nom_complet, um.login) AS magasinier, COALESCE(uc.nom_complet, uc.login) AS cq
                FROM reception r
                JOIN bon_commande bc ON bc.id = r.id_bc
                JOIN tiers t ON t.id = bc.id_tiers
                JOIN depot d ON d.id = r.id_depot
                JOIN "user" um ON um.id = r.id_magasinier
                LEFT JOIN "user" uc ON uc.id = r.id_controleur_qualite
                WHERE r.id = ?""", (rs, i) -> {
            java.sql.Timestamp dv = rs.getTimestamp("date_validation");
            return new ReceptionFicheDto(rs.getInt("id"), rs.getString("reference"), rs.getInt("id_bc"),
                    rs.getString("ref_bc"), rs.getString("etat_bc"), rs.getInt("id_tiers"), rs.getString("raison_sociale"),
                    rs.getInt("id_depot"), rs.getString("depot"), rs.getString("num_bl"),
                    rs.getDate("date_reception").toLocalDate(), (Integer) rs.getObject("id_document_bl"),
                    rs.getBoolean("autoriser_surplus"), rs.getString("motif_surplus"), plafondPct(),
                    rs.getBoolean("stock_impacte"), rs.getString("etat"), rs.getInt("id_magasinier"),
                    rs.getString("magasinier"), (Integer) rs.getObject("id_controleur_qualite"), rs.getString("cq"),
                    dv == null ? null : dv.toLocalDateTime(), rs.getInt("version"), List.of(), List.of(), List.of(), null);
        }, id);
        if (res.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Réception introuvable : #" + id);
        ReceptionFicheDto f = res.get(0);

        List<ReceptionLigneDto> lignes = jdbc.query("""
                SELECT rl.*, a.sku, a.libelle, a.categorie, a.tracabilite, u.libelle AS unite, bl.qte_commandee,
                       bl.qte_acceptee_cumulee, bl.prix_unitaire_ht,
                       COALESCE((SELECT SUM(x.quantite) FROM bon_retour_ligne x WHERE x.id_reception_ligne = rl.id), 0) AS retournee
                FROM reception_ligne rl
                JOIN bon_commande_ligne bl ON bl.id = rl.id_bc_ligne
                JOIN article a ON a.id = rl.id_article
                JOIN unite_mesure u ON u.id = rl.id_unite
                WHERE rl.id_reception = ? ORDER BY rl.id""", (rs, i) -> {
            BigDecimal refusee = rs.getBigDecimal("qte_refusee");
            BigDecimal requal = rs.getBigDecimal("qte_requalifiee");
            BigDecimal retournee = rs.getBigDecimal("retournee");
            BigDecimal cmd = rs.getBigDecimal("qte_commandee");
            BigDecimal cumul = rs.getBigDecimal("qte_acceptee_cumulee");
            java.sql.Date exp = rs.getDate("date_expiration");
            return new ReceptionLigneDto(rs.getInt("id"), rs.getInt("id_bc_ligne"), rs.getInt("id_article"),
                    rs.getString("sku"), rs.getString("libelle"), rs.getString("categorie"), rs.getString("tracabilite"),
                    rs.getString("unite"), cmd, cumul, cmd.subtract(cumul).max(BigDecimal.ZERO), rs.getBigDecimal("qte_bl"),
                    rs.getBigDecimal("qte_recue"), rs.getBigDecimal("qte_acceptee"), refusee, requal, retournee,
                    refusee.subtract(requal).subtract(retournee).max(BigDecimal.ZERO),
                    rs.getBigDecimal("qte_bl").compareTo(rs.getBigDecimal("qte_recue")) > 0,
                    rs.getString("numero_lot"), exp == null ? null : exp.toLocalDate(), rs.getString("numeros_serie"),
                    rs.getString("motif_refus"), rs.getBigDecimal("prix_unitaire_ht"));
        }, id);

        List<DocumentLieDto> reclamations = jdbc.query("""
                SELECT id, reference, type, statut, date_creation FROM reclamation_fournisseur
                WHERE id_reception = ? ORDER BY date_creation DESC, id DESC""",
                (rs, i) -> new DocumentLieDto(rs.getInt(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getTimestamp(5).toLocalDateTime()), id);
        List<DocumentLieDto> retours = jdbc.query("""
                SELECT id, reference, suite, etat, date_retour FROM bon_retour
                WHERE id_reception = ? ORDER BY date_retour DESC, id DESC""",
                (rs, i) -> new DocumentLieDto(rs.getInt(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getDate(5).toLocalDate().atStartOfDay()), id);

        ActionsReceptionDto actions = actions(f, lignes, su);
        return new ReceptionFicheDto(f.id(), f.reference(), f.idBc(), f.refBc(), f.etatBc(), f.idTiers(), f.fournisseur(),
                f.idDepot(), f.depot(), f.numBl(), f.dateReception(), f.idDocumentBl(), f.autoriserSurplus(),
                f.motifSurplus(), f.plafondSurplusPct(), f.stockImpacte(), f.etat(), f.idMagasinier(), f.magasinier(),
                f.idControleurQualite(), f.controleurQualite(), f.dateValidation(), f.version(), lignes, reclamations,
                retours, actions);
    }

    public PreparationDto preparation(Integer idBc) {
        List<PreparationDto> res = jdbc.query("""
                SELECT bc.id, bc.reference, bc.etat, t.raison_sociale, bc.id_depot, d.libelle
                FROM bon_commande bc JOIN tiers t ON t.id = bc.id_tiers JOIN depot d ON d.id = bc.id_depot
                WHERE bc.id = ?""", (rs, i) -> new PreparationDto(rs.getInt(1), rs.getString(2), rs.getString(3),
                rs.getString(4), rs.getInt(5), rs.getString(6), plafondPct(), List.of()), idBc);
        if (res.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Bon de commande introuvable : #" + idBc);
        PreparationDto p = res.get(0);
        List<LignePreparationDto> lignes = jdbc.query("""
                SELECT l.id, l.id_article, a.sku, a.libelle, a.categorie, a.tracabilite, u.libelle AS unite,
                       l.qte_commandee, l.qte_acceptee_cumulee, l.prix_unitaire_ht
                FROM bon_commande_ligne l JOIN article a ON a.id = l.id_article JOIN unite_mesure u ON u.id = l.id_unite
                WHERE l.id_bc = ? ORDER BY l.id""", (rs, i) -> {
            BigDecimal cmd = rs.getBigDecimal("qte_commandee");
            BigDecimal cumul = rs.getBigDecimal("qte_acceptee_cumulee");
            return new LignePreparationDto(rs.getInt("id"), rs.getInt("id_article"), rs.getString("sku"),
                    rs.getString("libelle"), rs.getString("categorie"), rs.getString("tracabilite"), rs.getString("unite"),
                    cmd, cumul, cmd.subtract(cumul).max(BigDecimal.ZERO), rs.getBigDecimal("prix_unitaire_ht"));
        }, idBc);
        return new PreparationDto(p.idBc(), p.refBc(), p.etatBc(), p.fournisseur(), p.idDepot(), p.depot(),
                p.plafondSurplusPct(), lignes);
    }

    private ActionsReceptionDto actions(ReceptionFicheDto f, List<ReceptionLigneDto> lignes, SessionUser su) {
        Integer moi = su == null ? null : su.getId();
        boolean ra = Acces.aRole(su, Acces.RESPONSABLE_APPRO);
        boolean cq = Acces.aRole(su, Acces.CONTROLEUR_QUALITE);
        boolean auteur = Objects.equals(f.idMagasinier(), moi);
        boolean brouillon = Reception.ETAT_BROUILLON.equals(f.etat());
        boolean enCq = Reception.ETAT_CONTROLE_QUALITE.equals(f.etat());
        boolean validee = Reception.ETAT_VALIDEE.equals(f.etat());
        boolean cqAutre = cq && !auteur;
        boolean quarantaine = lignes.stream().anyMatch(l -> l.qteEnQuarantaine().signum() > 0);
        boolean bcOuvert = !"CLOTURE".equals(f.etatBc()) && !"ANNULE".equals(f.etatBc());
        return new ActionsReceptionDto(
                (brouillon && (auteur || ra)) || (enCq && cqAutre),
                brouillon && (auteur || ra),
                (brouillon && (auteur || ra)) || (enCq && cqAutre),
                (brouillon || enCq) && (auteur || ra),
                validee && quarantaine && bcOuvert && (cq || ra),
                validee && Acces.aRole(su, Acces.ACHETEUR, Acces.RESPONSABLE_APPRO, Acces.MAGASINIER, Acces.CONTROLEUR_QUALITE),
                validee && quarantaine && Acces.aRole(su, Acces.ACHETEUR, Acces.RESPONSABLE_APPRO, Acces.MAGASINIER));
    }

    private BigDecimal plafondPct() {
        return politique.getDecimal("plafond_surplus_reception_pct", BigDecimal.TEN);
    }
}
