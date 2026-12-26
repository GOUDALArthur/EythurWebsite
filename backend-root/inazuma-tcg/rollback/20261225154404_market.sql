BEGIN;
SET LOCAL search_path = pg_catalog, public;
SET LOCAL lock_timeout = '10s';
LOCK TABLE public.user_card, public.user_data, public.ad, public.ad_auction, public.ad_trade,
    public.to_sell, public.bid, public.trade_offer, public.to_form, public.trade_wish,
    public.favorite_ad, public.user_card_owner, public.auction_sale, public.market_notification,
    public.market_command, public.market_activity IN ACCESS EXCLUSIVE MODE;

DO $$ BEGIN
    IF EXISTS (SELECT FROM public.market_activity)
        OR EXISTS (SELECT FROM public.user_data WHERE locked_gold <> 0)
        OR EXISTS (SELECT FROM public.user_card WHERE sale_available_at IS NOT NULL)
        OR EXISTS (SELECT FROM public.ad)
        OR EXISTS (SELECT FROM public.to_sell)
        OR EXISTS (SELECT FROM public.trade_offer)
        OR EXISTS (SELECT FROM public.auction_sale)
        OR EXISTS (SELECT FROM public.market_notification)
        OR EXISTS (SELECT FROM public.market_command)
        OR EXISTS ((SELECT id,user_id,obtained_at FROM public.user_card EXCEPT TABLE public.user_card_owner)
            UNION ALL (TABLE public.user_card_owner EXCEPT SELECT id,user_id,obtained_at FROM public.user_card))
    THEN RAISE EXCEPTION 'Market activity or owner mismatch: rollback refused'; END IF;
END $$;

DROP TRIGGER market_gold_activity ON public.user_data;
DROP TRIGGER market_initial_gold ON public.user_data;
DROP TRIGGER market_card_activity ON public.user_card;
DROP TRIGGER market_acquire ON public.user_card;
DROP TRIGGER market_destroy_card ON public.user_card;
DROP TABLE public.market_command, public.market_notification, public.market_notification_type,
    public.auction_sale, public.favorite_ad, public.trade_wish, public.to_form, public.trade_offer,
    public.trade_offer_state, public.bid, public.to_sell, public.ad_trade, public.ad_auction,
    public.ad, public.ad_state, public.user_card_owner, public.market_activity;
DROP FUNCTION public.market_acquire(), public.market_destroy_card(), public.market_specialization(),
    public.market_fixed_parent(), public.market_mark_activity();
DROP INDEX public.user_card_owned_model;
DROP POLICY market_initial_profile ON public.user_data;
ALTER POLICY "Users can toggle favorite on own cards" ON public.user_card
    RENAME TO "Users can toggle lock and favorite on own cards";
ALTER TABLE public.user_card DROP COLUMN sale_available_at;
ALTER TABLE public.user_data DROP COLUMN locked_gold;
GRANT UPDATE(is_locked) ON public.user_card TO authenticated;
GRANT INSERT, DELETE, TRUNCATE, TRIGGER ON public.user_card TO anon, authenticated;
GRANT UPDATE, DELETE, TRUNCATE, TRIGGER ON public.user_data TO anon, authenticated;
COMMIT;
