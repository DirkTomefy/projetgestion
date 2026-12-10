package s5.itu.projetgestion.service.approvisionnement.referentiel;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import s5.itu.projetgestion.model.approvisionnement.referentiel.Article;
import s5.itu.projetgestion.model.approvisionnement.referentiel.CoordonneesBancairesTiers;
import s5.itu.projetgestion.model.approvisionnement.referentiel.TarifFournisseur;
import s5.itu.projetgestion.model.approvisionnement.referentiel.Tiers;
import s5.itu.projetgestion.model.approvisionnement.referentiel.UniteMesure;
import s5.itu.projetgestion.repository.approvisionnement.referentiel.ArticleRepository;
import s5.itu.projetgestion.repository.approvisionnement.referentiel.CoordonneesBancairesTiersRepository;
import s5.itu.projetgestion.repository.approvisionnement.referentiel.TarifFournisseurRepository;
import s5.itu.projetgestion.repository.approvisionnement.referentiel.TiersRepository;
import s5.itu.projetgestion.repository.approvisionnement.referentiel.UniteMesureRepository;

@Service
@Transactional
public class FournisseurReferentielService {

    public static final Set<String> TYPES_TIERS = Set.of("FOURNISSEUR", "CLIENT", "MIXTE");
    public static final Set<String> STATUTS_TIERS = Set.of("ACTIF", "INACTIF");

    private final TiersRepository tiersRepo;
    private final CoordonneesBancairesTiersRepository ribRepo;
    private final TarifFournisseurRepository tarifRepo;
    private final ArticleRepository articleRepo;
    private final UniteMesureRepository uniteRepo;

    public FournisseurReferentielService(TiersRepository tiersRepo,
                                         CoordonneesBancairesTiersRepository ribRepo,
                                         TarifFournisseurRepository tarifRepo,
                                         ArticleRepository articleRepo,
                                         UniteMesureRepository uniteRepo) {
        this.tiersRepo = tiersRepo;
        this.ribRepo = ribRepo;
        this.tarifRepo = tarifRepo;
        this.articleRepo = articleRepo;
        this.uniteRepo = uniteRepo;
    }

    // --- DTOs ---

    public record TiersRequest(
            String code,
            String type,
            String raisonSociale,
            String nif,
            String stat,
            String adresse,
            String email,
            String telephone,
            Integer delaiPaiement,
            String devise,
            BigDecimal noteQualite,
            String statut
    ) {}

    public record RibRequest(
            String banque,
            String agence,
            String titulaire,
            String iban,
            LocalDate dateDebut,
            LocalDate dateFin,
            Boolean actif
    ) {}

    public record TarifRequest(
            Integer idArticle,
            Integer idUnite,
            BigDecimal prixHt,
            Integer delaiLivraisonJours,
            LocalDate dateDebut,
            LocalDate dateFin
    ) {}

    public record TarifDto(
            Integer id,
            Integer idTiers,
            Integer idArticle,
            String articleSku,
            String articleLibelle,
            Integer idUnite,
            String uniteCode,
            String uniteLibelle,
            BigDecimal prixHt,
            Integer delaiLivraisonJours,
            LocalDate dateDebut,
            LocalDate dateFin
    ) {}

    // --- Tiers ---

    @Transactional(readOnly = true)
    public List<Tiers> listerTiers(String q, String type, String statut) {
        String filtreQ = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        String filtreType = type == null || type.isBlank() ? null : type.trim().toUpperCase(Locale.ROOT);
        String filtreStatut = statut == null || statut.isBlank() ? null : statut.trim().toUpperCase(Locale.ROOT);

        return tiersRepo.findAllByOrderByRaisonSocialeAsc().stream()
                .filter(t -> filtreType == null || filtreType.equals(t.getType()))
                .filter(t -> filtreStatut == null || filtreStatut.equals(t.getStatut()))
                .filter(t -> filtreQ.isEmpty()
                        || t.getCode().toLowerCase(Locale.ROOT).contains(filtreQ)
                        || t.getRaisonSociale().toLowerCase(Locale.ROOT).contains(filtreQ)
                        || (t.getNif() != null && t.getNif().toLowerCase(Locale.ROOT).contains(filtreQ)))
                .toList();
    }

    @Transactional(readOnly = true)
    public Tiers lireTiers(Integer id) {
        return tiersRepo.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Tiers introuvable : " + id));
    }

