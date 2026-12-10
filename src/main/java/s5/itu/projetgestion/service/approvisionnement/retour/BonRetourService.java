package s5.itu.projetgestion.service.approvisionnement.retour;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import s5.itu.projetgestion.config.Acces;
import s5.itu.projetgestion.dto.auth.SessionUser;
import s5.itu.projetgestion.err.AccesRefuseException;
import s5.itu.projetgestion.model.approvisionnement.retour.BonRetour;
import s5.itu.projetgestion.model.approvisionnement.retour.BonRetourLigne;
import s5.itu.projetgestion.repository.approvisionnement.retour.BonRetourLigneRepository;
import s5.itu.projetgestion.repository.approvisionnement.retour.BonRetourRepository;
import s5.itu.projetgestion.service.approvisionnement.port.AvoirPort;
import s5.itu.projetgestion.service.approvisionnement.port.BonRetourSyncPort;
import s5.itu.projetgestion.service.approvisionnement.port.CompteurReferenceService;
import s5.itu.projetgestion.service.approvisionnement.port.HistoEtatService;
import s5.itu.projetgestion.service.approvisionnement.port.ReferentielLookupPort;
import s5.itu.projetgestion.service.approvisionnement.port.StockService;

/**
 * Bloc A3 — P4 : bons de retour fournisseur (RG-RET-03..04) et contrat C7 côté P4.
 * <ul>
 *   <li>un bon de retour (RET) porte sur une réception validée ; chaque ligne retourne au plus
 *       qte_refusee + qte_reintegree − qte_requalifiee − déjà retourné (dans l'unité d'achat du BC) ;</li>
 *   <li>validation idempotente (@Version + stock_impacte false → true) : sortie RETOUR_FOURNISSEUR depuis la
 *       QUARANTAINE du dépôt de réception, à coût nul, <b>sans modifier le reliquat du BC</b> ;</li>
 *   <li>suite = AVOIR : l'avoir QUANTITE est créé via C7 ({@link AvoirPort#creerDepuisRetour}) et le bon passe AVOIR_RECU ;
 *       suite = REMPLACEMENT : le bon passe REMPLACE quand la réception de remplacement est rattachée ;</li>
 *   <li>{@link BonRetourSyncPort#marquerAvoirRecu} : appelé par P5 si l'avoir est saisi manuellement en A4.</li>
 * </ul>
 */
@Service
@Transactional
public class BonRetourService implements BonRetourSyncPort {

    public static final String PREFIXE = "RET";
    public static final String TYPE_ENTITE = "BON_RETOUR";
    public static final String[] ROLES_SAISIE = {Acces.MAGASINIER, Acces.CONTROLEUR_QUALITE, Acces.RESPONSABLE_APPRO};
    private static final Set<String> SUITES = Set.of(BonRetour.SUITE_AVOIR, BonRetour.SUITE_REMPLACEMENT);

    private final BonRetourRepository repo;
    private final BonRetourLigneRepository ligneRepo;
    private final JdbcTemplate jdbc;
    private final StockService stock;
    private final ReferentielLookupPort referentiel;
    private final CompteurReferenceService compteur;
    private final HistoEtatService histoEtat;
    private final AvoirPort avoirPort;
    private final ReclamationService reclamationService;

    public BonRetourService(BonRetourRepository repo, BonRetourLigneRepository ligneRepo, JdbcTemplate jdbc,
                            StockService stock, ReferentielLookupPort referentiel, CompteurReferenceService compteur,
                            HistoEtatService histoEtat, AvoirPort avoirPort, ReclamationService reclamationService) {
        this.repo = repo;
        this.ligneRepo = ligneRepo;
        this.jdbc = jdbc;
        this.stock = stock;
        this.referentiel = referentiel;
        this.compteur = compteur;
        this.histoEtat = histoEtat;
        this.avoirPort = avoirPort;
        this.reclamationService = reclamationService;
    }

    // ------------------------------------------------------------------ DTO

    public record LigneRequest(Integer idReceptionLigne, BigDecimal quantite) {}

    public record BonRetourRequest(Integer idReception, Integer idReclamation, String suite, String motif,
                                   LocalDate dateRetour, List<LigneRequest> lignes) {}

