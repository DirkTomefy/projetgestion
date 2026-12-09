package s5.itu.projetgestion.service.finance;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import s5.itu.projetgestion.dto.auth.SessionUser;
import s5.itu.projetgestion.dto.finance.BudgetDto;
import s5.itu.projetgestion.dto.finance.BudgetRequest;
import s5.itu.projetgestion.err.AccesRefuseException;
import s5.itu.projetgestion.model.auth.User;
import s5.itu.projetgestion.model.finance.BudgetUnite;
import s5.itu.projetgestion.repository.auth.UserRepository;
import s5.itu.projetgestion.repository.finance.BudgetUniteRepository;
import s5.itu.projetgestion.repository.organisation.UniteOrgaRepository;
import s5.itu.projetgestion.repository.reporting.IndicateurRepository;
import s5.itu.projetgestion.service.approvisionnement.port.BudgetApproPort;
import s5.itu.projetgestion.service.approvisionnement.port.EngagementAchatPort;
import s5.itu.projetgestion.service.notification.NotificationService;

/**
 * Budgets annuels des unités par nature (RH, APPROVISIONNEMENT, INVESTISSEMENT).
 * La Finance propose, le DG valide (ou saisit directement).
 * Seul le montant validé sert au contrôle budgétaire.
 */
@Service
@Transactional
public class BudgetService implements BudgetApproPort {

    private static final BigDecimal DOUZE = BigDecimal.valueOf(12);
    private static final Set<String> NATURES = Set.of(
            BudgetUnite.NATURE_RH, BudgetUnite.NATURE_APPRO, BudgetUnite.NATURE_INVEST
    );

    private final BudgetUniteRepository budgetRepo;
    private final UniteOrgaRepository uniteRepo;
    private final IndicateurRepository indicateurs;
    private final UserRepository userRepo;
    private final NotificationService notificationService;
    private final ObjectProvider<EngagementAchatPort> engagementAchatPort;

    public BudgetService(BudgetUniteRepository budgetRepo, UniteOrgaRepository uniteRepo, IndicateurRepository indicateurs,
                         UserRepository userRepo, NotificationService notificationService,
                         ObjectProvider<EngagementAchatPort> engagementAchatPort) {
        this.budgetRepo = budgetRepo;
        this.uniteRepo = uniteRepo;
        this.indicateurs = indicateurs;
        this.userRepo = userRepo;
        this.notificationService = notificationService;
        this.engagementAchatPort = engagementAchatPort;
    }

    @Transactional(readOnly = true)
    public List<BudgetDto> lister(Integer exercice) {
        return lister(exercice, null);
    }

    @Transactional(readOnly = true)
    public List<BudgetDto> lister(Integer exercice, String nature) {
        int annee = exercice == null ? LocalDate.now().getYear() : exercice;
        String filtre = (nature == null || nature.isBlank()) ? "" : nature.trim().toUpperCase(Locale.ROOT);
        Map<Integer, IndicateurRepository.LigneUnite> parUnite = indicateurs.parUnite(annee).stream()
                .collect(Collectors.toMap(IndicateurRepository.LigneUnite::getIdUnite, Function.identity()));
        return budgetRepo.rechercher(annee, filtre).stream()
                .map(b -> toDto(b, parUnite.get(b.getUniteOrga().getId())))
                .toList();
    }

    /** Budget RH validé de l'unité pour l'exercice, s'il existe (RG-BUD-01). */
    @Transactional(readOnly = true)
    public BigDecimal budget(Integer idUnite, int exercice) {
        return budgetParNature(idUnite, exercice, BudgetUnite.NATURE_RH);
    }

