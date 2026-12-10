package s5.itu.projetgestion.service.approvisionnement.document;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import s5.itu.projetgestion.dto.auth.SessionUser;
import s5.itu.projetgestion.service.approvisionnement.commande.CommandeLectureService;
import s5.itu.projetgestion.service.approvisionnement.commande.CommandeLectureService.BcFicheDto;
import s5.itu.projetgestion.service.approvisionnement.commande.CommandeLectureService.BcLigneDto;
import s5.itu.projetgestion.service.approvisionnement.facturation.AvoirService;
import s5.itu.projetgestion.service.approvisionnement.facturation.AvoirService.AvoirFicheDto;
import s5.itu.projetgestion.service.approvisionnement.facturation.FactureService;
import s5.itu.projetgestion.service.approvisionnement.facturation.FactureService.FactureFicheDto;
import s5.itu.projetgestion.service.approvisionnement.retour.BonRetourService;
import s5.itu.projetgestion.service.approvisionnement.retour.BonRetourService.BonRetourFicheDto;
import s5.itu.projetgestion.service.commun.PdfService;

/**
 * Export PDF des pièces Approvisionnement (sprint 3) : facture fournisseur, avoir fournisseur, bon de retour
 * et état des reliquats d'un BC (reliquat = qte_commandee − qte_acceptee_cumulee, RG-BC).
 * Les données viennent des fiches existantes : le PDF montre exactement ce que montre l'écran.
 * Modèles : templates/appro/{facture-fournisseur, avoir-fournisseur, bon-retour, reliquats-bc}.html.
 */
@Service
@Transactional(readOnly = true)
public class ApproPdfService {

    /** Document prêt à servir : nom du fichier et octets PDF. */
    public record PdfDto(String nomFichier, byte[] contenu) {}

    /** Ligne de l'état des reliquats (quantités dans l'unité d'achat du BC). */
    public record LigneReliquatDto(String sku, String article, String unite, BigDecimal qteCommandee,
                                   BigDecimal qteAcceptee, BigDecimal reliquat, BigDecimal prixUnitaireHt,
                                   BigDecimal valeurReliquatHt) {}

    private final PdfService pdf;
    private final FactureService factures;
    private final AvoirService avoirs;
    private final BonRetourService retours;
    private final CommandeLectureService commandes;
    private final JdbcTemplate jdbc;

    public ApproPdfService(PdfService pdf, FactureService factures, AvoirService avoirs, BonRetourService retours,
                           CommandeLectureService commandes, JdbcTemplate jdbc) {
        this.pdf = pdf;
        this.factures = factures;
        this.avoirs = avoirs;
        this.retours = retours;
        this.commandes = commandes;
        this.jdbc = jdbc;
    }

    // ------------------------------------------------------------------ documents

    public PdfDto facture(Integer id, SessionUser su) {
        FactureFicheDto f = factures.fiche(id, su);
        Map<String, Object> v = base(idDepotDuBc(f.entete().idBc()), f.entete().idTiers());
        v.put("f", f);
        return new PdfDto(f.entete().reference() + ".pdf", pdf.generer("appro/facture-fournisseur", v));
    }

    public PdfDto avoir(Integer id) {
        AvoirFicheDto a = avoirs.fiche(id);
        Integer idDepot = a.entete().idBonRetour() != null
                ? jdbc.query("SELECT r.id_depot FROM bon_retour b JOIN reception r ON r.id = b.id_reception WHERE b.id = ?",
                        rs -> rs.next() ? rs.getInt(1) : null, a.entete().idBonRetour())
                : jdbc.query("""
                        SELECT bc.id_depot FROM avoir_fournisseur_ligne l
                        JOIN bon_commande_ligne bl ON bl.id = l.id_bc_ligne JOIN bon_commande bc ON bc.id = bl.id_bc
                        WHERE l.id_avoir = ? ORDER BY l.id LIMIT 1""", rs -> rs.next() ? rs.getInt(1) : null, id);
        Map<String, Object> v = base(idDepot, a.entete().idTiers());
        v.put("a", a);
        return new PdfDto(a.entete().reference() + ".pdf", pdf.generer("appro/avoir-fournisseur", v));
    }

