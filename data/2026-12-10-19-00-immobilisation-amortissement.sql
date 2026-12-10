-- Immobilisations : entité à part entière avec durée de vie et amortissement linéaire.
-- Le circuit d'achat (DA, consultation, BC, réception) est inchangé : à la validation de la réception,
-- chaque unité acceptée d'un article IMMOBILISATION devient une fiche `immobilisation` (contrat C6).
BEGIN;

ALTER TABLE immobilisation ADD COLUMN IF NOT EXISTS valeur_residuelle numeric(18,2) NOT NULL DEFAULT 0;
ALTER TABLE immobilisation ADD COLUMN IF NOT EXISTS amortissement_cumule numeric(18,2) NOT NULL DEFAULT 0;
ALTER TABLE immobilisation ADD COLUMN IF NOT EXISTS date_fin_amortissement date;

ALTER TABLE immobilisation DROP CONSTRAINT IF EXISTS ck_immo_residuelle;
ALTER TABLE immobilisation ADD CONSTRAINT ck_immo_residuelle
    CHECK (valeur_residuelle >= 0 AND valeur_residuelle <= valeur);
ALTER TABLE immobilisation DROP CONSTRAINT IF EXISTS ck_immo_statut;
ALTER TABLE immobilisation ADD CONSTRAINT ck_immo_statut CHECK (statut IN (
    'EN_STOCK', 'EN_SERVICE', 'EN_MAINTENANCE', 'AMORTI', 'REFORME', 'CEDE'));

-- Durée de vie proposée par défaut dans les fiches d'un article IMMOBILISATION
ALTER TABLE article ADD COLUMN IF NOT EXISTS duree_vie_mois integer;
ALTER TABLE article DROP CONSTRAINT IF EXISTS ck_article_duree_vie;
ALTER TABLE article ADD CONSTRAINT ck_article_duree_vie CHECK (
    duree_vie_mois IS NULL OR (duree_vie_mois > 0 AND type_article = 'IMMOBILISATION'));

CREATE TABLE IF NOT EXISTS amortissement_ligne (
    id SERIAL PRIMARY KEY,
    id_immobilisation integer NOT NULL REFERENCES immobilisation(id) ON DELETE CASCADE,
    periode date NOT NULL,                       -- 1er jour du mois
    dotation numeric(18,2) NOT NULL,
    cumul numeric(18,2) NOT NULL,
    vnc numeric(18,2) NOT NULL,
    comptabilise boolean NOT NULL DEFAULT false,
    date_comptabilisation timestamp,
    CONSTRAINT uq_amort_immo_periode UNIQUE (id_immobilisation, periode),
    CONSTRAINT ck_amort_dotation CHECK (dotation >= 0)
);
CREATE INDEX IF NOT EXISTS idx_amort_periode ON amortissement_ligne (periode, comptabilise);

COMMIT;
