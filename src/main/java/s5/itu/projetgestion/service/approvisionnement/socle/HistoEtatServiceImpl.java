package s5.itu.projetgestion.service.approvisionnement.socle;

import java.time.LocalDateTime;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import s5.itu.projetgestion.model.approvisionnement.socle.HistoEtat;
import s5.itu.projetgestion.repository.approvisionnement.socle.HistoEtatRepository;
import s5.itu.projetgestion.service.approvisionnement.port.HistoEtatService;

@Service
@Transactional
public class HistoEtatServiceImpl implements HistoEtatService {

    private final HistoEtatRepository repo;

    public HistoEtatServiceImpl(HistoEtatRepository repo) {
        this.repo = repo;
    }

    @Override
    public void tracer(String typeEntite, Integer idEntite, String etatAvant, String etatApres,
                       Integer idUser, String mentionDelegation, String commentaire) {
        if (typeEntite == null || idEntite == null || etatApres == null) {
            throw new IllegalArgumentException("Paramètres d'historisation incomplets.");
        }
        HistoEtat h = new HistoEtat();
        h.setTypeEntite(typeEntite);
        h.setIdEntite(idEntite);
        h.setEtatAvant(etatAvant);
        h.setEtatApres(etatApres);
        h.setIdUser(idUser);
        h.setMentionDelegation(mentionDelegation);
        h.setCommentaire(commentaire);
        h.setDateAction(LocalDateTime.now());
        repo.save(h);
    }

    @Override
    @Transactional(readOnly = true)
    public List<HistoEtatDto> lister(String typeEntite, Integer idEntite) {
        return repo.findByTypeEntiteAndIdEntiteOrderByDateActionAscIdAsc(typeEntite, idEntite).stream()
                .map(h -> new HistoEtatDto(h.getId(), h.getTypeEntite(), h.getIdEntite(),
                        h.getEtatAvant(), h.getEtatApres(), h.getIdUser(),
                        h.getMentionDelegation(), h.getCommentaire(), h.getDateAction()))
                .toList();
    }
}
