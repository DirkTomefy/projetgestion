-- =====================================================================
-- ERP MODULAIRE — APPROVISIONNEMENT & STOCKS (Blocs A0 à A5) — v1.5
-- Script additif compatible avec sirh-schema.sql + sirh-donnees.sql (PostgreSQL)
--
-- Ordre d'installation :
--   1) sirh-schema.sql
--   2) sirh-donnees.sql
--   3) Ce script (transactionnel : BEGIN ... COMMIT)
-- =====================================================================

BEGIN;

SET search_path = public;

-- =====================================================================
-- SECTION 0 : ÉVOLUTIONS DU SOCLE SIRH EXISTANT (Annexe B)
-- =====================================================================

-- 0.1 Enveloppes budgétaires par nature (RG-SOC-01)
ALTER TABLE budget_unite
    ADD COLUMN IF NOT EXISTS nature VARCHAR(30) DEFAULT 'RH' NOT NULL;

ALTER TABLE budget_unite
    DROP CONSTRAINT IF EXISTS ck_budget_unite_nature;
ALTER TABLE budget_unite
    ADD CONSTRAINT ck_budget_unite_nature
        CHECK (nature IN ('RH', 'APPROVISIONNEMENT', 'INVESTISSEMENT'));

DO $$ DECLARE c text; BEGIN
    FOR c IN SELECT conname FROM pg_constraint
             WHERE conrelid = 'budget_unite'::regclass AND contype = 'u'
               AND conname <> 'uq_budget_unite_orga_exercice_nature'
    LOOP
        EXECUTE format('ALTER TABLE budget_unite DROP CONSTRAINT %I', c);
    END LOOP;
END $$;

ALTER TABLE budget_unite
    DROP CONSTRAINT IF EXISTS uq_budget_unite_orga_exercice_nature;
ALTER TABLE budget_unite
    ADD CONSTRAINT uq_budget_unite_orga_exercice_nature
        UNIQUE (id_unite_orga, exercice, nature);

-- 0.2 Délégations scopées par périmètre (RG-SOC-02)
ALTER TABLE delegation
    ADD COLUMN IF NOT EXISTS perimetre VARCHAR(30) DEFAULT 'TOUT' NOT NULL;

ALTER TABLE delegation
    DROP CONSTRAINT IF EXISTS ck_delegation_perimetre;
ALTER TABLE delegation
    ADD CONSTRAINT ck_delegation_perimetre
        CHECK (perimetre IN ('TOUT', 'RH', 'APPROVISIONNEMENT', 'FINANCE'));

-- 0.3 Enrichissement audit & notifications (RG-SOC-05, RG-AUD-A01)
ALTER TABLE journal_audit
    ADD COLUMN IF NOT EXISTS module VARCHAR(30) DEFAULT 'RH',
    ADD COLUMN IF NOT EXISTS type_entite VARCHAR(60),
    ADD COLUMN IF NOT EXISTS id_entite integer;

ALTER TABLE notification
    ADD COLUMN IF NOT EXISTS module VARCHAR(30) DEFAULT 'RH';

-- 0.4 Nouveaux rôles métier Approvisionnement (RG-DRT-A)
CREATE UNIQUE INDEX IF NOT EXISTS ux_role_libelle ON role (libelle);

INSERT INTO role (libelle) VALUES
    ('Acheteur'),
    ('ResponsableAppro'),
    ('Magasinier'),
    ('ControleurQualite')
ON CONFLICT (libelle) DO NOTHING;

-- 0.5 Types de documents Approvisionnement (idempotent)
INSERT INTO type_document (libelle)
SELECT v.libelle
FROM (VALUES
    ('PROFORMA_FOURNISSEUR'),
    ('BON_COMMANDE'),
    ('BON_LIVRAISON'),
    ('JUSTIFICATIF_DEROGATION'),
    ('PREUVE_RECLAMATION'),
    ('FACTURE_FOURNISSEUR'),
    ('AVOIR_FOURNISSEUR'),
    ('JUSTIFICATIF_LITIGE')
) AS v(libelle)
WHERE NOT EXISTS (
    SELECT 1 FROM type_document td WHERE td.libelle = v.libelle
);

-- 0.6 Compteur atomique de références (RG-SOC-03)
CREATE TABLE compteur_reference (
    id SERIAL PRIMARY KEY,
    prefixe VARCHAR(20) NOT NULL,
    annee integer NOT NULL,
    dernier_numero integer DEFAULT 0 NOT NULL,
    CONSTRAINT ck_compteur_dernier_numero CHECK (dernier_numero >= 0),
    CONSTRAINT uq_compteur_prefixe_annee UNIQUE (prefixe, annee)
);

-- 0.7 Historique générique des changements d'état
CREATE TABLE histo_etat (
    id SERIAL PRIMARY KEY,
    type_entite VARCHAR(40) NOT NULL,
    id_entite integer NOT NULL,
    etat_avant VARCHAR(30),
    etat_apres VARCHAR(30) NOT NULL,
    id_user integer REFERENCES "user"(id),
    mention_delegation VARCHAR(200),
    commentaire text,
    date_action TIMESTAMP DEFAULT now() NOT NULL
);

-- =====================================================================
-- SECTION 1 : BLOC A0 — RÉFÉRENTIELS MAÎTRES (13 tables)
-- =====================================================================

CREATE TABLE famille_article (
    id SERIAL PRIMARY KEY,
    code VARCHAR(30) NOT NULL UNIQUE,
    libelle VARCHAR(150) NOT NULL,
    arbitrage_dg_obligatoire boolean DEFAULT false NOT NULL,
    actif boolean DEFAULT true NOT NULL
);

CREATE TABLE unite_mesure (
    id SERIAL PRIMARY KEY,
    code VARCHAR(20) NOT NULL UNIQUE,
    libelle VARCHAR(100) NOT NULL,
    actif boolean DEFAULT true NOT NULL
);

CREATE TABLE article (
    id SERIAL PRIMARY KEY,
    sku VARCHAR(50) NOT NULL UNIQUE,
    libelle VARCHAR(200) NOT NULL,
    description text,
    id_famille integer NOT NULL REFERENCES famille_article(id),
    type_article VARCHAR(20) NOT NULL,
    categorie VARCHAR(30) NOT NULL,
    id_unite_base integer NOT NULL REFERENCES unite_mesure(id),
    taux_tva numeric(5,2) DEFAULT 20.00 NOT NULL,
    valorisation VARCHAR(10) DEFAULT 'CUMP' NOT NULL,
    tracabilite VARCHAR(10) DEFAULT 'AUCUN' NOT NULL,
    est_stockable boolean DEFAULT true NOT NULL,
    actif boolean DEFAULT true NOT NULL,
    date_creation TIMESTAMP DEFAULT now() NOT NULL,
    duree_vie_mois integer,
    CONSTRAINT ck_article_duree_vie CHECK (duree_vie_mois IS NULL OR (duree_vie_mois > 0 AND type_article = 'IMMOBILISATION')),
    CONSTRAINT ck_article_categorie CHECK (categorie IN (
        'MATIERE_PREMIERE', 'MARCHANDISE_REVENTE', 'FOURNITURE',
        'EQUIPEMENT', 'IMMOBILISATION', 'SERVICE'
    )),
    CONSTRAINT ck_article_tva CHECK (taux_tva >= 0 AND taux_tva <= 100),
    CONSTRAINT ck_article_valo CHECK (valorisation IN ('CUMP', 'FIFO')),
    CONSTRAINT ck_article_tracabilite CHECK (tracabilite IN ('AUCUN', 'LOT', 'SERIE')),
    CONSTRAINT ck_article_service_non_stockable CHECK (categorie <> 'SERVICE' OR est_stockable = false),
    CONSTRAINT ck_article_type CHECK (type_article IN ('PRODUIT', 'SERVICE', 'IMMOBILISATION')),
    -- La catégorie décrit l'usage d'un produit ; elle est figée par le type pour un service ou une immobilisation
    CONSTRAINT ck_article_type_categorie CHECK (
        (type_article = 'PRODUIT' AND categorie IN ('MATIERE_PREMIERE', 'MARCHANDISE_REVENTE', 'FOURNITURE', 'EQUIPEMENT'))
        OR (type_article = 'SERVICE' AND categorie = 'SERVICE' AND est_stockable = false AND tracabilite = 'AUCUN')
        OR (type_article = 'IMMOBILISATION' AND categorie = 'IMMOBILISATION')
    )
);

