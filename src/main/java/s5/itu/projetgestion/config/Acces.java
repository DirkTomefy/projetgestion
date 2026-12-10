package s5.itu.projetgestion.config;

import jakarta.servlet.http.HttpSession;
import s5.itu.projetgestion.dto.auth.SessionUser;
import s5.itu.projetgestion.err.AccesRefuseException;

/**
 * Contrôle d'accès des API à partir de l'utilisateur en session.
 * Les rôles de l'application : ADMIN, RH, Manager, Finance, DG, Employe,
 * et ceux du module Approvisionnement : Acheteur, ResponsableAppro, Magasinier, ControleurQualite.
 * Miroir front : frontgestion/src/utils/droits.js.
 */
public final class Acces {

    public static final String ADMIN = "ADMIN";
    public static final String RH = "RH";
    public static final String MANAGER = "Manager";
    public static final String FINANCE = "Finance";
    public static final String DG = "DG";
    public static final String EMPLOYE = "Employe";
    public static final String ACHETEUR = "Acheteur";
    public static final String RESPONSABLE_APPRO = "ResponsableAppro";
    public static final String MAGASINIER = "Magasinier";
    public static final String CONTROLEUR_QUALITE = "ControleurQualite";

    /** Rôles propres au module Approvisionnement (RG-DRT-A05). */
    /** Capacité tenue du poste (DAF titulaire ou délégué), pas un rôle : avis budgétaire Appro. */
    public static final String CAPACITE_AVIS_FINANCE_APPRO = "AVIS_FINANCE_APPRO";

    public static final String[] ROLES_APPRO = {ACHETEUR, RESPONSABLE_APPRO, MAGASINIER, CONTROLEUR_QUALITE};

    private Acces() { }

    /** Vrai si l'utilisateur n'a que des rôles Approvisionnement : aucun accès aux données RH (RG-DRT-A05). */
    public static boolean estApproSeulement(SessionUser u) {
        if (u == null || u.getRoles() == null || u.getRoles().isEmpty()) return false;
        return u.getRoles().stream().allMatch(r -> java.util.Arrays.asList(ROLES_APPRO).contains(r));
    }

    /** Utilisateur connecté qui n'est pas un compte purement Approvisionnement, sinon 403 (RG-DRT-A05). */
    public static SessionUser horsApproSeulement(HttpSession session) {
        SessionUser u = connecte(session);
        if (estApproSeulement(u)) {
            throw new AccesRefuseException("Données RH non accessibles aux comptes Approvisionnement.");
        }
        return u;
    }

    /** Utilisateur connecté, sinon 403. */
    public static SessionUser connecte(HttpSession session) {
        SessionUser u = session == null ? null : (SessionUser) session.getAttribute(SessionKeys.CURRENT_USER);
        if (u == null) throw new AccesRefuseException("Vous devez être connecté");
        return u;
    }

    /** Utilisateur connecté ayant au moins un des rôles, sinon 403. */
    public static SessionUser exiger(HttpSession session, String... roles) {
        SessionUser u = connecte(session);
        for (String r : roles) if (u.hasRole(r)) return u;
        throw new AccesRefuseException("Accès réservé aux rôles : " + String.join(", ", roles));
    }

    public static boolean aRole(SessionUser u, String... roles) {
        if (u == null) return false;
        for (String r : roles) if (u.hasRole(r)) return true;
        return false;
    }
}
