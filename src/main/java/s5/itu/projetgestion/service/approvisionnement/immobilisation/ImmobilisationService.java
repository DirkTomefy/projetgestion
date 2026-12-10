package s5.itu.projetgestion.service.approvisionnement.immobilisation;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import s5.itu.projetgestion.dto.auth.SessionUser;
import s5.itu.projetgestion.service.approvisionnement.port.CompteurReferenceService;
import s5.itu.projetgestion.service.approvisionnement.port.ImmobilisationPort;

/**
 * Immobilisations : entité à part entière, alimentée par la réception (contrat C6) mais gérée hors stock.
 * Cycle : EN_STOCK → (mise en service : durée de vie + plan linéaire) EN_SERVICE ⇄ EN_MAINTENANCE → AMORTI,
 * puis REFORME ou CEDE depuis n'importe quel état actif. Amortissement linéaire mensuel, dotation due dès le mois de
 * mise en service, dernière dotation absorbant l'arrondi.
 */
@Service
public class ImmobilisationService implements ImmobilisationPort {

    public static final String EN_STOCK = "EN_STOCK";
    public static final String EN_SERVICE = "EN_SERVICE";
    public static final String EN_MAINTENANCE = "EN_MAINTENANCE";
    public static final String AMORTI = "AMORTI";
    public static final String REFORME = "REFORME";
    public static final String CEDE = "CEDE";

    private final JdbcTemplate jdbc;
    private final CompteurReferenceService compteur;

    public ImmobilisationService(JdbcTemplate jdbc, CompteurReferenceService compteur) {
        this.jdbc = jdbc;
        this.compteur = compteur;
    }

    // ------------------------------------------------------------------ DTO

    public record ImmobilisationDto(Integer id, String reference, Integer idArticle, String articleSku, String libelle,
                                    String numeroSerie, BigDecimal valeur, BigDecimal valeurResiduelle,
                                    LocalDate dateAcquisition, Integer dureeMois, LocalDate dateMiseService,
                                    LocalDate dateFinAmortissement, BigDecimal amortissementCumule,
                                    BigDecimal valeurNetteComptable, String statut, Integer idUniteOrga,
                                    Integer idSite, Integer idEmploye, Integer idReceptionLigne, String commentaire,
                                    Integer version) {}

    public record AmortissementLigneDto(Integer id, LocalDate periode, BigDecimal dotation, BigDecimal cumul,
                                        BigDecimal vnc, boolean comptabilise) {}

    public record AffectationDto(Integer id, Integer idUniteOrga, Integer idSite, Integer idEmploye,
                                 LocalDate dateDebut, LocalDate dateFin, String commentaire) {}

    public record FicheDto(ImmobilisationDto immobilisation, List<AmortissementLigneDto> plan,
                           List<AffectationDto> affectations, ActionsDto actions) {}

    public record ActionsDto(boolean peutMettreEnService, boolean peutAffecter, boolean peutChangerStatut,
                             boolean peutSortir) {}

    public record VncDto(Integer idImmobilisation, LocalDate date, BigDecimal valeurOrigine,
                         BigDecimal amortissementCumule, BigDecimal valeurNetteComptable) {}

    public record SyntheseLigneDto(String cle, long nombre, BigDecimal valeurBrute, BigDecimal amortissementCumule,
                                   BigDecimal valeurNetteComptable) {}

    public record SyntheseDto(List<SyntheseLigneDto> parStatut, List<SyntheseLigneDto> parUnite,
                              BigDecimal valeurBruteTotale, BigDecimal vncTotale) {}

    public record MiseEnServiceRequest(LocalDate dateMiseService, Integer dureeMois, BigDecimal valeurResiduelle,
                                       Integer idUniteOrga, Integer idSite, Integer idEmploye) {}

    public record AffectationRequest(Integer idUniteOrga, Integer idSite, Integer idEmploye, String commentaire) {}

    public record StatutRequest(String statut, String commentaire) {}

    public record SortieRequest(String motif, LocalDate dateSortie) {}

    // ------------------------------------------------------------------ C6 : création depuis la réception

