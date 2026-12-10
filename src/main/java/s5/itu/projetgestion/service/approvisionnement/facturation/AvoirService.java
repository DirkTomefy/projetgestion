package s5.itu.projetgestion.service.approvisionnement.facturation;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import s5.itu.projetgestion.dto.auth.SessionUser;
import s5.itu.projetgestion.service.approvisionnement.port.AvoirPort;
import s5.itu.projetgestion.service.approvisionnement.port.BonRetourSyncPort;
import s5.itu.projetgestion.service.approvisionnement.port.CommandeFacturationPort;
import s5.itu.projetgestion.service.approvisionnement.port.CompteurReferenceService;
import s5.itu.projetgestion.service.approvisionnement.port.FacturePaiementPort;
import s5.itu.projetgestion.service.approvisionnement.port.HistoEtatService;

/**
 * Bloc A4 — P5 : avoirs fournisseur (RG-RET-04, RG-PAY-06) et contrat C7 côté P5.
 * <ul>
 *   <li>QUANTITE (retour ou trop facturé) : lignes avec quantité, imputé à 100 % en une fois sur une seule facture
 *       contenant les mêmes lignes de BC (qte_avoir ≤ qte facturée) ; si la facture est déjà validée, la quantité est
 *       retirée du cumul facturé (C4.retirerQuantiteFacturee) ;</li>
 *   <li>FINANCIER (remise, écart de prix) : sans quantité, fractionnable sur plusieurs factures
 *       (NON_IMPUTE → PARTIELLEMENT_IMPUTE → IMPUTE), ne touche jamais au cumul facturé ;</li>
 *   <li>dans tous les cas montant imputé ≤ reste à payer de la facture (pas de remboursement en V1) ;</li>
 *   <li>C7 : {@link #creerDepuisRetour} (appelé par P4) et, pour un avoir QUANTITE saisi sur un bon de retour,
 *       {@link BonRetourSyncPort#marquerAvoirRecu} (P4).</li>
 * </ul>
 */
@Service
@Transactional
public class AvoirService implements AvoirPort {

    public static final String PREFIXE = "AV";
    public static final String TYPE_ENTITE = "AVOIR_FOURNISSEUR";
    private static final Set<String> ETATS_FACTURE_IMPUTABLES = Set.of("SAISIE", "BLOQUEE_LITIGE", "VALIDEE_A_PAYER", "PARTIELLEMENT_PAYEE");
    private static final Set<String> ETATS_FACTURE_VALIDEE = Set.of("VALIDEE_A_PAYER", "PARTIELLEMENT_PAYEE");
    private static final BigDecimal CENT = new BigDecimal("100");

    private final JdbcTemplate jdbc;
    private final CompteurReferenceService compteur;
    private final HistoEtatService histoEtat;
    private final CommandeFacturationPort commande;
    private final FacturePaiementPort reglement;
    private final ObjectProvider<BonRetourSyncPort> bonRetourSync;

    public AvoirService(JdbcTemplate jdbc, CompteurReferenceService compteur, HistoEtatService histoEtat,
                        CommandeFacturationPort commande, FacturePaiementPort reglement,
                        ObjectProvider<BonRetourSyncPort> bonRetourSync) {
        this.jdbc = jdbc;
        this.compteur = compteur;
        this.histoEtat = histoEtat;
        this.commande = commande;
        this.reglement = reglement;
        this.bonRetourSync = bonRetourSync;
    }

    // ------------------------------------------------------------------ DTO

    /** QUANTITE : idBcLigne + qte (prix et TVA du BC par défaut). FINANCIER : montantHt + tauxTva (idBcLigne facultatif). */
    public record LigneRequest(Integer idBcLigne, BigDecimal qte, BigDecimal prixUnitaireHt, BigDecimal tauxTva,
                               BigDecimal montantHt) {}

    public record AvoirRequest(Integer idTiers, String typeAvoir, String numeroAvoirFournisseur, LocalDate dateAvoir,
                               Integer idBonRetour, List<LigneRequest> lignes) {}

    public record ImputationRequest(Integer idFacture, BigDecimal montant) {}

