package s5.itu.projetgestion.service.approvisionnement.facturation;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import s5.itu.projetgestion.config.Acces;
import s5.itu.projetgestion.dto.auth.SessionUser;
import s5.itu.projetgestion.err.AccesRefuseException;
import s5.itu.projetgestion.model.commun.Document;
import s5.itu.projetgestion.model.commun.TypeDocument;
import s5.itu.projetgestion.repository.commun.TypeDocumentRepository;
import s5.itu.projetgestion.service.approvisionnement.facturation.ThreeWayMatchService.Ecart;
import s5.itu.projetgestion.service.approvisionnement.port.CommandeFacturationPort;
import s5.itu.projetgestion.service.approvisionnement.port.CompteurReferenceService;
import s5.itu.projetgestion.service.approvisionnement.port.FacturePaiementPort;
import s5.itu.projetgestion.service.approvisionnement.port.HistoEtatService;
import s5.itu.projetgestion.service.commun.FileStorageService;

/**
 * Bloc A4 — P5 : factures fournisseur (RG-FAC-01..08).
 * <ul>
 *   <li>1 facture = 1 BC ; chaque ligne ARTICLE référence une ligne de ce BC ; numéro fournisseur unique par fournisseur
 *       (hors factures annulées) ;</li>
 *   <li>validation = rapprochement 3 pièces ({@link ThreeWayMatchService}) : conforme → VALIDEE_A_PAYER et cumul
 *       facturé incrémenté (C4) de la quantité nette des avoirs QUANTITE ; sinon BLOQUEE_LITIGE + litiges ouverts ;</li>
 *   <li>déblocage par la Finance, interdit à qui a saisi ou validé une réception du BC (C4.aValideReceptionSurBc,
 *       RG-DRT-A02 n°2) : par imputation d'avoir (l'écart doit être couvert) ou par exception motivée + justificatif.</li>
 * </ul>
 */
@Service
@Transactional
public class FactureService {

    public static final String PREFIXE = "FAC";
    public static final String TYPE_ENTITE = "FACTURE_FOURNISSEUR";
    private static final String TYPE_DOC_LITIGE = "JUSTIFICATIF_LITIGE";
    private static final Set<String> ETATS_BC_FACTURABLES = Set.of("VALIDE", "ENVOYE", "PARTIELLEMENT_RECU", "RECU", "CLOTURE");
    private static final BigDecimal CENT = new BigDecimal("100");
    private static final BigDecimal TVA_DEFAUT_FRAIS = new BigDecimal("20.00");

    private final JdbcTemplate jdbc;
    private final ThreeWayMatchService match;
    private final CommandeFacturationPort commande;
    private final FacturePaiementPort reglement;
    private final CompteurReferenceService compteur;
    private final HistoEtatService histoEtat;
    private final FileStorageService fichiers;
    private final TypeDocumentRepository typesDocument;

    public FactureService(JdbcTemplate jdbc, ThreeWayMatchService match, CommandeFacturationPort commande,
                          FacturePaiementPort reglement, CompteurReferenceService compteur, HistoEtatService histoEtat,
                          FileStorageService fichiers, TypeDocumentRepository typesDocument) {
        this.jdbc = jdbc;
        this.match = match;
        this.commande = commande;
        this.reglement = reglement;
        this.compteur = compteur;
        this.histoEtat = histoEtat;
        this.fichiers = fichiers;
        this.typesDocument = typesDocument;
    }

    // ------------------------------------------------------------------ DTO

    public record LigneRequest(String typeLigne, Integer idBcLigne, String libelle, BigDecimal qte,
                               BigDecimal prixUnitaireHt, BigDecimal tauxTva) {}

    public record FactureRequest(Integer idBc, String numeroFournisseur, LocalDate dateFacture, LocalDate dateEcheance,
                                 List<LigneRequest> lignes) {}

    public record DeblocageRequest(String mode, String motif) {}

    public record FactureResumeDto(Integer id, String reference, Integer idTiers, String fournisseur, Integer idBc,
                                   String referenceBc, String numeroFournisseur, LocalDate dateFacture,
                                   LocalDate dateEcheance, BigDecimal totalHt, BigDecimal totalTva, BigDecimal totalTtc,
                                   BigDecimal resteAPayer, String etat, String saisiePar, Integer idUserSaisie,
                                   int nbLitigesOuverts, LocalDateTime dateCreation) {}

    public record FactureLigneDto(Integer id, String typeLigne, Integer idBcLigne, Integer idArticle, String sku,
                                  String libelle, BigDecimal qte, BigDecimal prixUnitaireHt, BigDecimal tauxTva,
                                  BigDecimal montantHt, BigDecimal montantTva, BigDecimal montantTtc,
                                  BigDecimal prixBc, BigDecimal qteAccepteeCumulee, BigDecimal qteFactureeCumulee) {}

