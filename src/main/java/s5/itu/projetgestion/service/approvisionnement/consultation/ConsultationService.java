package s5.itu.projetgestion.service.approvisionnement.consultation;

import s5.itu.projetgestion.err.AccesRefuseException;
import jakarta.persistence.criteria.Predicate;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import s5.itu.projetgestion.model.approvisionnement.consultation.*;
import s5.itu.projetgestion.model.auth.User;
import s5.itu.projetgestion.model.commun.Document;
import s5.itu.projetgestion.model.commun.TypeDocument;
import s5.itu.projetgestion.model.organisation.UniteOrga;
import s5.itu.projetgestion.repository.approvisionnement.consultation.*;
import s5.itu.projetgestion.repository.auth.UserRepository;
import s5.itu.projetgestion.repository.commun.DocumentRepository;
import s5.itu.projetgestion.repository.commun.TypeDocumentRepository;
import s5.itu.projetgestion.repository.organisation.UniteOrgaRepository;
import s5.itu.projetgestion.service.approvisionnement.port.*;
import s5.itu.projetgestion.service.commun.FileStorageService;

@Service
@Transactional
public class ConsultationService {

    private static final String TYPE_ENTITE = "CONSULTATION";
    private static final String TYPE_DOC_PROFORMA = "PROFORMA_FOURNISSEUR";
    private static final BigDecimal CENT = new BigDecimal("100");
    private static final BigDecimal TVA_DEFAUT = new BigDecimal("20.00");
    private static final BigDecimal NOTE_QUALITE_DEFAUT = new BigDecimal("12.00");

    private final ConsultationRepository consultationRepo;
    private final ConsultationLigneRepository ligneRepo;
    private final ProformaRepository proformaRepo;
    private final ProformaLigneRepository proformaLigneRepo;
    private final AvisFinanceRepository avisFinanceRepo;
    private final DecisionArbitrageRepository decisionRepo;
    private final ComparateurService comparateurService;
    private final CompteurReferenceService compteurService;
    private final HistoEtatService histoEtatService;
    private final PolitiqueApproService politiqueService;
    private final ObjectProvider<DemandeAchatPort> demandeAchatPortProvider;
    private final ObjectProvider<ReferentielLookupPort> referentielPortProvider;
    private final FileStorageService fileStorageService;
    private final TypeDocumentRepository typeDocumentRepo;
    private final DocumentRepository documentRepo;
    private final UniteOrgaRepository uniteRepo;
    private final UserRepository userRepo;

    public ConsultationService(
            ConsultationRepository consultationRepo,
            ConsultationLigneRepository ligneRepo,
            ProformaRepository proformaRepo,
            ProformaLigneRepository proformaLigneRepo,
            AvisFinanceRepository avisFinanceRepo,
            DecisionArbitrageRepository decisionRepo,
            ComparateurService comparateurService,
            CompteurReferenceService compteurService,
            HistoEtatService histoEtatService,
            PolitiqueApproService politiqueService,
            ObjectProvider<DemandeAchatPort> demandeAchatPortProvider,
            ObjectProvider<ReferentielLookupPort> referentielPortProvider,
            FileStorageService fileStorageService,
            TypeDocumentRepository typeDocumentRepo,
            DocumentRepository documentRepo,
            UniteOrgaRepository uniteRepo,
            UserRepository userRepo) {
        this.consultationRepo = consultationRepo;
        this.ligneRepo = ligneRepo;
        this.proformaRepo = proformaRepo;
        this.proformaLigneRepo = proformaLigneRepo;
        this.avisFinanceRepo = avisFinanceRepo;
        this.decisionRepo = decisionRepo;
        this.comparateurService = comparateurService;
        this.compteurService = compteurService;
        this.histoEtatService = histoEtatService;
        this.politiqueService = politiqueService;
        this.demandeAchatPortProvider = demandeAchatPortProvider;
        this.referentielPortProvider = referentielPortProvider;
        this.fileStorageService = fileStorageService;
        this.typeDocumentRepo = typeDocumentRepo;
        this.documentRepo = documentRepo;
        this.uniteRepo = uniteRepo;
        this.userRepo = userRepo;
    }

    // --- DTOs & Requests ---

    public record PageDto<T>(List<T> content, int page, int size, long totalElements, int totalPages) {}

    public record LigneEligibleDto(
            Integer idDaLigne,
            Integer idDa,
            String refDa,
            Integer idUniteImputation,
            String uniteImputation,
            Integer exercice,
            String natureBudget,
            Integer idArticle,
            String articleSku,
            String articleLibelle,
            Integer idUnite,
            String uniteLibelle,
            BigDecimal qteAAcheter,
            String etatLigne
    ) {}

    public record LigneConsultationRequest(Integer idDaLigne, Integer idUnite) {}

    public record CreerConsultationRequest(
            String objet,
            String mode,
            String profil,
            BigDecimal wPrix,
            BigDecimal wDelai,
            BigDecimal wPaiement,
            BigDecimal wQualite,
            List<Integer> idDaLignes,
            List<LigneConsultationRequest> lignes,
            Boolean exigerArbitrageDg
    ) {
        public CreerConsultationRequest(
                String objet,
                String mode,
                String profil,
                BigDecimal wPrix,
                BigDecimal wDelai,
                BigDecimal wPaiement,
                BigDecimal wQualite,
                List<Integer> idDaLignes,
                List<LigneConsultationRequest> lignes) {
            this(objet, mode, profil, wPrix, wDelai, wPaiement, wQualite, idDaLignes, lignes, null);
        }
    }

    public record ArbitrageDgRequest(Boolean exiger, String motif) {}

    public record ProformaLigneRequest(
            Integer idConsultationLigne,
            BigDecimal prixUnitaireHt,
            BigDecimal tauxTva
    ) {}

    public record ProformaRequest(
            Integer idTiers,
            String refDevis,
            LocalDate dateDevis,
            LocalDate dateValidite,
            Integer delaiLivraison,
            Integer delaiPaiement,
            BigDecimal fraisAnnexes,
            BigDecimal noteQualite,
            String motifNoteQualite,
            List<ProformaLigneRequest> lignes
    ) {}

    public record ComparerRequest(
            String profil,
            BigDecimal wPrix,
            BigDecimal wDelai,
            BigDecimal wPaiement,
            BigDecimal wQualite
    ) {}

