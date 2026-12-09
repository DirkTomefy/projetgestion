package s5.itu.projetgestion.dto.approvisionnement.demande;

public record ApercuCircuitDto(
        String nature,
        boolean directAchat,
        Integer idPosteValideurN1,
        String libellePosteValideurN1,
        String regleAppliquee,
        String message
) {}