    public record BonRetourResumeDto(Integer id, String reference, Integer idReception, String referenceReception,
                                     String referenceBc, Integer idReclamation, String referenceReclamation,
                                     Integer idTiers, String fournisseur, LocalDate dateRetour, String suite,
                                     String etat, String motif, String auteur, Integer idAvoir, String referenceAvoir,
                                     String referenceReceptionRemplacement, Integer version) {}

    public record BonRetourLigneDto(Integer id, Integer idReceptionLigne, Integer idArticle, String sku, String article,
                                    String unite, BigDecimal quantite, String numeroLot, BigDecimal prixUnitaireHt) {}

    public record BonRetourFicheDto(BonRetourResumeDto entete, List<BonRetourLigneDto> lignes) {}

    public record PageBonRetourDto(List<BonRetourResumeDto> content, int page, int size, long totalElements,
                                   int totalPages) {}

    // ------------------------------------------------------------------ Saisie

    public BonRetourFicheDto creer(BonRetourRequest req, SessionUser su) {
        exigerSaisie(su);
        if (req == null || req.idReception() == null) throw new IllegalArgumentException("La réception est obligatoire.");
        String suite = req.suite() == null ? "" : req.suite().trim().toUpperCase();
        if (!SUITES.contains(suite)) throw new IllegalArgumentException("Suite invalide (attendues : AVOIR, REMPLACEMENT).");
        if (req.motif() == null || req.motif().isBlank()) throw new IllegalArgumentException("Le motif du retour est obligatoire.");
        if (req.lignes() == null || req.lignes().isEmpty()) {
            throw new IllegalArgumentException("Le bon de retour doit contenir au moins une ligne.");
        }
        List<Map<String, Object>> rec = jdbc.queryForList("""
                SELECT r.reference, r.etat, bc.id_tiers FROM reception r JOIN bon_commande bc ON bc.id = r.id_bc
                WHERE r.id = ?""", req.idReception());
        if (rec.isEmpty()) throw new IllegalArgumentException("Réception introuvable : #" + req.idReception());
        if (!"VALIDEE".equals(rec.get(0).get("etat"))) {
            throw new IllegalStateException("Seule une réception validée peut faire l'objet d'un retour.");
        }
        // Un retour est la suite d'une réclamation : on réclame d'abord, on retourne ensuite.
        if (req.idReclamation() == null) {
            throw new IllegalArgumentException("Un retour doit être rattaché à une réclamation ouverte sur cette réception : "
                    + "enregistrez d'abord la réclamation.");
        }
        {
            List<Map<String, Object>> rc = jdbc.queryForList(
                    "SELECT id_reception, statut, reference FROM reclamation_fournisseur WHERE id = ?", req.idReclamation());
            if (rc.isEmpty()) throw new IllegalArgumentException("Réclamation introuvable : #" + req.idReclamation());
            if (!req.idReception().equals(rc.get(0).get("id_reception"))) {
                throw new IllegalArgumentException("La réclamation " + rc.get(0).get("reference") + " porte sur une autre réception.");
            }
            if ("CLOTUREE".equals(rc.get(0).get("statut"))) {
                throw new IllegalStateException("La réclamation " + rc.get(0).get("reference") + " est clôturée.");
            }
        }
        Map<Integer, Map<String, Object>> lignesRec = lignesReception(req.idReception(), false);
        Set<Integer> vues = new HashSet<>();
        for (LigneRequest l : req.lignes()) {
            if (l == null || l.idReceptionLigne() == null) throw new IllegalArgumentException("Ligne de réception manquante.");
            if (!vues.add(l.idReceptionLigne())) {
                throw new IllegalArgumentException("La ligne de réception #" + l.idReceptionLigne() + " est saisie deux fois.");
            }
            if (!lignesRec.containsKey(l.idReceptionLigne())) {
                throw new IllegalArgumentException("La ligne #" + l.idReceptionLigne() + " n'appartient pas à la réception.");
            }
            if (l.quantite() == null || l.quantite().signum() <= 0) {
                throw new IllegalArgumentException("La quantité retournée doit être strictement positive.");
            }
        }
        verifierRetournable(lignesRec, req.lignes(), null, false);

        BonRetour b = new BonRetour();
        b.setReference(compteur.suivant(PREFIXE));
        b.setIdReception(req.idReception());
        b.setIdReclamation(req.idReclamation());
        b.setIdTiers((Integer) rec.get(0).get("id_tiers"));
        if (req.dateRetour() != null) b.setDateRetour(req.dateRetour());
        b.setSuite(suite);
        b.setMotif(req.motif().trim());
        b.setIdUser(su.getId());
        b = repo.saveAndFlush(b);
        for (LigneRequest l : req.lignes()) {
            Map<String, Object> rl = lignesRec.get(l.idReceptionLigne());
            BonRetourLigne bl = new BonRetourLigne();
            bl.setIdBonRetour(b.getId());
            bl.setIdReceptionLigne(l.idReceptionLigne());
            bl.setIdArticle((Integer) rl.get("id_article"));
            bl.setQuantite(l.quantite().setScale(4, RoundingMode.HALF_UP));
            bl.setNumeroLot((String) rl.get("numero_lot"));
            ligneRepo.save(bl);
        }
        ligneRepo.flush();
        histoEtat.tracer(TYPE_ENTITE, b.getId(), null, BonRetour.ETAT_BROUILLON, su.getId(), null, suite);
        return fiche(b.getId());
    }

