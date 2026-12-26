-- Maintenance only, before any fusion. See docs/fusion-deploiement.md.
BEGIN;
LOCK TABLE public.user_card IN ACCESS EXCLUSIVE MODE;
DO $$ BEGIN
  IF EXISTS (SELECT FROM public.user_card WHERE is_foil OR is_prismatic OR is_full_art) THEN
    RAISE EXCEPTION 'Des améliorations existent, restauration nécessaire';
  END IF;
END $$;
DROP FUNCTION public.fuse_card(uuid,bigint,bigint,bigint[],bigint[],text);
ALTER TABLE public.user_card DROP COLUMN is_foil, DROP COLUMN is_prismatic, DROP COLUMN is_full_art;
ALTER TABLE public.card_rarity DROP COLUMN fusion_cost;
ALTER TABLE public.player_card RENAME COLUMN can_be_full_art TO is_full_art;
GRANT UPDATE ON public.user_card TO anon;
COMMIT;