    public PdfDto bonRetour(Integer id) {
        BonRetourFicheDto b = retours.fiche(id);
        Map<String, Object> v = base(jdbc.query("SELECT id_depot FROM reception WHERE id = ?",
                rs -> rs.next() ? rs.getInt(1) : null, b.entete().idReception()), b.entete().idTiers());
        v.put("b", b);
        v.put("reclamation", b.entete().idReclamation() == null ? null : jdbc.query(
                "SELECT type, description FROM reclamation_fournisseur WHERE id = ?",
                rs -> rs.next() ? Map.of("type", rs.getString("type"), "description", nonNul(rs.getString("description"))) : null,
                b.entete().idReclamation()));
        v.put("depot", jdbc.query("""
                SELECT d.code || ' — ' || d.libelle FROM reception r JOIN depot d ON d.id = r.id_depot WHERE r.id = ?""",
                rs -> rs.next() ? rs.getString(1) : null, b.entete().idReception()));
        return new PdfDto(b.entete().reference() + ".pdf", pdf.generer("appro/bon-retour", v));
    }

    /** État des reliquats d'un BC : ce qui reste à livrer, valorisé au prix du BC (relance fournisseur). */
    public PdfDto reliquats(Integer idBc) {
        BcFicheDto bc = commandes.fiche(idBc);
        List<LigneReliquatDto> lignes = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        for (BcLigneDto l : bc.lignes()) {
            BigDecimal acceptee = l.qteAccepteeCumulee() == null ? BigDecimal.ZERO : l.qteAccepteeCumulee();
            BigDecimal reliquat = l.qteCommandee().subtract(acceptee).max(BigDecimal.ZERO);
            BigDecimal valeur = reliquat.multiply(l.prixUnitaireHt()).setScale(2, RoundingMode.HALF_UP);
            lignes.add(new LigneReliquatDto(l.sku(), l.article(), l.unite(), l.qteCommandee(), acceptee, reliquat,
                    l.prixUnitaireHt(), valeur));
            total = total.add(valeur);
        }
        Map<String, Object> v = base(idDepotDuBc(idBc), bc.entete().idTiers());
        v.put("bc", bc);
        v.put("lignes", lignes);
        v.put("totalReliquatHt", total);
        v.put("aLivrer", lignes.stream().anyMatch(l -> l.reliquat().signum() > 0));
        // Un BC clôturé ou annulé ne sera plus livré : son reliquat est abandonné
        v.put("abandonne", List.of("CLOTURE", "ANNULE").contains(bc.entete().etat()));
        return new PdfDto("RELIQUATS-" + bc.entete().reference() + ".pdf", pdf.generer("appro/reliquats-bc", v));
    }

    // ------------------------------------------------------------------ données communes

    /** Entreprise émettrice (entité légale du dépôt), fournisseur, date d'édition et formateur. */
    private Map<String, Object> base(Integer idDepot, Integer idTiers) {
        Map<String, Object> v = new HashMap<>();
        v.put("entreprise", entreprise(idDepot));
        v.put("fournisseur", fournisseur(idTiers));
        v.put("editeLe", LocalDateTime.now());
        v.put("fmt", new Format());
        return v;
    }

    private Map<String, Object> entreprise(Integer idDepot) {
        String sql = """
                SELECT e.libelle, e.nif, e.stat, s.adresse
                FROM entite_legale e LEFT JOIN site s ON s.id_entite_legale = e.id
                LEFT JOIN depot d ON d.id_site = s.id
                """ + (idDepot != null ? "WHERE d.id = ? " : "") + "ORDER BY e.id, s.id LIMIT 1";
        Object[] args = idDepot != null ? new Object[]{idDepot} : new Object[]{};
        return jdbc.query(sql, rs -> {
            Map<String, Object> e = new HashMap<>();
            boolean ok = rs.next();
            e.put("raisonSociale", ok ? rs.getString("libelle") : "Entreprise");
            e.put("adresse", ok ? rs.getString("adresse") : null);
            e.put("nif", ok ? rs.getString("nif") : null);
            e.put("stat", ok ? rs.getString("stat") : null);
            return e;
        }, args);
    }