CREATE INDEX idx_article_type ON article (type_article);

-- Compatibilité : un INSERT sans type, ou un UPDATE qui change la catégorie sans toucher au type,
-- déduit le type de la catégorie (seed, scripts, anciens tests)
CREATE OR REPLACE FUNCTION article_type_par_defaut() RETURNS trigger AS $$
BEGIN
    IF NEW.type_article IS NULL
       OR (TG_OP = 'UPDATE' AND NEW.type_article IS NOT DISTINCT FROM OLD.type_article
           AND NEW.categorie IS DISTINCT FROM OLD.categorie) THEN
        NEW.type_article := CASE NEW.categorie
            WHEN 'SERVICE' THEN 'SERVICE'
            WHEN 'IMMOBILISATION' THEN 'IMMOBILISATION'
            ELSE 'PRODUIT' END;
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_article_type ON article;
CREATE TRIGGER trg_article_type BEFORE INSERT OR UPDATE OF categorie ON article
    FOR EACH ROW EXECUTE FUNCTION article_type_par_defaut();


CREATE TABLE article_conversion (
    id SERIAL PRIMARY KEY,
    id_article integer NOT NULL REFERENCES article(id) ON DELETE CASCADE,
    id_unite integer NOT NULL REFERENCES unite_mesure(id),
    facteur numeric(18,6) NOT NULL,
    CONSTRAINT ck_conversion_facteur CHECK (facteur > 0),
    CONSTRAINT uq_article_conversion UNIQUE (id_article, id_unite)
);

CREATE TABLE tiers (
    id SERIAL PRIMARY KEY,
    code VARCHAR(50) NOT NULL UNIQUE,
    type VARCHAR(20) DEFAULT 'FOURNISSEUR' NOT NULL,
    raison_sociale VARCHAR(200) NOT NULL,
    nif VARCHAR(50),
    stat VARCHAR(50),
    adresse VARCHAR(255),
    email VARCHAR(150),
    telephone VARCHAR(50),
    delai_paiement integer DEFAULT 30 NOT NULL,
    devise VARCHAR(10) DEFAULT 'MGA' NOT NULL,
    note_qualite numeric(4,2) DEFAULT 12.00 NOT NULL,
    statut VARCHAR(20) DEFAULT 'ACTIF' NOT NULL,
    date_creation TIMESTAMP DEFAULT now() NOT NULL,
    CONSTRAINT ck_tiers_type CHECK (type IN ('FOURNISSEUR', 'CLIENT', 'MIXTE')),
    CONSTRAINT ck_tiers_delai CHECK (delai_paiement >= 0),
    CONSTRAINT ck_tiers_note CHECK (note_qualite >= 0 AND note_qualite <= 20),
    CONSTRAINT ck_tiers_statut CHECK (statut IN ('ACTIF', 'INACTIF'))
);

CREATE TABLE coordonnees_bancaires_tiers (
    id SERIAL PRIMARY KEY,
    id_tiers integer NOT NULL REFERENCES tiers(id) ON DELETE CASCADE,
    banque VARCHAR(150) NOT NULL,
    agence VARCHAR(150),
    titulaire VARCHAR(200) NOT NULL,
    iban VARCHAR(50) NOT NULL,
    date_debut date DEFAULT CURRENT_DATE NOT NULL,
    date_fin date,
    actif boolean DEFAULT true NOT NULL,
    id_user_saisie integer REFERENCES "user"(id),
    date_saisie TIMESTAMP DEFAULT now() NOT NULL,
    CONSTRAINT ck_rib_tiers_dates CHECK (date_fin IS NULL OR date_fin >= date_debut)
);

CREATE TABLE tarif_fournisseur (
    id SERIAL PRIMARY KEY,
    id_tiers integer NOT NULL REFERENCES tiers(id),
    id_article integer NOT NULL REFERENCES article(id),
    id_unite integer NOT NULL REFERENCES unite_mesure(id),
    prix_ht numeric(18,2) NOT NULL,
    delai_livraison_jours integer DEFAULT 0 NOT NULL,
    date_debut date NOT NULL,
    date_fin date,
    CONSTRAINT ck_tarif_prix CHECK (prix_ht >= 0),
    CONSTRAINT ck_tarif_delai CHECK (delai_livraison_jours >= 0),
    CONSTRAINT ck_tarif_dates CHECK (date_fin IS NULL OR date_fin >= date_debut)
);

CREATE TABLE entite_legale (
    id SERIAL PRIMARY KEY,
    code VARCHAR(30) NOT NULL UNIQUE,
    libelle VARCHAR(200) NOT NULL,
    nif VARCHAR(50),
    stat VARCHAR(50),
    actif boolean DEFAULT true NOT NULL
);

CREATE TABLE site (
    id SERIAL PRIMARY KEY,
    id_entite_legale integer NOT NULL REFERENCES entite_legale(id),
    code VARCHAR(30) NOT NULL UNIQUE,
    libelle VARCHAR(150) NOT NULL,
    adresse VARCHAR(255),
    actif boolean DEFAULT true NOT NULL
);

CREATE TABLE depot (
    id SERIAL PRIMARY KEY,
    id_site integer NOT NULL REFERENCES site(id),
    code VARCHAR(30) NOT NULL UNIQUE,
    libelle VARCHAR(150) NOT NULL,
    actif boolean DEFAULT true NOT NULL
);

CREATE TABLE emplacement (
    id SERIAL PRIMARY KEY,
    id_depot integer NOT NULL REFERENCES depot(id),
    code VARCHAR(30) NOT NULL,
    libelle VARCHAR(150) NOT NULL,
    type VARCHAR(20) NOT NULL,
    actif boolean DEFAULT true NOT NULL,
    CONSTRAINT ck_emplacement_type CHECK (type IN ('DISPONIBLE', 'QUARANTAINE', 'TRANSIT', 'REBUT')),
    CONSTRAINT uq_emplacement_depot_code UNIQUE (id_depot, code)
);

CREATE TABLE seuil_stock (
    id SERIAL PRIMARY KEY,
    id_article integer NOT NULL REFERENCES article(id) ON DELETE CASCADE,
    id_depot integer NOT NULL REFERENCES depot(id) ON DELETE CASCADE,
    mini numeric(18,4) DEFAULT 0 NOT NULL,
    alerte numeric(18,4) DEFAULT 0 NOT NULL,
    maxi numeric(18,4),
    CONSTRAINT ck_seuil_stock CHECK (
        mini >= 0 AND alerte >= 0 AND (maxi IS NULL OR maxi >= alerte)
    ),
    CONSTRAINT uq_seuil_article_depot UNIQUE (id_article, id_depot)
);

CREATE TABLE politique_appro (
    id SERIAL PRIMARY KEY,
    cle VARCHAR(80) NOT NULL UNIQUE,
    valeur VARCHAR(255),
    description VARCHAR(255),
    date_modification TIMESTAMP DEFAULT now() NOT NULL,
    id_user_modification integer REFERENCES "user"(id)
);

