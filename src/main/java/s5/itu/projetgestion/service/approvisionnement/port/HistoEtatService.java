package s5.itu.projetgestion.service.approvisionnement.port;

import java.time.LocalDateTime;
import java.util.List;

/** Contrat C1 (P1 -> tous) : historique immuable des transitions d'état (histo_etat). */
public interface HistoEtatService {

    void tracer(String typeEntite, Integer idEntite, String etatAvant, String etatApres,
                Integer idUser, String mentionDelegation, String commentaire);

    List<HistoEtatDto> lister(String typeEntite, Integer idEntite);

    record HistoEtatDto(Integer id, String typeEntite, Integer idEntite, String etatAvant, String etatApres,
                        Integer idUser, String mentionDelegation, String commentaire, LocalDateTime dateAction) {}
}