    public record ConsultationListeDto(
            Integer id,
            String reference,
            String objet,
            Integer idUniteImputation,
            String uniteImputation,
            Integer exercice,
            String natureBudget,
            Integer idAcheteur,
            String acheteur,
            String mode,
            String etat,
            Boolean exigerArbitrageDg,
            long nbLignes,
            long nbProformas,
            LocalDateTime dateCreation
    ) {}

    public record ConsultationLigneDto(
            Integer id,
            Integer idDaLigne,
            Integer idArticle,
            String articleSku,
            String articleLibelle,
            Integer idUnite,
            String uniteLibelle,
            BigDecimal quantite,
            BigDecimal tauxTvaDefaut
    ) {}

    public record ProformaLigneDto(
            Integer id,
            Integer idConsultationLigne,
            Integer idArticle,
            String articleLibelle,
            BigDecimal quantite,
            BigDecimal prixUnitaireHt,
            BigDecimal tauxTva,
            BigDecimal montantHt,
            BigDecimal montantTva,
            BigDecimal scoreLigne,
            Boolean retenue
    ) {}

    public record ProformaDto(
            Integer id,
            Integer idConsultation,
            Integer idTiers,
            String fournisseurCode,
            String fournisseur,
            String refDevis,
            LocalDate dateDevis,
            LocalDate dateValidite,
            Integer delaiLivraison,
            Integer delaiPaiement,
            BigDecimal fraisAnnexes,
            BigDecimal noteQualite,
            String motifNoteQualite,
            BigDecimal montantTotalHt,
            BigDecimal montantTotalTva,
            BigDecimal montantTotalTtc,
            BigDecimal scoreGlobal,
            String avantagesInconvenients,
            Integer idDocument,
            String documentUrl,
            String documentNom,
            List<ProformaLigneDto> lignes
    ) {}

    public record ConsultationDetailDto(
            Integer id,
            String reference,
            String objet,
            Integer idUniteImputation,
            String uniteImputation,
            Integer exercice,
            String natureBudget,
            Integer idAcheteur,
            String acheteur,
            String mode,
            BigDecimal wPrix,
            BigDecimal wDelai,
            BigDecimal wPaiement,
            BigDecimal wQualite,
            Boolean derogation,
            String motifDerogation,
            String justificationDerogation,
            Boolean exigerArbitrageDg,
            BigDecimal seuilArbitrageDgAr,
            String etat,
            int minProformasRequis,
            LocalDateTime dateCreation,
            Integer version,
            List<ConsultationLigneDto> lignes,
            List<ProformaDto> proformas,
            List<AvisFinance> avisFinances,
            List<DecisionArbitrage> decisions,
            List<HistoEtatService.HistoEtatDto> historique,
            ArbitrageConsultationService.WorkflowDto workflow
    ) {
        /** Copie enrichie du workflow P3 (niveau d'arbitrage, avis courant, actions possibles pour l'utilisateur). */
        public ConsultationDetailDto avecWorkflow(ArbitrageConsultationService.WorkflowDto w) {
            return new ConsultationDetailDto(id, reference, objet, idUniteImputation, uniteImputation, exercice, natureBudget,
                    idAcheteur, acheteur, mode, wPrix, wDelai, wPaiement, wQualite, derogation, motifDerogation,
                    justificationDerogation, exigerArbitrageDg, seuilArbitrageDgAr, etat, minProformasRequis, dateCreation,
                    version, lignes, proformas, avisFinances, decisions, historique, w);
        }
    }

    public record ComparaisonResponseDto(
            Integer idConsultation,
            String reference,
            String etat,
            ComparateurService.Poids poids,
            int minProformasRequis,
            boolean alerteNombreProformas,
            List<ComparateurService.ResultatOffre> classement
    ) {}

    // --- Méthodes métier ---

    @Transactional(readOnly = true)
    public List<LigneEligibleDto> lignesEligibles(Integer idUniteImputation, Integer exercice, String natureBudget) {
        DemandeAchatPort daPort = exigerDemandeAchatPort();
        ReferentielLookupPort refPort = referentielPortProvider.getIfAvailable();
        List<DemandeAchatPort.LigneDaAAcheterDto> lignes = daPort.lignesAAcheter(idUniteImputation, exercice, natureBudget);
        Map<Integer, String> unitesCache = new HashMap<>();
        return lignes.stream().map(l -> {
            String uniteImp = unitesCache.computeIfAbsent(l.idUniteImputation(), this::libelleUniteOrga);
            String sku = null;
            String artLib = "Article #" + l.idArticle();
            String uniteLib = "Unité #" + l.idUnite();
            if (refPort != null) {
                try {
                    var art = refPort.lireArticle(l.idArticle());
                    sku = art.sku();
                    artLib = art.libelle();
                } catch (Exception ignored) { }
                try {
                    uniteLib = refPort.libelleUnite(l.idUnite());
                } catch (Exception ignored) { }
            }
            return new LigneEligibleDto(
                    l.idDaLigne(), l.idDa(), l.refDa(),
                    l.idUniteImputation(), uniteImp, l.exercice(), l.natureBudget(),
                    l.idArticle(), sku, artLib, l.idUnite(), uniteLib,
                    l.qteAAcheter(), l.etatLigne()
            );
        }).toList();
    }

    @Transactional(readOnly = true)
    public PageDto<ConsultationListeDto> lister(String etat, Integer idUnite, Integer exercice, String q, int page, int size) {
        int safePage = Math.max(0, page);
        int safeSize = Math.min(Math.max(1, size), 100);
        Specification<Consultation> spec = (root, query, cb) -> {
            List<Predicate> preds = new ArrayList<>();
            if (etat != null && !etat.isBlank()) {
                preds.add(cb.equal(root.get("etat"), etat.trim().toUpperCase(Locale.ROOT)));
            }
            if (idUnite != null) {
                preds.add(cb.equal(root.get("idUniteImputation"), idUnite));
            }
            if (exercice != null) {
                preds.add(cb.equal(root.get("exercice"), exercice));
            }
            if (q != null && !q.isBlank()) {
                String pattern = "%" + q.trim().toLowerCase(Locale.ROOT) + "%";
                preds.add(cb.or(
                        cb.like(cb.lower(root.get("reference")), pattern),
                        cb.like(cb.lower(root.get("objet")), pattern)
                ));
            }
            return cb.and(preds.toArray(new Predicate[0]));
        };

        Page<Consultation> res = consultationRepo.findAll(
                spec, PageRequest.of(safePage, safeSize, Sort.by(Sort.Direction.DESC, "dateCreation", "id")));

        List<ConsultationListeDto> items = res.getContent().stream().map(c -> new ConsultationListeDto(
                c.getId(),
                c.getReference(),
                c.getObjet(),
                c.getIdUniteImputation(),
                libelleUniteOrga(c.getIdUniteImputation()),
                c.getExercice(),
                c.getNatureBudget(),
                c.getIdAcheteur(),
                nomUtilisateur(c.getIdAcheteur()),
                c.getMode(),
                c.getEtat(),
                c.getExigerArbitrageDg(),
                ligneRepo.countByIdConsultation(c.getId()),
                proformaRepo.countByIdConsultation(c.getId()),
                c.getDateCreation()
        )).toList();

        return new PageDto<>(items, res.getNumber(), res.getSize(), res.getTotalElements(), res.getTotalPages());
    }

