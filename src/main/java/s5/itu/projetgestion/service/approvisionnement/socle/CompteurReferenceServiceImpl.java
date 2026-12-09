package s5.itu.projetgestion.service.approvisionnement.socle;

import java.time.LocalDate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import s5.itu.projetgestion.repository.approvisionnement.socle.CompteurReferenceRepository;
import s5.itu.projetgestion.service.approvisionnement.port.CompteurReferenceService;

@Service
public class CompteurReferenceServiceImpl implements CompteurReferenceService {

    private final CompteurReferenceRepository repo;

    public CompteurReferenceServiceImpl(CompteurReferenceRepository repo) {
        this.repo = repo;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public String suivant(String prefixe) {
        return suivant(prefixe, LocalDate.now().getYear());
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public String suivant(String prefixe, int annee) {
        if (prefixe == null || prefixe.isBlank()) {
            throw new IllegalArgumentException("Le préfixe de référence est obligatoire.");
        }
        String p = prefixe.trim().toUpperCase();
        Integer numero = repo.incrementerAtomique(p, annee);
        return String.format("%s-%04d-%04d", p, annee, numero);
    }
}