    public record AvoirResumeDto(Integer id, String reference, String numeroAvoirFournisseur, Integer idTiers,
                                 String fournisseur, String typeAvoir, Integer idBonRetour, String referenceBonRetour,
                                 LocalDate dateAvoir, BigDecimal montantHt, BigDecimal montantTva, BigDecimal montantTtc,
                                 BigDecimal montantImpute, BigDecimal resteAImputer, String etat, String auteur) {}

    public record AvoirLigneDto(Integer id, Integer idBcLigne, String referenceBc, String sku, String article,
                                BigDecimal qte, BigDecimal prixUnitaireHt, BigDecimal tauxTva, BigDecimal montantHt) {}

    public record AffectationDto(Integer idFacture, String referenceFacture, String numeroFournisseur, BigDecimal montant,
                                 LocalDateTime dateImputation, String par) {}

    public record AvoirFicheDto(AvoirResumeDto entete, List<AvoirLigneDto> lignes, List<AffectationDto> imputations) {}

    public record PageAvoirDto(List<AvoirResumeDto> content, int page, int size, long totalElements, int totalPages) {}

    // ------------------------------------------------------------------ C7 : avoir depuis un bon de retour

    @Override
    public Integer creerDepuisRetour(Integer idBonRetour, Integer idUser) {
        Map<String, Object> br = lireBonRetour(idBonRetour);
        List<Integer> existant = avoirsActifsDuRetour(idBonRetour);
        if (!existant.isEmpty()) return existant.get(0);
        List<LigneRequest> lignes = jdbc.query("""
                SELECT rl.id_bc_ligne, brl.quantite FROM bon_retour_ligne brl
                JOIN reception_ligne rl ON rl.id = brl.id_reception_ligne
                WHERE brl.id_bon_retour = ? ORDER BY brl.id""",
                (rs, i) -> new LigneRequest(rs.getInt(1), rs.getBigDecimal(2), null, null, null), idBonRetour);
        if (lignes.isEmpty()) throw new IllegalStateException("Le bon de retour " + br.get("reference") + " n'a aucune ligne.");
        return inserer((Integer) br.get("id_tiers"), "QUANTITE", null, null, idBonRetour, lignes, idUser);
    }

    // ------------------------------------------------------------------ Saisie manuelle

    public AvoirFicheDto creer(AvoirRequest req, SessionUser su) {
        FactureService.exigerFinance(su);
        if (req == null || req.idTiers() == null) throw new IllegalArgumentException("Le fournisseur est obligatoire.");
        String type = req.typeAvoir() == null ? "" : req.typeAvoir().trim().toUpperCase();
        if (!Set.of("QUANTITE", "FINANCIER").contains(type)) {
            throw new IllegalArgumentException("Type d'avoir invalide (attendus : QUANTITE, FINANCIER).");
        }
        if (req.lignes() == null || req.lignes().isEmpty()) throw new IllegalArgumentException("L'avoir doit avoir au moins une ligne.");
        if (req.idBonRetour() != null) {
            if (!"QUANTITE".equals(type)) throw new IllegalArgumentException("Seul un avoir QUANTITE peut être lié à un bon de retour.");
            Map<String, Object> br = lireBonRetour(req.idBonRetour());
            if (!req.idTiers().equals(br.get("id_tiers"))) {
                throw new IllegalArgumentException("Le bon de retour " + br.get("reference") + " concerne un autre fournisseur.");
            }
            if (!"VALIDE".equals(br.get("etat"))) {
                throw new IllegalStateException("Le bon de retour " + br.get("reference") + " doit être validé et sans avoir (état "
                        + br.get("etat") + ").");
            }
            if (!avoirsActifsDuRetour(req.idBonRetour()).isEmpty()) {
                throw new IllegalStateException("Un avoir existe déjà pour le bon de retour " + br.get("reference") + ".");
            }
        }
        Integer id = inserer(req.idTiers(), type, req.numeroAvoirFournisseur(), req.dateAvoir(), req.idBonRetour(),
                req.lignes(), su.getId());
        if (req.idBonRetour() != null) {
            BonRetourSyncPort sync = bonRetourSync.getIfAvailable();
            if (sync != null) sync.marquerAvoirRecu(req.idBonRetour());
        }
        return fiche(id);
    }

