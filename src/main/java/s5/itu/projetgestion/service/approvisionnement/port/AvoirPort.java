package s5.itu.projetgestion.service.approvisionnement.port;

/** Contrat C7, côté P5 (appelé par P4) : création d'un avoir QUANTITE à la validation d'un bon de retour suite = AVOIR. */
public interface AvoirPort {

    /** Crée l'avoir QUANTITE du bon de retour (idempotent : renvoie l'avoir existant non annulé s'il y en a un). */
    Integer creerDepuisRetour(Integer idBonRetour, Integer idUser);
}
