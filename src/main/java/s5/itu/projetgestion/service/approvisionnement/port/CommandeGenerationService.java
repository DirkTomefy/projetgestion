package s5.itu.projetgestion.service.approvisionnement.port;

import java.util.List;

/** Contrat C3 (P4 -> P3) : génération d'un BC par fournisseur retenu depuis une consultation arbitrée. */
public interface CommandeGenerationService {

    List<Integer> creerDepuisArbitrage(Integer idConsultation, Integer idDepotParDefaut, Integer idUserActeur);
}