    public record LitigeDto(Integer id, Integer idLigne, String typeEcart, BigDecimal ecartQte, BigDecimal ecartPrix,
                            String resolution, String motif, String motifResolution, Integer idDocumentJustificatif, String debloquePar,
                            LocalDateTime dateOuverture, LocalDateTime dateResolution) {}

    public record ImputationDto(Integer idAvoir, String referenceAvoir, String typeAvoir, BigDecimal montant,
                                LocalDateTime dateImputation) {}

    public record PaiementDto(Integer idPaiement, String referencePaiement, LocalDate date, String mode, BigDecimal montant) {}

    public record FactureFicheDto(FactureResumeDto entete, List<FactureLigneDto> lignes, List<LitigeDto> litiges,
                                  List<ImputationDto> avoirs, List<PaiementDto> paiements, boolean peutDebloquer,
                                  String motifInterdictionDeblocage) {}

    public record PageFactureDto(List<FactureResumeDto> content, int page, int size, long totalElements, int totalPages) {}

    // ------------------------------------------------------------------ Saisie

    public FactureFicheDto saisir(FactureRequest req, SessionUser su) {
        exigerFinance(su);
        if (req == null || req.idBc() == null) throw new IllegalArgumentException("Le bon de commande est obligatoire.");
        if (req.numeroFournisseur() == null || req.numeroFournisseur().isBlank()) {
            throw new IllegalArgumentException("Le numéro de facture du fournisseur est obligatoire.");
        }
        if (req.dateFacture() == null) throw new IllegalArgumentException("La date de facture est obligatoire.");
        if (req.lignes() == null || req.lignes().isEmpty()) throw new IllegalArgumentException("La facture doit avoir au moins une ligne.");
        List<Map<String, Object>> bcs = jdbc.queryForList(
                "SELECT reference, etat, id_tiers, conditions_paiement FROM bon_commande WHERE id = ?", req.idBc());
        if (bcs.isEmpty()) throw new IllegalArgumentException("Bon de commande introuvable : #" + req.idBc());
        Map<String, Object> bc = bcs.get(0);
        if (!ETATS_BC_FACTURABLES.contains((String) bc.get("etat"))) {
            throw new IllegalStateException("Le BC " + bc.get("reference") + " n'est pas facturable (état " + bc.get("etat") + ").");
        }
        Integer idTiers = (Integer) bc.get("id_tiers");
        String numero = req.numeroFournisseur().trim();
        Integer doublon = jdbc.queryForObject("""
                SELECT COUNT(*) FROM facture_fournisseur WHERE id_tiers = ? AND numero_fournisseur = ? AND etat <> 'ANNULEE'""",
                Integer.class, idTiers, numero);
        if (doublon != null && doublon > 0) {
            throw new IllegalStateException("La facture n° " + numero + " de ce fournisseur est déjà enregistrée.");
        }
        LocalDate echeance = req.dateEcheance() != null ? req.dateEcheance()
                : req.dateFacture().plusDays(((Number) bc.get("conditions_paiement")).longValue());
        if (echeance.isBefore(req.dateFacture())) throw new IllegalArgumentException("L'échéance précède la date de facture.");

        Map<Integer, Map<String, Object>> lignesBc = new LinkedHashMap<>();
        for (Map<String, Object> m : jdbc.queryForList(
                "SELECT id, id_article, taux_tva FROM bon_commande_ligne WHERE id_bc = ?", req.idBc())) {
            lignesBc.put((Integer) m.get("id"), m);
        }
        List<Object[]> inserts = new ArrayList<>();
        BigDecimal ht = BigDecimal.ZERO, tva = BigDecimal.ZERO;
        for (LigneRequest l : req.lignes()) {
            if (l == null) throw new IllegalArgumentException("Ligne de facture manquante.");
            String type = l.typeLigne() == null || l.typeLigne().isBlank() ? "ARTICLE" : l.typeLigne().trim().toUpperCase();
            BigDecimal pu = l.prixUnitaireHt();
            if (pu == null || pu.signum() < 0) throw new IllegalArgumentException("Le prix unitaire doit être positif ou nul.");
            BigDecimal qte;
            Integer idBcLigne = null, idArticle = null;
            String libelle = l.libelle() == null || l.libelle().isBlank() ? null : l.libelle().trim();
            BigDecimal taux;
            if ("ARTICLE".equals(type)) {
                Map<String, Object> bcl = lignesBc.get(l.idBcLigne());
                if (bcl == null) throw new IllegalArgumentException("La ligne de BC #" + l.idBcLigne() + " n'appartient pas au BC " + bc.get("reference") + ".");
                if (l.qte() == null || l.qte().signum() <= 0) throw new IllegalArgumentException("La quantité facturée doit être strictement positive.");
                qte = l.qte().setScale(4, RoundingMode.HALF_UP);
                idBcLigne = l.idBcLigne();
                idArticle = (Integer) bcl.get("id_article");
                taux = l.tauxTva() != null ? l.tauxTva() : (BigDecimal) bcl.get("taux_tva");
            } else if ("FRAIS".equals(type)) {
                if (libelle == null) throw new IllegalArgumentException("Le libellé d'une ligne de frais est obligatoire.");
                qte = (l.qte() == null ? BigDecimal.ONE : l.qte()).setScale(4, RoundingMode.HALF_UP);
                if (qte.signum() <= 0) throw new IllegalArgumentException("La quantité doit être strictement positive.");
                taux = l.tauxTva() != null ? l.tauxTva() : TVA_DEFAUT_FRAIS;
            } else {
                throw new IllegalArgumentException("Type de ligne invalide : " + type + " (attendus : ARTICLE, FRAIS).");
            }
            if (taux.signum() < 0 || taux.compareTo(CENT) > 0) throw new IllegalArgumentException("Taux de TVA invalide.");
            BigDecimal mht = qte.multiply(pu).setScale(2, RoundingMode.HALF_UP);
            BigDecimal mtva = mht.multiply(taux).divide(CENT, 2, RoundingMode.HALF_UP);
            ht = ht.add(mht);
            tva = tva.add(mtva);
            inserts.add(new Object[]{type, idBcLigne, idArticle, libelle, qte, pu.setScale(2, RoundingMode.HALF_UP),
                    taux.setScale(2, RoundingMode.HALF_UP), mht, mtva, mht.add(mtva)});
        }
        Integer id = jdbc.queryForObject("""
                INSERT INTO facture_fournisseur (reference, id_tiers, id_bc, numero_fournisseur, date_facture, date_echeance,
                                                 total_ht, total_tva, total_ttc, etat, id_user_saisie)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'SAISIE', ?) RETURNING id""", Integer.class,
                compteur.suivant(PREFIXE), idTiers, req.idBc(), numero, req.dateFacture(), echeance, ht, tva, ht.add(tva),
                su.getId());
        for (Object[] l : inserts) {
            jdbc.update("""
                    INSERT INTO facture_fournisseur_ligne (id_facture, type_ligne, id_bc_ligne, id_article, libelle, qte,
                                                           prix_unitaire_ht, taux_tva, montant_ht, montant_tva, montant_ttc)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""", id, l[0], l[1], l[2], l[3], l[4], l[5], l[6], l[7], l[8], l[9]);
        }
        histoEtat.tracer(TYPE_ENTITE, id, null, "SAISIE", su.getId(), null, "N° fournisseur " + numero);
        return fiche(id, su);
    }