    /** Supprime un brouillon (libère les quantités réservées au retour). */
    public void supprimerBrouillon(Integer id, SessionUser su) {
        exigerSaisie(su);
        BonRetour b = charger(id, null);
        if (!BonRetour.ETAT_BROUILLON.equals(b.getEtat())) {
            throw new IllegalStateException("Seul un bon de retour en brouillon peut être supprimé.");
        }
        repo.delete(b);
    }

    // ------------------------------------------------------------------ Validation (sortie de quarantaine + C7)

    public BonRetourFicheDto valider(Integer id, Integer version, SessionUser su) {
        exigerSaisie(su);
        BonRetour b = charger(id, version);
        if (Boolean.TRUE.equals(b.getStockImpacte()) || !BonRetour.ETAT_BROUILLON.equals(b.getEtat())) {
            throw new IllegalStateException("Le bon de retour " + b.getReference() + " est déjà validé.");
        }
        b.setStockImpacte(true);
        b.setEtat(BonRetour.ETAT_VALIDE);
        try {
            repo.saveAndFlush(b);
        } catch (ObjectOptimisticLockingFailureException e) {
            throw new IllegalStateException("Le bon de retour " + b.getReference()
                    + " vient d'être modifié ou validé par un autre utilisateur : rechargez la fiche.");
        }
        // Verrou des lignes de réception : deux retours concurrents ne peuvent pas rendre plus que le refusé
        Map<Integer, Map<String, Object>> lignesRec = lignesReception(b.getIdReception(), true);
        List<BonRetourLigne> lignes = ligneRepo.findByIdBonRetourOrderByIdAsc(id);
        verifierRetournable(lignesRec, lignes.stream()
                .map(l -> new LigneRequest(l.getIdReceptionLigne(), l.getQuantite())).toList(), id, true);

        Integer idDepot = jdbc.queryForObject("SELECT id_depot FROM reception WHERE id = ?", Integer.class, b.getIdReception());
        Integer emplQuarantaine = null;
        for (BonRetourLigne l : lignes) {
            Map<String, Object> rl = lignesRec.get(l.getIdReceptionLigne());
            ReferentielLookupPort.ArticleInfoDto art = referentiel.lireArticle(l.getIdArticle());
            if (!art.estStockable()) continue;
            if (emplQuarantaine == null) emplQuarantaine = emplacementQuarantaine(idDepot);
            BigDecimal facteur = referentiel.facteurConversion(l.getIdArticle(), (Integer) rl.get("id_unite"));
            stock.enregistrerSortie(new StockService.SortieStockCmd("RETOUR_FOURNISSEUR", art.id(), emplQuarantaine,
                    idLot(art.id(), l.getNumeroLot()), l.getQuantite().multiply(facteur), "BON_RETOUR", id,
                    b.getReference() + " — " + b.getMotif(), su.getId()));
        }
        histoEtat.tracer(TYPE_ENTITE, id, BonRetour.ETAT_BROUILLON, BonRetour.ETAT_VALIDE, su.getId(), null, null);
        if (b.getIdReclamation() != null) reclamationService.prendreEnCharge(b.getIdReclamation(), su.getId(), b.getReference());

        if (BonRetour.SUITE_AVOIR.equals(b.getSuite())) {
            Integer idAvoir = avoirPort.creerDepuisRetour(id, su.getId());
            passerAvoirRecu(id, su.getId(), "Avoir #" + idAvoir + " créé depuis le retour (C7)");
        }
        return fiche(id);
    }

