-- 12B. Existing 11B market required. Atomic, including the one-time defaults (339).
BEGIN;
SET LOCAL search_path = public, pg_catalog;
LOCK TABLE inventory_technique IN ACCESS EXCLUSIVE MODE;
DO $$
BEGIN
 IF EXISTS(SELECT FROM pg_attribute WHERE attrelid='inventory_technique'::regclass
      AND attname IN ('quantity_bound','quantity_consumed')
      AND (atttypid<>'integer'::regtype OR NOT attnotnull))
 OR NOT EXISTS (SELECT FROM pg_constraint WHERE conrelid='inventory_technique'::regclass
    AND contype='p' AND pg_get_constraintdef(oid)='PRIMARY KEY (user_id, card_id)')
 OR NOT EXISTS (SELECT FROM pg_constraint WHERE conrelid='inventory_technique'::regclass
    AND contype='f' AND pg_get_constraintdef(oid) LIKE 'FOREIGN KEY (card_id) REFERENCES technique_card(id) ON UPDATE CASCADE%')
 OR (SELECT count(*) FROM pg_attribute WHERE attrelid='inventory_technique'::regclass AND attnotnull AND
    ((attname IN ('quantity_obtained','quantity_held') AND atttypid IN ('smallint'::regtype,'integer'::regtype))
     OR (attname='obtained_at' AND atttypid='timestamptz'::regtype))) <> 3
 THEN RAISE EXCEPTION 'Unexpected inventory schema'; END IF;
END $$;
ALTER TABLE inventory_technique
 ALTER COLUMN quantity_obtained TYPE integer, ALTER COLUMN quantity_held TYPE integer,
 ADD COLUMN IF NOT EXISTS quantity_bound integer NOT NULL DEFAULT 0,
 ADD COLUMN IF NOT EXISTS quantity_consumed integer NOT NULL DEFAULT 0;
ALTER TABLE inventory_technique ALTER COLUMN quantity_bound SET DEFAULT 0,
 ALTER COLUMN quantity_consumed SET DEFAULT 0;
ALTER TABLE inventory_technique DROP CONSTRAINT IF EXISTS technique_stock_bounds;
ALTER TABLE inventory_technique ADD CONSTRAINT technique_stock_bounds CHECK (
 quantity_bound >= 0 AND quantity_consumed >= 0 AND quantity_bound <= quantity_held
 AND quantity_held::bigint + quantity_consumed <= quantity_obtained);
REVOKE ALL ON inventory_technique FROM PUBLIC, anon, authenticated, service_role;
GRANT SELECT, INSERT, UPDATE(quantity_obtained,quantity_held,quantity_bound,quantity_consumed)
 ON inventory_technique TO service_role;
