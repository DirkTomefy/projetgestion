package s5.itu.projetgestion.service.approvisionnement.paiement;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import s5.itu.projetgestion.config.Acces;
import s5.itu.projetgestion.dto.auth.SessionUser;
import s5.itu.projetgestion.err.AccesRefuseException;
import s5.itu.projetgestion.service.approvisionnement.port.CompteurReferenceService;
import s5.itu.projetgestion.service.approvisionnement.port.FacturePaiementPort;
import s5.itu.projetgestion.service.approvisionnement.port.FacturePaiementPort.FacturePayableDto;
import s5.itu.projetgestion.service.approvisionnement.port.HistoEtatService;
import s5.itu.projetgestion.service.approvisionnement.port.PolitiqueApproService;

/**
 * Bloc A4 — P3 : paiements fournisseurs (RG-PAY-01..05) via le contrat C8.
 * <ul>
 *   <li>un paiement = un fournisseur, une ou plusieurs factures (paiement groupé), chacune réglée en tout ou partie ;</li>
 *   <li>seules les factures VALIDEE_A_PAYER / PARTIELLEMENT_PAYEE du même fournisseur sont réglables ;</li>
 *   <li>Σ affectations = montant du paiement ; aucune affectation ne dépasse le reste à payer ;</li>
 *   <li>RG-DRT-A02 n°3 : refus si l'utilisateur a saisi la facture ET débloqué son litige (C8) ;</li>
 *   <li>garde anti-fraude RIB : refus si l'utilisateur a saisi le RIB actif du fournisseur depuis moins de
 *       delai_separation_rib_paiement_jours jours et qu'un autre agent Finance actif peut payer à sa place.</li>
 * </ul>
 */
@Service
@Transactional
public class PaiementService {

    public static final Set<String> MODES = Set.of("VIREMENT", "CHEQUE", "ESPECES", "MOBILE_MONEY");
    public static final String PREFIXE = "PAY";
    public static final String TYPE_ENTITE_FACTURE = "FACTURE_FOURNISSEUR";
    public static final String CLE_DELAI_RIB = "delai_separation_rib_paiement_jours";
    public static final int DELAI_RIB_DEFAUT = 30;
    private static final Set<String> ETATS_PAYABLES = Set.of("VALIDEE_A_PAYER", "PARTIELLEMENT_PAYEE");

    private final JdbcTemplate jdbc;
    private final FacturePaiementPort facturePort;
    private final CompteurReferenceService compteur;
    private final PolitiqueApproService politique;
    private final HistoEtatService histoEtat;

    public PaiementService(JdbcTemplate jdbc, FacturePaiementPort facturePort, CompteurReferenceService compteur,
                           PolitiqueApproService politique, HistoEtatService histoEtat) {
        this.jdbc = jdbc;
        this.facturePort = facturePort;
        this.compteur = compteur;
        this.politique = politique;
        this.histoEtat = histoEtat;
    }

    // ------------------------------------------------------------------ DTO

    public record AffectationRequest(Integer idFacture, BigDecimal montant) {}

    public record PaiementRequest(Integer idTiers, String mode, String refBancaire, LocalDate date,
                                  BigDecimal montant, String commentaire, List<AffectationRequest> affectations) {}

    public record PaiementResumeDto(Integer id, String reference, Integer idTiers, String fournisseur, String mode,
                                    String refBancaire, LocalDate date, BigDecimal montant, int nbFactures,
                                    String saisiPar, LocalDateTime dateCreation) {}

    public record AffectationDto(Integer idFacture, String referenceFacture, String numeroFournisseur,
                                 BigDecimal totalTtc, BigDecimal montant, BigDecimal resteAPayer, String etatFacture) {}

    public record PaiementFicheDto(PaiementResumeDto entete, String commentaire, List<AffectationDto> affectations) {}

    public record PagePaiementDto(List<PaiementResumeDto> content, int page, int size, long totalElements,
                                  int totalPages) {}

    /** Facture payable vue par l'utilisateur courant : motifBlocage non null si lui ne peut pas la payer. */
    public record FacturePayableVue(Integer idFacture, String reference, String numeroFournisseur,
                                    LocalDate dateEcheance, BigDecimal totalTtc, BigDecimal resteAPayer, String etat,
                                    boolean echue, boolean payableParMoi, String motifBlocage) {}

