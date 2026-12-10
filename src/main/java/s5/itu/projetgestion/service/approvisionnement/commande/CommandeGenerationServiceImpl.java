package s5.itu.projetgestion.service.approvisionnement.commande;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import s5.itu.projetgestion.model.approvisionnement.commande.BonCommande;
import s5.itu.projetgestion.model.approvisionnement.commande.BonCommandeLigne;
import s5.itu.projetgestion.model.approvisionnement.consultation.*;
import s5.itu.projetgestion.repository.approvisionnement.commande.BonCommandeLigneRepository;
import s5.itu.projetgestion.repository.approvisionnement.commande.BonCommandeRepository;
import s5.itu.projetgestion.repository.approvisionnement.consultation.*;
import s5.itu.projetgestion.service.approvisionnement.port.*;
import s5.itu.projetgestion.service.notification.NotificationService;

/**
 * Contrat C3 (P4 -> P3) : génération d'un bon de commande BROUILLON par fournisseur retenu
 * à partir d'une consultation ARBITREE (lignes proforma_ligne.retenue = true de la dernière décision).
 * Les lignes de DA passent à COMMANDEE et la consultation à CLOTUREE. Idempotent par décision.
 */
@Service
@Transactional
public class CommandeGenerationServiceImpl implements CommandeGenerationService {

    private static final String TYPE_CONSULTATION = "CONSULTATION";
    private static final String TYPE_BC = "BON_COMMANDE";
    private static final String MODULE_APPRO = "APPROVISIONNEMENT";
    private static final BigDecimal CENT = new BigDecimal("100");

    private final ConsultationRepository consultationRepo;
    private final ConsultationLigneRepository consultationLigneRepo;
    private final ProformaRepository proformaRepo;
    private final ProformaLigneRepository proformaLigneRepo;
    private final DecisionArbitrageRepository decisionRepo;
    private final BonCommandeRepository bcRepo;
    private final BonCommandeLigneRepository bcLigneRepo;
    private final CompteurReferenceService compteurService;
    private final HistoEtatService histoEtatService;
    private final ObjectProvider<DemandeAchatPort> demandeAchatPortProvider;
    private final ObjectProvider<NotificationService> notificationProvider;
    private final JdbcTemplate jdbc;

    public CommandeGenerationServiceImpl(ConsultationRepository consultationRepo,
                                         ConsultationLigneRepository consultationLigneRepo,
                                         ProformaRepository proformaRepo,
                                         ProformaLigneRepository proformaLigneRepo,
                                         DecisionArbitrageRepository decisionRepo,
                                         BonCommandeRepository bcRepo,
                                         BonCommandeLigneRepository bcLigneRepo,
                                         CompteurReferenceService compteurService,
                                         HistoEtatService histoEtatService,
                                         ObjectProvider<DemandeAchatPort> demandeAchatPortProvider,
                                         ObjectProvider<NotificationService> notificationProvider,
                                         JdbcTemplate jdbc) {
        this.consultationRepo = consultationRepo;
        this.consultationLigneRepo = consultationLigneRepo;
        this.proformaRepo = proformaRepo;
        this.proformaLigneRepo = proformaLigneRepo;
        this.decisionRepo = decisionRepo;
        this.bcRepo = bcRepo;
        this.bcLigneRepo = bcLigneRepo;
        this.compteurService = compteurService;
        this.histoEtatService = histoEtatService;
        this.demandeAchatPortProvider = demandeAchatPortProvider;
        this.notificationProvider = notificationProvider;
        this.jdbc = jdbc;
    }