    private Integer inserer(Integer idTiers, String type, String numero, LocalDate date, Integer idBonRetour,
                            List<LigneRequest> lignes, Integer idUser) {
        List<Object[]> rows = new ArrayList<>();
        BigDecimal ht = BigDecimal.ZERO, tva = BigDecimal.ZERO;
        Set<Integer> vues = new HashSet<>();
        for (LigneRequest l : lignes) {
            if (l == null) throw new IllegalArgumentException("Ligne d'avoir manquante.");
            Map<String, Object> bcl = null;
            if (l.idBcLigne() != null) {
                List<Map<String, Object>> r = jdbc.queryForList("""
                        SELECT l.prix_unitaire_ht, l.taux_tva, bc.id_tiers FROM bon_commande_ligne l
                        JOIN bon_commande bc ON bc.id = l.id_bc WHERE l.id = ?""", l.idBcLigne());
                if (r.isEmpty()) throw new IllegalArgumentException("Ligne de BC introuvable : #" + l.idBcLigne());
                bcl = r.get(0);
                if (!idTiers.equals(bcl.get("id_tiers"))) {
                    throw new IllegalArgumentException("La ligne de BC #" + l.idBcLigne() + " concerne un autre fournisseur.");
                }
            }
            BigDecimal qte, pu, taux, mht;
            if ("QUANTITE".equals(type)) {
                if (bcl == null) throw new IllegalArgumentException("Un avoir QUANTITE porte sur des lignes de BC.");
                if (!vues.add(l.idBcLigne())) throw new IllegalArgumentException("La ligne de BC #" + l.idBcLigne() + " est saisie deux fois.");
                if (l.qte() == null || l.qte().signum() <= 0) throw new IllegalArgumentException("La quantité d'avoir doit être strictement positive.");
                qte = l.qte().setScale(4, RoundingMode.HALF_UP);
                pu = (l.prixUnitaireHt() != null ? l.prixUnitaireHt() : (BigDecimal) bcl.get("prix_unitaire_ht")).setScale(2, RoundingMode.HALF_UP);
                taux = l.tauxTva() != null ? l.tauxTva() : (BigDecimal) bcl.get("taux_tva");
                mht = qte.multiply(pu).setScale(2, RoundingMode.HALF_UP);
            } else {
                if (l.qte() != null) throw new IllegalArgumentException("Un avoir FINANCIER n'a pas de quantité.");
                if (l.montantHt() == null || l.montantHt().signum() <= 0) {
                    throw new IllegalArgumentException("Le montant HT de chaque ligne d'avoir financier doit être strictement positif.");
                }
                qte = null;
                mht = l.montantHt().setScale(2, RoundingMode.HALF_UP);
                pu = mht;
                taux = l.tauxTva() != null ? l.tauxTva() : bcl != null ? (BigDecimal) bcl.get("taux_tva") : new BigDecimal("20");
            }
            if (pu.signum() < 0 || taux.signum() < 0 || taux.compareTo(CENT) > 0) throw new IllegalArgumentException("Prix ou TVA invalide.");
            ht = ht.add(mht);
            tva = tva.add(mht.multiply(taux).divide(CENT, 2, RoundingMode.HALF_UP));
            rows.add(new Object[]{l.idBcLigne(), qte, pu, taux.setScale(2, RoundingMode.HALF_UP), mht});
        }
        Integer id = jdbc.queryForObject("""
                INSERT INTO avoir_fournisseur (reference, numero_avoir_fournisseur, id_tiers, type_avoir, id_bon_retour,
                                               date_avoir, montant_ht, montant_tva, montant_ttc, etat, id_user)
                VALUES (?, ?, ?, ?, ?, COALESCE(?, CURRENT_DATE), ?, ?, ?, 'NON_IMPUTE', ?) RETURNING id""", Integer.class,
                compteur.suivant(PREFIXE), numero == null || numero.isBlank() ? null : numero.trim(), idTiers, type,
                idBonRetour, date, ht, tva, ht.add(tva), idUser);
        for (Object[] r : rows) {
            jdbc.update("""
                    INSERT INTO avoir_fournisseur_ligne (id_avoir, id_bc_ligne, qte, prix_unitaire_ht, taux_tva, montant_ht)
                    VALUES (?, ?, ?, ?, ?, ?)""", id, r[0], r[1], r[2], r[3], r[4]);
        }
        histoEtat.tracer(TYPE_ENTITE, id, null, "NON_IMPUTE", idUser, null,
                type + (idBonRetour == null ? "" : " — bon de retour #" + idBonRetour));
        return id;
    }