-- Alignement H3 sur sirh-donnees.sql : POST-002 = Directeur financier, POST-001 = Directeur général
INSERT INTO politique_appro (cle, valeur, description) VALUES
    ('poste_daf', '2', 'ID du poste Directeur financier (RG-DRT-A03, POST-002)'),
    ('poste_dg', '1', 'ID du poste Directeur général (RG-DRT-A03, RG-DA-03, POST-001)'),
    ('min_proformas', '3', 'Nombre minimum de pro-formas par consultation (RG-CON-01)'),
    ('note_qualite_defaut', '12', 'Note qualité initiale /20 d''un fournisseur sans historique (RG-CON-03)'),
    ('poids_equilibre', '40/30/15/15', 'Poids par défaut Prix/Délai/Paiement/Qualité en % (RG-CON-04)'),
    ('seuil_arbitrage_dg_ar', '500000', 'Montant HT (Ar) au-delà duquel l''arbitrage du DG est obligatoire ; jusqu''à ce seuil, le Responsable Appro peut arbitrer après avis Finance (RG-CON-10)'),
    ('categories_arbitrage_dg', 'IMMOBILISATION', 'Catégories d''articles (séparées par virgule) exigeant l''arbitrage du DG quel que soit le montant (RG-CON-10)'),
    ('seuil_avenant_delai_jours', '15', 'Prolongation de délai (jours) jugée critique (RG-BC-06)'),
    ('plafond_surplus_reception_pct', '10', 'Plafond de surplus autorisable en réception en % (RG-REC-05)'),
    ('tolerance_prix_pct', '2', 'Tolérance écart prix unitaire 3-Way Match en % (RG-FAC-04)'),
    ('tolerance_qte_facture_pct', '0', 'Tolérance écart quantité facturée/acceptée en % (RG-FAC-04)'),
    ('seuil_ecart_inventaire_dg_ar', '500000', 'Seuil d''écart d''inventaire (Ar) exigeant le DG (RG-INV-04)'),
    ('preavis_echeance_facture_jours', '7', 'Préavis d''alerte échéance facture en jours (RG-PAY-05)'),
    ('delai_separation_rib_paiement_jours', '30', 'Délai (jours) pendant lequel l''agent Finance ayant modifié un RIB ne peut pas payer ce fournisseur si un autre agent Finance existe (RG-DRT-A02)'),
    ('engagement_base', 'HT', 'Base de calcul de l''engagement budgétaire : HT ou TTC (RG-ENG-03)')
ON CONFLICT (cle) DO NOTHING;

-- =====================================================================
-- SECTION 2 : BLOC A1 — DEMANDES D'ACHAT (3 tables)
-- =====================================================================

CREATE TABLE demande_achat (
    id SERIAL PRIMARY KEY,
    reference VARCHAR(50) NOT NULL UNIQUE,
    nature VARCHAR(30) NOT NULL,
    id_unite_emettrice integer NOT NULL REFERENCES unite_orga(id),
    id_unite_imputation integer NOT NULL REFERENCES unite_orga(id),
    id_demandeur integer NOT NULL REFERENCES "user"(id),
    id_poste_valideur_n1 integer REFERENCES poste(id),
    id_depot_cible integer REFERENCES depot(id),
    date_souhaitee date NOT NULL,
    justification text NOT NULL,
    etat VARCHAR(30) DEFAULT 'BROUILLON' NOT NULL,
    motif_refus_annulation text,
    date_servie_stock TIMESTAMP,
    date_reception_interne TIMESTAMP,
    date_creation TIMESTAMP DEFAULT now() NOT NULL,
    version integer DEFAULT 0 NOT NULL,
    CONSTRAINT ck_da_nature CHECK (nature IN ('MATIERE_PREMIERE', 'HORS_MATIERE_PREMIERE')),
    CONSTRAINT ck_da_etat CHECK (etat IN (
        'BROUILLON', 'EN_VALIDATION_N1', 'A_TRAITER_ACHAT',
        'EN_COURS_ACHAT', 'SERVIE_STOCK', 'COMMANDEE', 'CLOTUREE', 'REFUSEE', 'ANNULEE'
    ))
);

CREATE TABLE demande_achat_ligne (
    id SERIAL PRIMARY KEY,
    id_da integer NOT NULL REFERENCES demande_achat(id) ON DELETE CASCADE,
    id_article integer NOT NULL REFERENCES article(id),
    id_unite integer NOT NULL REFERENCES unite_mesure(id),
    qte_demandee numeric(18,4) NOT NULL,
    qte_base_demandee numeric(18,4) NOT NULL,
    qte_servie_stock numeric(18,4) DEFAULT 0 NOT NULL,
    qte_a_acheter numeric(18,4) DEFAULT 0 NOT NULL,
    prix_indicatif numeric(18,2),
    etat VARCHAR(30) DEFAULT 'A_TRAITER' NOT NULL,
    commentaire VARCHAR(255),
    CONSTRAINT ck_dal_qtes CHECK (
        qte_demandee > 0 AND qte_base_demandee > 0 AND qte_servie_stock >= 0 AND qte_a_acheter >= 0
    ),
    CONSTRAINT ck_dal_etat CHECK (etat IN (
        'A_TRAITER', 'SERVIE_STOCK', 'A_ACHETER', 'EN_CONSULTATION', 'COMMANDEE', 'ANNULEE'
    ))
);

CREATE TABLE histo_demande_achat (
    id SERIAL PRIMARY KEY,
    id_da integer NOT NULL REFERENCES demande_achat(id) ON DELETE CASCADE,
    id_ligne integer REFERENCES demande_achat_ligne(id) ON DELETE CASCADE,
    etat_avant VARCHAR(30),
    etat_apres VARCHAR(30) NOT NULL,
    action VARCHAR(50) NOT NULL,
    id_user integer REFERENCES "user"(id),
    mention_delegation VARCHAR(200),
    commentaire text,
    date_action TIMESTAMP DEFAULT now() NOT NULL
);

-- =====================================================================
-- SECTION 3 : BLOC A2 — CONSULTATION, COMPARATEUR & ARBITRAGE (6 tables)
-- =====================================================================

CREATE TABLE consultation (
    id SERIAL PRIMARY KEY,
    reference VARCHAR(50) NOT NULL UNIQUE,
    objet VARCHAR(255) NOT NULL,
    id_unite_imputation integer NOT NULL REFERENCES unite_orga(id),
    exercice integer NOT NULL,
    nature_budget VARCHAR(30) DEFAULT 'APPROVISIONNEMENT' NOT NULL,
    id_acheteur integer NOT NULL REFERENCES "user"(id),
    mode VARCHAR(20) DEFAULT 'GLOBAL' NOT NULL,
    w_prix numeric(5,2) NOT NULL,
    w_delai numeric(5,2) NOT NULL,
    w_paiement numeric(5,2) NOT NULL,
    w_qualite numeric(5,2) NOT NULL,
    derogation boolean DEFAULT false NOT NULL,
    motif_derogation VARCHAR(30),
    justification_derogation text,
    id_document_derogation integer REFERENCES document(id),
    motif_transmission_finance text,
    exiger_arbitrage_dg boolean DEFAULT false NOT NULL,
    etat VARCHAR(30) DEFAULT 'OUVERTE' NOT NULL,
    date_creation TIMESTAMP DEFAULT now() NOT NULL,
    version integer DEFAULT 0 NOT NULL,
    CONSTRAINT ck_con_nature_budget CHECK (nature_budget IN ('APPROVISIONNEMENT', 'INVESTISSEMENT')),
    CONSTRAINT ck_con_mode CHECK (mode IN ('GLOBAL', 'ALLOTISSEMENT')),
    CONSTRAINT ck_con_poids_bornes CHECK (
        w_prix BETWEEN 0 AND 100
        AND w_delai BETWEEN 0 AND 100
        AND w_paiement BETWEEN 0 AND 100
        AND w_qualite BETWEEN 0 AND 100
    ),
    CONSTRAINT ck_con_poids CHECK (w_prix + w_delai + w_paiement + w_qualite = 100.00),
    CONSTRAINT ck_con_derog CHECK (
        motif_derogation IS NULL OR motif_derogation IN ('FOURNISSEUR_UNIQUE', 'URGENCE', 'PETIT_MONTANT')
    ),
    CONSTRAINT ck_con_derog_coherent CHECK (
        (NOT derogation AND motif_derogation IS NULL)
        OR (derogation AND motif_derogation IS NOT NULL AND justification_derogation IS NOT NULL)
    ),
    CONSTRAINT ck_con_etat CHECK (etat IN (
        'OUVERTE', 'COMPAREE', 'EN_ATTENTE_FINANCE', 'EN_ATTENTE_DG', 'ARBITREE', 'CLOTUREE', 'REJETEE'
    ))
);