    @Transactional(readOnly = true)
    public ConsultationDetailDto detail(Integer id) {
        Consultation c = trouverConsultation(id);
        return toDetailDto(c);
    }

    public ConsultationDetailDto creerConsultation(CreerConsultationRequest req, Integer idAcheteur) {
        if (req == null) {
            throw new IllegalArgumentException("La requête de création de consultation est obligatoire.");
        }
        if (req.objet() == null || req.objet().isBlank()) {
            throw new IllegalArgumentException("L'objet de la consultation est obligatoire.");
        }
        List<LigneConsultationRequest> selections = normaliserSelections(req);
        if (selections.isEmpty()) {
            throw new IllegalArgumentException("Au moins une ligne de demande d'achat à acheter est obligatoire.");
        }

        String mode = (req.mode() == null || req.mode().isBlank())
                ? Consultation.MODE_GLOBAL : req.mode().trim().toUpperCase(Locale.ROOT);
        if (!Consultation.MODE_GLOBAL.equals(mode) && !Consultation.MODE_ALLOTISSEMENT.equals(mode)) {
            throw new IllegalArgumentException("Mode de consultation invalide : " + mode);
        }

        ComparateurService.Poids poids = resoudrePoids(req.profil(), req.wPrix(), req.wDelai(), req.wPaiement(), req.wQualite());

        DemandeAchatPort daPort = exigerDemandeAchatPort();
        ReferentielLookupPort refPort = referentielPortProvider.getIfAvailable();

        Set<Integer> vus = new LinkedHashSet<>();
        Integer uniteRef = null;
        Integer exerciceRef = null;
        String natureRef = null;
        List<LignePreparee> preparees = new ArrayList<>();

        for (LigneConsultationRequest sel : selections) {
            if (sel.idDaLigne() == null) {
                throw new IllegalArgumentException("Identifiant de ligne DA manquant.");
            }
            if (!vus.add(sel.idDaLigne())) {
                throw new IllegalArgumentException("Ligne DA dupliquée dans la consultation : " + sel.idDaLigne());
            }
            DemandeAchatPort.LigneDaAAcheterDto daLigne = daPort.lireLigne(sel.idDaLigne());
            if (daLigne == null) {
                throw new IllegalArgumentException("Ligne DA introuvable : " + sel.idDaLigne());
            }
            if (!"A_ACHETER".equals(daLigne.etatLigne())) {
                throw new IllegalArgumentException(
                        "La ligne DA #" + sel.idDaLigne() + " n'est pas éligible (état actuel : " + daLigne.etatLigne() + ").");
            }
            if (daLigne.qteAAcheter() == null || daLigne.qteAAcheter().signum() <= 0) {
                throw new IllegalArgumentException("La quantité à acheter de la ligne DA #" + sel.idDaLigne() + " doit être positive.");
            }

            // RG-ENG-02 : homogénéité stricte (unité d'imputation, exercice, nature budgétaire)
            if (uniteRef == null) {
                uniteRef = daLigne.idUniteImputation();
                exerciceRef = daLigne.exercice();
                natureRef = daLigne.natureBudget();
            } else {
                if (!Objects.equals(uniteRef, daLigne.idUniteImputation())) {
                    throw new IllegalArgumentException(
                            "RG-ENG-02 : impossible de regrouper des lignes DA appartenant à des unités d'imputation différentes.");
                }
                if (!Objects.equals(exerciceRef, daLigne.exercice())) {
                    throw new IllegalArgumentException(
                            "RG-ENG-02 : impossible de regrouper des lignes DA appartenant à des exercices différents.");
                }
                if (!Objects.equals(natureRef, daLigne.natureBudget())) {
                    throw new IllegalArgumentException(
                            "RG-ENG-02 : impossible de regrouper des lignes DA de natures budgétaires différentes.");
                }
            }

            Integer idUniteCible = sel.idUnite() != null ? sel.idUnite() : daLigne.idUnite();
            BigDecimal qteConsultee = calculerQuantiteConsultee(daLigne, idUniteCible, refPort);
            preparees.add(new LignePreparee(daLigne, idUniteCible, qteConsultee));
        }

        if (uniteRef == null || exerciceRef == null || natureRef == null) {
            throw new IllegalArgumentException("Impossible de déterminer le périmètre budgétaire de la consultation.");
        }

        boolean exigeDg = Boolean.TRUE.equals(req.exigerArbitrageDg()) || objetExigeArbitrageDg(preparees, refPort);

        Consultation c = new Consultation();
        c.setReference(compteurService.suivant("CF"));
        c.setObjet(req.objet().trim());
        c.setIdUniteImputation(uniteRef);
        c.setExercice(exerciceRef);
        c.setNatureBudget(natureRef);
        c.setIdAcheteur(idAcheteur);
        c.setMode(mode);
        c.setWPrix(poids.prix());
        c.setWDelai(poids.delai());
        c.setWPaiement(poids.paiement());
        c.setWQualite(poids.qualite());
        c.setExigerArbitrageDg(exigeDg);
        c.setEtat(Consultation.ETAT_OUVERTE);
        c.setDateCreation(LocalDateTime.now());
        c = consultationRepo.save(c);

        for (LignePreparee lp : preparees) {
            ConsultationLigne cl = new ConsultationLigne();
            cl.setIdConsultation(c.getId());
            cl.setIdDaLigne(lp.daLigne().idDaLigne());
            cl.setIdArticle(lp.daLigne().idArticle());
            cl.setIdUnite(lp.idUnite());
            cl.setQuantite(lp.quantite());
            ligneRepo.save(cl);

            daPort.changerEtatLigne(lp.daLigne().idDaLigne(), "EN_CONSULTATION", idAcheteur,
                    "Intégrée à la consultation " + c.getReference());
        }

        histoEtatService.tracer(TYPE_ENTITE, c.getId(), null, Consultation.ETAT_OUVERTE,
                idAcheteur, null, "Création de la consultation (" + preparees.size() + " ligne(s))");

        return toDetailDto(c);
    }