    @Override
    public List<Integer> creerDepuisArbitrage(Integer idConsultation, Integer idDepotParDefaut, Integer idUserActeur) {
        Consultation c = consultationRepo.findById(idConsultation)
                .orElseThrow(() -> new IllegalArgumentException("Consultation introuvable : " + idConsultation));

        DecisionArbitrage decision = decisionRepo.findFirstByIdConsultationOrderByDateDecisionDescIdDesc(c.getId())
                .orElseThrow(() -> new IllegalStateException("Aucune décision d'arbitrage sur la consultation " + c.getReference() + "."));

        // Idempotence : BC déjà générés pour cette décision
        List<BonCommande> existants = bcRepo.findByIdDecisionOrderByIdAsc(decision.getId());
        if (!existants.isEmpty()) {
            return existants.stream().map(BonCommande::getId).toList();
        }

        if (!Consultation.ETAT_ARBITREE.equals(c.getEtat())) {
            throw new IllegalStateException("Génération des BC impossible : la consultation " + c.getReference()
                    + " est à l'état " + c.getEtat() + " (ARBITREE attendu).");
        }
        if (!DecisionArbitrage.CHOIX_RECOMMANDE.equals(decision.getChoix())
                && !DecisionArbitrage.CHOIX_AUTRE.equals(decision.getChoix())) {
            throw new IllegalStateException("La dernière décision (" + decision.getChoix() + ") ne retient aucune offre.");
        }

        List<Proforma> proformas = proformaRepo.findByIdConsultationOrderByIdAsc(c.getId());
        Map<Integer, Proforma> profParId = proformas.stream().collect(Collectors.toMap(Proforma::getId, Function.identity()));
        if (profParId.isEmpty()) {
            throw new IllegalStateException("Aucune pro-forma sur la consultation " + c.getReference() + ".");
        }
        List<ProformaLigne> toutesLignes = proformaLigneRepo.findByIdProformaInOrderByIdAsc(profParId.keySet());
        List<ProformaLigne> retenues = toutesLignes.stream().filter(pl -> Boolean.TRUE.equals(pl.getRetenue())).toList();
        if (retenues.isEmpty()) {
            throw new IllegalStateException("Aucune ligne de pro-forma retenue : arbitrage incomplet.");
        }

        Map<Integer, ConsultationLigne> clParId = consultationLigneRepo.findByIdConsultationOrderByIdAsc(c.getId()).stream()
                .collect(Collectors.toMap(ConsultationLigne::getId, Function.identity()));
        Map<Integer, List<ProformaLigne>> toutesParProf = toutesLignes.stream()
                .collect(Collectors.groupingBy(ProformaLigne::getIdProforma));
        Map<Integer, List<ProformaLigne>> retenuesParProf = retenues.stream()
                .collect(Collectors.groupingBy(ProformaLigne::getIdProforma, LinkedHashMap::new, Collectors.toList()));

        Integer idDepot = resoudreDepot(c, idDepotParDefaut);
        DemandeAchatPort daPort = demandeAchatPortProvider.getIfAvailable();

        List<Integer> idsBc = new ArrayList<>();
        List<String> refsBc = new ArrayList<>();
        for (Map.Entry<Integer, List<ProformaLigne>> e : retenuesParProf.entrySet()) {
            Proforma p = profParId.get(e.getKey());
            List<ProformaLigne> lignes = e.getValue();

            BigDecimal htLignesRetenues = somme(lignes.stream().map(ProformaLigne::getMontantHt).toList());
            BigDecimal htLignesTotal = somme(toutesParProf.getOrDefault(p.getId(), List.of()).stream()
                    .map(ProformaLigne::getMontantHt).toList());
            BigDecimal frais = fraisAuProrata(p.getFraisAnnexes(), htLignesRetenues, htLignesTotal,
                    lignes.size() == toutesParProf.getOrDefault(p.getId(), List.of()).size());

            BonCommande bc = new BonCommande();
            bc.setReference(compteurService.suivant("BC"));
            bc.setIdTiers(p.getIdTiers());
            bc.setIdDecision(decision.getId());
            bc.setIdConsultation(c.getId());
            bc.setIdDepot(idDepot);
            bc.setIdUniteImputation(c.getIdUniteImputation());
            bc.setExercice(c.getExercice());
            bc.setNatureBudget(c.getNatureBudget());
            bc.setDateCommande(LocalDate.now());
            bc.setDateLivraisonPrevue(LocalDate.now().plusDays(p.getDelaiLivraison() == null ? 0 : p.getDelaiLivraison()));
            bc.setConditionsPaiement(p.getDelaiPaiement() == null ? 30 : p.getDelaiPaiement());
            bc.setFraisAnnexesHt(frais);
            bc.setMontantEngageHt(BigDecimal.ZERO.setScale(2));
            bc.setVersionContrat(1);
            bc.setIdAcheteur(c.getIdAcheteur());
            bc.setEtat(BonCommande.ETAT_BROUILLON);
            bc.setDateCreation(LocalDateTime.now());
            bc.setMontantHt(BigDecimal.ZERO.setScale(2));
            bc.setMontantTva(BigDecimal.ZERO.setScale(2));
            bc.setMontantTtc(BigDecimal.ZERO.setScale(2));
            bc = bcRepo.save(bc);

            BigDecimal totalTva = BigDecimal.ZERO.setScale(2);
            for (ProformaLigne pl : lignes) {
                ConsultationLigne cl = clParId.get(pl.getIdConsultationLigne());
                if (cl == null) {
                    throw new IllegalStateException("Ligne de consultation introuvable pour la ligne de pro-forma #" + pl.getId());
                }
                BonCommandeLigne bl = new BonCommandeLigne();
                bl.setIdBc(bc.getId());
                bl.setIdDaLigne(cl.getIdDaLigne());
                bl.setIdProformaLigne(pl.getId());
                bl.setIdArticle(cl.getIdArticle());
                bl.setIdUnite(cl.getIdUnite());
                bl.setQteCommandee(cl.getQuantite());
                bl.setPrixUnitaireHt(pl.getPrixUnitaireHt());
                bl.setTauxTva(pl.getTauxTva());
                bl.setMontantHt(pl.getMontantHt());
                bcLigneRepo.save(bl);
                totalTva = totalTva.add(pl.getMontantHt().multiply(pl.getTauxTva()).divide(CENT, 2, RoundingMode.HALF_UP));

                if (daPort != null) {
                    daPort.changerEtatLigne(cl.getIdDaLigne(), "COMMANDEE", idUserActeur,
                            "Commandée via " + bc.getReference() + " (consultation " + c.getReference() + ")");
                }
            }

            BigDecimal totalHt = htLignesRetenues.add(frais).setScale(2, RoundingMode.HALF_UP);
            bc.setMontantHt(totalHt);
            bc.setMontantTva(totalTva);
            bc.setMontantTtc(totalHt.add(totalTva).setScale(2, RoundingMode.HALF_UP));
            bc = bcRepo.save(bc);

            histoEtatService.tracer(TYPE_BC, bc.getId(), null, BonCommande.ETAT_BROUILLON, idUserActeur, null,
                    "BC généré depuis l'arbitrage de la consultation " + c.getReference());
            idsBc.add(bc.getId());
            refsBc.add(bc.getReference());
        }

        c.setEtat(Consultation.ETAT_CLOTUREE);
        consultationRepo.save(c);
        histoEtatService.tracer(TYPE_CONSULTATION, c.getId(), Consultation.ETAT_ARBITREE, Consultation.ETAT_CLOTUREE,
                idUserActeur, null, "BC brouillon(s) générés : " + String.join(", ", refsBc));

        NotificationService notif = notificationProvider.getIfAvailable();
        if (notif != null) {
            notif.notifierModule(c.getIdAcheteur(), MODULE_APPRO, "BC_BROUILLON_GENERE",
                    "Consultation " + c.getReference() + " arbitrée : BC brouillon(s) " + String.join(", ", refsBc)
                            + " à compléter et valider.", "/appro/commandes");
        }
        return idsBc;
    }