    public Tiers creerTiers(TiersRequest req) {
        if (req == null) throw new IllegalArgumentException("Données fournisseur requises.");
        String code = normaliserCode(req.code(), "Code tiers");
        String raisonSociale = exigerTexte(req.raisonSociale(), "Raison sociale");
        if (tiersRepo.existsByCodeIgnoreCase(code)) {
            throw new IllegalArgumentException("Un tiers avec le code '" + code + "' existe déjà.");
        }

        Tiers t = new Tiers();
        t.setCode(code);
        t.setType(validerEnum(req.type() == null || req.type().isBlank() ? "FOURNISSEUR" : req.type(), TYPES_TIERS, "Type tiers"));
        t.setRaisonSociale(raisonSociale);
        t.setNif(trimNullable(req.nif()));
        t.setStat(trimNullable(req.stat()));
        t.setAdresse(trimNullable(req.adresse()));
        t.setEmail(trimNullable(req.email()));
        t.setTelephone(trimNullable(req.telephone()));
        t.setDelaiPaiement(validerDelai(req.delaiPaiement() != null ? req.delaiPaiement() : 30));
        t.setDevise(req.devise() == null || req.devise().isBlank() ? "MGA" : req.devise().trim().toUpperCase(Locale.ROOT));
        t.setNoteQualite(validerNote(req.noteQualite() != null ? req.noteQualite() : new BigDecimal("12.00")));
        t.setStatut(validerEnum(req.statut() == null || req.statut().isBlank() ? "ACTIF" : req.statut(), STATUTS_TIERS, "Statut tiers"));
        t.setDateCreation(LocalDateTime.now());
        return tiersRepo.save(t);
    }

    public Tiers modifierTiers(Integer id, TiersRequest req) {
        if (req == null) throw new IllegalArgumentException("Données fournisseur requises.");
        Tiers t = lireTiers(id);
        String code = normaliserCode(req.code(), "Code tiers");
        String raisonSociale = exigerTexte(req.raisonSociale(), "Raison sociale");
        if (tiersRepo.existsByCodeIgnoreCaseAndIdNot(code, id)) {
            throw new IllegalArgumentException("Un autre tiers porte déjà le code '" + code + "'.");
        }

        t.setCode(code);
        if (req.type() != null && !req.type().isBlank()) {
            t.setType(validerEnum(req.type(), TYPES_TIERS, "Type tiers"));
        }
        t.setRaisonSociale(raisonSociale);
        t.setNif(trimNullable(req.nif()));
        t.setStat(trimNullable(req.stat()));
        t.setAdresse(trimNullable(req.adresse()));
        t.setEmail(trimNullable(req.email()));
        t.setTelephone(trimNullable(req.telephone()));
        if (req.delaiPaiement() != null) t.setDelaiPaiement(validerDelai(req.delaiPaiement()));
        if (req.devise() != null && !req.devise().isBlank()) t.setDevise(req.devise().trim().toUpperCase(Locale.ROOT));
        if (req.noteQualite() != null) t.setNoteQualite(validerNote(req.noteQualite()));
        if (req.statut() != null && !req.statut().isBlank()) {
            t.setStatut(validerEnum(req.statut(), STATUTS_TIERS, "Statut tiers"));
        }
        return tiersRepo.save(t);
    }

    public Tiers changerStatut(Integer id, String statut) {
        Tiers t = lireTiers(id);
        t.setStatut(validerEnum(statut, STATUTS_TIERS, "Statut tiers"));
        return tiersRepo.save(t);
    }

    // --- Coordonnées bancaires (RIB) ---

    /** RIB tel que lu par un rôle autre que Finance : IBAN masqué (seule la Finance, qui paie, voit le numéro complet). */
    public record RibDto(Integer id, Integer idTiers, String banque, String agence, String titulaire, String iban,
                         boolean ibanMasque, java.time.LocalDate dateDebut, java.time.LocalDate dateFin, boolean actif,
                         Integer idUserSaisie, java.time.LocalDateTime dateSaisie) {
        static RibDto de(CoordonneesBancairesTiers r, boolean complet) {
            return new RibDto(r.getId(), r.getIdTiers(), r.getBanque(), r.getAgence(), r.getTitulaire(),
                    complet ? r.getIban() : masquerIban(r.getIban()), !complet, r.getDateDebut(), r.getDateFin(),
                    r.isActif(), r.getIdUserSaisie(), r.getDateSaisie());
        }
    }

    /** « MG46 0000 2000 0200 0000 0000 002 » → « MG46 •••• •••• 0002 » : pays + clé et 4 derniers caractères. */
    public static String masquerIban(String iban) {
        if (iban == null) return null;
        String c = iban.replaceAll("\\s", "");
        if (c.length() <= 8) return "•••• " + c.substring(Math.max(0, c.length() - 2));
        return c.substring(0, 4) + " •••• •••• " + c.substring(c.length() - 4);
    }

