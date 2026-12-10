package s5.itu.projetgestion.service.approvisionnement.consultation;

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
import tools.jackson.databind.ObjectMapper;
import s5.itu.projetgestion.config.Acces;
import s5.itu.projetgestion.dto.auth.SessionUser;
import s5.itu.projetgestion.err.AccesRefuseException;
import s5.itu.projetgestion.model.approvisionnement.commande.BonCommande;
import s5.itu.projetgestion.model.approvisionnement.consultation.*;
import s5.itu.projetgestion.model.commun.Document;
import s5.itu.projetgestion.model.commun.TypeDocument;
import s5.itu.projetgestion.repository.approvisionnement.commande.BonCommandeRepository;
import s5.itu.projetgestion.repository.approvisionnement.consultation.*;
import s5.itu.projetgestion.repository.commun.TypeDocumentRepository;
import s5.itu.projetgestion.service.approvisionnement.port.*;
import s5.itu.projetgestion.service.commun.FileStorageService;
import s5.itu.projetgestion.service.notification.NotificationService;

/**
 * Bloc A2 — P3 : comparateur global, contrôle des 3 offres / dérogation (RG-CON-01), avis Finance (C1),
 * arbitrage Responsable Appro / DG (RG-CON-10, RG-DRT-A02 n°5), lignes retenues et appel C3 (génération des BC).
 *
 * Cycle : COMPAREE → transmettre → EN_ATTENTE_FINANCE → avis →
 *   (niveau RESP_APPRO) reste EN_ATTENTE_FINANCE avec avis courant → arbitrer → ARBITREE → C3 → CLOTUREE
 *   (niveau DG)         EN_ATTENTE_DG → arbitrer → ARBITREE → C3 → CLOTUREE
 *   RENVOI → OUVERTE ; REJET → REJETEE.
 */
@Service
@Transactional
public class ArbitrageConsultationService {

    public static final String NIVEAU_RESP_APPRO = "RESP_APPRO";
    public static final String NIVEAU_DG = "DG";

    private static final String TYPE_ENTITE = "CONSULTATION";
    private static final String MODULE_APPRO = "APPROVISIONNEMENT";
    private static final String TYPE_DOC_DEROGATION = "JUSTIFICATIF_DEROGATION";
    private static final Set<String> MOTIFS_DEROGATION = Set.of("FOURNISSEUR_UNIQUE", "URGENCE", "PETIT_MONTANT");
    private static final Set<String> AVIS_VALIDES = Set.of(
            AvisFinance.AVIS_FAVORABLE, AvisFinance.AVIS_FAVORABLE_SOUS_RESERVE, AvisFinance.AVIS_DEFAVORABLE);
    private static final Set<String> CHOIX_VALIDES = Set.of(
            DecisionArbitrage.CHOIX_RECOMMANDE, DecisionArbitrage.CHOIX_AUTRE,
            DecisionArbitrage.CHOIX_RENVOI, DecisionArbitrage.CHOIX_REJET);
    private static final BigDecimal SEUIL_DEFAUT = new BigDecimal("500000");

