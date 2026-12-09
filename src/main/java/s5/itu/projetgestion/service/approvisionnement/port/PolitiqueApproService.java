package s5.itu.projetgestion.service.approvisionnement.port;

import java.math.BigDecimal;
import java.util.List;

/** Contrat C1 (P1 -> tous) : lecture et mise à jour des paramètres politique_appro. */
public interface PolitiqueApproService {

    List<ParametrePolitiqueDto> lister();

    String getValeur(String cle);

    BigDecimal getDecimal(String cle, BigDecimal defaut);

    int getEntier(String cle, int defaut);

    ParametrePolitiqueDto modifier(String cle, String valeur, Integer idUser);

    record ParametrePolitiqueDto(Integer id, String cle, String valeur, String description,
                                 java.time.LocalDateTime dateModification, Integer idUserModification) {}
}