    /** Lecture des RIB : numéro complet pour la Finance, masqué pour les autres lecteurs. */
    @Transactional(readOnly = true)
    public List<RibDto> listerRibs(Integer idTiers, boolean ibanComplet) {
        return listerRibs(idTiers).stream().map(r -> RibDto.de(r, ibanComplet)).toList();
    }

    @Transactional(readOnly = true)
    public List<CoordonneesBancairesTiers> listerRibs(Integer idTiers) {
        verifierTiersExiste(idTiers);
        return ribRepo.findByIdTiersOrderByActifDescDateDebutDescIdDesc(idTiers);
    }

    public CoordonneesBancairesTiers creerRib(Integer idTiers, RibRequest req) {
        return creerRib(idTiers, req, null);
    }

    public CoordonneesBancairesTiers creerRib(Integer idTiers, RibRequest req, Integer idUser) {
        verifierTiersExiste(idTiers);
        if (req == null) throw new IllegalArgumentException("Données RIB requises.");
        String banque = exigerTexte(req.banque(), "Banque");
        String titulaire = exigerTexte(req.titulaire(), "Titulaire");
        String iban = exigerTexte(req.iban(), "IBAN / RIB");
        LocalDate dateDebut = req.dateDebut() != null ? req.dateDebut() : LocalDate.now();
        LocalDate dateFin = req.dateFin();
        if (dateFin != null && dateFin.isBefore(dateDebut)) {
            throw new IllegalArgumentException("La date de fin du RIB ne peut pas être antérieure à la date de début.");
        }
        boolean actif = req.actif() == null || req.actif();

        if (actif) {
            cloturerRibsActifs(idTiers, null, dateDebut);
        }

        CoordonneesBancairesTiers rib = new CoordonneesBancairesTiers();
        rib.setIdTiers(idTiers);
        rib.setBanque(banque);
        rib.setAgence(trimNullable(req.agence()));
        rib.setTitulaire(titulaire);
        rib.setIban(iban);
        rib.setDateDebut(dateDebut);
        rib.setDateFin(dateFin);
        rib.setActif(actif);
        rib.setIdUserSaisie(idUser);
        rib.setDateSaisie(LocalDateTime.now());
        return ribRepo.save(rib);
    }

    public CoordonneesBancairesTiers modifierRib(Integer idTiers, Integer idRib, RibRequest req) {
        return modifierRib(idTiers, idRib, req, null);
    }

    public CoordonneesBancairesTiers modifierRib(Integer idTiers, Integer idRib, RibRequest req, Integer idUser) {
        verifierTiersExiste(idTiers);
        if (req == null) throw new IllegalArgumentException("Données RIB requises.");
        CoordonneesBancairesTiers rib = ribRepo.findById(idRib)
                .orElseThrow(() -> new IllegalArgumentException("RIB introuvable : " + idRib));
        if (!Objects.equals(rib.getIdTiers(), idTiers)) {
            throw new IllegalArgumentException("Ce RIB n'appartient pas au tiers #" + idTiers);
        }

        String banque = exigerTexte(req.banque(), "Banque");
        String titulaire = exigerTexte(req.titulaire(), "Titulaire");
        String iban = exigerTexte(req.iban(), "IBAN / RIB");
        LocalDate dateDebut = req.dateDebut() != null ? req.dateDebut() : rib.getDateDebut();
        LocalDate dateFin = req.dateFin();
        if (dateFin != null && dateFin.isBefore(dateDebut)) {
            throw new IllegalArgumentException("La date de fin du RIB ne peut pas être antérieure à la date de début.");
        }
        boolean actif = req.actif() != null ? req.actif() : rib.isActif();

        if (actif) {
            cloturerRibsActifs(idTiers, idRib, dateDebut);
        }

        rib.setBanque(banque);
        rib.setAgence(trimNullable(req.agence()));
        rib.setTitulaire(titulaire);
        rib.setIban(iban);
        rib.setDateDebut(dateDebut);
        rib.setDateFin(dateFin);
        rib.setActif(actif);
        if (idUser != null) rib.setIdUserSaisie(idUser);
        rib.setDateSaisie(LocalDateTime.now());
        return ribRepo.save(rib);
    }

