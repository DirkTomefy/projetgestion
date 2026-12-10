package s5.itu.projetgestion.approvisionnement;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;
import s5.itu.projetgestion.config.SessionKeys;
import s5.itu.projetgestion.dto.auth.SessionUser;

/**
 * RG-DRT-A01 (contrôle serveur selon la matrice §2.2) et RG-DRT-A05 (cloisonnement RH des comptes Approvisionnement).
 * Miroir front : frontgestion/src/utils/droits.js — toute évolution de droit se fait des deux côtés.
 * Les écritures autorisées sont appelées avec un corps vide : on vérifie seulement qu'elles ne sont pas refusées (403).
 */
@SpringBootTest
@Transactional
class DroitsAccesTest {

    @Autowired private WebApplicationContext wac;
    @Autowired private org.springframework.jdbc.core.JdbcTemplate jdbc;
    private MockMvc mvc;

    @BeforeEach
    void init() {
        mvc = MockMvcBuilders.webAppContextSetup(wac).build();
    }

    // ------------------------------------------------------------------ RG-DRT-A05

    @Test
    void compteApproSeulementNAccedePasAuxBesoinsRh() throws Exception {
        for (String url : List.of("/api/besoins", "/api/besoins/1", "/api/besoin", "/api/besoin/1")) {
            assertEquals(403, appel(get(url), "Acheteur").getStatus(), url);
        }
    }

    @Test
    void compteApproSeulementNeVoitAucunSalaireDePoste() throws Exception {
        for (String url : List.of("/api/organisation/postes", "/api/organisation/postes/1")) {
            MockHttpServletResponse r = appel(get(url), "Magasinier");
            assertEquals(200, r.getStatus(), url);
            String corps = r.getContentAsString();
            assertFalse(corps.matches("(?s).*\"salaire(Min|Max)\":[0-9].*"), "Salaire exposé par " + url);
        }
    }

    @Test
    void autresDonneesRhRefuseesAuxComptesAppro() throws Exception {
        for (String url : List.of("/api/rh/employes", "/api/rh/contrats/echeances", "/api/rh/offres-candidatures",
                "/api/rh/propositions", "/api/finance/grilles", "/api/finance/budgets", "/api/reporting/tableau-de-bord",
                "/api/onboarding", "/api/fiches-poste")) {
            assertEquals(403, appel(get(url), "ResponsableAppro").getStatus(), url);
        }
    }

    @Test
    void lesSalariesGardentLeurAccesAuxBesoinsEtAuxGrilles() throws Exception {
        assertEquals(200, appel(get("/api/besoins"), "Employe").getStatus());
        assertTrue(appel(get("/api/organisation/postes/1"), "Employe").getContentAsString().contains("\"salaireMin\":6"));
        // Un compte mixte (Approvisionnement + Employe) n'est pas « Approvisionnement seulement »
        assertEquals(200, appel(get("/api/besoins"), "Acheteur", "Employe").getStatus());
    }

    // ------------------------------------------------------------------ RG-DRT-A01 : matrice Approvisionnement

    @Test
    void consultationsReserveesAuxAcheteursPourLaGestion() throws Exception {
        assertEquals(403, appel(get("/api/appro/consultations"), "Magasinier").getStatus());
        assertEquals(403, appel(get("/api/appro/consultations"), "Employe").getStatus());
        assertEquals(403, appel(get("/api/appro/consultations"), "Finance").getStatus(), "Rôle Finance sans le poste DAF");
        assertEquals(403, appel(json(post("/api/appro/consultations")), "ADMIN").getStatus(), "ADMIN technique ne consulte pas");
        assertEquals(403, appel(json(post("/api/appro/consultations")), "Finance").getStatus());
        assertNotEquals(403, appel(json(post("/api/appro/consultations")), "Acheteur").getStatus());
    }

    @Test
    void stocksEtRepriseInitiale() throws Exception {
        assertEquals(403, appel(get("/api/appro/stocks"), "Employe").getStatus());
        assertEquals(200, appel(get("/api/appro/stocks"), "ControleurQualite").getStatus());
        assertEquals(200, appel(get("/api/appro/mouvements"), "Finance").getStatus());
        assertEquals(403, appel(json(post("/api/appro/stocks/entree-initiale")), "Acheteur").getStatus());
        assertEquals(403, appel(json(post("/api/appro/stocks/entree-initiale")), "Magasinier").getStatus());
        assertNotEquals(403, appel(json(post("/api/appro/stocks/entree-initiale")), "ResponsableAppro").getStatus());
    }