    public record FournisseurPayableDto(Integer idTiers, String code, String raisonSociale, int nbFactures,
                                        BigDecimal totalReste, boolean ribActif, String motifBlocageRib) {}

    // ------------------------------------------------------------------ Lecture

    private static final String SELECT_RESUME = """
            SELECT p.id, p.reference, p.id_tiers, t.raison_sociale, p.mode, p.ref_bancaire, p.date, p.montant,
                   (SELECT COUNT(*) FROM paiement_affectation pa WHERE pa.id_paiement = p.id) AS nb_factures,
                   COALESCE(u.nom_complet, u.login) AS saisi_par, p.date_creation
            FROM paiement_fournisseur p
            JOIN tiers t ON t.id = p.id_tiers
            JOIN "user" u ON u.id = p.id_user
            """;

    @Transactional(readOnly = true)
    public PagePaiementDto lister(Integer idTiers, String mode, LocalDate du, LocalDate au, String q,
                                  int page, int size) {
        int p = Math.max(0, page);
        int s = Math.min(Math.max(1, size), 100);
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        List<Object> args = new ArrayList<>();
        if (idTiers != null) {
            where.append(" AND p.id_tiers = ?");
            args.add(idTiers);
        }
        if (mode != null && !mode.isBlank()) {
            where.append(" AND p.mode = ?");
            args.add(mode.trim().toUpperCase());
        }
        if (du != null) {
            where.append(" AND p.date >= ?");
            args.add(du);
        }
        if (au != null) {
            where.append(" AND p.date <= ?");
            args.add(au);
        }
        if (q != null && !q.isBlank()) {
            where.append(" AND (p.reference ILIKE ? OR p.ref_bancaire ILIKE ? OR t.raison_sociale ILIKE ?)");
            String motif = "%" + q.trim() + "%";
            args.add(motif);
            args.add(motif);
            args.add(motif);
        }
        Long total = jdbc.queryForObject(
                "SELECT COUNT(*) FROM paiement_fournisseur p JOIN tiers t ON t.id = p.id_tiers" + where,
                Long.class, args.toArray());
        List<Object> argsPage = new ArrayList<>(args);
        argsPage.add(s);
        argsPage.add((long) p * s);
        List<PaiementResumeDto> contenu = jdbc.query(
                SELECT_RESUME + where + " ORDER BY p.date DESC, p.id DESC LIMIT ? OFFSET ?",
                (rs, i) -> resume(rs), argsPage.toArray());
        long tot = total == null ? 0 : total;
        return new PagePaiementDto(contenu, p, s, tot, (int) ((tot + s - 1) / s));
    }

    @Transactional(readOnly = true)
    public PaiementFicheDto fiche(Integer id) {
        List<PaiementResumeDto> entetes = jdbc.query(SELECT_RESUME + " WHERE p.id = ?", (rs, i) -> resume(rs), id);
        if (entetes.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Paiement introuvable : #" + id);
        }
        String commentaire = jdbc.queryForObject(
                "SELECT commentaire FROM paiement_fournisseur WHERE id = ?", String.class, id);
        List<AffectationDto> affectations = jdbc.query("""
                SELECT pa.id_facture, f.reference, f.numero_fournisseur, f.total_ttc, pa.montant, f.etat
                FROM paiement_affectation pa JOIN facture_fournisseur f ON f.id = pa.id_facture
                WHERE pa.id_paiement = ? ORDER BY f.date_echeance, f.id""",
                (rs, i) -> new AffectationDto(rs.getInt("id_facture"), rs.getString("reference"),
                        rs.getString("numero_fournisseur"), rs.getBigDecimal("total_ttc"),
                        rs.getBigDecimal("montant"), null, rs.getString("etat")), id);
        List<AffectationDto> avecReste = affectations.stream()
                .map(a -> new AffectationDto(a.idFacture(), a.referenceFacture(), a.numeroFournisseur(), a.totalTtc(),
                        a.montant(), facturePort.resteAPayer(a.idFacture()), a.etatFacture()))
                .toList();
        return new PaiementFicheDto(entetes.get(0), commentaire, avecReste);
    }