    // ------------------------------------------------------------------ Imputation sur facture

    public AvoirFicheDto imputer(Integer idAvoir, ImputationRequest req, SessionUser su) {
        FactureService.exigerFinance(su);
        if (req == null || req.idFacture() == null) throw new IllegalArgumentException("La facture est obligatoire.");
        Map<String, Object> av = verrouiller(idAvoir);
        List<Map<String, Object>> fs = jdbc.queryForList(
                "SELECT id, reference, etat, id_tiers FROM facture_fournisseur WHERE id = ? FOR UPDATE", req.idFacture());
        if (fs.isEmpty()) throw new IllegalArgumentException("Facture introuvable : #" + req.idFacture());
        Map<String, Object> f = fs.get(0);
        if (!av.get("id_tiers").equals(f.get("id_tiers"))) {
            throw new IllegalArgumentException("L'avoir et la facture concernent deux fournisseurs différents.");
        }
        String etatFacture = (String) f.get("etat");
        if (!ETATS_FACTURE_IMPUTABLES.contains(etatFacture)) {
            throw new IllegalStateException("La facture " + f.get("reference") + " n'accepte pas d'avoir (état " + etatFacture + ").");
        }
        String type = (String) av.get("type_avoir");
        String etatAvoir = (String) av.get("etat");
        BigDecimal ttc = (BigDecimal) av.get("montant_ttc");
        BigDecimal dejaImpute = jdbc.queryForObject(
                "SELECT COALESCE(SUM(montant), 0) FROM avoir_affectation WHERE id_avoir = ?", BigDecimal.class, idAvoir);
        BigDecimal resteAvoir = ttc.subtract(dejaImpute);
        BigDecimal resteFacture = reglement.resteAPayer(req.idFacture());
        BigDecimal montant;
        if ("QUANTITE".equals(type)) {
            if (!"NON_IMPUTE".equals(etatAvoir)) {
                throw new IllegalStateException("Un avoir QUANTITE s'impute à 100 % en une seule fois (état " + etatAvoir + ").");
            }
            montant = ttc;
            verifierLignesQuantite(idAvoir, req.idFacture());
        } else {
            if (!Set.of("NON_IMPUTE", "PARTIELLEMENT_IMPUTE").contains(etatAvoir)) {
                throw new IllegalStateException("L'avoir est " + etatAvoir + " : plus rien à imputer.");
            }
            montant = req.montant() == null ? resteAvoir.min(resteFacture) : req.montant().setScale(2, RoundingMode.HALF_UP);
            if (montant.signum() <= 0) throw new IllegalArgumentException("Le montant imputé doit être strictement positif.");
            if (montant.compareTo(resteAvoir) > 0) {
                throw new IllegalStateException("Le montant imputé (" + montant + ") dépasse le reste de l'avoir (" + resteAvoir + ").");
            }
        }
        if (montant.compareTo(resteFacture) > 0) {
            throw new IllegalStateException("Le montant imputé (" + montant + ") dépasse le reste à payer de la facture "
                    + f.get("reference") + " (" + resteFacture + ") : pas de remboursement fournisseur en V1.");
        }
        int maj = jdbc.update("UPDATE avoir_affectation SET montant = montant + ?, date_imputation = now() WHERE id_avoir = ? AND id_facture = ?",
                montant, idAvoir, req.idFacture());
        if (maj == 0) {
            jdbc.update("INSERT INTO avoir_affectation (id_avoir, id_facture, montant, id_user) VALUES (?, ?, ?, ?)",
                    idAvoir, req.idFacture(), montant, su.getId());
        }
        String nouvelEtat = resteAvoir.subtract(montant).signum() == 0 ? "IMPUTE" : "PARTIELLEMENT_IMPUTE";
        jdbc.update("UPDATE avoir_fournisseur SET etat = ?, version = version + 1 WHERE id = ?", nouvelEtat, idAvoir);
        if (!nouvelEtat.equals(etatAvoir)) {
            histoEtat.tracer(TYPE_ENTITE, idAvoir, etatAvoir, nouvelEtat, su.getId(), null,
                    montant + " Ar sur " + f.get("reference"));
        }
        if ("QUANTITE".equals(type) && ETATS_FACTURE_VALIDEE.contains(etatFacture)) {
            jdbc.query("SELECT id_bc_ligne, qte FROM avoir_fournisseur_ligne WHERE id_avoir = ? ORDER BY id_bc_ligne",
                    rs -> { commande.retirerQuantiteFacturee(rs.getInt(1), rs.getBigDecimal(2)); }, idAvoir);
        }
        if (ETATS_FACTURE_VALIDEE.contains(etatFacture)) {
            BigDecimal paye = jdbc.queryForObject("SELECT COALESCE(SUM(montant), 0) FROM paiement_affectation WHERE id_facture = ?",
                    BigDecimal.class, req.idFacture());
            String avant = etatFacture;
            reglement.mettreAJourReglement(req.idFacture(), paye);
            String apres = jdbc.queryForObject("SELECT etat FROM facture_fournisseur WHERE id = ?", String.class, req.idFacture());
            if (!apres.equals(avant)) {
                histoEtat.tracer(FactureService.TYPE_ENTITE, req.idFacture(), avant, apres, su.getId(), null,
                        "Avoir " + av.get("reference") + " imputé");
            }
        }
        return fiche(idAvoir);
    }