CREATE TABLE consultation_ligne (
    id SERIAL PRIMARY KEY,
    id_consultation integer NOT NULL REFERENCES consultation(id) ON DELETE CASCADE,
    id_da_ligne integer NOT NULL REFERENCES demande_achat_ligne(id),
    id_article integer NOT NULL REFERENCES article(id),
    id_unite integer NOT NULL REFERENCES unite_mesure(id),
    quantite numeric(18,4) NOT NULL,
    CONSTRAINT ck_con_ligne_qte CHECK (quantite > 0),
    CONSTRAINT uq_consultation_da_ligne UNIQUE (id_consultation, id_da_ligne)
);

CREATE TABLE proforma (
    id SERIAL PRIMARY KEY,
    id_consultation integer NOT NULL REFERENCES consultation(id) ON DELETE CASCADE,
    id_tiers integer NOT NULL REFERENCES tiers(id),
    ref_devis VARCHAR(80),
    date_devis date NOT NULL,
    date_validite date,
    delai_livraison integer NOT NULL,
    delai_paiement integer NOT NULL,
    frais_annexes numeric(18,2) DEFAULT 0 NOT NULL,
    note_qualite numeric(4,2) NOT NULL,
    motif_note_qualite text,
    montant_total_ht numeric(18,2) DEFAULT 0 NOT NULL,
    montant_total_ttc numeric(18,2) DEFAULT 0 NOT NULL,
    score_global numeric(6,2),
    avantages_inconvenients text,
    id_document integer REFERENCES document(id),
    CONSTRAINT ck_prof_delai CHECK (delai_livraison >= 0 AND delai_paiement >= 0),
    CONSTRAINT ck_prof_frais CHECK (frais_annexes >= 0),
    CONSTRAINT ck_prof_note CHECK (note_qualite >= 0 AND note_qualite <= 20),
    CONSTRAINT uq_proforma_con_tiers UNIQUE (id_consultation, id_tiers)
);

CREATE TABLE proforma_ligne (
    id SERIAL PRIMARY KEY,
    id_proforma integer NOT NULL REFERENCES proforma(id) ON DELETE CASCADE,
    id_consultation_ligne integer NOT NULL REFERENCES consultation_ligne(id) ON DELETE CASCADE,
    prix_unitaire_ht numeric(18,2) NOT NULL,
    taux_tva numeric(5,2) DEFAULT 20.00 NOT NULL,
    montant_ht numeric(18,2) NOT NULL,
    score_ligne numeric(6,2),
    retenue boolean DEFAULT false NOT NULL,
    CONSTRAINT ck_profl_prix CHECK (prix_unitaire_ht >= 0 AND montant_ht >= 0),
    CONSTRAINT uq_proforma_ligne UNIQUE (id_proforma, id_consultation_ligne)
);

CREATE TABLE avis_finance (
    id SERIAL PRIMARY KEY,
    id_consultation integer NOT NULL REFERENCES consultation(id) ON DELETE CASCADE,
    avis VARCHAR(30) NOT NULL,
    motif text NOT NULL,
    budget numeric(18,2),
    engage numeric(18,2) DEFAULT 0 NOT NULL,
    disponible_avant numeric(18,2),
    montant_achat_ht numeric(18,2) NOT NULL,
    disponible_apres numeric(18,2),
    id_user integer NOT NULL REFERENCES "user"(id),
    mention_delegation VARCHAR(200),
    date_avis TIMESTAMP DEFAULT now() NOT NULL,
    CONSTRAINT ck_avis_fin CHECK (avis IN ('FAVORABLE', 'FAVORABLE_SOUS_RESERVE', 'DEFAVORABLE'))
);

CREATE TABLE decision_arbitrage (
    id SERIAL PRIMARY KEY,
    id_consultation integer NOT NULL REFERENCES consultation(id) ON DELETE CASCADE,
    id_proforma integer REFERENCES proforma(id),
    choix VARCHAR(20) NOT NULL,
    derogation_approuvee boolean,
    motif text NOT NULL,
    montant_ht numeric(18,2),
    scores_snapshot text,
    id_user integer NOT NULL REFERENCES "user"(id),
    mention_delegation VARCHAR(200),
    date_decision TIMESTAMP DEFAULT now() NOT NULL,
    CONSTRAINT ck_arb_choix CHECK (choix IN ('RECOMMANDE', 'AUTRE', 'RENVOI', 'REJET'))
);

-- =====================================================================
-- SECTION 4 : BLOC A3 — COMMANDES, AVENANTS, RÉCEPTIONS & RETOURS (8 tables)
-- =====================================================================

CREATE TABLE bon_commande (
    id SERIAL PRIMARY KEY,
    reference VARCHAR(50) NOT NULL UNIQUE,
    id_tiers integer NOT NULL REFERENCES tiers(id),
    id_decision integer NOT NULL REFERENCES decision_arbitrage(id),
    id_consultation integer REFERENCES consultation(id),
    id_depot integer NOT NULL REFERENCES depot(id),
    id_unite_imputation integer NOT NULL REFERENCES unite_orga(id),
    exercice integer NOT NULL,
    nature_budget VARCHAR(30) DEFAULT 'APPROVISIONNEMENT' NOT NULL,
    date_commande date DEFAULT CURRENT_DATE NOT NULL,
    date_livraison_prevue date,
    conditions_paiement integer DEFAULT 30 NOT NULL,
    frais_annexes_ht numeric(18,2) DEFAULT 0 NOT NULL,
    montant_ht numeric(18,2) NOT NULL,
    montant_tva numeric(18,2) NOT NULL,
    montant_ttc numeric(18,2) NOT NULL,
    montant_engage_ht numeric(18,2) DEFAULT 0 NOT NULL,
    version_contrat integer DEFAULT 1 NOT NULL,
    id_document_pdf integer REFERENCES document(id),
    id_acheteur integer NOT NULL REFERENCES "user"(id),
    id_valideur integer REFERENCES "user"(id),
    etat VARCHAR(30) DEFAULT 'BROUILLON' NOT NULL,
    motif_cloture_annulation text,
    date_creation TIMESTAMP DEFAULT now() NOT NULL,
    version integer DEFAULT 0 NOT NULL,
    CONSTRAINT ck_bc_nature_budget CHECK (nature_budget IN ('APPROVISIONNEMENT', 'INVESTISSEMENT')),
    CONSTRAINT ck_bc_montants CHECK (
        montant_ht >= 0 AND montant_tva >= 0 AND montant_ttc >= 0 AND montant_engage_ht >= 0
    ),
    CONSTRAINT ck_bc_engage_etat CHECK (
        etat NOT IN ('BROUILLON', 'ANNULE') OR montant_engage_ht = 0
    ),
    CONSTRAINT ck_bc_etat CHECK (etat IN (
        'BROUILLON', 'VALIDE', 'ENVOYE', 'PARTIELLEMENT_RECU', 'RECU', 'CLOTURE', 'ANNULE'
    ))
);

