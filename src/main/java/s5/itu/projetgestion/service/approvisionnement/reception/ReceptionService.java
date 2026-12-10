package s5.itu.projetgestion.service.approvisionnement.reception;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import s5.itu.projetgestion.config.Acces;
import s5.itu.projetgestion.dto.auth.SessionUser;
import s5.itu.projetgestion.err.AccesRefuseException;
import s5.itu.projetgestion.model.approvisionnement.commande.BonCommande;
import s5.itu.projetgestion.model.approvisionnement.commande.BonCommandeLigne;
import s5.itu.projetgestion.model.approvisionnement.reception.Reception;
import s5.itu.projetgestion.model.approvisionnement.reception.ReceptionLigne;
import s5.itu.projetgestion.model.approvisionnement.referentiel.Emplacement;
import s5.itu.projetgestion.model.approvisionnement.stock.LotSerie;
import s5.itu.projetgestion.model.commun.TypeDocument;
import s5.itu.projetgestion.repository.approvisionnement.commande.BonCommandeLigneRepository;
import s5.itu.projetgestion.repository.approvisionnement.commande.BonCommandeRepository;
import s5.itu.projetgestion.repository.approvisionnement.reception.ReceptionLigneRepository;
import s5.itu.projetgestion.repository.approvisionnement.reception.ReceptionRepository;
import s5.itu.projetgestion.repository.approvisionnement.referentiel.EmplacementRepository;
import s5.itu.projetgestion.repository.approvisionnement.stock.LotSerieRepository;
import s5.itu.projetgestion.repository.commun.TypeDocumentRepository;
import s5.itu.projetgestion.service.approvisionnement.commande.CommandeWorkflowService;
import s5.itu.projetgestion.service.approvisionnement.port.*;
import s5.itu.projetgestion.service.commun.FileStorageService;
import s5.itu.projetgestion.service.notification.NotificationService;

/**
 * Bloc A3 — réceptions fournisseur (RG-REC-01..09) :
 * BROUILLON → (CONTROLE_QUALITE) → VALIDEE, ou ANNULEE. Le stock bouge uniquement à la validation,
 * une seule fois (stock_impacte + @Version : une 2e validation → 409).
 * Requalification QUARANTAINE → DISPONIBLE (RG-REC-08) via le contrat C2.
 */
@Service
@Transactional
public class ReceptionService {

    public static final String TYPE_RECEPTION = "RECEPTION";
    private static final String MODULE_APPRO = "APPROVISIONNEMENT";
    private static final String TYPE_DOC_BL = "BON_LIVRAISON";
    private static final BigDecimal CENT = new BigDecimal("100");
    public static final String EMPL_DISPONIBLE = "DISPONIBLE";
    public static final String EMPL_QUARANTAINE = "QUARANTAINE";

    private final ReceptionRepository receptionRepo;
    private final ReceptionLigneRepository ligneRepo;
    private final BonCommandeRepository bcRepo;
    private final BonCommandeLigneRepository bcLigneRepo;
    private final EmplacementRepository emplacementRepo;
    private final LotSerieRepository lotRepo;
    private final StockService stock;
    private final ReferentielLookupPort referentiel;
    private final ObjectProvider<ImmobilisationPort> immobilisation;
    private final CommandeWorkflowService commandeWorkflow;
    private final QualiteFournisseurService qualite;
    private final CompteurReferenceService compteur;
    private final HistoEtatService histo;
    private final PolitiqueApproService politique;
    private final ObjectProvider<NotificationService> notifications;
    private final FileStorageService fileStorage;
    private final TypeDocumentRepository typeDocumentRepo;
    private final JdbcTemplate jdbc;

    public ReceptionService(ReceptionRepository receptionRepo, ReceptionLigneRepository ligneRepo,
                            BonCommandeRepository bcRepo, BonCommandeLigneRepository bcLigneRepo,
                            EmplacementRepository emplacementRepo, LotSerieRepository lotRepo, StockService stock,
                            ReferentielLookupPort referentiel, ObjectProvider<ImmobilisationPort> immobilisation,
                            CommandeWorkflowService commandeWorkflow, QualiteFournisseurService qualite,
                            CompteurReferenceService compteur, HistoEtatService histo, PolitiqueApproService politique,
                            ObjectProvider<NotificationService> notifications, FileStorageService fileStorage,
                            TypeDocumentRepository typeDocumentRepo, JdbcTemplate jdbc) {
        this.receptionRepo = receptionRepo;
        this.ligneRepo = ligneRepo;
        this.bcRepo = bcRepo;
        this.bcLigneRepo = bcLigneRepo;
        this.emplacementRepo = emplacementRepo;
        this.lotRepo = lotRepo;
        this.stock = stock;
        this.referentiel = referentiel;
        this.immobilisation = immobilisation;
        this.commandeWorkflow = commandeWorkflow;
        this.qualite = qualite;
        this.compteur = compteur;
        this.histo = histo;
        this.politique = politique;
        this.notifications = notifications;
        this.fileStorage = fileStorage;
        this.typeDocumentRepo = typeDocumentRepo;
        this.jdbc = jdbc;
    }

