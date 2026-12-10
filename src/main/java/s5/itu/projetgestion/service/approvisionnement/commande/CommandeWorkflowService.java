package s5.itu.projetgestion.service.approvisionnement.commande;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import s5.itu.projetgestion.config.Acces;
import s5.itu.projetgestion.dto.auth.SessionUser;
import s5.itu.projetgestion.err.AccesRefuseException;
import s5.itu.projetgestion.model.approvisionnement.commande.BonCommande;
import s5.itu.projetgestion.model.approvisionnement.commande.BonCommandeLigne;
import s5.itu.projetgestion.model.commun.Document;
import s5.itu.projetgestion.model.commun.TypeDocument;
import s5.itu.projetgestion.repository.approvisionnement.commande.BonCommandeLigneRepository;
import s5.itu.projetgestion.repository.approvisionnement.commande.BonCommandeRepository;
import s5.itu.projetgestion.repository.commun.TypeDocumentRepository;
import s5.itu.projetgestion.service.approvisionnement.port.*;
import s5.itu.projetgestion.service.commun.FileStorageService;
import s5.itu.projetgestion.service.commun.PdfService;
import s5.itu.projetgestion.service.notification.NotificationService;

/**
 * Bloc A3 — cycle de vie du bon de commande (P4) :
 * BROUILLON → VALIDE (PDF, engagement) → ENVOYE → PARTIELLEMENT_RECU / RECU → CLOTURE, ou ANNULE.
 * <p>RG-DRT-A02 n°4 : le valideur (Resp. Appro) doit être différent de l'auteur de la consultation et de
 * l'acheteur du BC ; à défaut, la validation remonte au DG (titulaire / délégué de {@code poste_dg}).</p>
 */
@Service
@Transactional
public class CommandeWorkflowService {

    public static final String TYPE_BC = "BON_COMMANDE";
    private static final String MODULE_APPRO = "APPROVISIONNEMENT";
    private static final String TYPE_DOC_BC = "BON_COMMANDE";

    private final BonCommandeRepository bcRepo;
    private final BonCommandeLigneRepository bcLigneRepo;
    private final EngagementAchatService engagement;
    private final HistoEtatService histo;
    private final PolitiqueApproService politique;
    private final AutoriteApproService autorite;
    private final ObjectProvider<BudgetApproPort> budgetPort;
    private final ObjectProvider<DemandeAchatPort> daPort;
    private final ObjectProvider<NotificationService> notifications;
    private final PdfService pdfService;
    private final FileStorageService fileStorage;
    private final TypeDocumentRepository typeDocumentRepo;
    private final JdbcTemplate jdbc;

    public CommandeWorkflowService(BonCommandeRepository bcRepo, BonCommandeLigneRepository bcLigneRepo,
                                   EngagementAchatService engagement, HistoEtatService histo,
                                   PolitiqueApproService politique, AutoriteApproService autorite,
                                   ObjectProvider<BudgetApproPort> budgetPort, ObjectProvider<DemandeAchatPort> daPort,
                                   ObjectProvider<NotificationService> notifications, PdfService pdfService,
                                   FileStorageService fileStorage, TypeDocumentRepository typeDocumentRepo,
                                   JdbcTemplate jdbc) {
        this.bcRepo = bcRepo;
        this.bcLigneRepo = bcLigneRepo;
        this.engagement = engagement;
        this.histo = histo;
        this.politique = politique;
        this.autorite = autorite;
        this.budgetPort = budgetPort;
        this.daPort = daPort;
        this.notifications = notifications;
        this.pdfService = pdfService;
        this.fileStorage = fileStorage;
        this.typeDocumentRepo = typeDocumentRepo;
        this.jdbc = jdbc;
    }

    // ------------------------------------------------------------------ DTO

    public record ActionsBcDto(boolean peutValider, boolean peutEnvoyer, boolean peutAnnuler, boolean peutCloturer,
                               boolean peutReceptionner, boolean validationParDg, String motifBlocage) {}

    public record TransitionBcDto(Integer id, String reference, String etat, BigDecimal montantEngageHt,
                                  Integer idDocumentPdf, String mentionDelegation) {}

    public record PdfBcDto(String nomFichier, byte[] contenu) {}

