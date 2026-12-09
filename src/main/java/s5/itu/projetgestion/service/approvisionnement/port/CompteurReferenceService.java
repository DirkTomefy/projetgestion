package s5.itu.projetgestion.service.approvisionnement.port;

/** Contrat C1 (P1 -> tous) : numérotation atomique de références (PREFIXE-AAAA-NNNN). */
public interface CompteurReferenceService {

    String suivant(String prefixe);

    String suivant(String prefixe, int annee);
}