    // ------------------------------------------------------------------ Requêtes

    public record ReceptionLigneRequest(Integer idBcLigne, BigDecimal qteBl, BigDecimal qteRecue, BigDecimal qteAcceptee,
                                        BigDecimal qteRefusee, String numeroLot, LocalDate dateExpiration,
                                        String numerosSerie, String motifRefus) {}

    public record ReceptionRequest(Integer idBc, String numBl, LocalDate dateReception, Boolean autoriserSurplus,
                                   String motifSurplus, List<ReceptionLigneRequest> lignes) {}

    public record ValidationRequest(Integer version) {}

    public record AnnulationRequest(String motif) {}

    public record RequalificationRequest(BigDecimal quantite, String motif) {}

    public record ResultatDto(Integer id, String reference, String etat, Integer version, String etatBc,
                              BigDecimal montantEngageBc, BigDecimal noteQualiteFournisseur) {}

    // ------------------------------------------------------------------ Saisie

    public ResultatDto creer(ReceptionRequest req, MultipartFile fichierBl, SessionUser su) {
        if (!Acces.aRole(su, Acces.MAGASINIER, Acces.RESPONSABLE_APPRO)) {
            throw new AccesRefuseException("Saisie d'une réception réservée au Magasinier ou au Responsable Appro.");
        }
        if (req == null || req.idBc() == null) throw new IllegalArgumentException("Le bon de commande est obligatoire.");
        BonCommande bc = chargerBc(req.idBc());
        if (!BonCommande.ETAT_ENVOYE.equals(bc.getEtat()) && !BonCommande.ETAT_PARTIELLEMENT_RECU.equals(bc.getEtat())) {
            throw new IllegalStateException("Réception impossible : le BC " + bc.getReference() + " est " + bc.getEtat()
                    + " (ENVOYE ou PARTIELLEMENT_RECU attendu).");
        }
        Reception r = new Reception();
        r.setReference(compteur.suivant("BR"));
        r.setIdBc(bc.getId());
        r.setIdDepot(bc.getIdDepot());
        r.setIdMagasinier(su.getId());
        r.setEtat(Reception.ETAT_BROUILLON);
        appliquerEntete(r, req);
        if (fichierBl != null && !fichierBl.isEmpty()) r.setIdDocumentBl(enregistrerBl(fichierBl));
        r = receptionRepo.save(r);
        remplacerLignes(r, bc, req.lignes());
        histo.tracer(TYPE_RECEPTION, r.getId(), null, Reception.ETAT_BROUILLON, su.getId(), null,
                "BL " + r.getNumBl() + " sur BC " + bc.getReference());
        return resultat(r, bc, null);
    }

    public ResultatDto modifier(Integer id, ReceptionRequest req, MultipartFile fichierBl, SessionUser su) {
        Reception r = charger(id);
        exigerModifiable(r, su);
        BonCommande bc = chargerBc(r.getIdBc());
        if (req != null) {
            appliquerEntete(r, req);
            if (req.lignes() != null) remplacerLignes(r, bc, req.lignes());
        }
        if (fichierBl != null && !fichierBl.isEmpty()) r.setIdDocumentBl(enregistrerBl(fichierBl));
        r = receptionRepo.save(r);
        return resultat(r, bc, null);
    }

    public ResultatDto soumettreControle(Integer id, SessionUser su) {
        Reception r = charger(id);
        exigerEtat(r, Reception.ETAT_BROUILLON);
        exigerSaisisseur(r, su);
        if (ligneRepo.findByIdReceptionOrderByIdAsc(r.getId()).isEmpty()) {
            throw new IllegalArgumentException("La réception ne contient aucune ligne.");
        }
        r.setEtat(Reception.ETAT_CONTROLE_QUALITE);
        r = receptionRepo.save(r);
        histo.tracer(TYPE_RECEPTION, r.getId(), Reception.ETAT_BROUILLON, Reception.ETAT_CONTROLE_QUALITE, su.getId(), null, null);
        NotificationService ns = notifications.getIfAvailable();
        if (ns != null) {
            ns.notifierRoleModule(Acces.CONTROLEUR_QUALITE, MODULE_APPRO, "RECEPTION_A_CONTROLER",
                    "Réception " + r.getReference() + " (BL " + r.getNumBl() + ") à contrôler.", lien(r.getId()));
        }
        return resultat(r, chargerBc(r.getIdBc()), null);
    }

