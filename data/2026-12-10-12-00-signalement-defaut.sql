-- =====================================================================
-- Défaut découvert par le demandeur après avoir été servi (évolution du 2026-12-10)
--   1. Le demandeur signale le défaut sur sa ligne de DA (signalement_defaut, statut SIGNALE).
--   2. Le service Appro le classe sans suite (CLASSE) ou réintègre l'article rapporté (REINTEGRE) :
--      mouvement RETOUR_INTERNE vers la QUARANTAINE, coût nul (RG-STK-05), besoin du demandeur rouvert.
--   3. Rattaché à une ligne de réception, l'article réintégré s'ajoute à sa quarantaine
--      (reception_ligne.qte_reintegree) : réclamation puis bon de retour comme pour un refus à réception.
-- Idempotent : rejouable sans erreur.
-- =====================================================================

ALTER TABLE reception_ligne ADD COLUMN IF NOT EXISTS qte_reintegree numeric(18,4) DEFAULT 0 NOT NULL;
ALTER TABLE reception_ligne DROP CONSTRAINT IF EXISTS ck_recl_qte_reintegree;
ALTER TABLE reception_ligne ADD CONSTRAINT ck_recl_qte_reintegree CHECK (qte_reintegree >= 0);

ALTER TABLE mouvement_stock DROP CONSTRAINT IF EXISTS ck_mvt_type;
ALTER TABLE mouvement_stock ADD CONSTRAINT ck_mvt_type CHECK (type IN (
    'ENTREE_INITIALE', 'RECEPTION', 'SORTIE_INTERNE', 'TRANSFERT',
    'RETOUR_FOURNISSEUR', 'REBUT', 'AJUSTEMENT_INVENTAIRE', 'RETOUR_INTERNE'
));
ALTER TABLE mouvement_stock DROP CONSTRAINT IF EXISTS ck_mvt_sens;
ALTER TABLE mouvement_stock ADD CONSTRAINT ck_mvt_sens CHECK (
    (type IN ('RECEPTION', 'ENTREE_INITIALE', 'RETOUR_INTERNE') AND source IS NULL AND destination IS NOT NULL)
    OR (type IN ('SORTIE_INTERNE', 'RETOUR_FOURNISSEUR', 'REBUT') AND source IS NOT NULL AND destination IS NULL)
    OR (type = 'TRANSFERT' AND source IS NOT NULL AND destination IS NOT NULL AND source <> destination)
    OR (type = 'AJUSTEMENT_INVENTAIRE' AND (source IS NOT NULL) <> (destination IS NOT NULL))
);
ALTER TABLE mouvement_stock DROP CONSTRAINT IF EXISTS ck_mvt_origine;
ALTER TABLE mouvement_stock ADD CONSTRAINT ck_mvt_origine CHECK (type_origine IN (
    'STOCK_INITIAL', 'DEMANDE_ACHAT', 'RECEPTION', 'BON_RETOUR',
    'TRANSFERT', 'REQUALIFICATION', 'REBUT', 'INVENTAIRE', 'SIGNALEMENT_DEFAUT'
));

CREATE TABLE IF NOT EXISTS signalement_defaut (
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
CREATE INDEX IF NOT EXISTS idx_sd_ligne ON signalement_defaut (id_da_ligne);
CREATE INDEX IF NOT EXISTS idx_sd_statut ON signalement_defaut (statut);