    // ------------------------------------------------------------------ Transitions

    public TransitionBcDto valider(Integer id, SessionUser su) {
        BonCommande bc = charger(id);
        exigerEtat(bc, BonCommande.ETAT_BROUILLON);
        Autorite a = autoriteValidation(bc, su);
        if (!a.autorise()) {
            throw new AccesRefuseException(a.motif());
        }

        // Contrôle budgétaire (C1) : l'engagé du BC validé ne doit pas dépasser le disponible.
        bc.setEtat(BonCommande.ETAT_VALIDE);
        BigDecimal aEngager = engagement.calculerMontantEngage(bc);
        String commentaireBudget = controlerBudget(bc, aEngager, a.parDg());

        bc.setIdValideur(su.getId());
        bc.setDateCommande(LocalDate.now());
        engagement.recalculerMontantEngage(bc);
        bc = bcRepo.saveAndFlush(bc);

        // PDF contractuel figé à la validation
        byte[] pdf = genererPdf(bc);
        TypeDocument type = typeDocumentRepo.findByLibelle(TYPE_DOC_BC)
                .orElseThrow(() -> new IllegalStateException("Type de document introuvable : " + TYPE_DOC_BC));
        Document doc = fileStorage.saveBytes(pdf, bc.getReference() + ".pdf", type.getId());
        bc.setIdDocumentPdf(doc.getId());
        bc = bcRepo.save(bc);

        histo.tracer(TYPE_BC, bc.getId(), BonCommande.ETAT_BROUILLON, BonCommande.ETAT_VALIDE, su.getId(),
                a.mention(), commentaireBudget);
        notifier(bc.getIdAcheteur(), "BC_VALIDE", "Bon de commande " + bc.getReference()
                + " validé : à envoyer au fournisseur.", bc.getId());
        return dto(bc, a.mention());
    }

    public TransitionBcDto envoyer(Integer id, SessionUser su) {
        BonCommande bc = charger(id);
        exigerEtat(bc, BonCommande.ETAT_VALIDE);
        if (!Objects.equals(bc.getIdAcheteur(), su.getId()) && !Acces.aRole(su, Acces.RESPONSABLE_APPRO)) {
            throw new AccesRefuseException("Envoi réservé à l'acheteur du BC ou au Responsable Appro.");
        }
        bc.setEtat(BonCommande.ETAT_ENVOYE);
        engagement.recalculerMontantEngage(bc);
        bc = bcRepo.save(bc);
        histo.tracer(TYPE_BC, bc.getId(), BonCommande.ETAT_VALIDE, BonCommande.ETAT_ENVOYE, su.getId(), null,
                "Envoyé au fournisseur");
        NotificationService ns = notifications.getIfAvailable();
        if (ns != null) {
            ns.notifierRoleModule(Acces.MAGASINIER, MODULE_APPRO, "BC_ENVOYE",
                    "Livraison attendue pour le BC " + bc.getReference()
                            + (bc.getDateLivraisonPrevue() == null ? "" : " le " + bc.getDateLivraisonPrevue()) + ".",
                    lien(bc.getId()));
        }
        return dto(bc, null);
    }

    public TransitionBcDto annuler(Integer id, String motif, SessionUser su) {
        BonCommande bc = charger(id);
        String motifPropre = exigerMotif(motif, "d'annulation");
        String avant = bc.getEtat();
        if (!Set.of(BonCommande.ETAT_BROUILLON, BonCommande.ETAT_VALIDE, BonCommande.ETAT_ENVOYE).contains(avant)) {
            throw new IllegalStateException("Annulation impossible : le BC " + bc.getReference() + " est " + avant
                    + " (BROUILLON, VALIDE ou ENVOYE attendu).");
        }
        boolean auteurBrouillon = BonCommande.ETAT_BROUILLON.equals(avant) && Objects.equals(bc.getIdAcheteur(), su.getId());
        if (!Acces.aRole(su, Acces.RESPONSABLE_APPRO) && !auteurBrouillon) {
            throw new AccesRefuseException("Annulation réservée au Responsable Appro (ou à l'acheteur sur un brouillon).");
        }
        String blocage = blocageAnnulation(bc.getId());
        if (blocage != null) throw new IllegalStateException(blocage);

        bc.setEtat(BonCommande.ETAT_ANNULE);
        bc.setMotifClotureAnnulation(motifPropre);
        engagement.recalculerMontantEngage(bc);
        bc = bcRepo.save(bc);

        DemandeAchatPort da = daPort.getIfAvailable();
        if (da != null) {
            for (BonCommandeLigne l : bcLigneRepo.findByIdBcOrderByIdAsc(bc.getId())) {
                if (l.getIdDaLigne() != null) {
                    da.changerEtatLigne(l.getIdDaLigne(), "A_ACHETER", su.getId(),
                            "BC " + bc.getReference() + " annulé : " + motifPropre);
                }
            }
        }
        histo.tracer(TYPE_BC, bc.getId(), avant, BonCommande.ETAT_ANNULE, su.getId(), null, motifPropre);
        notifier(bc.getIdAcheteur(), "BC_ANNULE", "Bon de commande " + bc.getReference() + " annulé : " + motifPropre,
                bc.getId());
        return dto(bc, null);
    }

