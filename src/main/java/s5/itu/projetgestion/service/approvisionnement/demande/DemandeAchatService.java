package s5.itu.projetgestion.service.approvisionnement.demande;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import s5.itu.projetgestion.config.Acces;
import s5.itu.projetgestion.dto.approvisionnement.demande.ApercuCircuitDto;
import s5.itu.projetgestion.dto.approvisionnement.demande.DemandeAchatFicheDto;
import s5.itu.projetgestion.dto.approvisionnement.demande.DemandeAchatRequest;
import s5.itu.projetgestion.dto.approvisionnement.demande.DemandeAchatResumeDto;
import s5.itu.projetgestion.dto.approvisionnement.demande.FormulaireDaOptionsDto;
import s5.itu.projetgestion.dto.approvisionnement.demande.PageDto;
import s5.itu.projetgestion.dto.auth.SessionUser;
import s5.itu.projetgestion.err.AccesRefuseException;
import s5.itu.projetgestion.model.approvisionnement.demande.DemandeAchat;
import s5.itu.projetgestion.model.approvisionnement.demande.DemandeAchatLigne;
import s5.itu.projetgestion.model.approvisionnement.demande.HistoDemandeAchat;
import s5.itu.projetgestion.model.auth.User;
import s5.itu.projetgestion.model.organisation.Affectation;
import s5.itu.projetgestion.model.organisation.Poste;
import s5.itu.projetgestion.model.organisation.UniteOrga;
import s5.itu.projetgestion.model.recrutement.Delegation;
import s5.itu.projetgestion.repository.approvisionnement.demande.DemandeAchatLigneRepository;
import s5.itu.projetgestion.repository.approvisionnement.demande.DemandeAchatRepository;
import s5.itu.projetgestion.repository.approvisionnement.demande.HistoDemandeAchatRepository;
import s5.itu.projetgestion.repository.auth.UserRepository;
import s5.itu.projetgestion.repository.organisation.AffectationRepository;
import s5.itu.projetgestion.repository.organisation.PosteRepository;
import s5.itu.projetgestion.repository.organisation.UniteOrgaRepository;
import s5.itu.projetgestion.repository.recrutement.DelegationRepository;
import s5.itu.projetgestion.service.approvisionnement.port.AutoriteApproService;
import s5.itu.projetgestion.service.approvisionnement.port.BudgetApproPort;
import s5.itu.projetgestion.service.approvisionnement.port.CompteurReferenceService;
import s5.itu.projetgestion.service.approvisionnement.port.DemandeAchatPort;
import s5.itu.projetgestion.service.approvisionnement.port.HistoEtatService;
import s5.itu.projetgestion.service.approvisionnement.port.ReferentielLookupPort;
import s5.itu.projetgestion.service.approvisionnement.port.StockService;
import s5.itu.projetgestion.service.notification.NotificationService;

@Service
@Transactional
public class DemandeAchatService implements DemandeAchatPort {

    public static final String MODULE_APPRO = "APPROVISIONNEMENT";
    public static final String NATURE_BUDGET_APPRO = "APPROVISIONNEMENT";
    public static final String NATURE_BUDGET_INVEST = "INVESTISSEMENT";

