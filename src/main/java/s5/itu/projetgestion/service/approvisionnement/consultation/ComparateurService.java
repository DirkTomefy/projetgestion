package s5.itu.projetgestion.service.approvisionnement.consultation;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Service;

/**
 * Moteur de comparaison multicritère des pro-formas (Bloc A2 — RG-CON-04, RG-CON-05, RG-CON-06, RG-CON-08).
 * Calcul 100% déterministe en BigDecimal (divisions intermédiaires échelle 10 HALF_UP, score final échelle 2 HALF_UP).
 */
@Service
public class ComparateurService {

    private static final int SCALE_INTERMEDIAIRE = 10;
    private static final BigDecimal CENT = new BigDecimal("100.00");
    private static final BigDecimal VINGT = new BigDecimal("20");

    public enum ProfilPonderation {
        PRIX(new BigDecimal("60.00"), new BigDecimal("20.00"), new BigDecimal("10.00"), new BigDecimal("10.00")),
        URGENCE(new BigDecimal("30.00"), new BigDecimal("50.00"), new BigDecimal("10.00"), new BigDecimal("10.00")),
        TRESORERIE(new BigDecimal("30.00"), new BigDecimal("20.00"), new BigDecimal("40.00"), new BigDecimal("10.00")),
        EQUILIBRE(new BigDecimal("40.00"), new BigDecimal("30.00"), new BigDecimal("15.00"), new BigDecimal("15.00"));

        private final Poids poids;

        ProfilPonderation(BigDecimal prix, BigDecimal delai, BigDecimal paiement, BigDecimal qualite) {
            this.poids = new Poids(prix, delai, paiement, qualite);
        }

        public Poids poids() {
            return poids;
        }
    }

    public record Poids(BigDecimal prix, BigDecimal delai, BigDecimal paiement, BigDecimal qualite) {
        public Poids normalise() {
            return new Poids(
                    prix == null ? null : prix.setScale(2, RoundingMode.HALF_UP),
                    delai == null ? null : delai.setScale(2, RoundingMode.HALF_UP),
                    paiement == null ? null : paiement.setScale(2, RoundingMode.HALF_UP),
                    qualite == null ? null : qualite.setScale(2, RoundingMode.HALF_UP)
            );
        }
    }

    public record OffreComparaison(
            Integer idProforma,
            Integer idTiers,
            String fournisseur,
            BigDecimal coutGlobalHt,
            int delaiLivraison,
            int delaiPaiement,
            BigDecimal noteQualite
    ) {}

    public record ResultatOffre(
            Integer idProforma,
            Integer idTiers,
            String fournisseur,
            BigDecimal coutGlobalHt,
            int delaiLivraison,
            int delaiPaiement,
            BigDecimal noteQualite,
            BigDecimal sPrix,
            BigDecimal sDelai,
            BigDecimal sPaiement,
            BigDecimal sQualite,
            BigDecimal scoreGlobal,
            int rang,
            boolean recommandee,
            String avantagesInconvenients
    ) {}

    public Poids poidsDuProfil(String nomProfil) {
        if (nomProfil == null || nomProfil.isBlank()) {
            return ProfilPonderation.EQUILIBRE.poids();
        }
        try {
            return ProfilPonderation.valueOf(nomProfil.trim().toUpperCase(Locale.ROOT)).poids();
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(
                    "Profil de pondération inconnu : " + nomProfil + " (attendus : PRIX, URGENCE, TRESORERIE, EQUILIBRE).");
        }
    }

    public Poids validerPoids(Poids poids) {
        if (poids == null || poids.prix() == null || poids.delai() == null
                || poids.paiement() == null || poids.qualite() == null) {
            throw new IllegalArgumentException("Les quatre poids (prix, délai, paiement, qualité) sont obligatoires.");
        }
        Poids n = poids.normalise();
        verifierBorne(n.prix(), "w_prix");
        verifierBorne(n.delai(), "w_delai");
        verifierBorne(n.paiement(), "w_paiement");
        verifierBorne(n.qualite(), "w_qualite");
        BigDecimal somme = n.prix().add(n.delai()).add(n.paiement()).add(n.qualite()).setScale(2, RoundingMode.HALF_UP);
        if (somme.compareTo(CENT) != 0) {
            throw new IllegalArgumentException(
                    "La somme des poids doit être exactement égale à 100.00 (actuellement : " + somme + ").");
        }
        return n;
    }

    public List<ResultatOffre> comparer(List<OffreComparaison> offres, ProfilPonderation profil) {
        if (profil == null) {
            throw new IllegalArgumentException("Le profil de pondération est obligatoire.");
        }
        return comparer(offres, profil.poids());
    }