    public TransitionBcDto cloturer(Integer id, String motif, SessionUser su) {
        BonCommande bc = charger(id);
        if (!Acces.aRole(su, Acces.RESPONSABLE_APPRO)) {
            throw new AccesRefuseException("Clôture réservée au Responsable Appro.");
        }
        String avant = bc.getEtat();
        if (!BonCommande.ETAT_PARTIELLEMENT_RECU.equals(avant) && !BonCommande.ETAT_RECU.equals(avant)) {
            throw new IllegalStateException("Clôture impossible : le BC " + bc.getReference() + " est " + avant
                    + " (PARTIELLEMENT_RECU ou RECU attendu).");
        }
        String motifPropre = BonCommande.ETAT_PARTIELLEMENT_RECU.equals(avant)
                ? exigerMotif(motif, "de clôture (reliquat non livré)")
                : (motif == null || motif.isBlank() ? null : motif.trim());
        Long enCours = jdbc.queryForObject("""
                SELECT COUNT(*) FROM reception WHERE id_bc = ? AND etat IN ('BROUILLON', 'CONTROLE_QUALITE')""",
                Long.class, bc.getId());
        if (enCours != null && enCours > 0) {
            throw new IllegalStateException("Clôture impossible : " + enCours + " réception(s) en cours sur ce BC.");
        }
        bc.setEtat(BonCommande.ETAT_CLOTURE);
        bc.setMotifClotureAnnulation(motifPropre);
        engagement.recalculerMontantEngage(bc);
        bc = bcRepo.save(bc);
        histo.tracer(TYPE_BC, bc.getId(), avant, BonCommande.ETAT_CLOTURE, su.getId(), null, motifPropre);
        notifier(bc.getIdAcheteur(), "BC_CLOTURE", "Bon de commande " + bc.getReference() + " clôturé.", bc.getId());
        return dto(bc, null);
    }

    /**
     * Après une réception validée ou une requalification : RECU si toutes les lignes sont couvertes,
     * PARTIELLEMENT_RECU sinon ; puis recalcul de l'engagé. L'appelant a déjà mis à jour les cumuls.
     */
    public BonCommande majEtatApresReception(BonCommande bc, Integer idUser, String commentaire) {
        String avant = bc.getEtat();
        if (!Set.of(BonCommande.ETAT_ENVOYE, BonCommande.ETAT_PARTIELLEMENT_RECU, BonCommande.ETAT_RECU).contains(avant)) {
            throw new IllegalStateException("Le BC " + bc.getReference() + " est " + avant + " : réception impossible.");
        }
        boolean complet = bcLigneRepo.findByIdBcOrderByIdAsc(bc.getId()).stream()
                .allMatch(l -> l.getQteAccepteeCumulee().compareTo(l.getQteCommandee()) >= 0);
        String apres = complet ? BonCommande.ETAT_RECU : BonCommande.ETAT_PARTIELLEMENT_RECU;
        bc.setEtat(apres);
        engagement.recalculerMontantEngage(bc);
        bc = bcRepo.save(bc);
        if (!apres.equals(avant)) {
            histo.tracer(TYPE_BC, bc.getId(), avant, apres, idUser, null, commentaire);
        }
        return bc;
    }