    // ------------------------------------------------------------------ Rapprochement 3 pièces

    /** SAISIE → VALIDEE_A_PAYER (conforme) ou BLOQUEE_LITIGE (au moins un écart hors tolérance). */
    public FactureFicheDto rapprocher(Integer id, SessionUser su) {
        exigerFinance(su);
        Map<String, Object> f = verrouiller(id);
        if (!"SAISIE".equals(f.get("etat"))) {
            throw new IllegalStateException("Seule une facture saisie peut être rapprochée (état " + f.get("etat") + ").");
        }
        verrouillerLignesBc((Integer) f.get("id_bc"));
        List<Ecart> ecarts = match.rapprocher(id);
        if (ecarts.isEmpty()) {
            passerValidee(id, "SAISIE", su.getId(), "Rapprochement 3 pièces conforme");
        } else {
            for (Ecart e : ecarts) {
                jdbc.update("""
                        INSERT INTO litige_facture (id_facture, id_ligne, type_ecart, ecart_qte, ecart_prix, motif)
                        VALUES (?, ?, ?, ?, ?, ?)""", id, e.idLigneFacture(), e.type().name(), e.ecartQte(),
                        e.ecartPrix() == null ? null : e.ecartPrix().min(new BigDecimal("9999.9999")), e.message());
            }
            jdbc.update("UPDATE facture_fournisseur SET etat = 'BLOQUEE_LITIGE', version = version + 1 WHERE id = ?", id);
            histoEtat.tracer(TYPE_ENTITE, id, "SAISIE", "BLOQUEE_LITIGE", su.getId(), null, ecarts.size() + " écart(s) hors tolérance");
        }
        return fiche(id, su);
    }