    public ResultatDto annuler(Integer id, String motif, SessionUser su) {
        Reception r = charger(id);
        if (Boolean.TRUE.equals(r.getStockImpacte()) || Reception.ETAT_VALIDEE.equals(r.getEtat())) {
            throw new IllegalStateException("Réception " + r.getReference() + " validée : annulation impossible (stock impacté).");
        }
        if (Reception.ETAT_ANNULEE.equals(r.getEtat())) {
            throw new IllegalStateException("Réception " + r.getReference() + " déjà annulée.");
        }
        if (!Objects.equals(r.getIdMagasinier(), su.getId()) && !Acces.aRole(su, Acces.RESPONSABLE_APPRO)) {
            throw new AccesRefuseException("Annulation réservée au magasinier auteur ou au Responsable Appro.");
        }
        if (motif == null || motif.isBlank()) throw new IllegalArgumentException("Le motif d'annulation est obligatoire.");
        String avant = r.getEtat();
        r.setEtat(Reception.ETAT_ANNULEE);
        r = receptionRepo.save(r);
        histo.tracer(TYPE_RECEPTION, r.getId(), avant, Reception.ETAT_ANNULEE, su.getId(), null, motif.trim());
        return resultat(r, chargerBc(r.getIdBc()), null);
    }

    // ------------------------------------------------------------------ Validation (le stock bouge)

    public ResultatDto valider(Integer id, Integer versionClient, SessionUser su) {
        Reception r = charger(id);
        // Idempotence (Idée 8) : stock_impacte passe de false à true une seule fois.
        if (Boolean.TRUE.equals(r.getStockImpacte()) || Reception.ETAT_VALIDEE.equals(r.getEtat())) {
            throw new IllegalStateException("Réception " + r.getReference() + " déjà validée : le stock a déjà été impacté.");
        }
        if (versionClient != null && !versionClient.equals(r.getVersion())) {
            throw new IllegalStateException("La réception " + r.getReference()
                    + " a été modifiée entre-temps : rechargez-la avant de valider.");
        }
        String etatAvant = r.getEtat();
        boolean parCq;
        if (Reception.ETAT_BROUILLON.equals(etatAvant)) {
            exigerSaisisseur(r, su);
            parCq = false;
        } else if (Reception.ETAT_CONTROLE_QUALITE.equals(etatAvant)) {
            if (!Acces.aRole(su, Acces.CONTROLEUR_QUALITE)) {
                throw new AccesRefuseException("Réception en contrôle qualité : validation réservée au Contrôleur Qualité.");
            }
            if (Objects.equals(r.getIdMagasinier(), su.getId())) {
                throw new AccesRefuseException("Le contrôle qualité doit être fait par une autre personne que le magasinier.");
            }
            parCq = true;
        } else {
            throw new IllegalStateException("Réception " + r.getReference() + " à l'état " + etatAvant + " : validation impossible.");
        }

        BonCommande bc = chargerBc(r.getIdBc());
        if (!BonCommande.ETAT_ENVOYE.equals(bc.getEtat()) && !BonCommande.ETAT_PARTIELLEMENT_RECU.equals(bc.getEtat())) {
            throw new IllegalStateException("Le BC " + bc.getReference() + " est " + bc.getEtat() + " : réception impossible.");
        }
        List<ReceptionLigne> lignes = ligneRepo.findByIdReceptionOrderByIdAsc(r.getId());
        if (lignes.isEmpty()) throw new IllegalArgumentException("La réception ne contient aucune ligne.");
        Map<Integer, BonCommandeLigne> bcLignes = bcLigneRepo.findByIdBcOrderByIdAsc(bc.getId()).stream()
                .collect(Collectors.toMap(BonCommandeLigne::getId, Function.identity()));
        BigDecimal plafondPct = politique.getDecimal("plafond_surplus_reception_pct", BigDecimal.TEN);
        boolean surplus = Boolean.TRUE.equals(r.getAutoriserSurplus());

        // 1. Contrôles (aucune écriture tant que tout n'est pas cohérent)
        for (ReceptionLigne l : lignes) {
            BonCommandeLigne bl = bcLignes.get(l.getIdBcLigne());
            ReferentielLookupPort.ArticleInfoDto art = referentiel.lireArticle(l.getIdArticle());
            controlerLigne(l, bl, art, surplus, plafondPct);
        }

        // 2. Verrou d'idempotence posé avant tout mouvement : un 2e clic concurrent échoue sur @Version (409).
        r.setStockImpacte(true);
        r.setEtat(Reception.ETAT_VALIDEE);
        r.setDateValidation(LocalDateTime.now());
        if (parCq) r.setIdControleurQualite(su.getId());
        r = receptionRepo.saveAndFlush(r);

        // 3. Mouvements de stock (C2), immobilisations (C6), cumuls BC
        Integer idDisp = null;
        Integer idQuar = null;
        for (ReceptionLigne l : lignes) {
            BonCommandeLigne bl = bcLignes.get(l.getIdBcLigne());
            ReferentielLookupPort.ArticleInfoDto art = referentiel.lireArticle(l.getIdArticle());
            if ("IMMOBILISATION".equals(art.categorie())) {
                creerImmobilisations(l, bl, r);
            } else if (art.estStockable()) {
                if (idDisp == null) {
                    idDisp = emplacement(r.getIdDepot(), EMPL_DISPONIBLE);
                    idQuar = emplacement(r.getIdDepot(), EMPL_QUARANTAINE);
                }
                entrerEnStock(l, bl, art, r, idDisp, idQuar, su.getId());
            }
            // SERVICE / non stockable : « service fait », aucun mouvement
            if (l.getQteAcceptee().signum() > 0) {
                bl.setQteAccepteeCumulee(bl.getQteAccepteeCumulee().add(l.getQteAcceptee()));
                bcLigneRepo.save(bl);
            }
        }
        bcLigneRepo.flush();

        bc = commandeWorkflow.majEtatApresReception(bc, su.getId(), "Réception " + r.getReference());
        bcRepo.flush();
        BigDecimal note = qualite.recalculerNoteQualite(bc.getIdTiers());

        histo.tracer(TYPE_RECEPTION, r.getId(), etatAvant, Reception.ETAT_VALIDEE, su.getId(), null,
                parCq ? "Validée après contrôle qualité" : "Validée par le magasinier");
        NotificationService ns = notifications.getIfAvailable();
        if (ns != null && bc.getIdAcheteur() != null) {
            ns.notifierModule(bc.getIdAcheteur(), MODULE_APPRO, "RECEPTION_VALIDEE",
                    "Réception " + r.getReference() + " validée sur le BC " + bc.getReference() + " (" + bc.getEtat() + ").",
                    lien(r.getId()));
        }
        return resultat(r, bc, note);
    }

