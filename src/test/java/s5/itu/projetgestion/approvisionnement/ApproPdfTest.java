package s5.itu.projetgestion.approvisionnement;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import s5.itu.projetgestion.config.Acces;
import s5.itu.projetgestion.dto.auth.SessionUser;
import s5.itu.projetgestion.service.approvisionnement.document.ApproPdfService;
import s5.itu.projetgestion.service.approvisionnement.document.ApproPdfService.PdfDto;
import s5.itu.projetgestion.service.approvisionnement.facturation.FactureService;
import s5.itu.projetgestion.service.approvisionnement.facturation.FactureService.FactureRequest;
import s5.itu.projetgestion.service.approvisionnement.facturation.FactureService.LigneRequest;
import s5.itu.projetgestion.service.approvisionnement.reception.ReceptionService;
import s5.itu.projetgestion.service.approvisionnement.reception.ReceptionService.ReceptionRequest;
import s5.itu.projetgestion.service.approvisionnement.retour.BonRetourService;
import s5.itu.projetgestion.service.approvisionnement.retour.BonRetourService.BonRetourFicheDto;
import s5.itu.projetgestion.service.approvisionnement.retour.BonRetourService.BonRetourRequest;
import s5.itu.projetgestion.service.approvisionnement.retour.ReclamationService;
import s5.itu.projetgestion.service.approvisionnement.retour.ReclamationService.ReclamationRequest;

/**
 * Export PDF des pièces Approvisionnement : facture fournisseur, avoir (facture d'avoir), bon de retour et état des
 * reliquats d'un BC. Circuit réel : BC de 100 à 1 000 Ar HT → réception 90 acceptées / 10 refusées → réclamation et
 * retour de 6 (avoir QUANTITE de 6 000 Ar HT) → facture de 90 rapprochée. Le texte des PDF est relu avec PDFBox.
 */
@SpringBootTest(properties = "app.upload.dir=target/test-uploads")
@Transactional
class ApproPdfTest {

    @Autowired private ApproPdfService pdfs;
    @Autowired private ReceptionService receptions;
    @Autowired private ReclamationService reclamations;
    @Autowired private BonRetourService retours;
    @Autowired private FactureService factures;
    @Autowired private JdbcTemplate jdbc;

    private String suffixe;
    private int idUser;
    private int idTiers;
    private int idBc;
    private int idBcLigne;
    private int idReception;
    private int idLigneReception;
    private SessionUser magasinier;
    private SessionUser finance;

