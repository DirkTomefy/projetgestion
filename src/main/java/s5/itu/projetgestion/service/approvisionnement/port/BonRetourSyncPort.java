package s5.itu.projetgestion.service.approvisionnement.port;

/** Contrat C7, côté P4 (appelé par P5) : un avoir QUANTITE lié au bon de retour a été saisi manuellement en A4. */
public interface BonRetourSyncPort {

    /** Passe le bon de retour à AVOIR_RECU (idempotent si déjà AVOIR_RECU). */
    void marquerAvoirRecu(Integer idBonRetour);
}