    /** QUANTITE : chaque ligne d'avoir doit exister sur la facture avec qte_avoir ≤ qte facturée non déjà couverte. */
    private void verifierLignesQuantite(Integer idAvoir, Integer idFacture) {
        Map<Integer, BigDecimal> facturees = new HashMap<>();
        jdbc.query("""
                SELECT id_bc_ligne, SUM(qte) FROM facture_fournisseur_ligne
                WHERE id_facture = ? AND type_ligne = 'ARTICLE' GROUP BY id_bc_ligne""",
                rs -> { facturees.put(rs.getInt(1), rs.getBigDecimal(2)); }, idFacture);
        Map<Integer, BigDecimal> dejaCouvertes = new HashMap<>();
        jdbc.query("""
                SELECT al.id_bc_ligne, SUM(al.qte) FROM avoir_affectation aa
                JOIN avoir_fournisseur a ON a.id = aa.id_avoir JOIN avoir_fournisseur_ligne al ON al.id_avoir = a.id
                WHERE aa.id_facture = ? AND a.type_avoir = 'QUANTITE' AND a.etat <> 'ANNULE' GROUP BY al.id_bc_ligne""",
                rs -> { dejaCouvertes.put(rs.getInt(1), rs.getBigDecimal(2)); }, idFacture);
        jdbc.query("""
                SELECT al.id_bc_ligne, al.qte, a.sku FROM avoir_fournisseur_ligne al
                JOIN bon_commande_ligne l ON l.id = al.id_bc_ligne JOIN article a ON a.id = l.id_article
                WHERE al.id_avoir = ?""", rs -> {
            int idBcLigne = rs.getInt(1);
            BigDecimal qte = rs.getBigDecimal(2);
            BigDecimal facturee = facturees.get(idBcLigne);
            if (facturee == null) {
                throw new IllegalArgumentException("La facture ne contient pas l'article " + rs.getString(3) + " de cet avoir.");
            }
            BigDecimal dispo = facturee.subtract(dejaCouvertes.getOrDefault(idBcLigne, BigDecimal.ZERO));
            if (qte.compareTo(dispo) > 0) {
                throw new IllegalStateException("Avoir de " + qte.stripTrailingZeros().toPlainString() + " " + rs.getString(3)
                        + " > quantité facturée disponible (" + dispo.stripTrailingZeros().toPlainString() + ").");
            }
        }, idAvoir);
    }

