package s5.itu.projetgestion.service.approvisionnement.reception;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import s5.itu.projetgestion.config.Acces;
import s5.itu.projetgestion.dto.auth.SessionUser;
import s5.itu.projetgestion.err.AccesRefuseException;
import s5.itu.projetgestion.model.approvisionnement.reception.Reception;
import s5.itu.projetgestion.model.approvisionnement.reception.ReceptionLigne;
import s5.itu.projetgestion.repository.approvisionnement.reception.ReceptionLigneRepository;
import s5.itu.projetgestion.repository.approvisionnement.reception.ReceptionRepository;
import s5.itu.projetgestion.service.approvisionnement.port.CompteurReferenceService;
import s5.itu.projetgestion.service.approvisionnement.port.HistoEtatService;
import s5.itu.projetgestion.service.approvisionnement.port.ImmobilisationPort;
import s5.itu.projetgestion.service.approvisionnement.port.PolitiqueApproService;
import s5.itu.projetgestion.service.approvisionnement.port.ReferentielLookupPort;
import s5.itu.projetgestion.service.approvisionnement.port.ReferentielLookupPort.ArticleInfoDto;
import s5.itu.projetgestion.service.approvisionnement.port.StockService;
import s5.itu.projetgestion.service.approvisionnement.commande.EngagementAchatService;
import s5.itu.projetgestion.service.approvisionnement.retour.NoteQualiteService;
import s5.itu.projetgestion.service.notification.NotificationService;

/**
 * Bloc A3 — P4 : réceptions fournisseur (RG-REC-01..09).
 * <ul>
 *   <li>qte_recue = qte_acceptee + qte_refusee, cumuls tenus dans l'unité d'achat de la ligne de BC ;</li>
 *   <li>surplus interdit par défaut ; avec autoriser_surplus (motif obligatoire) plafonné à qte_commandee × (1 + 10 %),
 *       et montant_engage_ht du BC recalculé ;</li>
 *   <li>validation idempotente : @Version de la réception + garde stock_impacte false → true, lignes de BC verrouillées
 *       (FOR UPDATE) pour que deux réceptions concurrentes ne dépassent pas ensemble la quantité commandée ;</li>
 *   <li>acceptée → DISPONIBLE au prix BC ; refusée → QUARANTAINE à coût nul ; SERVICE = « service fait » sans mouvement ;
 *       IMMOBILISATION → une fiche par unité acceptée (C6) ;</li>
 *   <li>contrôle qualité facultatif : une réception en CONTROLE_QUALITE n'est validée que par un contrôleur qualité
 *       distinct du magasinier ;</li>
 *   <li>RG-REC-08 : requalification QUARANTAINE → DISPONIBLE au prix BC (C2), cumul accepté et engagé mis à jour ;</li>
 *   <li>la note qualité du fournisseur est recalculée à chaque validation / requalification.</li>
 * </ul>
 */
@Service
@Transactional
public class ReceptionService {

    public static final String PREFIXE = "BR";
    public static final String TYPE_ENTITE = "RECEPTION";
    public static final String TYPE_ENTITE_BC = "BON_COMMANDE";
    public static final String CLE_PLAFOND_SURPLUS = "plafond_surplus_reception_pct";
    private static final BigDecimal PLAFOND_SURPLUS_DEFAUT = new BigDecimal("10");
    private static final BigDecimal CENT = new BigDecimal("100");
    /** Un BC n'est livrable qu'une fois envoyé au fournisseur : pas de réception sur un BC seulement VALIDE. */
    private static final Set<String> ETATS_BC_RECEVABLES = Set.of("ENVOYE", "PARTIELLEMENT_RECU");
    private static final Set<String> ETATS_RECEPTION_OUVERTS = Set.of(Reception.ETAT_BROUILLON, Reception.ETAT_CONTROLE_QUALITE);

    public static final String[] ROLES_SAISIE = {Acces.MAGASINIER, Acces.RESPONSABLE_APPRO};
    public static final String[] ROLES_VALIDATION = {Acces.MAGASINIER, Acces.CONTROLEUR_QUALITE, Acces.RESPONSABLE_APPRO};

    private final ReceptionRepository receptionRepo;
    private final ReceptionLigneRepository ligneRepo;
    private final JdbcTemplate jdbc;
    private final StockService stock;
    private final ReferentielLookupPort referentiel;
    private final CompteurReferenceService compteur;
    private final PolitiqueApproService politique;
    private final HistoEtatService histoEtat;
    private final ObjectProvider<ImmobilisationPort> immobilisation;
    private final EngagementAchatService engagement;
    private final NoteQualiteService noteQualite;
    private final ObjectProvider<NotificationService> notifications;

    public ReceptionService(ReceptionRepository receptionRepo, ReceptionLigneRepository ligneRepo, JdbcTemplate jdbc,
                            StockService stock, ReferentielLookupPort referentiel, CompteurReferenceService compteur,
                            PolitiqueApproService politique, HistoEtatService histoEtat,
                            ObjectProvider<ImmobilisationPort> immobilisation, EngagementAchatService engagement,
                            NoteQualiteService noteQualite, ObjectProvider<NotificationService> notifications) {
        this.receptionRepo = receptionRepo;
        this.ligneRepo = ligneRepo;
        this.jdbc = jdbc;
        this.stock = stock;
        this.referentiel = referentiel;
        this.compteur = compteur;
        this.politique = politique;
        this.histoEtat = histoEtat;
        this.immobilisation = immobilisation;
        this.engagement = engagement;
        this.noteQualite = noteQualite;
        this.notifications = notifications;
    }

    // ------------------------------------------------------------------ DTO

    public record LigneRequest(Integer idBcLigne, BigDecimal qteBl, BigDecimal qteRecue, BigDecimal qteAcceptee,
                               BigDecimal qteRefusee, String numeroLot, LocalDate dateExpiration,
                               String numerosSerie, String motifRefus) {}

