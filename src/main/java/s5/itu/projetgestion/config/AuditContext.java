package s5.itu.projetgestion.config;

import jakarta.servlet.http.HttpServletRequest;

/** Contexte d'enrichissement d'une ligne de journal_audit par un contrôleur sans doublonner l'écriture. */
public final class AuditContext {

    public static final String ATTR_TYPE_ENTITE = AuditContext.class.getName() + ".typeEntite";
    public static final String ATTR_ID_ENTITE = AuditContext.class.getName() + ".idEntite";
    public static final String ATTR_ACTION = AuditContext.class.getName() + ".action";

    private AuditContext() {}

    public static void annoter(HttpServletRequest request, String typeEntite, Integer idEntite, String action) {
        if (request == null) return;
        if (typeEntite != null) request.setAttribute(ATTR_TYPE_ENTITE, typeEntite);
        if (idEntite != null) request.setAttribute(ATTR_ID_ENTITE, idEntite);
        if (action != null && !action.isBlank()) request.setAttribute(ATTR_ACTION, action);
    }
}