    @Override
    @Transactional
    public void creerDepuisReception(Integer idReceptionLigne, Integer idArticle, int quantiteEntiere,
                                     BigDecimal valeurUnitaireHt, LocalDate dateAcquisition) {
        if (quantiteEntiere <= 0) return;
        Integer deja = jdbc.queryForObject(
                "SELECT count(*) FROM immobilisation WHERE id_reception_ligne = ?", Integer.class, idReceptionLigne);
        if (deja != null && deja > 0) return; // idempotence : une ligne de réception n'est immobilisée qu'une fois
        Map<String, Object> art = jdbc.queryForMap(
                "SELECT libelle, duree_vie_mois FROM article WHERE id = ?", idArticle);
        Integer duree = (Integer) art.get("duree_vie_mois");
        BigDecimal valeur = valeurUnitaireHt == null ? BigDecimal.ZERO : valeurUnitaireHt.setScale(2, RoundingMode.HALF_UP);
        for (int i = 0; i < quantiteEntiere; i++) {
            jdbc.update("""
                    INSERT INTO immobilisation (reference, id_article, id_reception_ligne, libelle, valeur,
                                                date_acquisition, duree_mois, statut)
                    VALUES (?, ?, ?, ?, ?, ?, ?, 'EN_STOCK')""",
                    compteur.suivant("IMMO"), idArticle, idReceptionLigne, art.get("libelle"), valeur,
                    dateAcquisition == null ? LocalDate.now() : dateAcquisition, duree);
        }
    }

    // ------------------------------------------------------------------ Lectures

