CREATE UNIQUE INDEX lineup_owner_title ON public.lineup(user_id,title COLLATE "C");
CREATE INDEX lineup_player_card ON public.lineup_player(card_id);
CREATE TABLE public.lineup_counter(user_id uuid PRIMARY KEY, iteration bigint NOT NULL);
ALTER TABLE public.lineup_counter ENABLE ROW LEVEL SECURITY;
REVOKE ALL ON public.lineup_counter, public.lineup, public.lineup_player FROM anon, authenticated;
REVOKE UPDATE ON public.user_card FROM anon, authenticated;
GRANT UPDATE(is_locked,is_favorite) ON public.user_card TO authenticated;
/*detach*/
CREATE TRIGGER detach_lineup_card BEFORE DELETE OR UPDATE OF user_id ON public.user_card
    FOR EACH ROW EXECUTE FUNCTION public.detach_lineup_card();
/*fuse*/
REVOKE ALL ON FUNCTION public.fuse_card(uuid,bigint,bigint,bigint[],bigint[],text)
    FROM PUBLIC, anon, authenticated;