    public record ReceptionRequest(Integer idBc, Integer idDepot, String numBl, LocalDate dateReception,
                                   Boolean autoriserSurplus, String motifSurplus, List<LigneRequest> lignes) {}

    public record ReceptionResumeDto(Integer id, String reference, Integer idBc, String referenceBc, Integer idTiers,
                                     String fournisseur, String depot, String numBl, LocalDate dateReception,
                                     String etat, boolean autoriserSurplus, String magasinier,
                                     String controleurQualite, LocalDateTime dateValidation, Integer version) {}

    public record ReceptionLigneDto(Integer id, Integer idBcLigne, Integer idArticle, String sku, String article,
                                    String unite, BigDecimal qteCommandee, BigDecimal qteAccepteeCumulee,
                                    BigDecimal qteBl, BigDecimal qteRecue, BigDecimal qteAcceptee,
                                    BigDecimal qteRefusee, BigDecimal qteRequalifiee, BigDecimal qteRetournee,
                                    String numeroLot, LocalDate dateExpiration, String motifRefus,
                                    BigDecimal qteReintegree) {}

    public record ActionsReceptionDto(boolean peutModifier, boolean peutEnvoyerAuControle, boolean peutValider,
                                      boolean peutAnnuler, boolean peutRequalifier, boolean peutReclamer,
                                      boolean peutRetourner) {}

    public record ReceptionFicheDto(ReceptionResumeDto entete, String motifSurplus, List<ReceptionLigneDto> lignes,
                                    ActionsReceptionDto actions) {}

    public record RequalificationRequest(BigDecimal quantite, String motif) {}

    public record LignePreparationDto(Integer idBcLigne, Integer idArticle, String sku, String article, String categorie,
                                      String tracabilite, String unite, BigDecimal qteCommandee,
                                      BigDecimal qteAccepteeCumulee, BigDecimal reliquat, BigDecimal prixUnitaireHt) {}

    public record PreparationDto(Integer idBc, String referenceBc, String etatBc, String fournisseur, Integer idDepot,
                                 String depot, BigDecimal plafondSurplusPct, List<LignePreparationDto> lignes) {}

    public record PageReceptionDto(List<ReceptionResumeDto> content, int page, int size, long totalElements,
                                   int totalPages) {}

    // ------------------------------------------------------------------ Saisie

    public ReceptionFicheDto creer(ReceptionRequest req, SessionUser su) {
        exigerRole(su, ROLES_SAISIE, "saisir une réception");
        if (req == null || req.idBc() == null) throw new IllegalArgumentException("Le bon de commande est obligatoire.");
        if (req.numBl() == null || req.numBl().isBlank()) {
            throw new IllegalArgumentException("Le numéro de bon de livraison est obligatoire.");
        }
        Map<String, Object> bc = lireBc(req.idBc(), false);
        if (!ETATS_BC_RECEVABLES.contains((String) bc.get("etat"))) {
            throw new IllegalStateException("Le bon de commande " + bc.get("reference") + " n'est pas réceptionnable (état "
                    + bc.get("etat") + ").");
        }
        boolean surplus = Boolean.TRUE.equals(req.autoriserSurplus());
        if (surplus && (req.motifSurplus() == null || req.motifSurplus().isBlank())) {
            throw new IllegalArgumentException("Le motif est obligatoire pour autoriser un surplus.");
        }
        if (req.lignes() == null || req.lignes().isEmpty()) {
            throw new IllegalArgumentException("La réception doit contenir au moins une ligne.");
        }
        Integer idDepot = req.idDepot() != null ? req.idDepot() : (Integer) bc.get("id_depot");
        Map<Integer, Map<String, Object>> lignesBc = lignesBc(req.idBc(), false);
        Set<Integer> vues = new HashSet<>();
        for (LigneRequest l : req.lignes()) {
            if (l == null || l.idBcLigne() == null) throw new IllegalArgumentException("Ligne de BC manquante.");
            if (!vues.add(l.idBcLigne())) {
                throw new IllegalArgumentException("La ligne de BC #" + l.idBcLigne() + " est saisie deux fois.");
            }
            if (!lignesBc.containsKey(l.idBcLigne())) {
                throw new IllegalArgumentException("La ligne #" + l.idBcLigne() + " n'appartient pas au BC " + bc.get("reference") + ".");
            }
            verifierVentilation(l);
        }
        // Contrôle anticipé du surplus (refait sous verrou à la validation)
        verifierSurplus(lignesBc, req.lignes().stream()
                .collect(Collectors.toMap(LigneRequest::idBcLigne, l -> q4(l.qteAcceptee()))), surplus);

        Reception r = new Reception();
        r.setReference(compteur.suivant(PREFIXE));
        r.setIdBc(req.idBc());
        r.setIdDepot(idDepot);
        r.setNumBl(req.numBl().trim());
        if (req.dateReception() != null) r.setDateReception(req.dateReception());
        r.setAutoriserSurplus(surplus);
        r.setMotifSurplus(surplus ? req.motifSurplus().trim() : null);
        r.setIdMagasinier(su.getId());
        r = receptionRepo.saveAndFlush(r);
        for (LigneRequest l : req.lignes()) {
            ligneRepo.save(nouvelleLigne(r.getId(), l, lignesBc.get(l.idBcLigne())));
        }
        ligneRepo.flush();
        histoEtat.tracer(TYPE_ENTITE, r.getId(), null, Reception.ETAT_BROUILLON, su.getId(), null,
                "BL " + r.getNumBl() + " sur " + bc.get("reference"));
        return fiche(r.getId());
    }

