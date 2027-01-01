-- Disposable 11B copy only, offline with writers stopped.
BEGIN;
SET LOCAL search_path=public,pg_catalog;
LOCK TABLE inventory_technique,to_sell_technique,to_form_technique,trade_wish_technique,
 auction_sale_technique,technique_delay,technique_allocation,technique_spend,booster_receipt IN ACCESS EXCLUSIVE MODE;
DO $$
DECLARE t text;
BEGIN
 IF current_setting('cluster_name') <> 'inazuma_market_disposable'
    OR host(inet_server_addr()) IS DISTINCT FROM '127.0.0.1' OR inet_server_port() NOT IN (55432,55434)
    OR current_database() !~ '^(market_test_[0-9a-f]{32}|bench_tcg)$'
 THEN RAISE EXCEPTION 'Disposable cluster required'; END IF;
 IF EXISTS(SELECT FROM inventory_technique WHERE quantity_bound<>0 OR quantity_consumed<>0
    OR quantity_obtained>32767 OR quantity_held>32767)
 OR EXISTS(TABLE to_sell_technique) OR EXISTS(TABLE to_form_technique) OR EXISTS(TABLE trade_wish_technique)
 OR EXISTS(TABLE auction_sale_technique) OR EXISTS(TABLE technique_delay) OR EXISTS(TABLE technique_allocation)
 OR EXISTS(TABLE technique_spend) OR EXISTS(TABLE booster_receipt)
 THEN RAISE EXCEPTION '12B rollback refused'; END IF;
 FOREACH t IN ARRAY ARRAY['inventory_technique','to_sell_technique','to_form_technique','trade_wish_technique',
    'technique_delay','technique_allocation','ad','trade_offer','to_sell','to_form','trade_wish'] LOOP
   EXECUTE format('DROP TRIGGER check_technique_stock ON %I',t);
 END LOOP;
END $$;
DROP FUNCTION technique_check(),technique_stock(uuid,timestamptz);
DROP TABLE technique_allocation,technique_delay,to_form_technique,to_sell_technique,
 trade_wish_technique,auction_sale_technique,technique_spend,booster_receipt;
ALTER TABLE inventory_technique DROP CONSTRAINT technique_stock_bounds,
 DROP COLUMN quantity_bound, DROP COLUMN quantity_consumed,
 ALTER COLUMN quantity_obtained TYPE smallint, ALTER COLUMN quantity_held TYPE smallint;
GRANT UPDATE ON inventory_technique TO service_role;
COMMIT;
