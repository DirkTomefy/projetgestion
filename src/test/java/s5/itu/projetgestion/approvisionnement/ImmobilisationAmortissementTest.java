package s5.itu.projetgestion.approvisionnement;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import s5.itu.projetgestion.config.Acces;
import s5.itu.projetgestion.dto.auth.SessionUser;
import s5.itu.projetgestion.service.approvisionnement.immobilisation.ImmobilisationService;
import s5.itu.projetgestion.service.approvisionnement.immobilisation.ImmobilisationService.*;
import s5.itu.projetgestion.service.approvisionnement.port.ImmobilisationPort;

/** Immobilisations : fiches issues de la réception (C6), durée de vie, plan linéaire, VNC, comptabilisation, sortie. */
@SpringBootTest(properties = "app.upload.dir=target/test-uploads")
@Transactional
class ImmobilisationAmortissementTest {

    @Autowired private ImmobilisationService service;
    @Autowired private ImmobilisationPort c6;
    @Autowired private JdbcTemplate jdbc;

    private SessionUser su;
    private int idArticle;

    @BeforeEach
    void preparer() {
        String sfx = UUID.randomUUID().toString().substring(0, 8);
        Integer idUser = jdbc.queryForObject("""
                INSERT INTO "user" (login, mot_de_passe, statut, nom_complet) VALUES (?, 'x', 'ACTIF', 'RA test')
                RETURNING id""", Integer.class, "ra." + sfx);
        su = new SessionUser();
        su.setId(idUser);
        su.setLogin("ra." + sfx);
        su.setRoles(List.of(Acces.RESPONSABLE_APPRO));
        idArticle = jdbc.queryForObject("SELECT id FROM article WHERE type_article = 'IMMOBILISATION' ORDER BY id LIMIT 1",
                Integer.class);
    }

    private List<ImmobilisationDto> creer(int n, String valeur) {
        c6.creerDepuisReception(null, idArticle, n, new BigDecimal(valeur), LocalDate.of(2025, 12, 15));
        return service.lister(EnStock(), null, idArticle, null).stream().limit(n).toList();
    }

    private static String EnStock() { return ImmobilisationService.EN_STOCK; }

    @Test
    void receptionCreeUneFicheParUnite() {
        List<ImmobilisationDto> fiches = creer(3, "1200.00");
        assertEquals(3, fiches.size());
        assertEquals(3, fiches.stream().map(ImmobilisationDto::reference).distinct().count());
        assertTrue(fiches.stream().allMatch(f -> f.valeur().compareTo(new BigDecimal("1200.00")) == 0
                && f.valeurNetteComptable().compareTo(f.valeur()) == 0));
    }

    @Test
    void miseEnServiceExigeUneDureeDeVie() {
        ImmobilisationDto i = creer(1, "1000.00").get(0);
        assertThrows(IllegalArgumentException.class, () -> service.mettreEnService(i.id(),
                new MiseEnServiceRequest(LocalDate.of(2026, 2, 1), null, null, null, null, null), su));
        assertThrows(IllegalArgumentException.class, () -> service.mettreEnService(i.id(),
                new MiseEnServiceRequest(LocalDate.of(2026, 2, 1), 0, null, null, null, null), su));
        assertThrows(IllegalArgumentException.class, () -> service.mettreEnService(i.id(),
                new MiseEnServiceRequest(LocalDate.of(2026, 2, 1), 12, new BigDecimal("1500"), null, null, null), su));
    }

    @Test
    void planLineaireEtVnc() {
        ImmobilisationDto i = creer(1, "1000.00").get(0);
        FicheDto f = service.mettreEnService(i.id(),
                new MiseEnServiceRequest(LocalDate.of(2026, 2, 10), 3, new BigDecimal("100.00"), null, null, null), su);
        assertEquals(ImmobilisationService.EN_SERVICE, f.immobilisation().statut());
        assertEquals(3, f.plan().size());
        // (1000 − 100) / 3 = 300 par mois
        assertEquals(LocalDate.of(2026, 2, 1), f.plan().get(0).periode());
        assertEquals(0, new BigDecimal("900.00").compareTo(f.plan().stream()
                .map(AmortissementLigneDto::dotation).reduce(BigDecimal.ZERO, BigDecimal::add)));
        assertEquals(0, new BigDecimal("100.00").compareTo(f.plan().get(2).vnc()));
        assertEquals(LocalDate.of(2026, 4, 30), f.immobilisation().dateFinAmortissement());
        // VNC à une date : fin février = 1000 − 300 ; fin du plan = résiduelle
        assertEquals(0, new BigDecimal("700.00").compareTo(service.vnc(i.id(), LocalDate.of(2026, 2, 28)).valeurNetteComptable()));
        assertEquals(0, new BigDecimal("100.00").compareTo(service.vnc(i.id(), LocalDate.of(2027, 1, 1)).valeurNetteComptable()));
        assertEquals(0, new BigDecimal("1000.00").compareTo(service.vnc(i.id(), LocalDate.of(2026, 1, 31)).valeurNetteComptable()));
    }