    public List<ResultatOffre> comparer(List<OffreComparaison> offres, Poids poidsBruts) {
        Poids poids = validerPoids(poidsBruts);
        if (offres == null || offres.isEmpty()) {
            return List.of();
        }

        for (OffreComparaison o : offres) {
            if (o.coutGlobalHt() == null || o.coutGlobalHt().signum() < 0) {
                throw new IllegalArgumentException("Le coût global d'une offre doit être positif ou nul.");
            }
            if (o.delaiLivraison() < 0 || o.delaiPaiement() < 0) {
                throw new IllegalArgumentException("Les délais de livraison et de paiement doivent être positifs ou nuls.");
            }
            if (o.noteQualite() == null || o.noteQualite().compareTo(BigDecimal.ZERO) < 0
                    || o.noteQualite().compareTo(VINGT) > 0) {
                throw new IllegalArgumentException("La note qualité doit être comprise entre 0 et 20.");
            }
        }

        BigDecimal minCout = offres.stream().map(OffreComparaison::coutGlobalHt).min(BigDecimal::compareTo).orElseThrow();
        BigDecimal maxCout = offres.stream().map(OffreComparaison::coutGlobalHt).max(BigDecimal::compareTo).orElseThrow();

        int minDelai = offres.stream().mapToInt(OffreComparaison::delaiLivraison).min().orElseThrow();
        int maxDelai = offres.stream().mapToInt(OffreComparaison::delaiLivraison).max().orElseThrow();

        int minPaiement = offres.stream().mapToInt(OffreComparaison::delaiPaiement).min().orElseThrow();
        int maxPaiement = offres.stream().mapToInt(OffreComparaison::delaiPaiement).max().orElseThrow();

        BigDecimal maxQualite = offres.stream().map(OffreComparaison::noteQualite).max(BigDecimal::compareTo).orElseThrow();

        List<ResultatOffre> provisoire = new ArrayList<>(offres.size());
        for (OffreComparaison o : offres) {
            BigDecimal sPrix = normaliserPlusBasMieux(o.coutGlobalHt(), minCout, maxCout);
            BigDecimal sDelai = normaliserPlusBasMieux(
                    BigDecimal.valueOf(o.delaiLivraison()),
                    BigDecimal.valueOf(minDelai),
                    BigDecimal.valueOf(maxDelai));
            BigDecimal sPaiement = normaliserPlusHautMieux(
                    BigDecimal.valueOf(o.delaiPaiement()),
                    BigDecimal.valueOf(minPaiement),
                    BigDecimal.valueOf(maxPaiement));
            BigDecimal sQualite = o.noteQualite().divide(VINGT, SCALE_INTERMEDIAIRE, RoundingMode.HALF_UP);

            BigDecimal scoreBrut = poids.prix().multiply(sPrix)
                    .add(poids.delai().multiply(sDelai))
                    .add(poids.paiement().multiply(sPaiement))
                    .add(poids.qualite().multiply(sQualite));
            BigDecimal scoreGlobal = scoreBrut.setScale(2, RoundingMode.HALF_UP);

            String bilan = construireBilan(o, minCout, minDelai, maxPaiement, maxQualite);

            provisoire.add(new ResultatOffre(
                    o.idProforma(),
                    o.idTiers(),
                    o.fournisseur(),
                    o.coutGlobalHt().setScale(2, RoundingMode.HALF_UP),
                    o.delaiLivraison(),
                    o.delaiPaiement(),
                    o.noteQualite().setScale(2, RoundingMode.HALF_UP),
                    sPrix,
                    sDelai,
                    sPaiement,
                    sQualite,
                    scoreGlobal,
                    0,
                    false,
                    bilan
            ));
        }

        // Départage RG-CON-06 : score DESC, coût global ASC, délai livraison ASC, note qualité DESC
        provisoire.sort(Comparator
                .comparing(ResultatOffre::scoreGlobal).reversed()
                .thenComparing(ResultatOffre::coutGlobalHt)
                .thenComparingInt(ResultatOffre::delaiLivraison)
                .thenComparing(Comparator.comparing(ResultatOffre::noteQualite).reversed())
                .thenComparing(ResultatOffre::idProforma, Comparator.nullsLast(Comparator.naturalOrder())));

        List<ResultatOffre> classes = new ArrayList<>(provisoire.size());
        for (int i = 0; i < provisoire.size(); i++) {
            ResultatOffre r = provisoire.get(i);
            int rang = i + 1;
            classes.add(new ResultatOffre(
                    r.idProforma(), r.idTiers(), r.fournisseur(), r.coutGlobalHt(),
                    r.delaiLivraison(), r.delaiPaiement(), r.noteQualite(),
                    r.sPrix(), r.sDelai(), r.sPaiement(), r.sQualite(),
                    r.scoreGlobal(), rang, rang == 1, r.avantagesInconvenients()
            ));
        }
        return classes;
    }