    public AvoirFicheDto annuler(Integer idAvoir, String motif, SessionUser su) {
        FactureService.exigerFinance(su);
        if (motif == null || motif.isBlank()) throw new IllegalArgumentException("Le motif d'annulation est obligatoire.");
        Map<String, Object> av = verrouiller(idAvoir);
        if (!"NON_IMPUTE".equals(av.get("etat"))) {
            throw new IllegalStateException("Seul un avoir non imputé peut être annulé (état " + av.get("etat") + ").");
        }
        jdbc.update("UPDATE avoir_fournisseur SET etat = 'ANNULE', version = version + 1 WHERE id = ?", idAvoir);
        histoEtat.tracer(TYPE_ENTITE, idAvoir, "NON_IMPUTE", "ANNULE", su.getId(), null, motif.trim());
        return fiche(idAvoir);
    }

    // ------------------------------------------------------------------ Lecture

    private static final String SELECT_RESUME = """
            SELECT a.id, a.reference, a.numero_avoir_fournisseur, a.id_tiers, t.raison_sociale, a.type_avoir, a.id_bon_retour,
                   br.reference AS ref_br, a.date_avoir, a.montant_ht, a.montant_tva, a.montant_ttc,
                   COALESCE((SELECT SUM(aa.montant) FROM avoir_affectation aa WHERE aa.id_avoir = a.id), 0) AS impute,
                   a.etat, COALESCE(u.nom_complet, u.login) AS auteur
            FROM avoir_fournisseur a
            JOIN tiers t ON t.id = a.id_tiers
            JOIN "user" u ON u.id = a.id_user
            LEFT JOIN bon_retour br ON br.id = a.id_bon_retour
            """;

    @Transactional(readOnly = true)
    public PageAvoirDto lister(String type, String etat, Integer idTiers, Boolean imputables, String q, int page, int size) {
        int p = Math.max(0, page);
        int s = Math.min(Math.max(1, size), 100);
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        List<Object> args = new ArrayList<>();
        if (type != null && !type.isBlank()) { where.append(" AND a.type_avoir = ?"); args.add(type.trim()); }
        if (etat != null && !etat.isBlank()) { where.append(" AND a.etat = ?"); args.add(etat.trim()); }
        if (idTiers != null) { where.append(" AND a.id_tiers = ?"); args.add(idTiers); }
        if (Boolean.TRUE.equals(imputables)) where.append(" AND a.etat IN ('NON_IMPUTE', 'PARTIELLEMENT_IMPUTE')");
        if (q != null && !q.isBlank()) {
            where.append(" AND (a.reference ILIKE ? OR a.numero_avoir_fournisseur ILIKE ? OR t.raison_sociale ILIKE ? OR br.reference ILIKE ?)");
            String m = "%" + q.trim() + "%";
            for (int i = 0; i < 4; i++) args.add(m);
        }
        Long total = jdbc.queryForObject("""
                SELECT COUNT(*) FROM avoir_fournisseur a JOIN tiers t ON t.id = a.id_tiers
                LEFT JOIN bon_retour br ON br.id = a.id_bon_retour""" + where, Long.class, args.toArray());
        List<Object> a = new ArrayList<>(args);
        a.add(s);
        a.add((long) p * s);
        List<AvoirResumeDto> contenu = jdbc.query(SELECT_RESUME + where + " ORDER BY a.date_avoir DESC, a.id DESC LIMIT ? OFFSET ?",
                (rs, i) -> resume(rs), a.toArray());
        long tot = total == null ? 0 : total;
        return new PageAvoirDto(contenu, p, s, tot, (int) ((tot + s - 1) / s));
    }