    /** Fournisseurs ayant au moins une facture payable, avec le total restant dû (écran de saisie). */
    @Transactional(readOnly = true)
    public List<FournisseurPayableDto> fournisseursPayables(SessionUser su) {
        List<FacturePayableDto> payables = facturePort.facturesPayables(null);
        if (payables.isEmpty()) return List.of();
        Map<Integer, Integer> tiersParFacture = new java.util.HashMap<>();
        jdbc.query("SELECT id, id_tiers FROM facture_fournisseur WHERE etat IN ('VALIDEE_A_PAYER', 'PARTIELLEMENT_PAYEE')",
                rs -> { tiersParFacture.put(rs.getInt(1), rs.getInt(2)); });
        Map<Integer, List<FacturePayableDto>> parFacture = payables.stream()
                .filter(f -> tiersParFacture.containsKey(f.idFacture()))
                .collect(Collectors.groupingBy(f -> tiersParFacture.get(f.idFacture())));
        if (parFacture.isEmpty()) return List.of();
        List<FournisseurPayableDto> res = new ArrayList<>();
        for (Map.Entry<Integer, List<FacturePayableDto>> e : parFacture.entrySet()) {
            Integer idTiers = e.getKey();
            Map<String, Object> t = jdbc.queryForMap("SELECT code, raison_sociale FROM tiers WHERE id = ?", idTiers);
            BigDecimal reste = e.getValue().stream().map(FacturePayableDto::resteAPayer)
                    .reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2, RoundingMode.HALF_UP);
            res.add(new FournisseurPayableDto(idTiers, (String) t.get("code"), (String) t.get("raison_sociale"),
                    e.getValue().size(), reste, ribActif(idTiers), motifBlocageRib(idTiers, su.getId())));
        }
        res.sort((a, b) -> a.raisonSociale().compareToIgnoreCase(b.raisonSociale()));
        return res;
    }

    /** Factures payables d'un fournisseur, avec l'indication de ce que l'utilisateur courant peut régler. */
    @Transactional(readOnly = true)
    public List<FacturePayableVue> facturesPayables(Integer idTiers, SessionUser su) {
        if (idTiers == null) throw new IllegalArgumentException("Le fournisseur est obligatoire.");
        String blocageRib = motifBlocageRib(idTiers, su.getId());
        LocalDate aujourdhui = LocalDate.now();
        return facturePort.facturesPayables(idTiers).stream().map(f -> {
            String motif = blocageRib;
            if (motif == null && !facturePort.peutEnregistrerPaiement(f.idFacture(), su.getId())) {
                motif = MOTIF_SAISIE_ET_LITIGE;
            }
            return new FacturePayableVue(f.idFacture(), f.reference(), f.numeroFournisseur(), f.dateEcheance(),
                    f.totalTtc(), f.resteAPayer(), f.etat(), f.dateEcheance().isBefore(aujourdhui),
                    motif == null, motif);
        }).toList();
    }

    // ------------------------------------------------------------------ Enregistrement

    private static final String MOTIF_SAISIE_ET_LITIGE =
            "Vous avez saisi cette facture et débloqué son litige : un autre agent Finance doit la payer (RG-DRT-A02).";

    public PaiementFicheDto enregistrer(PaiementRequest req, SessionUser su) {
        if (su == null || !Acces.aRole(su, Acces.FINANCE)) {
            throw new AccesRefuseException("Seul le rôle Finance peut enregistrer un paiement fournisseur.");
        }
        if (req == null) throw new IllegalArgumentException("Le paiement est obligatoire.");
        if (req.idTiers() == null) throw new IllegalArgumentException("Le fournisseur est obligatoire.");
        String mode = req.mode() == null ? "" : req.mode().trim().toUpperCase();
        if (!MODES.contains(mode)) {
            throw new IllegalArgumentException("Mode de paiement invalide (attendus : VIREMENT, CHEQUE, ESPECES, MOBILE_MONEY).");
        }
        if (req.date() == null) throw new IllegalArgumentException("La date du paiement est obligatoire.");
        if (req.date().isAfter(LocalDate.now())) {
            throw new IllegalArgumentException("La date du paiement ne peut pas être dans le futur.");
        }
        BigDecimal montant = montantPositif(req.montant(), "Le montant du paiement");
        if (req.affectations() == null || req.affectations().isEmpty()) {
            throw new IllegalArgumentException("Le paiement doit être affecté à au moins une facture.");
        }
        Set<Integer> vues = new HashSet<>();
        BigDecimal somme = BigDecimal.ZERO;
        for (AffectationRequest a : req.affectations()) {
            if (a == null || a.idFacture() == null) throw new IllegalArgumentException("Facture d'affectation manquante.");
            if (!vues.add(a.idFacture())) {
                throw new IllegalArgumentException("La facture #" + a.idFacture() + " est affectée deux fois.");
            }
            somme = somme.add(montantPositif(a.montant(), "Le montant affecté à la facture #" + a.idFacture()));
        }
        if (somme.compareTo(montant) != 0) {
            throw new IllegalArgumentException("La somme des affectations (" + somme
                    + ") doit être égale au montant du paiement (" + montant + ").");
        }
        Map<String, Object> tiers = jdbc.queryForList("SELECT id, raison_sociale FROM tiers WHERE id = ?",
                req.idTiers()).stream().findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Fournisseur introuvable : #" + req.idTiers()));
        if ("VIREMENT".equals(mode) && !ribActif(req.idTiers())) {
            throw new IllegalStateException("Le fournisseur " + tiers.get("raison_sociale")
                    + " n'a aucun RIB actif : virement impossible.");
        }
        String blocageRib = motifBlocageRib(req.idTiers(), su.getId());
        if (blocageRib != null) throw new AccesRefuseException(blocageRib);

        // Verrou des factures dans un ordre stable (évite les interblocages entre deux paiements concurrents)
        List<Integer> ids = vues.stream().sorted().toList();
        Map<Integer, Map<String, Object>> factures = jdbc.queryForList(
                "SELECT id, reference, id_tiers, etat FROM facture_fournisseur WHERE id IN ("
                        + ids.stream().map(x -> "?").collect(Collectors.joining(", "))
                        + ") ORDER BY id FOR UPDATE", ids.toArray()).stream()
                .collect(Collectors.toMap(m -> ((Number) m.get("id")).intValue(), Function.identity()));

        Map<Integer, String> etatsAvant = new java.util.HashMap<>();
        for (AffectationRequest a : req.affectations()) {
            Map<String, Object> f = factures.get(a.idFacture());
            if (f == null) throw new IllegalArgumentException("Facture introuvable : #" + a.idFacture());
            String ref = (String) f.get("reference");
            if (((Number) f.get("id_tiers")).intValue() != req.idTiers()) {
                throw new IllegalArgumentException("La facture " + ref + " n'appartient pas au fournisseur payé.");
            }
            String etat = (String) f.get("etat");
            if (!ETATS_PAYABLES.contains(etat)) {
                throw new IllegalStateException("La facture " + ref + " n'est pas payable (état " + etat + ").");
            }
            if (!facturePort.peutEnregistrerPaiement(a.idFacture(), su.getId())) {
                throw new AccesRefuseException("Facture " + ref + " : " + MOTIF_SAISIE_ET_LITIGE);
            }
            BigDecimal reste = facturePort.resteAPayer(a.idFacture());
            if (a.montant().setScale(2, RoundingMode.HALF_UP).compareTo(reste) > 0) {
                throw new IllegalStateException("Le montant affecté à la facture " + ref + " (" + a.montant()
                        + ") dépasse son reste à payer (" + reste + ").");
            }
            etatsAvant.put(a.idFacture(), etat);
        }

        String reference = compteur.suivant(PREFIXE, req.date().getYear());
        Integer idPaiement = jdbc.queryForObject("""
                INSERT INTO paiement_fournisseur (reference, id_tiers, mode, ref_bancaire, date, montant, commentaire, id_user)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?) RETURNING id""", Integer.class,
                reference, req.idTiers(), mode, vide(req.refBancaire()), req.date(), montant,
                vide(req.commentaire()), su.getId());

        for (AffectationRequest a : req.affectations()) {
            jdbc.update("INSERT INTO paiement_affectation (id_paiement, id_facture, montant) VALUES (?, ?, ?)",
                    idPaiement, a.idFacture(), a.montant().setScale(2, RoundingMode.HALF_UP));
            BigDecimal totalPaye = jdbc.queryForObject(
                    "SELECT COALESCE(SUM(montant), 0) FROM paiement_affectation WHERE id_facture = ?",
                    BigDecimal.class, a.idFacture());
            facturePort.mettreAJourReglement(a.idFacture(), totalPaye);
            String etatApres = jdbc.queryForObject(
                    "SELECT etat FROM facture_fournisseur WHERE id = ?", String.class, a.idFacture());
            String etatAvant = etatsAvant.get(a.idFacture());
            if (!etatApres.equals(etatAvant)) {
                histoEtat.tracer(TYPE_ENTITE_FACTURE, a.idFacture(), etatAvant, etatApres, su.getId(), null,
                        "Paiement " + reference + " : " + a.montant().setScale(2, RoundingMode.HALF_UP) + " Ar");
            }
        }
        return fiche(idPaiement);
    }

    // ------------------------------------------------------------------ Garde anti-fraude RIB

    /**
     * RG-DRT-A02 n°3 (garde RIB) : message de refus si l'utilisateur a saisi le RIB actif du fournisseur depuis moins
     * de delai_separation_rib_paiement_jours jours et qu'un autre utilisateur actif détient le rôle Finance ;
     * null sinon (s'il est le seul agent Finance, la garde ne s'applique pas pour ne pas bloquer les paiements).
     */
    @Transactional(readOnly = true)
    public String motifBlocageRib(Integer idTiers, Integer idUser) {
        int delai = Math.max(0, politique.getEntier(CLE_DELAI_RIB, DELAI_RIB_DEFAUT));
        if (delai == 0) return null;
        List<LocalDateTime> saisies = jdbc.queryForList("""
                SELECT date_saisie FROM coordonnees_bancaires_tiers
                WHERE id_tiers = ? AND actif = true AND id_user_saisie = ? AND date_saisie > ?
                ORDER BY date_saisie DESC""", LocalDateTime.class,
                idTiers, idUser, LocalDateTime.now().minusDays(delai));
        if (saisies.isEmpty()) return null;
        Integer autresFinance = jdbc.queryForObject("""
                SELECT COUNT(DISTINCT u.id) FROM "user" u
                JOIN user_role ur ON ur.id_user = u.id
                JOIN role r ON r.id = ur.id_role
                WHERE r.libelle = ? AND u.statut = 'ACTIF' AND u.id <> ?""", Integer.class, Acces.FINANCE, idUser);
        if (autresFinance == null || autresFinance == 0) return null;
        LocalDate deblocage = saisies.get(0).toLocalDate().plusDays(delai);
        return "Vous avez saisi ou modifié le RIB actif de ce fournisseur il y a moins de " + delai
                + " jours : un autre agent Finance doit enregistrer ce paiement (possible par vous à partir du "
                + deblocage + ").";
    }

    // ------------------------------------------------------------------ Utilitaires

    private boolean ribActif(Integer idTiers) {
        Integer n = jdbc.queryForObject(
                "SELECT COUNT(*) FROM coordonnees_bancaires_tiers WHERE id_tiers = ? AND actif = true",
                Integer.class, idTiers);
        return n != null && n > 0;
    }

    private static BigDecimal montantPositif(BigDecimal v, String libelle) {
        if (v == null) throw new IllegalArgumentException(libelle + " est obligatoire.");
        if (v.scale() > 2 && v.stripTrailingZeros().scale() > 2) {
            throw new IllegalArgumentException(libelle + " ne peut pas avoir plus de 2 décimales.");
        }
        BigDecimal m = v.setScale(2, RoundingMode.HALF_UP);
        if (m.signum() <= 0) throw new IllegalArgumentException(libelle + " doit être strictement positif.");
        return m;
    }

    private static String vide(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static PaiementResumeDto resume(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new PaiementResumeDto(rs.getInt("id"), rs.getString("reference"), rs.getInt("id_tiers"),
                rs.getString("raison_sociale"), rs.getString("mode"), rs.getString("ref_bancaire"),
                rs.getDate("date").toLocalDate(), rs.getBigDecimal("montant"), rs.getInt("nb_factures"),
                rs.getString("saisi_par"), rs.getTimestamp("date_creation").toLocalDateTime());
    }
}