    private void cloturerRibsActifs(Integer idTiers, Integer idExclu, LocalDate dateDebutNouveau) {
        List<CoordonneesBancairesTiers> actifs = ribRepo.findByIdTiersAndActifTrue(idTiers);
        for (CoordonneesBancairesTiers ancien : actifs) {
            if (idExclu != null && Objects.equals(ancien.getId(), idExclu)) continue;
            if (dateDebutNouveau.isBefore(ancien.getDateDebut())) {
                throw new IllegalArgumentException(
                        "La date de début du nouveau RIB (" + dateDebutNouveau
                                + ") ne peut pas être antérieure à celle du RIB actif actuel (" + ancien.getDateDebut() + ").");
            }
            ancien.setActif(false);
            ancien.setDateFin(dateDebutNouveau);
            ribRepo.save(ancien);
        }
    }

    // --- Tarifs fournisseur ---

    @Transactional(readOnly = true)
    public List<TarifDto> listerTarifs(Integer idTiers, Integer idArticle) {
        verifierTiersExiste(idTiers);
        List<TarifFournisseur> tarifs = idArticle == null
                ? tarifRepo.findByIdTiersOrderByIdArticleAscDateDebutDesc(idTiers)
                : tarifRepo.findByIdTiersAndIdArticleOrderByDateDebutDesc(idTiers, idArticle);
        Map<Integer, Article> articles = articleRepo.findAll().stream()
                .collect(Collectors.toMap(Article::getId, Function.identity()));
        Map<Integer, UniteMesure> unites = uniteRepo.findAll().stream()
                .collect(Collectors.toMap(UniteMesure::getId, Function.identity()));
        return tarifs.stream()
                .map(t -> toTarifDto(t, articles.get(t.getIdArticle()), unites.get(t.getIdUnite())))
                .toList();
    }

    public TarifDto creerTarif(Integer idTiers, TarifRequest req) {
        verifierTiersExiste(idTiers);
        if (req == null) throw new IllegalArgumentException("Données de tarif requises.");
        Article article = exigerArticle(req.idArticle());
        UniteMesure unite = exigerUnite(req.idUnite());
        BigDecimal prixHt = validerPrix(req.prixHt());
        int delai = validerDelai(req.delaiLivraisonJours() != null ? req.delaiLivraisonJours() : 0);
        LocalDate dateDebut = req.dateDebut();
        LocalDate dateFin = req.dateFin();
        validerDatesTarif(dateDebut, dateFin);
        verifierNonChevauchement(idTiers, article.getId(), unite.getId(), dateDebut, dateFin, null);

        TarifFournisseur tarif = new TarifFournisseur();
        tarif.setIdTiers(idTiers);
        tarif.setIdArticle(article.getId());
        tarif.setIdUnite(unite.getId());
        tarif.setPrixHt(prixHt);
        tarif.setDelaiLivraisonJours(delai);
        tarif.setDateDebut(dateDebut);
        tarif.setDateFin(dateFin);
        return toTarifDto(tarifRepo.save(tarif), article, unite);
    }

    public TarifDto modifierTarif(Integer idTiers, Integer idTarif, TarifRequest req) {
        verifierTiersExiste(idTiers);
        if (req == null) throw new IllegalArgumentException("Données de tarif requises.");
        TarifFournisseur tarif = tarifRepo.findById(idTarif)
                .orElseThrow(() -> new IllegalArgumentException("Tarif introuvable : " + idTarif));
        if (!Objects.equals(tarif.getIdTiers(), idTiers)) {
            throw new IllegalArgumentException("Ce tarif n'appartient pas au tiers #" + idTiers);
        }
        Article article = exigerArticle(req.idArticle() != null ? req.idArticle() : tarif.getIdArticle());
        UniteMesure unite = exigerUnite(req.idUnite() != null ? req.idUnite() : tarif.getIdUnite());
        BigDecimal prixHt = validerPrix(req.prixHt());
        int delai = validerDelai(req.delaiLivraisonJours() != null ? req.delaiLivraisonJours() : tarif.getDelaiLivraisonJours());
        LocalDate dateDebut = req.dateDebut();
        LocalDate dateFin = req.dateFin();
        validerDatesTarif(dateDebut, dateFin);
        verifierNonChevauchement(idTiers, article.getId(), unite.getId(), dateDebut, dateFin, idTarif);

        tarif.setIdArticle(article.getId());
        tarif.setIdUnite(unite.getId());
        tarif.setPrixHt(prixHt);
        tarif.setDelaiLivraisonJours(delai);
        tarif.setDateDebut(dateDebut);
        tarif.setDateFin(dateFin);
        return toTarifDto(tarifRepo.save(tarif), article, unite);
    }