    // ------------------------------------------------------------------ Requalification RG-REC-08

    public ResultatDto requalifier(Integer idReceptionLigne, RequalificationRequest req, SessionUser su) {
        if (!Acces.aRole(su, Acces.CONTROLEUR_QUALITE, Acces.RESPONSABLE_APPRO)) {
            throw new AccesRefuseException("Requalification réservée au Contrôleur Qualité ou au Responsable Appro.");
        }
        if (req == null || req.quantite() == null || req.quantite().signum() <= 0) {
            throw new IllegalArgumentException("La quantité à requalifier doit être strictement positive.");
        }
        if (req.motif() == null || req.motif().isBlank()) {
            throw new IllegalArgumentException("Le motif de requalification est obligatoire.");
        }
        ReceptionLigne l = ligneRepo.findById(idReceptionLigne)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Ligne de réception introuvable : #" + idReceptionLigne));
        Reception r = charger(l.getIdReception());
        if (!Reception.ETAT_VALIDEE.equals(r.getEtat())) {
            throw new IllegalStateException("Requalification possible uniquement sur une réception validée.");
        }
        BigDecimal qte = req.quantite().setScale(4, RoundingMode.HALF_UP);
        BigDecimal enQuarantaine = qualite.quantiteEnQuarantaine(l);
        if (qte.compareTo(enQuarantaine) > 0) {
            throw new IllegalArgumentException("Quantité à requalifier (" + qte.stripTrailingZeros().toPlainString()
                    + ") supérieure à la quantité encore en quarantaine (" + enQuarantaine.stripTrailingZeros().toPlainString() + ").");
        }
        BonCommande bc = chargerBc(r.getIdBc());
        BonCommandeLigne bl = bcLigneRepo.findById(l.getIdBcLigne()).orElseThrow();
        BigDecimal plafond = plafond(bl, true, politique.getDecimal("plafond_surplus_reception_pct", BigDecimal.TEN));
        if (bl.getQteAccepteeCumulee().add(qte).compareTo(plafond) > 0) {
            throw new IllegalArgumentException("Requalification refusée : le cumul accepté dépasserait le plafond de surplus ("
                    + plafond.stripTrailingZeros().toPlainString() + ").");
        }

        ReferentielLookupPort.ArticleInfoDto art = referentiel.lireArticle(l.getIdArticle());
        if (art.estStockable()) {
            Integer idDisp = emplacement(r.getIdDepot(), EMPL_DISPONIBLE);
            Integer idQuar = emplacement(r.getIdDepot(), EMPL_QUARANTAINE);
            BigDecimal facteur = facteur(l);
            BigDecimal cout = coutBase(bl, facteur);
            String motif = "Requalification " + r.getReference() + " : " + req.motif().trim();
            if ("SERIE".equals(art.tracabilite())) {
                for (Integer idLot : seriesEnQuarantaine(l, idQuar, entier(qte, "requalifiée"))) {
                    stock.transferer(new StockService.TransfertStockCmd(l.getIdArticle(), idQuar, idDisp, idLot,
                            BigDecimal.ONE, cout, "REQUALIFICATION", l.getId(), motif, su.getId()));
                }
            } else {
                stock.transferer(new StockService.TransfertStockCmd(l.getIdArticle(), idQuar, idDisp, idLot(l, art),
                        qte.multiply(facteur), cout, "REQUALIFICATION", l.getId(), motif, su.getId()));
            }
        }
        l.setQteRequalifiee(l.getQteRequalifiee().add(qte));
        ligneRepo.save(l);
        bl.setQteAccepteeCumulee(bl.getQteAccepteeCumulee().add(qte));
        bcLigneRepo.saveAndFlush(bl);
        bc = commandeWorkflow.majEtatApresReception(bc, su.getId(), "Requalification " + r.getReference());
        bcRepo.flush();
        ligneRepo.flush();
        BigDecimal note = qualite.recalculerNoteQualite(bc.getIdTiers());
        histo.tracer(TYPE_RECEPTION, r.getId(), r.getEtat(), r.getEtat(), su.getId(), null,
                "RG-REC-08 : requalification de " + qte.stripTrailingZeros().toPlainString() + " (ligne #" + l.getId()
                        + ") — " + req.motif().trim());
        return resultat(r, bc, note);
    }