    private static BigDecimal normaliserPlusBasMieux(BigDecimal offre, BigDecimal meilleur, BigDecimal pire) {
        BigDecimal span = pire.subtract(meilleur);
        if (span.compareTo(BigDecimal.ZERO) == 0) {
            return BigDecimal.ONE.setScale(SCALE_INTERMEDIAIRE, RoundingMode.HALF_UP);
        }
        return pire.subtract(offre).divide(span, SCALE_INTERMEDIAIRE, RoundingMode.HALF_UP);
    }

    private static BigDecimal normaliserPlusHautMieux(BigDecimal offre, BigDecimal pire, BigDecimal meilleur) {
        BigDecimal span = meilleur.subtract(pire);
        if (span.compareTo(BigDecimal.ZERO) == 0) {
            return BigDecimal.ONE.setScale(SCALE_INTERMEDIAIRE, RoundingMode.HALF_UP);
        }
        return offre.subtract(pire).divide(span, SCALE_INTERMEDIAIRE, RoundingMode.HALF_UP);
    }

    private static void verifierBorne(BigDecimal valeur, String champ) {
        if (valeur.compareTo(BigDecimal.ZERO) < 0 || valeur.compareTo(CENT) > 0) {
            throw new IllegalArgumentException("Le poids " + champ + " doit être compris entre 0 et 100.");
        }
    }

    private static String construireBilan(OffreComparaison o, BigDecimal minCout, int minDelai,
                                          int maxPaiement, BigDecimal maxQualite) {
        List<String> avantages = new ArrayList<>();
        List<String> inconvenients = new ArrayList<>();

        BigDecimal ecartCout = o.coutGlobalHt().subtract(minCout).setScale(2, RoundingMode.HALF_UP);
        if (ecartCout.compareTo(BigDecimal.ZERO) == 0) {
            avantages.add("Meilleur coût global (" + formatMontant(o.coutGlobalHt()) + " Ar HT)");
        } else {
            String pct = minCout.signum() > 0
                    ? " (+" + ecartCout.multiply(CENT).divide(minCout, 2, RoundingMode.HALF_UP) + "%)"
                    : "";
            inconvenients.add("Surcoût de +" + formatMontant(ecartCout) + " Ar HT" + pct + " vs meilleure offre");
        }

        int ecartDelai = o.delaiLivraison() - minDelai;
        if (ecartDelai == 0) {
            avantages.add("Livraison la plus rapide (" + o.delaiLivraison() + " j)");
        } else {
            inconvenients.add("Livraison +" + ecartDelai + " j plus longue (" + o.delaiLivraison() + " j vs " + minDelai + " j)");
        }

        int ecartPaiement = maxPaiement - o.delaiPaiement();
        if (ecartPaiement == 0) {
            avantages.add("Meilleur délai de paiement (" + o.delaiPaiement() + " j)");
        } else {
            inconvenients.add("Paiement -" + ecartPaiement + " j plus court (" + o.delaiPaiement() + " j vs " + maxPaiement + " j)");
        }

        BigDecimal ecartQualite = maxQualite.subtract(o.noteQualite()).setScale(2, RoundingMode.HALF_UP);
        if (ecartQualite.compareTo(BigDecimal.ZERO) == 0) {
            avantages.add("Meilleure note qualité (" + o.noteQualite().setScale(2, RoundingMode.HALF_UP) + "/20)");
        } else {
            inconvenients.add("Note qualité -" + ecartQualite + " pts (" + o.noteQualite().setScale(2, RoundingMode.HALF_UP)
                    + "/20 vs " + maxQualite.setScale(2, RoundingMode.HALF_UP) + "/20)");
        }

        String av = avantages.isEmpty() ? "Aucun point dominant" : String.join(" ; ", avantages);
        String inc = inconvenients.isEmpty() ? "Aucun écart défavorable" : String.join(" ; ", inconvenients);
        return "Avantages : " + av + " | Inconvénients : " + inc;
    }

    private static String formatMontant(BigDecimal montant) {
        DecimalFormatSymbols sym = new DecimalFormatSymbols(Locale.FRANCE);
        sym.setGroupingSeparator(' ');
        sym.setDecimalSeparator(',');
        DecimalFormat df = new DecimalFormat("#,##0.00", sym);
        return df.format(montant.setScale(2, RoundingMode.HALF_UP));
    }
}
