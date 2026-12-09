package s5.itu.projetgestion.service.approvisionnement.port;

import java.math.BigDecimal;
import java.time.LocalDate;

/** Contrat C6 (P2 -> P4) : création des fiches immobilisation depuis une réception (Bonus Sprint 3). */
public interface ImmobilisationPort {

    void creerDepuisReception(Integer idReceptionLigne, Integer idArticle, int quantiteEntiere,
                              BigDecimal valeurUnitaireHt, LocalDate dateAcquisition);
}