    @Test
    void bonsDeCommandeEnLecture() throws Exception {
        assertEquals(403, appel(get("/api/appro/commandes"), "Employe").getStatus());
        assertEquals(403, appel(get("/api/appro/commandes"), "Manager").getStatus());
        assertEquals(200, appel(get("/api/appro/commandes"), "Magasinier").getStatus());
    }

    @Test
    void referentiels() throws Exception {
        assertEquals(403, appel(get("/api/appro/referentiels/articles"), "Employe").getStatus());
        assertEquals(200, appel(get("/api/appro/referentiels/articles"), "Acheteur").getStatus());
        assertEquals(200, appel(get("/api/appro/referentiels/articles"), "Finance").getStatus(), "Catalogue : consultation Finance");
        assertEquals(403, appel(json(post("/api/appro/referentiels/articles")), "Finance").getStatus(), "Catalogue : lecture seule pour la Finance");
        assertEquals(403, appel(get("/api/appro/referentiels/depots"), "Employe").getStatus());
        assertEquals(200, appel(get("/api/appro/referentiels/depots"), "Acheteur").getStatus());
        assertEquals(200, appel(get("/api/appro/referentiels/depots"), "Finance").getStatus());
        assertEquals(403, appel(json(post("/api/appro/referentiels/articles")), "Magasinier").getStatus());
        assertNotEquals(403, appel(json(post("/api/appro/referentiels/articles")), "Acheteur").getStatus());
        assertEquals(403, appel(get("/api/appro/referentiels/fournisseurs"), "Employe").getStatus());
        assertEquals(200, appel(get("/api/appro/referentiels/fournisseurs"), "ControleurQualite").getStatus());
        assertEquals(403, appel(json(post("/api/appro/referentiels/fournisseurs")), "Magasinier").getStatus());
        assertEquals(403, appel(json(post("/api/appro/referentiels/entites-legales")), "Magasinier").getStatus());
        assertEquals(403, appel(json(post("/api/appro/referentiels/depots")), "Acheteur").getStatus());
        assertNotEquals(403, appel(json(post("/api/appro/referentiels/depots")), "Magasinier").getStatus());
        assertEquals(403, appel(json(post("/api/appro/referentiels/fournisseurs/1/ribs")), "Acheteur").getStatus(), "RIB : Finance uniquement");
        assertEquals(403, appel(json(post("/api/appro/referentiels/fournisseurs/1/ribs")), "ADMIN").getStatus(), "ADMIN technique exclu des RIB (RG-REF-A05)");
        assertNotEquals(403, appel(json(post("/api/appro/referentiels/fournisseurs/1/ribs")), "Finance").getStatus(), "Finance autorisée sur les RIB");
    }

    @Test
    void chaqueServiceVoitSesDocuments() throws Exception {
        // Documents comptables : Finance et DG, pas le service Appro
        for (String url : List.of("/api/appro/factures", "/api/appro/avoirs", "/api/appro/paiements")) {
            assertEquals(200, appel(get(url), "Finance").getStatus(), url);
            assertEquals(200, appel(get(url), "DG").getStatus(), url);
            for (String role : List.of("ResponsableAppro", "Acheteur", "Magasinier", "ControleurQualite")) {
                assertEquals(403, appel(get(url), role).getStatus(), url + " / " + role);
            }
        }
        // Documents logistiques : service Appro et DG, pas la Finance
        for (String url : List.of("/api/appro/receptions", "/api/appro/retours", "/api/appro/reclamations")) {
            assertEquals(200, appel(get(url), "Magasinier").getStatus(), url);
            assertEquals(200, appel(get(url), "DG").getStatus(), url);
            assertEquals(403, appel(get(url), "Finance").getStatus(), url);
        }
        assertEquals(403, appel(get("/api/appro/demandes?onglet=a-traiter"), "Finance").getStatus());
        // Partagés : BC (engagement), stocks et inventaires (valorisation, validation RG-INV), fournisseurs (RIB)
        for (String url : List.of("/api/appro/commandes", "/api/appro/stocks", "/api/appro/inventaires",
                "/api/appro/referentiels/fournisseurs")) {
            assertEquals(200, appel(get(url), "Finance").getStatus(), url);
            assertEquals(200, appel(get(url), "ResponsableAppro").getStatus(), url);
        }
    }