CREATE TABLE bon_commande_ligne (
    id SERIAL PRIMARY KEY,
    id_bc integer NOT NULL REFERENCES bon_commande(id) ON DELETE CASCADE,
    id_da_ligne integer REFERENCES demande_achat_ligne(id),
    id_proforma_ligne integer REFERENCES proforma_ligne(id),
    id_article integer NOT NULL REFERENCES article(id),
    id_unite integer NOT NULL REFERENCES unite_mesure(id),
    qte_commandee numeric(18,4) NOT NULL,
    prix_unitaire_ht numeric(18,2) NOT NULL,
    taux_tva numeric(5,2) NOT NULL,
    montant_ht numeric(18,2) NOT NULL,
    qte_acceptee_cumulee numeric(18,4) DEFAULT 0 NOT NULL,
    qte_facturee_cumulee numeric(18,4) DEFAULT 0 NOT NULL,
    version integer DEFAULT 0 NOT NULL,
    CONSTRAINT ck_bcl_qtes CHECK (
        qte_commandee > 0 AND qte_acceptee_cumulee >= 0 AND qte_facturee_cumulee >= 0
    ),
    CONSTRAINT ck_bcl_prix CHECK (prix_unitaire_ht >= 0 AND montant_ht >= 0)
);

CREATE TABLE avenant_bc (
    id SERIAL PRIMARY KEY,
    id_bc integer NOT NULL REFERENCES bon_commande(id) ON DELETE CASCADE,
    numero_version integer NOT NULL,
    critique boolean DEFAULT false NOT NULL,
    motif text NOT NULL,
    snapshot_avant text NOT NULL,
    snapshot_apres text NOT NULL,
    etat VARCHAR(30) DEFAULT 'BROUILLON' NOT NULL,
    id_user_createur integer NOT NULL REFERENCES "user"(id),
    id_user_finance integer REFERENCES "user"(id),
    id_user_dg integer REFERENCES "user"(id),
    date_creation TIMESTAMP DEFAULT now() NOT NULL,
    date_validation TIMESTAMP,
    CONSTRAINT ck_avenant_etat CHECK (etat IN (
        'BROUILLON', 'EN_ATTENTE_FINANCE', 'EN_ATTENTE_DG', 'APPLIQUE', 'REFUSE'
    )),
    CONSTRAINT uq_avenant_bc_version UNIQUE (id_bc, numero_version)
);

CREATE TABLE reception (
    id SERIAL PRIMARY KEY,
    reference VARCHAR(50) NOT NULL UNIQUE,
    id_bc integer NOT NULL REFERENCES bon_commande(id),
    id_depot integer NOT NULL REFERENCES depot(id),
    num_bl VARCHAR(80) NOT NULL,
    date_reception date DEFAULT CURRENT_DATE NOT NULL,
    id_document_bl integer REFERENCES document(id),
    autoriser_surplus boolean DEFAULT false NOT NULL,
    motif_surplus text,
    stock_impacte boolean DEFAULT false NOT NULL,
    etat VARCHAR(30) DEFAULT 'BROUILLON' NOT NULL,
    id_magasinier integer NOT NULL REFERENCES "user"(id),
    id_controleur_qualite integer REFERENCES "user"(id),
    date_validation TIMESTAMP,
    version integer DEFAULT 0 NOT NULL,
    CONSTRAINT ck_rec_etat CHECK (etat IN ('BROUILLON', 'CONTROLE_QUALITE', 'VALIDEE', 'ANNULEE')),
    CONSTRAINT ck_rec_stock_etat CHECK (NOT stock_impacte OR etat = 'VALIDEE'),
    CONSTRAINT ck_rec_surplus_motif CHECK (NOT autoriser_surplus OR motif_surplus IS NOT NULL)
);

CREATE TABLE reception_ligne (
    id SERIAL PRIMARY KEY,
    id_reception integer NOT NULL REFERENCES reception(id) ON DELETE CASCADE,
    id_bc_ligne integer NOT NULL REFERENCES bon_commande_ligne(id),
    id_article integer NOT NULL REFERENCES article(id),
    id_unite integer NOT NULL REFERENCES unite_mesure(id),
    qte_bl numeric(18,4) NOT NULL,
    qte_recue numeric(18,4) NOT NULL,
    qte_acceptee numeric(18,4) NOT NULL,
    qte_refusee numeric(18,4) NOT NULL,
    qte_requalifiee numeric(18,4) DEFAULT 0 NOT NULL,
    qte_reintegree numeric(18,4) DEFAULT 0 NOT NULL, -- défauts signalés par le demandeur, réintégrés en quarantaine
    numero_lot VARCHAR(80),
    date_expiration date,
    numeros_serie text,
    motif_refus VARCHAR(255),
    CONSTRAINT ck_recl_qtes CHECK (
        qte_bl >= 0 AND qte_recue >= 0 AND qte_acceptee >= 0 AND qte_refusee >= 0
        AND qte_requalifiee >= 0 AND qte_requalifiee <= qte_refusee
        AND qte_recue = qte_acceptee + qte_refusee
    ),
    CONSTRAINT ck_recl_qte_reintegree CHECK (qte_reintegree >= 0)
);

CREATE TABLE reclamation_fournisseur (
    id SERIAL PRIMARY KEY,
    reference VARCHAR(50) NOT NULL UNIQUE,
    id_tiers integer NOT NULL REFERENCES tiers(id),
    id_reception integer NOT NULL REFERENCES reception(id),
    id_reception_ligne integer REFERENCES reception_ligne(id),
    type VARCHAR(30) NOT NULL,
    description text NOT NULL,
    id_document_preuve integer REFERENCES document(id),
    statut VARCHAR(20) DEFAULT 'OUVERTE' NOT NULL,
    id_user integer NOT NULL REFERENCES "user"(id),
    date_creation TIMESTAMP DEFAULT now() NOT NULL,
    CONSTRAINT ck_recl_type CHECK (type IN ('DEFAUT', 'MAUVAISE_QUALITE', 'MANQUANT', 'AUTRE')),
    CONSTRAINT ck_recl_statut CHECK (statut IN ('OUVERTE', 'EN_COURS', 'CLOTUREE'))
);

CREATE TABLE bon_retour (
    id SERIAL PRIMARY KEY,
    reference VARCHAR(50) NOT NULL UNIQUE,
    id_reception integer NOT NULL REFERENCES reception(id),
    id_reclamation integer REFERENCES reclamation_fournisseur(id),
    id_tiers integer NOT NULL REFERENCES tiers(id),
    date_retour date DEFAULT CURRENT_DATE NOT NULL,
    suite VARCHAR(20) NOT NULL,
    id_reception_remplacement integer REFERENCES reception(id),
    etat VARCHAR(20) DEFAULT 'BROUILLON' NOT NULL,
    stock_impacte boolean DEFAULT false NOT NULL,
    motif text NOT NULL,
    id_user integer NOT NULL REFERENCES "user"(id),
    version integer DEFAULT 0 NOT NULL,
    CONSTRAINT ck_ret_suite CHECK (suite IN ('AVOIR', 'REMPLACEMENT')),
    CONSTRAINT ck_ret_etat CHECK (etat IN ('BROUILLON', 'VALIDE', 'AVOIR_RECU', 'REMPLACE'))
);

