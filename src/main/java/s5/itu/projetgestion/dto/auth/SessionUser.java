package s5.itu.projetgestion.dto.auth;

import java.io.Serializable;
import java.util.List;

import s5.itu.projetgestion.model.auth.User;

public class SessionUser implements Serializable {

    private Integer id;
    private String login;
    private Integer idEmploye;
    private List<String> roles;
    private String nomComplet;
    /** Droits issus du poste occupé (et non d'un rôle), recalculés à chaque lecture de session. Ex. AVIS_FINANCE_APPRO. */
    private List<String> capacites = List.of();

    public SessionUser() { }

    public static SessionUser from(User u) {
        SessionUser s = new SessionUser();
        s.id = u.getId();
        s.login = u.getLogin();
        s.idEmploye = u.getIdEmploye();
        s.roles = u.getRoles().stream().map(r -> r.getLibelle()).sorted().toList();
        s.nomComplet = u.getNomComplet();
        return s;
    }

    public boolean hasRole(String role) {
        return roles != null && roles.contains(role);
    }

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }
    public String getLogin() { return login; }
    public void setLogin(String login) { this.login = login; }
    public Integer getIdEmploye() { return idEmploye; }
    public void setIdEmploye(Integer idEmploye) { this.idEmploye = idEmploye; }
    public String getNomComplet() { return nomComplet; }
    public void setNomComplet(String nomComplet) { this.nomComplet = nomComplet; }
    public List<String> getRoles() { return roles; }
    public List<String> getCapacites() { return capacites; }
    public void setCapacites(List<String> capacites) { this.capacites = capacites == null ? List.of() : List.copyOf(capacites); }
    public void setRoles(List<String> roles) { this.roles = roles; }
}