    // ------------------------------------------------------------------ Interne : contrôles

    private void controlerLigne(ReceptionLigne l, BonCommandeLigne bl, ReferentielLookupPort.ArticleInfoDto art,
                                boolean surplus, BigDecimal plafondPct) {
        String ref = art.sku() + " (" + art.libelle() + ")";
        if (bl == null) throw new IllegalArgumentException("La ligne " + ref + " n'appartient pas au BC.");
        if (l.getQteRecue().compareTo(l.getQteAcceptee().add(l.getQteRefusee())) != 0) {
            throw new IllegalArgumentException("Ligne " + ref + " : quantité reçue ≠ acceptée + refusée.");
        }
        if (l.getQteRefusee().signum() > 0 && (l.getMotifRefus() == null || l.getMotifRefus().isBlank())) {
            throw new IllegalArgumentException("Ligne " + ref + " : le motif de refus est obligatoire.");
        }
        BigDecimal plafond = plafond(bl, surplus, plafondPct);
        BigDecimal cumul = bl.getQteAccepteeCumulee().add(l.getQteAcceptee());
        if (cumul.compareTo(plafond) > 0) {
            String detail = "commandé " + nb(bl.getQteCommandee()) + ", déjà accepté " + nb(bl.getQteAccepteeCumulee())
                    + ", accepté ici " + nb(l.getQteAcceptee());
            throw new IllegalArgumentException(surplus
                    ? "Ligne " + ref + " : surplus au-delà du plafond de " + nb(plafondPct) + " % (RG-REC-05) — " + detail + "."
                    : "Ligne " + ref + " : quantité acceptée supérieure au reliquat (" + detail
                      + "). Cochez « autoriser le surplus » avec un motif (plafond " + nb(plafondPct) + " %).");
        }
        if (art.estStockable() && !"IMMOBILISATION".equals(art.categorie())) {
            if ("LOT".equals(art.tracabilite()) && l.getQteRecue().signum() > 0
                    && (l.getNumeroLot() == null || l.getNumeroLot().isBlank())) {
                throw new IllegalArgumentException("Ligne " + ref + " : numéro de lot obligatoire (article tracé par lot).");
            }
            if ("SERIE".equals(art.tracabilite())) {
                if (facteur(l).compareTo(BigDecimal.ONE) != 0) {
                    throw new IllegalArgumentException("Ligne " + ref + " : article suivi par n° de série, réceptionnez-le dans son unité de base.");
                }
                int attendu = entier(l.getQteRecue(), "reçue");
                List<String> series = series(l);
                if (series.size() != attendu) {
                    throw new IllegalArgumentException("Ligne " + ref + " : " + attendu + " numéro(s) de série attendu(s), "
                            + series.size() + " saisi(s).");
                }
                if (new HashSet<>(series).size() != series.size()) {
                    throw new IllegalArgumentException("Ligne " + ref + " : numéros de série en double.");
                }
            }
        }
        if ("IMMOBILISATION".equals(art.categorie())) entier(l.getQteAcceptee().multiply(facteur(l)), "acceptée");
    }

