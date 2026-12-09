package s5.itu.projetgestion.service.approvisionnement.socle;

import java.time.LocalDate;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import s5.itu.projetgestion.dto.auth.SessionUser;
import s5.itu.projetgestion.err.AccesRefuseException;
import s5.itu.projetgestion.model.auth.User;
import s5.itu.projetgestion.model.organisation.Affectation;
import s5.itu.projetgestion.model.organisation.Poste;
import s5.itu.projetgestion.model.organisation.UniteOrga;
import s5.itu.projetgestion.model.recrutement.Delegation;
import s5.itu.projetgestion.repository.auth.UserRepository;
import s5.itu.projetgestion.repository.notification.NotificationRepository;
import s5.itu.projetgestion.repository.organisation.AffectationRepository;
import s5.itu.projetgestion.repository.organisation.PosteRepository;
import s5.itu.projetgestion.repository.recrutement.DelegationRepository;
import s5.itu.projetgestion.service.approvisionnement.port.AutoriteApproService;
import s5.itu.projetgestion.service.approvisionnement.port.PolitiqueApproService;
import s5.itu.projetgestion.service.notification.NotificationService;

@Service
@Transactional(readOnly = true)
public class AutoriteApproServiceImpl implements AutoriteApproService {

    private final UserRepository userRepo;
    private final AffectationRepository affectationRepo;
    private final PosteRepository posteRepo;
    private final DelegationRepository delegationRepo;
    private final NotificationRepository notificationRepo;
    private final NotificationService notificationService;
    private final PolitiqueApproService politiqueService;

    public AutoriteApproServiceImpl(UserRepository userRepo, AffectationRepository affectationRepo,
                                    PosteRepository posteRepo, DelegationRepository delegationRepo,
                                    NotificationRepository notificationRepo, NotificationService notificationService,
                                    PolitiqueApproService politiqueService) {
        this.userRepo = userRepo;
        this.affectationRepo = affectationRepo;
        this.posteRepo = posteRepo;
        this.delegationRepo = delegationRepo;
        this.notificationRepo = notificationRepo;
        this.notificationService = notificationService;
        this.politiqueService = politiqueService;
    }

    @Override
    public ResolutionPosteDto verifierTitulaireOuDelegue(Integer idPoste, Integer idUser, String perimetre) {
        if (idPoste == null || idUser == null) return new ResolutionPosteDto(false, null);
        User u = userRepo.findById(idUser).orElse(null);
        if (u == null) return new ResolutionPosteDto(false, null);
        if (u.getIdEmploye() != null && !affectationRepo.findEnCours(idPoste, u.getIdEmploye()).isEmpty()) {
            return new ResolutionPosteDto(true, null);
        }
        LocalDate j = LocalDate.now();
        List<Delegation> delegations = delegationRepo
                .findByUserDelegueAndDateDebutLessThanEqualAndDateFinGreaterThanEqual(u, j, j);
        for (Delegation d : delegations) {
            if (!d.couvre(perimetre)) continue;
            User delegant = d.getUserDelegant();
            if (delegant.getIdEmploye() != null && !affectationRepo.findEnCours(idPoste, delegant.getIdEmploye()).isEmpty()) {
                String nom = delegant.getNomComplet() != null ? delegant.getNomComplet() : delegant.getLogin();
                return new ResolutionPosteDto(true, "Par délégation de " + nom);
            }
        }
        return new ResolutionPosteDto(false, null);
    }

    @Override
    public ResolutionPosteDto exigerTitulaireOuDelegue(Integer idPoste, SessionUser su, String perimetre) {
        if (su == null) throw new AccesRefuseException("Utilisateur non connecté.");
        ResolutionPosteDto res = verifierTitulaireOuDelegue(idPoste, su.getId(), perimetre);
        if (!res.autorise()) {
            throw new AccesRefuseException("Action réservée au titulaire du poste requis (ou son délégué " + perimetre + ").");
        }
        return res;
    }