    @Transactional(readOnly = true)
    public BigDecimal budgetParNature(Integer idUnite, int exercice, String nature) {
        return budgetRepo.findByUniteOrgaIdAndExerciceAndNature(idUnite, exercice, nature)
                .map(BudgetUnite::getMontant)
                .map(v -> BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP))
                .orElse(null);
    }

    /** Contrat C1 : situation budgétaire APPROVISIONNEMENT / INVESTISSEMENT (RG-ENG-03, RG-ENG-04). */
    @Override
    @Transactional(readOnly = true)
    public SituationBudgetDto situationAppro(Integer idUnite, int exercice, String natureBudget) {
        String nature = (natureBudget == null || natureBudget.isBlank())
                ? BudgetUnite.NATURE_APPRO : natureBudget.trim().toUpperCase(Locale.ROOT);
        BigDecimal budgetValide = budgetParNature(idUnite, exercice, nature);
        String natureRetenue = nature;
        if (budgetValide == null && BudgetUnite.NATURE_INVEST.equals(nature)) {
            budgetValide = budgetParNature(idUnite, exercice, BudgetUnite.NATURE_APPRO);
            if (budgetValide != null) natureRetenue = BudgetUnite.NATURE_APPRO;
        }
        BigDecimal engage = montantEngageAppro(idUnite, exercice, natureRetenue);
        BigDecimal disponible = budgetValide == null ? null : budgetValide.subtract(engage).setScale(2, RoundingMode.HALF_UP);
        return new SituationBudgetDto(budgetValide, engage, disponible, budgetValide != null, natureRetenue);
    }

    /**
     * Engagements RH d'une unité pour un exercice : budget RH validé, masse salariale annuelle des contrats en cours
     * et coût des besoins en cours (validation ou recrutement), sans le besoin examiné (coutExclu).
     */
    @Transactional(readOnly = true)
    public Engagement engagement(Integer idUnite, int exercice, BigDecimal coutExclu) {
        BigDecimal budget = budget(idUnite, exercice);
        IndicateurRepository.LigneUnite l = indicateurs.parUnite(exercice).stream()
                .filter(x -> x.getIdUnite().equals(idUnite)).findFirst().orElse(null);
        BigDecimal masse = l == null ? BigDecimal.ZERO : l.getMasseMensuelle().multiply(DOUZE);
        BigDecimal besoins = l == null ? BigDecimal.ZERO : l.getBesoinsEnCours();
        if (coutExclu != null) besoins = besoins.subtract(coutExclu).max(BigDecimal.ZERO);
        BigDecimal disponible = budget == null ? null : budget.subtract(masse).subtract(besoins);
        return new Engagement(budget, masse, besoins, disponible);
    }

    public record Engagement(BigDecimal budget, BigDecimal masseSalariale, BigDecimal autresBesoins, BigDecimal disponible) { }

    @Transactional(readOnly = true)
    public long aValider() {
        return budgetRepo.countByStatut(BudgetUnite.A_VALIDER);
    }

    /**
     * Saisie d'un budget. Par le DG : montant validé tout de suite. Par la Finance (ou l'administrateur) :
     * montant proposé, à valider par le DG ; un montant déjà validé reste appliqué en attendant.
     */
    public BudgetDto enregistrer(Integer id, BudgetRequest req, SessionUser su) {
        if (req == null || req.idUnite() == null || req.exercice() == null || req.montant() == null)
            throw new IllegalArgumentException("L'unité, l'exercice et le montant sont obligatoires.");
        if (req.montant().signum() < 0) throw new IllegalArgumentException("Le montant ne peut pas être négatif.");
        if (req.exercice() < 2000 || req.exercice() > 2100) throw new IllegalArgumentException("Exercice invalide.");
        String nature = req.natureEffective();
        if (!NATURES.contains(nature)) throw new IllegalArgumentException("Nature de budget invalide : " + nature);

        BudgetUnite b = id == null ? new BudgetUnite() : trouver(id);
        budgetRepo.findByUniteOrgaIdAndExerciceAndNature(req.idUnite(), req.exercice(), nature)
                .filter(x -> !x.getId().equals(b.getId()))
                .ifPresent(x -> { throw new IllegalArgumentException(
                        "Cette unité a déjà un budget " + nature + " pour l'exercice " + req.exercice() + "."); });
        if (b.getId() != null && b.getMontant() != null
                && (!b.getUniteOrga().getId().equals(req.idUnite())
                    || !b.getExercice().equals(req.exercice())
                    || !nature.equals(b.getNature())))
            throw new IllegalArgumentException("Un budget validé ne change ni d'unité, ni d'exercice, ni de nature.");

        b.setUniteOrga(uniteRepo.findById(req.idUnite()).orElseThrow(() -> new IllegalArgumentException("Unité introuvable.")));
        b.setExercice(req.exercice());
        b.setNature(nature);
        User auteur = userRepo.getReferenceById(su.getId());
        b.setProposePar(auteur);
        b.setCommentaire(null);
        if (su.hasRole("DG")) {
            b.setMontant(req.montant().doubleValue());
            b.setMontantPropose(null);
            decider(b, BudgetUnite.VALIDE, auteur, null);
        } else {
            b.setMontantPropose(req.montant().doubleValue());
            b.setStatut(BudgetUnite.A_VALIDER);
        }
        budgetRepo.save(b);
        if (BudgetUnite.A_VALIDER.equals(b.getStatut())) {
            notificationService.notifierRole("DG", "BUDGET_A_VALIDER",
                    "Budget " + b.getNature() + " " + b.getExercice() + " de " + b.getUniteOrga().getLibelle()
                            + " proposé : " + ariary(req.montant()) + " — à valider",
                    "/finance/budgets?exercice=" + b.getExercice());
        }
        return dto(b);
    }

    public BudgetDto valider(Integer id, SessionUser su) {
        BudgetUnite b = trouver(id);
        if (!BudgetUnite.A_VALIDER.equals(b.getStatut())) throw new IllegalStateException("Ce budget n'attend pas de validation.");
        b.setMontant(b.getMontantPropose());
        b.setMontantPropose(null);
        decider(b, BudgetUnite.VALIDE, userRepo.getReferenceById(su.getId()), null);
        notifierFinance(b, "validé : " + ariary(BigDecimal.valueOf(b.getMontant())));
        return dto(b);
    }

    public BudgetDto refuser(Integer id, String commentaire, SessionUser su) {
        BudgetUnite b = trouver(id);
        if (!BudgetUnite.A_VALIDER.equals(b.getStatut())) throw new IllegalStateException("Ce budget n'attend pas de validation.");
        if (commentaire == null || commentaire.isBlank()) throw new IllegalArgumentException("Le motif du refus est obligatoire.");
        b.setMontantPropose(null);
        decider(b, b.getMontant() != null ? BudgetUnite.VALIDE : BudgetUnite.REFUSE, userRepo.getReferenceById(su.getId()), commentaire.trim());
        notifierFinance(b, "refusé : " + commentaire.trim());
        return dto(b);
    }

    /** Un budget jamais validé peut être supprimé par la Finance ; un budget validé seulement par le DG. */
    public void supprimer(Integer id, SessionUser su) {
        BudgetUnite b = trouver(id);
        if (b.getMontant() != null && !su.hasRole("DG"))
            throw new AccesRefuseException("Seul le DG peut supprimer un budget validé.");
        budgetRepo.delete(b);
    }

    private BigDecimal montantEngageAppro(Integer idUnite, int exercice, String nature) {
        EngagementAchatPort port = engagementAchatPort.getIfAvailable();
        if (port == null) return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        BigDecimal v = port.montantEngage(idUnite, exercice, nature);
        return (v == null ? BigDecimal.ZERO : v).setScale(2, RoundingMode.HALF_UP);
    }

    private void decider(BudgetUnite b, String statut, User decideur, String commentaire) {
        b.setStatut(statut);
        b.setDecidePar(decideur);
        b.setDateDecision(LocalDateTime.now());
        b.setCommentaire(commentaire);
    }

    private void notifierFinance(BudgetUnite b, String quoi) {
        notificationService.notifierRole("Finance", "BUDGET_DECISION",
                "Budget " + b.getNature() + " " + b.getExercice() + " de "
                        + b.getUniteOrga().getLibelle() + " " + quoi,
                "/finance/budgets?exercice=" + b.getExercice());
    }

    private BudgetDto dto(BudgetUnite b) {
        budgetRepo.flush();
        return lister(b.getExercice(), b.getNature()).stream()
                .filter(x -> x.id().equals(b.getId()))
                .findFirst().orElseThrow();
    }

    private BudgetUnite trouver(Integer id) {
        return budgetRepo.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Budget introuvable : " + id));
    }

    private static String ariary(BigDecimal v) {
        return String.format(Locale.FRANCE, "%,.0f Ar", v);
    }

    private BudgetDto toDto(BudgetUnite b, IndicateurRepository.LigneUnite l) {
        BigDecimal montant = b.getMontant() == null ? null : BigDecimal.valueOf(b.getMontant()).setScale(2, RoundingMode.HALF_UP);
        boolean estRh = BudgetUnite.NATURE_RH.equals(b.getNature());
        BigDecimal masse = estRh && l != null ? l.getMasseMensuelle().multiply(DOUZE) : BigDecimal.ZERO;
        BigDecimal besoins = estRh && l != null ? l.getBesoinsEnCours() : BigDecimal.ZERO;
        BigDecimal engageAppro = estRh ? BigDecimal.ZERO : montantEngageAppro(b.getUniteOrga().getId(), b.getExercice(), b.getNature());
        BigDecimal disponible = montant == null ? null
                : (estRh ? montant.subtract(masse).subtract(besoins) : montant.subtract(engageAppro));
        return new BudgetDto(b.getId(), b.getUniteOrga().getId(), b.getUniteOrga().getLibelle(), b.getExercice(), montant,
                masse, besoins, disponible,
                b.getMontantPropose() == null ? null : BigDecimal.valueOf(b.getMontantPropose()).setScale(2, RoundingMode.HALF_UP),
                b.getStatut(), nom(b.getProposePar()), nom(b.getDecidePar()), b.getDateDecision(), b.getCommentaire(),
                b.getNature(), engageAppro);
    }

    private static String nom(User u) {
        return u == null ? null : u.getNomComplet() != null ? u.getNomComplet() : u.getLogin();
    }
}