CREATE TABLE IF NOT EXISTS to_sell_technique (
 ad_id bigint REFERENCES ad ON DELETE CASCADE,
 technique_card_id bigint REFERENCES technique_card,
 quantity integer NOT NULL CHECK(quantity BETWEEN 1 AND 16),
 PRIMARY KEY(ad_id,technique_card_id)
);
CREATE TABLE IF NOT EXISTS to_form_technique (
 trade_offer_id bigint REFERENCES trade_offer ON DELETE CASCADE,
 technique_card_id bigint REFERENCES technique_card,
 quantity integer NOT NULL CHECK(quantity BETWEEN 1 AND 16),
 PRIMARY KEY(trade_offer_id,technique_card_id)
);
CREATE TABLE IF NOT EXISTS trade_wish_technique (
 ad_id bigint REFERENCES ad_trade ON DELETE CASCADE,
 technique_card_id bigint REFERENCES technique_card,
 quantity bigint NOT NULL CHECK(quantity>0),
 PRIMARY KEY(ad_id,technique_card_id)
);
CREATE TABLE IF NOT EXISTS auction_sale_technique (
 id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
 technique_card_id bigint NOT NULL REFERENCES technique_card,
 quantity integer NOT NULL CHECK(quantity=1),
 price bigint NOT NULL CHECK(price>0), sold_at timestamptz NOT NULL
);
CREATE INDEX IF NOT EXISTS tech_sale_model ON auction_sale_technique(technique_card_id,sold_at);
CREATE INDEX IF NOT EXISTS tech_sell_model ON to_sell_technique(technique_card_id,ad_id);
CREATE INDEX IF NOT EXISTS tech_form_model ON to_form_technique(technique_card_id,trade_offer_id);
CREATE INDEX IF NOT EXISTS tech_wish_model ON trade_wish_technique(technique_card_id,ad_id);
CREATE TABLE IF NOT EXISTS technique_delay (
 id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
 user_id uuid NOT NULL, card_id bigint NOT NULL, expires_at timestamptz NOT NULL,
 remaining integer NOT NULL CHECK(remaining>0),
 UNIQUE(user_id,card_id,expires_at),
 FOREIGN KEY(user_id,card_id) REFERENCES inventory_technique
);
CREATE TABLE IF NOT EXISTS technique_allocation (
 delay_id bigint REFERENCES technique_delay,
 trade_offer_id bigint, technique_card_id bigint,
 quantity integer NOT NULL CHECK(quantity>0),
 PRIMARY KEY(delay_id,trade_offer_id,technique_card_id),
 FOREIGN KEY(trade_offer_id,technique_card_id) REFERENCES to_form_technique ON DELETE CASCADE
);
CREATE INDEX IF NOT EXISTS tech_alloc_offer ON technique_allocation(trade_offer_id,technique_card_id);
-- No player FK. A destroyed player must not erase a successful operation.
CREATE TABLE IF NOT EXISTS technique_spend (
 user_id uuid, operation_id uuid, card_id bigint NOT NULL, player_instance bigint NOT NULL,
 result jsonb NOT NULL, spent_at timestamptz NOT NULL DEFAULT now(),
 PRIMARY KEY(user_id,operation_id), FOREIGN KEY(user_id,card_id) REFERENCES inventory_technique
);
CREATE INDEX IF NOT EXISTS tech_spend_model ON technique_spend(user_id,card_id);
CREATE TABLE IF NOT EXISTS booster_receipt (
 user_id uuid, operation_id uuid, booster_id bigint NOT NULL, result jsonb NOT NULL,
 PRIMARY KEY(user_id,operation_id)
);

CREATE OR REPLACE FUNCTION technique_stock(p_owner uuid, p_at timestamptz)
RETURNS TABLE(model bigint, obtained integer, held integer, bound integer, consumed integer,
 reserved bigint, delayed bigint, allocated bigint)
LANGUAGE sql STABLE SET search_path = pg_catalog, public AS $$
 WITH engagements AS (
   SELECT s.technique_card_id model,sum(s.quantity) q FROM public.ad a JOIN public.to_sell_technique s ON s.ad_id=a.id
   WHERE a.user_id=p_owner GROUP BY 1
   UNION ALL
   SELECT f.technique_card_id,sum(f.quantity) FROM public.trade_offer o JOIN public.to_form_technique f ON f.trade_offer_id=o.id
   WHERE o.user_id=p_owner AND o.state_id=2 GROUP BY 1
 ), reservations AS (SELECT model,sum(q)::bigint q FROM engagements GROUP BY model),
 active AS (SELECT id,card_id,remaining FROM public.technique_delay WHERE user_id=p_owner AND expires_at>p_at),
 delays AS (SELECT card_id,sum(remaining) q FROM active GROUP BY card_id),
 allocations AS (SELECT d.card_id,sum(i.quantity) q FROM active d JOIN public.technique_allocation i ON i.delay_id=d.id GROUP BY d.card_id)
 SELECT v.card_id,v.quantity_obtained,v.quantity_held,v.quantity_bound,v.quantity_consumed,
        coalesce(r.q,0),coalesce(d.q,0),coalesce(i.q,0)
 FROM public.inventory_technique v LEFT JOIN reservations r ON r.model=v.card_id
 LEFT JOIN delays d USING(card_id) LEFT JOIN allocations i USING(card_id)
 WHERE v.user_id=p_owner