    // ------------------------------------------------------------------ Lecture

    @Transactional(readOnly = true)
    public ActionsBcDto actions(Integer id, SessionUser su) {
        BonCommande bc = charger(id);
        String etat = bc.getEtat();
        boolean ra = Acces.aRole(su, Acces.RESPONSABLE_APPRO);
        boolean peutValider = false;
        boolean parDg = false;
        String motif = null;
        if (BonCommande.ETAT_BROUILLON.equals(etat)) {
            Autorite a = autoriteValidation(bc, su);
            peutValider = a.autorise();
            parDg = a.parDg() || (ra && estAuteur(bc, su.getId()));
            motif = a.autorise() ? null : a.motif();
        }
        boolean peutEnvoyer = BonCommande.ETAT_VALIDE.equals(etat)
                && (ra || Objects.equals(bc.getIdAcheteur(), su.getId()));
        boolean annulableEtat = Set.of(BonCommande.ETAT_BROUILLON, BonCommande.ETAT_VALIDE, BonCommande.ETAT_ENVOYE).contains(etat);
        boolean peutAnnuler = annulableEtat
                && (ra || (BonCommande.ETAT_BROUILLON.equals(etat) && Objects.equals(bc.getIdAcheteur(), su.getId())))
                && blocageAnnulation(bc.getId()) == null;
        boolean peutCloturer = ra && (BonCommande.ETAT_PARTIELLEMENT_RECU.equals(etat) || BonCommande.ETAT_RECU.equals(etat));
        boolean peutReceptionner = (BonCommande.ETAT_ENVOYE.equals(etat) || BonCommande.ETAT_PARTIELLEMENT_RECU.equals(etat))
                && Acces.aRole(su, Acces.MAGASINIER, Acces.RESPONSABLE_APPRO);
        return new ActionsBcDto(peutValider, peutEnvoyer, peutAnnuler, peutCloturer, peutReceptionner, parDg, motif);
    }

    /** PDF stocké à la validation ; aperçu généré à la volée tant que le BC n'est pas validé. */
    @Transactional(readOnly = true)
    public PdfBcDto pdf(Integer id) {
        BonCommande bc = charger(id);
        if (bc.getIdDocumentPdf() != null) {
            try {
                return new PdfBcDto(bc.getReference() + ".pdf",
                        fileStorage.loadAsResource(bc.getIdDocumentPdf()).getContentAsByteArray());
            } catch (IOException | IllegalArgumentException e) {
                // fichier absent du disque : on régénère
            }
        }
        return new PdfBcDto(bc.getReference() + (bc.getIdDocumentPdf() == null ? "-apercu" : "") + ".pdf", genererPdf(bc));
    }

    // ------------------------------------------------------------------ Interne

    private record Autorite(boolean autorise, boolean parDg, String mention, String motif) {}

    /** RG-DRT-A02 n°4 : Resp. Appro non auteur, sinon DG (rôle, titulaire ou délégué du poste_dg). */
    private Autorite autoriteValidation(BonCommande bc, SessionUser su) {
        if (su == null) return new Autorite(false, false, null, "Vous devez être connecté");
        boolean auteur = estAuteur(bc, su.getId());
        if (Acces.aRole(su, Acces.RESPONSABLE_APPRO) && !auteur) {
            return new Autorite(true, false, null, null);
        }
        if (Acces.aRole(su, Acces.DG)) {
            return new Autorite(true, true, null, null);
        }
        int posteDg = politique.getEntier("poste_dg", 0);
        if (posteDg > 0) {
            AutoriteApproService.ResolutionPosteDto r = autorite.verifierTitulaireOuDelegue(posteDg, su.getId(), MODULE_APPRO);
            if (r.autorise()) return new Autorite(true, true, r.mentionDelegation(), null);
        }
        if (auteur && Acces.aRole(su, Acces.RESPONSABLE_APPRO)) {
            return new Autorite(false, false, null,
                    "RG-DRT-A02 n°4 : vous êtes l'auteur de la consultation / l'acheteur de ce BC. "
                            + "La validation revient à un autre Responsable Appro ou au DG.");
        }
        return new Autorite(false, false, null, "Validation réservée au Responsable Appro (ou au DG).");
    }

