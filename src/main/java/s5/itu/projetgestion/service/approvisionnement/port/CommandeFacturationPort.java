package s5.itu.projetgestion.service.approvisionnement.port;

import java.math.BigDecimal;

/** Contrat C4 (P4 -> P5) : lecture des lignes de BC, cumuls facturés et séparation réception/litige. */
public interface CommandeFacturationPort {

    BcLigneInfoDto lireLigne(Integer idBcLigne);

    void ajouterQuantiteFacturee(Integer idBcLigne, BigDecimal qteNette);

    void retirerQuantiteFacturee(Integer idBcLigne, BigDecimal qte);

    boolean aValideReceptionSurBc(Integer idBc, Integer idUser);

    record BcLigneInfoDto(
            Integer idBc,
            Integer idBcLigne,
            Integer idArticle,
            BigDecimal prixUnitaireHt,
            BigDecimal tauxTva,
            BigDecimal qteCommandee,
            BigDecimal qteAccepteeCumulee,
            BigDecimal qteFactureeCumulee,
            BigDecimal fraisAnnexesBcHt,
            boolean estService
    ) {}
}