    /** BROUILLON → CONTROLE_QUALITE : le magasinier transmet au contrôleur qualité. */
    public ReceptionFicheDto envoyerAuControle(Integer id, Integer version, SessionUser su) {
        exigerRole(su, ROLES_SAISIE, "transmettre une réception au contrôle qualité");
        Reception r = charger(id, version);
        if (!Reception.ETAT_BROUILLON.equals(r.getEtat())) {
            throw new IllegalStateException("Seule une réception en brouillon peut être transmise au contrôle qualité.");
        }
        r.setEtat(Reception.ETAT_CONTROLE_QUALITE);
        receptionRepo.saveAndFlush(r);
        histoEtat.tracer(TYPE_ENTITE, id, Reception.ETAT_BROUILLON, Reception.ETAT_CONTROLE_QUALITE, su.getId(), null, null);
        return fiche(id);
    }

    public ReceptionFicheDto annuler(Integer id, Integer version, String motif, SessionUser su) {
        exigerRole(su, ROLES_SAISIE, "annuler une réception");
        Reception r = charger(id, version);
        if (!ETATS_RECEPTION_OUVERTS.contains(r.getEtat())) {
            throw new IllegalStateException("Une réception validée ou annulée ne peut plus être annulée.");
        }
        String avant = r.getEtat();
        r.setEtat(Reception.ETAT_ANNULEE);
        receptionRepo.saveAndFlush(r);
        histoEtat.tracer(TYPE_ENTITE, id, avant, Reception.ETAT_ANNULEE, su.getId(), null, vide(motif));
        return fiche(id);
    }

    // ------------------------------------------------------------------ Validation (RG-REC-04..07)

    /**
     * Valide la réception une seule fois : la garde stock_impacte et la version sont écrites et flushées
     * avant tout mouvement, si bien qu'une seconde validation concurrente échoue (409) sans toucher au stock.
     */
    public ReceptionFicheDto valider(Integer id, Integer version, SessionUser su) {
        exigerRole(su, ROLES_VALIDATION, "valider une réception");
        Reception r = charger(id, version);
        if (Boolean.TRUE.equals(r.getStockImpacte()) || Reception.ETAT_VALIDEE.equals(r.getEtat())) {
            throw new IllegalStateException("La réception " + r.getReference() + " est déjà validée.");
        }
        if (!ETATS_RECEPTION_OUVERTS.contains(r.getEtat())) {
            throw new IllegalStateException("La réception " + r.getReference() + " est " + r.getEtat() + ".");
        }
        String avant = r.getEtat();
        if (Reception.ETAT_CONTROLE_QUALITE.equals(avant)) {
            // Contrôle qualité demandé : deux personnes distinctes (saisie / contrôle)
            if (!Acces.aRole(su, Acces.CONTROLEUR_QUALITE)) {
                throw new AccesRefuseException("Réception en contrôle qualité : validation réservée au contrôleur qualité.");
            }
            if (su.getId().equals(r.getIdMagasinier())) {
                throw new AccesRefuseException("Le contrôle qualité doit être fait par une autre personne que le magasinier.");
            }
        }
        r.setStockImpacte(true);
        r.setEtat(Reception.ETAT_VALIDEE);
        r.setDateValidation(LocalDateTime.now());
        if (Reception.ETAT_CONTROLE_QUALITE.equals(avant)
                || (Acces.aRole(su, Acces.CONTROLEUR_QUALITE) && !su.getId().equals(r.getIdMagasinier()))) {
            r.setIdControleurQualite(su.getId());
        }
        try {
            receptionRepo.saveAndFlush(r);
        } catch (ObjectOptimisticLockingFailureException e) {
            throw new IllegalStateException("La réception " + r.getReference()
                    + " vient d'être modifiée ou validée par un autre utilisateur : rechargez la fiche.");
        }

        Map<String, Object> bc = lireBc(r.getIdBc(), true);
        if (!ETATS_BC_RECEVABLES.contains((String) bc.get("etat"))) {
            throw new IllegalStateException("Le bon de commande " + bc.get("reference") + " n'est plus réceptionnable (état "
                    + bc.get("etat") + ").");
        }
        // Verrou des lignes de BC : sérialise les validations concurrentes sur un même BC (non-surplus garanti)
        Map<Integer, Map<String, Object>> lignesBc = lignesBc(r.getIdBc(), true);
        List<ReceptionLigne> lignes = ligneRepo.findByIdReceptionOrderByIdAsc(id);
        if (lignes.isEmpty()) throw new IllegalStateException("La réception n'a aucune ligne.");
        verifierSurplus(lignesBc, lignes.stream().collect(Collectors.toMap(ReceptionLigne::getIdBcLigne,
                ReceptionLigne::getQteAcceptee)), Boolean.TRUE.equals(r.getAutoriserSurplus()));

        Integer emplDispo = null;
        Integer emplQuarantaine = null;
        for (ReceptionLigne l : lignes) {
            Map<String, Object> bcl = lignesBc.get(l.getIdBcLigne());
            ArticleInfoDto art = referentiel.lireArticle(l.getIdArticle());
            BigDecimal facteur = referentiel.facteurConversion(l.getIdArticle(), l.getIdUnite());
            BigDecimal pu = (BigDecimal) bcl.get("prix_unitaire_ht");
            if (art.estStockable()) {
                if ("LOT".equals(art.tracabilite()) && l.getNumeroLot() == null) {
                    throw new IllegalArgumentException("Numéro de lot obligatoire pour " + art.sku() + " (article tracé par lot).");
                }
                Integer idLot = lot(art, l);
                if (l.getQteAcceptee().signum() > 0) {
                    if (emplDispo == null) emplDispo = emplacement(r.getIdDepot(), "DISPONIBLE");
                    stock.enregistrerEntree(new StockService.EntreeStockCmd("RECEPTION", art.id(), emplDispo, idLot,
                            l.getQteAcceptee().multiply(facteur), pu.divide(facteur, 6, RoundingMode.HALF_UP),
                            "RECEPTION", id, r.getReference() + " — BL " + r.getNumBl(), su.getId()));
                }
                if (l.getQteRefusee().signum() > 0) {
                    if (emplQuarantaine == null) emplQuarantaine = emplacement(r.getIdDepot(), "QUARANTAINE");
                    stock.enregistrerEntree(new StockService.EntreeStockCmd("RECEPTION", art.id(), emplQuarantaine, idLot,
                            l.getQteRefusee().multiply(facteur), BigDecimal.ZERO, "RECEPTION", id,
                            r.getReference() + " — refus : " + (l.getMotifRefus() == null ? "" : l.getMotifRefus()),
                            su.getId()));
                }
            }
            ImmobilisationPort c6 = immobilisation.getIfAvailable();
            if (c6 != null && "IMMOBILISATION".equals(art.categorie()) && l.getQteAcceptee().signum() > 0) {
                c6.creerDepuisReception(l.getId(), art.id(),
                        l.getQteAcceptee().multiply(facteur).setScale(0, RoundingMode.DOWN).intValueExact(),
                        pu.divide(facteur, 2, RoundingMode.HALF_UP), r.getDateReception());
            }
            jdbc.update("""
                    UPDATE bon_commande_ligne SET qte_acceptee_cumulee = qte_acceptee_cumulee + ?, version = version + 1
                    WHERE id = ?""", l.getQteAcceptee(), l.getIdBcLigne());
        }
        recalculerMontantEngage(r.getIdBc());
        majEtatBc(r.getIdBc(), (String) bc.get("etat"), su.getId(), r.getReference());
        histoEtat.tracer(TYPE_ENTITE, id, avant, Reception.ETAT_VALIDEE, su.getId(), null,
                Reception.ETAT_CONTROLE_QUALITE.equals(avant) ? "Validée après contrôle qualité" : null);
        noteQualite.recalculer((Integer) bc.get("id_tiers"));
        notifierAcheteur(r.getIdBc(), "RECEPTION_VALIDEE", "Réception " + r.getReference() + " validée sur le BC "
                + bc.get("reference") + ".", id);
        return fiche(id);
    }