    public ProformaDto ajouterProforma(Integer idConsultation, ProformaRequest req, MultipartFile fichier, Integer idUser) {
        Consultation c = trouverConsultation(idConsultation);
        verifierConsultationModifiable(c);
        if (req == null || req.idTiers() == null) {
            throw new IllegalArgumentException("Le fournisseur est obligatoire.");
        }
        if (proformaRepo.existsByIdConsultationAndIdTiers(idConsultation, req.idTiers())) {
            throw new IllegalArgumentException("Ce fournisseur a déjà déposé une pro-forma pour cette consultation.");
        }
        Proforma p = new Proforma();
        p.setIdConsultation(idConsultation);
        return enregistrerProforma(c, p, req, fichier, idUser);
    }

    public ProformaDto modifierProforma(Integer idConsultation, Integer idProforma, ProformaRequest req,
                                        MultipartFile fichier, Integer idUser) {
        Consultation c = trouverConsultation(idConsultation);
        verifierConsultationModifiable(c);
        Proforma p = proformaRepo.findById(idProforma)
                .filter(x -> x.getIdConsultation().equals(idConsultation))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Pro-forma introuvable : " + idProforma));
        if (req == null || req.idTiers() == null) {
            throw new IllegalArgumentException("Le fournisseur est obligatoire.");
        }
        if (!p.getIdTiers().equals(req.idTiers())
                && proformaRepo.existsByIdConsultationAndIdTiers(idConsultation, req.idTiers())) {
            throw new IllegalArgumentException("Ce fournisseur a déjà une pro-forma sur cette consultation.");
        }
        return enregistrerProforma(c, p, req, fichier, idUser);
    }

    public void supprimerProforma(Integer idConsultation, Integer idProforma, Integer idUser) {
        Consultation c = trouverConsultation(idConsultation);
        verifierConsultationModifiable(c);
        Proforma p = proformaRepo.findById(idProforma)
                .filter(x -> x.getIdConsultation().equals(idConsultation))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Pro-forma introuvable : " + idProforma));
        proformaLigneRepo.deleteByIdProforma(p.getId());
        proformaRepo.delete(p);
        reinitialiserComparaisonSiNecessaire(c, idUser, "Suppression d'une pro-forma");
    }

    public ComparaisonResponseDto comparer(Integer idConsultation, ComparerRequest req, Integer idUser) {
        Consultation c = trouverConsultation(idConsultation);
        verifierConsultationModifiable(c);

        List<Proforma> proformas = proformaRepo.findByIdConsultationOrderByIdAsc(idConsultation);
        if (proformas.isEmpty()) {
            throw new IllegalArgumentException("Impossible de comparer : aucune pro-forma saisie sur cette consultation.");
        }

        ComparateurService.Poids poids;
        if (req != null && (req.profil() != null || req.wPrix() != null || req.wDelai() != null
                || req.wPaiement() != null || req.wQualite() != null)) {
            poids = resoudrePoids(req.profil(), req.wPrix(), req.wDelai(), req.wPaiement(), req.wQualite());
            c.setWPrix(poids.prix());
            c.setWDelai(poids.delai());
            c.setWPaiement(poids.paiement());
            c.setWQualite(poids.qualite());
        } else {
            poids = comparateurService.validerPoids(
                    new ComparateurService.Poids(c.getWPrix(), c.getWDelai(), c.getWPaiement(), c.getWQualite()));
        }

        ReferentielLookupPort refPort = referentielPortProvider.getIfAvailable();
        Map<Integer, Proforma> parId = proformas.stream().collect(Collectors.toMap(Proforma::getId, Function.identity()));

        List<ComparateurService.OffreComparaison> offres = proformas.stream().map(p -> {
            String nomFourn = libelleFournisseur(p.getIdTiers(), refPort);
            return new ComparateurService.OffreComparaison(
                    p.getId(),
                    p.getIdTiers(),
                    nomFourn,
                    p.getMontantTotalHt(),
                    p.getDelaiLivraison(),
                    p.getDelaiPaiement(),
                    p.getNoteQualite()
            );
        }).toList();

        List<ComparateurService.ResultatOffre> classement = comparateurService.comparer(offres, poids);

        for (ComparateurService.ResultatOffre r : classement) {
            Proforma p = parId.get(r.idProforma());
            if (p != null) {
                p.setScoreGlobal(r.scoreGlobal());
                p.setAvantagesInconvenients(r.avantagesInconvenients());
                proformaRepo.save(p);
            }
        }

        // Calcul des scores par ligne (utile notamment en mode ALLOTISSEMENT)
        calculerScoresLignes(proformas, poids, refPort);

        String etatAvant = c.getEtat();
        c.setEtat(Consultation.ETAT_COMPAREE);
        consultationRepo.save(c);

        if (!Consultation.ETAT_COMPAREE.equals(etatAvant)) {
            histoEtatService.tracer(TYPE_ENTITE, c.getId(), etatAvant, Consultation.ETAT_COMPAREE,
                    idUser, null, "Comparaison multicritère calculée (" + proformas.size() + " pro-forma(s))");
        }

        int minProformas = politiqueService.getEntier("min_proformas", 3);
        return new ComparaisonResponseDto(
                c.getId(),
                c.getReference(),
                c.getEtat(),
                poids,
                minProformas,
                proformas.size() < minProformas,
                classement
        );
    }

