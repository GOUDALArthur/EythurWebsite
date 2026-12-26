BEGIN;
ALTER TABLE public.player_card RENAME COLUMN is_full_art TO can_be_full_art;
ALTER TABLE public.card_rarity ADD COLUMN fusion_cost integer CHECK (fusion_cost > 0);
UPDATE public.card_rarity SET fusion_cost = CASE id
    WHEN 1 THEN 20 WHEN 2 THEN 10 WHEN 3 THEN 5 WHEN 4 THEN 2 WHEN 5 THEN 1 END;
ALTER TABLE public.card_rarity ALTER COLUMN fusion_cost SET NOT NULL;
ALTER TABLE public.user_card
    ADD COLUMN is_foil boolean NOT NULL DEFAULT false,
    ADD COLUMN is_prismatic boolean NOT NULL DEFAULT false,
    ADD COLUMN is_full_art boolean NOT NULL DEFAULT false;
REVOKE UPDATE ON public.user_card FROM anon, authenticated;
GRANT UPDATE(is_locked, is_favorite) ON public.user_card TO authenticated;

-- Called exclusively by the authenticated backend inside the lineup write transaction.
CREATE FUNCTION public.fuse_card(owner_id uuid, target_id bigint, model_id bigint,
    donors bigint[], favorites bigint[], effect text)
RETURNS boolean LANGUAGE plpgsql STRICT SECURITY INVOKER SET search_path = '' AS $$
DECLARE
    cost integer;
    compatible boolean;
    affected integer;
BEGIN
    PERFORM id FROM public.user_card WHERE user_id = owner_id AND
        (id = target_id OR id = ANY(donors)) ORDER BY id FOR UPDATE;
    -- Reject missing, foreign or repeated IDs before any subsequent READ COMMITTED snapshot.
    GET DIAGNOSTICS affected = ROW_COUNT;
    IF affected <> cardinality(donors) + 1 THEN RETURN false; END IF;
    PERFORM id FROM public.user_card WHERE id = target_id
        AND user_id = owner_id AND player_card_id = model_id AND is_locked IS FALSE;
    IF NOT FOUND THEN RETURN false; END IF;
    SELECT r.fusion_cost, p.can_be_full_art INTO cost, compatible
        FROM public.player_card p JOIN public.card_rarity r ON r.id = p.rarity_id
        WHERE p.id = model_id FOR SHARE OF p,r;
    IF NOT FOUND OR cardinality(donors) <> cost OR
        (SELECT count(*) FROM public.user_card WHERE id = ANY(donors) AND id <> target_id
         AND user_id = owner_id AND player_card_id = model_id AND is_locked IS FALSE) <> cost OR
        ARRAY(SELECT id FROM public.user_card WHERE id = ANY(donors) AND is_favorite ORDER BY id)
            IS DISTINCT FROM ARRAY(SELECT unnest(favorites) ORDER BY 1)
    THEN RETURN false; END IF;

    UPDATE public.user_card SET is_foil = is_foil OR effect = 'isFoil',
        is_prismatic = is_prismatic OR effect = 'isPrismatic',
        is_full_art = is_full_art OR effect = 'isFullArt'
    WHERE id = target_id AND CASE effect
        WHEN 'isFoil' THEN NOT is_foil
        WHEN 'isPrismatic' THEN NOT is_prismatic
        WHEN 'isFullArt' THEN compatible AND NOT is_full_art
        ELSE false END;
    IF NOT FOUND THEN RETURN false; END IF;
    DELETE FROM public.technique_learnt WHERE user_card_id = ANY(donors);
    -- detach_lineup_card removes placements before the FK check.
    DELETE FROM public.user_card WHERE id = ANY(donors) AND user_id = owner_id;
    GET DIAGNOSTICS affected = ROW_COUNT;
    IF affected <> cost THEN RAISE EXCEPTION 'Incomplete fusion'; END IF;
    RETURN true;
END $$;
REVOKE ALL ON FUNCTION public.fuse_card(uuid,bigint,bigint,bigint[],bigint[],text)
    FROM PUBLIC, anon, authenticated;
COMMIT;