CREATE TABLE bon_retour_ligne (
    id SERIAL PRIMARY KEY,
    id_bon_retour integer NOT NULL REFERENCES bon_retour(id) ON DELETE CASCADE,
    id_reception_ligne integer NOT NULL REFERENCES reception_ligne(id),
    id_article integer NOT NULL REFERENCES article(id),
    quantite numeric(18,4) NOT NULL,
    numero_lot VARCHAR(80),
    CONSTRAINT ck_retl_qte CHECK (quantite > 0)
);

-- =====================================================================
-- SECTION 5 : BLOC A4 — FACTURES, LITIGES, AVOIRS & PAIEMENTS (8 tables)
-- =====================================================================

CREATE TABLE facture_fournisseur (
    id SERIAL PRIMARY KEY,
    reference VARCHAR(50) NOT NULL UNIQUE,
    id_tiers integer NOT NULL REFERENCES tiers(id),
    id_bc integer NOT NULL REFERENCES bon_commande(id),
    numero_fournisseur VARCHAR(80) NOT NULL,
    date_facture date NOT NULL,
    date_echeance date NOT NULL,
    total_ht numeric(18,2) NOT NULL,
    total_tva numeric(18,2) NOT NULL,
    total_ttc numeric(18,2) NOT NULL,
    etat VARCHAR(30) DEFAULT 'SAISIE' NOT NULL,
    id_document integer REFERENCES document(id),
    id_user_saisie integer NOT NULL REFERENCES "user"(id),
    date_creation TIMESTAMP DEFAULT now() NOT NULL,
    version integer DEFAULT 0 NOT NULL,
    CONSTRAINT ck_fac_montants CHECK (total_ht >= 0 AND total_tva >= 0 AND total_ttc >= 0),
    CONSTRAINT ck_fac_etat CHECK (etat IN (
        'SAISIE', 'BLOQUEE_LITIGE', 'VALIDEE_A_PAYER', 'PARTIELLEMENT_PAYEE', 'SOLDEE', 'ANNULEE'
    ))
);

CREATE UNIQUE INDEX ux_facture_tiers_numero
    ON facture_fournisseur (id_tiers, numero_fournisseur)
    WHERE etat <> 'ANNULEE';

CREATE TABLE facture_fournisseur_ligne (
    id SERIAL PRIMARY KEY,
    id_facture integer NOT NULL REFERENCES facture_fournisseur(id) ON DELETE CASCADE,
    type_ligne VARCHAR(20) DEFAULT 'ARTICLE' NOT NULL,
    id_bc_ligne integer REFERENCES bon_commande_ligne(id),
    id_article integer REFERENCES article(id),
    libelle VARCHAR(200),
    qte numeric(18,4) NOT NULL,
    prix_unitaire_ht numeric(18,2) NOT NULL,
    taux_tva numeric(5,2) NOT NULL,
    montant_ht numeric(18,2) NOT NULL,
    montant_tva numeric(18,2) NOT NULL,
    montant_ttc numeric(18,2) NOT NULL,
    CONSTRAINT ck_facl_type_ligne CHECK (type_ligne IN ('ARTICLE', 'FRAIS')),
    CONSTRAINT ck_facl_type_coherent CHECK (
        (type_ligne = 'ARTICLE' AND id_article IS NOT NULL AND id_bc_ligne IS NOT NULL)
        OR (type_ligne = 'FRAIS' AND id_article IS NULL AND id_bc_ligne IS NULL)
    ),
    CONSTRAINT ck_facl_qte CHECK (qte > 0),
    CONSTRAINT ck_facl_montants CHECK (prix_unitaire_ht >= 0 AND montant_ht >= 0 AND montant_ttc >= 0)
);

CREATE TABLE litige_facture (
    id SERIAL PRIMARY KEY,
    id_facture integer NOT NULL REFERENCES facture_fournisseur(id) ON DELETE CASCADE,
    id_ligne integer REFERENCES facture_fournisseur_ligne(id) ON DELETE CASCADE,
    type_ecart VARCHAR(30) NOT NULL,
    ecart_qte numeric(18,4),
    ecart_prix numeric(8,4),
    resolution VARCHAR(30) DEFAULT 'OUVERT' NOT NULL,
    motif text,
    motif_resolution text,
    id_document_justificatif integer REFERENCES document(id),
    id_user integer REFERENCES "user"(id),
    date_ouverture TIMESTAMP DEFAULT now() NOT NULL,
    date_resolution TIMESTAMP,
    CONSTRAINT ck_lit_type CHECK (type_ecart IN ('ECART_PRIX', 'ECART_QUANTITE', 'ECART_PRIX_ET_QTE', 'AUTRE')),
    CONSTRAINT ck_lit_res CHECK (resolution IN ('OUVERT', 'RESOLU_AVOIR', 'DEBLOQUE_EXCEPTION', 'ANNULE'))
);

CREATE TABLE avoir_fournisseur (
    id SERIAL PRIMARY KEY,
    reference VARCHAR(50) NOT NULL UNIQUE,
    numero_avoir_fournisseur VARCHAR(80),
    id_tiers integer NOT NULL REFERENCES tiers(id),
    type_avoir VARCHAR(20) NOT NULL,
    id_bon_retour integer REFERENCES bon_retour(id),
    date_avoir date DEFAULT CURRENT_DATE NOT NULL,
    montant_ht numeric(18,2) NOT NULL,
    montant_tva numeric(18,2) NOT NULL,
    montant_ttc numeric(18,2) NOT NULL,
    etat VARCHAR(30) DEFAULT 'NON_IMPUTE' NOT NULL,
    id_document integer REFERENCES document(id),
    id_user integer NOT NULL REFERENCES "user"(id),
    version integer DEFAULT 0 NOT NULL,
    CONSTRAINT ck_avoir_type CHECK (type_avoir IN ('QUANTITE', 'FINANCIER')),
    CONSTRAINT ck_avoir_retour_qte CHECK (id_bon_retour IS NULL OR type_avoir = 'QUANTITE'),
    CONSTRAINT ck_avoir_montants CHECK (montant_ht >= 0 AND montant_tva >= 0 AND montant_ttc >= 0),
    CONSTRAINT ck_avoir_etat CHECK (etat IN ('NON_IMPUTE', 'PARTIELLEMENT_IMPUTE', 'IMPUTE', 'ANNULE')),
    CONSTRAINT ck_avoir_qte_etat CHECK (type_avoir <> 'QUANTITE' OR etat <> 'PARTIELLEMENT_IMPUTE')
);

CREATE TABLE avoir_fournisseur_ligne (
    id SERIAL PRIMARY KEY,
    id_avoir integer NOT NULL REFERENCES avoir_fournisseur(id) ON DELETE CASCADE,
    id_bc_ligne integer REFERENCES bon_commande_ligne(id),
    qte numeric(18,4),
    prix_unitaire_ht numeric(18,2) NOT NULL,
    taux_tva numeric(5,2) NOT NULL,
    montant_ht numeric(18,2) NOT NULL,
    CONSTRAINT ck_avl_qte CHECK (qte IS NULL OR qte > 0),
    CONSTRAINT ck_avl_montants CHECK (prix_unitaire_ht >= 0 AND montant_ht >= 0)
);

CREATE TABLE avoir_affectation (
    id SERIAL PRIMARY KEY,
    id_avoir integer NOT NULL REFERENCES avoir_fournisseur(id) ON DELETE CASCADE,
    id_facture integer NOT NULL REFERENCES facture_fournisseur(id),
    montant numeric(18,2) NOT NULL,
    date_imputation TIMESTAMP DEFAULT now() NOT NULL,
    id_user integer NOT NULL REFERENCES "user"(id),
    CONSTRAINT ck_ava_montant CHECK (montant > 0),
    CONSTRAINT uq_avoir_facture UNIQUE (id_avoir, id_facture)
);

