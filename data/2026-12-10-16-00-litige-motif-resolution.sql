-- Litiges de facture : la justification du déblocage (exception ou avoir) est conservée à part,
-- sans écraser la description de l'écart calculée au rapprochement 3 pièces.
ALTER TABLE litige_facture ADD COLUMN IF NOT EXISTS motif_resolution text;