$$;

-- Check final totals after parent changes, including withdrawal / expiry.
CREATE OR REPLACE FUNCTION technique_check() RETURNS trigger LANGUAGE plpgsql
SET search_path=pg_catalog,public AS $$
DECLARE item jsonb; owner_id uuid; model_id bigint; offer_id bigint; root bigint;
BEGIN
 -- New stock has no pre-existing dependent rows. Child writes have their own checks.
 IF TG_TABLE_NAME='inventory_technique' AND TG_OP='INSERT' THEN RETURN NULL; END IF;
 IF TG_OP='UPDATE' AND TG_TABLE_NAME IN ('technique_delay','technique_allocation','to_form_technique','to_sell_technique')
    AND (to_jsonb(OLD)-'quantity'-'remaining') <> (to_jsonb(NEW)-'quantity'-'remaining')
 THEN RAISE EXCEPTION 'Immutable technique commitment key'; END IF;
 item := CASE WHEN TG_OP='DELETE' THEN to_jsonb(OLD) ELSE to_jsonb(NEW) END;
 owner_id := (item->>'user_id')::uuid;
 model_id := coalesce(item->>'technique_card_id',item->>'card_id')::bigint;
 offer_id := (item->>'trade_offer_id')::bigint;
 root := (item->>'ad_id')::bigint;
 IF TG_TABLE_NAME='trade_offer' THEN offer_id:=(item->>'id')::bigint; END IF;
 IF TG_TABLE_NAME='ad' THEN root:=(item->>'id')::bigint; END IF;
 IF offer_id IS NOT NULL THEN
   SELECT user_id,ad_id INTO owner_id,root FROM trade_offer WHERE id=offer_id FOR UPDATE;
   IF EXISTS(SELECT FROM to_form_technique WHERE trade_offer_id=offer_id)
     AND (SELECT sum(quantity) FROM to_form_technique WHERE trade_offer_id=offer_id)
       + (SELECT count(*) FROM to_form WHERE trade_offer_id=offer_id)>16
   THEN RAISE EXCEPTION 'Invalid offer size'; END IF;
 END IF;
 IF root IS NOT NULL THEN
   PERFORM FROM ad WHERE id=root FOR UPDATE;
   IF offer_id IS NULL THEN SELECT user_id INTO owner_id FROM ad WHERE id=root; END IF;
   IF (SELECT sum(quantity) FROM to_sell_technique WHERE ad_id=root)
       + (SELECT count(*) FROM to_sell WHERE ad_id=root)>
       (CASE WHEN EXISTS(SELECT FROM ad_auction WHERE ad_id=root) THEN 1 ELSE 16 END)
     OR (SELECT count(*) FROM trade_wish_technique WHERE ad_id=root)>0 AND
        (SELECT count(*) FROM trade_wish_technique WHERE ad_id=root)
          + (SELECT count(*) FROM trade_wish WHERE ad_id=root)>16
     OR EXISTS(SELECT FROM trade_offer o JOIN to_form_technique f ON f.trade_offer_id=o.id
       JOIN to_sell_technique s ON s.ad_id=o.ad_id AND s.technique_card_id=f.technique_card_id WHERE o.ad_id=root)
   THEN RAISE EXCEPTION 'Invalid mixed lot'; END IF;
 END IF;
 IF owner_id IS NULL THEN RETURN NULL; END IF;
 IF TG_TABLE_NAME IN ('ad','trade_offer','to_sell','to_form','trade_wish','trade_wish_technique')
    AND NOT EXISTS(SELECT FROM to_sell_technique WHERE ad_id=root)
    AND NOT EXISTS(SELECT FROM to_form_technique WHERE trade_offer_id=offer_id)
 THEN RETURN NULL; END IF;
 PERFORM FROM inventory_technique WHERE user_id=owner_id AND (model_id IS NULL OR card_id=model_id)
   ORDER BY card_id FOR UPDATE;
 IF EXISTS(SELECT FROM technique_stock(owner_id,clock_timestamp()) s
    WHERE (model_id IS NULL OR model=model_id) AND
      (reserved+bound>held OR allocated>delayed OR delayed-allocated>held-bound-reserved))
 OR EXISTS(SELECT FROM (
    SELECT s.technique_card_id m FROM to_sell_technique s JOIN ad a ON a.id=s.ad_id WHERE a.user_id=owner_id
    UNION ALL SELECT f.technique_card_id FROM to_form_technique f JOIN trade_offer o ON o.id=f.trade_offer_id
      WHERE o.user_id=owner_id AND o.state_id=2) x
    WHERE NOT EXISTS(SELECT FROM inventory_technique WHERE user_id=owner_id AND card_id=x.m))
 OR EXISTS(SELECT FROM technique_allocation i JOIN technique_delay d ON d.id=i.delay_id
    JOIN trade_offer o ON o.id=i.trade_offer_id
    WHERE (o.user_id=owner_id OR d.user_id=owner_id) AND
      (o.user_id<>d.user_id OR i.technique_card_id<>d.card_id OR o.state_id<>2))
 OR EXISTS(SELECT FROM technique_delay d JOIN technique_allocation i ON i.delay_id=d.id
    WHERE d.user_id=owner_id GROUP BY d.id HAVING sum(i.quantity)>d.remaining)
 OR EXISTS(SELECT FROM to_form_technique f JOIN trade_offer o ON o.id=f.trade_offer_id
    JOIN technique_allocation i USING(trade_offer_id,technique_card_id)
    WHERE o.user_id=owner_id GROUP BY f.trade_offer_id,f.technique_card_id HAVING sum(i.quantity)>f.quantity)
 THEN RAISE EXCEPTION 'Invalid technique commitments'; END IF;
 RETURN NULL;