    private static BigDecimal plafond(BonCommandeLigne bl, boolean surplus, BigDecimal plafondPct) {
        if (!surplus) return bl.getQteCommandee();
        return bl.getQteCommandee().multiply(BigDecimal.ONE.add(plafondPct.divide(CENT, 6, RoundingMode.HALF_UP)))
                .setScale(4, RoundingMode.HALF_UP);
    }

    // ------------------------------------------------------------------ Interne : stock

    private void entrerEnStock(ReceptionLigne l, BonCommandeLigne bl, ReferentielLookupPort.ArticleInfoDto art,
                               Reception r, Integer idDisp, Integer idQuar, Integer idUser) {
        BigDecimal facteur = facteur(l);
        BigDecimal cout = coutBase(bl, facteur);
        String motif = "Réception " + r.getReference() + " (BL " + r.getNumBl() + ")";
        if ("SERIE".equals(art.tracabilite())) {
            List<String> series = series(l);
            int nbAcceptees = entier(l.getQteAcceptee(), "acceptée");
            for (int i = 0; i < series.size(); i++) {
                LotSerie s = lot(l.getIdArticle(), "SERIE", series.get(i), l.getDateExpiration());
                boolean acceptee = i < nbAcceptees;
                stock.enregistrerEntree(new StockService.EntreeStockCmd("RECEPTION", l.getIdArticle(),
                        acceptee ? idDisp : idQuar, s.getId(), BigDecimal.ONE, acceptee ? cout : BigDecimal.ZERO,
                        "RECEPTION", r.getId(), acceptee ? motif : motif + " — refusé : " + l.getMotifRefus(), idUser));
            }
            return;
        }
        Integer idLot = "LOT".equals(art.tracabilite())
                ? lot(l.getIdArticle(), "LOT", l.getNumeroLot().trim(), l.getDateExpiration()).getId() : null;
        if (l.getQteAcceptee().signum() > 0) {
            stock.enregistrerEntree(new StockService.EntreeStockCmd("RECEPTION", l.getIdArticle(), idDisp, idLot,
                    l.getQteAcceptee().multiply(facteur), cout, "RECEPTION", r.getId(), motif, idUser));
        }
        if (l.getQteRefusee().signum() > 0) {
            stock.enregistrerEntree(new StockService.EntreeStockCmd("RECEPTION", l.getIdArticle(), idQuar, idLot,
                    l.getQteRefusee().multiply(facteur), BigDecimal.ZERO, "RECEPTION", r.getId(),
                    motif + " — refusé : " + l.getMotifRefus(), idUser));
        }
    }

    private void creerImmobilisations(ReceptionLigne l, BonCommandeLigne bl, Reception r) {
        ImmobilisationPort port = immobilisation.getIfAvailable();
        int n = entier(l.getQteAcceptee().multiply(facteur(l)), "acceptée");
        if (port == null || n == 0) return;
        port.creerDepuisReception(l.getId(), l.getIdArticle(), n, coutBase(bl, facteur(l)),
                r.getDateReception() == null ? LocalDate.now() : r.getDateReception());
    }

    /** Identifiants lot_serie des n premiers numéros de série refusés encore présents en quarantaine. */
    public List<Integer> seriesEnQuarantaine(ReceptionLigne l, Integer idQuar, int n) {
        List<String> series = series(l);
        int nbAcceptees = entier(l.getQteAcceptee(), "acceptée");
        List<String> refusees = series.subList(Math.min(nbAcceptees, series.size()), series.size());
        if (refusees.isEmpty() || n <= 0) return List.of();
        String marques = String.join(",", Collections.nCopies(refusees.size(), "?"));
        List<Object> args = new ArrayList<>();
        args.add(l.getIdArticle());
        args.add(idQuar);
        args.addAll(refusees);
        List<Object[]> presents = jdbc.query("""
                SELECT ls.id, ls.numero FROM stock_solde s JOIN lot_serie ls ON ls.id = s.id_lot
                WHERE s.id_article = ? AND s.id_emplacement = ? AND s.quantite > 0 AND ls.numero IN (""" + marques + ")",
                (rs, i) -> new Object[]{rs.getInt(1), rs.getString(2)}, args.toArray());
        Map<String, Integer> parNumero = new HashMap<>();
        presents.forEach(p -> parNumero.put((String) p[1], (Integer) p[0]));
        List<Integer> res = new ArrayList<>();
        for (String num : refusees) {
            Integer idLot = parNumero.get(num);
            if (idLot != null) res.add(idLot);
            if (res.size() == n) break;
        }
        if (res.size() < n) {
            throw new IllegalStateException("Seulement " + res.size() + " n° de série encore en quarantaine pour cette ligne.");
        }
        return res;
    }