    private static final BigDecimal ZERO_4 = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);

    // ensemble des états de la DA : NE PAS toucher
    private static final Set<String> ETATS_DA_SERVICE_STOCK = Set.of(
            DemandeAchat.ETAT_A_TRAITER_ACHAT, DemandeAchat.ETAT_EN_COURS_ACHAT, DemandeAchat.ETAT_COMMANDEE);

    // ensemble des états de la LIGNE : celui à modifier
    private static final Set<String> ETATS_LIGNE_SERVICE_STOCK = Set.of(
            DemandeAchatLigne.ETAT_A_TRAITER, DemandeAchatLigne.ETAT_A_ACHETER);

    public record EmplacementStockDispoDto(
            Integer idEmplacement,
            Integer idDepot,
            String codeDepot,
            String libelleDepot,
            String codeEmplacement,
            String libelleEmplacement,
            BigDecimal netDisponible,
            BigDecimal cump,
            boolean estDepotCible
    ) {}

    public record ServirStockRequest(
            Integer idEmplacementSource,
            BigDecimal qteAServir,
            Boolean passerReliquatAAcheter,
            String commentaire
    ) {}

    /** Stock temps réel d'une ligne de DA (C2) : tous dépôts actifs confondus (RG-DA-05) et dépôt cible. */
    public record StockLigneDto(
            Integer idLigne,
            Integer idArticle,
            boolean stockable,
            BigDecimal physiqueDisponible,
            BigDecimal reserve,
            BigDecimal netDisponible,
            BigDecimal netDepotCible,
            BigDecimal besoinRestant,
            BigDecimal qteServableMax
    ) {}

    public static final String TYPE_ENTITE_DA = "DEMANDE_ACHAT";
    public static final String TYPE_ENTITE_DA_LIGNE = "DEMANDE_ACHAT_LIGNE";

    private static final Set<String> ETATS_LIGNE_VALIDES = Set.of(
            DemandeAchatLigne.ETAT_A_TRAITER,
            DemandeAchatLigne.ETAT_SERVIE_STOCK,
            DemandeAchatLigne.ETAT_A_ACHETER,
            DemandeAchatLigne.ETAT_EN_CONSULTATION,
            DemandeAchatLigne.ETAT_COMMANDEE,
            DemandeAchatLigne.ETAT_ANNULEE
    );

    private static final Set<String> ETATS_DA_NON_ANNULABLES = Set.of(
            DemandeAchat.ETAT_ANNULEE,
            DemandeAchat.ETAT_REFUSEE,
            DemandeAchat.ETAT_CLOTUREE,
            DemandeAchat.ETAT_SERVIE_STOCK,
            DemandeAchat.ETAT_COMMANDEE
    );

    private final DemandeAchatRepository daRepo;
    private final DemandeAchatLigneRepository ligneRepo;
    private final HistoDemandeAchatRepository histoRepo;
    private final CompteurReferenceService compteur;
    private final AutoriteApproService autorite;
    private final NotificationService notificationService;
    private final ObjectProvider<ReferentielLookupPort> referentielProvider;
    private final ObjectProvider<StockService> stockServiceProvider;
    private final ObjectProvider<BudgetApproPort> budgetApproProvider;
    private final UserRepository userRepo;
    private final UniteOrgaRepository uniteRepo;
    private final PosteRepository posteRepo;
    private final AffectationRepository affectationRepo;
    private final DelegationRepository delegationRepo;
    private final JdbcTemplate jdbc;
    private final HistoEtatService histoEtatService;

        private static final Set<String> ETATS_DA_LIGNES_FIGEES = Set.of(
            DemandeAchat.ETAT_BROUILLON,
            DemandeAchat.ETAT_ANNULEE,
            DemandeAchat.ETAT_REFUSEE,
            DemandeAchat.ETAT_CLOTUREE
    );

    private static final Map<String, String> LIBELLES_ETAT = Map.ofEntries(
            Map.entry("BROUILLON", "Brouillon"),
            Map.entry("EN_VALIDATION_N1", "En validation N+1"),
            Map.entry("A_TRAITER_ACHAT", "À traiter (Achat)"),
            Map.entry("EN_COURS_ACHAT", "En cours d'achat"),
            Map.entry("SERVIE_STOCK", "Servie sur stock"),
            Map.entry("COMMANDEE", "Commandée"),
            Map.entry("CLOTUREE", "Clôturée"),
            Map.entry("REFUSEE", "Refusée"),
            Map.entry("ANNULEE", "Annulée"),
            Map.entry("A_TRAITER", "À traiter"),
            Map.entry("A_ACHETER", "À acheter"),
            Map.entry("EN_CONSULTATION", "En consultation"));

    private static String lib(String etat) {
        return LIBELLES_ETAT.getOrDefault(etat, etat);
    }


    public DemandeAchatService(
            DemandeAchatRepository daRepo,
            DemandeAchatLigneRepository ligneRepo,
            HistoDemandeAchatRepository histoRepo,
            CompteurReferenceService compteur,
            AutoriteApproService autorite,
            NotificationService notificationService,
            ObjectProvider<ReferentielLookupPort> referentielProvider,
            ObjectProvider<StockService> stockServiceProvider,
            ObjectProvider<BudgetApproPort> budgetApproProvider,
            UserRepository userRepo,
            UniteOrgaRepository uniteRepo,
            PosteRepository posteRepo,
            AffectationRepository affectationRepo,
            DelegationRepository delegationRepo,
            JdbcTemplate jdbc,
            HistoEtatService histoEtatService) {
        this.daRepo = daRepo;
        this.ligneRepo = ligneRepo;
        this.histoRepo = histoRepo;
        this.compteur = compteur;
        this.autorite = autorite;
        this.notificationService = notificationService;
        this.referentielProvider = referentielProvider;
        this.stockServiceProvider = stockServiceProvider;
        this.budgetApproProvider = budgetApproProvider;
        this.userRepo = userRepo;
        this.uniteRepo = uniteRepo;
        this.posteRepo = posteRepo;
        this.affectationRepo = affectationRepo;
        this.delegationRepo = delegationRepo;
        this.jdbc = jdbc;
        this.histoEtatService = histoEtatService;
    }

    // =========================================================================
    // Aperçu du circuit & options de formulaire
    // =========================================================================

    @Transactional(readOnly = true)
    public ApercuCircuitDto apercuCircuit(String nature, Integer idDemandeur) {
        String nat = normaliserNature(nature == null || nature.isBlank()
                ? DemandeAchat.NATURE_HORS_MATIERE_PREMIERE
                : nature);
        if (DemandeAchat.NATURE_MATIERE_PREMIERE.equals(nat)) {
            return new ApercuCircuitDto(
                    nat, true, null, null, "CIRCUIT_MATIERE_PREMIERE",
                    "Transmission directe au Service Achat (circuit Matière première)."
            );
        }
        AutoriteApproService.ApercuValideurN1Dto n1 = autorite.resoudreValideurN1(idDemandeur);
        if (n1.directAchat()) {
            return new ApercuCircuitDto(
                    nat, true, null, null, n1.regleAppliquee(),
                    "Transmission directe au Service Achat (demande émise par le Directeur général)."
            );
        }
        String msg = switch (n1.regleAppliquee()) {
            case "RESPONSABLE_UNITE_MERE" ->
                    "Validation N+1 par " + n1.libellePoste() + " (repli unité mère, supérieur direct vacant).";
            case "REPLI_DG" ->
                    "Validation N+1 par " + n1.libellePoste() + " (repli Direction générale).";
            default ->
                    "Validation N+1 par " + n1.libellePoste() + ".";
        };
        return new ApercuCircuitDto(nat, false, n1.idPosteValideur(), n1.libellePoste(), n1.regleAppliquee(), msg);
    }

    @Transactional(readOnly = true)
    public FormulaireDaOptionsDto optionsFormulaire(SessionUser su) {
        exigerSession(su);
        Integer idUniteDefaut = resoudreUniteUtilisateur(su);
        boolean peutMp = Acces.aRole(su, Acces.ACHETEUR, Acces.RESPONSABLE_APPRO);

     
        boolean peutImputer = peutChoisirImputation(su);

        List<FormulaireDaOptionsDto.UniteOption> unitesOrga = uniteRepo.findAllAvecRelations().stream()
                .filter(u -> peutImputer || u.getId().equals(idUniteDefaut))   // <-- ajouté
                .map(u -> new FormulaireDaOptionsDto.UniteOption(
                        u.getId(), u.getCode(), u.getLibelle(), u.getType(),
                        u.getUniteMere() == null ? null : u.getUniteMere().getLibelle()))
                .toList();

        List<FormulaireDaOptionsDto.DepotOption> depots = jdbc.query(
                "SELECT id, code, libelle FROM depot WHERE actif = true ORDER BY libelle",
                (rs, rowNum) -> new FormulaireDaOptionsDto.DepotOption(
                        rs.getInt("id"), rs.getString("code"), rs.getString("libelle"))
        );

        Map<Integer, List<FormulaireDaOptionsDto.UniteConversionOption>> conversionsParArticle = new HashMap<>();
        jdbc.query("""
                SELECT ac.id_article, u.id AS id_unite, u.code, u.libelle, ac.facteur
                FROM article_conversion ac
                JOIN unite_mesure u ON u.id = ac.id_unite
                WHERE u.actif = true
                ORDER BY u.libelle
                """, rs -> {
            int idArt = rs.getInt("id_article");
            conversionsParArticle.computeIfAbsent(idArt, k -> new ArrayList<>())
                    .add(new FormulaireDaOptionsDto.UniteConversionOption(
                            rs.getInt("id_unite"),
                            rs.getString("code"),
                            rs.getString("libelle"),
                            rs.getBigDecimal("facteur")
                    ));
        });

        List<FormulaireDaOptionsDto.ArticleOption> articles = jdbc.query("""
                SELECT a.id, a.sku, a.libelle, a.type_article, a.categorie, a.id_unite_base,
                       u.code AS unite_code, u.libelle AS unite_libelle
                FROM article a
                JOIN unite_mesure u ON u.id = a.id_unite_base
                WHERE a.actif = true
                ORDER BY a.libelle
                """, (rs, rowNum) -> {
            int idArt = rs.getInt("id");
            int idUniteBase = rs.getInt("id_unite_base");
            String uCode = rs.getString("unite_code");
            String uLib = rs.getString("unite_libelle");

            List<FormulaireDaOptionsDto.UniteConversionOption> unites = new ArrayList<>();
            unites.add(new FormulaireDaOptionsDto.UniteConversionOption(
                    idUniteBase, uCode, uLib, BigDecimal.ONE.setScale(6, RoundingMode.HALF_UP)));
            for (FormulaireDaOptionsDto.UniteConversionOption conv : conversionsParArticle.getOrDefault(idArt, List.of())) {
                if (!conv.idUnite().equals(idUniteBase)) {
                    unites.add(conv);
                }
            }
            return new FormulaireDaOptionsDto.ArticleOption(
                    idArt,
                    rs.getString("sku"),
                    rs.getString("libelle"),
                    rs.getString("type_article"),
                    rs.getString("categorie"),
                    idUniteBase,
                    uCode,
                    uLib,
                    unites
            );
        });

        return new FormulaireDaOptionsDto(idUniteDefaut, peutMp, unitesOrga, depots, articles, peutImputer);
    }

    // =========================================================================
    // Création & modification de brouillon
    // =========================================================================

    public DemandeAchatFicheDto creerBrouillon(DemandeAchatRequest req, SessionUser su) {
        exigerSession(su);
        if (req == null) throw new IllegalArgumentException("Données de demande d'achat manquantes.");

        String nature = normaliserNature(req.nature());
        verifierDroitNature(nature, su);
        Integer idUniteEmettrice = resoudreUniteUtilisateur(su);
        Integer demande = imposerImputation(req.idUniteImputation(), idUniteEmettrice, su);   // <-- ajouté
        Integer idUniteImputation = resoudreUniteImputation(demande, idUniteEmettrice, nature); // <-- demande au lieu de req.idUniteImputation()
        if (idUniteEmettrice == null) {
            idUniteEmettrice = idUniteImputation;
        }
        validerEnteteBrouillon(req);

        DemandeAchat da = new DemandeAchat();
        da.setReference(compteur.suivant("DA"));
        da.setNature(nature);
        da.setIdUniteEmettrice(idUniteEmettrice);
        da.setIdUniteImputation(idUniteImputation);
        da.setIdDemandeur(su.getId());
        da.setIdDepotCible(req.idDepotCible());
        da.setDateSouhaitee(req.dateSouhaitee());
        da.setJustification(req.justification().trim());
        da.setEtat(DemandeAchat.ETAT_BROUILLON);
        da.setDateCreation(LocalDateTime.now());
        da = daRepo.save(da);

        if (req.lignes() != null && !req.lignes().isEmpty()) {
            enregistrerLignes(da.getId(), nature, req.lignes());
        }

        historiser(da.getId(), null, null, DemandeAchat.ETAT_BROUILLON, "CREATION",
                su.getId(), null, "Création du brouillon");
        return construireFiche(da, su);
    }

    public DemandeAchatFicheDto modifierBrouillon(Integer id, DemandeAchatRequest req, SessionUser su) {
        exigerSession(su);
        if (req == null) throw new IllegalArgumentException("Données de demande d'achat manquantes.");

        DemandeAchat da = chargerDa(id);
        if (!DemandeAchat.ETAT_BROUILLON.equals(da.getEtat())) {
            throw new IllegalStateException("Seule une demande d'achat à l'état BROUILLON peut être modifiée.");
        }
        if (!su.getId().equals(da.getIdDemandeur()) && !Acces.aRole(su, Acces.ADMIN)) {
            throw new AccesRefuseException("Seul le demandeur peut modifier son brouillon.");
        }

        String nature = normaliserNature(req.nature());
        verifierDroitNature(nature, su);
        Integer demande = imposerImputation(req.idUniteImputation(), da.getIdUniteEmettrice(), su);  // <-- ajouté
        Integer idUniteImputation = resoudreUniteImputation(demande, da.getIdUniteEmettrice(), nature);
        validerEnteteBrouillon(req);
        da.setNature(nature);
        da.setIdUniteImputation(idUniteImputation);
        da.setIdDepotCible(req.idDepotCible());
        da.setDateSouhaitee(req.dateSouhaitee());
        da.setJustification(req.justification().trim());
        da = daRepo.save(da);

        ligneRepo.deleteByIdDa(da.getId());
        ligneRepo.flush();
        if (req.lignes() != null && !req.lignes().isEmpty()) {
            enregistrerLignes(da.getId(), nature, req.lignes());
        }

        historiser(da.getId(), null, DemandeAchat.ETAT_BROUILLON, DemandeAchat.ETAT_BROUILLON, "MODIFICATION",
                su.getId(), null, "Modification du brouillon");
        return construireFiche(da, su);
    }

    // =========================================================================
    // Soumission (RG-DA-01..04)
    // =========================================================================

    public DemandeAchatFicheDto soumettre(Integer id, SessionUser su) {
        exigerSession(su);
        DemandeAchat da = chargerDa(id);
        if (!DemandeAchat.ETAT_BROUILLON.equals(da.getEtat())) {
            throw new IllegalStateException("Seule une demande d'achat à l'état BROUILLON peut être soumise.");
        }
        if (!su.getId().equals(da.getIdDemandeur()) && !Acces.aRole(su, Acces.ADMIN)) {
            throw new AccesRefuseException("Seul le demandeur peut soumettre cette demande d'achat.");
        }
        verifierDroitNature(da.getNature(), su);

        if (da.getDateSouhaitee() == null || da.getDateSouhaitee().isBefore(LocalDate.now())) {
            throw new IllegalArgumentException("La date souhaitée doit être supérieure ou égale à la date du jour.");
        }
        if (da.getJustification() == null || da.getJustification().isBlank()) {
            throw new IllegalArgumentException("La justification est obligatoire pour soumettre une demande d'achat.");
        }

        List<DemandeAchatLigne> lignes = ligneRepo.findByIdDaOrderByIdAsc(da.getId());
        if (lignes.isEmpty()) {
            throw new IllegalArgumentException("La demande d'achat doit contenir au moins une ligne d'article.");
        }
        for (DemandeAchatLigne l : lignes) {
            if (l.getQteDemandee() == null || l.getQteDemandee().compareTo(BigDecimal.ZERO) <= 0
                    || l.getQteBaseDemandee() == null || l.getQteBaseDemandee().compareTo(BigDecimal.ZERO) <= 0) {
                throw new IllegalArgumentException("Chaque ligne doit avoir une quantité strictement positive.");
            }
            ReferentielLookupPort.ArticleInfoDto art = lireArticleInfo(l.getIdArticle());
            if (art == null || !art.actif()) {
                throw new IllegalArgumentException("L'article #" + l.getIdArticle() + " est introuvable ou inactif.");
            }
            exigerArticleCompatibleNature(art, da.getNature());
        }

        String lien = "/appro/demandes/" + da.getId();

        if (DemandeAchat.NATURE_MATIERE_PREMIERE.equals(da.getNature())) {
            da.setIdPosteValideurN1(null);
            da.setEtat(DemandeAchat.ETAT_A_TRAITER_ACHAT);
            initialiserLignesPourTraitementAchat(lignes);
            da = daRepo.save(da);

            historiser(da.getId(), null, DemandeAchat.ETAT_BROUILLON, DemandeAchat.ETAT_A_TRAITER_ACHAT,
                    "SOUMISSION", su.getId(), null, "Transmission directe au Service Achat (Matière première)");
            notifierServiceAchat("DA_A_TRAITER",
                    "Nouvelle demande Matière première " + da.getReference() + " à traiter.", lien);
            return construireFiche(da, su);
        }

        AutoriteApproService.ApercuValideurN1Dto n1 = autorite.resoudreValideurN1(da.getIdDemandeur());
        if (n1.directAchat()) {
            da.setIdPosteValideurN1(null);
            da.setEtat(DemandeAchat.ETAT_A_TRAITER_ACHAT);
            initialiserLignesPourTraitementAchat(lignes);
            da = daRepo.save(da);

            historiser(da.getId(), null, DemandeAchat.ETAT_BROUILLON, DemandeAchat.ETAT_A_TRAITER_ACHAT,
                    "SOUMISSION", su.getId(), null, "Transmission directe au Service Achat (" + n1.regleAppliquee() + ")");
            notifierServiceAchat("DA_A_TRAITER",
                    "Nouvelle demande d'achat " + da.getReference() + " (émise par le DG) à traiter.", lien);
        } else {
            da.setIdPosteValideurN1(n1.idPosteValideur());
            da.setEtat(DemandeAchat.ETAT_EN_VALIDATION_N1);
            da = daRepo.save(da);

            historiser(da.getId(), null, DemandeAchat.ETAT_BROUILLON, DemandeAchat.ETAT_EN_VALIDATION_N1,
                    "SOUMISSION", su.getId(), null,
                    "Soumise à validation N+1 (" + n1.libellePoste() + " — " + n1.regleAppliquee() + ")");
            notificationService.notifierPoste(
                    n1.idPosteValideur(),
                    MODULE_APPRO,
                    MODULE_APPRO,
                    "DA_A_VALIDER",
                    "La demande d'achat " + da.getReference() + " attend votre validation N+1.",
                    lien
            );
        }
        return construireFiche(da, su);
    }

    // =========================================================================
    // Validation & Refus N+1 (RG-DRT-A02, RG-DA-04)
    // =========================================================================

    public DemandeAchatFicheDto validerN1(Integer id, String commentaire, SessionUser su) {
        exigerSession(su);
        DemandeAchat da = chargerDa(id);
        if (!DemandeAchat.ETAT_EN_VALIDATION_N1.equals(da.getEtat())) {
            throw new IllegalStateException("Cette demande d'achat n'est pas en attente de validation N+1.");
        }
        // RG-DRT-A02 : Séparation des tâches stricte
        if (su.getId().equals(da.getIdDemandeur())) {
            throw new AccesRefuseException(
                    "Un demandeur ne peut pas valider ou refuser sa propre demande d'achat, même par délégation.");
        }
        AutoriteApproService.ResolutionPosteDto res = autorite.exigerTitulaireOuDelegue(
                da.getIdPosteValideurN1(), su, MODULE_APPRO);

        String etatAvant = da.getEtat();
        da.setEtat(DemandeAchat.ETAT_A_TRAITER_ACHAT);
        List<DemandeAchatLigne> lignes = ligneRepo.findByIdDaOrderByIdAsc(da.getId());
        initialiserLignesPourTraitementAchat(lignes);
        da = daRepo.save(da);

        historiser(da.getId(), null, etatAvant, DemandeAchat.ETAT_A_TRAITER_ACHAT,
                "VALIDATION_N1", su.getId(), res.mentionDelegation(), cleanOrNull(commentaire));

        String lien = "/appro/demandes/" + da.getId();
        notifierServiceAchat("DA_A_TRAITER",
                "La demande d'achat " + da.getReference() + " a été validée par le N+1 et attend traitement.", lien);
        notificationService.notifierModule(da.getIdDemandeur(), MODULE_APPRO, "DA_VALIDEE_N1",
                "Votre demande d'achat " + da.getReference() + " a été validée par votre N+1.", lien);

        return construireFiche(da, su);
    }

    public DemandeAchatFicheDto refuserN1(Integer id, String motif, SessionUser su) {
        exigerSession(su);
        DemandeAchat da = chargerDa(id);
        if (!DemandeAchat.ETAT_EN_VALIDATION_N1.equals(da.getEtat())) {
            throw new IllegalStateException("Cette demande d'achat n'est pas en attente de validation N+1.");
        }
        // RG-DRT-A02 : Séparation des tâches stricte
        if (su.getId().equals(da.getIdDemandeur())) {
            throw new AccesRefuseException(
                    "Un demandeur ne peut pas valider ou refuser sa propre demande d'achat, même par délégation.");
        }
        AutoriteApproService.ResolutionPosteDto res = autorite.exigerTitulaireOuDelegue(
                da.getIdPosteValideurN1(), su, MODULE_APPRO);

        if (motif == null || motif.isBlank()) {
            throw new IllegalArgumentException("Le motif de refus est obligatoire.");
        }
        String motifPropre = motif.trim();
        String etatAvant = da.getEtat();
        da.setEtat(DemandeAchat.ETAT_REFUSEE);
        da.setMotifRefusAnnulation(motifPropre);
        da = daRepo.save(da);

        historiser(da.getId(), null, etatAvant, DemandeAchat.ETAT_REFUSEE,
                "REFUS_N1", su.getId(), res.mentionDelegation(), motifPropre);

        notificationService.notifierModule(da.getIdDemandeur(), MODULE_APPRO, "DA_REFUSEE",
                "Votre demande d'achat " + da.getReference() + " a été refusée : " + motifPropre,
                "/appro/demandes/" + da.getId());

        return construireFiche(da, su);
    }

    // =========================================================================
    // Servir sur stock & Confirmation réception interne (RG-DA-05..07)
    // =========================================================================

    @Transactional(readOnly = true)
    public List<EmplacementStockDispoDto> listerEmplacementsStockLigne(Integer idDa, Integer idLigne, SessionUser su) {
        exigerSession(su);
        if (!Acces.aRole(su, Acces.ACHETEUR, Acces.RESPONSABLE_APPRO, Acces.MAGASINIER)) {
            throw new AccesRefuseException("Action réservée aux rôles Acheteur, ResponsableAppro ou Magasinier.");
        }
        DemandeAchat da = chargerDa(idDa);
        DemandeAchatLigne ligne = ligneRepo.findById(idLigne)
                .orElseThrow(() -> new IllegalArgumentException("Ligne de DA introuvable : " + idLigne));
        if (!da.getId().equals(ligne.getIdDa())) {
            throw new IllegalArgumentException("La ligne #" + idLigne + " n'appartient pas à la DA #" + idDa + ".");
        }
        int depotCible = da.getIdDepotCible() == null ? -1 : da.getIdDepotCible();
        return jdbc.query("""
                SELECT
                    e.id AS id_emplacement,
                    d.id AS id_depot,
                    d.code AS code_depot,
                    d.libelle AS libelle_depot,
                    e.code AS code_emplacement,
                    e.libelle AS libelle_emplacement,
                    COALESCE(SUM(s.quantite - s.qte_reservee), 0) AS net_dispo,
                    COALESCE(v.cump, 0) AS cump
                FROM emplacement e
                JOIN depot d ON d.id = e.id_depot
                LEFT JOIN stock_solde s ON s.id_emplacement = e.id AND s.id_article = ?
                LEFT JOIN valorisation_article_depot v ON v.id_article = ? AND v.id_depot = d.id
                WHERE e.type = 'DISPONIBLE' AND e.actif = true AND d.actif = true
                GROUP BY e.id, d.id, d.code, d.libelle, e.code, e.libelle, v.cump
                ORDER BY (CASE WHEN d.id = ? THEN 0 ELSE 1 END), net_dispo DESC, d.code ASC, e.code ASC
                """, (rs, i) -> {
            int idDep = rs.getInt("id_depot");
            return new EmplacementStockDispoDto(
                    rs.getInt("id_emplacement"),
                    idDep,
                    rs.getString("code_depot"),
                    rs.getString("libelle_depot"),
                    rs.getString("code_emplacement"),
                    rs.getString("libelle_emplacement"),
                    rs.getBigDecimal("net_dispo").setScale(4, RoundingMode.HALF_UP),
                    rs.getBigDecimal("cump").setScale(4, RoundingMode.HALF_UP),
                    da.getIdDepotCible() != null && da.getIdDepotCible().equals(idDep)
            );
        }, ligne.getIdArticle(), ligne.getIdArticle(), depotCible);
    }

    public DemandeAchatFicheDto servirLigneSurStock(Integer idDa, Integer idLigne, ServirStockRequest req, SessionUser su) {
        exigerSession(su);
        if (!Acces.aRole(su, Acces.ACHETEUR, Acces.RESPONSABLE_APPRO, Acces.MAGASINIER)) {
            throw new AccesRefuseException("Action réservée aux rôles Acheteur, ResponsableAppro ou Magasinier.");
        }
        if (req == null) {
            throw new IllegalArgumentException("Données de service sur stock manquantes.");
        }
        DemandeAchat da = chargerDa(idDa);
        if (!ETATS_DA_SERVICE_STOCK.contains(da.getEtat())) {
            throw new IllegalStateException("Impossible de servir sur stock une DA à l'état " + da.getEtat() + ".");
        }
        DemandeAchatLigne ligne = ligneRepo.findByIdPourMiseAJour(idLigne)
                .orElseThrow(() -> new IllegalArgumentException("Ligne de DA introuvable : " + idLigne));
        if (!da.getId().equals(ligne.getIdDa())) {
            throw new IllegalArgumentException("La ligne #" + idLigne + " n'appartient pas à la DA #" + idDa + ".");
        }
        if (!ETATS_LIGNE_SERVICE_STOCK.contains(ligne.getEtat())) {
            throw new IllegalStateException("Impossible de servir sur stock une ligne à l'état " + ligne.getEtat() + ".");
        }

        ReferentielLookupPort.ArticleInfoDto art = lireArticleInfo(ligne.getIdArticle());
        if (art == null || !art.actif() || !art.estStockable()) {
            throw new IllegalArgumentException("Cet article n'est pas stockable ou est inactif.");
        }

        BigDecimal qteServieActuelle = ligne.getQteServieStock() == null ? ZERO_4 : ligne.getQteServieStock();
        BigDecimal besoinRestant = ligne.getQteBaseDemandee().subtract(qteServieActuelle).setScale(4, RoundingMode.HALF_UP);
        if (besoinRestant.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalStateException("Cette ligne est déjà intégralement servie.");
        }

        BigDecimal qte = req.qteAServir() == null ? ZERO_4 : req.qteAServir().setScale(4, RoundingMode.HALF_UP);
        if (qte.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("La quantité à servir ne peut pas être négative.");
        }
        if (qte.compareTo(besoinRestant) > 0) {
            throw new IllegalArgumentException("La quantité à servir (" + qte.stripTrailingZeros().toPlainString()
                    + ") dépasse le besoin restant (" + besoinRestant.stripTrailingZeros().toPlainString() + ").");
        }

        boolean passerReliquat = req.passerReliquatAAcheter() == null || req.passerReliquatAAcheter();
        String motifPropre = cleanOrNull(req.commentaire());

        if (qte.compareTo(BigDecimal.ZERO) == 0) {
            if (DemandeAchatLigne.ETAT_COMMANDEE.equals(ligne.getEtat())) {
                throw new IllegalArgumentException("La quantité remise au demandeur doit être strictement positive sur une ligne commandée.");
            }
            if (!passerReliquat) {
                throw new IllegalArgumentException("Indiquez une quantité à servir > 0 ou envoyez le reliquat à l'achat.");
            }
            if (stockNetTotalTousDepots(ligne.getIdArticle()).compareTo(BigDecimal.ZERO) > 0 && motifPropre == null) {
                throw new IllegalArgumentException(
                        "Un motif est obligatoire pour envoyer toute la ligne à l'achat sans utiliser le stock disponible.");
            }
        } else {
            if (req.idEmplacementSource() == null) {
                throw new IllegalArgumentException("L'emplacement source est obligatoire pour servir sur stock.");
            }
            ReferentielLookupPort ref = referentielProvider.getIfAvailable();
            if (ref != null) {
                ReferentielLookupPort.EmplacementInfoDto empl = ref.lireEmplacement(req.idEmplacementSource());
                if (empl == null || !empl.actif() || !"DISPONIBLE".equals(empl.type())) {
                    throw new IllegalArgumentException("L'emplacement source doit être actif et de type DISPONIBLE.");
                }
            }
            StockService stockService = stockServiceProvider.getIfAvailable();
            if (stockService == null) {
                throw new IllegalStateException("Moteur de stock indisponible.");
            }
            String motifMvt = motifPropre != null ? motifPropre : "Servie sur stock " + da.getReference();
            Integer emplacementSortie = req.idEmplacementSource();
            Integer depotSource = depotDeLEmplacement(req.idEmplacementSource());
            if (da.getIdDepotCible() != null && depotSource != null && !da.getIdDepotCible().equals(depotSource)) {
                // Stock pris dans un autre dépôt : TRANSFERT vers le dépôt cible (au CUMP source), puis remise au demandeur.
                Integer emplacementCible = emplacementDisponibleDuDepot(da.getIdDepotCible());
                if (emplacementCible == null) {
                    throw new IllegalStateException("Le dépôt cible de la DA n'a aucun emplacement DISPONIBLE actif.");
                }
                stockService.transferer(new StockService.TransfertStockCmd(
                        ligne.getIdArticle(),
                        req.idEmplacementSource(),
                        emplacementCible,
                        null,
                        qte,
                        null,
                        "DEMANDE_ACHAT",
                        ligne.getId(),
                        "Transfert vers le dépôt cible pour " + da.getReference(),
                        su.getId()
                ));
                emplacementSortie = emplacementCible;
            }
            stockService.enregistrerSortie(new StockService.SortieStockCmd(
                    "SORTIE_INTERNE",
                    ligne.getIdArticle(),
                    emplacementSortie,
                    null,
                    qte,
                    "DEMANDE_ACHAT",
                    ligne.getId(),
                    motifMvt,
                    su.getId()
            ));
        }

        BigDecimal nouveauServi = qteServieActuelle.add(qte).setScale(4, RoundingMode.HALF_UP);
        BigDecimal reliquat = ligne.getQteBaseDemandee().subtract(nouveauServi).max(BigDecimal.ZERO).setScale(4, RoundingMode.HALF_UP);
        String etatLigneAvant = ligne.getEtat();
        String nouvelEtatLigne;

        ligne.setQteServieStock(nouveauServi);
        if (reliquat.compareTo(BigDecimal.ZERO) == 0) {
            ligne.setQteAAcheter(ZERO_4);
            nouvelEtatLigne = DemandeAchatLigne.ETAT_SERVIE_STOCK;
        } else if (DemandeAchatLigne.ETAT_COMMANDEE.equals(etatLigneAvant)) {
            ligne.setQteAAcheter(ZERO_4);
            nouvelEtatLigne = DemandeAchatLigne.ETAT_COMMANDEE;
        } else if (passerReliquat) {
            ligne.setQteAAcheter(reliquat);
            nouvelEtatLigne = DemandeAchatLigne.ETAT_A_ACHETER;
        } else {
            ligne.setQteAAcheter(ZERO_4);
            nouvelEtatLigne = DemandeAchatLigne.ETAT_A_TRAITER;
        }
        ligne.setEtat(nouvelEtatLigne);
        ligneRepo.save(ligne);

        String actionHisto = qte.compareTo(BigDecimal.ZERO) > 0 ? "SERVIE_STOCK" : "ARBITRAGE_ACHAT";
        String detailHisto = qte.compareTo(BigDecimal.ZERO) > 0
                ? "Servi sur stock : " + qte.stripTrailingZeros().toPlainString()
                        + (reliquat.compareTo(BigDecimal.ZERO) > 0 ? " ; reliquat : " + reliquat.stripTrailingZeros().toPlainString() : " (complet)")
                        + (motifPropre != null ? " — " + motifPropre : "")
                : "Envoi intégral à l'achat (" + reliquat.stripTrailingZeros().toPlainString() + ")"
                        + (motifPropre != null ? " — " + motifPropre : "");
        historiser(da.getId(), ligne.getId(), etatLigneAvant, nouvelEtatLigne, actionHisto, su.getId(), null, detailHisto);

        String etatDaAvant = da.getEtat();
        String etatDaApres = recalculerEtatDa(da);
        if (!etatDaAvant.equals(etatDaApres)) {
            historiser(da.getId(), null, etatDaAvant, etatDaApres, "RECALCUL_ETAT", su.getId(), null,
                    "Recalcul suite au traitement stock de la ligne #" + ligne.getId());
            if (DemandeAchat.ETAT_SERVIE_STOCK.equals(etatDaApres)) {
                notificationService.notifierModule(da.getIdDemandeur(), MODULE_APPRO, "DA_SERVIE_STOCK",
                        "Votre demande d'achat " + da.getReference() + " a été servie sur stock. Merci de confirmer sa réception.",
                        "/appro/demandes/" + da.getId());
            }
        }
        return construireFiche(da, su);
    }

    public DemandeAchatFicheDto confirmerReceptionInterne(Integer idDa, SessionUser su) {
        exigerSession(su);
        DemandeAchat da = chargerDa(idDa);
        if (!DemandeAchat.ETAT_SERVIE_STOCK.equals(da.getEtat())) {
            throw new IllegalStateException("Seule une demande d'achat à l'état SERVIE_STOCK peut être confirmée.");
        }
        if (!su.getId().equals(da.getIdDemandeur()) && !Acces.aRole(su, Acces.ADMIN)) {
            throw new AccesRefuseException("Seul le demandeur peut confirmer la réception interne.");
        }
        if (da.getDateReceptionInterne() != null) {
            throw new IllegalStateException("La réception interne de cette demande d'achat est déjà confirmée.");
        }
        boolean toutServi = ligneRepo.findByIdDaOrderByIdAsc(da.getId()).stream()
                .filter(l -> !DemandeAchatLigne.ETAT_ANNULEE.equals(l.getEtat()))
                .allMatch(l -> DemandeAchatLigne.ETAT_SERVIE_STOCK.equals(l.getEtat()));
        if (!toutServi) {
            throw new IllegalStateException("Toutes les lignes actives doivent être servies avant de confirmer la réception.");
        }
        String etatAvant = da.getEtat();
        da.setDateReceptionInterne(LocalDateTime.now());
        da.setEtat(DemandeAchat.ETAT_CLOTUREE);
        da = daRepo.save(da);

        historiser(da.getId(), null, etatAvant, DemandeAchat.ETAT_CLOTUREE,
                "CONFIRMATION_RECEPTION", su.getId(), null, "Réception interne confirmée par le demandeur.");
        notifierServiceAchat("DA_CLOTUREE",
                "Le demandeur a confirmé la réception interne de " + da.getReference() + ".",
                "/appro/demandes/" + da.getId());
        return construireFiche(da, su);
    }

    // =========================================================================
    // Annulation DA et ligne (RG-DA-10)
    // =========================================================================

    public DemandeAchatFicheDto annuler(Integer id, String motif, SessionUser su) {
        exigerSession(su);
        if (motif == null || motif.isBlank()) {
            throw new IllegalArgumentException("Le motif d'annulation est obligatoire.");
        }
        DemandeAchat da = chargerDa(id);
        verifierDroitAnnulation(da, su);

        if (ETATS_DA_NON_ANNULABLES.contains(da.getEtat())) {
            throw new IllegalStateException("La demande " + da.getReference() + " est « " + lib(da.getEtat())
                    + " » : elle ne peut plus être annulée.");
        }
        List<DemandeAchatLigne> lignes = ligneRepo.findByIdDaOrderByIdAsc(da.getId());
        long nbEngagees = lignes.stream().filter(DemandeAchatService::ligneEngagee).count();
        if (nbEngagees > 0) {
            throw new IllegalStateException("Annulation impossible : " + nbEngagees
                    + " ligne(s) déjà engagée(s) (en consultation, commandée ou servie sur stock). "
                    + "Annulez les lignes restantes ou abandonnez leur reliquat une par une.");
        }

        String motifPropre = motif.trim();
        String etatAvant = da.getEtat();
        for (DemandeAchatLigne l : lignes) {
            if (!DemandeAchatLigne.ETAT_ANNULEE.equals(l.getEtat())) {
                l.setEtat(DemandeAchatLigne.ETAT_ANNULEE);
                l.setQteAAcheter(BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP));
            }
        }
        ligneRepo.saveAll(lignes);

        da.setEtat(DemandeAchat.ETAT_ANNULEE);
        da.setMotifRefusAnnulation(motifPropre);
        da = daRepo.save(da);

        historiser(da.getId(), null, etatAvant, DemandeAchat.ETAT_ANNULEE,
                "ANNULATION", su.getId(), null, motifPropre);

        if (!su.getId().equals(da.getIdDemandeur())) {
            notificationService.notifierModule(da.getIdDemandeur(), MODULE_APPRO, "DA_ANNULEE",
                    "Votre demande d'achat " + da.getReference() + " a été annulée : " + motifPropre,
                    "/appro/demandes/" + da.getId());
        }
        return construireFiche(da, su);
    }

        public DemandeAchatFicheDto annulerLigne(Integer idDa, Integer idLigne, String motif, SessionUser su) {
        exigerSession(su);
        if (motif == null || motif.isBlank()) {
            throw new IllegalArgumentException("Le motif est obligatoire pour annuler une ligne ou abandonner son reliquat.");
        }
        DemandeAchat da = chargerDa(idDa);
        verifierDroitAnnulationLigne(da, su);

        if (DemandeAchat.ETAT_BROUILLON.equals(da.getEtat())) {
            throw new IllegalStateException("La demande est encore en brouillon : retirez la ligne en modifiant le brouillon.");
        }
        if (ETATS_DA_LIGNES_FIGEES.contains(da.getEtat())) {
            throw new IllegalStateException("La demande " + da.getReference() + " est « " + lib(da.getEtat())
                    + " » : ses lignes ne peuvent plus être annulées.");
        }

        // Verrou pessimiste : même ligne que servirLigneSurStock, pas d'écrasement concurrent
        DemandeAchatLigne ligne = ligneRepo.findByIdPourMiseAJour(idLigne)
                .orElseThrow(() -> new IllegalArgumentException("Ligne de demande d'achat introuvable : #" + idLigne));
        if (!da.getId().equals(ligne.getIdDa())) {
            throw new IllegalArgumentException("La ligne #" + idLigne + " n'appartient pas à la demande " + da.getReference() + ".");
        }
        switch (ligne.getEtat()) {
            case DemandeAchatLigne.ETAT_EN_CONSULTATION -> throw new IllegalStateException(
                    "Cette ligne est en consultation fournisseurs : elle ne peut pas être annulée tant que la consultation est en cours.");
            case DemandeAchatLigne.ETAT_COMMANDEE -> throw new IllegalStateException(
                    "Cette ligne est déjà commandée : l'annulation doit passer par le bon de commande.");
            case DemandeAchatLigne.ETAT_SERVIE_STOCK -> throw new IllegalStateException(
                    "Cette ligne est entièrement servie sur stock : il n'y a plus de reliquat à abandonner.");
            case DemandeAchatLigne.ETAT_ANNULEE -> throw new IllegalStateException("Cette ligne est déjà annulée.");
            default -> { /* A_TRAITER ou A_ACHETER : annulable */ }
        }

        String motifPropre = motif.trim();
        String etatLigneAvant = ligne.getEtat();
        BigDecimal dejaServi = ligne.getQteServieStock() == null ? ZERO_4 : ligne.getQteServieStock();
        boolean abandon = dejaServi.compareTo(BigDecimal.ZERO) > 0;
        String servi = dejaServi.stripTrailingZeros().toPlainString();

        if (abandon) {
            // RG-DA-10 : seules les unités non servies sont abandonnées, la sortie de stock reste acquise
            ligne.setEtat(DemandeAchatLigne.ETAT_SERVIE_STOCK);
            ligne.setQteAAcheter(ZERO_4);
            ligneRepo.save(ligne);
            historiser(da.getId(), ligne.getId(), etatLigneAvant, DemandeAchatLigne.ETAT_SERVIE_STOCK,
                    "ABANDON_RELIQUAT", su.getId(), null,
                    "Reliquat abandonné (déjà servi : " + servi + ") — " + motifPropre);
        } else {
            ligne.setEtat(DemandeAchatLigne.ETAT_ANNULEE);
            ligne.setQteAAcheter(ZERO_4);
            ligneRepo.save(ligne);
            historiser(da.getId(), ligne.getId(), etatLigneAvant, DemandeAchatLigne.ETAT_ANNULEE,
                    "ANNULATION_LIGNE", su.getId(), null, motifPropre);
        }

        String etatDaAvant = da.getEtat();
        String etatDaApres;
        if (DemandeAchat.ETAT_EN_VALIDATION_N1.equals(etatDaAvant)) {
            // recalculerEtatDa ignore EN_VALIDATION_N1 : sans ligne active, la DA est annulée (le N+1 n'a plus rien à valider)
            boolean resteActive = ligneRepo.findByIdDaOrderByIdAsc(da.getId()).stream()
                    .anyMatch(l -> !DemandeAchatLigne.ETAT_ANNULEE.equals(l.getEtat()));
            etatDaApres = resteActive ? etatDaAvant : DemandeAchat.ETAT_ANNULEE;
            if (!resteActive) da.setEtat(DemandeAchat.ETAT_ANNULEE);
        } else {
            etatDaApres = recalculerEtatDa(da);
        }

        if (!etatDaAvant.equals(etatDaApres)) {
            if (DemandeAchat.ETAT_ANNULEE.equals(etatDaApres)) {
                da.setMotifRefusAnnulation(motifPropre);
            }
            da = daRepo.save(da);
            historiser(da.getId(), null, etatDaAvant, etatDaApres, "RECALCUL_ETAT", su.getId(), null,
                    (abandon ? "Abandon du reliquat" : "Annulation") + " de la ligne #" + ligne.getId()
                            + " : la demande passe « " + lib(etatDaApres) + " »");
        }

        notifierAnnulationLigne(da, ligne, abandon, servi, motifPropre, etatDaAvant, etatDaApres, su);
        return construireFiche(da, su);
    }

        /** Avant le Service Achat, seul le demandeur (ou l'admin) retire des lignes ; ensuite l'Achat peut aussi le faire. */
    private boolean aDroitAnnulationLigne(DemandeAchat da, SessionUser su) {
        if (DemandeAchat.ETAT_BROUILLON.equals(da.getEtat()) || DemandeAchat.ETAT_EN_VALIDATION_N1.equals(da.getEtat())) {
            return su.getId().equals(da.getIdDemandeur()) || Acces.aRole(su, Acces.ADMIN);
        }
        return aDroitAnnulation(da, su);
    }

    private void verifierDroitAnnulationLigne(DemandeAchat da, SessionUser su) {
        if (!aDroitAnnulationLigne(da, su)) {
            throw new AccesRefuseException(DemandeAchat.ETAT_EN_VALIDATION_N1.equals(da.getEtat())
                    ? "Tant que la demande est en validation N+1, seul le demandeur peut en retirer des lignes."
                    : "Vous n'êtes pas autorisé à annuler les lignes de cette demande d'achat.");
        }
    }

    private void notifierAnnulationLigne(DemandeAchat da, DemandeAchatLigne ligne, boolean abandon, String servi,
                                         String motif, String etatDaAvant, String etatDaApres, SessionUser su) {
        String lien = "/appro/demandes/" + da.getId();
        ReferentielLookupPort.ArticleInfoDto art = lireArticleInfo(ligne.getIdArticle());
        String article = art != null ? art.libelle() : "Article #" + ligne.getIdArticle();
        boolean parLeDemandeur = su.getId().equals(da.getIdDemandeur());
        boolean daAnnulee = !etatDaAvant.equals(etatDaApres) && DemandeAchat.ETAT_ANNULEE.equals(etatDaApres);

        if (!parLeDemandeur) {
            if (daAnnulee) {
                notificationService.notifierModule(da.getIdDemandeur(), MODULE_APPRO, "DA_ANNULEE",
                        "Votre demande d'achat " + da.getReference() + " a été annulée (plus aucune ligne active) : " + motif, lien);
            } else {
                notificationService.notifierModule(da.getIdDemandeur(), MODULE_APPRO, "DA_LIGNE_ANNULEE",
                        abandon
                                ? "Le reliquat de « " + article + " » (" + da.getReference() + ") a été abandonné ; "
                                        + servi + " unité(s) déjà remise(s) restent acquises. Motif : " + motif
                                : "La ligne « " + article + " » de votre demande " + da.getReference() + " a été annulée : " + motif,
                        lien);
            }
        } else if (!DemandeAchat.ETAT_EN_VALIDATION_N1.equals(etatDaAvant)) {
            // Le demandeur retire une ligne déjà au Service Achat : on prévient l'Achat
            notifierServiceAchat("DA_LIGNE_ANNULEE",
                    "Le demandeur a " + (abandon ? "abandonné le reliquat de" : "annulé") + " « " + article
                            + " » sur " + da.getReference() + " : " + motif, lien);
        }

        if (!etatDaAvant.equals(etatDaApres) && DemandeAchat.ETAT_SERVIE_STOCK.equals(etatDaApres)) {
            notificationService.notifierModule(da.getIdDemandeur(), MODULE_APPRO, "DA_SERVIE_STOCK",
                    "Votre demande d'achat " + da.getReference() + " a été servie sur stock. Merci de confirmer sa réception.", lien);
        }
    }
    // =========================================================================
    // Stock temps réel des lignes (C2, RG-DA-05)
    // =========================================================================

    @Transactional(readOnly = true)
    public List<StockLigneDto> stockTempsReel(Integer idDa, SessionUser su) {
        exigerSession(su);
        DemandeAchat da = chargerDa(idDa);
        verifierDroitLecture(da, su);
        StockService stockService = stockServiceProvider.getIfAvailable();
        return ligneRepo.findByIdDaOrderByIdAsc(da.getId()).stream().map(l -> {
            ReferentielLookupPort.ArticleInfoDto art = lireArticleInfo(l.getIdArticle());
            BigDecimal servi = l.getQteServieStock() == null ? ZERO_4 : l.getQteServieStock();
            BigDecimal besoin = l.getQteBaseDemandee().subtract(servi).max(BigDecimal.ZERO).setScale(4, RoundingMode.HALF_UP);
            if (art == null || !art.estStockable()) {
                return new StockLigneDto(l.getId(), l.getIdArticle(), false, null, null, null, null, besoin, ZERO_4);
            }
            BigDecimal[] t = sommesStockTousDepots(l.getIdArticle());
            BigDecimal servable = ETATS_LIGNE_SERVICE_STOCK.contains(l.getEtat()) ? besoin.min(t[2]) : ZERO_4;
            return new StockLigneDto(l.getId(), l.getIdArticle(), true, t[0], t[1], t[2],
                    netDepotCible(stockService, l.getIdArticle(), da.getIdDepotCible()), besoin, servable);
        }).toList();
    }

    // =========================================================================
    // Recalcul d'état DA (RG-DA-09 : 5 priorités exactes)
    // =========================================================================

    public String recalculerEtatDa(DemandeAchat da) {
        if (da == null) return null;
        if (DemandeAchat.ETAT_BROUILLON.equals(da.getEtat())
                || DemandeAchat.ETAT_EN_VALIDATION_N1.equals(da.getEtat())
                || DemandeAchat.ETAT_REFUSEE.equals(da.getEtat())) {
            return da.getEtat();
        }
        List<DemandeAchatLigne> lignes = ligneRepo.findByIdDaOrderByIdAsc(da.getId());
        List<DemandeAchatLigne> actives = lignes.stream()
                .filter(l -> !DemandeAchatLigne.ETAT_ANNULEE.equals(l.getEtat()))
                .toList();

        String nouvelEtat;
        if (actives.isEmpty()) {
            // Priorité 1 : toutes les lignes sont ANNULEE -> ANNULEE
            nouvelEtat = DemandeAchat.ETAT_ANNULEE;
        } else if (actives.stream().anyMatch(l -> DemandeAchatLigne.ETAT_EN_CONSULTATION.equals(l.getEtat()))) {
            // Priorité 2 : au moins une ligne EN_CONSULTATION -> EN_COURS_ACHAT
            nouvelEtat = DemandeAchat.ETAT_EN_COURS_ACHAT;
        } else if (actives.stream().anyMatch(l -> DemandeAchatLigne.ETAT_A_TRAITER.equals(l.getEtat())
                || DemandeAchatLigne.ETAT_A_ACHETER.equals(l.getEtat()))) {
            // Priorité 3 : au moins une ligne A_TRAITER ou A_ACHETER -> A_TRAITER_ACHAT
            nouvelEtat = DemandeAchat.ETAT_A_TRAITER_ACHAT;
        } else if (actives.stream().anyMatch(l -> DemandeAchatLigne.ETAT_COMMANDEE.equals(l.getEtat()))) {
            // Priorité 4 : au moins une ligne COMMANDEE -> COMMANDEE
            nouvelEtat = DemandeAchat.ETAT_COMMANDEE;
        } else {
            // Priorité 5 : 100 % des lignes actives sont SERVIE_STOCK
            if (da.getDateServieStock() == null) {
                da.setDateServieStock(LocalDateTime.now());
            }
            nouvelEtat = da.getDateReceptionInterne() != null
                    ? DemandeAchat.ETAT_CLOTUREE
                    : DemandeAchat.ETAT_SERVIE_STOCK;
        }

        if (!nouvelEtat.equals(da.getEtat())) {
            da.setEtat(nouvelEtat);
            daRepo.save(da);
        }
        return nouvelEtat;
    }

    // =========================================================================
    // Liste paginée & Fiche détaillée
    // =========================================================================

    @Transactional(readOnly = true)
    public PageDto<DemandeAchatResumeDto> lister(SessionUser su, String onglet, String etat, String q,
                                                 int page, int taille) {
        exigerSession(su);
        String tab = (onglet == null || onglet.isBlank()) ? "mes-demandes" : onglet.trim().toLowerCase();
        String etatFiltre = (etat == null || etat.isBlank()) ? "" : etat.trim().toUpperCase();
        String qFiltre = (q == null || q.isBlank()) ? "" : q.trim().toLowerCase();
        int p = Math.max(0, page);
        int s = Math.max(1, Math.min(taille <= 0 ? 20 : taille, 100));
        Pageable pageable = PageRequest.of(p, s, Sort.by(Sort.Direction.DESC, "dateCreation", "id"));

        Set<Integer> postesValidables = postesValidablesAppro(su);
        Page<DemandeAchat> resultat;
        switch (tab) {
            case "mes-demandes" -> resultat = daRepo.findMesDemandes(su.getId(), etatFiltre, qFiltre, pageable);
            case "a-valider" -> {
                if (postesValidables.isEmpty()) {
                    return PageDto.vide(p, s);
                }
                resultat = daRepo.findAValider(postesValidables, su.getId(), etatFiltre, qFiltre, pageable);
            }
            case "a-traiter" -> {
                if (!Acces.aRole(su, Acces.ACHETEUR, Acces.RESPONSABLE_APPRO, Acces.MAGASINIER,
                        Acces.DG, Acces.ADMIN)) {
                    throw new AccesRefuseException("L'onglet « À traiter » est réservé aux acteurs Approvisionnement.");
                }
                resultat = daRepo.findATraiter(
                        List.of(DemandeAchat.ETAT_A_TRAITER_ACHAT, DemandeAchat.ETAT_EN_COURS_ACHAT),
                        etatFiltre, qFiltre, pageable);
            }
            case "toutes" -> {
                if (Acces.aRole(su, Acces.ADMIN, Acces.DG,
                        Acces.RESPONSABLE_APPRO, Acces.ACHETEUR, Acces.MAGASINIER)) {
                    resultat = daRepo.findToutes(etatFiltre, qFiltre, pageable);
                } else {
                    Integer idUnite = resoudreUniteUtilisateur(su);
                    int uniteParam = idUnite == null ? -1 : idUnite;
                    resultat = postesValidables.isEmpty()
                            ? daRepo.findVisiblesSansPostes(su.getId(), uniteParam, etatFiltre, qFiltre, pageable)
                            : daRepo.findVisiblesParUtilisateur(su.getId(), postesValidables, uniteParam, etatFiltre, qFiltre, pageable);
                }
            }
            default -> throw new IllegalArgumentException("Onglet inconnu : " + onglet);
        }

        List<DemandeAchat> das = resultat.getContent();
        if (das.isEmpty()) {
            return new PageDto<>(List.of(), resultat.getNumber(), resultat.getSize(),
                    resultat.getTotalElements(), resultat.getTotalPages());
        }

        Map<Integer, List<DemandeAchatLigne>> lignesParDa = new HashMap<>();
        List<Integer> idsDa = das.stream().map(DemandeAchat::getId).toList();
        for (DemandeAchatLigne l : ligneRepo.findByIdDaIn(idsDa)) {
            lignesParDa.computeIfAbsent(l.getIdDa(), k -> new ArrayList<>()).add(l);
        }

        Map<Integer, String> nomsUnites = chargerNomsUnites();
        Map<Integer, String> nomsUsers = chargerNomsUsers(das.stream().map(DemandeAchat::getIdDemandeur).toList());
        Map<Integer, String> nomsPostes = chargerNomsPostes(
                das.stream().map(DemandeAchat::getIdPosteValideurN1).filter(x -> x != null).toList());

        List<DemandeAchatResumeDto> dtos = das.stream().map(da -> {
            List<DemandeAchatLigne> ls = lignesParDa.getOrDefault(da.getId(), List.of());
            BigDecimal montant = calculerMontantIndicatif(ls);
            boolean peutValider = DemandeAchat.ETAT_EN_VALIDATION_N1.equals(da.getEtat())
                    && da.getIdPosteValideurN1() != null
                    && !su.getId().equals(da.getIdDemandeur())
                    && postesValidables.contains(da.getIdPosteValideurN1());
            return new DemandeAchatResumeDto(
                    da.getId(),
                    da.getReference(),
                    da.getNature(),
                    da.getIdUniteEmettrice(),
                    nomsUnites.getOrDefault(da.getIdUniteEmettrice(), "Unité #" + da.getIdUniteEmettrice()),
                    da.getIdUniteImputation(),
                    nomsUnites.getOrDefault(da.getIdUniteImputation(), "Unité #" + da.getIdUniteImputation()),
                    da.getIdDemandeur(),
                    nomsUsers.getOrDefault(da.getIdDemandeur(), "Utilisateur #" + da.getIdDemandeur()),
                    da.getIdPosteValideurN1(),
                    da.getIdPosteValideurN1() == null ? null
                            : nomsPostes.getOrDefault(da.getIdPosteValideurN1(), "Poste #" + da.getIdPosteValideurN1()),
                    da.getIdDepotCible(),
                    libelleDepotSafe(da.getIdDepotCible()),
                    da.getDateSouhaitee(),
                    da.getJustification(),
                    da.getEtat(),
                    ls.size(),
                    montant,
                    da.getDateCreation(),
                    peutValider
            );
        }).toList();

        return new PageDto<>(dtos, resultat.getNumber(), resultat.getSize(),
                resultat.getTotalElements(), resultat.getTotalPages());
    }

    @Transactional(readOnly = true)
    public DemandeAchatFicheDto fiche(Integer id, SessionUser su) {
        exigerSession(su);
        DemandeAchat da = chargerDa(id);
        verifierDroitLecture(da, su);
        return construireFiche(da, su);
    }

    // =========================================================================
    // Contrat C5 (DemandeAchatPort)
    // =========================================================================

    @Override
    @Transactional(readOnly = true)
    public List<LigneDaAAcheterDto> lignesAAcheter(Integer idUniteImputation, Integer exercice, String natureBudget) {
        List<DemandeAchatLigne> lignes = ligneRepo.findLignesAAcheter();
        if (lignes.isEmpty()) return List.of();

        Set<Integer> idsDa = new LinkedHashSet<>();
        for (DemandeAchatLigne l : lignes) idsDa.add(l.getIdDa());
        Map<Integer, DemandeAchat> daParId = new HashMap<>();
        for (DemandeAchat da : daRepo.findAllById(idsDa)) {
            daParId.put(da.getId(), da);
        }

        List<LigneDaAAcheterDto> result = new ArrayList<>();
        Map<String, Boolean> cacheInvestValide = new HashMap<>();
        for (DemandeAchatLigne l : lignes) {
            DemandeAchat da = daParId.get(l.getIdDa());
            if (da == null) continue;
            if (DemandeAchat.ETAT_BROUILLON.equals(da.getEtat())
                    || DemandeAchat.ETAT_EN_VALIDATION_N1.equals(da.getEtat())
                    || DemandeAchat.ETAT_REFUSEE.equals(da.getEtat())
                    || DemandeAchat.ETAT_ANNULEE.equals(da.getEtat())) {
                continue;
            }
            if (idUniteImputation != null && !idUniteImputation.equals(da.getIdUniteImputation())) {
                continue;
            }
            int ex = da.getDateSouhaitee().getYear();
            if (exercice != null && exercice != ex) {
                continue;
            }
            ReferentielLookupPort.ArticleInfoDto art = lireArticleInfo(l.getIdArticle());
            boolean budgetInvestValide = false;
            if (art != null && "IMMOBILISATION".equalsIgnoreCase(art.categorie())) {
                String cle = da.getIdUniteImputation() + ":" + ex;
                budgetInvestValide = cacheInvestValide.computeIfAbsent(cle,
                        k -> existeBudgetInvestissementValide(da.getIdUniteImputation(), ex));
            }
            String nb = determinerNatureBudget(art, budgetInvestValide);
            if (natureBudget != null && !natureBudget.isBlank() && !natureBudget.trim().equalsIgnoreCase(nb)) {
                continue;
            }
            Integer idUnite = art != null ? art.idUniteBase() : l.getIdUnite();
            result.add(new LigneDaAAcheterDto(
                    l.getId(),
                    da.getId(),
                    da.getReference(),
                    da.getIdUniteImputation(),
                    ex,
                    nb,
                    l.getIdArticle(),
                    idUnite,
                    l.getQteAAcheter(),
                    l.getEtat()
            ));
        }
        return result;
    }

    @Override
    @Transactional(readOnly = true)
    public LigneDaAAcheterDto lireLigne(Integer idDaLigne) {
        DemandeAchatLigne l = ligneRepo.findById(idDaLigne)
                .orElseThrow(() -> new IllegalArgumentException("Ligne de DA introuvable : " + idDaLigne));
        DemandeAchat da = chargerDa(l.getIdDa());
        ReferentielLookupPort.ArticleInfoDto art = lireArticleInfo(l.getIdArticle());
        int ex = da.getDateSouhaitee().getYear();
        boolean budgetInvestValide = art != null && "IMMOBILISATION".equalsIgnoreCase(art.categorie())
                && existeBudgetInvestissementValide(da.getIdUniteImputation(), ex);
        String nb = determinerNatureBudget(art, budgetInvestValide);
        Integer idUnite = art != null ? art.idUniteBase() : l.getIdUnite();
        return new LigneDaAAcheterDto(
                l.getId(),
                da.getId(),
                da.getReference(),
                da.getIdUniteImputation(),
                da.getDateSouhaitee().getYear(),
                nb,
                l.getIdArticle(),
                idUnite,
                l.getQteAAcheter(),
                l.getEtat()
        );
    }

    @Override
    public void changerEtatLigne(Integer idDaLigne, String nouvelEtat, Integer idUser, String commentaire) {
        if (nouvelEtat == null || !ETATS_LIGNE_VALIDES.contains(nouvelEtat.trim().toUpperCase())) {
            throw new IllegalArgumentException("État de ligne de DA invalide : " + nouvelEtat);
        }
        String cible = nouvelEtat.trim().toUpperCase();
        DemandeAchatLigne l = ligneRepo.findById(idDaLigne)
                .orElseThrow(() -> new IllegalArgumentException("Ligne de DA introuvable : " + idDaLigne));
        DemandeAchat da = chargerDa(l.getIdDa());

        String etatAvant = l.getEtat();
        l.setEtat(cible);
        if (DemandeAchatLigne.ETAT_SERVIE_STOCK.equals(cible)) {
            l.setQteServieStock(l.getQteBaseDemandee());
            l.setQteAAcheter(BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP));
        } else if (DemandeAchatLigne.ETAT_ANNULEE.equals(cible)) {
            l.setQteAAcheter(BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP));
        } else if (DemandeAchatLigne.ETAT_A_ACHETER.equals(cible)
                && (l.getQteAAcheter() == null || l.getQteAAcheter().compareTo(BigDecimal.ZERO) <= 0)) {
            l.setQteAAcheter(l.getQteBaseDemandee().subtract(l.getQteServieStock())
                    .max(BigDecimal.ZERO).setScale(4, RoundingMode.HALF_UP));
        }
        ligneRepo.save(l);

        historiser(da.getId(), l.getId(), etatAvant, cible, "CHANGEMENT_ETAT_LIGNE",
                idUser, null, cleanOrNull(commentaire));

        String etatDaAvant = da.getEtat();
        String etatDaApres = recalculerEtatDa(da);
        if (!etatDaAvant.equals(etatDaApres)) {
            historiser(da.getId(), null, etatDaAvant, etatDaApres, "RECALCUL_ETAT",
                    idUser, null, cleanOrNull(commentaire));
        }
    }

    @Override
    public int confirmerReceptionsInternesEchues(int delaiJours) {
        LocalDateTime limite = LocalDateTime.now().minusDays(Math.max(0, delaiJours));
        List<DemandeAchat> echues = daRepo.findReceptionsInternesEchues(limite);
        LocalDateTime maintenant = LocalDateTime.now();
        for (DemandeAchat da : echues) {
            String etatAvant = da.getEtat();
            da.setDateReceptionInterne(maintenant);
            da.setEtat(DemandeAchat.ETAT_CLOTUREE);
            daRepo.save(da);
            historiser(da.getId(), null, etatAvant, DemandeAchat.ETAT_CLOTUREE,
                    "CONFIRMATION_AUTO", null, null,
                    "Confirmation automatique de réception interne après " + delaiJours + " jour(s).");
            notificationService.notifierModule(da.getIdDemandeur(), MODULE_APPRO, "DA_CLOTUREE",
                    "Votre demande d'achat " + da.getReference()
                            + " a été clôturée automatiquement (réception interne non confirmée sous "
                            + delaiJours + " jour(s)).",
                    "/appro/demandes/" + da.getId());
        }
        return echues.size();
    }

    // =========================================================================
    // Méthodes privées
    // =========================================================================

    private DemandeAchatFicheDto construireFiche(DemandeAchat da, SessionUser su) {
        List<DemandeAchatLigne> lignes = ligneRepo.findByIdDaOrderByIdAsc(da.getId());
        List<HistoDemandeAchat> histo = histoRepo.findByIdDaOrderByDateActionDescIdDesc(da.getId());

        Map<Integer, String> nomsUnites = chargerNomsUnites();
        Set<Integer> idsUsers = new LinkedHashSet<>();
        idsUsers.add(da.getIdDemandeur());
        for (HistoDemandeAchat h : histo) {
            if (h.getIdUser() != null) idsUsers.add(h.getIdUser());
        }
        Map<Integer, String> nomsUsers = chargerNomsUsers(idsUsers);

        String posteValideurN1 = null;
        if (da.getIdPosteValideurN1() != null) {
            posteValideurN1 = posteRepo.findById(da.getIdPosteValideurN1())
                    .map(Poste::getLibelle)
                    .orElse("Poste #" + da.getIdPosteValideurN1());
        }

        StockService stockService = stockServiceProvider.getIfAvailable();

        boolean peutModifier = DemandeAchat.ETAT_BROUILLON.equals(da.getEtat())
                && (su.getId().equals(da.getIdDemandeur()) || Acces.aRole(su, Acces.ADMIN));
        boolean peutSoumettre = peutModifier;
        boolean peutValiderN1 = DemandeAchat.ETAT_EN_VALIDATION_N1.equals(da.getEtat())
                && da.getIdPosteValideurN1() != null
                && !su.getId().equals(da.getIdDemandeur())
                && autorite.verifierTitulaireOuDelegue(da.getIdPosteValideurN1(), su.getId(), MODULE_APPRO).autorise();
        boolean peutRefuserN1 = peutValiderN1;

        boolean droitAnnulationRole = aDroitAnnulation(da, su);
        boolean aucuneLigneEngagee = lignes.stream().noneMatch(DemandeAchatService::ligneEngagee);
        boolean peutAnnuler = droitAnnulationRole
                && !ETATS_DA_NON_ANNULABLES.contains(da.getEtat())
                && aucuneLigneEngagee;

                boolean peutAnnulerLignesDa = aDroitAnnulationLigne(da, su)
                && !ETATS_DA_LIGNES_FIGEES.contains(da.getEtat());

        boolean droitServiceStockRole = Acces.aRole(su, Acces.ACHETEUR, Acces.RESPONSABLE_APPRO, Acces.MAGASINIER)
                && ETATS_DA_SERVICE_STOCK.contains(da.getEtat());
        boolean peutConfirmerReception = DemandeAchat.ETAT_SERVIE_STOCK.equals(da.getEtat())
                && da.getDateReceptionInterne() == null
                && (su.getId().equals(da.getIdDemandeur()) || Acces.aRole(su, Acces.ADMIN));

        List<DemandeAchatFicheDto.LigneDto> ligneDtos = lignes.stream().map(l -> {
            ReferentielLookupPort.ArticleInfoDto art = lireArticleInfo(l.getIdArticle());
            String sku = art != null ? art.sku() : "ART-" + l.getIdArticle();
            String libArt = art != null ? art.libelle() : "Article #" + l.getIdArticle();
            String catArt = art != null ? art.categorie() : null;
            Integer idUniteBase = art != null ? art.idUniteBase() : l.getIdUnite();
            String libUnite = libelleUniteSafe(l.getIdUnite());
            String libUniteBase = libelleUniteSafe(idUniteBase);

            BigDecimal stockPhys = null;
            BigDecimal stockRes = null;
            BigDecimal stockNet = null;
            BigDecimal stockNetCible = null;
            if (art != null && art.estStockable()) {
                // RG-DA-05 : la priorité au stock se juge tous dépôts actifs confondus
                BigDecimal[] totaux = sommesStockTousDepots(l.getIdArticle());
                stockPhys = totaux[0];
                stockRes = totaux[1];
                stockNet = totaux[2];
                stockNetCible = netDepotCible(stockService, l.getIdArticle(), da.getIdDepotCible());
            }

            boolean peutAnnulerLigne = peutAnnulerLignesDa
                    && !DemandeAchatLigne.ETAT_COMMANDEE.equals(l.getEtat())
                    && !DemandeAchatLigne.ETAT_EN_CONSULTATION.equals(l.getEtat())
                    && !DemandeAchatLigne.ETAT_SERVIE_STOCK.equals(l.getEtat())
                    && !DemandeAchatLigne.ETAT_ANNULEE.equals(l.getEtat());

            BigDecimal qteServie = l.getQteServieStock() == null ? ZERO_4 : l.getQteServieStock();
            boolean peutServirStock = droitServiceStockRole
                    && art != null && art.estStockable()
                    && ETATS_LIGNE_SERVICE_STOCK.contains(l.getEtat())
                    && l.getQteBaseDemandee().subtract(qteServie).compareTo(BigDecimal.ZERO) > 0;

            return new DemandeAchatFicheDto.LigneDto(
                    l.getId(),
                    l.getIdArticle(),
                    sku,
                    libArt,
                    catArt,
                    l.getIdUnite(),
                    libUnite,
                    idUniteBase,
                    libUniteBase,
                    l.getQteDemandee(),
                    l.getQteBaseDemandee(),
                    l.getQteServieStock(),
                    l.getQteAAcheter(),
                    l.getPrixIndicatif(),
                    l.getEtat(),
                    l.getCommentaire(),
                    stockPhys,
                    stockRes,
                    stockNet,
                    stockNetCible,
                    peutAnnulerLigne,
                    peutServirStock
            );
        }).toList();

        List<DemandeAchatFicheDto.HistoDto> histoDtos = histo.stream().map(h -> new DemandeAchatFicheDto.HistoDto(
                h.getId(),
                h.getIdLigne(),
                h.getEtatAvant(),
                h.getEtatApres(),
                h.getAction(),
                h.getIdUser(),
                h.getIdUser() == null ? "Système" : nomsUsers.getOrDefault(h.getIdUser(), "Utilisateur #" + h.getIdUser()),
                h.getMentionDelegation(),
                h.getCommentaire(),
                h.getDateAction()
        )).toList();

        return new DemandeAchatFicheDto(
                da.getId(),
                da.getReference(),
                da.getNature(),
                da.getIdUniteEmettrice(),
                nomsUnites.getOrDefault(da.getIdUniteEmettrice(), "Unité #" + da.getIdUniteEmettrice()),
                da.getIdUniteImputation(),
                nomsUnites.getOrDefault(da.getIdUniteImputation(), "Unité #" + da.getIdUniteImputation()),
                da.getIdDemandeur(),
                nomsUsers.getOrDefault(da.getIdDemandeur(), "Utilisateur #" + da.getIdDemandeur()),
                da.getIdPosteValideurN1(),
                posteValideurN1,
                da.getIdDepotCible(),
                libelleDepotSafe(da.getIdDepotCible()),
                da.getDateSouhaitee(),
                da.getJustification(),
                da.getEtat(),
                da.getMotifRefusAnnulation(),
                da.getDateServieStock(),
                da.getDateReceptionInterne(),
                da.getDateCreation(),
                da.getVersion(),
                calculerMontantIndicatif(lignes),
                ligneDtos,
                histoDtos,
                new DemandeAchatFicheDto.ActionsDto(
                        peutModifier, peutSoumettre, peutValiderN1, peutRefuserN1, peutAnnuler, peutConfirmerReception)
        );
    }

    /** Une DA Matière première n'achète que des biens : un service passe par une DA hors matière première. */
    private static void exigerArticleCompatibleNature(ReferentielLookupPort.ArticleInfoDto art, String nature) {
        if (art.estService() && DemandeAchat.NATURE_MATIERE_PREMIERE.equals(nature)) {
            throw new IllegalArgumentException("Le service " + art.sku() + " ne peut pas figurer dans une demande "
                    + "Matière première : faites une demande hors matière première.");
        }
    }

    private void enregistrerLignes(Integer idDa, String nature, List<DemandeAchatRequest.LigneRequest> reqLignes) {
        LocalDate aujourdHui = LocalDate.now();
        List<DemandeAchatLigne> aSauver = new ArrayList<>();
        for (DemandeAchatRequest.LigneRequest lr : reqLignes) {
            if (lr == null || lr.idArticle() == null) {
                throw new IllegalArgumentException("Chaque ligne doit désigner un article.");
            }
            ReferentielLookupPort.ArticleInfoDto art = lireArticleInfo(lr.idArticle());
            if (art == null || !art.actif()) {
                throw new IllegalArgumentException("Article introuvable ou inactif : #" + lr.idArticle());
            }
            exigerArticleCompatibleNature(art, nature);
            if (lr.qteDemandee() == null || lr.qteDemandee().compareTo(BigDecimal.ZERO) <= 0) {
                throw new IllegalArgumentException("La quantité demandée doit être strictement positive.");
            }
            Integer idUnite = lr.idUnite() != null ? lr.idUnite() : art.idUniteBase();
            BigDecimal qteDemandee = lr.qteDemandee().setScale(4, RoundingMode.HALF_UP);
            BigDecimal facteur = resoudreFacteurConversion(art, idUnite);
            BigDecimal qteBase = qteDemandee.multiply(facteur).setScale(4, RoundingMode.HALF_UP);
            if (qteBase.compareTo(BigDecimal.ZERO) <= 0) {
                throw new IllegalArgumentException("La quantité en unité de base doit être strictement positive.");
            }

            BigDecimal prix = lr.prixIndicatif();
            if (prix != null) {
                if (prix.compareTo(BigDecimal.ZERO) < 0) {
                    throw new IllegalArgumentException("Le prix indicatif ne peut pas être négatif.");
                }
                prix = prix.setScale(2, RoundingMode.HALF_UP);
            } else {
                BigDecimal tarif = lirePrixIndicatifActif(art.id(), idUnite, aujourdHui);
                if (tarif != null) {
                    prix = tarif.setScale(2, RoundingMode.HALF_UP);
                }
            }

            DemandeAchatLigne l = new DemandeAchatLigne();
            l.setIdDa(idDa);
            l.setIdArticle(art.id());
            l.setIdUnite(idUnite);
            l.setQteDemandee(qteDemandee);
            l.setQteBaseDemandee(qteBase);
            l.setQteServieStock(BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP));
            l.setQteAAcheter(BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP));
            l.setPrixIndicatif(prix);
            l.setEtat(DemandeAchatLigne.ETAT_A_TRAITER);
            l.setCommentaire(cleanOrNull(lr.commentaire()));
            aSauver.add(l);
        }
        ligneRepo.saveAll(aSauver);
    }

    /** Ligne commandée, en consultation active ou ayant déjà donné lieu à une sortie de stock (même partielle) : la DA n'est plus annulable en bloc. */
    private static boolean ligneEngagee(DemandeAchatLigne l) {
        return DemandeAchatLigne.ETAT_COMMANDEE.equals(l.getEtat())
                || DemandeAchatLigne.ETAT_EN_CONSULTATION.equals(l.getEtat())
                || DemandeAchatLigne.ETAT_SERVIE_STOCK.equals(l.getEtat())
                || (l.getQteServieStock() != null && l.getQteServieStock().compareTo(BigDecimal.ZERO) > 0);
    }

    /**
     * RG-DA-05 : lors de l'arrivée au Service Achat, toute ligne stockable disposant d'un stock net > 0
     * reste à l'état A_TRAITER (qte_a_acheter = 0) pour imposer l'arbitrage/service sur stock avant toute
     * consultation. Les services (non stockables) et articles à stock disponible nul passent en A_ACHETER.
     */
    private void initialiserLignesPourTraitementAchat(List<DemandeAchatLigne> lignes) {
        for (DemandeAchatLigne l : lignes) {
            if (DemandeAchatLigne.ETAT_ANNULEE.equals(l.getEtat())) continue;
            ReferentielLookupPort.ArticleInfoDto art = lireArticleInfo(l.getIdArticle());
            BigDecimal stockNetTotal = (art != null && art.estStockable())
                    ? stockNetTotalTousDepots(l.getIdArticle())
                    : BigDecimal.ZERO;
            if (art != null && art.estStockable() && stockNetTotal.compareTo(BigDecimal.ZERO) > 0) {
                l.setEtat(DemandeAchatLigne.ETAT_A_TRAITER);
                l.setQteAAcheter(ZERO_4);
            } else {
                l.setEtat(DemandeAchatLigne.ETAT_A_ACHETER);
                BigDecimal reste = l.getQteBaseDemandee()
                        .subtract(l.getQteServieStock() == null ? BigDecimal.ZERO : l.getQteServieStock())
                        .max(BigDecimal.ZERO)
                        .setScale(4, RoundingMode.HALF_UP);
                l.setQteAAcheter(reste);
            }
        }
        ligneRepo.saveAll(lignes);
    }

    private BigDecimal stockNetTotalTousDepots(Integer idArticle) {
        return sommesStockTousDepots(idArticle)[2];
    }

    private BigDecimal[] sommesStockTousDepots(Integer idArticle) {
        if (idArticle == null) return new BigDecimal[]{ZERO_4, ZERO_4, ZERO_4};
        return jdbc.query("""
                SELECT
                    COALESCE(SUM(s.quantite), 0) AS phys,
                    COALESCE(SUM(s.qte_reservee), 0) AS res
                FROM stock_solde s
                JOIN emplacement e ON e.id = s.id_emplacement
                JOIN depot d ON d.id = e.id_depot
                WHERE s.id_article = ? AND e.type = 'DISPONIBLE' AND e.actif = true AND d.actif = true
                """, rs -> {
            if (!rs.next()) return new BigDecimal[]{ZERO_4, ZERO_4, ZERO_4};
            BigDecimal phys = rs.getBigDecimal("phys").setScale(4, RoundingMode.HALF_UP);
            BigDecimal res = rs.getBigDecimal("res").setScale(4, RoundingMode.HALF_UP);
            BigDecimal net = phys.subtract(res).max(BigDecimal.ZERO).setScale(4, RoundingMode.HALF_UP);
            return new BigDecimal[]{phys, res, net};
        }, idArticle);
    }

    private void notifierServiceAchat(String type, String message, String lien) {
        notificationService.notifierRoleModule(Acces.ACHETEUR, MODULE_APPRO, type, message, lien);
        notificationService.notifierRoleModule(Acces.RESPONSABLE_APPRO, MODULE_APPRO, type, message, lien);
    }

    private void historiser(Integer idDa, Integer idLigne, String etatAvant, String etatApres,
                            String action, Integer idUser, String mentionDelegation, String commentaire) {
        HistoDemandeAchat h = new HistoDemandeAchat();
        h.setIdDa(idDa);
        h.setIdLigne(idLigne);
        h.setEtatAvant(etatAvant);
        h.setEtatApres(etatApres);
        h.setAction(action);
        h.setIdUser(idUser);
        h.setMentionDelegation(mentionDelegation);
        h.setCommentaire(commentaire);
        h.setDateAction(LocalDateTime.now());
        histoRepo.save(h);
        // Règle d'or 11 : chaque changement d'état est aussi tracé dans histo_etat (socle C1)
        if (etatApres != null && !Objects.equals(etatAvant, etatApres)) {
            histoEtatService.tracer(idLigne == null ? TYPE_ENTITE_DA : TYPE_ENTITE_DA_LIGNE,
                    idLigne == null ? idDa : idLigne, etatAvant, etatApres, idUser, mentionDelegation,
                    commentaire == null ? action : action + " — " + commentaire);
        }
    }

    private BigDecimal netDepotCible(StockService stockService, Integer idArticle, Integer idDepotCible) {
        if (stockService == null || idDepotCible == null) return null;
        try {
            StockService.StockDisponibleDto sd = stockService.getStockNetDisponible(idArticle, idDepotCible);
            return sd == null ? ZERO_4 : sd.netDisponible();
        } catch (RuntimeException depotNonInitialise) {
            return ZERO_4;
        }
    }

    private Integer depotDeLEmplacement(Integer idEmplacement) {
        if (idEmplacement == null) return null;
        List<Integer> r = jdbc.queryForList("SELECT id_depot FROM emplacement WHERE id = ?", Integer.class, idEmplacement);
        return r.isEmpty() ? null : r.get(0);
    }

    private Integer emplacementDisponibleDuDepot(Integer idDepot) {
        List<Integer> r = jdbc.queryForList(
                "SELECT id FROM emplacement WHERE id_depot = ? AND type = 'DISPONIBLE' AND actif = true ORDER BY id LIMIT 1",
                Integer.class, idDepot);
        return r.isEmpty() ? null : r.get(0);
    }

    private DemandeAchat chargerDa(Integer id) {
        return daRepo.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Demande d'achat introuvable : " + id));
    }

    private void exigerSession(SessionUser su) {
        if (su == null || su.getId() == null) {
            throw new AccesRefuseException("Utilisateur non connecté.");
        }
    }

    private String normaliserNature(String nature) {
        if (nature == null || nature.isBlank()) {
            throw new IllegalArgumentException("La nature de la demande d'achat est obligatoire.");
        }
        String n = nature.trim().toUpperCase();
        if (!DemandeAchat.NATURE_MATIERE_PREMIERE.equals(n)
                && !DemandeAchat.NATURE_HORS_MATIERE_PREMIERE.equals(n)) {
            throw new IllegalArgumentException("Nature de DA invalide : " + nature);
        }
        return n;
    }

    private void verifierDroitNature(String nature, SessionUser su) {
        if (DemandeAchat.NATURE_MATIERE_PREMIERE.equals(nature)
                && !Acces.aRole(su, Acces.ACHETEUR, Acces.RESPONSABLE_APPRO)) {
            throw new AccesRefuseException(
                    "Les demandes d'achat de nature MATIERE_PREMIERE sont réservées aux rôles Acheteur et ResponsableAppro.");
        }
    }

    /** RG-DA-12 : seuls Service Achat (Acheteur, ResponsableAppro) et DG peuvent imputer sur une autre unité. */
    private boolean peutChoisirImputation(SessionUser su) {
        return Acces.aRole(su, Acces.ACHETEUR, Acces.RESPONSABLE_APPRO, Acces.DG);
    }

    /** Renvoie l'imputation demandée si autorisée, sinon impose l'unité émettrice (403 si autre unité). */
    private Integer imposerImputation(Integer idDemande, Integer idUniteEmettrice, SessionUser su) {
        if (peutChoisirImputation(su)) return idDemande;
        if (idDemande != null && !idDemande.equals(idUniteEmettrice)) {
            throw new AccesRefuseException(
                    "Vous ne pouvez faire une demande d'achat que pour votre propre unité.");
        }
        return idUniteEmettrice;
    }

    private void validerEnteteBrouillon(DemandeAchatRequest req) {
        if (req.dateSouhaitee() == null) {
            throw new IllegalArgumentException("La date souhaitée est obligatoire.");
        }
        if (req.justification() == null || req.justification().isBlank()) {
            throw new IllegalArgumentException("La justification est obligatoire.");
        }
    }

    private Integer resoudreUniteUtilisateur(SessionUser su) {
        if (su.getIdEmploye() == null) return null;
        List<Affectation> affs = affectationRepo.findEnCoursParEmploye(su.getIdEmploye());
        if (affs.isEmpty() || affs.get(0).getPoste() == null || affs.get(0).getPoste().getUniteOrga() == null) {
            return null;
        }
        return affs.get(0).getPoste().getUniteOrga().getId();
    }

    private Integer resoudreUniteImputation(Integer idDemande, Integer idUniteEmettrice, String nature) {
        Integer cible = idDemande;
        if (cible == null) {
            if (DemandeAchat.NATURE_MATIERE_PREMIERE.equals(nature)) {
                throw new IllegalArgumentException(
                        "L'unité d'imputation (consommatrice) est obligatoire pour une demande Matière première.");
            }
            cible = idUniteEmettrice;
        }
        if (cible == null || !uniteRepo.existsById(cible)) {
            throw new IllegalArgumentException("Unité d'imputation introuvable : " + cible);
        }
        return cible;
    }

    /** Charge la DA et vérifie que l'utilisateur peut la consulter (mêmes règles que la fiche). */
    @Transactional(readOnly = true)
    public DemandeAchat chargerPourLecture(Integer idDa, SessionUser su) {
        exigerSession(su);
        DemandeAchat da = chargerDa(idDa);
        verifierDroitLecture(da, su);
        return da;
    }

    /**
     * Défaut signalé puis article réintégré : la quantité rapportée n'est plus « servie », le besoin est rouvert.
     * Une ligne SERVIE_STOCK repasse A_TRAITER (re-servir sur stock ou racheter) ; la DA perd sa confirmation
     * de réception interne, que le demandeur redonnera une fois re-servi.
     */
    public void reouvrirBesoinApresDefaut(Integer idLigne, BigDecimal qteBase, Integer idUser, String refSignalement) {
        DemandeAchatLigne ligne = ligneRepo.findByIdPourMiseAJour(idLigne)
                .orElseThrow(() -> new IllegalArgumentException("Ligne de DA introuvable : " + idLigne));
        BigDecimal servie = ligne.getQteServieStock() == null ? ZERO_4 : ligne.getQteServieStock();
        if (qteBase.compareTo(servie) > 0) {
            throw new IllegalStateException("La quantité réintégrée dépasse la quantité servie sur la ligne.");
        }
        String etatLigneAvant = ligne.getEtat();
        ligne.setQteServieStock(servie.subtract(qteBase).setScale(4, RoundingMode.HALF_UP));
        if (DemandeAchatLigne.ETAT_SERVIE_STOCK.equals(etatLigneAvant)) {
            ligne.setEtat(DemandeAchatLigne.ETAT_A_TRAITER);
            ligne.setQteAAcheter(ZERO_4);
        }
        ligneRepo.save(ligne);

        DemandeAchat da = chargerDa(ligne.getIdDa());
        String etatDaAvant = da.getEtat();
        da.setDateReceptionInterne(null);
        daRepo.save(da);
        String etatDaApres = recalculerEtatDa(da);
        historiser(da.getId(), ligne.getId(), etatLigneAvant, ligne.getEtat(), "DEFAUT_REINTEGRE", idUser, null,
                "Défaut " + refSignalement + " : " + qteBase.stripTrailingZeros().toPlainString()
                        + " réintégré(s) en quarantaine, besoin rouvert.");
        if (!Objects.equals(etatDaAvant, etatDaApres)) {
            historiser(da.getId(), null, etatDaAvant, etatDaApres, "DEFAUT_REINTEGRE", idUser, null,
                    "Besoin rouvert après le défaut " + refSignalement + ".");
        }
    }

    private void verifierDroitLecture(DemandeAchat da, SessionUser su) {
        if (su.getId().equals(da.getIdDemandeur())) return;
        if (Acces.aRole(su, Acces.ADMIN, Acces.DG, Acces.FINANCE,
                Acces.RESPONSABLE_APPRO, Acces.ACHETEUR, Acces.MAGASINIER, Acces.CONTROLEUR_QUALITE)) {
            return;
        }
        if (da.getIdPosteValideurN1() != null && postesValidablesAppro(su).contains(da.getIdPosteValideurN1())) {
            return;
        }
        if (!DemandeAchat.ETAT_BROUILLON.equals(da.getEtat())
                && Objects.equals(resoudreUniteUtilisateur(su), da.getIdUniteEmettrice())) {
            return;
        }
        throw new AccesRefuseException("Vous n'êtes pas autorisé à consulter cette demande d'achat.");
    }

    private boolean aDroitAnnulation(DemandeAchat da, SessionUser su) {
        return su.getId().equals(da.getIdDemandeur())
                || Acces.aRole(su, Acces.ACHETEUR, Acces.RESPONSABLE_APPRO, Acces.DG, Acces.ADMIN);
    }

    private void verifierDroitAnnulation(DemandeAchat da, SessionUser su) {
        if (!aDroitAnnulation(da, su)) {
            throw new AccesRefuseException("Vous n'êtes pas autorisé à annuler cette demande d'achat.");
        }
    }

    private Set<Integer> postesValidablesAppro(SessionUser su) {
        Set<Integer> postes = new LinkedHashSet<>();
        if (su.getIdEmploye() != null) {
            for (Affectation a : affectationRepo.findEnCoursParEmploye(su.getIdEmploye())) {
                if (a.getPoste() != null) postes.add(a.getPoste().getId());
            }
        }
        User u = userRepo.findById(su.getId()).orElse(null);
        if (u != null) {
            LocalDate j = LocalDate.now();
            List<Delegation> delegations = delegationRepo
                    .findByUserDelegueAndDateDebutLessThanEqualAndDateFinGreaterThanEqual(u, j, j);
            for (Delegation d : delegations) {
                if (!d.couvre(MODULE_APPRO)) continue;
                User delegant = d.getUserDelegant();
                if (delegant != null && delegant.getIdEmploye() != null) {
                    for (Affectation a : affectationRepo.findEnCoursParEmploye(delegant.getIdEmploye())) {
                        if (a.getPoste() != null) postes.add(a.getPoste().getId());
                    }
                }
            }
        }
        return postes;
    }

    private boolean existeBudgetInvestissementValide(Integer idUniteImputation, int exercice) {
        if (idUniteImputation == null) return false;
        BudgetApproPort bp = budgetApproProvider.getIfAvailable();
        if (bp == null) return false;
        BudgetApproPort.SituationBudgetDto sit = bp.situationAppro(idUniteImputation, exercice, NATURE_BUDGET_INVEST);
        return sit != null && sit.budgetExistant() && NATURE_BUDGET_INVEST.equals(sit.natureRetenue());
    }

    private String determinerNatureBudget(ReferentielLookupPort.ArticleInfoDto art, boolean budgetInvestValide) {
        if (art != null && "IMMOBILISATION".equalsIgnoreCase(art.categorie()) && budgetInvestValide) {
            return NATURE_BUDGET_INVEST;
        }
        return NATURE_BUDGET_APPRO;
    }

    private ReferentielLookupPort.ArticleInfoDto lireArticleInfo(Integer idArticle) {
        if (idArticle == null) return null;
        ReferentielLookupPort ref = referentielProvider.getIfAvailable();
        if (ref != null) {
            return ref.lireArticle(idArticle);
        }
        List<ReferentielLookupPort.ArticleInfoDto> rows = jdbc.query("""
                SELECT id, sku, libelle, categorie, id_unite_base, taux_tva, valorisation,
                       tracabilite, est_stockable, actif, type_article
                FROM article WHERE id = ?
                """, (rs, i) -> new ReferentielLookupPort.ArticleInfoDto(
                rs.getInt("id"),
                rs.getString("sku"),
                rs.getString("libelle"),
                rs.getString("categorie"),
                rs.getInt("id_unite_base"),
                rs.getBigDecimal("taux_tva"),
                rs.getString("valorisation"),
                rs.getString("tracabilite"),
                rs.getBoolean("est_stockable"),
                rs.getBoolean("actif"),
                rs.getString("type_article")
        ), idArticle);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private BigDecimal resoudreFacteurConversion(ReferentielLookupPort.ArticleInfoDto art, Integer idUnite) {
        if (idUnite.equals(art.idUniteBase())) {
            return BigDecimal.ONE;
        }
        ReferentielLookupPort ref = referentielProvider.getIfAvailable();
        BigDecimal facteur = null;
        if (ref != null) {
            facteur = ref.facteurConversion(art.id(), idUnite);
        } else {
            List<BigDecimal> rows = jdbc.query(
                    "SELECT facteur FROM article_conversion WHERE id_article = ? AND id_unite = ?",
                    (rs, i) -> rs.getBigDecimal("facteur"),
                    art.id(), idUnite);
            if (!rows.isEmpty()) facteur = rows.get(0);
        }
        if (facteur == null || facteur.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException(
                    "Aucun facteur de conversion valide trouvé pour l'article " + art.sku() + " et l'unité #" + idUnite + ".");
        }
        return facteur;
    }

    private BigDecimal lirePrixIndicatifActif(Integer idArticle, Integer idUnite, LocalDate date) {
        ReferentielLookupPort ref = referentielProvider.getIfAvailable();
        if (ref != null) {
            return ref.prixIndicatifActif(idArticle, idUnite, date);
        }
        List<BigDecimal> rows = jdbc.query("""
                SELECT MIN(prix_ht) AS prix
                FROM tarif_fournisseur
                WHERE id_article = ? AND id_unite = ?
                  AND date_debut <= ? AND (date_fin IS NULL OR date_fin >= ?)
                """, (rs, i) -> rs.getBigDecimal("prix"), idArticle, idUnite, date, date);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private String libelleUniteSafe(Integer idUnite) {
        if (idUnite == null) return null;
        ReferentielLookupPort ref = referentielProvider.getIfAvailable();
        if (ref != null) {
            try {
                String lib = ref.libelleUnite(idUnite);
                if (lib != null) return lib;
            } catch (RuntimeException ignored) { }
        }
        List<String> rows = jdbc.query("SELECT libelle FROM unite_mesure WHERE id = ?",
                (rs, i) -> rs.getString("libelle"), idUnite);
        return rows.isEmpty() ? "Unité #" + idUnite : rows.get(0);
    }

    private String libelleDepotSafe(Integer idDepot) {
        if (idDepot == null) return null;
        ReferentielLookupPort ref = referentielProvider.getIfAvailable();
        if (ref != null) {
            try {
                String lib = ref.libelleDepot(idDepot);
                if (lib != null) return lib;
            } catch (RuntimeException ignored) { }
        }
        List<String> rows = jdbc.query("SELECT libelle FROM depot WHERE id = ?",
                (rs, i) -> rs.getString("libelle"), idDepot);
        return rows.isEmpty() ? "Dépôt #" + idDepot : rows.get(0);
    }

    private Map<Integer, String> chargerNomsUnites() {
        Map<Integer, String> map = new LinkedHashMap<>();
        for (UniteOrga u : uniteRepo.findAll()) {
            map.put(u.getId(), u.getLibelle());
        }
        return map;
    }

    private Map<Integer, String> chargerNomsUsers(Iterable<Integer> ids) {
        Map<Integer, String> map = new HashMap<>();
        for (User u : userRepo.findAllById(ids)) {
            map.put(u.getId(), u.getNomComplet() != null && !u.getNomComplet().isBlank() ? u.getNomComplet() : u.getLogin());
        }
        return map;
    }

    private Map<Integer, String> chargerNomsPostes(List<Integer> ids) {
        if (ids.isEmpty()) return Collections.emptyMap();
        Map<Integer, String> map = new HashMap<>();
        for (Poste p : posteRepo.findAllById(ids)) {
            map.put(p.getId(), p.getLibelle());
        }
        return map;
    }

    private BigDecimal calculerMontantIndicatif(List<DemandeAchatLigne> lignes) {
        BigDecimal total = BigDecimal.ZERO;
        for (DemandeAchatLigne l : lignes) {
            if (DemandeAchatLigne.ETAT_ANNULEE.equals(l.getEtat())) continue;
            if (l.getPrixIndicatif() != null && l.getQteDemandee() != null) {
                total = total.add(l.getPrixIndicatif().multiply(l.getQteDemandee()));
            }
        }
        return total.setScale(2, RoundingMode.HALF_UP);
    }

    private static String cleanOrNull(String s) {
        return (s == null || s.isBlank()) ? null : s.trim();
    }
}