    /**
     * Déblocage d'une facture BLOQUEE_LITIGE par la Finance (hors magasinier / contrôleur d'une réception du BC).
     * mode AVOIR : les avoirs imputés doivent couvrir les écarts ; mode EXCEPTION : motif + justificatif obligatoires.
     */
    public FactureFicheDto debloquer(Integer id, DeblocageRequest req, MultipartFile justificatif, SessionUser su) {
        exigerFinance(su);
        Map<String, Object> f = verrouiller(id);
        if (!"BLOQUEE_LITIGE".equals(f.get("etat"))) {
            throw new IllegalStateException("La facture " + f.get("reference") + " n'est pas bloquée en litige.");
        }
        Integer idBc = (Integer) f.get("id_bc");
        if (commande.aValideReceptionSurBc(idBc, su.getId())) {
            throw new AccesRefuseException("Vous avez saisi ou validé une réception de ce BC : un autre agent Finance doit "
                    + "débloquer le litige (RG-DRT-A02).");
        }
        String mode = req == null || req.mode() == null ? "" : req.mode().trim().toUpperCase();
        String motif = req == null || req.motif() == null || req.motif().isBlank() ? null : req.motif().trim();
        verrouillerLignesBc(idBc);
        String resolution;
        Integer idDoc = null;
        if ("EXCEPTION".equals(mode)) {
            if (motif == null) throw new IllegalArgumentException("Le motif de l'exception est obligatoire.");
            if (justificatif == null || justificatif.isEmpty()) {
                throw new IllegalArgumentException("Le justificatif de l'exception est obligatoire.");
            }
            TypeDocument type = typesDocument.findByLibelle(TYPE_DOC_LITIGE)
                    .orElseThrow(() -> new IllegalStateException("Type de document introuvable : " + TYPE_DOC_LITIGE));
            Document doc = fichiers.saveUpload(justificatif, type.getId());
            idDoc = doc.getId();
            resolution = "DEBLOQUE_EXCEPTION";
        } else if ("AVOIR".equals(mode)) {
            verifierEcartsCouvertsParAvoirs(id);
            resolution = "RESOLU_AVOIR";
        } else {
            throw new IllegalArgumentException("Mode de déblocage invalide (attendus : AVOIR, EXCEPTION).");
        }
        jdbc.update("""
                UPDATE litige_facture SET resolution = ?, id_user = ?, date_resolution = now(),
                       motif_resolution = ?, id_document_justificatif = COALESCE(?, id_document_justificatif)
                WHERE id_facture = ? AND resolution = 'OUVERT'""", resolution, su.getId(), motif, idDoc, id);
        passerValidee(id, "BLOQUEE_LITIGE", su.getId(),
                ("EXCEPTION".equals(mode) ? "Déblocage par exception : " + motif : "Litige résolu par avoir")
                        + (motif != null && "AVOIR".equals(mode) ? " — " + motif : ""));
        return fiche(id, su);
    }

    /** Mode AVOIR : quantités re-rapprochées net d'avoirs ; surfacturations de prix et de frais couvertes par avoirs FINANCIER. */
    private void verifierEcartsCouvertsParAvoirs(Integer id) {
        Integer nbAvoirs = jdbc.queryForObject("SELECT COUNT(*) FROM avoir_affectation WHERE id_facture = ?", Integer.class, id);
        if (nbAvoirs == null || nbAvoirs == 0) {
            throw new IllegalStateException("Aucun avoir n'est imputé sur cette facture : imputez un avoir ou débloquez par exception.");
        }
        List<Ecart> restants = match.rapprocher(id);
        List<String> qte = restants.stream().filter(e -> e.ecartQte() != null).map(Ecart::message).toList();
        if (!qte.isEmpty()) {
            throw new IllegalStateException("Écart de quantité non couvert par les avoirs : " + String.join(" ; ", qte));
        }
        BigDecimal aCouvrir = BigDecimal.ZERO;
        for (Ecart e : restants) {
            if (e.ecartPrix() != null) {
                Map<String, Object> l = jdbc.queryForMap("""
                        SELECT fl.qte, fl.prix_unitaire_ht, fl.taux_tva, bcl.prix_unitaire_ht AS pu_bc
                        FROM facture_fournisseur_ligne fl JOIN bon_commande_ligne bcl ON bcl.id = fl.id_bc_ligne
                        WHERE fl.id = ?""", e.idLigneFacture());
                BigDecimal surplus = ((BigDecimal) l.get("prix_unitaire_ht")).subtract((BigDecimal) l.get("pu_bc"));
                if (surplus.signum() <= 0) {
                    throw new IllegalStateException("Facturation sous le prix du BC : un avoir ne s'applique pas, débloquez par exception.");
                }
                aCouvrir = aCouvrir.add(ttc(surplus.multiply((BigDecimal) l.get("qte")), (BigDecimal) l.get("taux_tva")));
            } else if (e.type() == ThreeWayMatchService.TypeEcart.AUTRE) {
                aCouvrir = aCouvrir.add(excedentFraisTtc(id));
            }
        }
        BigDecimal financiers = jdbc.queryForObject("""
                SELECT COALESCE(SUM(aa.montant), 0) FROM avoir_affectation aa JOIN avoir_fournisseur a ON a.id = aa.id_avoir
                WHERE aa.id_facture = ? AND a.type_avoir = 'FINANCIER' AND a.etat <> 'ANNULE'""", BigDecimal.class, id);
        if (financiers.compareTo(aCouvrir.setScale(2, RoundingMode.HALF_UP)) < 0) {
            throw new IllegalStateException("Les avoirs financiers imputés (" + financiers.toPlainString()
                    + " Ar) ne couvrent pas la surfacturation (" + aCouvrir.setScale(2, RoundingMode.HALF_UP).toPlainString() + " Ar TTC).");
        }
    }