    /**
     * RG-CON-10 : tout acteur habilité (Acheteur, Resp. Appro, Finance, DG) peut escalader une consultation vers
     * l'arbitrage DG au vu de son objet. Lever l'escalade est réservé au DG, avec motif, avant la mise en attente DG,
     * et jamais lorsqu'un article relève d'une catégorie ou famille sensible.
     */
    public ConsultationDetailDto definirExigerArbitrageDg(Integer idConsultation, boolean exiger, String motif, boolean parDg, Integer idUser) {
        Consultation c = trouverConsultation(idConsultation);
        if (Consultation.ETAT_ARBITREE.equals(c.getEtat())
                || Consultation.ETAT_CLOTUREE.equals(c.getEtat())
                || Consultation.ETAT_REJETEE.equals(c.getEtat())) {
            throw new IllegalStateException("Impossible de modifier le niveau d'arbitrage d'une consultation à l'état " + c.getEtat() + ".");
        }
        if (!exiger) {
            if (!parDg) {
                throw new AccesRefuseException("Seul le DG peut lever l'exigence d'arbitrage DG (RG-CON-10).");
            }
            if (Consultation.ETAT_EN_ATTENTE_DG.equals(c.getEtat())) {
                throw new IllegalStateException("La consultation est déjà en attente du DG : elle doit être arbitrée, renvoyée ou rejetée.");
            }
            if (motif == null || motif.isBlank()) {
                throw new IllegalArgumentException("Le motif est obligatoire pour lever l'arbitrage DG.");
            }
            ReferentielLookupPort refPort = referentielPortProvider.getIfAvailable();
            List<ConsultationLigne> clList = ligneRepo.findByIdConsultationOrderByIdAsc(c.getId());
            if (articlesExigentArbitrageDg(clList.stream().map(ConsultationLigne::getIdArticle).toList(), refPort)) {
                throw new IllegalStateException(
                        "Impossible de lever l'arbitrage DG : au moins un article appartient à une catégorie ou famille sensible (RG-CON-10).");
            }
        }
        c.setExigerArbitrageDg(exiger);
        consultationRepo.save(c);
        histoEtatService.tracer(TYPE_ENTITE, c.getId(), c.getEtat(), c.getEtat(), idUser, null,
                (exiger ? "Arbitrage DG exigé (objet sensible)" : "Arbitrage DG facultatif sous seuil")
                        + (motif != null && !motif.isBlank() ? " — " + motif.trim() : ""));
        return toDetailDto(c);
    }

    // --- Helpers privés ---

    private ProformaDto enregistrerProforma(Consultation c, Proforma p, ProformaRequest req,
                                            MultipartFile fichier, Integer idUser) {
        ReferentielLookupPort refPort = exigerReferentielPort();
        ReferentielLookupPort.TiersInfoDto tiers = refPort.lireTiers(req.idTiers());
        if (tiers == null) {
            throw new IllegalArgumentException("Fournisseur introuvable : " + req.idTiers());
        }
        if (!"ACTIF".equalsIgnoreCase(tiers.statut())) {
            throw new IllegalArgumentException(
                    "Le fournisseur " + tiers.raisonSociale() + " n'est pas ACTIF (statut : " + tiers.statut() + ").");
        }
        if (req.dateDevis() == null) {
            throw new IllegalArgumentException("La date du devis est obligatoire.");
        }
        if (req.dateValidite() != null && req.dateValidite().isBefore(req.dateDevis())) {
            throw new IllegalArgumentException("La date de validité ne peut pas être antérieure à la date du devis.");
        }
        if (req.delaiLivraison() == null || req.delaiLivraison() < 0) {
            throw new IllegalArgumentException("Le délai de livraison (en jours) doit être positif ou nul.");
        }
        int delaiPaiement = req.delaiPaiement() != null ? req.delaiPaiement()
                : (tiers.delaiPaiement() != null ? tiers.delaiPaiement() : 30);
        if (delaiPaiement < 0) {
            throw new IllegalArgumentException("Le délai de paiement doit être positif ou nul.");
        }

        BigDecimal fraisAnnexes = req.fraisAnnexes() == null ? BigDecimal.ZERO : req.fraisAnnexes();
        if (fraisAnnexes.signum() < 0) {
            throw new IllegalArgumentException("Les frais annexes ne peuvent pas être négatifs.");
        }
        fraisAnnexes = fraisAnnexes.setScale(2, RoundingMode.HALF_UP);

        BigDecimal noteDefautTiers = tiers.noteQualite() != null
                ? tiers.noteQualite().setScale(2, RoundingMode.HALF_UP)
                : politiqueService.getDecimal("note_qualite_defaut", NOTE_QUALITE_DEFAUT).setScale(2, RoundingMode.HALF_UP);

        BigDecimal noteQualite;
        String motifNote = null;
        if (req.noteQualite() == null) {
            noteQualite = noteDefautTiers;
        } else {
            noteQualite = req.noteQualite().setScale(2, RoundingMode.HALF_UP);
            if (noteQualite.compareTo(BigDecimal.ZERO) < 0 || noteQualite.compareTo(new BigDecimal("20.00")) > 0) {
                throw new IllegalArgumentException("La note qualité doit être comprise entre 0 et 20.");
            }
            if (noteQualite.compareTo(noteDefautTiers) != 0) {
                if (req.motifNoteQualite() == null || req.motifNoteQualite().isBlank()) {
                    throw new IllegalArgumentException(
                            "Un motif est obligatoire lorsque la note qualité est surchargée par rapport à la note fournisseur ("
                                    + noteDefautTiers + "/20).");
                }
                motifNote = req.motifNoteQualite().trim();
            } else if (req.motifNoteQualite() != null && !req.motifNoteQualite().isBlank()) {
                motifNote = req.motifNoteQualite().trim();
            }
        }

        List<ConsultationLigne> clList = ligneRepo.findByIdConsultationOrderByIdAsc(c.getId());
        Map<Integer, ConsultationLigne> clParId = clList.stream()
                .collect(Collectors.toMap(ConsultationLigne::getId, Function.identity()));

        if (req.lignes() == null || req.lignes().isEmpty()) {
            throw new IllegalArgumentException("Au moins une ligne de prix est obligatoire sur la pro-forma.");
        }

        Set<Integer> clVues = new HashSet<>();
        BigDecimal sommeLignesHt = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        BigDecimal sommeLignesTva = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        List<ProformaLigne> nouvellesLignes = new ArrayList<>();

        for (ProformaLigneRequest lr : req.lignes()) {
            if (lr.idConsultationLigne() == null || !clParId.containsKey(lr.idConsultationLigne())) {
                throw new IllegalArgumentException("Ligne de consultation invalide : " + lr.idConsultationLigne());
            }
            if (!clVues.add(lr.idConsultationLigne())) {
                throw new IllegalArgumentException("Ligne de consultation dupliquée dans la pro-forma.");
            }
            if (lr.prixUnitaireHt() == null || lr.prixUnitaireHt().signum() < 0) {
                throw new IllegalArgumentException("Le prix unitaire HT doit être positif ou nul.");
            }
            ConsultationLigne cl = clParId.get(lr.idConsultationLigne());
            BigDecimal pu = lr.prixUnitaireHt().setScale(2, RoundingMode.HALF_UP);
            BigDecimal tauxTva = resoudreTauxTva(lr.tauxTva(), cl.getIdArticle(), refPort);
            BigDecimal montantHt = cl.getQuantite().multiply(pu).setScale(2, RoundingMode.HALF_UP);
            BigDecimal montantTva = montantHt.multiply(tauxTva).divide(CENT, 2, RoundingMode.HALF_UP);

            sommeLignesHt = sommeLignesHt.add(montantHt);
            sommeLignesTva = sommeLignesTva.add(montantTva);

            ProformaLigne pl = new ProformaLigne();
            pl.setIdConsultationLigne(cl.getId());
            pl.setPrixUnitaireHt(pu);
            pl.setTauxTva(tauxTva);
            pl.setMontantHt(montantHt);
            pl.setRetenue(Boolean.FALSE);
            nouvellesLignes.add(pl);
        }

        if (Consultation.MODE_GLOBAL.equals(c.getMode()) && clVues.size() != clList.size()) {
            throw new IllegalArgumentException(
                    "En mode GLOBAL, la pro-forma doit chiffrer toutes les lignes de la consultation ("
                            + clList.size() + " attendue(s)).");
        }

        BigDecimal totalHt = sommeLignesHt.add(fraisAnnexes).setScale(2, RoundingMode.HALF_UP);
        BigDecimal totalTtc = totalHt.add(sommeLignesTva).setScale(2, RoundingMode.HALF_UP);

        p.setIdTiers(req.idTiers());
        p.setRefDevis(req.refDevis() == null ? null : req.refDevis().trim());
        p.setDateDevis(req.dateDevis());
        p.setDateValidite(req.dateValidite());
        p.setDelaiLivraison(req.delaiLivraison());
        p.setDelaiPaiement(delaiPaiement);
        p.setFraisAnnexes(fraisAnnexes);
        p.setNoteQualite(noteQualite);
        p.setMotifNoteQualite(motifNote);
        p.setMontantTotalHt(totalHt);
        p.setMontantTotalTtc(totalTtc);
        p.setScoreGlobal(null);
        p.setAvantagesInconvenients(null);

        if (fichier != null && !fichier.isEmpty()) {
            TypeDocument typeDoc = typeDocumentRepo.findByLibelle(TYPE_DOC_PROFORMA)
                    .orElseThrow(() -> new IllegalStateException("Type de document introuvable : " + TYPE_DOC_PROFORMA));
            Document doc = fileStorageService.saveUpload(fichier, typeDoc.getId());
            p.setIdDocument(doc.getId());
        }

        p = proformaRepo.save(p);

        if (p.getId() != null) {
            proformaLigneRepo.deleteByIdProforma(p.getId());
            proformaLigneRepo.flush();
        }
        for (ProformaLigne pl : nouvellesLignes) {
            pl.setIdProforma(p.getId());
            proformaLigneRepo.save(pl);
        }

        reinitialiserComparaisonSiNecessaire(c, idUser, "Mise à jour d'une pro-forma");

        return toProformaDto(p, nouvellesLignes, clParId, refPort);
    }