    @Transactional(readOnly = true)
    public AvoirFicheDto fiche(Integer id) {
        List<AvoirResumeDto> e = jdbc.query(SELECT_RESUME + " WHERE a.id = ?", (rs, i) -> resume(rs), id);
        if (e.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Avoir introuvable : #" + id);
        List<AvoirLigneDto> lignes = jdbc.query("""
                SELECT al.id, al.id_bc_ligne, bc.reference AS ref_bc, ar.sku, ar.libelle, al.qte, al.prix_unitaire_ht,
                       al.taux_tva, al.montant_ht
                FROM avoir_fournisseur_ligne al
                LEFT JOIN bon_commande_ligne l ON l.id = al.id_bc_ligne
                LEFT JOIN bon_commande bc ON bc.id = l.id_bc
                LEFT JOIN article ar ON ar.id = l.id_article
                WHERE al.id_avoir = ? ORDER BY al.id""", (rs, i) -> new AvoirLigneDto(rs.getInt("id"),
                (Integer) rs.getObject("id_bc_ligne"), rs.getString("ref_bc"), rs.getString("sku"), rs.getString("libelle"),
                rs.getBigDecimal("qte"), rs.getBigDecimal("prix_unitaire_ht"), rs.getBigDecimal("taux_tva"),
                rs.getBigDecimal("montant_ht")), id);
        List<AffectationDto> imputations = jdbc.query("""
                SELECT f.id, f.reference, f.numero_fournisseur, aa.montant, aa.date_imputation, COALESCE(u.nom_complet, u.login) AS par
                FROM avoir_affectation aa JOIN facture_fournisseur f ON f.id = aa.id_facture JOIN "user" u ON u.id = aa.id_user
                WHERE aa.id_avoir = ? ORDER BY aa.id""", (rs, i) -> new AffectationDto(rs.getInt("id"),
                rs.getString("reference"), rs.getString("numero_fournisseur"), rs.getBigDecimal("montant"),
                rs.getTimestamp("date_imputation").toLocalDateTime(), rs.getString("par")), id);
        return new AvoirFicheDto(e.get(0), lignes, imputations);
    }

    // ------------------------------------------------------------------ Utilitaires

    private Map<String, Object> lireBonRetour(Integer idBonRetour) {
        List<Map<String, Object>> r = jdbc.queryForList(
                "SELECT id, reference, id_tiers, suite, etat FROM bon_retour WHERE id = ? FOR UPDATE", idBonRetour);
        if (r.isEmpty()) throw new IllegalArgumentException("Bon de retour introuvable : #" + idBonRetour);
        if (!"AVOIR".equals(r.get(0).get("suite"))) {
            throw new IllegalStateException("Le bon de retour " + r.get(0).get("reference") + " n'attend pas d'avoir.");
        }
        return r.get(0);
    }

    private List<Integer> avoirsActifsDuRetour(Integer idBonRetour) {
        return jdbc.queryForList("SELECT id FROM avoir_fournisseur WHERE id_bon_retour = ? AND etat <> 'ANNULE' ORDER BY id",
                Integer.class, idBonRetour);
    }

    private Map<String, Object> verrouiller(Integer id) {
        List<Map<String, Object>> r = jdbc.queryForList("SELECT * FROM avoir_fournisseur WHERE id = ? FOR UPDATE", id);
        if (r.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Avoir introuvable : #" + id);
        return r.get(0);
    }

    private static AvoirResumeDto resume(java.sql.ResultSet rs) throws java.sql.SQLException {
        BigDecimal ttc = rs.getBigDecimal("montant_ttc");
        BigDecimal impute = rs.getBigDecimal("impute");
        return new AvoirResumeDto(rs.getInt("id"), rs.getString("reference"), rs.getString("numero_avoir_fournisseur"),
                rs.getInt("id_tiers"), rs.getString("raison_sociale"), rs.getString("type_avoir"),
                (Integer) rs.getObject("id_bon_retour"), rs.getString("ref_br"), rs.getDate("date_avoir").toLocalDate(),
                rs.getBigDecimal("montant_ht"), rs.getBigDecimal("montant_tva"), ttc, impute,
                "ANNULE".equals(rs.getString("etat")) ? BigDecimal.ZERO.setScale(2) : ttc.subtract(impute), rs.getString("etat"),
                rs.getString("auteur"));
    }
}