    private boolean estAuteur(BonCommande bc, Integer idUser) {
        if (Objects.equals(bc.getIdAcheteur(), idUser)) return true;
        if (bc.getIdConsultation() == null) return false;
        Integer idAcheteurConsultation = jdbc.query("SELECT id_acheteur FROM consultation WHERE id = ?",
                rs -> rs.next() ? (Integer) rs.getObject(1) : null, bc.getIdConsultation());
        return Objects.equals(idAcheteurConsultation, idUser);
    }

    /** Retourne un commentaire de traçabilité ; lève 409 si le budget ne couvre pas l'engagement (sauf DG). */
    private String controlerBudget(BonCommande bc, BigDecimal aEngager, boolean parDg) {
        BudgetApproPort port = budgetPort.getIfAvailable();
        if (port == null) return null;
        BudgetApproPort.SituationBudgetDto s = port.situationAppro(bc.getIdUniteImputation(), bc.getExercice(),
                bc.getNatureBudget());
        BigDecimal disponible = s.disponible() == null ? BigDecimal.ZERO : s.disponible();
        BigDecimal apres = disponible.subtract(aEngager);
        String texte = "Engagement " + aEngager.toPlainString() + " Ar ; disponible avant " + disponible.toPlainString()
                + " Ar, après " + apres.toPlainString() + " Ar";
        if (!s.budgetExistant() || apres.signum() < 0) {
            if (!parDg) {
                throw new IllegalStateException("Budget insuffisant pour valider le BC " + bc.getReference() + " ("
                        + (s.budgetExistant() ? texte : "aucun budget validé pour l'unité / exercice / nature")
                        + "). Validation possible uniquement par le DG.");
            }
            return "Dépassement budgétaire accepté par le DG — " + texte;
        }
        return texte;
    }

    private String blocageAnnulation(Integer idBc) {
        Long validees = jdbc.queryForObject("SELECT COUNT(*) FROM reception WHERE id_bc = ? AND etat = 'VALIDEE'",
                Long.class, idBc);
        if (validees != null && validees > 0) {
            return "Annulation impossible : une réception validée existe sur ce BC (clôturez-le à la place).";
        }
        Long enCours = jdbc.queryForObject("""
                SELECT COUNT(*) FROM reception WHERE id_bc = ? AND etat IN ('BROUILLON', 'CONTROLE_QUALITE')""",
                Long.class, idBc);
        if (enCours != null && enCours > 0) {
            return "Annulation impossible : annulez d'abord les réceptions en cours sur ce BC.";
        }
        Long factures = jdbc.queryForObject("SELECT COUNT(*) FROM facture_fournisseur WHERE id_bc = ? AND etat <> 'ANNULEE'",
                Long.class, idBc);
        if (factures != null && factures > 0) {
            return "Annulation impossible : une facture non annulée existe sur ce BC.";
        }
        return null;
    }

