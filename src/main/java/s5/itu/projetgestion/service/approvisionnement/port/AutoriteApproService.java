package s5.itu.projetgestion.service.approvisionnement.port;

import java.util.List;
import s5.itu.projetgestion.dto.auth.SessionUser;

/** Contrat C1 (P1 -> P1, P2, P3, P4) : résolution des postes décisionnaires (N+1, DAF, DG) et délégations scopées. */
public interface AutoriteApproService {

    ResolutionPosteDto verifierTitulaireOuDelegue(Integer idPoste, Integer idUser, String perimetre);

    ResolutionPosteDto exigerTitulaireOuDelegue(Integer idPoste, SessionUser su, String perimetre);

    ApercuValideurN1Dto resoudreValideurN1(Integer idDemandeur);

    List<Integer> utilisateursDuPosteOuDelegues(Integer idPoste, String perimetre);

    Integer exigerPostePourvuOuDelegue(String clePolitiquePoste, String perimetre);

    record ResolutionPosteDto(boolean autorise, String mentionDelegation) {}

    record ApercuValideurN1Dto(boolean directAchat, Integer idPosteValideur, String libellePoste, String regleAppliquee) {}
}