    public Integer idLot(ReceptionLigne l, ReferentielLookupPort.ArticleInfoDto art) {
        if (!"LOT".equals(art.tracabilite()) || l.getNumeroLot() == null || l.getNumeroLot().isBlank()) return null;
        return lotRepo.findByIdArticleAndNumero(l.getIdArticle(), l.getNumeroLot().trim()).map(LotSerie::getId).orElse(null);
    }

    private LotSerie lot(Integer idArticle, String type, String numero, LocalDate expiration) {
        return lotRepo.findByIdArticleAndNumero(idArticle, numero).orElseGet(() -> {
            LotSerie ls = new LotSerie();
            ls.setIdArticle(idArticle);
            ls.setType(type);
            ls.setNumero(numero);
            ls.setDateExpiration(expiration);
            return lotRepo.saveAndFlush(ls);
        });
    }

    public Integer emplacement(Integer idDepot, String type) {
        return emplacementRepo.findFirstByIdDepotAndTypeAndActifTrueOrderByIdAsc(idDepot, type).map(Emplacement::getId)
                .orElseThrow(() -> new IllegalStateException("Aucun emplacement " + type + " actif dans le dépôt de réception ("
                        + referentiel.libelleDepot(idDepot) + ")."));
    }

    public BigDecimal facteur(ReceptionLigne l) {
        BigDecimal f = referentiel.facteurConversion(l.getIdArticle(), l.getIdUnite());
        return f == null || f.signum() <= 0 ? BigDecimal.ONE : f;
    }

    static BigDecimal coutBase(BonCommandeLigne bl, BigDecimal facteur) {
        return bl.getPrixUnitaireHt().divide(facteur, 4, RoundingMode.HALF_UP);
    }

    static List<String> series(ReceptionLigne l) {
        if (l.getNumerosSerie() == null || l.getNumerosSerie().isBlank()) return List.of();
        return Arrays.stream(l.getNumerosSerie().split("[,;\\s]+")).map(String::trim).filter(s -> !s.isEmpty()).toList();
    }

    static int entier(BigDecimal q, String quoi) {
        try {
            return q.stripTrailingZeros().intValueExact();
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException("Quantité " + quoi + " non entière (" + q.toPlainString()
                    + ") pour un article suivi à l'unité.");
        }
    }

    // ------------------------------------------------------------------ Interne : saisie

    private void appliquerEntete(Reception r, ReceptionRequest req) {
        if (req.numBl() == null || req.numBl().isBlank()) {
            throw new IllegalArgumentException("Le numéro de bon de livraison (BL) est obligatoire.");
        }
        r.setNumBl(req.numBl().trim());
        if (req.dateReception() != null) {
            if (req.dateReception().isAfter(LocalDate.now())) {
                throw new IllegalArgumentException("La date de réception ne peut pas être dans le futur.");
            }
            r.setDateReception(req.dateReception());
        }
        boolean surplus = Boolean.TRUE.equals(req.autoriserSurplus());
        if (surplus && (req.motifSurplus() == null || req.motifSurplus().isBlank())) {
            throw new IllegalArgumentException("Le motif du surplus est obligatoire.");
        }
        r.setAutoriserSurplus(surplus);
        r.setMotifSurplus(surplus ? req.motifSurplus().trim() : null);
    }