    /** suite = REMPLACEMENT : rattache la réception de remplacement (validée, même BC) et passe le bon à REMPLACE. */
    public BonRetourFicheDto marquerRemplace(Integer id, Integer idReceptionRemplacement, SessionUser su) {
        exigerSaisie(su);
        BonRetour b = charger(id, null);
        if (!BonRetour.SUITE_REMPLACEMENT.equals(b.getSuite())) {
            throw new IllegalStateException("Le bon de retour " + b.getReference() + " attend un avoir, pas un remplacement.");
        }
        if (!BonRetour.ETAT_VALIDE.equals(b.getEtat())) {
            throw new IllegalStateException("Le bon de retour " + b.getReference() + " doit être validé (état " + b.getEtat() + ").");
        }
        if (idReceptionRemplacement == null || idReceptionRemplacement.equals(b.getIdReception())) {
            throw new IllegalArgumentException("Indiquez la réception de remplacement (différente de la réception d'origine).");
        }
        Integer ok = jdbc.queryForObject("""
                SELECT COUNT(*) FROM reception r, reception o
                WHERE r.id = ? AND o.id = ? AND r.id_bc = o.id_bc AND r.etat = 'VALIDEE'""",
                Integer.class, idReceptionRemplacement, b.getIdReception());
        if (ok == null || ok == 0) {
            throw new IllegalArgumentException("La réception de remplacement doit être validée et porter sur le même BC.");
        }
        b.setIdReceptionRemplacement(idReceptionRemplacement);
        b.setEtat(BonRetour.ETAT_REMPLACE);
        repo.saveAndFlush(b);
        histoEtat.tracer(TYPE_ENTITE, id, BonRetour.ETAT_VALIDE, BonRetour.ETAT_REMPLACE, su.getId(), null,
                "Réception de remplacement #" + idReceptionRemplacement);
        return fiche(id);
    }

    /** C7 — appelé par P5 quand un avoir QUANTITE lié au bon est saisi manuellement. Idempotent. */
    @Override
    public void marquerAvoirRecu(Integer idBonRetour) {
        passerAvoirRecu(idBonRetour, null, "Avoir saisi en facturation (C7)");
    }