    // ------------------------------------------------------------------ Modification (saisie / contrôle qualité)

    /**
     * Remplace l'en-tête et les lignes d'une réception non validée : le magasinier en BROUILLON, le contrôleur qualité
     * (autre que le magasinier) en CONTROLE_QUALITE pour ajuster acceptées / refusées et motifs.
     */
    public ReceptionFicheDto modifier(Integer id, Integer version, ReceptionRequest req, SessionUser su) {
        Reception r = charger(id, version);
        if (Reception.ETAT_BROUILLON.equals(r.getEtat())) {
            exigerRole(su, ROLES_SAISIE, "modifier une réception");
        } else if (Reception.ETAT_CONTROLE_QUALITE.equals(r.getEtat())) {
            if (!Acces.aRole(su, Acces.CONTROLEUR_QUALITE) || su.getId().equals(r.getIdMagasinier())) {
                throw new AccesRefuseException("En contrôle qualité, seul un contrôleur qualité (autre que le magasinier) "
                        + "peut modifier la réception.");
            }
        } else {
            throw new IllegalStateException("Une réception validée ou annulée ne peut plus être modifiée.");
        }
        if (req == null || req.lignes() == null || req.lignes().isEmpty()) {
            throw new IllegalArgumentException("La réception doit contenir au moins une ligne.");
        }
        boolean surplus = Boolean.TRUE.equals(req.autoriserSurplus());
        if (surplus && (req.motifSurplus() == null || req.motifSurplus().isBlank())) {
            throw new IllegalArgumentException("Le motif est obligatoire pour autoriser un surplus.");
        }
        Map<Integer, Map<String, Object>> lignesBc = lignesBc(r.getIdBc(), false);
        Set<Integer> vues = new HashSet<>();
        for (LigneRequest l : req.lignes()) {
            if (l == null || l.idBcLigne() == null) throw new IllegalArgumentException("Ligne de BC manquante.");
            if (!vues.add(l.idBcLigne())) {
                throw new IllegalArgumentException("La ligne de BC #" + l.idBcLigne() + " est saisie deux fois.");
            }
            if (!lignesBc.containsKey(l.idBcLigne())) {
                throw new IllegalArgumentException("La ligne #" + l.idBcLigne() + " n'appartient pas au BC.");
            }
            verifierVentilation(l);
        }
        verifierSurplus(lignesBc, req.lignes().stream()
                .collect(Collectors.toMap(LigneRequest::idBcLigne, l -> q4(l.qteAcceptee()))), surplus);

        if (req.numBl() != null && !req.numBl().isBlank()) r.setNumBl(req.numBl().trim());
        if (req.dateReception() != null) r.setDateReception(req.dateReception());
        r.setAutoriserSurplus(surplus);
        r.setMotifSurplus(surplus ? req.motifSurplus().trim() : null);
        receptionRepo.saveAndFlush(r);
        ligneRepo.deleteAll(ligneRepo.findByIdReceptionOrderByIdAsc(id));
        ligneRepo.flush();
        for (LigneRequest l : req.lignes()) {
            ligneRepo.save(nouvelleLigne(id, l, lignesBc.get(l.idBcLigne())));
        }
        ligneRepo.flush();
        return fiche(id);
    }

    // ------------------------------------------------------------------ RG-REC-08 : requalification