    private byte[] genererPdf(BonCommande bc) {
        Map<String, Object> vars = jdbc.query("""
                SELECT d.libelle AS depot, s.adresse AS adresse_livraison, u.libelle AS unite,
                       COALESCE(ua.nom_complet, ua.login) AS acheteur, COALESCE(uv.nom_complet, uv.login) AS valideur,
                       c.reference AS consultation,
                       t.raison_sociale, t.adresse, t.nif, t.stat, t.email, t.telephone,
                       e.libelle AS ent_libelle, e.nif AS ent_nif, e.stat AS ent_stat, s.adresse AS ent_adresse
                FROM bon_commande bc
                JOIN tiers t ON t.id = bc.id_tiers
                JOIN depot d ON d.id = bc.id_depot
                JOIN site s ON s.id = d.id_site
                JOIN entite_legale e ON e.id = s.id_entite_legale
                JOIN unite_orga u ON u.id = bc.id_unite_imputation
                JOIN "user" ua ON ua.id = bc.id_acheteur
                LEFT JOIN "user" uv ON uv.id = bc.id_valideur
                LEFT JOIN consultation c ON c.id = bc.id_consultation
                WHERE bc.id = ?""", rs -> {
            if (!rs.next()) throw new IllegalArgumentException("Bon de commande introuvable : #" + bc.getId());
            Map<String, Object> b = new HashMap<>();
            b.put("reference", bc.getReference());
            b.put("versionContrat", bc.getVersionContrat());
            b.put("dateCommande", bc.getDateCommande());
            b.put("dateLivraisonPrevue", bc.getDateLivraisonPrevue());
            b.put("conditionsPaiement", bc.getConditionsPaiement());
            b.put("uniteImputation", rs.getString("unite"));
            b.put("exercice", bc.getExercice());
            b.put("depot", rs.getString("depot"));
            b.put("adresseLivraison", rs.getString("adresse_livraison"));
            b.put("acheteur", rs.getString("acheteur"));
            b.put("valideur", rs.getString("valideur"));
            b.put("consultation", rs.getString("consultation"));
            b.put("fraisAnnexesHt", bc.getFraisAnnexesHt());
            b.put("montantHt", bc.getMontantHt());
            b.put("montantTva", bc.getMontantTva());
            b.put("montantTtc", bc.getMontantTtc());
            Map<String, Object> f = new HashMap<>();
            f.put("raisonSociale", rs.getString("raison_sociale"));
            f.put("adresse", rs.getString("adresse"));
            f.put("nif", rs.getString("nif"));
            f.put("stat", rs.getString("stat"));
            f.put("email", rs.getString("email"));
            f.put("telephone", rs.getString("telephone"));
            Map<String, Object> e = new HashMap<>();
            e.put("raisonSociale", rs.getString("ent_libelle"));
            e.put("adresse", rs.getString("ent_adresse"));
            e.put("nif", rs.getString("ent_nif"));
            e.put("stat", rs.getString("ent_stat"));
            Map<String, Object> v = new HashMap<>();
            v.put("bc", b);
            v.put("fournisseur", f);
            v.put("entreprise", e);
            return v;
        }, bc.getId());
        List<Map<String, Object>> lignes = jdbc.query("""
                SELECT a.sku, a.libelle, um.libelle AS unite, l.qte_commandee, l.prix_unitaire_ht, l.taux_tva, l.montant_ht
                FROM bon_commande_ligne l
                JOIN article a ON a.id = l.id_article
                JOIN unite_mesure um ON um.id = l.id_unite
                WHERE l.id_bc = ? ORDER BY l.id""", (rs, i) -> {
            Map<String, Object> m = new HashMap<>();
            m.put("sku", rs.getString("sku"));
            m.put("libelle", rs.getString("libelle"));
            m.put("unite", rs.getString("unite"));
            m.put("qteCommandee", rs.getBigDecimal("qte_commandee"));
            m.put("prixUnitaireHt", rs.getBigDecimal("prix_unitaire_ht"));
            m.put("tauxTva", rs.getBigDecimal("taux_tva"));
            m.put("montantHt", rs.getBigDecimal("montant_ht"));
            return m;
        }, bc.getId());
        vars.put("lignes", lignes);
        return pdfService.generer("appro/bon-commande", vars);
    }

    private BonCommande charger(Integer id) {
        return bcRepo.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Bon de commande introuvable : #" + id));
    }

    private static void exigerEtat(BonCommande bc, String attendu) {
        if (!attendu.equals(bc.getEtat())) {
            throw new IllegalStateException("Le BC " + bc.getReference() + " est " + bc.getEtat()
                    + " (" + attendu + " attendu).");
        }
    }

    private static String exigerMotif(String motif, String quoi) {
        if (motif == null || motif.isBlank()) {
            throw new IllegalArgumentException("Le motif " + quoi + " est obligatoire.");
        }
        return motif.trim();
    }

    private void notifier(Integer idUser, String type, String message, Integer idBc) {
        NotificationService ns = notifications.getIfAvailable();
        if (ns != null && idUser != null) {
            ns.notifierModule(idUser, MODULE_APPRO, type, message, lien(idBc));
        }
    }

    private static String lien(Integer idBc) {
        return "/appro/commandes/" + idBc;
    }

    private static TransitionBcDto dto(BonCommande bc, String mention) {
        return new TransitionBcDto(bc.getId(), bc.getReference(), bc.getEtat(), bc.getMontantEngageHt(),
                bc.getIdDocumentPdf(), mention);
    }
}