    private void passerAvoirRecu(Integer id, Integer idUser, String commentaire) {
        List<Map<String, Object>> r = jdbc.queryForList(
                "SELECT reference, etat, suite FROM bon_retour WHERE id = ? FOR UPDATE", id);
        if (r.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Bon de retour introuvable : #" + id);
        String etat = (String) r.get(0).get("etat");
        if (BonRetour.ETAT_AVOIR_RECU.equals(etat)) return;
        if (!BonRetour.SUITE_AVOIR.equals(r.get(0).get("suite")) || !BonRetour.ETAT_VALIDE.equals(etat)) {
            throw new IllegalStateException("Le bon de retour " + r.get(0).get("reference")
                    + " ne peut pas recevoir d'avoir (suite " + r.get(0).get("suite") + ", état " + etat + ").");
        }
        jdbc.update("UPDATE bon_retour SET etat = ?, version = version + 1 WHERE id = ?", BonRetour.ETAT_AVOIR_RECU, id);
        histoEtat.tracer(TYPE_ENTITE, id, etat, BonRetour.ETAT_AVOIR_RECU, idUser, null, commentaire);
    }

    // ------------------------------------------------------------------ Lecture

    private static final String SELECT_RESUME = """
            SELECT b.id, b.reference, b.id_reception, r.reference AS ref_rec, bc.reference AS ref_bc, b.id_reclamation,
                   rc.reference AS ref_rcl, b.id_tiers, t.raison_sociale, b.date_retour, b.suite, b.etat, b.motif,
                   COALESCE(u.nom_complet, u.login) AS auteur, av.id AS id_avoir, av.reference AS ref_avoir,
                   rr.reference AS ref_remplacement, b.version
            FROM bon_retour b
            JOIN reception r ON r.id = b.id_reception
            JOIN bon_commande bc ON bc.id = r.id_bc
            JOIN tiers t ON t.id = b.id_tiers
            JOIN "user" u ON u.id = b.id_user
            LEFT JOIN reclamation_fournisseur rc ON rc.id = b.id_reclamation
            LEFT JOIN reception rr ON rr.id = b.id_reception_remplacement
            LEFT JOIN LATERAL (SELECT a.id, a.reference FROM avoir_fournisseur a
                               WHERE a.id_bon_retour = b.id AND a.etat <> 'ANNULE' ORDER BY a.id LIMIT 1) av ON true
            """;

    @Transactional(readOnly = true)
    public PageBonRetourDto lister(String etat, String suite, Integer idReception, Integer idReclamation, String q,
                                   int page, int size) {
        int p = Math.max(0, page);
        int s = Math.min(Math.max(1, size), 100);
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        List<Object> args = new ArrayList<>();
        if (etat != null && !etat.isBlank()) { where.append(" AND b.etat = ?"); args.add(etat.trim()); }
        if (suite != null && !suite.isBlank()) { where.append(" AND b.suite = ?"); args.add(suite.trim()); }
        if (idReception != null) { where.append(" AND b.id_reception = ?"); args.add(idReception); }
        if (idReclamation != null) { where.append(" AND b.id_reclamation = ?"); args.add(idReclamation); }
        if (q != null && !q.isBlank()) {
            where.append(" AND (b.reference ILIKE ? OR r.reference ILIKE ? OR bc.reference ILIKE ? OR t.raison_sociale ILIKE ?)");
            String m = "%" + q.trim() + "%";
            for (int i = 0; i < 4; i++) args.add(m);
        }
        Long total = jdbc.queryForObject("""
                SELECT COUNT(*) FROM bon_retour b JOIN reception r ON r.id = b.id_reception
                JOIN bon_commande bc ON bc.id = r.id_bc JOIN tiers t ON t.id = b.id_tiers""" + where,
                Long.class, args.toArray());
        List<Object> a = new ArrayList<>(args);
        a.add(s);
        a.add((long) p * s);
        List<BonRetourResumeDto> contenu = jdbc.query(
                SELECT_RESUME + where + " ORDER BY b.date_retour DESC, b.id DESC LIMIT ? OFFSET ?",
                (rs, i) -> resume(rs), a.toArray());
        long tot = total == null ? 0 : total;
        return new PageBonRetourDto(contenu, p, s, tot, (int) ((tot + s - 1) / s));
    }

    @Transactional(readOnly = true)
    public BonRetourFicheDto fiche(Integer id) {
        List<BonRetourResumeDto> e = jdbc.query(SELECT_RESUME + " WHERE b.id = ?", (rs, i) -> resume(rs), id);
        if (e.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Bon de retour introuvable : #" + id);
        List<BonRetourLigneDto> lignes = jdbc.query("""
                SELECT bl.id, bl.id_reception_ligne, bl.id_article, a.sku, a.libelle, um.libelle AS unite, bl.quantite,
                       bl.numero_lot, bcl.prix_unitaire_ht
                FROM bon_retour_ligne bl
                JOIN reception_ligne rl ON rl.id = bl.id_reception_ligne
                JOIN bon_commande_ligne bcl ON bcl.id = rl.id_bc_ligne
                JOIN article a ON a.id = bl.id_article
                JOIN unite_mesure um ON um.id = rl.id_unite
                WHERE bl.id_bon_retour = ? ORDER BY bl.id""", (rs, i) -> new BonRetourLigneDto(
                rs.getInt("id"), rs.getInt("id_reception_ligne"), rs.getInt("id_article"), rs.getString("sku"),
                rs.getString("libelle"), rs.getString("unite"), rs.getBigDecimal("quantite"),
                rs.getString("numero_lot"), rs.getBigDecimal("prix_unitaire_ht")), id);
        return new BonRetourFicheDto(e.get(0), lignes);
    }

    // ------------------------------------------------------------------ Règles

    /**
     * Quantité retournable = refusée − requalifiée − déjà engagée sur les autres bons de retour.
     * À la saisie, les brouillons réservent leur quantité ; à la validation (sous verrou des lignes de réception),
     * seuls les retours déjà sortis du stock comptent, pour qu'un brouillon ne bloque pas la validation d'un autre.
     */
    private void verifierRetournable(Map<Integer, Map<String, Object>> lignesRec, List<LigneRequest> lignes,
                                     Integer idBonExclu, boolean validesSeulement) {
        for (LigneRequest l : lignes) {
            Map<String, Object> rl = lignesRec.get(l.idReceptionLigne());
            BigDecimal dejaRetourne = jdbc.queryForObject("""
                    SELECT COALESCE(SUM(bl.quantite), 0) FROM bon_retour_ligne bl JOIN bon_retour b ON b.id = bl.id_bon_retour
                    WHERE bl.id_reception_ligne = ? AND (?::integer IS NULL OR b.id <> ?)
                      AND (NOT ? OR b.stock_impacte)""",
                    BigDecimal.class, l.idReceptionLigne(), idBonExclu, idBonExclu, validesSeulement);
            BigDecimal retournable = ((BigDecimal) rl.get("qte_refusee")).add((BigDecimal) rl.get("qte_reintegree"))
                    .subtract((BigDecimal) rl.get("qte_requalifiee")).subtract(dejaRetourne);
            if (l.quantite().compareTo(retournable) > 0) {
                throw new IllegalStateException("Retour de " + l.quantite().stripTrailingZeros().toPlainString() + " "
                        + rl.get("sku") + " impossible : seules " + retournable.max(BigDecimal.ZERO).stripTrailingZeros()
                        .toPlainString() + " unité(s) restent en quarantaine pour cette ligne.");
            }
        }
    }

    private Map<Integer, Map<String, Object>> lignesReception(Integer idReception, boolean verrou) {
        Map<Integer, Map<String, Object>> res = new LinkedHashMap<>();
        for (Map<String, Object> m : jdbc.queryForList("""
                SELECT rl.id, rl.id_article, rl.id_unite, rl.qte_refusee, rl.qte_requalifiee, rl.qte_reintegree, rl.numero_lot, a.sku
                FROM reception_ligne rl JOIN article a ON a.id = rl.id_article
                WHERE rl.id_reception = ? ORDER BY rl.id""" + (verrou ? " FOR UPDATE OF rl" : ""), idReception)) {
            res.put((Integer) m.get("id"), m);
        }
        return res;
    }

    private Integer emplacementQuarantaine(Integer idDepot) {
        List<Integer> ids = jdbc.queryForList(
                "SELECT id FROM emplacement WHERE id_depot = ? AND type = 'QUARANTAINE' AND actif = true ORDER BY id",
                Integer.class, idDepot);
        if (ids.isEmpty()) throw new IllegalStateException("Le dépôt de réception n'a aucun emplacement QUARANTAINE actif.");
        return ids.get(0);
    }

    private Integer idLot(Integer idArticle, String numero) {
        if (numero == null) return null;
        List<Integer> ids = jdbc.queryForList("SELECT id FROM lot_serie WHERE id_article = ? AND numero = ?",
                Integer.class, idArticle, numero);
        return ids.isEmpty() ? null : ids.get(0);
    }

    private BonRetour charger(Integer id, Integer version) {
        BonRetour b = repo.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Bon de retour introuvable : #" + id));
        if (version != null && !version.equals(b.getVersion())) {
            throw new IllegalStateException("Le bon de retour " + b.getReference()
                    + " a été modifié entre-temps (version " + b.getVersion() + ") : rechargez la fiche.");
        }
        return b;
    }

    private static void exigerSaisie(SessionUser su) {
        if (su == null || !Acces.aRole(su, ROLES_SAISIE)) {
            throw new AccesRefuseException("Vous n'êtes pas habilité à gérer les bons de retour.");
        }
    }

    private static BonRetourResumeDto resume(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new BonRetourResumeDto(rs.getInt("id"), rs.getString("reference"), rs.getInt("id_reception"),
                rs.getString("ref_rec"), rs.getString("ref_bc"), (Integer) rs.getObject("id_reclamation"),
                rs.getString("ref_rcl"), rs.getInt("id_tiers"), rs.getString("raison_sociale"),
                rs.getDate("date_retour").toLocalDate(), rs.getString("suite"), rs.getString("etat"),
                rs.getString("motif"), rs.getString("auteur"), (Integer) rs.getObject("id_avoir"),
                rs.getString("ref_avoir"), rs.getString("ref_remplacement"), rs.getInt("version"));
    }
}