CREATE TABLE paiement_fournisseur (
    id SERIAL PRIMARY KEY,
    reference VARCHAR(50) NOT NULL UNIQUE,
    id_tiers integer NOT NULL REFERENCES tiers(id),
    mode VARCHAR(30) NOT NULL,
    ref_bancaire VARCHAR(100),
    date date NOT NULL,
    montant numeric(18,2) NOT NULL,
    commentaire text,
    id_user integer NOT NULL REFERENCES "user"(id),
    date_creation TIMESTAMP DEFAULT now() NOT NULL,
    CONSTRAINT ck_pay_mode CHECK (mode IN ('VIREMENT', 'CHEQUE', 'ESPECES', 'MOBILE_MONEY')),
    CONSTRAINT ck_pay_montant CHECK (montant > 0)
);

CREATE TABLE paiement_affectation (
    id SERIAL PRIMARY KEY,
    id_paiement integer NOT NULL REFERENCES paiement_fournisseur(id) ON DELETE CASCADE,
    id_facture integer NOT NULL REFERENCES facture_fournisseur(id),
    montant numeric(18,2) NOT NULL,
    CONSTRAINT ck_paya_montant CHECK (montant > 0),
    CONSTRAINT uq_paiement_facture UNIQUE (id_paiement, id_facture)
);

-- =====================================================================
-- SECTION 6 : BLOC A5 — STOCKS, INVENTAIRES & IMMOBILISATIONS (9 tables)
-- =====================================================================

CREATE TABLE lot_serie (
    id SERIAL PRIMARY KEY,
    id_article integer NOT NULL REFERENCES article(id),
    type VARCHAR(10) NOT NULL,
    numero VARCHAR(100) NOT NULL,
    date_fabrication date,
    date_expiration date,
    actif boolean DEFAULT true NOT NULL,
    CONSTRAINT ck_lot_type CHECK (type IN ('LOT', 'SERIE')),
    CONSTRAINT uq_article_lot_numero UNIQUE (id_article, numero)
);

CREATE TABLE stock_solde (
    id SERIAL PRIMARY KEY,
    id_article integer NOT NULL REFERENCES article(id),
    id_emplacement integer NOT NULL REFERENCES emplacement(id),
    id_lot integer REFERENCES lot_serie(id),
    quantite numeric(18,4) DEFAULT 0 NOT NULL,
    qte_reservee numeric(18,4) DEFAULT 0 NOT NULL,
    date_maj TIMESTAMP DEFAULT now() NOT NULL,
    version integer DEFAULT 0 NOT NULL,
    CONSTRAINT ck_solde_qtes CHECK (quantite >= 0 AND qte_reservee >= 0)
);

CREATE UNIQUE INDEX ux_stock_solde_sans_lot
    ON stock_solde (id_article, id_emplacement)
    WHERE id_lot IS NULL;

CREATE UNIQUE INDEX ux_stock_solde_avec_lot
    ON stock_solde (id_article, id_emplacement, id_lot)
    WHERE id_lot IS NOT NULL;

CREATE TABLE valorisation_article_depot (
    id SERIAL PRIMARY KEY,
    id_article integer NOT NULL REFERENCES article(id),
    id_depot integer NOT NULL REFERENCES depot(id),
    qte_valorisee numeric(18,4) DEFAULT 0 NOT NULL,
    cump numeric(18,4) DEFAULT 0 NOT NULL,
    date_maj TIMESTAMP DEFAULT now() NOT NULL,
    version integer DEFAULT 0 NOT NULL,
    CONSTRAINT ck_val_qte_cump CHECK (qte_valorisee >= 0 AND cump >= 0),
    CONSTRAINT uq_val_article_depot UNIQUE (id_article, id_depot)
);

-- H2 : mouvement_stock créé avant couche_stock_fifo pour porter la FK id_mouvement_entree
CREATE TABLE mouvement_stock (
    id SERIAL PRIMARY KEY,
    reference VARCHAR(50) NOT NULL UNIQUE,
    type VARCHAR(30) NOT NULL,
    id_article integer NOT NULL REFERENCES article(id),
    source integer REFERENCES emplacement(id),
    destination integer REFERENCES emplacement(id),
    quantite numeric(18,4) NOT NULL,
    cout_unitaire numeric(18,4) DEFAULT 0 NOT NULL,
    valeur numeric(18,2) DEFAULT 0 NOT NULL,
    id_lot integer REFERENCES lot_serie(id),
    type_origine VARCHAR(40) NOT NULL,
    id_origine integer NOT NULL,
    motif text,
    id_user integer NOT NULL REFERENCES "user"(id),
    date_mouvement TIMESTAMP DEFAULT now() NOT NULL,
    CONSTRAINT ck_mvt_type CHECK (type IN (
        'ENTREE_INITIALE', 'RECEPTION', 'SORTIE_INTERNE', 'TRANSFERT',
        'RETOUR_FOURNISSEUR', 'REBUT', 'AJUSTEMENT_INVENTAIRE', 'RETOUR_INTERNE'
    )),
    CONSTRAINT ck_mvt_qte CHECK (quantite > 0),
    CONSTRAINT ck_mvt_sens CHECK (
        (type IN ('RECEPTION', 'ENTREE_INITIALE', 'RETOUR_INTERNE') AND source IS NULL AND destination IS NOT NULL)
        OR (type IN ('SORTIE_INTERNE', 'RETOUR_FOURNISSEUR', 'REBUT') AND source IS NOT NULL AND destination IS NULL)
        OR (type = 'TRANSFERT' AND source IS NOT NULL AND destination IS NOT NULL AND source <> destination)
        OR (type = 'AJUSTEMENT_INVENTAIRE' AND (source IS NOT NULL) <> (destination IS NOT NULL))
    ),
    CONSTRAINT ck_mvt_origine CHECK (type_origine IN (
        'STOCK_INITIAL', 'DEMANDE_ACHAT', 'RECEPTION', 'BON_RETOUR',
        'TRANSFERT', 'REQUALIFICATION', 'REBUT', 'INVENTAIRE', 'SIGNALEMENT_DEFAUT'
    ))
);

-- Défaut découvert par le demandeur après avoir été servi : signalement, puis réintégration en quarantaine
CREATE TABLE signalement_defaut (
    id SERIAL PRIMARY KEY,
    reference VARCHAR(50) NOT NULL UNIQUE,
    id_da_ligne integer NOT NULL REFERENCES demande_achat_ligne(id),
    quantite numeric(18,4) NOT NULL,              -- unité de base de l'article
    description text NOT NULL,
    id_document_preuve integer REFERENCES document(id),
    statut VARCHAR(20) DEFAULT 'SIGNALE' NOT NULL,
    id_user integer NOT NULL REFERENCES "user"(id),
    date_signalement TIMESTAMP DEFAULT now() NOT NULL,
    id_user_traitement integer REFERENCES "user"(id),
    date_traitement TIMESTAMP,
    commentaire_traitement text,
    id_reception_ligne integer REFERENCES reception_ligne(id),
    id_mouvement integer REFERENCES mouvement_stock(id),
    CONSTRAINT ck_sd_qte CHECK (quantite > 0),
    CONSTRAINT ck_sd_statut CHECK (statut IN ('SIGNALE', 'REINTEGRE', 'CLASSE')),
    CONSTRAINT ck_sd_traitement CHECK (statut = 'SIGNALE' OR (id_user_traitement IS NOT NULL AND date_traitement IS NOT NULL))
);
CREATE INDEX idx_sd_ligne ON signalement_defaut (id_da_ligne);
CREATE INDEX idx_sd_statut ON signalement_defaut (statut);


