-- 12C reprise. Existing 12C market_settlement_block schema required. Additive and idempotent.
BEGIN;
SET LOCAL search_path = public, pg_catalog;
DO $$
BEGIN
 IF to_regclass('public.market_settlement_block') IS NULL
 OR to_regclass('public.ad') IS NULL
 OR to_regclass('public.technique_card') IS NULL
 THEN RAISE EXCEPTION '12C prerequisite schema required'; END IF;
END $$;

ALTER TABLE market_settlement_block
 ADD COLUMN IF NOT EXISTS offer_id bigint NULL,
 ADD COLUMN IF NOT EXISTS ad_state_id bigint NULL,
 ADD COLUMN IF NOT EXISTS ad_version bigint NULL,
 ADD COLUMN IF NOT EXISTS due_at timestamptz NULL;

UPDATE market_settlement_block b
SET ad_state_id = a.state_id,
    ad_version = a.version,
    due_at = CASE a.state_id
        WHEN 1 THEN a.begin_at
        WHEN 2 THEN a.end_at
        ELSE COALESCE(a.decision_at, a.end_at)
    END
FROM ad a
WHERE a.id = b.ad_id
  AND (b.ad_state_id IS NULL OR b.ad_version IS NULL OR b.due_at IS NULL);

DELETE FROM market_settlement_block
WHERE ad_state_id IS NULL OR ad_version IS NULL OR due_at IS NULL;

ALTER TABLE market_settlement_block
 ALTER COLUMN ad_state_id SET NOT NULL,
 ALTER COLUMN ad_version SET NOT NULL,
 ALTER COLUMN due_at SET NOT NULL;

CREATE INDEX IF NOT EXISTS market_settlement_block_scope
 ON market_settlement_block(ad_id, ad_state_id, ad_version, due_at);

CREATE TABLE IF NOT EXISTS market_capacity_incident (
 id bigserial PRIMARY KEY,
 ad_id bigint NOT NULL,
 offer_id bigint NULL,
 source text NOT NULL CHECK (source IN ('MANUAL_TRADE_ACCEPT', 'MANUAL_AUCTION_ACCEPT')),
 actor_user_id uuid NOT NULL,
 recipient_user_id uuid NOT NULL,
 technique_card_id bigint NOT NULL REFERENCES technique_card,
 required_quantity integer NOT NULL CHECK (required_quantity > 0),
 ad_state_id bigint NOT NULL,
 ad_version bigint NOT NULL,
 detected_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS market_capacity_incident_ad
 ON market_capacity_incident(ad_id, detected_at DESC);

ALTER TABLE market_capacity_incident ENABLE ROW LEVEL SECURITY;
REVOKE ALL ON market_capacity_incident FROM PUBLIC, anon, authenticated, service_role;
REVOKE ALL ON SEQUENCE market_capacity_incident_id_seq FROM PUBLIC, anon, authenticated, service_role;
DO $$
BEGIN
 IF EXISTS(SELECT FROM pg_roles WHERE rolname IN ('anon','authenticated')
     AND has_table_privilege(rolname, 'public.market_capacity_incident',
         'SELECT,INSERT,UPDATE,DELETE,TRUNCATE,REFERENCES,TRIGGER'))
 THEN RAISE EXCEPTION 'Unsafe inherited grants on market_capacity_incident'; END IF;
END $$;
GRANT SELECT, INSERT, UPDATE, DELETE ON market_capacity_incident TO service_role;
GRANT USAGE, SELECT ON SEQUENCE market_capacity_incident_id_seq TO service_role;
COMMIT;