    public void supprimerTarif(Integer idTiers, Integer idTarif) {
        TarifFournisseur tarif = tarifRepo.findById(idTarif)
                .orElseThrow(() -> new IllegalArgumentException("Tarif introuvable : " + idTarif));
        if (!Objects.equals(tarif.getIdTiers(), idTiers)) {
            throw new IllegalArgumentException("Ce tarif n'appartient pas au tiers #" + idTiers);
        }
        tarifRepo.delete(tarif);
    }

    private void verifierNonChevauchement(Integer idTiers, Integer idArticle, Integer idUnite,
                                          LocalDate debut, LocalDate fin, Integer idExclu) {
        List<TarifFournisseur> existants = tarifRepo.findByIdTiersAndIdArticleAndIdUnite(idTiers, idArticle, idUnite);
        for (TarifFournisseur e : existants) {
            if (idExclu != null && Objects.equals(e.getId(), idExclu)) continue;
            boolean finApresAutreDebut = fin == null || !fin.isBefore(e.getDateDebut());
            boolean autreFinApresDebut = e.getDateFin() == null || !e.getDateFin().isBefore(debut);
            if (finApresAutreDebut && autreFinApresDebut) {
                throw new IllegalArgumentException(
                        "Chevauchement de période détecté pour ce fournisseur, cet article et cette unité.");
            }
        }
    }

    // --- Helpers ---

    private void verifierTiersExiste(Integer idTiers) {
        if (idTiers == null || !tiersRepo.existsById(idTiers)) {
            throw new IllegalArgumentException("Tiers introuvable : " + idTiers);
        }
    }

    private Article exigerArticle(Integer idArticle) {
        if (idArticle == null) throw new IllegalArgumentException("L'article est obligatoire.");
        return articleRepo.findById(idArticle)
                .orElseThrow(() -> new IllegalArgumentException("Article introuvable : " + idArticle));
    }

    private UniteMesure exigerUnite(Integer idUnite) {
        if (idUnite == null) throw new IllegalArgumentException("L'unité de mesure est obligatoire.");
        return uniteRepo.findById(idUnite)
                .orElseThrow(() -> new IllegalArgumentException("Unité introuvable : " + idUnite));
    }

    private void validerDatesTarif(LocalDate dateDebut, LocalDate dateFin) {
        if (dateDebut == null) throw new IllegalArgumentException("La date de début du tarif est obligatoire.");
        if (dateFin != null && dateFin.isBefore(dateDebut)) {
            throw new IllegalArgumentException("La date de fin du tarif ne peut pas être antérieure à la date de début.");
        }
    }

    private BigDecimal validerPrix(BigDecimal prix) {
        if (prix == null || prix.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("Le prix HT doit être positif ou nul.");
        }
        return prix.setScale(2, RoundingMode.HALF_UP);
    }

    private int validerDelai(Integer delai) {
        if (delai == null || delai < 0) {
            throw new IllegalArgumentException("Le délai doit être positif ou nul.");
        }
        return delai;
    }

    private BigDecimal validerNote(BigDecimal note) {
        if (note.compareTo(BigDecimal.ZERO) < 0 || note.compareTo(new BigDecimal("20")) > 0) {
            throw new IllegalArgumentException("La note qualité doit être comprise entre 0 et 20.");
        }
        return note.setScale(2, RoundingMode.HALF_UP);
    }

    private String validerEnum(String valeur, Set<String> autorises, String champ) {
        if (valeur == null || valeur.isBlank()) throw new IllegalArgumentException(champ + " obligatoire.");
        String norm = valeur.trim().toUpperCase(Locale.ROOT);
        if (!autorises.contains(norm)) {
            throw new IllegalArgumentException(champ + " invalide : " + valeur);
        }
        return norm;
    }

    private String normaliserCode(String code, String champ) {
        if (code == null || code.isBlank()) throw new IllegalArgumentException(champ + " obligatoire.");
        return code.trim().toUpperCase(Locale.ROOT);
    }

    private String exigerTexte(String val, String champ) {
        if (val == null || val.isBlank()) throw new IllegalArgumentException(champ + " obligatoire.");
        return val.trim();
    }

    private String trimNullable(String val) {
        return val == null || val.isBlank() ? null : val.trim();
    }

    private TarifDto toTarifDto(TarifFournisseur t, Article a, UniteMesure u) {
        return new TarifDto(
                t.getId(), t.getIdTiers(),
                t.getIdArticle(), a != null ? a.getSku() : null, a != null ? a.getLibelle() : null,
                t.getIdUnite(), u != null ? u.getCode() : null, u != null ? u.getLibelle() : null,
                t.getPrixHt(), t.getDelaiLivraisonJours(), t.getDateDebut(), t.getDateFin()
        );
    }
}
