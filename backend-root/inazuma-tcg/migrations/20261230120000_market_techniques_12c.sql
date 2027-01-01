-- 12C. Existing 12B technique stock schema required. Additive and idempotent.
BEGIN;
SET LOCAL search_path = public, pg_catalog;
DO $$
BEGIN
 IF to_regclass('public.to_sell_technique') IS NULL
 OR to_regclass('public.to_form_technique') IS NULL
 OR to_regclass('public.trade_wish_technique') IS NULL
 OR to_regclass('public.auction_sale_technique') IS NULL
 OR to_regclass('public.technique_delay') IS NULL
 OR to_regclass('public.technique_allocation') IS NULL
 OR (SELECT count(*) FROM pg_attribute WHERE attrelid='public.inventory_technique'::regclass
      AND attname IN ('quantity_bound','quantity_consumed')
      AND atttypid='integer'::regtype AND attnotnull AND NOT attisdropped) <> 2
 THEN RAISE EXCEPTION '12B prerequisite schema required'; END IF;
END $$;

CREATE TABLE IF NOT EXISTS market_settlement_block (
 ad_id bigint PRIMARY KEY REFERENCES ad ON DELETE CASCADE,
 reason text NOT NULL CHECK (btrim(reason) <> ''),
 recipient_user_id uuid NOT NULL,
 technique_card_id bigint NOT NULL REFERENCES technique_card,
 required_quantity integer NOT NULL CHECK (required_quantity > 0),
 detected_at timestamptz NOT NULL DEFAULT now(),
 last_attempt_at timestamptz NOT NULL DEFAULT now(),
 attempt_count integer NOT NULL DEFAULT 1 CHECK (attempt_count > 0)
);

CREATE INDEX IF NOT EXISTS market_settlement_block_recipient
 ON market_settlement_block(recipient_user_id, technique_card_id);
CREATE INDEX IF NOT EXISTS trade_offer_author_state
 ON trade_offer(user_id, state_id, ad_id);

ALTER TABLE market_settlement_block ENABLE ROW LEVEL SECURITY;
REVOKE ALL ON market_settlement_block FROM PUBLIC, anon, authenticated, service_role;
DO $$
BEGIN
 IF EXISTS(SELECT FROM pg_roles WHERE rolname IN ('anon','authenticated')
     AND has_table_privilege(rolname, 'public.market_settlement_block',
         'SELECT,INSERT,UPDATE,DELETE,TRUNCATE,REFERENCES,TRIGGER'))
 THEN RAISE EXCEPTION 'Unsafe inherited grants on market_settlement_block'; END IF;
END $$;
GRANT SELECT, INSERT, UPDATE, DELETE ON market_settlement_block TO service_role;
COMMIT;
