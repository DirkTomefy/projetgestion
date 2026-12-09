package s5.itu.projetgestion.service.approvisionnement.socle;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import s5.itu.projetgestion.model.approvisionnement.socle.PolitiqueAppro;
import s5.itu.projetgestion.repository.approvisionnement.socle.PolitiqueApproRepository;
import s5.itu.projetgestion.service.approvisionnement.port.PolitiqueApproService;

@Service
@Transactional
public class PolitiqueApproServiceImpl implements PolitiqueApproService {

    private final PolitiqueApproRepository repo;

    public PolitiqueApproServiceImpl(PolitiqueApproRepository repo) {
        this.repo = repo;
    }

    @Override
    @Transactional(readOnly = true)
    public List<ParametrePolitiqueDto> lister() {
        return repo.findAllByOrderByCleAsc().stream().map(this::toDto).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public String getValeur(String cle) {
        return repo.findByCle(cle).map(PolitiqueAppro::getValeur).orElse(null);
    }

    @Override
    @Transactional(readOnly = true)
    public BigDecimal getDecimal(String cle, BigDecimal defaut) {
        String val = getValeur(cle);
        if (val == null || val.isBlank()) return defaut;
        try {
            return new BigDecimal(val.trim());
        } catch (NumberFormatException e) {
            return defaut;
        }
    }

    @Override
    @Transactional(readOnly = true)
    public int getEntier(String cle, int defaut) {
        String val = getValeur(cle);
        if (val == null || val.isBlank()) return defaut;
        try {
            return Integer.parseInt(val.trim());
        } catch (NumberFormatException e) {
            return defaut;
        }
    }

    @Override
    public ParametrePolitiqueDto modifier(String cle, String valeur, Integer idUser) {
        PolitiqueAppro p = repo.findByCle(cle)
                .orElseThrow(() -> new IllegalArgumentException("Paramètre de politique introuvable : " + cle));
        p.setValeur(valeur == null ? null : valeur.trim());
        p.setDateModification(LocalDateTime.now());
        p.setIdUserModification(idUser);
        return toDto(repo.save(p));
    }

    private ParametrePolitiqueDto toDto(PolitiqueAppro p) {
        return new ParametrePolitiqueDto(p.getId(), p.getCle(), p.getValeur(),
                p.getDescription(), p.getDateModification(), p.getIdUserModification());
    }
}