END $$;
DO $$
DECLARE t text;
BEGIN
 FOREACH t IN ARRAY ARRAY['to_sell_technique','to_form_technique','trade_wish_technique','auction_sale_technique',
    'technique_delay','technique_allocation','technique_spend','booster_receipt'] LOOP
   EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY',t);
   EXECUTE format('REVOKE ALL ON %I FROM PUBLIC,anon,authenticated,service_role',t);
   IF EXISTS(SELECT FROM pg_roles WHERE rolname IN ('anon','authenticated')
       AND has_table_privilege(rolname,t,'SELECT,INSERT,UPDATE,DELETE,TRUNCATE,REFERENCES,TRIGGER'))
   THEN RAISE EXCEPTION 'Unsafe inherited grants on %',t; END IF;
   EXECUTE format('GRANT SELECT,INSERT ON %I TO service_role',t);
   IF t NOT IN ('technique_spend','booster_receipt','auction_sale_technique') THEN
     EXECUTE format('GRANT UPDATE,DELETE ON %I TO service_role',t);
   END IF;
 END LOOP;
 FOREACH t IN ARRAY ARRAY['inventory_technique','to_sell_technique','to_form_technique','trade_wish_technique',
    'technique_delay','technique_allocation','ad','trade_offer','to_sell','to_form','trade_wish'] LOOP
   EXECUTE format('DROP TRIGGER IF EXISTS check_technique_stock ON %I',t);
   EXECUTE format('CREATE CONSTRAINT TRIGGER check_technique_stock AFTER INSERT OR UPDATE OR DELETE ON %I
     DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION technique_check()',t);
 END LOOP;
END $$;
REVOKE ALL ON SEQUENCE technique_delay_id_seq,auction_sale_technique_id_seq FROM PUBLIC,anon,authenticated,service_role;
GRANT USAGE ON SEQUENCE technique_delay_id_seq,auction_sale_technique_id_seq TO service_role;
REVOKE ALL ON FUNCTION technique_stock(uuid,timestamptz),technique_check() FROM PUBLIC,anon,authenticated;
GRANT EXECUTE ON FUNCTION technique_stock(uuid,timestamptz) TO service_role;
COMMIT;