    private BigDecimal excedentFraisTtc(Integer id) {
        Map<String, Object> m = jdbc.queryForMap("""
                SELECT bc.frais_annexes_ht AS prevus,
                       (SELECT COALESCE(SUM(l.montant_ht), 0) FROM facture_fournisseur_ligne l JOIN facture_fournisseur f2 ON f2.id = l.id_facture
                        WHERE f2.id_bc = bc.id AND l.type_ligne = 'FRAIS'
                          AND (f2.id = f.id OR f2.etat IN ('VALIDEE_A_PAYER', 'PARTIELLEMENT_PAYEE', 'SOLDEE'))) AS factures,
                       (SELECT COALESCE(MAX(l.taux_tva), 0) FROM facture_fournisseur_ligne l
                        WHERE l.id_facture = f.id AND l.type_ligne = 'FRAIS') AS taux
                FROM facture_fournisseur f JOIN bon_commande bc ON bc.id = f.id_bc WHERE f.id = ?""", id);
        BigDecimal excedent = ((BigDecimal) m.get("factures")).subtract((BigDecimal) m.get("prevus")).max(BigDecimal.ZERO);
        return ttc(excedent, (BigDecimal) m.get("taux"));
    }

    /** VALIDEE_A_PAYER + cumul facturé (C4) de la quantité nette des avoirs QUANTITE déjà imputés (RG-FAC-03). */
    private void passerValidee(Integer id, String etatAvant, Integer idUser, String commentaire) {
        Map<Integer, BigDecimal> avoirs = match.quantitesAvoirsImputees(id);
        Map<Integer, BigDecimal> parLigne = new LinkedHashMap<>();
        jdbc.query("""
                SELECT id_bc_ligne, SUM(qte) FROM facture_fournisseur_ligne
                WHERE id_facture = ? AND type_ligne = 'ARTICLE' GROUP BY id_bc_ligne ORDER BY id_bc_ligne""",
                rs -> { parLigne.put(rs.getInt(1), rs.getBigDecimal(2)); }, id);
        parLigne.forEach((idBcLigne, qte) -> commande.ajouterQuantiteFacturee(idBcLigne,
                qte.subtract(avoirs.getOrDefault(idBcLigne, BigDecimal.ZERO)).max(BigDecimal.ZERO)));
        jdbc.update("UPDATE facture_fournisseur SET etat = 'VALIDEE_A_PAYER', version = version + 1 WHERE id = ?", id);
        histoEtat.tracer(TYPE_ENTITE, id, etatAvant, "VALIDEE_A_PAYER", idUser, null, commentaire);
        // Des avoirs imputés avant validation peuvent déjà solder la facture
        reglement.mettreAJourReglement(id, totalPaye(id));
        String apres = jdbc.queryForObject("SELECT etat FROM facture_fournisseur WHERE id = ?", String.class, id);
        if (!"VALIDEE_A_PAYER".equals(apres)) {
            histoEtat.tracer(TYPE_ENTITE, id, "VALIDEE_A_PAYER", apres, idUser, null, "Soldée par les avoirs imputés");
        }
    }

    // ------------------------------------------------------------------ Annulation