    private void calculerScoresLignes(List<Proforma> proformas, ComparateurService.Poids poids,
                                      ReferentielLookupPort refPort) {
        Map<Integer, Proforma> profParId = proformas.stream().collect(Collectors.toMap(Proforma::getId, Function.identity()));
        List<ProformaLigne> toutes = proformaLigneRepo.findByIdProformaInOrderByIdAsc(profParId.keySet());
        Map<Integer, List<ProformaLigne>> parCl = toutes.stream()
                .collect(Collectors.groupingBy(ProformaLigne::getIdConsultationLigne));

        for (List<ProformaLigne> groupe : parCl.values()) {
            List<ComparateurService.OffreComparaison> offresLigne = groupe.stream().map(pl -> {
                Proforma p = profParId.get(pl.getIdProforma());
                return new ComparateurService.OffreComparaison(
                        pl.getId(),
                        p.getIdTiers(),
                        libelleFournisseur(p.getIdTiers(), refPort),
                        pl.getMontantHt(),
                        p.getDelaiLivraison(),
                        p.getDelaiPaiement(),
                        p.getNoteQualite()
                );
            }).toList();
            List<ComparateurService.ResultatOffre> res = comparateurService.comparer(offresLigne, poids);
            Map<Integer, BigDecimal> scoreParPl = res.stream()
                    .collect(Collectors.toMap(ComparateurService.ResultatOffre::idProforma, ComparateurService.ResultatOffre::scoreGlobal));
            for (ProformaLigne pl : groupe) {
                pl.setScoreLigne(scoreParPl.get(pl.getId()));
                proformaLigneRepo.save(pl);
            }
        }
    }

    private void reinitialiserComparaisonSiNecessaire(Consultation c, Integer idUser, String motif) {
        if (Consultation.ETAT_COMPAREE.equals(c.getEtat())) {
            c.setEtat(Consultation.ETAT_OUVERTE);
            consultationRepo.save(c);
            for (Proforma p : proformaRepo.findByIdConsultationOrderByIdAsc(c.getId())) {
                if (p.getScoreGlobal() != null) {
                    p.setScoreGlobal(null);
                    p.setAvantagesInconvenients(null);
                    proformaRepo.save(p);
                }
            }
            histoEtatService.tracer(TYPE_ENTITE, c.getId(), Consultation.ETAT_COMPAREE, Consultation.ETAT_OUVERTE,
                    idUser, null, motif + " — recalcul comparatif requis");
        }
    }