    private final ConsultationRepository consultationRepo;
    private final ConsultationLigneRepository ligneRepo;
    private final ProformaRepository proformaRepo;
    private final ProformaLigneRepository proformaLigneRepo;
    private final AvisFinanceRepository avisFinanceRepo;
    private final DecisionArbitrageRepository decisionRepo;
    private final BonCommandeRepository bcRepo;
    private final ConsultationService consultationService;
    private final ComparateurService comparateurService;
    private final HistoEtatService histoEtatService;
    private final PolitiqueApproService politiqueService;
    private final AutoriteApproService autorite;
    private final ObjectProvider<BudgetApproPort> budgetPortProvider;
    private final ObjectProvider<CommandeGenerationService> commandeGenerationProvider;
    private final ObjectProvider<DemandeAchatPort> demandeAchatPortProvider;
    private final NotificationService notificationService;
    private final FileStorageService fileStorageService;
    private final TypeDocumentRepository typeDocumentRepo;
    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public ArbitrageConsultationService(ConsultationRepository consultationRepo,
                                        ConsultationLigneRepository ligneRepo,
                                        ProformaRepository proformaRepo,
                                        ProformaLigneRepository proformaLigneRepo,
                                        AvisFinanceRepository avisFinanceRepo,
                                        DecisionArbitrageRepository decisionRepo,
                                        BonCommandeRepository bcRepo,
                                        ConsultationService consultationService,
                                        ComparateurService comparateurService,
                                        HistoEtatService histoEtatService,
                                        PolitiqueApproService politiqueService,
                                        AutoriteApproService autorite,
                                        ObjectProvider<BudgetApproPort> budgetPortProvider,
                                        ObjectProvider<CommandeGenerationService> commandeGenerationProvider,
                                        ObjectProvider<DemandeAchatPort> demandeAchatPortProvider,
                                        NotificationService notificationService,
                                        FileStorageService fileStorageService,
                                        TypeDocumentRepository typeDocumentRepo,
                                        JdbcTemplate jdbc,
                                        ObjectMapper objectMapper) {
        this.consultationRepo = consultationRepo;
        this.ligneRepo = ligneRepo;
        this.proformaRepo = proformaRepo;
        this.proformaLigneRepo = proformaLigneRepo;
        this.avisFinanceRepo = avisFinanceRepo;
        this.decisionRepo = decisionRepo;
        this.bcRepo = bcRepo;
        this.consultationService = consultationService;
        this.comparateurService = comparateurService;
        this.histoEtatService = histoEtatService;
        this.politiqueService = politiqueService;
        this.autorite = autorite;
        this.budgetPortProvider = budgetPortProvider;
        this.commandeGenerationProvider = commandeGenerationProvider;
        this.demandeAchatPortProvider = demandeAchatPortProvider;
        this.notificationService = notificationService;
        this.fileStorageService = fileStorageService;
        this.typeDocumentRepo = typeDocumentRepo;
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    // =====================================================================
    // DTOs & requêtes
    // =====================================================================

    public record DerogationRequest(Boolean derogation, String motif, String justification) {}

    public record TransmissionFinanceRequest(String motif) {}

    public record AvisFinanceRequest(String avis, String motif) {}

    public record ArbitrageRequest(
            String choix,
            Integer idProforma,
            List<Integer> lignesRetenues,
            String motif,
            Boolean derogationApprouvee,
            Integer idDepot
    ) {}

    public record ActionsDto(
            boolean peutDeroger,
            boolean peutComparer,
            boolean peutTransmettreFinance,
            boolean peutEmettreAvis,
            boolean peutArbitrer,
            boolean peutEscaladerDg
    ) {}

    public record WorkflowDto(
            int nbProformas,
            int minProformasRequis,
            boolean derogationRequise,
            boolean conditionOffresRemplie,
            Integer idProformaRecommandee,
            BigDecimal montantRecommandeHt,
            BigDecimal seuilArbitrageDgAr,
            String niveauArbitrageRequis,
            List<String> motifsNiveau,
            AvisFinance avisCourant,
            boolean autoActe,
            boolean autoDemande,
            ActionsDto actions,
            ApercuBudgetDto budget
    ) {}

    /**
     * Aperçu de l'enveloppe budgétaire touchée par la consultation, calculé en direct (C1) : ce que la Finance
     * doit voir AVANT d'émettre son avis. Le périmètre est figé sur la consultation (RG-ENG-02) : unité
     * d'imputation × exercice × nature budgétaire. {@code alertes} signale tout ce qui pourrait prêter à
     * confusion (repli INVESTISSEMENT → APPROVISIONNEMENT, budget absent, disponible insuffisant).
     */
    public record ApercuBudgetDto(
            Integer idUniteImputation,
            String uniteCode,
            String uniteLibelle,
            Integer exercice,
            String natureBudget,
            String natureRetenue,
            boolean budgetExistant,
            BigDecimal budgetValide,
            BigDecimal engage,
            BigDecimal disponible,
            BigDecimal montantAchatHt,
            BigDecimal disponibleApres,
            int nbLignes,
            int nbLignesImmobilisation,
            List<String> alertes
    ) {}

    public record OffreClasseeDto(
            Integer idProforma,
            Integer idTiers,
            String fournisseurCode,
            String fournisseur,
            String refDevis,
            LocalDate dateValidite,
            boolean expiree,
            BigDecimal montantTotalHt,
            BigDecimal montantTotalTtc,
            BigDecimal fraisAnnexes,
            int delaiLivraison,
            int delaiPaiement,
            BigDecimal noteQualite,
            BigDecimal sPrix,
            BigDecimal sDelai,
            BigDecimal sPaiement,
            BigDecimal sQualite,
            BigDecimal scoreGlobal,
            Integer rang,
            boolean recommandee,
            boolean retenue,
            List<String> avantages,
            List<String> inconvenients,
            String bilan,
            String documentUrl
    ) {}

    public record CelluleMatriceDto(
            Integer idProformaLigne,
            Integer idProforma,
            String fournisseur,
            BigDecimal prixUnitaireHt,
            BigDecimal tauxTva,
            BigDecimal montantHt,
            BigDecimal scoreLigne,
            boolean meilleure,
            boolean retenue
    ) {}

    public record LigneMatriceDto(
            Integer idConsultationLigne,
            Integer idArticle,
            String articleSku,
            String article,
            BigDecimal quantite,
            String unite,
            Integer idProformaLigneMeilleure,
            List<CelluleMatriceDto> offres
    ) {}

    public record ComparateurGlobalDto(
            Integer idConsultation,
            String reference,
            String objet,
            String etat,
            String mode,
            boolean comparee,
            ComparateurService.Poids poids,
            List<OffreClasseeDto> classement,
            List<LigneMatriceDto> matrice,
            WorkflowDto workflow
    ) {}

    public record BcGenereDto(Integer id, String reference, Integer idTiers, BigDecimal montantHt, BigDecimal montantTtc) {}

    public record ArbitrageResultatDto(
            Integer idConsultation,
            String reference,
            String etat,
            DecisionArbitrage decision,
            List<BcGenereDto> bonsCommande
    ) {}

    // =====================================================================
    // Lecture : comparateur global & workflow
    // =====================================================================

    @Transactional(readOnly = true)
    public ComparateurGlobalDto comparateur(Integer idConsultation, SessionUser su) {
        Consultation c = trouver(idConsultation);
        ConsultationService.ConsultationDetailDto detail = consultationService.detail(idConsultation);
        Contexte ctx = contexte(c);

        ComparateurService.Poids poids = new ComparateurService.Poids(c.getWPrix(), c.getWDelai(), c.getWPaiement(), c.getWQualite());
        boolean comparee = ctx.proformas.stream().allMatch(p -> p.getScoreGlobal() != null) && !ctx.proformas.isEmpty();

        // Sous-scores recalculés à l'identique (moteur déterministe) pour l'affichage détaillé.
        Map<Integer, ComparateurService.ResultatOffre> resultats = new HashMap<>();
        if (comparee) {
            List<ComparateurService.OffreComparaison> offres = detail.proformas().stream()
                    .map(p -> new ComparateurService.OffreComparaison(p.id(), p.idTiers(), p.fournisseur(),
                            p.montantTotalHt(), p.delaiLivraison(), p.delaiPaiement(), p.noteQualite()))
                    .toList();
            for (ComparateurService.ResultatOffre r : comparateurService.comparer(offres, poids)) {
                resultats.put(r.idProforma(), r);
            }
        }

        Integer idRecommandee = ctx.recommandee == null ? null : ctx.recommandee.getId();
        LocalDate today = LocalDate.now();
        List<OffreClasseeDto> classement = detail.proformas().stream().map(p -> {
            ComparateurService.ResultatOffre r = resultats.get(p.id());
            String bilan = p.avantagesInconvenients();
            boolean retenue = p.lignes().stream().anyMatch(l -> Boolean.TRUE.equals(l.retenue()));
            return new OffreClasseeDto(
                    p.id(), p.idTiers(), p.fournisseurCode(), p.fournisseur(), p.refDevis(), p.dateValidite(),
                    p.dateValidite() != null && p.dateValidite().isBefore(today),
                    p.montantTotalHt(), p.montantTotalTtc(), p.fraisAnnexes(),
                    p.delaiLivraison(), p.delaiPaiement(), p.noteQualite(),
                    r == null ? null : r.sPrix().setScale(4, RoundingMode.HALF_UP),
                    r == null ? null : r.sDelai().setScale(4, RoundingMode.HALF_UP),
                    r == null ? null : r.sPaiement().setScale(4, RoundingMode.HALF_UP),
                    r == null ? null : r.sQualite().setScale(4, RoundingMode.HALF_UP),
                    p.scoreGlobal(),
                    r == null ? null : r.rang(),
                    Objects.equals(p.id(), idRecommandee) && comparee,
                    retenue,
                    partieBilan(bilan, "Avantages : "),
                    partieBilan(bilan, "Inconvénients : "),
                    bilan,
                    p.documentUrl());
        }).toList();

        Map<Integer, Integer> meilleureParCl = meilleuresLignes(ctx).entrySet().stream()
                .collect(Collectors.toMap(Map.Entry::getKey, e -> e.getValue().getId()));
        List<LigneMatriceDto> matrice = detail.lignes().stream().map(cl -> {
            List<CelluleMatriceDto> cellules = new ArrayList<>();
            for (ConsultationService.ProformaDto p : detail.proformas()) {
                p.lignes().stream().filter(l -> Objects.equals(l.idConsultationLigne(), cl.id())).findFirst()
                        .ifPresent(l -> cellules.add(new CelluleMatriceDto(
                                l.id(), p.id(), p.fournisseur(), l.prixUnitaireHt(), l.tauxTva(), l.montantHt(),
                                l.scoreLigne(), Objects.equals(meilleureParCl.get(cl.id()), l.id()),
                                Boolean.TRUE.equals(l.retenue()))));
            }
            return new LigneMatriceDto(cl.id(), cl.idArticle(), cl.articleSku(), cl.articleLibelle(), cl.quantite(),
                    cl.uniteLibelle(), meilleureParCl.get(cl.id()), cellules);
        }).toList();

        return new ComparateurGlobalDto(c.getId(), c.getReference(), c.getObjet(), c.getEtat(), c.getMode(), comparee,
                poids, classement, matrice, workflow(c, ctx, su));
    }

    @Transactional(readOnly = true)
    public WorkflowDto workflow(Integer idConsultation, SessionUser su) {
        Consultation c = trouver(idConsultation);
        return workflow(c, contexte(c), su);
    }

    // =====================================================================
    // Dérogation au minimum de pro-formas (RG-CON-01)
    // =====================================================================

    public ConsultationService.ConsultationDetailDto definirDerogation(Integer idConsultation, DerogationRequest req,
                                                                       MultipartFile fichier, Integer idUser) {
        Consultation c = trouver(idConsultation);
        if (!Consultation.ETAT_OUVERTE.equals(c.getEtat()) && !Consultation.ETAT_COMPAREE.equals(c.getEtat())) {
            throw new IllegalStateException("La dérogation ne peut être modifiée qu'avant la transmission à la Finance (état actuel : "
                    + c.getEtat() + ").");
        }
        boolean derog = req != null && Boolean.TRUE.equals(req.derogation());
        if (derog) {
            String motif = req.motif() == null ? "" : req.motif().trim().toUpperCase(Locale.ROOT);
            if (!MOTIFS_DEROGATION.contains(motif)) {
                throw new IllegalArgumentException("Motif de dérogation invalide (attendus : FOURNISSEUR_UNIQUE, URGENCE, PETIT_MONTANT).");
            }
            if (req.justification() == null || req.justification().isBlank()) {
                throw new IllegalArgumentException("La justification de la dérogation est obligatoire.");
            }
            c.setDerogation(true);
            c.setMotifDerogation(motif);
            c.setJustificationDerogation(req.justification().trim());
            if (fichier != null && !fichier.isEmpty()) {
                TypeDocument type = typeDocumentRepo.findByLibelle(TYPE_DOC_DEROGATION)
                        .orElseThrow(() -> new IllegalStateException("Type de document introuvable : " + TYPE_DOC_DEROGATION));
                Document doc = fileStorageService.saveUpload(fichier, type.getId());
                c.setIdDocumentDerogation(doc.getId());
            }
        } else {
            c.setDerogation(false);
            c.setMotifDerogation(null);
            c.setJustificationDerogation(null);
            c.setIdDocumentDerogation(null);
        }
        consultationRepo.save(c);
        histoEtatService.tracer(TYPE_ENTITE, c.getId(), c.getEtat(), c.getEtat(), idUser, null,
                derog ? "Dérogation " + c.getMotifDerogation() + " : " + c.getJustificationDerogation()
                      : "Dérogation retirée");
        return consultationService.detail(c.getId());
    }

    // =====================================================================
    // Transmission à la Finance (contrôle ≥ min_proformas)
    // =====================================================================

    public ConsultationService.ConsultationDetailDto transmettreFinance(Integer idConsultation, TransmissionFinanceRequest req,
                                                                        Integer idUser) {
        Consultation c = trouver(idConsultation);
        if (!Consultation.ETAT_COMPAREE.equals(c.getEtat())) {
            throw new IllegalStateException("La consultation doit être comparée avant transmission à la Finance (état actuel : "
                    + c.getEtat() + ").");
        }
        Contexte ctx = contexte(c);
        int min = minProformas();
        if (ctx.proformas.size() < min && !Boolean.TRUE.equals(c.getDerogation())) {
            throw new IllegalArgumentException("RG-CON-01 : " + ctx.proformas.size() + " pro-forma(s) reçue(s) pour " + min
                    + " requises. Saisissez des offres supplémentaires ou une dérogation motivée.");
        }
        if (ctx.proformas.stream().anyMatch(p -> p.getScoreGlobal() == null)) {
            throw new IllegalStateException("Comparatif incomplet : relancez la comparaison avant transmission.");
        }
        String motif = req == null || req.motif() == null || req.motif().isBlank() ? null : req.motif().trim();
        c.setMotifTransmissionFinance(motif);
        actualiserNatureBudget(c, idUser);
        c.setEtat(Consultation.ETAT_EN_ATTENTE_FINANCE);
        consultationRepo.save(c);
        histoEtatService.tracer(TYPE_ENTITE, c.getId(), Consultation.ETAT_COMPAREE, Consultation.ETAT_EN_ATTENTE_FINANCE,
                idUser, null, "Transmission pour avis Finance" + (motif == null ? "" : " — " + motif));

        String msgAvis = "La consultation " + c.getReference() + " (" + c.getObjet() + ") attend votre avis budgétaire.";
        for (Integer idPoste : postesAvisFinance()) {
            notificationService.notifierPoste(idPoste, MODULE_APPRO, MODULE_APPRO, "AVIS_FINANCE_DEMANDE", msgAvis, lien(c));
        }
        return consultationService.detail(c.getId());
    }

    // =====================================================================
    // Avis Finance (C1 : situation budgétaire)
    // =====================================================================

    public ConsultationService.ConsultationDetailDto emettreAvisFinance(Integer idConsultation, AvisFinanceRequest req,
                                                                        SessionUser su) {
        Consultation c = trouver(idConsultation);
        String mention = exigerAutoriteFinance(su);
        if (!Consultation.ETAT_EN_ATTENTE_FINANCE.equals(c.getEtat())) {
            throw new IllegalStateException("La consultation n'est pas en attente d'avis Finance (état actuel : " + c.getEtat() + ").");
        }
        Contexte ctx = contexte(c);
        if (ctx.avisCourant != null) {
            throw new IllegalStateException("Un avis Finance a déjà été émis sur ce cycle : la consultation attend l'arbitrage.");
        }
        String avis = req == null || req.avis() == null ? "" : req.avis().trim().toUpperCase(Locale.ROOT);
        if (!AVIS_VALIDES.contains(avis)) {
            throw new IllegalArgumentException("Avis invalide (attendus : FAVORABLE, FAVORABLE_SOUS_RESERVE, DEFAVORABLE).");
        }
        if (req.motif() == null || req.motif().isBlank()) {
            throw new IllegalArgumentException("Le motif de l'avis Finance est obligatoire.");
        }

        BudgetApproPort budgetPort = budgetPortProvider.getIfAvailable();
        if (budgetPort == null) {
            throw new IllegalStateException("Service budgétaire (contrat C1) indisponible.");
        }
        actualiserNatureBudget(c, su.getId());
        BudgetApproPort.SituationBudgetDto sit = budgetPort.situationAppro(c.getIdUniteImputation(), c.getExercice(), c.getNatureBudget());
        Selection reco = selectionRecommandee(c, ctx);
        BigDecimal montant = reco.montantHt();
        BigDecimal dispoAvant = sit.disponible() == null ? null : sit.disponible().setScale(2, RoundingMode.HALF_UP);
        BigDecimal dispoApres = dispoAvant == null ? null : dispoAvant.subtract(montant).setScale(2, RoundingMode.HALF_UP);
        if (AvisFinance.AVIS_FAVORABLE.equals(avis) && (dispoApres == null || dispoApres.signum() < 0)) {
            throw new IllegalArgumentException("Disponible budgétaire insuffisant (" + (dispoApres == null ? "aucun budget" : dispoApres + " Ar")
                    + " après achat) : émettez un avis FAVORABLE_SOUS_RESERVE ou DEFAVORABLE.");
        }

        AvisFinance a = new AvisFinance();
        a.setIdConsultation(c.getId());
        a.setAvis(avis);
        a.setMotif(req.motif().trim());
        a.setBudget(sit.budgetValide() == null ? null : sit.budgetValide().setScale(2, RoundingMode.HALF_UP));
        a.setEngage(sit.engage() == null ? BigDecimal.ZERO.setScale(2) : sit.engage().setScale(2, RoundingMode.HALF_UP));
        a.setDisponibleAvant(dispoAvant);
        a.setMontantAchatHt(montant);
        a.setDisponibleApres(dispoApres);
        a.setIdUser(su.getId());
        a.setMentionDelegation(mention);
        a.setDateAvis(LocalDateTime.now());
        a = avisFinanceRepo.save(a);

        Niveau niveau = niveau(c, montant, a);
        String etatAvant = c.getEtat();
        if (NIVEAU_DG.equals(niveau.code())) {
            c.setEtat(Consultation.ETAT_EN_ATTENTE_DG);
            consultationRepo.save(c);
            histoEtatService.tracer(TYPE_ENTITE, c.getId(), etatAvant, c.getEtat(), su.getId(), mention,
                    "Avis Finance " + avis + " — arbitrage DG requis (" + String.join(" ; ", niveau.motifs()) + ")");
            notifierDg(c, "La consultation " + c.getReference() + " attend votre arbitrage (avis Finance : " + avis + ").");
        } else {
            histoEtatService.tracer(TYPE_ENTITE, c.getId(), etatAvant, etatAvant, su.getId(), mention,
                    "Avis Finance " + avis + " — arbitrage Responsable Appro");
            notificationService.notifierRoleModule(Acces.RESPONSABLE_APPRO, MODULE_APPRO, "ARBITRAGE_DEMANDE",
                    "La consultation " + c.getReference() + " attend votre arbitrage (avis Finance : " + avis + ").", lien(c));
        }
        notificationService.notifierModule(c.getIdAcheteur(), MODULE_APPRO, "AVIS_FINANCE_EMIS",
                "Avis Finance " + avis + " sur la consultation " + c.getReference() + ".", lien(c));
        return consultationService.detail(c.getId());
    }

    /**
     * Escalade vers le DG d'une consultation déjà dotée d'un avis Finance (exigence DG posée après l'avis,
     * ou Responsable Appro en auto-acte). Sans effet dans les autres cas.
     */
    public void escaladerSiAvisEmis(Integer idConsultation, Integer idUser) {
        Consultation c = trouver(idConsultation);
        if (!Consultation.ETAT_EN_ATTENTE_FINANCE.equals(c.getEtat()) || !Boolean.TRUE.equals(c.getExigerArbitrageDg())) {
            return;
        }
        if (avisCourant(c) == null) {
            return;
        }
        c.setEtat(Consultation.ETAT_EN_ATTENTE_DG);
        consultationRepo.save(c);
        histoEtatService.tracer(TYPE_ENTITE, c.getId(), Consultation.ETAT_EN_ATTENTE_FINANCE, Consultation.ETAT_EN_ATTENTE_DG,
                idUser, null, "Escalade vers l'arbitrage DG");
        notifierDg(c, "La consultation " + c.getReference() + " a été escaladée pour votre arbitrage.");
    }

    // =====================================================================
    // Arbitrage
    // =====================================================================

    public ArbitrageResultatDto arbitrer(Integer idConsultation, ArbitrageRequest req, SessionUser su) {
        if (su == null) throw new AccesRefuseException("Vous devez être connecté");
        Consultation c = trouver(idConsultation);
        if (!Consultation.ETAT_EN_ATTENTE_FINANCE.equals(c.getEtat()) && !Consultation.ETAT_EN_ATTENTE_DG.equals(c.getEtat())) {
            throw new IllegalStateException("La consultation n'est pas en attente d'arbitrage (état actuel : " + c.getEtat() + ").");
        }
        Contexte ctx = contexte(c);
        if (ctx.avisCourant == null) {
            throw new IllegalStateException("L'avis Finance est requis avant tout arbitrage.");
        }
        if (req == null) throw new IllegalArgumentException("La décision d'arbitrage est obligatoire.");
        String choix = req.choix() == null ? "" : req.choix().trim().toUpperCase(Locale.ROOT);
        if (!CHOIX_VALIDES.contains(choix)) {
            throw new IllegalArgumentException("Choix invalide (attendus : RECOMMANDE, AUTRE, RENVOI, REJET).");
        }
        if (req.motif() == null || req.motif().isBlank()) {
            throw new IllegalArgumentException("Le motif de la décision d'arbitrage est obligatoire.");
        }
        boolean retientOffre = DecisionArbitrage.CHOIX_RECOMMANDE.equals(choix) || DecisionArbitrage.CHOIX_AUTRE.equals(choix);

        Boolean derogApprouvee = null;
        if (Boolean.TRUE.equals(c.getDerogation())) {
            derogApprouvee = req.derogationApprouvee();
            if (retientOffre && derogApprouvee == null) {
                throw new IllegalArgumentException("La consultation porte une dérogation : précisez si elle est approuvée.");
            }
            if (retientOffre && !derogApprouvee) {
                throw new IllegalArgumentException("Dérogation refusée : seule une décision RENVOI ou REJET est possible.");
            }
        }

        Selection selection = retientOffre ? selection(c, ctx, choix, req) : selectionRecommandee(c, ctx);
        Niveau niveau = niveau(c, selection.montantHt(), ctx.avisCourant);

        // --- Autorité (RG-CON-10, RG-DRT-A02) ---
        AutoriteDg dg = autoriteDg(su);
        boolean exigeDg = Consultation.ETAT_EN_ATTENTE_DG.equals(c.getEtat()) || NIVEAU_DG.equals(niveau.code());
        String mention;
        if (exigeDg) {
            if (!dg.autorise()) {
                throw new AccesRefuseException("Arbitrage réservé au DG (" + String.join(" ; ", niveau.motifs()) + ").");
            }
            mention = dg.mention();
        } else if (dg.autorise()) {
            mention = dg.mention();
        } else if (Acces.aRole(su, Acces.RESPONSABLE_APPRO)) {
            if (estAutoActe(c, ctx, su.getId())) {
                throw new AccesRefuseException("Auto-acte : vous êtes acheteur de la consultation ou demandeur d'une DA incluse. "
                        + "Escaladez l'arbitrage vers le DG.");
            }
            mention = null;
        } else {
            throw new AccesRefuseException("Arbitrage réservé au Responsable Appro ou au DG.");
        }

        // RG-DRT-A02 n°5 : le DG arbitrant sa propre demande ne peut passer outre un avis Finance défavorable.
        if (retientOffre && dg.autorise() && ctx.demandeurs.contains(su.getId())
                && AvisFinance.AVIS_DEFAVORABLE.equals(ctx.avisCourant.getAvis())) {
            throw new IllegalStateException("RG-DRT-A02 n°5 : auto-demande du DG avec avis Finance DEFAVORABLE — "
                    + "seuls un RENVOI ou un REJET sont possibles.");
        }

        DecisionArbitrage d = new DecisionArbitrage();
        d.setIdConsultation(c.getId());
        d.setChoix(choix);
        d.setDerogationApprouvee(derogApprouvee);
        d.setMotif(req.motif().trim());
        d.setIdUser(su.getId());
        d.setMentionDelegation(mention);
        d.setDateDecision(LocalDateTime.now());
        d.setScoresSnapshot(snapshot(ctx));

        String etatAvant = c.getEtat();
        List<BcGenereDto> bcs = List.of();
        switch (choix) {
            case DecisionArbitrage.CHOIX_RECOMMANDE, DecisionArbitrage.CHOIX_AUTRE -> {
                LocalDate today = LocalDate.now();
                for (Proforma p : selection.parProforma().keySet().stream().map(ctx.proformaParId::get).toList()) {
                    if (p.getDateValidite() != null && p.getDateValidite().isBefore(today)) {
                        throw new IllegalStateException("L'offre de " + p.getIdTiers() + " a expiré le " + p.getDateValidite()
                                + " : renvoyez la consultation pour actualisation.");
                    }
                }
                Set<Integer> idsRetenus = selection.parProforma().values().stream().flatMap(List::stream)
                        .map(ProformaLigne::getId).collect(Collectors.toSet());
                for (ProformaLigne pl : ctx.lignes) {
                    pl.setRetenue(idsRetenus.contains(pl.getId()));
                    proformaLigneRepo.save(pl);
                }
                d.setIdProforma(selection.parProforma().size() == 1 ? selection.parProforma().keySet().iterator().next() : null);
                d.setMontantHt(selection.montantHt());
                decisionRepo.save(d);

                c.setEtat(Consultation.ETAT_ARBITREE);
                consultationRepo.save(c);
                histoEtatService.tracer(TYPE_ENTITE, c.getId(), etatAvant, Consultation.ETAT_ARBITREE, su.getId(), mention,
                        "Arbitrage " + choix + " (" + selection.montantHt() + " Ar HT) — " + d.getMotif());

                CommandeGenerationService c3 = commandeGenerationProvider.getIfAvailable();
                if (c3 == null) {
                    throw new IllegalStateException("Service de génération des BC (contrat C3) indisponible.");
                }
                List<Integer> ids = c3.creerDepuisArbitrage(c.getId(), req.idDepot(), su.getId());
                bcs = bcRepo.findAllById(ids).stream()
                        .sorted(Comparator.comparing(BonCommande::getId))
                        .map(bc -> new BcGenereDto(bc.getId(), bc.getReference(), bc.getIdTiers(), bc.getMontantHt(), bc.getMontantTtc()))
                        .toList();
            }
            case DecisionArbitrage.CHOIX_RENVOI -> {
                decisionRepo.save(d);
                for (Proforma p : ctx.proformas) {
                    p.setScoreGlobal(null);
                    p.setAvantagesInconvenients(null);
                    proformaRepo.save(p);
                }
                for (ProformaLigne pl : ctx.lignes) {
                    pl.setScoreLigne(null);
                    pl.setRetenue(false);
                    proformaLigneRepo.save(pl);
                }
                c.setMotifTransmissionFinance(null);
                c.setEtat(Consultation.ETAT_OUVERTE);
                consultationRepo.save(c);
                histoEtatService.tracer(TYPE_ENTITE, c.getId(), etatAvant, Consultation.ETAT_OUVERTE, su.getId(), mention,
                        "Renvoi pour complément — " + d.getMotif());
            }
            default -> { // REJET
                decisionRepo.save(d);
                for (ProformaLigne pl : ctx.lignes) {
                    if (Boolean.TRUE.equals(pl.getRetenue())) {
                        pl.setRetenue(false);
                        proformaLigneRepo.save(pl);
                    }
                }
                c.setEtat(Consultation.ETAT_REJETEE);
                consultationRepo.save(c);
                DemandeAchatPort daPort = demandeAchatPortProvider.getIfAvailable();
                if (daPort != null) {
                    for (ConsultationLigne cl : ctx.consultationLignes) {
                        daPort.changerEtatLigne(cl.getIdDaLigne(), "A_ACHETER", su.getId(),
                                "Consultation " + c.getReference() + " rejetée à l'arbitrage");
                    }
                }
                histoEtatService.tracer(TYPE_ENTITE, c.getId(), etatAvant, Consultation.ETAT_REJETEE, su.getId(), mention,
                        "Rejet — " + d.getMotif());
            }
        }

        notificationService.notifierModule(c.getIdAcheteur(), MODULE_APPRO, "CONSULTATION_ARBITREE",
                "Consultation " + c.getReference() + " : décision " + choix + " — " + d.getMotif(), lien(c));

        Consultation apres = trouver(c.getId());
        return new ArbitrageResultatDto(apres.getId(), apres.getReference(), apres.getEtat(), d, bcs);
    }

    // =====================================================================
    // Règles internes
    // =====================================================================

    private record Contexte(
            List<ConsultationLigne> consultationLignes,
            List<Proforma> proformas,
            Map<Integer, Proforma> proformaParId,
            List<ProformaLigne> lignes,
            Proforma recommandee,
            AvisFinance avisCourant,
            Set<Integer> demandeurs
    ) {}

    private record Selection(Map<Integer, List<ProformaLigne>> parProforma, BigDecimal montantHt) {}

    private record Niveau(String code, List<String> motifs) {}

    private record AutoriteDg(boolean autorise, String mention) {}

    private Contexte contexte(Consultation c) {
        List<ConsultationLigne> cls = ligneRepo.findByIdConsultationOrderByIdAsc(c.getId());
        List<Proforma> proformas = proformaRepo.findByIdConsultationOrderByIdAsc(c.getId());
        Map<Integer, Proforma> parId = proformas.stream().collect(Collectors.toMap(Proforma::getId, Function.identity()));
        List<ProformaLigne> lignes = parId.isEmpty() ? List.of() : proformaLigneRepo.findByIdProformaInOrderByIdAsc(parId.keySet());
        Proforma reco = proformas.stream().min(ORDRE_CLASSEMENT).orElse(null);
        return new Contexte(cls, proformas, parId, lignes, reco, avisCourant(c), demandeurs(c));
    }

    /** Ordre RG-CON-06 : score DESC, coût ASC, délai ASC, qualité DESC, id ASC. */
    private static final Comparator<Proforma> ORDRE_CLASSEMENT = Comparator
            .comparing(Proforma::getScoreGlobal, Comparator.nullsLast(Comparator.reverseOrder()))
            .thenComparing(Proforma::getMontantTotalHt)
            .thenComparing(Proforma::getDelaiLivraison)
            .thenComparing(Proforma::getNoteQualite, Comparator.reverseOrder())
            .thenComparing(Proforma::getId);

    private static final Comparator<ProformaLigne> ORDRE_LIGNE = Comparator
            .comparing(ProformaLigne::getScoreLigne, Comparator.nullsLast(Comparator.reverseOrder()))
            .thenComparing(ProformaLigne::getMontantHt)
            .thenComparing(ProformaLigne::getId);

    /** Avis du cycle courant : le plus récent, sauf s'il précède un RENVOI (nouveau cycle). */
    private AvisFinance avisCourant(Consultation c) {
        AvisFinance dernier = avisFinanceRepo.findFirstByIdConsultationOrderByDateAvisDescIdDesc(c.getId()).orElse(null);
        if (dernier == null) return null;
        Optional<DecisionArbitrage> renvoi = decisionRepo.findByIdConsultationOrderByDateDecisionDescIdDesc(c.getId()).stream()
                .filter(d -> DecisionArbitrage.CHOIX_RENVOI.equals(d.getChoix()))
                .findFirst();
        if (renvoi.isPresent() && !dernier.getDateAvis().isAfter(renvoi.get().getDateDecision())) {
            return null;
        }
        return dernier;
    }

    private Set<Integer> demandeurs(Consultation c) {
        return new HashSet<>(jdbc.queryForList("""
                SELECT DISTINCT da.id_demandeur
                FROM consultation_ligne cl
                JOIN demande_achat_ligne dal ON dal.id = cl.id_da_ligne
                JOIN demande_achat da ON da.id = dal.id_da
                WHERE cl.id_consultation = ?
                """, Integer.class, c.getId()));
    }

    private static boolean estAutoActe(Consultation c, Contexte ctx, Integer idUser) {
        return Objects.equals(c.getIdAcheteur(), idUser) || ctx.demandeurs.contains(idUser);
    }

    private Niveau niveau(Consultation c, BigDecimal montant, AvisFinance avis) {
        List<String> motifs = new ArrayList<>();
        BigDecimal seuil = seuil();
        if (Boolean.TRUE.equals(c.getExigerArbitrageDg())) {
            motifs.add("Objet sensible : arbitrage DG exigé");
        }
        if (montant != null && montant.compareTo(seuil) > 0) {
            motifs.add("Montant " + montant + " Ar HT > seuil " + seuil.setScale(2, RoundingMode.HALF_UP) + " Ar");
        }
        if (avis != null && AvisFinance.AVIS_DEFAVORABLE.equals(avis.getAvis())) {
            motifs.add("Avis Finance défavorable");
        }
        if (Boolean.TRUE.equals(c.getDerogation()) && !"PETIT_MONTANT".equalsIgnoreCase(c.getMotifDerogation())) {
            motifs.add("Dérogation " + c.getMotifDerogation() + " : seule une dérogation PETIT_MONTANT relève du Responsable Appro");
        }
        if (Consultation.ETAT_EN_ATTENTE_DG.equals(c.getEtat()) && motifs.isEmpty()) {
            motifs.add("Consultation escaladée au DG");
        }
        return new Niveau(motifs.isEmpty() ? NIVEAU_RESP_APPRO : NIVEAU_DG, motifs);
    }

    private Selection selectionRecommandee(Consultation c, Contexte ctx) {
        if (ctx.proformas.isEmpty()) {
            return new Selection(Map.of(), BigDecimal.ZERO.setScale(2));
        }
        if (Consultation.MODE_ALLOTISSEMENT.equals(c.getMode())) {
            Map<Integer, ProformaLigne> best = meilleuresLignes(ctx);
            return construireSelection(ctx, best.values());
        }
        return construireSelection(ctx, lignesDe(ctx, ctx.recommandee.getId()));
    }

    private Selection selection(Consultation c, Contexte ctx, String choix, ArbitrageRequest req) {
        if (ctx.proformas.isEmpty()) {
            throw new IllegalStateException("Aucune pro-forma à retenir.");
        }
        if (Consultation.MODE_ALLOTISSEMENT.equals(c.getMode())) {
            Map<Integer, ProformaLigne> best = meilleuresLignes(ctx);
            if (best.size() != ctx.consultationLignes.size()) {
                throw new IllegalStateException("Au moins une ligne de consultation n'a reçu aucune offre : renvoyez la consultation.");
            }
            if (DecisionArbitrage.CHOIX_RECOMMANDE.equals(choix)) {
                return construireSelection(ctx, best.values());
            }
            if (req.lignesRetenues() == null || req.lignesRetenues().isEmpty()) {
                throw new IllegalArgumentException("En allotissement, le choix AUTRE exige la liste des lignes de pro-forma retenues.");
            }
            Map<Integer, ProformaLigne> parId = ctx.lignes.stream().collect(Collectors.toMap(ProformaLigne::getId, Function.identity()));
            Map<Integer, ProformaLigne> parCl = new HashMap<>();
            for (Integer idPl : req.lignesRetenues()) {
                ProformaLigne pl = parId.get(idPl);
                if (pl == null) {
                    throw new IllegalArgumentException("Ligne de pro-forma #" + idPl + " étrangère à la consultation.");
                }
                if (parCl.put(pl.getIdConsultationLigne(), pl) != null) {
                    throw new IllegalArgumentException("Une seule offre peut être retenue par ligne de consultation.");
                }
            }
            if (parCl.size() != ctx.consultationLignes.size()) {
                throw new IllegalArgumentException("Chaque ligne de consultation doit avoir exactement une offre retenue ("
                        + ctx.consultationLignes.size() + " attendue(s)).");
            }
            boolean identique = parCl.entrySet().stream()
                    .allMatch(e -> Objects.equals(best.get(e.getKey()).getId(), e.getValue().getId()));
            if (identique) {
                throw new IllegalArgumentException("La sélection correspond à la recommandation : choisissez RECOMMANDE.");
            }
            return construireSelection(ctx, parCl.values());
        }
        // Mode GLOBAL
        if (DecisionArbitrage.CHOIX_RECOMMANDE.equals(choix)) {
            if (req.idProforma() != null && !Objects.equals(req.idProforma(), ctx.recommandee.getId())) {
                throw new IllegalArgumentException("La pro-forma indiquée n'est pas l'offre recommandée : choisissez AUTRE.");
            }
            return construireSelection(ctx, lignesDe(ctx, ctx.recommandee.getId()));
        }
        if (req.idProforma() == null || !ctx.proformaParId.containsKey(req.idProforma())) {
            throw new IllegalArgumentException("Pro-forma retenue invalide pour le choix AUTRE.");
        }
        if (Objects.equals(req.idProforma(), ctx.recommandee.getId())) {
            throw new IllegalArgumentException("La pro-forma indiquée est l'offre recommandée : choisissez RECOMMANDE.");
        }
        return construireSelection(ctx, lignesDe(ctx, req.idProforma()));
    }

    private static List<ProformaLigne> lignesDe(Contexte ctx, Integer idProforma) {
        return ctx.lignes.stream().filter(pl -> Objects.equals(pl.getIdProforma(), idProforma)).toList();
    }

    private static Map<Integer, ProformaLigne> meilleuresLignes(Contexte ctx) {
        Map<Integer, ProformaLigne> best = new LinkedHashMap<>();
        ctx.lignes.stream()
                .collect(Collectors.groupingBy(ProformaLigne::getIdConsultationLigne))
                .forEach((idCl, groupe) -> best.put(idCl, groupe.stream().min(ORDRE_LIGNE).orElseThrow()));
        return best;
    }

    /** Montant HT d'une sélection : lignes retenues + frais annexes au prorata (même règle que C3). */
    private static Selection construireSelection(Contexte ctx, Collection<ProformaLigne> retenues) {
        Map<Integer, List<ProformaLigne>> parProf = retenues.stream()
                .collect(Collectors.groupingBy(ProformaLigne::getIdProforma, LinkedHashMap::new, Collectors.toList()));
        BigDecimal total = BigDecimal.ZERO;
        for (Map.Entry<Integer, List<ProformaLigne>> e : parProf.entrySet()) {
            Proforma p = ctx.proformaParId.get(e.getKey());
            List<ProformaLigne> toutes = lignesDe(ctx, p.getId());
            BigDecimal htRetenu = e.getValue().stream().map(ProformaLigne::getMontantHt).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal htTotal = toutes.stream().map(ProformaLigne::getMontantHt).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal frais = p.getFraisAnnexes() == null ? BigDecimal.ZERO : p.getFraisAnnexes();
            if (e.getValue().size() != toutes.size() && frais.signum() != 0) {
                frais = htTotal.signum() == 0 ? BigDecimal.ZERO : frais.multiply(htRetenu).divide(htTotal, 2, RoundingMode.HALF_UP);
            }
            total = total.add(htRetenu).add(frais);
        }
        return new Selection(parProf, total.setScale(2, RoundingMode.HALF_UP));
    }

    private AutoriteDg autoriteDg(SessionUser su) {
        if (Acces.aRole(su, Acces.DG)) {
            return new AutoriteDg(true, null);
        }
        int posteDg = politiqueService.getEntier("poste_dg", 0);
        if (posteDg <= 0) return new AutoriteDg(false, null);
        AutoriteApproService.ResolutionPosteDto res = autorite.verifierTitulaireOuDelegue(posteDg, su.getId(), MODULE_APPRO);
        return new AutoriteDg(res.autorise(), res.mentionDelegation());
    }

    /**
     * Avis budgétaire réservé au DAF (RG-DRT-A03) : titulaire ou délégué du poste {@code poste_daf}.
     * Ni le rôle Finance seul (agents comptables) ni les managers de la Direction financière ne suffisent.
     * Retourne la mention de délégation éventuelle.
     */
    private String exigerAutoriteFinance(SessionUser su) {
        if (su == null) throw new AccesRefuseException("Vous devez être connecté");
        for (Integer idPoste : postesAvisFinance()) {
            AutoriteApproService.ResolutionPosteDto res = autorite.verifierTitulaireOuDelegue(idPoste, su.getId(), MODULE_APPRO);
            if (res.autorise()) return res.mentionDelegation();
        }
        throw new AccesRefuseException("Avis budgétaire réservé au DAF (ou à son délégué).");
    }

    /** Le seul poste habilité à l'avis budgétaire : {@code poste_daf}. */
    private List<Integer> postesAvisFinance() {
        int posteDaf = politiqueService.getEntier("poste_daf", 0);
        return posteDaf > 0 ? List.of(posteDaf) : List.of();
    }

    private boolean aAutoriteFinance(SessionUser su) {
        return su != null && estAutoriteAvisFinance(su.getId());
    }

    /** Vrai si l'utilisateur peut émettre l'avis budgétaire (DAF titulaire ou délégué). */
    @Transactional(readOnly = true)
    public boolean estAutoriteAvisFinance(Integer idUser) {
        if (idUser == null) return false;
        for (Integer idPoste : postesAvisFinance()) {
            if (autorite.verifierTitulaireOuDelegue(idPoste, idUser, MODULE_APPRO).autorise()) return true;
        }
        return false;
    }

    private WorkflowDto workflow(Consultation c, Contexte ctx, SessionUser su) {
        int min = minProformas();
        int nb = ctx.proformas.size();
        boolean derogRequise = nb < min;
        boolean conditionOk = !derogRequise || Boolean.TRUE.equals(c.getDerogation());
        Selection reco = selectionRecommandee(c, ctx);
        Niveau niveau = niveau(c, reco.montantHt(), ctx.avisCourant);
        Integer idUser = su == null ? null : su.getId();
        boolean autoActe = idUser != null && estAutoActe(c, ctx, idUser);
        boolean autoDemande = idUser != null && ctx.demandeurs.contains(idUser);

        String etat = c.getEtat();
        boolean ouverteOuComparee = Consultation.ETAT_OUVERTE.equals(etat) || Consultation.ETAT_COMPAREE.equals(etat);
        boolean acheteur = su != null && Acces.aRole(su, Acces.ACHETEUR, Acces.RESPONSABLE_APPRO);
        boolean avisPresent = ctx.avisCourant != null;
        boolean enAttenteArbitrage = avisPresent
                && (Consultation.ETAT_EN_ATTENTE_FINANCE.equals(etat) || Consultation.ETAT_EN_ATTENTE_DG.equals(etat));
        boolean estDg = su != null && autoriteDg(su).autorise();
        boolean peutArbitrer = enAttenteArbitrage && (estDg
                || (Consultation.ETAT_EN_ATTENTE_FINANCE.equals(etat) && NIVEAU_RESP_APPRO.equals(niveau.code())
                    && Acces.aRole(su, Acces.RESPONSABLE_APPRO) && !autoActe));

        ActionsDto actions = new ActionsDto(
                acheteur && ouverteOuComparee,
                acheteur && ouverteOuComparee && nb > 0,
                acheteur && Consultation.ETAT_COMPAREE.equals(etat) && conditionOk,
                su != null && Consultation.ETAT_EN_ATTENTE_FINANCE.equals(etat) && !avisPresent && aAutoriteFinance(su),
                peutArbitrer,
                su != null && Consultation.ETAT_EN_ATTENTE_FINANCE.equals(etat) && avisPresent
                        && NIVEAU_RESP_APPRO.equals(niveau.code())
                        && Acces.aRole(su, Acces.ACHETEUR, Acces.RESPONSABLE_APPRO, Acces.FINANCE, Acces.DG)
        );

        return new WorkflowDto(nb, min, derogRequise, conditionOk,
                ctx.recommandee == null ? null : ctx.recommandee.getId(),
                reco.montantHt(), seuil(), niveau.code(), niveau.motifs(), ctx.avisCourant,
                autoActe, autoDemande, actions, apercuBudget(c, reco.montantHt(), ctx.avisCourant != null));
    }

    private static final String NATURE_APPRO = "APPROVISIONNEMENT";
    private static final String NATURE_INVEST = "INVESTISSEMENT";

    /** Nombre de lignes de la consultation et, parmi elles, d'immobilisations. */
    private int[] compterLignes(Consultation c) {
        return jdbc.query("""
                SELECT COUNT(*), COUNT(*) FILTER (WHERE a.categorie = 'IMMOBILISATION')
                FROM consultation_ligne cl JOIN article a ON a.id = cl.id_article
                WHERE cl.id_consultation = ?""",
                rs -> rs.next() ? new int[]{rs.getInt(1), rs.getInt(2)} : new int[]{0, 0}, c.getId());
    }

    private boolean budgetInvestissementValide(BudgetApproPort bp, Consultation c) {
        BudgetApproPort.SituationBudgetDto invest = bp.situationAppro(c.getIdUniteImputation(), c.getExercice(), NATURE_INVEST);
        return invest != null && invest.budgetExistant() && NATURE_INVEST.equals(invest.natureRetenue());
    }

    /**
     * RG-ENG-02 appliquée aux budgets en place maintenant : INVESTISSEMENT si toutes les lignes sont des
     * immobilisations et qu'un budget INVESTISSEMENT validé existe sur l'unité/exercice, sinon APPROVISIONNEMENT.
     */
    private String natureAttendue(Consultation c, BudgetApproPort bp, int[] lignes) {
        return lignes[0] > 0 && lignes[1] == lignes[0] && budgetInvestissementValide(bp, c) ? NATURE_INVEST : NATURE_APPRO;
    }

    /**
     * Tant qu'aucun avis Finance n'est émis, l'imputation suit les budgets validés (un budget INVESTISSEMENT validé
     * après la création de la consultation est donc pris en compte). Appelée à la transmission et à l'avis ;
     * ensuite la nature est figée : l'avis et le BC portent sur cette enveloppe.
     */
    private void actualiserNatureBudget(Consultation c, Integer idUser) {
        BudgetApproPort bp = budgetPortProvider.getIfAvailable();
        if (bp == null) return;
        String actuelle = c.getNatureBudget() == null ? NATURE_APPRO : c.getNatureBudget();
        String attendue = natureAttendue(c, bp, compterLignes(c));
        if (actuelle.equals(attendue)) return;
        c.setNatureBudget(attendue);
        consultationRepo.save(c);
        histoEtatService.tracer(TYPE_ENTITE, c.getId(), c.getEtat(), c.getEtat(), idUser, null,
                "Imputation budgétaire " + actuelle + " → " + attendue + " (RG-ENG-02, budgets validés à date)");
    }

    /** Aperçu budgétaire (null si le contrat C1 est indisponible). Avant l'avis : imputation recalculée à date. */
    private ApercuBudgetDto apercuBudget(Consultation c, BigDecimal montantHt, boolean avisEmis) {
        BudgetApproPort budgetPort = budgetPortProvider.getIfAvailable();
        if (budgetPort == null) return null;
        int[] lignes = compterLignes(c);
        String enregistree = c.getNatureBudget() == null ? NATURE_APPRO : c.getNatureBudget();
        String nature = avisEmis ? enregistree : natureAttendue(c, budgetPort, lignes);
        BudgetApproPort.SituationBudgetDto sit = budgetPort.situationAppro(c.getIdUniteImputation(), c.getExercice(), nature);
        String[] unite = jdbc.query("SELECT code, libelle FROM unite_orga WHERE id = ?",
                rs -> rs.next() ? new String[]{rs.getString(1), rs.getString(2)} : new String[]{"#" + c.getIdUniteImputation(), ""},
                c.getIdUniteImputation());

        BigDecimal montant = montantHt == null ? null : montantHt.setScale(2, RoundingMode.HALF_UP);
        BigDecimal dispo = sit.disponible() == null ? null : sit.disponible().setScale(2, RoundingMode.HALF_UP);
        BigDecimal dispoApres = dispo == null || montant == null ? null : dispo.subtract(montant).setScale(2, RoundingMode.HALF_UP);
        String perimetre = unite[0] + " " + c.getExercice();

        List<String> alertes = new ArrayList<>();
        if (!Objects.equals(nature, sit.natureRetenue())) {
            alertes.add("Aucun budget " + nature + " validé pour " + perimetre + " : la situation affichée est celle du budget "
                    + sit.natureRetenue() + " (repli prévu par RG-ENG-02).");
        }
        if (!avisEmis && !nature.equals(enregistree)) {
            alertes.add("Imputation mise à jour selon les budgets validés : " + enregistree + " → " + nature
                    + ". Elle sera enregistrée à l'émission de l'avis.");
        }
        if (NATURE_APPRO.equals(nature) && lignes[1] > 0) {
            if (lignes[1] < lignes[0]) {
                alertes.add(lignes[1] + " ligne(s) sur " + lignes[0] + " sont des immobilisations : une consultation mixte reste sur "
                        + "le budget APPROVISIONNEMENT. Pour imputer ces immobilisations sur INVESTISSEMENT, consultez-les à part.");
            } else if (avisEmis && budgetInvestissementValide(budgetPort, c)) {
                alertes.add("Cette consultation ne porte que sur des immobilisations : un budget INVESTISSEMENT a été validé pour "
                        + perimetre + " après l'avis Finance, l'imputation reste celle de l'avis (APPROVISIONNEMENT).");
            } else {
                alertes.add("Cette consultation ne porte que sur des immobilisations mais elle est imputée sur le budget "
                        + "APPROVISIONNEMENT : aucun budget INVESTISSEMENT validé pour " + perimetre + " (repli RG-ENG-02).");
            }
        }
        if (!sit.budgetExistant()) {
            alertes.add("Aucun budget validé pour " + perimetre + " : un avis favorable est impossible.");
        } else if (dispoApres != null && dispoApres.signum() < 0) {
            alertes.add("Le disponible ne couvre pas l'offre recommandée (manque " + dispoApres.negate().toPlainString()
                    + " Ar) : seuls les avis « sous réserve » ou « défavorable » sont possibles.");
        }
        return new ApercuBudgetDto(c.getIdUniteImputation(), unite[0], unite[1], c.getExercice(), nature, sit.natureRetenue(),
                sit.budgetExistant(), sit.budgetValide(), sit.engage(), dispo, montant, dispoApres,
                lignes[0], lignes[1], alertes);
    }

    private String snapshot(Contexte ctx) {
        List<Map<String, Object>> rows = new ArrayList<>();
        List<Proforma> tries = new ArrayList<>(ctx.proformas);
        tries.sort(ORDRE_CLASSEMENT);
        int rang = 1;
        for (Proforma p : tries) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("rang", rang++);
            m.put("idProforma", p.getId());
            m.put("idTiers", p.getIdTiers());
            m.put("montantTotalHt", p.getMontantTotalHt());
            m.put("delaiLivraison", p.getDelaiLivraison());
            m.put("delaiPaiement", p.getDelaiPaiement());
            m.put("noteQualite", p.getNoteQualite());
            m.put("scoreGlobal", p.getScoreGlobal());
            rows.add(m);
        }
        return objectMapper.writeValueAsString(rows);
    }

