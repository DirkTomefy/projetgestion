-- Séparation produits / services / immobilisations : un type d'article distinct de la catégorie d'usage.
--   PRODUIT        : bien acheté, stockable ou non ; catégorie = MATIERE_PREMIERE | MARCHANDISE_REVENTE | FOURNITURE | EQUIPEMENT
--   SERVICE        : prestation, jamais stockée, sans lot ni série ; catégorie figée à SERVICE
--   IMMOBILISATION : bien immobilisé ; catégorie figée à IMMOBILISATION
-- La catégorie SERVICE / IMMOBILISATION est conservée tant que la politique d'arbitrage DG
-- (categories_arbitrage_dg) et le circuit budgétaire s'appuient dessus.
ALTER TABLE article ADD COLUMN IF NOT EXISTS type_article VARCHAR(20);

UPDATE article SET type_article = CASE categorie
        WHEN 'SERVICE' THEN 'SERVICE'
        WHEN 'IMMOBILISATION' THEN 'IMMOBILISATION'
        ELSE 'PRODUIT' END;
UPDATE article SET tracabilite = 'AUCUN' WHERE type_article = 'SERVICE';
ALTER TABLE article ALTER COLUMN type_article DROP DEFAULT;
ALTER TABLE article ALTER COLUMN type_article SET NOT NULL;

ALTER TABLE article DROP CONSTRAINT IF EXISTS ck_article_type;
ALTER TABLE article ADD CONSTRAINT ck_article_type CHECK (type_article IN ('PRODUIT', 'SERVICE', 'IMMOBILISATION'));

ALTER TABLE article DROP CONSTRAINT IF EXISTS ck_article_type_categorie;
ALTER TABLE article ADD CONSTRAINT ck_article_type_categorie CHECK (
    (type_article = 'PRODUIT' AND categorie IN ('MATIERE_PREMIERE', 'MARCHANDISE_REVENTE', 'FOURNITURE', 'EQUIPEMENT'))
    OR (type_article = 'SERVICE' AND categorie = 'SERVICE' AND est_stockable = false AND tracabilite = 'AUCUN')
    OR (type_article = 'IMMOBILISATION' AND categorie = 'IMMOBILISATION')
);

CREATE INDEX IF NOT EXISTS idx_article_type ON article (type_article);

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