    private BigDecimal calculerQuantiteConsultee(DemandeAchatPort.LigneDaAAcheterDto daLigne,
                                                 Integer idUniteCible,
                                                 ReferentielLookupPort refPort) {
        if (Objects.equals(idUniteCible, daLigne.idUnite())) {
            return daLigne.qteAAcheter().setScale(4, RoundingMode.HALF_UP);
        }
        if (refPort == null) {
            throw new IllegalStateException("Conversion d'unité impossible : référentiel A0 non disponible.");
        }
        ReferentielLookupPort.ArticleInfoDto art = refPort.lireArticle(daLigne.idArticle());
        BigDecimal facteurSource = Objects.equals(daLigne.idUnite(), art.idUniteBase())
                ? BigDecimal.ONE : refPort.facteurConversion(daLigne.idArticle(), daLigne.idUnite());
        BigDecimal facteurCible = Objects.equals(idUniteCible, art.idUniteBase())
                ? BigDecimal.ONE : refPort.facteurConversion(daLigne.idArticle(), idUniteCible);
        if (facteurSource == null || facteurSource.signum() <= 0
                || facteurCible == null || facteurCible.signum() <= 0) {
            throw new IllegalArgumentException(
                    "Facteur de conversion introuvable pour l'article #" + daLigne.idArticle()
                            + " vers l'unité #" + idUniteCible + ".");
        }
        BigDecimal qteBase = daLigne.qteAAcheter().multiply(facteurSource);
        return qteBase.divide(facteurCible, 0, RoundingMode.CEILING).setScale(4, RoundingMode.HALF_UP);
    }

    private BigDecimal resoudreTauxTva(BigDecimal tauxSaisi, Integer idArticle, ReferentielLookupPort refPort) {
        BigDecimal taux = tauxSaisi;
        if (taux == null && refPort != null) {
            try {
                var art = refPort.lireArticle(idArticle);
                if (art != null && art.tauxTva() != null) taux = art.tauxTva();
            } catch (Exception ignored) { }
        }
        if (taux == null) taux = TVA_DEFAUT;
        if (taux.compareTo(BigDecimal.ZERO) < 0 || taux.compareTo(CENT) > 0) {
            throw new IllegalArgumentException("Le taux de TVA doit être compris entre 0 et 100.");
        }
        return taux.setScale(2, RoundingMode.HALF_UP);
    }

    private ComparateurService.Poids resoudrePoids(String profil, BigDecimal wPrix, BigDecimal wDelai,
                                                   BigDecimal wPaiement, BigDecimal wQualite) {
        boolean poidsExplicites = wPrix != null || wDelai != null || wPaiement != null || wQualite != null;
        if (poidsExplicites) {
            return comparateurService.validerPoids(new ComparateurService.Poids(wPrix, wDelai, wPaiement, wQualite));
        }
        return comparateurService.poidsDuProfil(profil);
    }

    private static List<LigneConsultationRequest> normaliserSelections(CreerConsultationRequest req) {
        if (req.lignes() != null && !req.lignes().isEmpty()) {
            return req.lignes();
        }
        if (req.idDaLignes() != null && !req.idDaLignes().isEmpty()) {
            return req.idDaLignes().stream().map(id -> new LigneConsultationRequest(id, null)).toList();
        }
        return List.of();
    }

    private void verifierConsultationModifiable(Consultation c) {
        if (!Consultation.ETAT_OUVERTE.equals(c.getEtat()) && !Consultation.ETAT_COMPAREE.equals(c.getEtat())) {
            throw new IllegalStateException(
                    "Modification impossible : la consultation " + c.getReference() + " est dans l'état " + c.getEtat() + ".");
        }
    }

    private Consultation trouverConsultation(Integer id) {
        return consultationRepo.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Consultation introuvable : " + id));
    }

    private DemandeAchatPort exigerDemandeAchatPort() {
        DemandeAchatPort port = demandeAchatPortProvider.getIfAvailable();
        if (port == null) {
            throw new IllegalStateException("Service Demandes d'achat (DemandeAchatPort) non disponible.");
        }
        return port;
    }

    private ReferentielLookupPort exigerReferentielPort() {
        ReferentielLookupPort port = referentielPortProvider.getIfAvailable();
        if (port == null) {
            throw new IllegalStateException("Service Référentiels (ReferentielLookupPort) non disponible.");
        }
        return port;
    }

    private ConsultationDetailDto toDetailDto(Consultation c) {
        ReferentielLookupPort refPort = referentielPortProvider.getIfAvailable();
        List<ConsultationLigne> clList = ligneRepo.findByIdConsultationOrderByIdAsc(c.getId());
        Map<Integer, ConsultationLigne> clParId = clList.stream()
                .collect(Collectors.toMap(ConsultationLigne::getId, Function.identity()));

        List<ConsultationLigneDto> clDtos = clList.stream().map(cl -> {
            String sku = null;
            String libelle = "Article #" + cl.getIdArticle();
            BigDecimal tva = TVA_DEFAUT;
            String uniteLib = "Unité #" + cl.getIdUnite();
            if (refPort != null) {
                try {
                    var art = refPort.lireArticle(cl.getIdArticle());
                    sku = art.sku();
                    libelle = art.libelle();
                    if (art.tauxTva() != null) tva = art.tauxTva();
                } catch (Exception ignored) { }
                try {
                    uniteLib = refPort.libelleUnite(cl.getIdUnite());
                } catch (Exception ignored) { }
            }
            return new ConsultationLigneDto(cl.getId(), cl.getIdDaLigne(), cl.getIdArticle(),
                    sku, libelle, cl.getIdUnite(), uniteLib, cl.getQuantite(), tva);
        }).toList();

        List<Proforma> proformas = proformaRepo.findByIdConsultationOrderByIdAsc(c.getId());
        List<Integer> profIds = proformas.stream().map(Proforma::getId).toList();
        Map<Integer, List<ProformaLigne>> lignesParProf = profIds.isEmpty()
                ? Map.of()
                : proformaLigneRepo.findByIdProformaInOrderByIdAsc(profIds).stream()
                        .collect(Collectors.groupingBy(ProformaLigne::getIdProforma));

        List<ProformaDto> proformaDtos = proformas.stream()
                .map(p -> toProformaDto(p, lignesParProf.getOrDefault(p.getId(), List.of()), clParId, refPort))
                .sorted(Comparator
                        .comparing(ProformaDto::scoreGlobal, Comparator.nullsLast(Comparator.reverseOrder()))
                        .thenComparing(ProformaDto::montantTotalHt)
                        .thenComparing(ProformaDto::delaiLivraison)
                        .thenComparing(ProformaDto::noteQualite, Comparator.reverseOrder())
                        .thenComparing(ProformaDto::id))
                .toList();

        return new ConsultationDetailDto(
                c.getId(),
                c.getReference(),
                c.getObjet(),
                c.getIdUniteImputation(),
                libelleUniteOrga(c.getIdUniteImputation()),
                c.getExercice(),
                c.getNatureBudget(),
                c.getIdAcheteur(),
                nomUtilisateur(c.getIdAcheteur()),
                c.getMode(),
                c.getWPrix(),
                c.getWDelai(),
                c.getWPaiement(),
                c.getWQualite(),
                c.getDerogation(),
                c.getMotifDerogation(),
                c.getJustificationDerogation(),
                c.getExigerArbitrageDg(),
                politiqueService.getDecimal("seuil_arbitrage_dg_ar", new BigDecimal("500000")),
                c.getEtat(),
                politiqueService.getEntier("min_proformas", 3),
                c.getDateCreation(),
                c.getVersion(),
                clDtos,
                proformaDtos,
                avisFinanceRepo.findByIdConsultationOrderByDateAvisDescIdDesc(c.getId()),
                decisionRepo.findByIdConsultationOrderByDateDecisionDescIdDesc(c.getId()),
                histoEtatService.lister(TYPE_ENTITE, c.getId()),
                null
        );
    }