    private Map<String, Object> fournisseur(Integer idTiers) {
        return jdbc.query("SELECT code, raison_sociale, adresse, nif, stat, email, telephone FROM tiers WHERE id = ?", rs -> {
            if (!rs.next()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Fournisseur introuvable : #" + idTiers);
            Map<String, Object> t = new HashMap<>();
            for (String c : List.of("code", "raison_sociale", "adresse", "nif", "stat", "email", "telephone")) {
                t.put(c.equals("raison_sociale") ? "raisonSociale" : c, rs.getString(c));
            }
            return t;
        }, idTiers);
    }

    private Integer idDepotDuBc(Integer idBc) {
        if (idBc == null) return null;
        return jdbc.query("SELECT id_depot FROM bon_commande WHERE id = ?", rs -> rs.next() ? rs.getInt(1) : null, idBc);
    }

    private static String nonNul(String s) {
        return s == null ? "" : s;
    }

    /** Formatage pour les modèles (valeurs nulles affichées « — »), appelé comme ${fmt.montant(x)}. */
    public static class Format {

        private static final DateTimeFormatter JOUR = DateTimeFormatter.ofPattern("dd/MM/yyyy");
        private static final DateTimeFormatter JOUR_HEURE = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");

        private static final Map<String, String> LIBELLES = Map.ofEntries(
                // facture fournisseur
                Map.entry("facture.SAISIE", "Saisie"), Map.entry("facture.BLOQUEE_LITIGE", "Bloquée — litige"),
                Map.entry("facture.VALIDEE_A_PAYER", "Validée à payer"), Map.entry("facture.PARTIELLEMENT_PAYEE", "Partiellement payée"),
                Map.entry("facture.SOLDEE", "Soldée"), Map.entry("facture.ANNULEE", "Annulée"),
                // avoir fournisseur
                Map.entry("avoir.NON_IMPUTE", "Non imputé"), Map.entry("avoir.PARTIELLEMENT_IMPUTE", "Partiellement imputé"),
                Map.entry("avoir.IMPUTE", "Imputé"), Map.entry("avoir.ANNULE", "Annulé"),
                Map.entry("typeAvoir.QUANTITE", "Avoir sur quantité (retour)"), Map.entry("typeAvoir.FINANCIER", "Avoir financier"),
                // bon de retour
                Map.entry("retour.BROUILLON", "Brouillon"), Map.entry("retour.VALIDE", "Validé"),
                Map.entry("retour.AVOIR_RECU", "Avoir reçu"), Map.entry("retour.REMPLACE", "Remplacé"),
                Map.entry("suite.AVOIR", "Avoir attendu"), Map.entry("suite.REMPLACEMENT", "Remplacement attendu"),
                Map.entry("reclamation.DEFAUT", "Défaut"), Map.entry("reclamation.MAUVAISE_QUALITE", "Mauvaise qualité"),
                Map.entry("reclamation.MANQUANT", "Manquant"), Map.entry("reclamation.AUTRE", "Autre"),
                // bon de commande
                Map.entry("bc.BROUILLON", "Brouillon"), Map.entry("bc.VALIDE", "Validé"), Map.entry("bc.ENVOYE", "Envoyé"),
                Map.entry("bc.PARTIELLEMENT_RECU", "Partiellement reçu"), Map.entry("bc.RECU", "Reçu"),
                Map.entry("bc.CLOTURE", "Clôturé"), Map.entry("bc.ANNULE", "Annulé"),
                // réceptions
                Map.entry("reception.BROUILLON", "Brouillon"), Map.entry("reception.CONTROLE_QUALITE", "Contrôle qualité"),
                Map.entry("reception.VALIDEE", "Validée"), Map.entry("reception.ANNULEE", "Annulée"),
                // litiges de facture
                Map.entry("litige.OUVERT", "Ouvert"), Map.entry("litige.RESOLU_AVOIR", "Résolu par avoir"),
                Map.entry("litige.DEBLOQUE_EXCEPTION", "Débloqué par exception"), Map.entry("litige.ANNULE", "Annulé"),
                Map.entry("ligne.ARTICLE", "Article"), Map.entry("ligne.FRAIS", "Frais"));

        /** 1234567.5 → « 1 234 567,50 Ar ». */
        public String montant(BigDecimal v) {
            return v == null ? "—" : nombre(v.setScale(2, RoundingMode.HALF_UP), 2) + " Ar";
        }

        /** Quantité sans zéros inutiles : 12.5000 → « 12,5 ». */
        public String qte(BigDecimal v) {
            if (v == null) return "—";
            BigDecimal n = v.stripTrailingZeros();
            return nombre(n, Math.max(0, n.scale()));
        }

        /** Taux de TVA : 20.00 → « 20 % ». */
        public String taux(BigDecimal v) {
            return v == null ? "—" : qte(v) + " %";
        }

        public String date(LocalDate d) {
            return d == null ? "—" : d.format(JOUR);
        }

        public String dateHeure(LocalDateTime d) {
            return d == null ? "—" : d.format(JOUR_HEURE);
        }

        /** Libellé français d'un code (type = facture, avoir, retour, bc, …) ; le code brut à défaut. */
        public String libelle(String type, String code) {
            if (code == null) return "—";
            return LIBELLES.getOrDefault(type + "." + code, code);
        }

        private static String nombre(BigDecimal v, int decimales) {
            String s = String.format(java.util.Locale.FRANCE, "%,." + decimales + "f", v);
            return s.replace(' ', ' ').replace(' ', ' ');
        }
    }
}