    @Override
    public ApercuValideurN1Dto resoudreValideurN1(Integer idDemandeur) {
        User u = userRepo.findById(idDemandeur)
                .orElseThrow(() -> new IllegalArgumentException("Demandeur introuvable : " + idDemandeur));
        int idPosteDg = politiqueService.getEntier("poste_dg", 0);
        Poste posteDemandeur = null;
        if (u.getIdEmploye() != null) {
            List<Affectation> affs = affectationRepo.findEnCoursParEmploye(u.getIdEmploye());
            if (!affs.isEmpty()) posteDemandeur = affs.get(0).getPoste();
        }
        if (posteDemandeur != null && idPosteDg > 0 && posteDemandeur.getId().equals(idPosteDg)) {
            return new ApercuValideurN1Dto(true, null, null, "EMIS_PAR_DG");
        }
        // 1. Supérieur direct actif et pourvu (ou délégué)
        if (posteDemandeur != null && posteDemandeur.getSuperieurDirect() != null) {
            Poste sup = posteDemandeur.getSuperieurDirect();
            if ("ACTIF".equals(sup.getEtat()) && !utilisateursDuPosteOuDelegues(sup.getId(), "APPROVISIONNEMENT").isEmpty()) {
                return new ApercuValideurN1Dto(false, sup.getId(), sup.getLibelle(), "SUPERIEUR_DIRECT");
            }
        }
        // 2. Repli : responsable de l'unité mère (en remontant si vacant)
        if (posteDemandeur != null && posteDemandeur.getUniteOrga() != null) {
            UniteOrga courante = posteDemandeur.getUniteOrga().getUniteMere();
            Set<Integer> visites = new HashSet<>();
            while (courante != null && visites.add(courante.getId())) {
                Poste resp = courante.getPosteResponsable();
                if (resp != null && !resp.getId().equals(posteDemandeur.getId())
                        && "ACTIF".equals(resp.getEtat())
                        && !utilisateursDuPosteOuDelegues(resp.getId(), "APPROVISIONNEMENT").isEmpty()) {
                    return new ApercuValideurN1Dto(false, resp.getId(), resp.getLibelle(), "RESPONSABLE_UNITE_MERE");
                }
                courante = courante.getUniteMere();
            }
        }
        // 3. Repli final : poste DG désigné dans politique_appro
        if (idPosteDg > 0) {
            Poste dg = posteRepo.findById(idPosteDg).orElse(null);
            if (dg != null && !utilisateursDuPosteOuDelegues(dg.getId(), "APPROVISIONNEMENT").isEmpty()) {
                return new ApercuValideurN1Dto(false, dg.getId(), dg.getLibelle(), "REPLI_DG");
            }
        }
        throw new IllegalStateException("Aucun valideur N+1 ni titulaire DG actif n'a été trouvé (vérifiez politique_appro.poste_dg).");
    }

    @Override
    public List<Integer> utilisateursDuPosteOuDelegues(Integer idPoste, String perimetre) {
        if (idPoste == null) return List.of();
        List<Integer> titulaires = notificationRepo.findIdsUtilisateursParPoste(idPoste);
        Set<Integer> resultat = new LinkedHashSet<>(titulaires);
        if (!titulaires.isEmpty()) {
            for (NotificationRepository.DelegationRow d : notificationRepo.findDelegationsEnCours(titulaires, perimetre)) {
                resultat.add(d.getIdDelegue());
            }
        }
        return List.copyOf(resultat);
    }

    @Override
    @Transactional
    public Integer exigerPostePourvuOuDelegue(String clePolitiquePoste, String perimetre) {
        int idPoste = politiqueService.getEntier(clePolitiquePoste, 0);
        if (idPoste <= 0 || utilisateursDuPosteOuDelegues(idPoste, perimetre).isEmpty()) {
            notificationService.notifierRoleModule("ADMIN", "APPROVISIONNEMENT", "POSTE_APPRO_VACANT",
                    "Le poste désigné par " + clePolitiquePoste + " n'a ni titulaire actif ni délégué (" + perimetre + ").",
                    "/admin/utilisateurs");
            throw new IllegalStateException(
                    "Le poste requis (" + clePolitiquePoste + ") n'a aucun titulaire actif ni délégué : administrateur notifié.");
        }
        return idPoste;
    }
}