    private ProformaDto toProformaDto(Proforma p, List<ProformaLigne> lignes,
                                      Map<Integer, ConsultationLigne> clParId, ReferentielLookupPort refPort) {
        String code = null;
        String nomFourn = "Fournisseur #" + p.getIdTiers();
        if (refPort != null) {
            try {
                var t = refPort.lireTiers(p.getIdTiers());
                code = t.code();
                nomFourn = t.raisonSociale();
            } catch (Exception ignored) { }
        }
        String docUrl = null;
        String docNom = null;
        if (p.getIdDocument() != null) {
            Document doc = documentRepo.findById(p.getIdDocument()).orElse(null);
            if (doc != null) {
                docUrl = fileStorageService.urlOf(doc);
                docNom = fileStorageService.originalNameOf(doc);
            }
        }
        List<ProformaLigneDto> ligneDtos = lignes.stream().map(pl -> {
            ConsultationLigne cl = clParId.get(pl.getIdConsultationLigne());
            Integer idArt = cl != null ? cl.getIdArticle() : null;
            BigDecimal qte = cl != null ? cl.getQuantite() : BigDecimal.ZERO;
            String artLib = idArt == null ? "Article" : "Article #" + idArt;
            if (refPort != null && idArt != null) {
                try {
                    artLib = refPort.lireArticle(idArt).libelle();
                } catch (Exception ignored) { }
            }
            BigDecimal tva = pl.getMontantHt().multiply(pl.getTauxTva()).divide(CENT, 2, RoundingMode.HALF_UP);
            return new ProformaLigneDto(
                    pl.getId(), pl.getIdConsultationLigne(), idArt, artLib, qte,
                    pl.getPrixUnitaireHt(), pl.getTauxTva(), pl.getMontantHt(), tva,
                    pl.getScoreLigne(), pl.getRetenue()
            );
        }).toList();

        BigDecimal totalTva = p.getMontantTotalTtc().subtract(p.getMontantTotalHt()).setScale(2, RoundingMode.HALF_UP);

        return new ProformaDto(
                p.getId(), p.getIdConsultation(), p.getIdTiers(), code, nomFourn,
                p.getRefDevis(), p.getDateDevis(), p.getDateValidite(),
                p.getDelaiLivraison(), p.getDelaiPaiement(), p.getFraisAnnexes(),
                p.getNoteQualite(), p.getMotifNoteQualite(),
                p.getMontantTotalHt(), totalTva, p.getMontantTotalTtc(),
                p.getScoreGlobal(), p.getAvantagesInconvenients(),
                p.getIdDocument(), docUrl, docNom, ligneDtos
        );
    }

    private String libelleFournisseur(Integer idTiers, ReferentielLookupPort refPort) {
        if (refPort != null && idTiers != null) {
            try {
                return refPort.lireTiers(idTiers).raisonSociale();
            } catch (Exception ignored) { }
        }
        return "Fournisseur #" + idTiers;
    }

    private String libelleUniteOrga(Integer idUnite) {
        if (idUnite == null) return null;
        return uniteRepo.findById(idUnite).map(UniteOrga::getLibelle).orElse("Unité #" + idUnite);
    }

    private String nomUtilisateur(Integer idUser) {
        if (idUser == null) return null;
        return userRepo.findById(idUser)
                .map(u -> u.getNomComplet() != null ? u.getNomComplet() : u.getLogin())
                .orElse("Utilisateur #" + idUser);
    }

    private boolean objetExigeArbitrageDg(List<LignePreparee> preparees, ReferentielLookupPort refPort) {
        return articlesExigentArbitrageDg(
                preparees.stream().map(lp -> lp.daLigne().idArticle()).toList(),
                refPort);
    }

    /** Fail-closed : un article illisible ou un référentiel indisponible est traité comme sensible (arbitrage DG exigé). */
    private boolean articlesExigentArbitrageDg(List<Integer> idsArticles, ReferentielLookupPort refPort) {
        if (idsArticles == null || idsArticles.isEmpty()) return false;
        if (refPort == null) return true;
        Set<String> categoriesDg = categoriesArbitrageDg();
        for (Integer idArt : idsArticles) {
            if (idArt == null) continue;
            try {
                ReferentielLookupPort.ArticleInfoDto art = refPort.lireArticle(idArt);
                if (art == null || art.categorie() == null
                        || categoriesDg.contains(art.categorie().trim().toUpperCase(Locale.ROOT))
                        || refPort.familleExigeArbitrageDg(idArt)) {
                    return true;
                }
            } catch (RuntimeException e) {
                return true;
            }
        }
        return false;
    }

    private Set<String> categoriesArbitrageDg() {
        String raw = politiqueService.getValeur("categories_arbitrage_dg");
        if (raw == null || raw.isBlank()) {
            return Set.of("IMMOBILISATION");
        }
        Set<String> set = new HashSet<>();
        for (String part : raw.split(",")) {
            String trimmed = part.trim().toUpperCase(Locale.ROOT);
            if (!trimmed.isEmpty()) set.add(trimmed);
        }
        return set;
    }

    private record LignePreparee(DemandeAchatPort.LigneDaAAcheterDto daLigne, Integer idUnite, BigDecimal quantite) {}
}