    /**
     * Le contrôleur qualité ou le Resp. Appro reconnaît qu'une partie du refusé est finalement conforme :
     * TRANSFERT QUARANTAINE → DISPONIBLE valorisé au prix BC (C2), qte_requalifiee et qte_acceptee_cumulee augmentent,
     * l'état du BC et l'engagé sont recalculés. Limite : refusé − déjà requalifié − déjà retourné.
     */
    public ReceptionFicheDto requalifier(Integer idReceptionLigne, RequalificationRequest req, SessionUser su) {
        exigerRole(su, new String[]{Acces.CONTROLEUR_QUALITE, Acces.RESPONSABLE_APPRO}, "requalifier des articles refusés");
        if (req == null || req.quantite() == null || req.quantite().signum() <= 0) {
            throw new IllegalArgumentException("La quantité à requalifier doit être strictement positive.");
        }
        if (req.motif() == null || req.motif().isBlank()) {
            throw new IllegalArgumentException("Le motif de requalification est obligatoire.");
        }
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT rl.id, rl.id_reception, rl.id_bc_ligne, rl.id_article, rl.id_unite, rl.qte_refusee,
                       rl.qte_requalifiee, rl.qte_reintegree, rl.numero_lot, r.reference, r.etat, r.id_bc, r.id_depot
                FROM reception_ligne rl JOIN reception r ON r.id = rl.id_reception
                WHERE rl.id = ? FOR UPDATE OF rl""", idReceptionLigne);
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Ligne de réception introuvable : #" + idReceptionLigne);
        }
        Map<String, Object> rl = rows.get(0);
        if (!Reception.ETAT_VALIDEE.equals(rl.get("etat"))) {
            throw new IllegalStateException("Requalification possible uniquement sur une réception validée.");
        }
        Integer idBc = (Integer) rl.get("id_bc");
        Map<String, Object> bc = lireBc(idBc, true);
        String etatBc = (String) bc.get("etat");
        if (Set.of("CLOTURE", "ANNULE", "BROUILLON").contains(etatBc)) {
            throw new IllegalStateException("Le bon de commande " + bc.get("reference") + " est " + etatBc
                    + " : requalification impossible.");
        }
        BigDecimal qte = q4(req.quantite());
        BigDecimal retourne = jdbc.queryForObject(
                "SELECT COALESCE(SUM(quantite), 0) FROM bon_retour_ligne WHERE id_reception_ligne = ?",
                BigDecimal.class, idReceptionLigne);
        // Les articles réintégrés après un défaut signalé (défaut confirmé) partent en retour en premier
        // et ne sont pas requalifiables : seul le refus à réception l'est.
        BigDecimal retourneSurRefus = retourne.subtract((BigDecimal) rl.get("qte_reintegree")).max(BigDecimal.ZERO);
        BigDecimal disponible = ((BigDecimal) rl.get("qte_refusee")).subtract((BigDecimal) rl.get("qte_requalifiee"))
                .subtract(retourneSurRefus);
        if (qte.compareTo(disponible) > 0) {
            throw new IllegalStateException("Requalification de " + plain(qte) + " impossible : seules "
                    + plain(disponible.max(BigDecimal.ZERO)) + " unité(s) refusée(s) restent en quarantaine (hors retours).");
        }
        Integer idBcLigne = (Integer) rl.get("id_bc_ligne");
        Map<Integer, Map<String, Object>> lignesBc = lignesBc(idBc, true);
        verifierSurplus(lignesBc, Map.of(idBcLigne, qte), true);

        ArticleInfoDto art = referentiel.lireArticle((Integer) rl.get("id_article"));
        BigDecimal pu = (BigDecimal) lignesBc.get(idBcLigne).get("prix_unitaire_ht");
        String ref = (String) rl.get("reference");
        if (art.estStockable()) {
            BigDecimal facteur = referentiel.facteurConversion(art.id(), (Integer) rl.get("id_unite"));
            Integer idDepot = (Integer) rl.get("id_depot");
            Integer idLot = rl.get("numero_lot") == null ? null : jdbc.queryForList(
                    "SELECT id FROM lot_serie WHERE id_article = ? AND numero = ?", Integer.class, art.id(), rl.get("numero_lot"))
                    .stream().findFirst().orElse(null);
            stock.transferer(new StockService.TransfertStockCmd(art.id(), emplacement(idDepot, "QUARANTAINE"),
                    emplacement(idDepot, "DISPONIBLE"), idLot, qte.multiply(facteur),
                    pu.divide(facteur, 6, RoundingMode.HALF_UP), "REQUALIFICATION", idReceptionLigne,
                    ref + " — requalification : " + req.motif().trim(), su.getId()));
        }
        jdbc.update("UPDATE reception_ligne SET qte_requalifiee = qte_requalifiee + ? WHERE id = ?", qte, idReceptionLigne);
        jdbc.update("""
                UPDATE bon_commande_ligne SET qte_acceptee_cumulee = qte_acceptee_cumulee + ?, version = version + 1
                WHERE id = ?""", qte, idBcLigne);
        recalculerMontantEngage(idBc);
        majEtatBc(idBc, etatBc, su.getId(), ref + " (requalification)");
        histoEtat.tracer(TYPE_ENTITE, (Integer) rl.get("id_reception"), Reception.ETAT_VALIDEE, Reception.ETAT_VALIDEE,
                su.getId(), null, "RG-REC-08 : requalification de " + plain(qte) + " " + art.sku() + " — " + req.motif().trim());
        noteQualite.recalculer((Integer) bc.get("id_tiers"));
        return fiche((Integer) rl.get("id_reception"), su);
    }

    private void notifierAcheteur(Integer idBc, String type, String message, Integer idReception) {
        NotificationService ns = notifications.getIfAvailable();
        if (ns == null) return;
        Integer idAcheteur = jdbc.queryForObject("SELECT id_acheteur FROM bon_commande WHERE id = ?", Integer.class, idBc);
        if (idAcheteur != null) {
            ns.notifierModule(idAcheteur, NotificationService.MODULE_APPRO, type, message, "/appro/receptions/" + idReception);
        }
    }

    /**
     * RG-REC-05 / RG-ENG-05 : délègue à la formule unique (le surplus accepté, valorisé au prix BC, augmente l'engagé).
     */
    public void recalculerMontantEngage(Integer idBc) {
        engagement.recalculerMontantEngage(idBc);
    }

    // ------------------------------------------------------------------ Lecture

    private static final String SELECT_RESUME = """
            SELECT r.id, r.reference, r.id_bc, bc.reference AS ref_bc, bc.id_tiers, t.raison_sociale, d.libelle AS depot,
                   r.num_bl, r.date_reception, r.etat, r.autoriser_surplus,
                   COALESCE(um.nom_complet, um.login) AS magasinier, COALESCE(uq.nom_complet, uq.login) AS cq,
                   r.date_validation, r.version
            FROM reception r
            JOIN bon_commande bc ON bc.id = r.id_bc
            JOIN tiers t ON t.id = bc.id_tiers
            JOIN depot d ON d.id = r.id_depot
            JOIN "user" um ON um.id = r.id_magasinier
            LEFT JOIN "user" uq ON uq.id = r.id_controleur_qualite
            """;

    @Transactional(readOnly = true)
    public PageReceptionDto lister(String etat, Integer idBc, String q, int page, int size) {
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
        Long total = jdbc.queryForObject("""
                SELECT COUNT(*) FROM reception r JOIN bon_commande bc ON bc.id = r.id_bc
                JOIN tiers t ON t.id = bc.id_tiers""" + where, Long.class, args.toArray());
        List<Object> a = new ArrayList<>(args);
        a.add(s);
        a.add((long) p * s);
        List<ReceptionResumeDto> contenu = jdbc.query(
                SELECT_RESUME + where + " ORDER BY r.date_reception DESC, r.id DESC LIMIT ? OFFSET ?",
                (rs, i) -> resume(rs), a.toArray());
        long tot = total == null ? 0 : total;
        return new PageReceptionDto(contenu, p, s, tot, (int) ((tot + s - 1) / s));
    }

    @Transactional(readOnly = true)
    public ReceptionFicheDto fiche(Integer id) {
        List<ReceptionResumeDto> e = jdbc.query(SELECT_RESUME + " WHERE r.id = ?", (rs, i) -> resume(rs), id);
        if (e.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Réception introuvable : #" + id);
        String motif = jdbc.queryForObject("SELECT motif_surplus FROM reception WHERE id = ?", String.class, id);
        List<ReceptionLigneDto> lignes = jdbc.query("""
                SELECT rl.id, rl.id_bc_ligne, rl.id_article, a.sku, a.libelle, um.libelle AS unite, bcl.qte_commandee,
                       bcl.qte_acceptee_cumulee, rl.qte_bl, rl.qte_recue, rl.qte_acceptee, rl.qte_refusee,
                       rl.qte_requalifiee, rl.qte_reintegree,
                       COALESCE((SELECT SUM(brl.quantite) FROM bon_retour_ligne brl
                                 WHERE brl.id_reception_ligne = rl.id), 0) AS qte_retournee,
                       rl.numero_lot, rl.date_expiration, rl.motif_refus
                FROM reception_ligne rl
                JOIN bon_commande_ligne bcl ON bcl.id = rl.id_bc_ligne
                JOIN article a ON a.id = rl.id_article
                JOIN unite_mesure um ON um.id = rl.id_unite
                WHERE rl.id_reception = ? ORDER BY rl.id""", (rs, i) -> new ReceptionLigneDto(
                rs.getInt("id"), rs.getInt("id_bc_ligne"), rs.getInt("id_article"), rs.getString("sku"),
                rs.getString("libelle"), rs.getString("unite"), rs.getBigDecimal("qte_commandee"),
                rs.getBigDecimal("qte_acceptee_cumulee"), rs.getBigDecimal("qte_bl"), rs.getBigDecimal("qte_recue"),
                rs.getBigDecimal("qte_acceptee"), rs.getBigDecimal("qte_refusee"), rs.getBigDecimal("qte_requalifiee"),
                rs.getBigDecimal("qte_retournee"), rs.getString("numero_lot"),
                rs.getDate("date_expiration") == null ? null : rs.getDate("date_expiration").toLocalDate(),
                rs.getString("motif_refus"), rs.getBigDecimal("qte_reintegree")), id);
        return new ReceptionFicheDto(e.get(0), motif, lignes, null);
    }

    /** Fiche + actions possibles pour l'utilisateur courant (pilotage des boutons côté front). */
    @Transactional(readOnly = true)
    public ReceptionFicheDto fiche(Integer id, SessionUser su) {
        ReceptionFicheDto f = fiche(id);
        ReceptionResumeDto e = f.entete();
        Map<String, Object> r = jdbc.queryForMap("""
                SELECT r.id_magasinier, bc.etat AS etat_bc FROM reception r JOIN bon_commande bc ON bc.id = r.id_bc
                WHERE r.id = ?""", id);
        Integer moi = su == null ? null : su.getId();
        boolean auteur = moi != null && moi.equals(r.get("id_magasinier"));
        boolean ra = Acces.aRole(su, Acces.RESPONSABLE_APPRO);
        boolean cqAutre = Acces.aRole(su, Acces.CONTROLEUR_QUALITE) && !auteur;
        boolean brouillon = Reception.ETAT_BROUILLON.equals(e.etat());
        boolean enCq = Reception.ETAT_CONTROLE_QUALITE.equals(e.etat());
        boolean validee = Reception.ETAT_VALIDEE.equals(e.etat());
        boolean quarantaine = f.lignes().stream().anyMatch(l -> enQuarantaine(l).signum() > 0);
        boolean bcOuvert = !Set.of("CLOTURE", "ANNULE").contains((String) r.get("etat_bc"));
        boolean saisie = Acces.aRole(su, ROLES_SAISIE);
        // Pas de retour sans réclamation ouverte sur la réception (le retour en est la suite).
        boolean reclamationOuverte = validee && Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM reclamation_fournisseur WHERE id_reception = ? AND statut <> 'CLOTUREE')",
                Boolean.class, id));
        ActionsReceptionDto a = new ActionsReceptionDto(
                (brouillon && saisie) || (enCq && cqAutre),
                brouillon && saisie,
                (brouillon && Acces.aRole(su, ROLES_VALIDATION)) || (enCq && cqAutre),
                (brouillon || enCq) && saisie,
                validee && quarantaine && bcOuvert && Acces.aRole(su, Acces.CONTROLEUR_QUALITE, Acces.RESPONSABLE_APPRO),
                validee && Acces.aRole(su, Acces.MAGASINIER, Acces.CONTROLEUR_QUALITE, Acces.ACHETEUR, Acces.RESPONSABLE_APPRO),
                validee && quarantaine && reclamationOuverte
                        && Acces.aRole(su, Acces.MAGASINIER, Acces.CONTROLEUR_QUALITE, Acces.RESPONSABLE_APPRO));
        return new ReceptionFicheDto(e, f.motifSurplus(), f.lignes(), a);
    }

    /** Lignes du BC avec reliquat et traçabilité, pour préremplir le formulaire de réception. */
    @Transactional(readOnly = true)
    public PreparationDto preparation(Integer idBc) {
        List<Map<String, Object>> bc = jdbc.queryForList("""
                SELECT bc.reference, bc.etat, t.raison_sociale, bc.id_depot, d.libelle AS depot
                FROM bon_commande bc JOIN tiers t ON t.id = bc.id_tiers JOIN depot d ON d.id = bc.id_depot
                WHERE bc.id = ?""", idBc);
        if (bc.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Bon de commande introuvable : #" + idBc);
        List<LignePreparationDto> lignes = jdbc.query("""
                SELECT l.id, l.id_article, a.sku, a.libelle, a.categorie, a.tracabilite, um.libelle AS unite,
                       l.qte_commandee, l.qte_acceptee_cumulee, l.prix_unitaire_ht
                FROM bon_commande_ligne l JOIN article a ON a.id = l.id_article JOIN unite_mesure um ON um.id = l.id_unite
                WHERE l.id_bc = ? ORDER BY l.id""", (rs, i) -> new LignePreparationDto(rs.getInt("id"),
                rs.getInt("id_article"), rs.getString("sku"), rs.getString("libelle"), rs.getString("categorie"),
                rs.getString("tracabilite"), rs.getString("unite"), rs.getBigDecimal("qte_commandee"),
                rs.getBigDecimal("qte_acceptee_cumulee"),
                rs.getBigDecimal("qte_commandee").subtract(rs.getBigDecimal("qte_acceptee_cumulee")).max(BigDecimal.ZERO),
                rs.getBigDecimal("prix_unitaire_ht")), idBc);
        Map<String, Object> b = bc.get(0);
        return new PreparationDto(idBc, (String) b.get("reference"), (String) b.get("etat"),
                (String) b.get("raison_sociale"), (Integer) b.get("id_depot"), (String) b.get("depot"),
                politique.getDecimal(CLE_PLAFOND_SURPLUS, PLAFOND_SURPLUS_DEFAUT), lignes);
    }

    private static BigDecimal enQuarantaine(ReceptionLigneDto l) {
        BigDecimal reintegree = l.qteReintegree() == null ? BigDecimal.ZERO : l.qteReintegree();
        return l.qteRefusee().add(reintegree).subtract(l.qteRequalifiee()).subtract(l.qteRetournee()).max(BigDecimal.ZERO);
    }

    // ------------------------------------------------------------------ Règles

    private static ReceptionLigne nouvelleLigne(Integer idReception, LigneRequest l, Map<String, Object> bcl) {
        ReceptionLigne rl = new ReceptionLigne();
        rl.setIdReception(idReception);
        rl.setIdBcLigne(l.idBcLigne());
        rl.setIdArticle((Integer) bcl.get("id_article"));
        rl.setIdUnite((Integer) bcl.get("id_unite"));
        rl.setQteBl(q4(l.qteBl() == null ? l.qteRecue() : l.qteBl()));
        rl.setQteRecue(q4(l.qteRecue()));
        rl.setQteAcceptee(q4(l.qteAcceptee()));
        rl.setQteRefusee(q4(l.qteRefusee()));
        rl.setNumeroLot(vide(l.numeroLot()));
        rl.setDateExpiration(l.dateExpiration());
        rl.setNumerosSerie(vide(l.numerosSerie()));
        rl.setMotifRefus(vide(l.motifRefus()));
        return rl;
    }

    private static void verifierVentilation(LigneRequest l) {
        for (BigDecimal v : new BigDecimal[]{l.qteRecue(), l.qteAcceptee(), l.qteRefusee()}) {
            if (v == null || v.signum() < 0) {
                throw new IllegalArgumentException("Les quantités reçue, acceptée et refusée sont obligatoires et positives.");
            }
        }
        if (l.qteBl() != null && l.qteBl().signum() < 0) {
            throw new IllegalArgumentException("La quantité du bon de livraison doit être positive.");
        }
        if (q4(l.qteRecue()).compareTo(q4(l.qteAcceptee()).add(q4(l.qteRefusee()))) != 0) {
            throw new IllegalArgumentException("Quantité reçue ≠ acceptée + refusée sur la ligne de BC #" + l.idBcLigne() + ".");
        }
        if (l.qteRecue().signum() == 0) {
            throw new IllegalArgumentException("La quantité reçue doit être strictement positive (ligne #" + l.idBcLigne() + ").");
        }
        if (l.qteRefusee().signum() > 0 && (l.motifRefus() == null || l.motifRefus().isBlank())) {
            throw new IllegalArgumentException("Le motif de refus est obligatoire (ligne de BC #" + l.idBcLigne() + ").");
        }
    }

    /**
     * RG-REC-05 : cumul accepté + acceptée ≤ commandée, ou ≤ commandée × (1 + plafond %) si le surplus est autorisé.
     * Violation → 409 (IllegalStateException).
     */
    void verifierSurplus(Map<Integer, Map<String, Object>> lignesBc, Map<Integer, BigDecimal> accepteesParLigne,
                         boolean surplusAutorise) {
        BigDecimal pct = politique.getDecimal(CLE_PLAFOND_SURPLUS, PLAFOND_SURPLUS_DEFAUT);
        for (Map.Entry<Integer, BigDecimal> e : accepteesParLigne.entrySet()) {
            Map<String, Object> bcl = lignesBc.get(e.getKey());
            BigDecimal commandee = (BigDecimal) bcl.get("qte_commandee");
            BigDecimal cumul = ((BigDecimal) bcl.get("qte_acceptee_cumulee")).add(e.getValue());
            BigDecimal plafond = surplusAutorise
                    ? commandee.multiply(BigDecimal.ONE.add(pct.divide(CENT, 6, RoundingMode.HALF_UP))).setScale(4, RoundingMode.HALF_UP)
                    : commandee;
            if (cumul.compareTo(plafond) > 0) {
                String sku = (String) bcl.get("sku");
                BigDecimal reliquat = commandee.subtract((BigDecimal) bcl.get("qte_acceptee_cumulee")).max(BigDecimal.ZERO);
                throw new IllegalStateException(surplusAutorise
                        ? "Surplus au-delà du plafond de " + pct.stripTrailingZeros().toPlainString() + " % sur " + sku
                        + " : cumul accepté " + plain(cumul) + " > " + plain(plafond) + "."
                        : "Surplus non autorisé sur " + sku + " : " + plain(e.getValue()) + " acceptée(s) pour un reliquat de "
                        + plain(reliquat) + ". Cochez « autoriser le surplus » avec un motif (plafond "
                        + pct.stripTrailingZeros().toPlainString() + " %).");
            }
        }
    }

    private void majEtatBc(Integer idBc, String etatAvant, Integer idUser, String refReception) {
        Integer nonSoldees = jdbc.queryForObject(
                "SELECT COUNT(*) FROM bon_commande_ligne WHERE id_bc = ? AND qte_acceptee_cumulee < qte_commandee",
                Integer.class, idBc);
        String apres = nonSoldees != null && nonSoldees == 0 ? "RECU" : "PARTIELLEMENT_RECU";
        if (!apres.equals(etatAvant)) {
            jdbc.update("UPDATE bon_commande SET etat = ?, version = version + 1 WHERE id = ?", apres, idBc);
            histoEtat.tracer(TYPE_ENTITE_BC, idBc, etatAvant, apres, idUser, null, "Réception " + refReception);
        }
    }

    private Integer lot(ArticleInfoDto art, ReceptionLigne l) {
        if (l.getNumeroLot() == null || "AUCUN".equals(art.tracabilite())) return null;
        List<Integer> ids = jdbc.queryForList("SELECT id FROM lot_serie WHERE id_article = ? AND numero = ?",
                Integer.class, art.id(), l.getNumeroLot());
        if (!ids.isEmpty()) return ids.get(0);
        return jdbc.queryForObject("""
                INSERT INTO lot_serie (id_article, type, numero, date_expiration) VALUES (?, ?, ?, ?) RETURNING id""",
                Integer.class, art.id(), art.tracabilite(), l.getNumeroLot(), l.getDateExpiration());
    }

    /** Premier emplacement actif du type demandé dans le dépôt de réception, sinon 409. */
    public Integer emplacement(Integer idDepot, String type) {
        List<Integer> ids = jdbc.queryForList(
                "SELECT id FROM emplacement WHERE id_depot = ? AND type = ? AND actif = true ORDER BY id",
                Integer.class, idDepot, type);
        if (ids.isEmpty()) {
            throw new IllegalStateException("Le dépôt de réception n'a aucun emplacement " + type + " actif.");
        }
        return ids.get(0);
    }

    private Map<String, Object> lireBc(Integer idBc, boolean verrou) {
        List<Map<String, Object>> r = jdbc.queryForList(
                "SELECT id, reference, etat, id_depot, id_tiers FROM bon_commande WHERE id = ?" + (verrou ? " FOR UPDATE" : ""),
                idBc);
        if (r.isEmpty()) throw new IllegalArgumentException("Bon de commande introuvable : #" + idBc);
        return r.get(0);
    }

    private Map<Integer, Map<String, Object>> lignesBc(Integer idBc, boolean verrou) {
        Map<Integer, Map<String, Object>> res = new LinkedHashMap<>();
        for (Map<String, Object> m : jdbc.queryForList("""
                SELECT l.id, l.id_article, l.id_unite, l.qte_commandee, l.qte_acceptee_cumulee, l.prix_unitaire_ht, a.sku
                FROM bon_commande_ligne l JOIN article a ON a.id = l.id_article
                WHERE l.id_bc = ? ORDER BY l.id""" + (verrou ? " FOR UPDATE OF l" : ""), idBc)) {
            res.put((Integer) m.get("id"), m);
        }
        return res;
    }

    private Reception charger(Integer id, Integer version) {
        Reception r = receptionRepo.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Réception introuvable : #" + id));
        if (version != null && !version.equals(r.getVersion())) {
            throw new IllegalStateException("La réception " + r.getReference()
                    + " a été modifiée entre-temps (version " + r.getVersion() + ") : rechargez la fiche.");
        }
        return r;
    }

    static void exigerRole(SessionUser su, String[] roles, String action) {
        if (su == null || !Acces.aRole(su, roles)) {
            throw new AccesRefuseException("Vous n'êtes pas habilité à " + action + ".");
        }
    }

    private static BigDecimal q4(BigDecimal v) {
        return v == null ? BigDecimal.ZERO.setScale(4) : v.setScale(4, RoundingMode.HALF_UP);
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }

    private static String vide(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static ReceptionResumeDto resume(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new ReceptionResumeDto(rs.getInt("id"), rs.getString("reference"), rs.getInt("id_bc"),
                rs.getString("ref_bc"), rs.getInt("id_tiers"), rs.getString("raison_sociale"), rs.getString("depot"),
                rs.getString("num_bl"), rs.getDate("date_reception").toLocalDate(), rs.getString("etat"),
                rs.getBoolean("autoriser_surplus"), rs.getString("magasinier"), rs.getString("cq"),
                rs.getTimestamp("date_validation") == null ? null : rs.getTimestamp("date_validation").toLocalDateTime(),
                rs.getInt("version"));
    }
}