    @Test
    void demandesDAchat() throws Exception {
        assertEquals(200, appel(get("/api/appro/demandes"), "Employe").getStatus());
        assertEquals(200, appel(get("/api/appro/demandes?onglet=toutes"), "Employe").getStatus());
        assertEquals(403, appel(get("/api/appro/demandes?onglet=a-traiter"), "Employe").getStatus());
        assertEquals(200, appel(get("/api/appro/demandes?onglet=a-traiter"), "Magasinier").getStatus());
    }

    @Test
    void politiqueApprovisionnement() throws Exception {
        assertEquals(403, appel(get("/api/appro/politique"), "Employe").getStatus());
        assertEquals(403, appel(json(put("/api/appro/politique/seuil_test")), "Acheteur").getStatus());
        // Les paramètres qui encadrent l'arbitrage du DG ne sont modifiables que par le DG
        assertEquals(403, appel(valeur(put("/api/appro/politique/seuil_arbitrage_dg_ar"), "900000000"), "Finance").getStatus());
        assertEquals(403, appel(valeur(put("/api/appro/politique/categories_arbitrage_dg"), "SERVICE"), "ADMIN").getStatus());
        // Valeurs contrôlées : nombre attendu, catégorie connue, poids de somme 100
        assertEquals(400, appel(valeur(put("/api/appro/politique/seuil_arbitrage_dg_ar"), "abc"), "DG").getStatus());
        assertEquals(400, appel(valeur(put("/api/appro/politique/categories_arbitrage_dg"), "IMMOBILISATIONS"), "DG").getStatus());
        assertEquals(400, appel(valeur(put("/api/appro/politique/poids_equilibre"), "40/30/15/10"), "Finance").getStatus());
        assertEquals(400, appel(valeur(put("/api/appro/politique/min_proformas"), ""), "Finance").getStatus());
    }

    // ------------------------------------------------------------------ utilitaires

    @Test
    void ibanMasqueHorsFinance() throws Exception {
        Integer idTiers = jdbc.queryForObject("SELECT id_tiers FROM coordonnees_bancaires_tiers ORDER BY id LIMIT 1", Integer.class);
        String complet = jdbc.queryForObject("SELECT iban FROM coordonnees_bancaires_tiers WHERE id_tiers = ? ORDER BY id LIMIT 1",
                String.class, idTiers);
        String chemin = "/api/appro/referentiels/fournisseurs/" + idTiers + "/ribs";
        String finance = appel(get(chemin), "Finance").getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(finance.contains(complet), "la Finance voit l'IBAN complet");
        for (String role : new String[]{"Acheteur", "ResponsableAppro", "DG", "ADMIN"}) {
            String json = appel(get(chemin), role).getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
            assertFalse(json.contains(complet), role + " ne doit pas recevoir l'IBAN complet");
            assertTrue(json.contains("••••") && json.contains("\"ibanMasque\":true"), role + " : IBAN masqué");
        }
    }

    private MockHttpServletResponse appel(MockHttpServletRequestBuilder req, String... roles) throws Exception {
        SessionUser su = new SessionUser();
        su.setId(10);
        su.setLogin("test.droits");
        su.setIdEmploye(11);
        su.setNomComplet("Test droits");
        su.setRoles(List.of(roles));
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(SessionKeys.CURRENT_USER, su);
        return mvc.perform(req.session(session)).andReturn().getResponse();
    }

    private static MockHttpServletRequestBuilder valeur(MockHttpServletRequestBuilder req, String valeur) {
        return req.contentType(MediaType.APPLICATION_JSON).content("{\"valeur\":\"" + valeur + "\"}");
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder req) {
        return req.contentType(MediaType.APPLICATION_JSON).content("{}");
    }
}