    public FactureFicheDto annuler(Integer id, String motif, SessionUser su) {
        exigerFinance(su);
        if (motif == null || motif.isBlank()) throw new IllegalArgumentException("Le motif d'annulation est obligatoire.");
        Map<String, Object> f = verrouiller(id);
        String etat = (String) f.get("etat");
        if (!Set.of("SAISIE", "BLOQUEE_LITIGE", "VALIDEE_A_PAYER").contains(etat)) {
            throw new IllegalStateException("Une facture " + etat + " ne peut pas être annulée.");
        }
        Integer imputations = jdbc.queryForObject("SELECT COUNT(*) FROM avoir_affectation WHERE id_facture = ?", Integer.class, id);
        Integer paiements = jdbc.queryForObject("SELECT COUNT(*) FROM paiement_affectation WHERE id_facture = ?", Integer.class, id);
        if ((imputations != null && imputations > 0) || (paiements != null && paiements > 0)) {
            throw new IllegalStateException("Des avoirs ou des paiements sont imputés sur cette facture : annulation impossible.");
        }
        if ("VALIDEE_A_PAYER".equals(etat)) {
            verrouillerLignesBc((Integer) f.get("id_bc"));
            jdbc.query("""
                    SELECT id_bc_ligne, SUM(qte) FROM facture_fournisseur_ligne
                    WHERE id_facture = ? AND type_ligne = 'ARTICLE' GROUP BY id_bc_ligne""",
                    rs -> { commande.retirerQuantiteFacturee(rs.getInt(1), rs.getBigDecimal(2)); }, id);
        }
        jdbc.update("UPDATE litige_facture SET resolution = 'ANNULE', date_resolution = now() WHERE id_facture = ? AND resolution = 'OUVERT'", id);
        jdbc.update("UPDATE facture_fournisseur SET etat = 'ANNULEE', version = version + 1 WHERE id = ?", id);
        histoEtat.tracer(TYPE_ENTITE, id, etat, "ANNULEE", su.getId(), null, motif.trim());
        return fiche(id, su);
    }

    // ------------------------------------------------------------------ Lecture

    private static final String SELECT_RESUME = """
            SELECT f.id, f.reference, f.id_tiers, t.raison_sociale, f.id_bc, bc.reference AS ref_bc, f.numero_fournisseur,
                   f.date_facture, f.date_echeance, f.total_ht, f.total_tva, f.total_ttc,
                   f.total_ttc
                     - COALESCE((SELECT SUM(aa.montant) FROM avoir_affectation aa JOIN avoir_fournisseur av ON av.id = aa.id_avoir
                                 WHERE aa.id_facture = f.id AND av.etat <> 'ANNULE'), 0)
                     - COALESCE((SELECT SUM(pa.montant) FROM paiement_affectation pa WHERE pa.id_facture = f.id), 0) AS reste,
                   f.etat, COALESCE(u.nom_complet, u.login) AS saisie_par, f.id_user_saisie,
                   (SELECT COUNT(*) FROM litige_facture l WHERE l.id_facture = f.id AND l.resolution = 'OUVERT') AS nb_litiges,
                   f.date_creation
            FROM facture_fournisseur f
            JOIN tiers t ON t.id = f.id_tiers
            JOIN bon_commande bc ON bc.id = f.id_bc
            JOIN "user" u ON u.id = f.id_user_saisie
            """;

    @Transactional(readOnly = true)
    public PageFactureDto lister(String etat, Integer idTiers, Integer idBc, Boolean echeanceProche, String q, int page, int size) {
        int p = Math.max(0, page);
        int s = Math.min(Math.max(1, size), 100);
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        List<Object> args = new ArrayList<>();
        if (etat != null && !etat.isBlank()) { where.append(" AND f.etat = ?"); args.add(etat.trim()); }
        if (idTiers != null) { where.append(" AND f.id_tiers = ?"); args.add(idTiers); }
        if (idBc != null) { where.append(" AND f.id_bc = ?"); args.add(idBc); }
        if (Boolean.TRUE.equals(echeanceProche)) {
            where.append(" AND f.etat IN ('VALIDEE_A_PAYER', 'PARTIELLEMENT_PAYEE') AND f.date_echeance <= CURRENT_DATE + ("
                    + "SELECT COALESCE(NULLIF(valeur, '')::integer, 7) FROM politique_appro WHERE cle = 'preavis_echeance_facture_jours')");
        }
        if (q != null && !q.isBlank()) {
            where.append(" AND (f.reference ILIKE ? OR f.numero_fournisseur ILIKE ? OR bc.reference ILIKE ? OR t.raison_sociale ILIKE ?)");
            String m = "%" + q.trim() + "%";
            for (int i = 0; i < 4; i++) args.add(m);
        }
        Long total = jdbc.queryForObject("""
                SELECT COUNT(*) FROM facture_fournisseur f JOIN tiers t ON t.id = f.id_tiers
                JOIN bon_commande bc ON bc.id = f.id_bc""" + where, Long.class, args.toArray());
        List<Object> a = new ArrayList<>(args);
        a.add(s);
        a.add((long) p * s);
        List<FactureResumeDto> contenu = jdbc.query(SELECT_RESUME + where
                + " ORDER BY f.date_creation DESC, f.id DESC LIMIT ? OFFSET ?", (rs, i) -> resume(rs), a.toArray());
        long tot = total == null ? 0 : total;
        return new PageFactureDto(contenu, p, s, tot, (int) ((tot + s - 1) / s));
    }