    @Test
    void derniereDotationAbsorbeL_arrondi() {
        ImmobilisationDto i = creer(1, "100.00").get(0);
        FicheDto f = service.mettreEnService(i.id(),
                new MiseEnServiceRequest(LocalDate.of(2026, 1, 1), 3, null, null, null, null), su);
        assertEquals(0, new BigDecimal("33.33").compareTo(f.plan().get(0).dotation()));
        assertEquals(0, new BigDecimal("33.34").compareTo(f.plan().get(2).dotation()));
        assertEquals(0, BigDecimal.ZERO.compareTo(f.plan().get(2).vnc()));
    }

    @Test
    void comptabilisationIdempotenteEtAmortiEnFinDePlan() {
        ImmobilisationDto i = creer(1, "600.00").get(0);
        service.mettreEnService(i.id(),
                new MiseEnServiceRequest(LocalDate.of(2026, 1, 1), 3, null, null, null, null), su);
        assertEquals(2, countComptabilisees(i.id(), YearMonth.of(2026, 2)));
        ImmobilisationDto apres = service.fiche(i.id()).immobilisation();
        assertEquals(0, new BigDecimal("400.00").compareTo(apres.amortissementCumule()));
        assertEquals(0, new BigDecimal("200.00").compareTo(apres.valeurNetteComptable()));
        assertEquals(ImmobilisationService.EN_SERVICE, apres.statut());
        // relancer le même mois ne retraite rien
        assertEquals(0, countComptabilisees(i.id(), YearMonth.of(2026, 2)));
        // fin de plan
        service.comptabiliserJusqua(YearMonth.of(2026, 12));
        ImmobilisationDto fin = service.fiche(i.id()).immobilisation();
        assertEquals(ImmobilisationService.AMORTI, fin.statut());
        assertEquals(0, BigDecimal.ZERO.compareTo(fin.valeurNetteComptable()));
    }

    /** Comptabilise puis renvoie le nombre de dotations de CETTE fiche comptabilisées par l'appel. */
    private int countComptabilisees(int id, YearMonth jusqua) {
        Integer avant = jdbc.queryForObject(
                "SELECT count(*) FROM amortissement_ligne WHERE id_immobilisation = ? AND comptabilise", Integer.class, id);
        service.comptabiliserJusqua(jusqua);
        Integer apres = jdbc.queryForObject(
                "SELECT count(*) FROM amortissement_ligne WHERE id_immobilisation = ? AND comptabilise", Integer.class, id);
        return apres - avant;
    }

    @Test
    void reformeConserveLesDotationsComptabiliseesEtSupprimeLeFutur() {
        ImmobilisationDto i = creer(1, "1200.00").get(0);
        service.mettreEnService(i.id(),
                new MiseEnServiceRequest(LocalDate.of(2026, 1, 1), 12, null, null, null, null), su);
        service.comptabiliserJusqua(YearMonth.of(2026, 2));
        FicheDto f = service.reformer(i.id(), new SortieRequest("Panne irréparable", LocalDate.of(2026, 2, 20)));
        assertEquals(ImmobilisationService.REFORME, f.immobilisation().statut());
        assertEquals(2, f.plan().size());
        assertTrue(f.plan().stream().allMatch(AmortissementLigneDto::comptabilise));
        assertThrows(IllegalStateException.class, () -> service.ceder(i.id(), new SortieRequest("x", null)));
        assertThrows(IllegalArgumentException.class, () -> service.reformer(creer(1, "10").get(0).id(), new SortieRequest(" ", null)));
    }

    @Test
    void affectationTraceLHistorique() {
        ImmobilisationDto i = creer(1, "500.00").get(0);
        Integer unite = jdbc.queryForObject("SELECT id FROM unite_orga ORDER BY id LIMIT 1", Integer.class);
        FicheDto f = service.affecter(i.id(), new AffectationRequest(unite, null, null, "Poste 1"), su);
        assertEquals(unite, f.immobilisation().idUniteOrga());
        assertEquals(1, f.affectations().size());
        f = service.affecter(i.id(), new AffectationRequest(unite, null, null, "Poste 2"), su);
        assertEquals(2, f.affectations().size());
        assertNotNull(f.affectations().get(1).dateFin());
        assertThrows(IllegalArgumentException.class, () -> service.affecter(i.id(), new AffectationRequest(null, null, null, null), su));
    }
}