CREATE TABLE couche_stock_fifo (
    id SERIAL PRIMARY KEY,
    id_article integer NOT NULL REFERENCES article(id),
    id_depot integer NOT NULL REFERENCES depot(id),
    id_emplacement integer NOT NULL REFERENCES emplacement(id),
    id_lot integer REFERENCES lot_serie(id),
    date_entree TIMESTAMP DEFAULT now() NOT NULL,
    qte_initiale numeric(18,4) NOT NULL,
    qte_restante numeric(18,4) NOT NULL,
    cout_unitaire numeric(18,4) NOT NULL,
    id_mouvement_entree integer REFERENCES mouvement_stock(id),
    version integer DEFAULT 0 NOT NULL,
    CONSTRAINT ck_fifo_qtes CHECK (qte_initiale > 0 AND qte_restante >= 0 AND qte_restante <= qte_initiale),
    CONSTRAINT ck_fifo_cout CHECK (cout_unitaire >= 0)
);

CREATE TABLE inventaire (
    id SERIAL PRIMARY KEY,
    reference VARCHAR(50) NOT NULL UNIQUE,
    id_depot integer NOT NULL REFERENCES depot(id),
    perimetre text,
    date_inventaire date DEFAULT CURRENT_DATE NOT NULL,
    comptage_aveugle boolean DEFAULT false NOT NULL,
    etat VARCHAR(20) DEFAULT 'OUVERT' NOT NULL,
    ecart_valeur_absolu numeric(18,2) DEFAULT 0 NOT NULL,
    validation_dg_requise boolean DEFAULT false NOT NULL,
    stock_impacte boolean DEFAULT false NOT NULL,
    id_user_createur integer NOT NULL REFERENCES "user"(id),
    id_user_valideur integer REFERENCES "user"(id),
    commentaire text,
    date_cloture TIMESTAMP,
    version integer DEFAULT 0 NOT NULL,
    CONSTRAINT ck_inv_etat CHECK (etat IN (
        'OUVERT', 'EN_COMPTAGE', 'RAPPROCHE', 'EN_VALIDATION', 'CLOTURE', 'ANNULE'
    ))
);

CREATE TABLE inventaire_ligne (
    id SERIAL PRIMARY KEY,
    id_inventaire integer NOT NULL REFERENCES inventaire(id) ON DELETE CASCADE,
    id_article integer NOT NULL REFERENCES article(id),
    id_emplacement integer NOT NULL REFERENCES emplacement(id),
    id_lot integer REFERENCES lot_serie(id),
    qte_theorique numeric(18,4) NOT NULL,
    valeur_theorique numeric(18,2) NOT NULL,
    qte_comptee numeric(18,4),
    ecart_qte numeric(18,4),
    ecart_valeur numeric(18,2),
    mouvement_pendant_comptage boolean DEFAULT false NOT NULL,
    commentaire VARCHAR(255)
);

CREATE TABLE immobilisation (
    id SERIAL PRIMARY KEY,
    reference VARCHAR(50) NOT NULL UNIQUE,
    id_article integer NOT NULL REFERENCES article(id),
    id_reception_ligne integer REFERENCES reception_ligne(id),
    numero_serie VARCHAR(100),
    libelle VARCHAR(200) NOT NULL,
    valeur numeric(18,2) NOT NULL,
    date_acquisition date NOT NULL,
    duree_mois integer,
    date_mise_service date,
    valeur_residuelle numeric(18,2) DEFAULT 0 NOT NULL,
    amortissement_cumule numeric(18,2) DEFAULT 0 NOT NULL,
    date_fin_amortissement date,
    statut VARCHAR(20) DEFAULT 'EN_STOCK' NOT NULL,
    id_unite_orga integer REFERENCES unite_orga(id),
    id_site integer REFERENCES site(id),
    id_employe integer REFERENCES employe(id),
    commentaire text,
    date_creation TIMESTAMP DEFAULT now() NOT NULL,
    version integer DEFAULT 0 NOT NULL,
    CONSTRAINT ck_immo_valeur CHECK (valeur >= 0),
    CONSTRAINT ck_immo_duree CHECK (duree_mois IS NULL OR duree_mois > 0),
    CONSTRAINT ck_immo_residuelle CHECK (valeur_residuelle >= 0 AND valeur_residuelle <= valeur),
    CONSTRAINT ck_immo_statut CHECK (statut IN (
        'EN_STOCK', 'EN_SERVICE', 'EN_MAINTENANCE', 'AMORTI', 'REFORME', 'CEDE'
    ))
);

CREATE TABLE amortissement_ligne (
    id SERIAL PRIMARY KEY,
    id_immobilisation integer NOT NULL REFERENCES immobilisation(id) ON DELETE CASCADE,
    periode date NOT NULL,
    dotation numeric(18,2) NOT NULL,
    cumul numeric(18,2) NOT NULL,
    vnc numeric(18,2) NOT NULL,
    comptabilise boolean DEFAULT false NOT NULL,
    date_comptabilisation TIMESTAMP,
    CONSTRAINT uq_amort_immo_periode UNIQUE (id_immobilisation, periode),
    CONSTRAINT ck_amort_dotation CHECK (dotation >= 0)
);
CREATE INDEX idx_amort_periode ON amortissement_ligne (periode, comptabilise);

CREATE TABLE histo_immobilisation_affectation (
    id SERIAL PRIMARY KEY,
    id_immobilisation integer NOT NULL REFERENCES immobilisation(id) ON DELETE CASCADE,
    id_unite_orga integer REFERENCES unite_orga(id),
    id_site integer REFERENCES site(id),
    id_employe integer REFERENCES employe(id),
    date_debut date DEFAULT CURRENT_DATE NOT NULL,
    date_fin date,
    id_user integer NOT NULL REFERENCES "user"(id),
    commentaire text,
    CONSTRAINT ck_histo_immo_dates CHECK (date_fin IS NULL OR date_fin >= date_debut)
);

-- =====================================================================
-- SECTION 7 : INDEX DE PERFORMANCE
-- =====================================================================

CREATE INDEX idx_article_famille ON article (id_famille);
CREATE INDEX idx_tarif_lookup ON tarif_fournisseur (id_article, id_tiers, date_debut, date_fin);
CREATE INDEX idx_da_etat_imputation ON demande_achat (etat, id_unite_imputation);
CREATE INDEX idx_da_demandeur ON demande_achat (id_demandeur);
CREATE INDEX idx_dal_etat_article ON demande_achat_ligne (etat, id_article);
CREATE INDEX idx_con_etat_imputation ON consultation (etat, id_unite_imputation, exercice);
CREATE INDEX idx_bc_engagement ON bon_commande (id_unite_imputation, exercice, nature_budget, etat);
CREATE INDEX idx_bc_fournisseur ON bon_commande (id_tiers, etat);
CREATE INDEX idx_br_bc_etat ON reception (id_bc, etat);
CREATE INDEX idx_fac_etat_echeance ON facture_fournisseur (etat, date_echeance);
CREATE INDEX idx_avoir_tiers_etat ON avoir_fournisseur (id_tiers, etat);
CREATE INDEX idx_solde_article_empl ON stock_solde (id_article, id_emplacement);
CREATE INDEX idx_fifo_lookup ON couche_stock_fifo (id_article, id_depot, date_entree, id)
    WHERE qte_restante > 0;
CREATE INDEX idx_mvt_article_date ON mouvement_stock (id_article, date_mouvement DESC);
CREATE INDEX idx_mvt_origine ON mouvement_stock (type_origine, id_origine);
CREATE INDEX idx_histo_etat_entite ON histo_etat (type_entite, id_entite, date_action);
CREATE INDEX idx_inv_depot_etat ON inventaire (id_depot, etat);
CREATE INDEX idx_immo_statut_unite ON immobilisation (statut, id_unite_orga);

COMMIT;
