package s5.itu.projetgestion.service.approvisionnement.port;

import java.math.BigDecimal;
import java.util.List;

/** Contrat C5 (P2 -> P3, P4, P5) : lignes de DA à acheter, transitions d'état et confirmation interne J+3. */
public interface DemandeAchatPort {

    List<LigneDaAAcheterDto> lignesAAcheter(Integer idUniteImputation, Integer exercice, String natureBudget);

    LigneDaAAcheterDto lireLigne(Integer idDaLigne);

    void changerEtatLigne(Integer idDaLigne, String nouvelEtat, Integer idUser, String commentaire);

    int confirmerReceptionsInternesEchues(int delaiJours);

    record LigneDaAAcheterDto(
            Integer idDaLigne,
            Integer idDa,
            String refDa,
            Integer idUniteImputation,
            Integer exercice,
            String natureBudget,
            Integer idArticle,
            Integer idUnite,
            BigDecimal qteAAcheter,
            String etatLigne
    ) {}
}
