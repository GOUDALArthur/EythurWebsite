BEGIN;
LOCK TABLE public.lineup, public.lineup_player IN ACCESS EXCLUSIVE MODE;
-- Fail atomically on existing conflicts, never rename or discard existing teams.
ALTER TABLE public.lineup ADD COLUMN is_favorite boolean NOT NULL DEFAULT false,
    ALTER COLUMN title SET NOT NULL,
    ADD CONSTRAINT lineup_title_length CHECK (char_length(title) BETWEEN 3 AND 25 AND title = btrim(title, E' \t\n\r\f\013\u00a0\u1680\u2000\u2001\u2002\u2003\u2004\u2005\u2006\u2007\u2008\u2009\u200a\u2028\u2029\u202f\u205f\u3000\ufeff'));
CREATE UNIQUE INDEX lineup_owner_title ON public.lineup(user_id, title COLLATE "C");
ALTER TABLE public.lineup_player ADD UNIQUE(lineup_id, coordinates_id);
CREATE INDEX lineup_player_card ON public.lineup_player(card_id);
CREATE TABLE public.lineup_counter(user_id uuid PRIMARY KEY, iteration bigint NOT NULL);
INSERT INTO public.lineup_counter SELECT user_id,count(*) FROM public.lineup GROUP BY user_id;
ALTER TABLE public.lineup_counter ENABLE ROW LEVEL SECURITY;
REVOKE ALL ON public.lineup_counter, public.lineup, public.lineup_player FROM anon, authenticated;

CREATE FUNCTION public.detach_lineup_card() RETURNS trigger LANGUAGE plpgsql
SET search_path = '' AS $$
BEGIN
    IF TG_OP = 'UPDATE' AND NEW.user_id = OLD.user_id THEN RETURN NEW; END IF;
    WITH removed AS (
        DELETE FROM public.lineup_player lp USING public.lineup l
        WHERE l.id = lp.lineup_id AND l.user_id = OLD.user_id AND lp.card_id = OLD.id
        RETURNING lp.lineup_id
    )
    UPDATE public.lineup SET is_valid = false, modified_at = now()
    WHERE id IN (SELECT lineup_id FROM removed);
    IF TG_OP = 'DELETE' THEN RETURN OLD; END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER detach_lineup_card BEFORE UPDATE OF user_id OR DELETE ON public.user_card
FOR EACH ROW EXECUTE FUNCTION public.detach_lineup_card();
COMMIT;