    @Transactional(readOnly = true)
    public FactureFicheDto fiche(Integer id, SessionUser su) {
        List<FactureResumeDto> e = jdbc.query(SELECT_RESUME + " WHERE f.id = ?", (rs, i) -> resume(rs), id);
        if (e.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Facture introuvable : #" + id);
        FactureResumeDto f = e.get(0);
        List<FactureLigneDto> lignes = jdbc.query("""
                SELECT l.id, l.type_ligne, l.id_bc_ligne, l.id_article, a.sku, COALESCE(l.libelle, a.libelle) AS libelle,
                       l.qte, l.prix_unitaire_ht, l.taux_tva, l.montant_ht, l.montant_tva, l.montant_ttc,
                       bcl.prix_unitaire_ht AS pu_bc, bcl.qte_acceptee_cumulee, bcl.qte_facturee_cumulee
                FROM facture_fournisseur_ligne l
                LEFT JOIN article a ON a.id = l.id_article
                LEFT JOIN bon_commande_ligne bcl ON bcl.id = l.id_bc_ligne
                WHERE l.id_facture = ? ORDER BY l.id""", (rs, i) -> new FactureLigneDto(rs.getInt("id"),
                rs.getString("type_ligne"), (Integer) rs.getObject("id_bc_ligne"), (Integer) rs.getObject("id_article"),
                rs.getString("sku"), rs.getString("libelle"), rs.getBigDecimal("qte"), rs.getBigDecimal("prix_unitaire_ht"),
                rs.getBigDecimal("taux_tva"), rs.getBigDecimal("montant_ht"), rs.getBigDecimal("montant_tva"),
                rs.getBigDecimal("montant_ttc"), rs.getBigDecimal("pu_bc"), rs.getBigDecimal("qte_acceptee_cumulee"),
                rs.getBigDecimal("qte_facturee_cumulee")), id);
        List<LitigeDto> litiges = jdbc.query("""
                SELECT l.id, l.id_ligne, l.type_ecart, l.ecart_qte, l.ecart_prix, l.resolution, l.motif, l.motif_resolution,
                       l.id_document_justificatif, COALESCE(u.nom_complet, u.login) AS par, l.date_ouverture, l.date_resolution
                FROM litige_facture l LEFT JOIN "user" u ON u.id = l.id_user WHERE l.id_facture = ? ORDER BY l.id""",
                (rs, i) -> new LitigeDto(rs.getInt("id"), (Integer) rs.getObject("id_ligne"), rs.getString("type_ecart"),
                        rs.getBigDecimal("ecart_qte"), rs.getBigDecimal("ecart_prix"), rs.getString("resolution"),
                        rs.getString("motif"), rs.getString("motif_resolution"), (Integer) rs.getObject("id_document_justificatif"), rs.getString("par"),
                        rs.getTimestamp("date_ouverture").toLocalDateTime(),
                        rs.getTimestamp("date_resolution") == null ? null : rs.getTimestamp("date_resolution").toLocalDateTime()), id);
        List<ImputationDto> avoirs = jdbc.query("""
                SELECT a.id, a.reference, a.type_avoir, aa.montant, aa.date_imputation
                FROM avoir_affectation aa JOIN avoir_fournisseur a ON a.id = aa.id_avoir
                WHERE aa.id_facture = ? ORDER BY aa.id""", (rs, i) -> new ImputationDto(rs.getInt("id"),
                rs.getString("reference"), rs.getString("type_avoir"), rs.getBigDecimal("montant"),
                rs.getTimestamp("date_imputation").toLocalDateTime()), id);
        List<PaiementDto> paiements = jdbc.query("""
                SELECT p.id, p.reference, p.date, p.mode, pa.montant
                FROM paiement_affectation pa JOIN paiement_fournisseur p ON p.id = pa.id_paiement
                WHERE pa.id_facture = ? ORDER BY p.date, p.id""", (rs, i) -> new PaiementDto(rs.getInt("id"),
                rs.getString("reference"), rs.getDate("date").toLocalDate(), rs.getString("mode"),
                rs.getBigDecimal("montant")), id);
        String interdit = null;
        if ("BLOQUEE_LITIGE".equals(f.etat())) {
            if (su == null || !Acces.aRole(su, Acces.FINANCE)) interdit = "Déblocage réservé à la Finance.";
            else if (commande.aValideReceptionSurBc(f.idBc(), su.getId())) {
                interdit = "Vous avez saisi ou validé une réception de ce BC (RG-DRT-A02).";
            }
        }
        return new FactureFicheDto(f, lignes, litiges, avoirs, paiements,
                "BLOQUEE_LITIGE".equals(f.etat()) && interdit == null, interdit);
    }

    public record BcLigneFacturableDto(Integer idBcLigne, String sku, String libelle, BigDecimal qteCommandee,
                                       BigDecimal qteAccepteeCumulee, BigDecimal qteFactureeCumulee,
                                       BigDecimal prixUnitaireHt, BigDecimal tauxTva) {}

    public record BcFacturableDto(Integer id, String reference, Integer idTiers, String fournisseur, String etat,
                                  Integer conditionsPaiement, BigDecimal fraisAnnexesHt, BigDecimal montantTtc,
                                  List<BcLigneFacturableDto> lignes) {}

    /** BC facturables (aide à la saisie) : lignes avec cumuls accepté / facturé pour pré-remplir les quantités. */
    @Transactional(readOnly = true)
    public List<BcFacturableDto> bcFacturables(String q) {
        String filtre = q == null || q.isBlank() ? "%" : "%" + q.trim() + "%";
        List<BcFacturableDto> bcs = jdbc.query("""
                SELECT bc.id, bc.reference, bc.id_tiers, t.raison_sociale, bc.etat, bc.conditions_paiement,
                       bc.frais_annexes_ht, bc.montant_ttc
                FROM bon_commande bc JOIN tiers t ON t.id = bc.id_tiers
                WHERE bc.etat IN ('VALIDE', 'ENVOYE', 'PARTIELLEMENT_RECU', 'RECU', 'CLOTURE')
                  AND (bc.reference ILIKE ? OR t.raison_sociale ILIKE ?)
                ORDER BY bc.date_creation DESC LIMIT 30""", (rs, i) -> new BcFacturableDto(rs.getInt("id"),
                rs.getString("reference"), rs.getInt("id_tiers"), rs.getString("raison_sociale"), rs.getString("etat"),
                rs.getInt("conditions_paiement"), rs.getBigDecimal("frais_annexes_ht"), rs.getBigDecimal("montant_ttc"),
                new ArrayList<>()), filtre, filtre);
        for (BcFacturableDto bc : bcs) {
            bc.lignes().addAll(jdbc.query("""
                    SELECT l.id, a.sku, a.libelle, l.qte_commandee, l.qte_acceptee_cumulee, l.qte_facturee_cumulee,
                           l.prix_unitaire_ht, l.taux_tva
                    FROM bon_commande_ligne l JOIN article a ON a.id = l.id_article WHERE l.id_bc = ? ORDER BY l.id""",
                    (rs, i) -> new BcLigneFacturableDto(rs.getInt("id"), rs.getString("sku"), rs.getString("libelle"),
                            rs.getBigDecimal("qte_commandee"), rs.getBigDecimal("qte_acceptee_cumulee"),
                            rs.getBigDecimal("qte_facturee_cumulee"), rs.getBigDecimal("prix_unitaire_ht"),
                            rs.getBigDecimal("taux_tva")), bc.id()));
        }
        return bcs;
    }

    // ------------------------------------------------------------------ Utilitaires

    private BigDecimal totalPaye(Integer id) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(montant), 0) FROM paiement_affectation WHERE id_facture = ?",
                BigDecimal.class, id);
    }

    private Map<String, Object> verrouiller(Integer id) {
        List<Map<String, Object>> r = jdbc.queryForList(
                "SELECT id, reference, etat, id_bc, id_tiers FROM facture_fournisseur WHERE id = ? FOR UPDATE", id);
        if (r.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Facture introuvable : #" + id);
        return r.get(0);
    }

    /** Sérialise les validations concurrentes de factures d'un même BC (cumuls facturés). */
    private void verrouillerLignesBc(Integer idBc) {
        jdbc.queryForList("SELECT id FROM bon_commande_ligne WHERE id_bc = ? ORDER BY id FOR UPDATE", idBc);
    }

    private static BigDecimal ttc(BigDecimal ht, BigDecimal taux) {
        return ht.add(ht.multiply(taux).divide(CENT, 6, RoundingMode.HALF_UP));
    }

    static void exigerFinance(SessionUser su) {
        if (su == null || !Acces.aRole(su, Acces.FINANCE)) {
            throw new AccesRefuseException("Action réservée au rôle Finance.");
        }
    }

    private static FactureResumeDto resume(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new FactureResumeDto(rs.getInt("id"), rs.getString("reference"), rs.getInt("id_tiers"),
                rs.getString("raison_sociale"), rs.getInt("id_bc"), rs.getString("ref_bc"),
                rs.getString("numero_fournisseur"), rs.getDate("date_facture").toLocalDate(),
                rs.getDate("date_echeance").toLocalDate(), rs.getBigDecimal("total_ht"), rs.getBigDecimal("total_tva"),
                rs.getBigDecimal("total_ttc"), rs.getBigDecimal("reste").setScale(2, RoundingMode.HALF_UP),
                rs.getString("etat"), rs.getString("saisie_par"), rs.getInt("id_user_saisie"), rs.getInt("nb_litiges"),
                rs.getTimestamp("date_creation").toLocalDateTime());
    }
}
