-- Disposable 11B/12B/12C copy only, offline with writers stopped.
BEGIN;
SET LOCAL search_path = public, pg_catalog;
DO $$
BEGIN
 IF current_setting('cluster_name') <> 'inazuma_market_disposable'
    OR host(inet_server_addr()) IS DISTINCT FROM '127.0.0.1' OR inet_server_port() NOT IN (55432,55434)
    OR current_database() !~ '^(market_test_[0-9a-f]{32}|bench_tcg|tcg_site_11b_[0-9a-f]{12})$'
 THEN RAISE EXCEPTION 'Disposable cluster required'; END IF;
 IF to_regclass('public.market_settlement_block') IS NOT NULL THEN
   LOCK TABLE market_settlement_block IN ACCESS EXCLUSIVE MODE;
   IF EXISTS(SELECT FROM market_settlement_block)
   THEN RAISE EXCEPTION '12C reprise rollback refused: active settlement block exists'; END IF;
 END IF;
END $$;
DROP TABLE IF EXISTS market_capacity_incident;
DROP INDEX IF EXISTS market_settlement_block_scope;
ALTER TABLE IF EXISTS market_settlement_block
 DROP COLUMN IF EXISTS due_at,
 DROP COLUMN IF EXISTS ad_version,
 DROP COLUMN IF EXISTS ad_state_id,
 DROP COLUMN IF EXISTS offer_id;
COMMIT;
