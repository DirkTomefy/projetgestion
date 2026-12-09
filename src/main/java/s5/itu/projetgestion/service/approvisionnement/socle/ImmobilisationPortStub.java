package s5.itu.projetgestion.service.approvisionnement.socle;

import java.math.BigDecimal;
import java.time.LocalDate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.stereotype.Service;
import s5.itu.projetgestion.service.approvisionnement.port.ImmobilisationPort;

/** Bouchon Sprint 1 du contrat C6 (Bonus Sprint 3). */
@Service
@ConditionalOnMissingBean(ImmobilisationPort.class)
public class ImmobilisationPortStub implements ImmobilisationPort {

    @Override
    public void creerDepuisReception(Integer idReceptionLigne, Integer idArticle, int quantiteEntiere,
                                     BigDecimal valeurUnitaireHt, LocalDate dateAcquisition) {
        // No-op au Sprint 1 (implémenté en Sprint 3 Bonus si retenu)
    }
}