    @BeforeEach
    void init() {
        suffixe = UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        idUser = jdbc.queryForObject("SELECT id FROM \"user\" WHERE login = 'admin'", Integer.class);
        magasinier = session(Acces.MAGASINIER);
        finance = session(Acces.FINANCE);

        int idFamille = jdbc.queryForObject("INSERT INTO famille_article (code, libelle) VALUES (?, 'Famille PDF') RETURNING id", Integer.class, "FAM-" + suffixe);
        int idUnite = jdbc.queryForObject("INSERT INTO unite_mesure (code, libelle) VALUES (?, 'Pièce') RETURNING id", Integer.class, "U-" + suffixe);
        int idArticle = jdbc.queryForObject("""
                INSERT INTO article (sku, libelle, id_famille, categorie, id_unite_base, valorisation)
                VALUES (?, 'Composant <PDF> & Cie', ?, 'MATIERE_PREMIERE', ?, 'CUMP') RETURNING id""",
                Integer.class, "SKU-" + suffixe, idFamille, idUnite);
        int idEntite = jdbc.queryForObject("INSERT INTO entite_legale (code, libelle, nif) VALUES (?, 'Entité PDF SA', 'NIF-PDF') RETURNING id",
                Integer.class, "EL-" + suffixe);
        int idSite = jdbc.queryForObject("INSERT INTO site (id_entite_legale, code, libelle, adresse) VALUES (?, ?, 'Site PDF', 'Lot PDF 12') RETURNING id",
                Integer.class, idEntite, "SITE-" + suffixe);
        int idDepot = jdbc.queryForObject("INSERT INTO depot (id_site, code, libelle) VALUES (?, ?, 'Dépôt PDF') RETURNING id",
                Integer.class, idSite, "DEP-" + suffixe);
        jdbc.update("INSERT INTO emplacement (id_depot, code, libelle, type) VALUES (?, 'DISPO', 'Dispo', 'DISPONIBLE')", idDepot);
        jdbc.update("INSERT INTO emplacement (id_depot, code, libelle, type) VALUES (?, 'QUAR', 'Quarantaine', 'QUARANTAINE')", idDepot);
        idTiers = jdbc.queryForObject("""
                INSERT INTO tiers (code, type, raison_sociale, adresse) VALUES (?, 'FOURNISSEUR', 'Fournisseur PDF', 'Zone PDF')
                RETURNING id""", Integer.class, "FRS-" + suffixe);

        int idUniteOrga = jdbc.queryForObject("SELECT id FROM unite_orga ORDER BY id LIMIT 1", Integer.class);
        int cf = jdbc.queryForObject("""
                INSERT INTO consultation (reference, objet, id_unite_imputation, exercice, nature_budget, id_acheteur,
                                          mode, w_prix, w_delai, w_paiement, w_qualite, derogation, motif_derogation,
                                          justification_derogation, etat)
                VALUES (?, 'Consultation PDF', ?, 2026, 'APPROVISIONNEMENT', ?, 'GLOBAL', 40, 30, 15, 15,
                        true, 'FOURNISSEUR_UNIQUE', 'Test', 'ARBITREE') RETURNING id""",
                Integer.class, "CF-" + suffixe, idUniteOrga, idUser);
        int pf = jdbc.queryForObject("""
                INSERT INTO proforma (id_consultation, id_tiers, ref_devis, date_devis, delai_livraison, delai_paiement,
                                      note_qualite, montant_total_ht, montant_total_ttc)
                VALUES (?, ?, 'DEV-PDF', CURRENT_DATE, 5, 30, 12, 100000, 120000) RETURNING id""", Integer.class, cf, idTiers);
        int dec = jdbc.queryForObject("""
                INSERT INTO decision_arbitrage (id_consultation, id_proforma, choix, derogation_approuvee, motif, montant_ht, id_user)
                VALUES (?, ?, 'RECOMMANDE', true, 'Test', 100000, ?) RETURNING id""", Integer.class, cf, pf, idUser);
        idBc = jdbc.queryForObject("""
                INSERT INTO bon_commande (reference, id_tiers, id_decision, id_consultation, id_depot, id_unite_imputation,
                                          exercice, montant_ht, montant_tva, montant_ttc, montant_engage_ht, id_acheteur, etat)
                VALUES (?, ?, ?, ?, ?, ?, 2026, 100000, 20000, 120000, 100000, ?, 'ENVOYE') RETURNING id""",
                Integer.class, "BC-" + suffixe, idTiers, dec, cf, idDepot, idUniteOrga, idUser);
        idBcLigne = jdbc.queryForObject("""
                INSERT INTO bon_commande_ligne (id_bc, id_article, id_unite, qte_commandee, prix_unitaire_ht, taux_tva, montant_ht)
                VALUES (?, ?, ?, 100, 1000.00, 20, 100000) RETURNING id""", Integer.class, idBc, idArticle, idUnite);
    }

    @Test
    void etatDesReliquatsAvantEtApresReception() throws IOException {
        String t = texte(pdfs.reliquats(idBc));
        assertTrue(t.contains(min("ÉTAT DES RELIQUATS")) || t.contains(min("État des reliquats")), t);
        assertTrue(t.contains(min("BC-" + suffixe)));
        assertTrue(t.contains(min("Fournisseur PDF")) && t.contains(min("Entité PDF SA")), "fournisseur et entité du dépôt");
        assertTrue(t.contains(min("100 000,00 Ar")), "reliquat total = 100 × 1 000");

        receptionAvecRefus();
        PdfDto pdf = pdfs.reliquats(idBc);
        assertEquals("RELIQUATS-BC-" + suffixe + ".pdf", pdf.nomFichier());
        t = texte(pdf);
        assertTrue(t.contains(min("10 000,00 Ar")), "90 acceptées : reliquat 10 × 1 000 = 10 000 Ar\n" + t);
        assertTrue(t.contains(min("Composant <PDF> & Cie")), "libellé échappé puis rendu tel quel");
        assertTrue(t.contains(min("Réceptions enregistrées")));
    }

    @Test
    void bonDeRetourEtAvoirQuiEnDecoule() throws IOException {
        receptionAvecRefus();
        int idRcl = reclamations.creer(new ReclamationRequest(idReception, idLigneReception, "DEFAUT", "6 pièces fissurées"), magasinier).id();
        BonRetourFicheDto br = retours.creer(new BonRetourRequest(idReception, idRcl, "AVOIR", "Pièces fissurées au déballage", null,
                List.of(new BonRetourService.LigneRequest(idLigneReception, new BigDecimal("6")))), magasinier);

        String t = texte(pdfs.bonRetour(br.entete().id()));
        assertTrue(t.contains(min(br.entete().reference())) && t.contains(min("Brouillon")), "brouillon signalé\n" + t);

        br = retours.valider(br.entete().id(), br.entete().version(), magasinier);
        PdfDto pdf = pdfs.bonRetour(br.entete().id());
        assertEquals(br.entete().reference() + ".pdf", pdf.nomFichier());
        t = texte(pdf);
        assertTrue(t.contains(min("BON DE RETOUR")) || t.contains(min("Bon de retour")));
        assertTrue(t.contains(min("Avoir reçu")) && t.contains(min("Avoir attendu")), "état et suite\n" + t);
        assertTrue(t.contains(min("Défaut")) && t.contains(min("Pièces fissurées au déballage")), "réclamation et motif");
        assertTrue(t.contains(min(br.entete().referenceAvoir())), "avoir créé par le retour");
        assertFalse(t.contains(min("Brouillon :")));

        t = texte(pdfs.avoir(br.entete().idAvoir()));
        assertTrue(t.contains(min("Facture d’avoir")), t);
        assertTrue(t.contains(min(br.entete().referenceAvoir())) && t.contains(min(br.entete().reference())), "avoir lié au retour");
        assertTrue(t.contains(min("Avoir sur quantité (retour)")) && t.contains(min("Non imputé")));
        assertTrue(t.contains(min("6 000,00 Ar")) && t.contains(min("7 200,00 Ar")), "6 × 1 000 HT, TTC à 20 %");
    }

