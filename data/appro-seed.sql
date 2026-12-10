-- =====================================================================
-- Données de démonstration du module Approvisionnement & Stocks (cahier §7.2 P1, §8.2 scénario en 16 étapes).
-- À lancer APRÈS install/sirh-schema.sql, install/sirh-donnees.sql (ou les scripts data/ du SIRH)
-- et install/approvisionnement-schema.sql.
--
-- Contenu :
--   * unités DEP-PROD (Production) et S-APPRO (Service Approvisionnement), postes et affectations ;
--   * 6 comptes : acheteur, resp.appro, magasinier, cq, comptable (Finance, distinct de finance.daf), chef.prod ;
--     mot de passe = hash_demo_<login avec _ à la place du point> (en clair, re-haché à la 1re connexion) ;
--     adresses en @demo.test (domaine réservé : aucun email ne peut partir vers une vraie boîte) ;
--   * politique : poste_daf = 2, poste_dg = 1 ;
--   * référentiels : entité, site, dépôt central (DISP + QUAR), familles, unités (1 CARTON = 12 UNITE),
--     produits, services et immobilisation (type_article explicite), fournisseurs A / B / C du fil rouge avec leur RIB et leurs tarifs sur la matière première ;
--   * budgets APPROVISIONNEMENT 2026 et 2027 : 5 000 000 Ar sur DEP-PROD, 2 000 000 Ar sur DEP-DEV ;
--   * engagement de reprise : un BC ENVOYE de 3 200 000 Ar HT sur DEP-PROD pour chaque exercice
--     (disponible Production = 1 800 000 Ar, étape 6 de la démo, quelle que soit l'année de la date souhaitée) ;
--   * stock initial : 12 unités de l'article de l'étape 1 (clavier), 0 sur la matière première de l'étape 4.
--
-- Les documents de reprise utilisent des références « …-REPRISE-… » : les compteurs officiels ne sont pas
-- consommés, la démo produit donc bien DA-2026-0001, CF-2026-0001 et BC-2026-0001.
-- Le script peut être relancé sans erreur ni doublon.
-- Il se termine par une vérification des prérequis des 16 étapes (§8.2) : il échoue et annule tout si l'un manque.
-- =====================================================================
BEGIN;

-- ------------------------------------------------------------------ 1. Organisation
INSERT INTO unite_orga (code, type, libelle, id_unite_mere)
SELECT 'DEP-PROD', 'DEPARTEMENT', 'Departement Production', (SELECT id FROM unite_orga WHERE code = 'DG')
WHERE NOT EXISTS (SELECT 1 FROM unite_orga WHERE code = 'DEP-PROD');

INSERT INTO unite_orga (code, type, libelle, id_unite_mere)
SELECT 'S-APPRO', 'SERVICE', 'Service Approvisionnement', (SELECT id FROM unite_orga WHERE code = 'DG')
WHERE NOT EXISTS (SELECT 1 FROM unite_orga WHERE code = 'S-APPRO');

WITH metiers(libelle, categorie) AS (VALUES
    ('Responsable approvisionnement', 1),
    ('Acheteur', 2),
    ('Magasinier', 3),
    ('Controleur qualite', 2)
)
INSERT INTO metier (libelle, id_categorie)
SELECT m.libelle, m.categorie FROM metiers m
WHERE NOT EXISTS (SELECT 1 FROM metier x WHERE x.libelle = m.libelle);

-- Postes (le supérieur direct est résolu par code, dans l'ordre d'insertion)
WITH postes(code, libelle, unite, metier, echelon, superieur) AS (VALUES
    ('POST-019', 'Chef du departement production',  'DEP-PROD', 'Chef de departement',            3, 'POST-001'),
    ('POST-020', 'Responsable approvisionnement',   'S-APPRO',  'Responsable approvisionnement',  3, 'POST-001'),
    ('POST-021', 'Acheteur',                        'S-APPRO',  'Acheteur',                       2, 'POST-020'),
    ('POST-022', 'Magasinier',                      'S-APPRO',  'Magasinier',                     2, 'POST-020'),
    ('POST-023', 'Controleur qualite',              'DEP-PROD', 'Controleur qualite',             2, 'POST-019'),
    ('POST-024', 'Comptable fournisseurs',          'S-COMPTA', 'Comptable',                      2, 'POST-005')
)
INSERT INTO poste (code, id_metier, id_echelon, id_unite_orga, id_superieur_direct, libelle, etat, statut_occupation)
SELECT p.code,
       (SELECT id FROM metier WHERE libelle = p.metier ORDER BY id LIMIT 1),
       p.echelon,
       (SELECT id FROM unite_orga WHERE code = p.unite),
       NULL, p.libelle, 'ACTIF', 'OCCUPE'
FROM postes p
WHERE NOT EXISTS (SELECT 1 FROM poste x WHERE x.code = p.code);

WITH sup(code, superieur) AS (VALUES
    ('POST-019', 'POST-001'), ('POST-020', 'POST-001'), ('POST-021', 'POST-020'),
    ('POST-022', 'POST-020'), ('POST-023', 'POST-019'), ('POST-024', 'POST-005')
)
UPDATE poste p SET id_superieur_direct = (SELECT id FROM poste WHERE code = s.superieur)
FROM sup s WHERE p.code = s.code AND p.id_superieur_direct IS NULL;

UPDATE unite_orga SET id_poste_responsable = (SELECT id FROM poste WHERE code = 'POST-019')
WHERE code = 'DEP-PROD' AND id_poste_responsable IS NULL;
UPDATE unite_orga SET id_poste_responsable = (SELECT id FROM poste WHERE code = 'POST-020')
WHERE code = 'S-APPRO' AND id_poste_responsable IS NULL;

-- Salariés (noms fictifs) et affectations
WITH salaries(matricule, nom, prenoms, poste) AS (VALUES
    ('EMP-2026-019', 'RAZAFY',      'Tiana',  'POST-019'),
    ('EMP-2026-020', 'RANDRIA',     'Mamy',   'POST-020'),
    ('EMP-2026-021', 'RAKOTO',      'Hery',   'POST-021'),
    ('EMP-2026-022', 'RABE',        'Fidy',   'POST-022'),
    ('EMP-2026-023', 'ANDRIANINA',  'Soa',    'POST-023'),
    ('EMP-2026-024', 'RASOA',       'Lova',   'POST-024')
)
INSERT INTO employe (matricule, nom, prenoms)
SELECT s.matricule, s.nom, s.prenoms FROM salaries s
WHERE NOT EXISTS (SELECT 1 FROM employe e WHERE e.matricule = s.matricule);

WITH salaries(matricule, poste) AS (VALUES
    ('EMP-2026-019', 'POST-019'), ('EMP-2026-020', 'POST-020'), ('EMP-2026-021', 'POST-021'),
    ('EMP-2026-022', 'POST-022'), ('EMP-2026-023', 'POST-023'), ('EMP-2026-024', 'POST-024')
)
INSERT INTO affectation (id_poste, id_employe, date_debut)
SELECT p.id, e.id, DATE '2026-01-05'
FROM salaries s
JOIN poste p ON p.code = s.poste
JOIN employe e ON e.matricule = s.matricule
WHERE NOT EXISTS (SELECT 1 FROM affectation a WHERE a.id_poste = p.id AND a.date_fin IS NULL);

-- ------------------------------------------------------------------ 2. Comptes de démonstration
WITH comptes(matricule, login, mdp, email) AS (VALUES
    ('EMP-2026-019', 'chef.prod',   'hash_demo_chef_prod',   'chef.prod@demo.test'),
    ('EMP-2026-020', 'resp.appro',  'hash_demo_resp_appro',  'resp.appro@demo.test'),
    ('EMP-2026-021', 'acheteur',    'hash_demo_acheteur',    'acheteur@demo.test'),
    ('EMP-2026-022', 'magasinier',  'hash_demo_magasinier',  'magasinier@demo.test'),
    ('EMP-2026-023', 'cq',          'hash_demo_cq',          'cq@demo.test'),
    ('EMP-2026-024', 'comptable',   'hash_demo_comptable',   'comptable@demo.test')
)
INSERT INTO "user" (login, mot_de_passe, id_employe, email, nom_complet, statut)
SELECT c.login, c.mdp, e.id, c.email, TRIM(COALESCE(e.prenoms, '') || ' ' || INITCAP(e.nom)), 'ACTIF'
FROM comptes c JOIN employe e ON e.matricule = c.matricule
WHERE NOT EXISTS (SELECT 1 FROM "user" u WHERE u.login = c.login);

WITH roles(login, role) AS (VALUES
    ('chef.prod', 'Manager'),
    ('resp.appro', 'ResponsableAppro'),
    ('acheteur', 'Acheteur'),
    ('magasinier', 'Magasinier'),
    ('cq', 'ControleurQualite'),
    ('comptable', 'Finance')
)
INSERT INTO user_role (id_user, id_role)
SELECT u.id, r.id FROM roles x
JOIN "user" u ON u.login = x.login
JOIN role r ON r.libelle = x.role
WHERE NOT EXISTS (SELECT 1 FROM user_role ur WHERE ur.id_user = u.id AND ur.id_role = r.id);

-- Adresses de démo pour les comptes SIRH qui interviennent dans le circuit (seulement si vides)
UPDATE "user" SET email = login || '@demo.test'
WHERE login IN ('admin', 'dg', 'finance.daf', 'manager.dev', 'dsi', 'dev.senior') AND (email IS NULL OR email = '');

-- ------------------------------------------------------------------ 3. Politique
UPDATE politique_appro SET valeur = '2' WHERE cle = 'poste_daf';
UPDATE politique_appro SET valeur = '1' WHERE cle = 'poste_dg';

-- ------------------------------------------------------------------ 4. Organisation physique
INSERT INTO entite_legale (code, libelle, nif, stat)
VALUES ('ENT-01', 'Societe de demonstration', '0000000001', '00000 00 0000 0 00001')
ON CONFLICT (code) DO NOTHING;

INSERT INTO site (id_entite_legale, code, libelle, adresse)
SELECT id, 'SITE-TNR', 'Site Antananarivo', 'Antananarivo' FROM entite_legale WHERE code = 'ENT-01'
ON CONFLICT (code) DO NOTHING;

INSERT INTO depot (id_site, code, libelle)
SELECT id, 'DEP-CENTRAL', 'Depot central' FROM site WHERE code = 'SITE-TNR'
ON CONFLICT (code) DO NOTHING;

-- RG-REF-A07 : tout dépôt actif a au moins un emplacement DISPONIBLE et un QUARANTAINE
WITH empl(code, libelle, type) AS (VALUES
    ('DISP', 'Stock disponible', 'DISPONIBLE'),
    ('QUAR', 'Quarantaine', 'QUARANTAINE'),
    ('REBUT', 'Rebut', 'REBUT')
)
INSERT INTO emplacement (id_depot, code, libelle, type)
SELECT d.id, e.code, e.libelle, e.type FROM empl e, depot d
WHERE d.code = 'DEP-CENTRAL'
ON CONFLICT (id_depot, code) DO NOTHING;

-- ------------------------------------------------------------------ 5. Référentiel articles
INSERT INTO unite_mesure (code, libelle) VALUES
    ('UNITE', 'Unite'), ('CARTON', 'Carton de 12'), ('KG', 'Kilogramme'),
    ('HEURE', 'Heure'), ('FORFAIT', 'Forfait')
ON CONFLICT (code) DO NOTHING;

INSERT INTO famille_article (code, libelle, arbitrage_dg_obligatoire) VALUES
    ('FOURN-BUREAU', 'Fournitures et petit materiel', false),
    ('MATIERES', 'Matieres premieres de production', false),
    ('INFORMATIQUE', 'Materiel informatique', false),
    ('SERVICES', 'Prestations de service', false)
ON CONFLICT (code) DO NOTHING;

-- type_article : PRODUIT (catégorie d'usage), SERVICE ou IMMOBILISATION (catégorie égale au type).
-- Un service n'est jamais stocké ; il se compte à l'heure ou au forfait.
WITH articles(sku, libelle, famille, type_article, categorie, unite, stockable) AS (VALUES
    -- Étape 1 démo : DA hors MP de 20 unités, 12 servies sur stock
    ('FOU-CLAV-001', 'Clavier USB AZERTY',               'FOURN-BUREAU', 'PRODUIT',        'FOURNITURE',       'UNITE',   true),
    -- Étape 4 démo : matière première de 100 unités, stock 0
    ('MP-COMP-001',  'Composant electronique CE-100',    'MATIERES',     'PRODUIT',        'MATIERE_PREMIERE', 'UNITE',   true),
    -- Matière première de l'engagement de reprise
    ('MP-FIL-002',   'Bobine de fil de cuivre 2 mm',     'MATIERES',     'PRODUIT',        'MATIERE_PREMIERE', 'UNITE',   true),
    ('IMM-PC-001',   'Ordinateur portable 15 pouces',    'INFORMATIQUE', 'IMMOBILISATION', 'IMMOBILISATION',   'UNITE',   true),
    -- Services (Référentiels achats → Services) : DA hors matière première uniquement
    ('SRV-MAINT-01', 'Maintenance preventive machines',  'SERVICES',     'SERVICE',        'SERVICE',          'UNITE',   false),
    ('SRV-TRANS-01', 'Transport de marchandises',        'SERVICES',     'SERVICE',        'SERVICE',          'FORFAIT', false),
    ('SRV-NETT-01',  'Nettoyage des locaux',             'SERVICES',     'SERVICE',        'SERVICE',          'HEURE',   false)
)
INSERT INTO article (sku, libelle, id_famille, type_article, categorie, id_unite_base, taux_tva, est_stockable)
SELECT a.sku, a.libelle, f.id, a.type_article, a.categorie, u.id, 20.00, a.stockable
FROM articles a
JOIN famille_article f ON f.code = a.famille
JOIN unite_mesure u ON u.code = a.unite
ON CONFLICT (sku) DO NOTHING;

-- 1 CARTON = 12 UNITE (conversion d'achat, RG-REF-A01)
INSERT INTO article_conversion (id_article, id_unite, facteur)
SELECT a.id, u.id, 12 FROM article a, unite_mesure u
WHERE a.sku IN ('FOU-CLAV-001', 'MP-COMP-001') AND u.code = 'CARTON'
ON CONFLICT (id_article, id_unite) DO NOTHING;

INSERT INTO seuil_stock (id_article, id_depot, mini, alerte, maxi)
SELECT a.id, d.id, 2, 5, 50 FROM article a, depot d
WHERE a.sku = 'FOU-CLAV-001' AND d.code = 'DEP-CENTRAL'
ON CONFLICT (id_article, id_depot) DO NOTHING;

-- ------------------------------------------------------------------ 6. Fournisseurs du fil rouge (A / B / C)
-- A = 2 j de livraison, paiement 15 j, qualité 16 ; B = 14 j, 30 j, 16 ; C = 7 j, 30 j, 12
INSERT INTO tiers (code, type, raison_sociale, adresse, email, telephone, delai_paiement, note_qualite) VALUES
    ('FRS-A', 'FOURNISSEUR', 'Fournisseur A - Rapide Distribution', 'Antananarivo', 'contact@frs-a.demo.test', '+261 20 00 000 01', 15, 16.00),
    ('FRS-B', 'FOURNISSEUR', 'Fournisseur B - Prix Industrie',      'Toamasina',    'contact@frs-b.demo.test', '+261 20 00 000 02', 30, 16.00),
    ('FRS-C', 'FOURNISSEUR', 'Fournisseur C - Composants Ocean',    'Mahajanga',    'contact@frs-c.demo.test', '+261 20 00 000 03', 30, 12.00)
ON CONFLICT (code) DO NOTHING;

-- RIB saisis par la Finance (RG-REF-A05) ; numéros fictifs
-- date_saisie = date de début : sinon la garde anti-fraude RIB / paiement (RG-DRT-A02, 30 jours) empêcherait
-- finance.daf de payer A, B ou C pendant un mois après le chargement du seed.
INSERT INTO coordonnees_bancaires_tiers (id_tiers, banque, agence, titulaire, iban, date_debut, actif, id_user_saisie, date_saisie)
SELECT t.id, r.banque, r.agence, t.raison_sociale, r.iban, DATE '2026-01-02', true,
       (SELECT id FROM "user" WHERE login = 'finance.daf'), TIMESTAMP '2026-01-02 09:00'
FROM (VALUES
    ('FRS-A', 'Banque Demo 1', 'Analakely', 'MG46 0000 1000 0100 0000 0000 001'),
    ('FRS-B', 'Banque Demo 2', 'Toamasina', 'MG46 0000 2000 0200 0000 0000 002'),
    ('FRS-C', 'Banque Demo 3', 'Mahajanga', 'MG46 0000 3000 0300 0000 0000 003')
) AS r(code, banque, agence, iban)
JOIN tiers t ON t.code = r.code
WHERE NOT EXISTS (SELECT 1 FROM coordonnees_bancaires_tiers c WHERE c.id_tiers = t.id);

-- Tarifs fournisseur du fil rouge sur la matière première de l'étape 4 (écran TarifsFournisseur.vue) :
-- A = 10 000 Ar / 2 j, B = 9 500 Ar / 14 j, C = 9 800 Ar / 7 j (prix HT par unité, valables sur 2026-2027)
INSERT INTO tarif_fournisseur (id_tiers, id_article, id_unite, prix_ht, delai_livraison_jours, date_debut, date_fin)
SELECT t.id, a.id, u.id, r.prix, r.delai, DATE '2026-01-01', DATE '2027-12-31'
FROM (VALUES ('FRS-A', 10000.00, 2), ('FRS-B', 9500.00, 14), ('FRS-C', 9800.00, 7)) AS r(code, prix, delai)
JOIN tiers t ON t.code = r.code
JOIN article a ON a.sku = 'MP-COMP-001'
JOIN unite_mesure u ON u.code = 'UNITE'
WHERE NOT EXISTS (SELECT 1 FROM tarif_fournisseur x WHERE x.id_tiers = t.id AND x.id_article = a.id);

-- ------------------------------------------------------------------ 7. Budgets APPROVISIONNEMENT validés
INSERT INTO budget_unite (id_unite_orga, exercice, montant, montant_propose, statut, id_user_propose, id_user_decision,
                          date_decision, commentaire, nature)
SELECT u.id, b.exercice, b.montant, b.montant, 'VALIDE',
       (SELECT id FROM "user" WHERE login = 'finance.daf'),
       (SELECT id FROM "user" WHERE login = 'dg'),
       TIMESTAMP '2026-01-10 09:00', 'Budget approvisionnement de demonstration', 'APPROVISIONNEMENT'
FROM (VALUES
    ('DEP-PROD', 2026, 5000000.0), ('DEP-PROD', 2027, 5000000.0),
    ('DEP-DEV',  2026, 2000000.0), ('DEP-DEV',  2027, 2000000.0)
) AS b(unite, exercice, montant)
JOIN unite_orga u ON u.code = b.unite
ON CONFLICT (id_unite_orga, exercice, nature) DO NOTHING;

-- ------------------------------------------------------------------ 8. Engagement de reprise : BC de 3 200 000 Ar HT sur DEP-PROD
-- Chaîne complète et cohérente (DA → consultation → pro-forma → arbitrage → BC), une par exercice.
DO $$
DECLARE
    ex           integer;
    v_prod       integer := (SELECT id FROM unite_orga WHERE code = 'DEP-PROD');
    v_appro      integer := (SELECT id FROM unite_orga WHERE code = 'S-APPRO');
    v_acheteur   integer := (SELECT id FROM "user" WHERE login = 'acheteur');
    v_resp       integer := (SELECT id FROM "user" WHERE login = 'resp.appro');
    v_dg         integer := (SELECT id FROM "user" WHERE login = 'dg');
    v_depot      integer := (SELECT id FROM depot WHERE code = 'DEP-CENTRAL');
    v_article    integer := (SELECT id FROM article WHERE sku = 'MP-FIL-002');
    v_unite      integer := (SELECT id FROM unite_mesure WHERE code = 'UNITE');
    v_tiers      integer := (SELECT id FROM tiers WHERE code = 'FRS-B');
    v_da         integer;
    v_dal        integer;
    v_cf         integer;
    v_cfl        integer;
    v_pf         integer;
    v_dec        integer;
    v_bc         integer;
BEGIN
    FOREACH ex IN ARRAY ARRAY[2026, 2027] LOOP
        CONTINUE WHEN EXISTS (SELECT 1 FROM bon_commande WHERE reference = 'BC-REPRISE-' || ex);

        INSERT INTO demande_achat (reference, nature, id_unite_emettrice, id_unite_imputation, id_demandeur,
                                   id_depot_cible, date_souhaitee, justification, etat, date_creation)
        VALUES ('DA-REPRISE-' || ex, 'MATIERE_PREMIERE', v_appro, v_prod, v_acheteur, v_depot,
                make_date(ex, 2, 15), 'Reprise historique : commande de fil de cuivre en cours', 'COMMANDEE',
                TIMESTAMP '2026-11-02 10:00')
        RETURNING id INTO v_da;

        INSERT INTO demande_achat_ligne (id_da, id_article, id_unite, qte_demandee, qte_base_demandee,
                                         qte_a_acheter, prix_indicatif, etat)
        VALUES (v_da, v_article, v_unite, 400, 400, 400, 8000, 'COMMANDEE')
        RETURNING id INTO v_dal;

        INSERT INTO histo_demande_achat (id_da, etat_avant, etat_apres, action, id_user, commentaire, date_action)
        VALUES (v_da, NULL, 'COMMANDEE', 'REPRISE', v_acheteur, 'Reprise de l''engagement existant', TIMESTAMP '2026-11-02 10:00');

        INSERT INTO consultation (reference, objet, id_unite_imputation, exercice, nature_budget, id_acheteur, mode,
                                  w_prix, w_delai, w_paiement, w_qualite, derogation, motif_derogation,
                                  justification_derogation, etat, date_creation)
        VALUES ('CF-REPRISE-' || ex, 'Reprise : fil de cuivre production', v_prod, ex, 'APPROVISIONNEMENT', v_acheteur,
                'GLOBAL', 40, 30, 15, 15, true, 'FOURNISSEUR_UNIQUE',
                'Reprise d''une commande passée avant la mise en service du module (fournisseur déjà retenu).',
                'ARBITREE', TIMESTAMP '2026-11-03 10:00')
        RETURNING id INTO v_cf;

        INSERT INTO consultation_ligne (id_consultation, id_da_ligne, id_article, id_unite, quantite)
        VALUES (v_cf, v_dal, v_article, v_unite, 400)
        RETURNING id INTO v_cfl;

        INSERT INTO proforma (id_consultation, id_tiers, ref_devis, date_devis, delai_livraison, delai_paiement,
                              note_qualite, montant_total_ht, montant_total_ttc)
        VALUES (v_cf, v_tiers, 'DEV-B-REPRISE-' || ex, DATE '2026-11-03', 14, 30, 16, 3200000, 3840000)
        RETURNING id INTO v_pf;

        INSERT INTO proforma_ligne (id_proforma, id_consultation_ligne, prix_unitaire_ht, taux_tva, montant_ht, retenue)
        VALUES (v_pf, v_cfl, 8000, 20, 3200000, true);

        INSERT INTO decision_arbitrage (id_consultation, id_proforma, choix, derogation_approuvee, motif, montant_ht,
                                        id_user, date_decision)
        VALUES (v_cf, v_pf, 'RECOMMANDE', true, 'Reprise de l''engagement existant', 3200000, v_dg,
                TIMESTAMP '2026-11-04 10:00')
        RETURNING id INTO v_dec;

        INSERT INTO bon_commande (reference, id_tiers, id_decision, id_consultation, id_depot, id_unite_imputation,
                                  exercice, nature_budget, date_commande, date_livraison_prevue, conditions_paiement,
                                  frais_annexes_ht, montant_ht, montant_tva, montant_ttc, montant_engage_ht,
                                  id_acheteur, id_valideur, etat, date_creation)
        VALUES ('BC-REPRISE-' || ex, v_tiers, v_dec, v_cf, v_depot, v_prod, ex, 'APPROVISIONNEMENT',
                DATE '2026-11-05', make_date(ex + 1, 1, 31), 30, 0, 3200000, 640000, 3840000, 3200000,
                v_acheteur, v_resp, 'ENVOYE', TIMESTAMP '2026-11-05 10:00')
        RETURNING id INTO v_bc;

        INSERT INTO bon_commande_ligne (id_bc, id_da_ligne, id_article, id_unite, qte_commandee, prix_unitaire_ht,
                                        taux_tva, montant_ht)
        VALUES (v_bc, v_dal, v_article, v_unite, 400, 8000, 20, 3200000);
    END LOOP;
END $$;

-- ------------------------------------------------------------------ 9. Stock initial (RG-STK : mouvement + solde + CUMP)
-- 12 claviers à 25 000 Ar ; rien sur la matière première de l'étape 4.
DO $$
DECLARE
    v_article integer := (SELECT id FROM article WHERE sku = 'FOU-CLAV-001');
    v_depot   integer := (SELECT id FROM depot WHERE code = 'DEP-CENTRAL');
    v_empl    integer := (SELECT e.id FROM emplacement e JOIN depot d ON d.id = e.id_depot
                          WHERE d.code = 'DEP-CENTRAL' AND e.code = 'DISP');
    v_user    integer := (SELECT id FROM "user" WHERE login = 'resp.appro');
    v_num     integer;
BEGIN
    IF EXISTS (SELECT 1 FROM mouvement_stock WHERE type = 'ENTREE_INITIALE' AND id_article = v_article) THEN
        RETURN;
    END IF;

    INSERT INTO compteur_reference (prefixe, annee, dernier_numero) VALUES ('MVT', 2026, 1)
    ON CONFLICT (prefixe, annee) DO UPDATE SET dernier_numero = compteur_reference.dernier_numero + 1
    RETURNING dernier_numero INTO v_num;

    INSERT INTO mouvement_stock (reference, type, id_article, source, destination, quantite, cout_unitaire, valeur,
                                 type_origine, id_origine, motif, id_user, date_mouvement)
    VALUES ('MVT-2026-' || lpad(v_num::text, 4, '0'), 'ENTREE_INITIALE', v_article, NULL, v_empl, 12, 25000, 300000,
            'STOCK_INITIAL', v_article, 'Reprise de stock initial (inventaire d''ouverture)', v_user,
            TIMESTAMP '2026-01-05 08:00');

    INSERT INTO stock_solde (id_article, id_emplacement, quantite, qte_reservee)
    VALUES (v_article, v_empl, 12, 0);

    INSERT INTO valorisation_article_depot (id_article, id_depot, qte_valorisee, cump)
    VALUES (v_article, v_depot, 12, 25000)
    ON CONFLICT (id_article, id_depot) DO NOTHING;
END $$;

-- ------------------------------------------------------------------ 10. Vérification du scénario complet (§8.2, 16 étapes)
-- Chaque prérequis manquant fait échouer le script (RAISE EXCEPTION) : la transaction est annulée et rien n'est chargé.
DO $$
DECLARE
    manque text[] := ARRAY[]::text[];
    v_n    numeric;
    -- Une DA hors reprise ou un inventaire existe : la démo a commencé, l'état initial (stock, disponible, compteurs) a changé normalement
    v_demo boolean := EXISTS (SELECT 1 FROM demande_achat WHERE reference NOT LIKE '%-REPRISE-%')
                      OR EXISTS (SELECT 1 FROM inventaire);
BEGIN
    -- Comptes actifs avec leur rôle (étapes 1 à 16)
    SELECT array_agg(x.login || ' (' || x.role || ')') INTO STRICT manque
    FROM (VALUES ('manager.dev', 'Manager'), ('dsi', NULL), ('acheteur', 'Acheteur'), ('resp.appro', 'ResponsableAppro'),
                 ('magasinier', 'Magasinier'), ('cq', 'ControleurQualite'), ('comptable', 'Finance'),
                 ('finance.daf', 'Finance'), ('dg', 'DG')) AS x(login, role)
    WHERE NOT EXISTS (
        SELECT 1 FROM "user" u
        WHERE u.login = x.login AND u.statut = 'ACTIF'
          AND (x.role IS NULL OR EXISTS (SELECT 1 FROM user_role ur JOIN role r ON r.id = ur.id_role
                                         WHERE ur.id_user = u.id AND r.libelle = x.role)));
    manque := COALESCE(manque, ARRAY[]::text[]);

    -- Étape 2 : le N+1 de manager.dev est occupé par dsi
    IF NOT EXISTS (SELECT 1 FROM "user" m
                   JOIN affectation am ON am.id_employe = m.id_employe AND am.date_fin IS NULL
                   JOIN poste pm ON pm.id = am.id_poste
                   JOIN affectation ad ON ad.id_poste = pm.id_superieur_direct AND ad.date_fin IS NULL
                   JOIN "user" d ON d.id_employe = ad.id_employe AND d.login = 'dsi'
                   WHERE m.login = 'manager.dev') THEN
        manque := manque || 'N+1 de manager.dev = dsi'::text;
    END IF;
    -- Étapes 6 et 7 : poste_daf et poste_dg occupés par finance.daf et dg (RG-DRT-A03)
    IF NOT EXISTS (SELECT 1 FROM politique_appro pa JOIN affectation a ON a.id_poste = pa.valeur::int AND a.date_fin IS NULL
                   JOIN "user" u ON u.id_employe = a.id_employe AND u.login = 'finance.daf' WHERE pa.cle = 'poste_daf') THEN
        manque := manque || 'poste_daf occupé par finance.daf'::text;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM politique_appro pa JOIN affectation a ON a.id_poste = pa.valeur::int AND a.date_fin IS NULL
                   JOIN "user" u ON u.id_employe = a.id_employe AND u.login = 'dg' WHERE pa.cle = 'poste_dg') THEN
        manque := manque || 'poste_dg occupé par dg'::text;
    END IF;
    -- Étape 3 : 12 claviers disponibles ; étape 4 : matière première à 0 (état initial, avant la démo)
    IF NOT v_demo THEN
    SELECT COALESCE(SUM(s.quantite - s.qte_reservee), 0) INTO v_n FROM stock_solde s
    JOIN article a ON a.id = s.id_article JOIN emplacement e ON e.id = s.id_emplacement
    WHERE a.sku = 'FOU-CLAV-001' AND e.type = 'DISPONIBLE';
    IF v_n <> 12 THEN manque := manque || ('stock clavier = 12 (trouvé ' || v_n || ')')::text; END IF;
    SELECT COALESCE(SUM(s.quantite), 0) INTO v_n FROM stock_solde s JOIN article a ON a.id = s.id_article
    WHERE a.sku = 'MP-COMP-001';
    IF v_n <> 0 THEN manque := manque || ('stock MP-COMP-001 = 0 (trouvé ' || v_n || ')')::text; END IF;
    END IF;
    -- Étape 5 : trois fournisseurs actifs avec leur tarif
    SELECT count(DISTINCT t.id) INTO v_n FROM tiers t JOIN tarif_fournisseur f ON f.id_tiers = t.id
    JOIN article a ON a.id = f.id_article AND a.sku = 'MP-COMP-001'
    WHERE t.code IN ('FRS-A', 'FRS-B', 'FRS-C') AND t.statut = 'ACTIF';
    IF v_n < 3 THEN manque := manque || ('3 fournisseurs actifs tarifés (trouvé ' || v_n || ')')::text; END IF;
    -- Étape 6 : disponible Production = 1 800 000 Ar sur chaque exercice (état initial, avant la démo)
    IF NOT v_demo THEN
    FOR v_n IN SELECT b.montant - COALESCE((SELECT SUM(bc.montant_engage_ht) FROM bon_commande bc
                                             WHERE bc.id_unite_imputation = b.id_unite_orga AND bc.exercice = b.exercice
                                               AND bc.nature_budget = 'APPROVISIONNEMENT' AND bc.etat NOT IN ('BROUILLON', 'ANNULE')), 0)
               FROM budget_unite b JOIN unite_orga u ON u.id = b.id_unite_orga
               WHERE u.code = 'DEP-PROD' AND b.nature = 'APPROVISIONNEMENT' AND b.statut = 'VALIDE' AND b.exercice IN (2026, 2027)
    LOOP
        IF v_n <> 1800000 THEN manque := manque || ('disponible DEP-PROD = 1 800 000 (trouvé ' || v_n || ')')::text; END IF;
    END LOOP;
    END IF;
    -- Catalogue séparé : produits, services et immobilisation bien typés (pages Produits / Services / Immobilisations)
    SELECT count(*) INTO v_n FROM article
    WHERE (sku IN ('FOU-CLAV-001', 'MP-COMP-001', 'MP-FIL-002') AND type_article = 'PRODUIT')
       OR (sku IN ('SRV-MAINT-01', 'SRV-TRANS-01', 'SRV-NETT-01') AND type_article = 'SERVICE' AND NOT est_stockable)
       OR (sku = 'IMM-PC-001' AND type_article = 'IMMOBILISATION');
    IF v_n <> 7 THEN manque := manque || ('7 articles de démo correctement typés (trouvé ' || v_n || ')')::text; END IF;
    -- Étapes 9 et 10 : dépôt central avec emplacements DISPONIBLE et QUARANTAINE actifs
    IF (SELECT count(DISTINCT e.type) FROM emplacement e JOIN depot d ON d.id = e.id_depot
        WHERE d.code = 'DEP-CENTRAL' AND e.actif AND e.type IN ('DISPONIBLE', 'QUARANTAINE')) < 2 THEN
        manque := manque || 'DEP-CENTRAL avec DISPONIBLE et QUARANTAINE'::text;
    END IF;
    -- Avant la démo, les compteurs officiels sont libres : elle produit DA-2026-0001, CF-2026-0001 et BC-2026-0001
    IF NOT v_demo AND EXISTS (SELECT 1 FROM compteur_reference
                              WHERE annee = 2026 AND prefixe IN ('DA', 'CF', 'BC') AND dernier_numero > 0) THEN
        manque := manque || 'compteurs DA/CF/BC 2026 non consommés'::text;
    END IF;

    IF array_length(manque, 1) > 0 THEN
        RAISE EXCEPTION 'appro-seed : prérequis du scénario manquants : %', array_to_string(manque, ' ; ');
    END IF;
    RAISE NOTICE 'appro-seed : les prérequis des 16 étapes du scénario sont en place.';
END $$;

COMMIT;