    /** Dépôt fourni, sinon dépôt cible commun des DA de la consultation ; ambiguïté ou absence = 400. */
    private Integer resoudreDepot(Consultation c, Integer idDepotParDefaut) {
        if (idDepotParDefaut != null) {
            Integer existe = jdbc.queryForObject("SELECT COUNT(*) FROM depot WHERE id = ?", Integer.class, idDepotParDefaut);
            if (existe == null || existe == 0) {
                throw new IllegalArgumentException("Dépôt de livraison introuvable : " + idDepotParDefaut);
            }
            return idDepotParDefaut;
        }
        List<Integer> depots = jdbc.queryForList("""
                SELECT DISTINCT da.id_depot_cible
                FROM consultation_ligne cl
                JOIN demande_achat_ligne dal ON dal.id = cl.id_da_ligne
                JOIN demande_achat da ON da.id = dal.id_da
                WHERE cl.id_consultation = ? AND da.id_depot_cible IS NOT NULL
                """, Integer.class, c.getId());
        if (depots.size() == 1) {
            return depots.get(0);
        }
        throw new IllegalArgumentException(depots.isEmpty()
                ? "Aucun dépôt cible sur les demandes d'achat : précisez le dépôt de livraison (idDepot)."
                : "Les demandes d'achat ciblent plusieurs dépôts : précisez le dépôt de livraison (idDepot).");
    }

    private static BigDecimal fraisAuProrata(BigDecimal frais, BigDecimal htRetenu, BigDecimal htTotal, boolean toutRetenu) {
        BigDecimal f = frais == null ? BigDecimal.ZERO : frais;
        if (toutRetenu || f.signum() == 0) {
            return f.setScale(2, RoundingMode.HALF_UP);
        }
        if (htTotal.signum() == 0) {
            return BigDecimal.ZERO.setScale(2);
        }
        return f.multiply(htRetenu).divide(htTotal, 2, RoundingMode.HALF_UP);
    }

    private static BigDecimal somme(List<BigDecimal> valeurs) {
        return valeurs.stream().filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2, RoundingMode.HALF_UP);
    }
}