    @Transactional(readOnly = true)
    public List<ImmobilisationDto> lister(String statut, Integer idUniteOrga, Integer idArticle, String q) {
        StringBuilder sql = new StringBuilder(SELECT + " WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (statut != null && !statut.isBlank()) { sql.append(" AND i.statut = ?"); args.add(statut); }
        if (idUniteOrga != null) { sql.append(" AND i.id_unite_orga = ?"); args.add(idUniteOrga); }
        if (idArticle != null) { sql.append(" AND i.id_article = ?"); args.add(idArticle); }
        if (q != null && !q.isBlank()) {
            sql.append(" AND (lower(i.reference) LIKE ? OR lower(i.libelle) LIKE ? OR lower(coalesce(i.numero_serie,'')) LIKE ?)");
            String like = "%" + q.trim().toLowerCase() + "%";
            args.add(like); args.add(like); args.add(like);
        }
        sql.append(" ORDER BY i.id DESC");
        return jdbc.query(sql.toString(), MAPPER, args.toArray());
    }

    @Transactional(readOnly = true)
    public FicheDto fiche(Integer id) {
        ImmobilisationDto i = charger(id);
        return new FicheDto(i, plan(id), affectations(id), actions(i));
    }

    @Transactional(readOnly = true)
    public List<AmortissementLigneDto> plan(Integer id) {
        charger(id);
        return jdbc.query("""
                SELECT id, periode, dotation, cumul, vnc, comptabilise FROM amortissement_ligne
                WHERE id_immobilisation = ? ORDER BY periode""",
                (rs, n) -> new AmortissementLigneDto(rs.getInt("id"), date(rs, "periode"), rs.getBigDecimal("dotation"),
                        rs.getBigDecimal("cumul"), rs.getBigDecimal("vnc"), rs.getBoolean("comptabilise")), id);
    }

    /** VNC théorique à une date : valeur d'origine − dotations dont la période est échue à cette date. */
    @Transactional(readOnly = true)
    public VncDto vnc(Integer id, LocalDate date) {
        ImmobilisationDto i = charger(id);
        LocalDate d = date == null ? LocalDate.now() : date;
        BigDecimal cumul = jdbc.queryForObject("""
                SELECT coalesce(max(cumul), 0) FROM amortissement_ligne
                WHERE id_immobilisation = ? AND periode <= ?""", BigDecimal.class, id, d.withDayOfMonth(1));
        if (cumul == null) cumul = BigDecimal.ZERO;
        return new VncDto(id, d, i.valeur(), cumul, i.valeur().subtract(cumul));
    }

    @Transactional(readOnly = true)
    public SyntheseDto synthese() {
        RowMapper<SyntheseLigneDto> m = (rs, n) -> new SyntheseLigneDto(rs.getString("cle"), rs.getLong("nb"),
                rs.getBigDecimal("brute"), rs.getBigDecimal("amorti"), rs.getBigDecimal("brute").subtract(rs.getBigDecimal("amorti")));
        List<SyntheseLigneDto> parStatut = jdbc.query("""
                SELECT statut AS cle, count(*) AS nb, sum(valeur) AS brute, sum(amortissement_cumule) AS amorti
                FROM immobilisation GROUP BY statut ORDER BY statut""", m);
        List<SyntheseLigneDto> parUnite = jdbc.query("""
                SELECT coalesce(u.libelle, 'Non affecté') AS cle, count(*) AS nb, sum(i.valeur) AS brute,
                       sum(i.amortissement_cumule) AS amorti
                FROM immobilisation i LEFT JOIN unite_orga u ON u.id = i.id_unite_orga
                WHERE i.statut NOT IN ('REFORME','CEDE') GROUP BY 1 ORDER BY 1""", m);
        BigDecimal brute = BigDecimal.ZERO, amorti = BigDecimal.ZERO;
        for (Map<String, Object> r : jdbc.queryForList("""
                SELECT coalesce(sum(valeur),0) AS b, coalesce(sum(amortissement_cumule),0) AS a
                FROM immobilisation WHERE statut NOT IN ('REFORME','CEDE')""")) {
            brute = (BigDecimal) r.get("b");
            amorti = (BigDecimal) r.get("a");
        }
        return new SyntheseDto(parStatut, parUnite, brute, brute.subtract(amorti));
    }

    // ------------------------------------------------------------------ Écritures

    /** Fixe la durée de vie, génère le plan linéaire et passe la fiche en service. */
    @Transactional
    public FicheDto mettreEnService(Integer id, MiseEnServiceRequest req, SessionUser su) {
        if (req == null) throw new IllegalArgumentException("Données de mise en service requises.");
        ImmobilisationDto i = verrouiller(id);
        if (!EN_STOCK.equals(i.statut())) {
            throw new IllegalStateException("Seule une immobilisation EN_STOCK peut être mise en service (statut actuel : " + i.statut() + ").");
        }
        if (req.dureeMois() == null || req.dureeMois() <= 0) {
            throw new IllegalArgumentException("La durée de vie (en mois) est obligatoire et doit être > 0.");
        }
        BigDecimal residuelle = req.valeurResiduelle() == null ? BigDecimal.ZERO : req.valeurResiduelle().setScale(2, RoundingMode.HALF_UP);
        if (residuelle.signum() < 0 || residuelle.compareTo(i.valeur()) > 0) {
            throw new IllegalArgumentException("La valeur résiduelle doit être comprise entre 0 et la valeur d'origine.");
        }
        LocalDate debut = req.dateMiseService() == null ? LocalDate.now() : req.dateMiseService();
        if (debut.isBefore(i.dateAcquisition())) {
            throw new IllegalArgumentException("La mise en service ne peut précéder la date d'acquisition.");
        }
        List<AmortissementLigneDto> lignes = genererPlan(i.valeur(), residuelle, req.dureeMois(), debut);
        jdbc.update("DELETE FROM amortissement_ligne WHERE id_immobilisation = ?", id);
        for (AmortissementLigneDto l : lignes) {
            jdbc.update("""
                    INSERT INTO amortissement_ligne (id_immobilisation, periode, dotation, cumul, vnc)
                    VALUES (?, ?, ?, ?, ?)""", id, l.periode(), l.dotation(), l.cumul(), l.vnc());
        }
        LocalDate fin = YearMonth.from(lignes.get(lignes.size() - 1).periode()).atEndOfMonth();
        jdbc.update("""
                UPDATE immobilisation SET statut = 'EN_SERVICE', duree_mois = ?, valeur_residuelle = ?,
                       date_mise_service = ?, date_fin_amortissement = ?, version = version + 1 WHERE id = ?""",
                req.dureeMois(), residuelle, debut, fin, id);
        if (req.idUniteOrga() != null || req.idSite() != null || req.idEmploye() != null) {
            affecterInterne(id, req.idUniteOrga(), req.idSite(), req.idEmploye(), "Mise en service", su);
        }
        return fiche(id);
    }

    @Transactional
    public FicheDto affecter(Integer id, AffectationRequest req, SessionUser su) {
        if (req == null || (req.idUniteOrga() == null && req.idSite() == null && req.idEmploye() == null)) {
            throw new IllegalArgumentException("Une unité, un site ou un employé est requis pour l'affectation.");
        }
        ImmobilisationDto i = verrouiller(id);
        if (REFORME.equals(i.statut()) || CEDE.equals(i.statut())) {
            throw new IllegalStateException("Une immobilisation " + i.statut() + " ne peut plus être affectée.");
        }
        affecterInterne(id, req.idUniteOrga(), req.idSite(), req.idEmploye(), req.commentaire(), su);
        return fiche(id);
    }

    /** Bascule EN_SERVICE ⇄ EN_MAINTENANCE ; l'amortissement continue. */
    @Transactional
    public FicheDto changerStatut(Integer id, StatutRequest req) {
        if (req == null || req.statut() == null) throw new IllegalArgumentException("Statut requis.");
        ImmobilisationDto i = verrouiller(id);
        boolean ok = (EN_SERVICE.equals(i.statut()) && EN_MAINTENANCE.equals(req.statut()))
                || (EN_MAINTENANCE.equals(i.statut()) && EN_SERVICE.equals(req.statut()));
        if (!ok) {
            throw new IllegalStateException("Transition " + i.statut() + " → " + req.statut() + " non autorisée.");
        }
        jdbc.update("""
                UPDATE immobilisation SET statut = ?, commentaire = coalesce(?, commentaire), version = version + 1
                WHERE id = ?""", req.statut(), blank(req.commentaire()), id);
        return fiche(id);
    }

    @Transactional
    public FicheDto reformer(Integer id, SortieRequest req) { return sortir(id, REFORME, req); }

    @Transactional
    public FicheDto ceder(Integer id, SortieRequest req) { return sortir(id, CEDE, req); }

    private FicheDto sortir(Integer id, String statut, SortieRequest req) {
        if (req == null || blank(req.motif()) == null) throw new IllegalArgumentException("Un motif est obligatoire.");
        ImmobilisationDto i = verrouiller(id);
        if (REFORME.equals(i.statut()) || CEDE.equals(i.statut())) {
            throw new IllegalStateException("L'immobilisation est déjà sortie du patrimoine (" + i.statut() + ").");
        }
        // l'amortissement s'arrête : seules les dotations déjà comptabilisées sont conservées
        jdbc.update("DELETE FROM amortissement_ligne WHERE id_immobilisation = ? AND NOT comptabilise", id);
        LocalDate date = req.dateSortie() == null ? LocalDate.now() : req.dateSortie();
        jdbc.update("""
                UPDATE immobilisation SET statut = ?, date_fin_amortissement = ?, commentaire = ?, version = version + 1
                WHERE id = ?""", statut, date, req.motif().trim(), id);
        jdbc.update("UPDATE histo_immobilisation_affectation SET date_fin = greatest(date_debut, ?) "
                + "WHERE id_immobilisation = ? AND date_fin IS NULL", date, id);
        return fiche(id);
    }

    // ------------------------------------------------------------------ Amortissement mensuel

    /**
     * Comptabilise les dotations dont la période est échue (≤ {@code jusquA}). Idempotent : une dotation déjà
     * comptabilisée n'est jamais retraitée. Retourne le nombre de dotations comptabilisées.
     */
    @Transactional
    public int comptabiliserJusqua(YearMonth jusquA) {
        LocalDate limite = jusquA.atDay(1);
        List<Integer> ids = jdbc.queryForList("""
                SELECT DISTINCT a.id_immobilisation FROM amortissement_ligne a
                JOIN immobilisation i ON i.id = a.id_immobilisation
                WHERE NOT a.comptabilise AND a.periode <= ? AND i.statut IN ('EN_SERVICE','EN_MAINTENANCE')""",
                Integer.class, limite);
        int total = 0;
        for (Integer id : ids) {
            verrouiller(id);
            total += jdbc.update("""
                    UPDATE amortissement_ligne SET comptabilise = true, date_comptabilisation = now()
                    WHERE id_immobilisation = ? AND NOT comptabilise AND periode <= ?""", id, limite);
            jdbc.update("""
                    UPDATE immobilisation SET version = version + 1,
                        amortissement_cumule = (SELECT coalesce(max(cumul), 0) FROM amortissement_ligne
                                                WHERE id_immobilisation = ? AND comptabilise)
                    WHERE id = ?""", id, id);
            Integer restantes = jdbc.queryForObject(
                    "SELECT count(*) FROM amortissement_ligne WHERE id_immobilisation = ? AND NOT comptabilise",
                    Integer.class, id);
            if (restantes != null && restantes == 0) {
                jdbc.update("UPDATE immobilisation SET statut = 'AMORTI' WHERE id = ?", id);
            }
        }
        return total;
    }

    // ------------------------------------------------------------------ Outils

    /** Plan linéaire : (valeur − résiduelle) / durée par mois dès le mois de mise en service ; la dernière ligne absorbe l'arrondi. */
    static List<AmortissementLigneDto> genererPlan(BigDecimal valeur, BigDecimal residuelle, int duree, LocalDate debut) {
        BigDecimal amortissable = valeur.subtract(residuelle);
        BigDecimal mensuelle = amortissable.divide(BigDecimal.valueOf(duree), 2, RoundingMode.HALF_UP);
        List<AmortissementLigneDto> res = new ArrayList<>();
        BigDecimal cumul = BigDecimal.ZERO;
        YearMonth ym = YearMonth.from(debut);
        for (int k = 1; k <= duree; k++) {
            BigDecimal dot = k == duree ? amortissable.subtract(cumul) : mensuelle;
            cumul = cumul.add(dot);
            res.add(new AmortissementLigneDto(null, ym.plusMonths(k - 1).atDay(1), dot, cumul, valeur.subtract(cumul), false));
        }
        return res;
    }

    private void affecterInterne(Integer id, Integer unite, Integer site, Integer employe, String commentaire, SessionUser su) {
        jdbc.update("UPDATE histo_immobilisation_affectation SET date_fin = greatest(date_debut, CURRENT_DATE) "
                + "WHERE id_immobilisation = ? AND date_fin IS NULL", id);
        jdbc.update("""
                INSERT INTO histo_immobilisation_affectation (id_immobilisation, id_unite_orga, id_site, id_employe, id_user, commentaire)
                VALUES (?, ?, ?, ?, ?, ?)""", id, unite, site, employe, su.getId(), blank(commentaire));
        jdbc.update("""
                UPDATE immobilisation SET id_unite_orga = ?, id_site = ?, id_employe = ?, version = version + 1 WHERE id = ?""",
                unite, site, employe, id);
    }

    private List<AffectationDto> affectations(Integer id) {
        return jdbc.query("""
                SELECT id, id_unite_orga, id_site, id_employe, date_debut, date_fin, commentaire
                FROM histo_immobilisation_affectation WHERE id_immobilisation = ? ORDER BY id DESC""",
                (rs, n) -> new AffectationDto(rs.getInt("id"), (Integer) rs.getObject("id_unite_orga"),
                        (Integer) rs.getObject("id_site"), (Integer) rs.getObject("id_employe"),
                        date(rs, "date_debut"), date(rs, "date_fin"), rs.getString("commentaire")), id);
    }

    private static ActionsDto actions(ImmobilisationDto i) {
        boolean actif = !REFORME.equals(i.statut()) && !CEDE.equals(i.statut());
        return new ActionsDto(EN_STOCK.equals(i.statut()), actif,
                EN_SERVICE.equals(i.statut()) || EN_MAINTENANCE.equals(i.statut()), actif);
    }

    private ImmobilisationDto charger(Integer id) {
        List<ImmobilisationDto> l = jdbc.query(SELECT + " WHERE i.id = ?", MAPPER, id);
        if (l.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Immobilisation introuvable : " + id);
        return l.get(0);
    }

    private ImmobilisationDto verrouiller(Integer id) {
        jdbc.query("SELECT id FROM immobilisation WHERE id = ? FOR UPDATE", (rs, n) -> rs.getInt(1), id);
        return charger(id);
    }

    private static String blank(String s) { return s == null || s.isBlank() ? null : s.trim(); }

    private static LocalDate date(ResultSet rs, String col) throws SQLException {
        return rs.getObject(col, LocalDate.class);
    }

    private static final String SELECT = """
            SELECT i.id, i.reference, i.id_article, a.sku, i.libelle, i.numero_serie, i.valeur, i.valeur_residuelle,
                   i.date_acquisition, i.duree_mois, i.date_mise_service, i.date_fin_amortissement,
                   i.amortissement_cumule, i.statut, i.id_unite_orga, i.id_site, i.id_employe,
                   i.id_reception_ligne, i.commentaire, i.version
            FROM immobilisation i JOIN article a ON a.id = i.id_article""";

    private static final RowMapper<ImmobilisationDto> MAPPER = (rs, n) -> new ImmobilisationDto(
            rs.getInt("id"), rs.getString("reference"), rs.getInt("id_article"), rs.getString("sku"),
            rs.getString("libelle"), rs.getString("numero_serie"), rs.getBigDecimal("valeur"),
            rs.getBigDecimal("valeur_residuelle"), date(rs, "date_acquisition"), (Integer) rs.getObject("duree_mois"),
            date(rs, "date_mise_service"), date(rs, "date_fin_amortissement"), rs.getBigDecimal("amortissement_cumule"),
            rs.getBigDecimal("valeur").subtract(rs.getBigDecimal("amortissement_cumule")), rs.getString("statut"),
            (Integer) rs.getObject("id_unite_orga"), (Integer) rs.getObject("id_site"),
            (Integer) rs.getObject("id_employe"), (Integer) rs.getObject("id_reception_ligne"),
            rs.getString("commentaire"), rs.getInt("version"));
}
