package s5.itu.projetgestion.approvisionnement;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import s5.itu.projetgestion.dto.auth.SessionUser;
import s5.itu.projetgestion.dto.finance.BudgetRequest;
import s5.itu.projetgestion.model.auth.User;
import s5.itu.projetgestion.model.finance.BudgetUnite;
import s5.itu.projetgestion.model.recrutement.Delegation;
import s5.itu.projetgestion.repository.auth.UserRepository;
import s5.itu.projetgestion.repository.reporting.IndicateurRepository;
import s5.itu.projetgestion.service.approvisionnement.port.BudgetApproPort;
import s5.itu.projetgestion.service.approvisionnement.port.CompteurReferenceService;
import s5.itu.projetgestion.service.finance.BudgetService;
import s5.itu.projetgestion.service.organisation.PostesUtilisateurService;
import s5.itu.projetgestion.service.recrutement.DelegationService;

@SpringBootTest
class SocleApproSprint1Test {

    @Autowired private CompteurReferenceService compteurService;
    @Autowired private BudgetService budgetService;
    @Autowired private IndicateurRepository indicateurRepo;
    @Autowired private DelegationService delegationService;
    @Autowired private PostesUtilisateurService postesUtilisateurService;
    @Autowired private UserRepository userRepo;
    @Autowired private JdbcTemplate jdbc;

    @AfterEach
    void nettoyerCompteurTest() {
        jdbc.update("DELETE FROM compteur_reference WHERE prefixe = 'TST'");
    }

    @Test
    void compteurReferenceAtomiqueSansCollisionEnConcurrence() throws Exception {
        int threads = 10;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<String>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                start.await();
                return compteurService.suivant("TST", 2099);
            }));
        }
        start.countDown();
        Set<String> refs = new HashSet<>();
        for (Future<String> f : futures) {
            refs.add(f.get(10, TimeUnit.SECONDS));
        }
        pool.shutdown();

        assertEquals(threads, refs.size(), "Toutes les références concurrentes doivent être uniques");
        assertTrue(refs.contains("TST-2099-0001"));
        assertTrue(refs.contains("TST-2099-0010"));
    }

    @Test
    @Transactional
    void budgetsMultiNaturesSansRegressionSirh() {
        User dg = userRepo.findByLogin("dg").orElseThrow();
        SessionUser suDg = SessionUser.from(dg);

        // Unité 6 (DEP-DEV) en 2029 : un budget RH + un budget APPROVISIONNEMENT
        budgetService.enregistrer(null, new BudgetRequest(6, 2029, new BigDecimal("10000000"), BudgetUnite.NATURE_RH), suDg);
        budgetService.enregistrer(null, new BudgetRequest(6, 2029, new BigDecimal("5000000"), BudgetUnite.NATURE_APPRO), suDg);

        // IndicateurRepository.parUnite ne doit pas planter (sous-requête filtrée nature = 'RH')
        List<IndicateurRepository.LigneUnite> lignes = indicateurRepo.parUnite(2029);
        assertFalse(lignes.isEmpty());
        BigDecimal totalRh = indicateurRepo.budgetTotal(2029);
        assertEquals(0, new BigDecimal("10000000").compareTo(totalRh));

        // Isolation RH vs APPROVISIONNEMENT
        assertEquals(0, new BigDecimal("10000000").compareTo(budgetService.budget(6, 2029)));
        BudgetApproPort.SituationBudgetDto sit = budgetService.situationAppro(6, 2029, BudgetUnite.NATURE_APPRO);
        assertTrue(sit.budgetExistant());
        assertEquals(0, new BigDecimal("5000000").compareTo(sit.budgetValide()));
        assertEquals(0, new BigDecimal("5000000").compareTo(sit.disponible()));
    }

    @Test
    @Transactional
    void delegationsScopeesParPerimetreEtIsoleesDuRh() {
        User delegant = userRepo.findByLogin("manager.dev").orElseThrow(); // poste 8
        User delegue1 = userRepo.findByLogin("support").orElseThrow();     // poste 15
        User delegue2 = userRepo.findByLogin("paie").orElseThrow();        // poste 16
        LocalDate debut = LocalDate.now();
        LocalDate fin = debut.plusDays(3);

        // Délégation APPROVISIONNEMENT : ne doit PAS donner le poste 8 côté RH (PostesUtilisateurService)
        Delegation dAppro = new Delegation();
        dAppro.setUserDelegant(delegant);
        dAppro.setUserDelegue(delegue1);
        dAppro.setDateDebut(debut);
        dAppro.setDateFin(fin);
        dAppro.setPerimetre(Delegation.PERIMETRE_APPRO);
        delegationService.creerDelegation(dAppro);

        assertFalse(postesUtilisateurService.postesDe(delegue1.getId()).contains(8),
                "Une délégation APPROVISIONNEMENT ne doit pas accorder de droits RH");

        // Chevauchement autorisé sur un périmètre différent (RH)
        Delegation dRh = new Delegation();
        dRh.setUserDelegant(delegant);
        dRh.setUserDelegue(delegue2);
        dRh.setDateDebut(debut);
        dRh.setDateFin(fin);
        dRh.setPerimetre(Delegation.PERIMETRE_RH);
        assertDoesNotThrow(() -> delegationService.creerDelegation(dRh));
        assertTrue(postesUtilisateurService.postesDe(delegue2.getId()).contains(8));

        // Chevauchement interdit avec TOUT
        Delegation dTout = new Delegation();
        dTout.setUserDelegant(delegant);
        dTout.setUserDelegue(delegue1);
        dTout.setDateDebut(debut);
        dTout.setDateFin(fin);
        dTout.setPerimetre(Delegation.PERIMETRE_TOUT);
        assertThrows(IllegalArgumentException.class, () -> delegationService.creerDelegation(dTout));
    }
}