    @Test
    void factureFournisseurRapprochee() throws IOException {
        receptionAvecRefus();
        int idFacture = factures.saisir(new FactureRequest(idBc, "NF-" + suffixe, LocalDate.now(), LocalDate.now().plusDays(30),
                List.of(new LigneRequest("ARTICLE", idBcLigne, null, new BigDecimal("90"), new BigDecimal("1000.00"), null))),
                finance).entete().id();
        factures.rapprocher(idFacture, finance);

        PdfDto pdf = pdfs.facture(idFacture, finance);
        assertTrue(pdf.nomFichier().startsWith("FAC") || pdf.nomFichier().endsWith(".pdf"));
        String t = texte(pdf);
        assertTrue(t.contains(min("NF-" + suffixe)) && t.contains(min("BC-" + suffixe)), "n° fournisseur et BC\n" + t);
        assertTrue(t.contains(min("Validée à payer")));
        assertTrue(t.contains(min("90 000,00 Ar")) && t.contains(min("108 000,00 Ar")), "HT et TTC");
        assertFalse(t.contains("litige(s) ouvert(s)"));
    }

    @Test
    void factureEnLitigeSignaleeEtPieceInconnueEn404() throws IOException {
        receptionAvecRefus();
        // Facturé 100 alors que 90 acceptés : écart de quantité → facture bloquée
        int idFacture = factures.saisir(new FactureRequest(idBc, "NF-L-" + suffixe, LocalDate.now(), LocalDate.now().plusDays(30),
                List.of(new LigneRequest("ARTICLE", idBcLigne, null, new BigDecimal("100"), new BigDecimal("1000.00"), null))),
                finance).entete().id();
        factures.rapprocher(idFacture, finance);
        String t = texte(pdfs.facture(idFacture, finance));
        assertTrue(t.contains(min("Bloquée — litige")) && t.contains("litige(s) ouvert(s)"), t);

        assertThrows(ResponseStatusException.class, () -> pdfs.facture(-1, finance));
        assertThrows(ResponseStatusException.class, () -> pdfs.avoir(-1));
        assertThrows(ResponseStatusException.class, () -> pdfs.bonRetour(-1));
        assertThrows(ResponseStatusException.class, () -> pdfs.reliquats(-1));
    }

    // ------------------------------------------------------------------ utilitaires

    /** Réception validée : 100 reçues, 90 acceptées (DISPONIBLE), 10 refusées (QUARANTAINE). */
    private void receptionAvecRefus() {
        var r = receptions.creer(new ReceptionRequest(idBc, null, "BL-" + suffixe, null, false, null,
                List.of(new ReceptionService.LigneRequest(idBcLigne, new BigDecimal("100"), new BigDecimal("100"),
                        new BigDecimal("90"), new BigDecimal("10"), null, null, null, "Pièces fissurées"))), magasinier);
        idReception = receptions.valider(r.entete().id(), null, magasinier).entete().id();
        idLigneReception = jdbc.queryForObject("SELECT id FROM reception_ligne WHERE id_reception = ?", Integer.class, idReception);
    }

    private static String texte(PdfDto pdf) throws IOException {
        assertEquals("%PDF", new String(pdf.contenu(), 0, 4, StandardCharsets.US_ASCII));
        try (PDDocument doc = Loader.loadPDF(pdf.contenu())) {
            // Espaces normalisés et minuscules : le CSS met certains libellés en majuscules et coupe les lignes longues
            return new PDFTextStripper().getText(doc).replace('\u00a0', ' ').replace('\u202f', ' ')
                    .replaceAll("\\s+", " ").toLowerCase(Locale.FRENCH);
        }
    }

    private static String min(String s) {
        return s.replaceAll("\\s+", " ").toLowerCase(Locale.FRENCH);
    }

    private SessionUser session(String role) {
        SessionUser su = new SessionUser();
        su.setId(idUser);
        su.setLogin("admin");
        su.setRoles(List.of(role));
        return su;
    }
}