    private void notifierDg(Consultation c, String message) {
        int posteDg = politiqueService.getEntier("poste_dg", 0);
        int nb = posteDg > 0
                ? notificationService.notifierPoste(posteDg, MODULE_APPRO, MODULE_APPRO, "ARBITRAGE_DG_DEMANDE", message, lien(c))
                : 0;
        if (nb == 0) {
            notificationService.notifierRoleModule(Acces.DG, MODULE_APPRO, "ARBITRAGE_DG_DEMANDE", message, lien(c));
        }
    }

    private static List<String> partieBilan(String bilan, String prefixe) {
        if (bilan == null) return List.of();
        for (String partie : bilan.split(" \\| ")) {
            if (partie.startsWith(prefixe)) {
                String contenu = partie.substring(prefixe.length()).trim();
                if (contenu.startsWith("Aucun")) return List.of();
                return Arrays.stream(contenu.split(" ; ")).map(String::trim).filter(s -> !s.isEmpty()).toList();
            }
        }
        return List.of();
    }

    private int minProformas() {
        return politiqueService.getEntier("min_proformas", 3);
    }

    private BigDecimal seuil() {
        return politiqueService.getDecimal("seuil_arbitrage_dg_ar", SEUIL_DEFAUT);
    }

    private static String lien(Consultation c) {
        return "/appro/consultations/" + c.getId() + "/comparateur";
    }

    private Consultation trouver(Integer id) {
        return consultationRepo.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Consultation introuvable : " + id));
    }
}