    private void remplacerLignes(Reception r, BonCommande bc, List<ReceptionLigneRequest> lignesReq) {
        if (lignesReq == null || lignesReq.isEmpty()) {
            throw new IllegalArgumentException("Au moins une ligne de réception est requise.");
        }
        Map<Integer, BonCommandeLigne> bcLignes = bcLigneRepo.findByIdBcOrderByIdAsc(bc.getId()).stream()
                .collect(Collectors.toMap(BonCommandeLigne::getId, Function.identity()));
        Set<Integer> vues = new HashSet<>();
        List<ReceptionLigne> nouvelles = new ArrayList<>();
        for (ReceptionLigneRequest lr : lignesReq) {
            if (lr == null || lr.idBcLigne() == null) throw new IllegalArgumentException("Ligne de BC manquante.");
            BonCommandeLigne bl = bcLignes.get(lr.idBcLigne());
            if (bl == null) throw new IllegalArgumentException("La ligne #" + lr.idBcLigne() + " n'appartient pas au BC " + bc.getReference() + ".");
            if (!vues.add(lr.idBcLigne())) throw new IllegalArgumentException("Ligne de BC #" + lr.idBcLigne() + " saisie deux fois.");
            BigDecimal recue = q(lr.qteRecue());
            BigDecimal bl4 = lr.qteBl() == null ? recue : q(lr.qteBl());
            if (recue.signum() == 0 && bl4.signum() == 0) continue;
            BigDecimal acceptee;
            BigDecimal refusee;
            if (lr.qteAcceptee() == null && lr.qteRefusee() == null) {
                acceptee = recue;
                refusee = BigDecimal.ZERO.setScale(4);
            } else if (lr.qteAcceptee() == null) {
                refusee = q(lr.qteRefusee());
                acceptee = recue.subtract(refusee);
            } else if (lr.qteRefusee() == null) {
                acceptee = q(lr.qteAcceptee());
                refusee = recue.subtract(acceptee);
            } else {
                acceptee = q(lr.qteAcceptee());
                refusee = q(lr.qteRefusee());
            }
            if (acceptee.signum() < 0 || refusee.signum() < 0 || acceptee.add(refusee).compareTo(recue) != 0) {
                throw new IllegalArgumentException("Ligne #" + lr.idBcLigne() + " : quantité reçue ≠ acceptée + refusée.");
            }
            ReceptionLigne l = new ReceptionLigne();
            l.setIdReception(r.getId());
            l.setIdBcLigne(bl.getId());
            l.setIdArticle(bl.getIdArticle());
            l.setIdUnite(bl.getIdUnite());
            l.setQteBl(bl4);
            l.setQteRecue(recue);
            l.setQteAcceptee(acceptee);
            l.setQteRefusee(refusee);
            l.setNumeroLot(vide(lr.numeroLot()));
            l.setDateExpiration(lr.dateExpiration());
            l.setNumerosSerie(vide(lr.numerosSerie()));
            l.setMotifRefus(vide(lr.motifRefus()));
            nouvelles.add(l);
        }
        if (nouvelles.isEmpty()) throw new IllegalArgumentException("Aucune quantité saisie.");
        ligneRepo.deleteAll(ligneRepo.findByIdReceptionOrderByIdAsc(r.getId()));
        ligneRepo.flush();
        ligneRepo.saveAll(nouvelles);
    }

    private Integer enregistrerBl(MultipartFile fichier) {
        TypeDocument type = typeDocumentRepo.findByLibelle(TYPE_DOC_BL)
                .orElseThrow(() -> new IllegalStateException("Type de document introuvable : " + TYPE_DOC_BL));
        return fileStorage.saveUpload(fichier, type.getId()).getId();
    }

    private void exigerModifiable(Reception r, SessionUser su) {
        if (Reception.ETAT_BROUILLON.equals(r.getEtat())) {
            exigerSaisisseur(r, su);
        } else if (Reception.ETAT_CONTROLE_QUALITE.equals(r.getEtat())) {
            if (!Acces.aRole(su, Acces.CONTROLEUR_QUALITE) || Objects.equals(r.getIdMagasinier(), su.getId())) {
                throw new AccesRefuseException("En contrôle qualité, seul un Contrôleur Qualité (autre que le magasinier) peut modifier la réception.");
            }
        } else {
            throw new IllegalStateException("Réception " + r.getReference() + " à l'état " + r.getEtat() + " : modification impossible.");
        }
    }

    private static void exigerSaisisseur(Reception r, SessionUser su) {
        if (!Objects.equals(r.getIdMagasinier(), su.getId()) && !Acces.aRole(su, Acces.RESPONSABLE_APPRO)) {
            throw new AccesRefuseException("Action réservée au magasinier auteur de la réception ou au Responsable Appro.");
        }
    }

    private static void exigerEtat(Reception r, String attendu) {
        if (!attendu.equals(r.getEtat())) {
            throw new IllegalStateException("Réception " + r.getReference() + " à l'état " + r.getEtat() + " (" + attendu + " attendu).");
        }
    }

    Reception charger(Integer id) {
        return receptionRepo.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Réception introuvable : #" + id));
    }

    private BonCommande chargerBc(Integer id) {
        return bcRepo.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Bon de commande introuvable : #" + id));
    }

    private static ResultatDto resultat(Reception r, BonCommande bc, BigDecimal note) {
        return new ResultatDto(r.getId(), r.getReference(), r.getEtat(), r.getVersion(), bc.getEtat(),
                bc.getMontantEngageHt(), note);
    }

    private static BigDecimal q(BigDecimal v) {
        if (v == null) return BigDecimal.ZERO.setScale(4);
        if (v.signum() < 0) throw new IllegalArgumentException("Les quantités ne peuvent pas être négatives.");
        return v.setScale(4, RoundingMode.HALF_UP);
    }

    private static String vide(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String nb(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }

    static String lien(Integer idReception) {
        return "/appro/receptions/" + idReception;
    }
}
