package s5.itu.projetgestion.service.approvisionnement.socle;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import s5.itu.projetgestion.model.approvisionnement.socle.PolitiqueAppro;
import s5.itu.projetgestion.repository.approvisionnement.socle.PolitiqueApproRepository;
import s5.itu.projetgestion.service.approvisionnement.referentiel.ArticleReferentielService;
import s5.itu.projetgestion.service.approvisionnement.port.PolitiqueApproService;

@Service
@Transactional
public class PolitiqueApproServiceImpl implements PolitiqueApproService {

    private final PolitiqueApproRepository repo;

    public PolitiqueApproServiceImpl(PolitiqueApproRepository repo) {
        this.repo = repo;
    }

    @Override
    @Transactional(readOnly = true)
    public List<ParametrePolitiqueDto> lister() {
        return repo.findAllByOrderByCleAsc().stream().map(this::toDto).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public String getValeur(String cle) {
        return repo.findByCle(cle).map(PolitiqueAppro::getValeur).orElse(null);
    }

    @Override
    @Transactional(readOnly = true)
    public BigDecimal getDecimal(String cle, BigDecimal defaut) {
        String val = getValeur(cle);
        if (val == null || val.isBlank()) return defaut;
        try {
            return new BigDecimal(val.trim());
        } catch (NumberFormatException e) {
            return defaut;
        }
    }

    @Override
    @Transactional(readOnly = true)
    public int getEntier(String cle, int defaut) {
        String val = getValeur(cle);
        if (val == null || val.isBlank()) return defaut;
        try {
            return Integer.parseInt(val.trim());
        } catch (NumberFormatException e) {
            return defaut;
        }
    }

    @Override
    public ParametrePolitiqueDto modifier(String cle, String valeur, Integer idUser) {
        PolitiqueAppro p = repo.findByCle(cle)
                .orElseThrow(() -> new IllegalArgumentException("Paramètre de politique introuvable : " + cle));
        p.setValeur(normaliserEtValider(cle, valeur));
        p.setDateModification(LocalDateTime.now());
        p.setIdUserModification(idUser);
        return toDto(repo.save(p));
    }

    /**
     * Paramètres qui encadrent l'intervention du DG : seuls le DG peut les modifier (RG-REF-A08, RG-CON-10),
     * sinon la Finance ou l'ADMIN pourraient relever le seuil ou retirer une catégorie pour se passer du DG.
     */
    public static final Set<String> CLES_RESERVEES_DG = Set.of(
            "seuil_arbitrage_dg_ar", "categories_arbitrage_dg", "seuil_ecart_inventaire_dg_ar");

    private static final Set<String> CLES_ENTIER_POSITIF = Set.of("poste_daf", "poste_dg");
    private static final Set<String> CLES_JOURS = Set.of(
            "seuil_avenant_delai_jours", "preavis_echeance_facture_jours", "delai_separation_rib_paiement_jours");
    private static final Set<String> CLES_POURCENTAGE = Set.of(
            "plafond_surplus_reception_pct", "tolerance_prix_pct", "tolerance_qte_facture_pct");
    private static final Set<String> CLES_MONTANT = Set.of("seuil_arbitrage_dg_ar", "seuil_ecart_inventaire_dg_ar");

    /** Contrôle de type et de bornes par clé ; renvoie la valeur normalisée à enregistrer. */
    static String normaliserEtValider(String cle, String valeur) {
        if (valeur == null || valeur.isBlank()) {
            throw new IllegalArgumentException("La valeur du paramètre « " + cle + " » est obligatoire.");
        }
        String v = valeur.trim();
        if (CLES_ENTIER_POSITIF.contains(cle)) {
            return String.valueOf(entier(cle, v, 1, Integer.MAX_VALUE));
        }
        if (CLES_JOURS.contains(cle)) {
            return String.valueOf(entier(cle, v, 0, 3650));
        }
        if ("min_proformas".equals(cle)) {
            return String.valueOf(entier(cle, v, 1, 20));
        }
        if ("note_qualite_defaut".equals(cle)) {
            return decimal(cle, v, BigDecimal.ZERO, new BigDecimal("20")).toPlainString();
        }
        if (CLES_POURCENTAGE.contains(cle)) {
            return decimal(cle, v, BigDecimal.ZERO, new BigDecimal("100")).toPlainString();
        }
        if (CLES_MONTANT.contains(cle)) {
            return decimal(cle, v, BigDecimal.ZERO, null).toPlainString();
        }
        if ("engagement_base".equals(cle)) {
            String u = v.toUpperCase(Locale.ROOT);
            if (!u.equals("HT") && !u.equals("TTC")) {
                throw new IllegalArgumentException("« engagement_base » doit valoir HT ou TTC.");
            }
            return u;
        }
        if ("poids_equilibre".equals(cle)) {
            String[] parts = v.split("/");
            if (parts.length != 4) {
                throw new IllegalArgumentException("« poids_equilibre » doit contenir 4 poids séparés par « / » (prix/délai/paiement/qualité).");
            }
            BigDecimal somme = BigDecimal.ZERO;
            List<String> normes = new ArrayList<>();
            for (String part : parts) {
                BigDecimal w = decimal(cle, part.trim(), BigDecimal.ZERO, new BigDecimal("100"));
                somme = somme.add(w);
                normes.add(w.toPlainString());
            }
            if (somme.compareTo(new BigDecimal("100")) != 0) {
                throw new IllegalArgumentException("La somme des poids doit être égale à 100 (actuellement " + somme.toPlainString() + ").");
            }
            return String.join("/", normes);
        }
        if ("categories_arbitrage_dg".equals(cle)) {
            Set<String> cats = new LinkedHashSet<>();
            for (String part : v.split(",")) {
                String c = part.trim().toUpperCase(Locale.ROOT);
                if (c.isEmpty()) continue;
                if (!ArticleReferentielService.CATEGORIES.contains(c)) {
                    throw new IllegalArgumentException("Catégorie inconnue : « " + part.trim() + " ». Valeurs possibles : "
                            + String.join(", ", new TreeSet<>(ArticleReferentielService.CATEGORIES)) + ".");
                }
                cats.add(c);
            }
            if (cats.isEmpty()) {
                throw new IllegalArgumentException("Indiquez au moins une catégorie soumise à l'arbitrage DG.");
            }
            return String.join(",", cats);
        }
        return v;
    }

    private static int entier(String cle, String v, int min, int max) {
        try {
            int n = Integer.parseInt(v);
            if (n < min || n > max) throw new NumberFormatException();
            return n;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("« " + cle + " » doit être un entier entre " + min + " et " + max + ".");
        }
    }

    private static BigDecimal decimal(String cle, String v, BigDecimal min, BigDecimal max) {
        try {
            BigDecimal d = new BigDecimal(v.replace(',', '.').replace(" ", ""));
            if (d.compareTo(min) < 0 || (max != null && d.compareTo(max) > 0)) throw new NumberFormatException();
            return d.stripTrailingZeros().scale() < 0 ? d.setScale(0) : d.stripTrailingZeros();
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("« " + cle + " » doit être un nombre"
                    + (max == null ? " positif ou nul." : " entre " + min.toPlainString() + " et " + max.toPlainString() + "."));
        }
    }

    private ParametrePolitiqueDto toDto(PolitiqueAppro p) {
        return new ParametrePolitiqueDto(p.getId(), p.getCle(), p.getValeur(),
                p.getDescription(), p.getDateModification(), p.getIdUserModification());
    }
}
