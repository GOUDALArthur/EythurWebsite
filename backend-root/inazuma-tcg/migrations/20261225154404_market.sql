BEGIN;
SET LOCAL search_path = pg_catalog, public;
SET LOCAL lock_timeout = '10s';
LOCK TABLE public.user_card, public.user_data IN ACCESS EXCLUSIVE MODE;

-- Pin the two existing invoker bodies (ignoring whitespace) and grants we undo.
DO $$
DECLARE
    col record;
    client name;
BEGIN
    FOR col IN SELECT * FROM (VALUES
        ('user_card','id','bigint'), ('user_card','user_id','uuid'),
        ('user_card','player_card_id','bigint'), ('user_card','obtained_at','timestamptz'),
        ('user_card','matches_played','bigint'), ('user_card','is_locked','boolean'),
        ('user_card','is_favorite','boolean'), ('user_card','is_foil','boolean'),
        ('user_card','is_prismatic','boolean'), ('user_card','is_full_art','boolean'),
        ('user_card','is_upgraded','boolean'), ('user_card','is_maxed','boolean'),
        ('player_card','id','bigint'), ('player_card','can_be_full_art','boolean'),
        ('card_rarity','fusion_cost','integer'), ('technique_learnt','user_card_id','bigint'),
        ('lineup_player','card_id','bigint'), ('lineup','user_id','uuid'),
        ('user_data','user_id','uuid'), ('user_data','gold','bigint'),
        ('user_data','token','bigint'), ('user_data','badge','bigint')
    ) AS expected(tbl, attr, typ) LOOP
        IF NOT EXISTS (SELECT FROM pg_attribute WHERE attrelid = to_regclass('public.' || col.tbl)
            AND attname = col.attr AND atttypid = col.typ::regtype AND attnotnull AND NOT attisdropped)
        THEN RAISE EXCEPTION 'Missing or incompatible %.% (expected % NOT NULL)', col.tbl, col.attr, col.typ;
        END IF;
    END LOOP;
    IF NOT EXISTS (SELECT FROM pg_trigger t JOIN pg_proc p ON p.oid=t.tgfoid
        WHERE tgrelid='public.user_card'::regclass AND tgname='detach_lineup_card'
        AND proconfig @> ARRAY['search_path=""'] AND tgtype=27 AND tgenabled='O' AND tgqual IS NULL
        AND tgattr::text=(SELECT attnum::text FROM pg_attribute WHERE attrelid=tgrelid AND attname='user_id')
        AND p.oid=to_regprocedure('public.detach_lineup_card()') AND NOT prosecdef
        AND md5(regexp_replace(prosrc,'\s','','g'))='9d39749a6f7ec81808248ff58eb8ffa8')
    THEN RAISE EXCEPTION 'Missing or incompatible detach_lineup_card'; END IF;
    IF NOT EXISTS (SELECT FROM pg_proc WHERE oid=to_regprocedure(
        'public.fuse_card(uuid,bigint,bigint,bigint[],bigint[],text)')
        AND proconfig @> ARRAY['search_path=""'] AND proisstrict AND NOT prosecdef AND prorettype='boolean'::regtype
        AND md5(regexp_replace(prosrc,'\s','','g'))='e155e94d4cc327340d5a568180ce519e')
    THEN RAISE EXCEPTION 'Missing or incompatible fuse_card'; END IF;

    IF EXISTS (SELECT FROM public.user_data WHERE gold < 0)
    THEN RAISE EXCEPTION 'Negative gold in user_data'; END IF;
    IF EXISTS (SELECT FROM pg_class WHERE oid IN ('public.user_card'::regclass,'public.user_data'::regclass)
        AND NOT relrowsecurity)
    THEN RAISE EXCEPTION 'RLS required on user_card and user_data'; END IF;
    -- The rollback restores only this known ACL layout. Table-level REVOKE
    -- can also clear column grants, so reject unexpected column overrides.
    IF EXISTS (SELECT FROM pg_attribute a CROSS JOIN LATERAL aclexplode(a.attacl) g
        WHERE attrelid IN ('public.user_card'::regclass,'public.user_data'::regclass)
        AND grantee IN ('anon'::regrole,'authenticated'::regrole)
        AND (privilege_type='INSERT' AND attrelid='public.user_card'::regclass
            OR privilege_type='UPDATE' AND attrelid='public.user_data'::regclass))
    THEN RAISE EXCEPTION 'Unexpected client column grants'; END IF;
    IF (SELECT count(*) FROM pg_policy WHERE polrelid IN
        ('public.user_card'::regclass,'public.user_data'::regclass)) <> 4 OR
        (SELECT count(*) FROM pg_policy
            WHERE polroles=ARRAY['authenticated'::regrole::oid] AND polpermissive
            AND (polrelid::regclass,polcmd::text,coalesce(pg_get_expr(polqual,polrelid),''),
                 coalesce(pg_get_expr(polwithcheck,polrelid),'')) IN (
                ('public.user_card'::regclass,'r','(user_id = ( SELECT auth.uid() AS uid))',''),
                ('public.user_card'::regclass,'w','(user_id = ( SELECT auth.uid() AS uid))',
                    '(user_id = ( SELECT auth.uid() AS uid))'),
                ('public.user_data'::regclass,'r','(user_id = ( SELECT auth.uid() AS uid))',''),
                ('public.user_data'::regclass,'a','',
                    '((user_id = ( SELECT auth.uid() AS uid)) AND (gold = 0) AND (token = 0) AND (badge = 0))')
            )) <> 4
    THEN RAISE EXCEPTION 'Unexpected client policies on user_card or user_data'; END IF;
    FOREACH client IN ARRAY ARRAY['anon','authenticated'] LOOP
        IF (SELECT count(*) FROM pg_class c CROSS JOIN LATERAL aclexplode(c.relacl) g
            WHERE c.oid IN ('public.user_data'::regclass,'public.user_card'::regclass)
            AND grantee=client::regrole AND grantor=current_user::regrole AND NOT is_grantable
            AND (privilege_type IN ('TRUNCATE','TRIGGER','DELETE')
                OR (c.relname='user_data' AND privilege_type='UPDATE')
                OR (c.relname='user_card' AND privilege_type='INSERT'))) <> 8
        OR EXISTS (SELECT FROM pg_roles WHERE rolname=client AND (rolbypassrls OR rolsuper))
        THEN RAISE EXCEPTION 'Unexpected client grants for %', client; END IF;
    END LOOP;
    IF NOT EXISTS (SELECT FROM pg_attribute a CROSS JOIN LATERAL aclexplode(a.attacl) g
        WHERE attrelid='public.user_card'::regclass AND attname='is_locked'
        AND grantee='authenticated'::regrole AND grantor=current_user::regrole
        AND privilege_type='UPDATE' AND NOT is_grantable)
    THEN RAISE EXCEPTION 'Unexpected is_locked ACL'; END IF;
END $$;

ALTER TABLE public.user_data ADD COLUMN locked_gold bigint NOT NULL DEFAULT 0,
    ADD CONSTRAINT user_data_available CHECK (0 <= locked_gold AND locked_gold <= gold);
ALTER TABLE public.user_card ADD COLUMN sale_available_at timestamptz;
CREATE INDEX user_card_owned_model ON public.user_card(user_id, player_card_id, id);

REVOKE UPDATE(is_locked) ON public.user_card FROM authenticated;
REVOKE INSERT, DELETE, TRUNCATE, TRIGGER ON public.user_card FROM anon, authenticated;
REVOKE UPDATE, DELETE, TRUNCATE, TRIGGER ON public.user_data FROM anon, authenticated;
ALTER POLICY "Users can toggle lock and favorite on own cards" ON public.user_card
    RENAME TO "Users can toggle favorite on own cards";
-- Keep the existing permissive INSERT policy. Restrict even additional permissive policies.
CREATE POLICY market_initial_profile ON public.user_data AS RESTRICTIVE FOR INSERT TO anon, authenticated
    WITH CHECK (user_id=(SELECT auth.uid()) AND gold=0 AND token=0 AND badge=0 AND locked_gold=0);

CREATE TABLE public.user_card_owner (
    user_card_id bigint REFERENCES public.user_card ON DELETE CASCADE,
    user_id uuid,
    acquired_at timestamptz NOT NULL,
    PRIMARY KEY (user_card_id, user_id)
);
CREATE FUNCTION public.market_acquire() RETURNS trigger LANGUAGE plpgsql SET search_path = '' AS $$
BEGIN
    IF TG_OP='INSERT' OR OLD.user_id IS DISTINCT FROM NEW.user_id THEN
        INSERT INTO public.user_card_owner VALUES (NEW.id, NEW.user_id, NEW.obtained_at);
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER market_acquire AFTER INSERT OR UPDATE OF user_id ON public.user_card
    FOR EACH ROW EXECUTE FUNCTION public.market_acquire();
INSERT INTO public.user_card_owner SELECT id, user_id, obtained_at FROM public.user_card;
DO $$ BEGIN
    IF EXISTS ((SELECT id,user_id,obtained_at FROM public.user_card EXCEPT TABLE public.user_card_owner)
        UNION ALL (TABLE public.user_card_owner EXCEPT SELECT id,user_id,obtained_at FROM public.user_card))
    THEN RAISE EXCEPTION 'Owner backfill mismatch'; END IF;
END $$;

CREATE TABLE public.ad_state (
    id bigint PRIMARY KEY, label text NOT NULL UNIQUE,
    CHECK ((id,label) IN ((1,'SCHEDULED'),(2,'ACTIVE'),(3,'AWAITING_DECISION')))
);
INSERT INTO public.ad_state VALUES (1,'SCHEDULED'),(2,'ACTIVE'),(3,'AWAITING_DECISION');
CREATE TABLE public.trade_offer_state (
    id bigint PRIMARY KEY, label text NOT NULL UNIQUE,
    CHECK ((id,label) IN ((1,'PENDING'),(2,'VALIDATED'),(3,'REJECTED'),(4,'ACCEPTED')))
);
INSERT INTO public.trade_offer_state VALUES (1,'PENDING'),(2,'VALIDATED'),(3,'REJECTED'),(4,'ACCEPTED');
CREATE TABLE public.market_notification_type (
    id bigint PRIMARY KEY, label text NOT NULL UNIQUE,
    CHECK ((id,label) IN ((1,'AUCTION_WON'),(2,'AUCTION_SOLD'),(3,'TRADE_COMPLETED'),(4,'AUCTION_UNSOLD')))
);
INSERT INTO public.market_notification_type VALUES
    (1,'AUCTION_WON'),(2,'AUCTION_SOLD'),(3,'TRADE_COMPLETED'),(4,'AUCTION_UNSOLD');

CREATE TABLE public.ad (
    id bigint GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    user_id uuid NOT NULL,
    state_id bigint NOT NULL REFERENCES public.ad_state,
    begin_at timestamptz NOT NULL,
    end_at timestamptz NOT NULL CHECK (end_at > begin_at),
    decision_at timestamptz CHECK (decision_at > end_at),
    is_anonymous boolean NOT NULL,
    version bigint NOT NULL DEFAULT 1 CHECK (version > 0),
    CHECK ((decision_at IS NOT NULL) = (state_id = 3))
);
CREATE INDEX ad_start ON public.ad(begin_at,id) WHERE state_id=1;
CREATE INDEX ad_end ON public.ad(end_at,id) WHERE state_id=2;
CREATE INDEX ad_decision ON public.ad(decision_at,id) WHERE state_id=3;
CREATE INDEX ad_seller ON public.ad(user_id,id);

CREATE TABLE public.ad_auction (
    ad_id bigint PRIMARY KEY REFERENCES public.ad ON DELETE CASCADE,
    starting_price bigint NOT NULL CHECK (starting_price > 0),
    reserve_price bigint NOT NULL CHECK (reserve_price >= starting_price),
    current_price bigint CHECK (current_price >= starting_price),
    auto_reject boolean NOT NULL DEFAULT true
);
CREATE TABLE public.ad_trade (
    ad_id bigint PRIMARY KEY REFERENCES public.ad ON DELETE CASCADE
);

CREATE FUNCTION public.market_specialization() RETURNS trigger LANGUAGE plpgsql SET search_path = '' AS $$
DECLARE
    root bigint;
BEGIN
    IF TG_TABLE_NAME='ad' THEN root := NEW.id;
    ELSIF TG_OP='DELETE' THEN root := OLD.ad_id;
    ELSE root := NEW.ad_id;
    END IF;
    PERFORM FROM public.ad WHERE id=root FOR UPDATE;
    IF FOUND AND (EXISTS (SELECT FROM public.ad_trade WHERE ad_id=root)) =
                 (EXISTS (SELECT FROM public.ad_auction WHERE ad_id=root))
    THEN RAISE EXCEPTION 'Expected exactly one subtype for ad %', root USING ERRCODE='23514';
    END IF;
    RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER ad_specialization AFTER INSERT OR UPDATE OF id ON public.ad
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION public.market_specialization();
CREATE FUNCTION public.market_fixed_parent() RETURNS trigger LANGUAGE plpgsql SET search_path = '' AS $$
BEGIN
    IF NEW.ad_id <> OLD.ad_id THEN
        RAISE EXCEPTION 'Cannot move ad subtype' USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END $$;
CREATE CONSTRAINT TRIGGER auction_specialization AFTER INSERT OR DELETE ON public.ad_auction
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION public.market_specialization();
CREATE CONSTRAINT TRIGGER trade_specialization AFTER INSERT OR DELETE ON public.ad_trade
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION public.market_specialization();
CREATE TRIGGER auction_fixed BEFORE UPDATE OF ad_id ON public.ad_auction
    FOR EACH ROW EXECUTE FUNCTION public.market_fixed_parent();
CREATE TRIGGER trade_fixed BEFORE UPDATE OF ad_id ON public.ad_trade
    FOR EACH ROW EXECUTE FUNCTION public.market_fixed_parent();

CREATE TABLE public.to_sell (
    ad_id bigint REFERENCES public.ad ON DELETE CASCADE,
    user_card_id bigint UNIQUE REFERENCES public.user_card ON DELETE RESTRICT,
    PRIMARY KEY (ad_id,user_card_id)
);
CREATE TABLE public.bid (
    id bigint GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    auction_id bigint NOT NULL REFERENCES public.ad_auction ON DELETE CASCADE,
    user_id uuid NOT NULL,
    amount bigint NOT NULL CHECK (amount > 0),
    created_at timestamptz NOT NULL DEFAULT now(),
    is_anonymous boolean NOT NULL,
    UNIQUE (auction_id,amount)
);
CREATE INDEX bid_participant ON public.bid(user_id,auction_id);

CREATE TABLE public.trade_offer (
    id bigint GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    ad_id bigint NOT NULL REFERENCES public.ad_trade ON DELETE CASCADE,
    user_id uuid NOT NULL,
    state_id bigint NOT NULL REFERENCES public.trade_offer_state,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now() CHECK (updated_at >= created_at),
    is_anonymous boolean NOT NULL,
    version bigint NOT NULL DEFAULT 1 CHECK (version > 0)
);
CREATE UNIQUE INDEX trade_offer_open ON public.trade_offer(ad_id,user_id) WHERE state_id IN (1,2);
CREATE INDEX trade_offer_decision ON public.trade_offer(ad_id,state_id,id);
CREATE INDEX trade_offer_author ON public.trade_offer(user_id,ad_id);
CREATE TABLE public.to_form (
    trade_offer_id bigint REFERENCES public.trade_offer ON DELETE CASCADE,
    user_card_id bigint REFERENCES public.user_card ON DELETE RESTRICT,
    PRIMARY KEY (trade_offer_id,user_card_id)
);
CREATE INDEX to_form_card ON public.to_form(user_card_id,trade_offer_id);

CREATE TABLE public.trade_wish (
    id bigint GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    ad_id bigint NOT NULL REFERENCES public.ad_trade ON DELETE CASCADE,
    player_card_id bigint NOT NULL REFERENCES public.player_card ON DELETE RESTRICT,
    quantity bigint NOT NULL CHECK (quantity > 0),
    is_foil boolean NOT NULL,
    is_prismatic boolean NOT NULL,
    is_full_art boolean NOT NULL,
    is_upgraded boolean NOT NULL,
    is_maxed boolean NOT NULL,
    UNIQUE (ad_id,player_card_id,is_foil,is_prismatic,is_full_art,is_upgraded,is_maxed)
);
CREATE TABLE public.favorite_ad (
    user_id uuid,
    ad_id bigint REFERENCES public.ad ON DELETE CASCADE,
    PRIMARY KEY (user_id,ad_id)
);
CREATE INDEX favorite_ad_count ON public.favorite_ad(ad_id);
CREATE TABLE public.auction_sale (
    id bigint GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    player_card_id bigint NOT NULL REFERENCES public.player_card ON DELETE RESTRICT,
    price bigint NOT NULL CHECK (price > 0),
    is_foil boolean NOT NULL,
    is_prismatic boolean NOT NULL,
    is_full_art boolean NOT NULL,
    is_upgraded boolean NOT NULL,
    is_maxed boolean NOT NULL,
    sold_at timestamptz NOT NULL
);
CREATE TABLE public.market_notification (
    id bigint GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    event_id uuid NOT NULL,
    user_id uuid NOT NULL,
    type_id bigint NOT NULL REFERENCES public.market_notification_type,
    created_at timestamptz NOT NULL DEFAULT now(),
    payload jsonb NOT NULL CHECK (jsonb_typeof(payload)='object'),
    UNIQUE (event_id,user_id)
);
CREATE INDEX market_notification_recipient ON public.market_notification(user_id,created_at,id);
CREATE INDEX market_notification_expiry ON public.market_notification(created_at);
CREATE TABLE public.market_command (
    user_id uuid,
    operation_id uuid,
    request_hash text NOT NULL CHECK (btrim(request_hash)<>''),
    result jsonb NOT NULL CHECK (jsonb_typeof(result)='object'),
    expires_at timestamptz NOT NULL,
    PRIMARY KEY (user_id,operation_id)
);
CREATE INDEX market_command_expiry ON public.market_command(expires_at);

CREATE FUNCTION public.market_destroy_card() RETURNS trigger LANGUAGE plpgsql SET search_path = '' AS $$
BEGIN
    IF OLD.is_locked OR EXISTS (SELECT FROM public.to_sell WHERE user_card_id=OLD.id)
    THEN RAISE EXCEPTION 'Locked or published card' USING ERRCODE='23514'; END IF;
    -- The state predicate is rechecked after a concurrent UPDATE. RESTRICT also
    -- protects against a new association or a still attached ACCEPTED offer.
    DELETE FROM public.trade_offer o USING public.to_form f
        WHERE f.user_card_id=OLD.id AND o.id=f.trade_offer_id AND o.state_id IN (1,3);
    IF EXISTS (SELECT FROM public.to_form WHERE user_card_id=OLD.id)
    THEN RAISE EXCEPTION 'Committed card' USING ERRCODE='23514'; END IF;
    RETURN OLD;
END $$;
CREATE TRIGGER market_destroy_card BEFORE DELETE ON public.user_card
    FOR EACH ROW EXECUTE FUNCTION public.market_destroy_card();

-- One transactional witness survives cleanup, including a return to zero.
-- No common write once the first activity has committed.
CREATE TABLE public.market_activity (started boolean PRIMARY KEY CHECK (started));
-- FK cascades run as the relation owner. The server only needs to append.
REVOKE UPDATE, DELETE, TRUNCATE, TRIGGER ON public.market_activity, public.user_card_owner FROM service_role;
REVOKE INSERT, UPDATE, DELETE, TRUNCATE, TRIGGER ON public.ad_state, public.trade_offer_state,
    public.market_notification_type FROM service_role;
CREATE FUNCTION public.market_mark_activity() RETURNS trigger LANGUAGE plpgsql SET search_path = '' AS $$
BEGIN
    IF NOT EXISTS (SELECT FROM public.market_activity) THEN
        INSERT INTO public.market_activity VALUES (true) ON CONFLICT DO NOTHING;
    END IF;
    RETURN NULL;
END $$;
CREATE TRIGGER market_gold_activity AFTER UPDATE OF locked_gold ON public.user_data
    FOR EACH ROW WHEN (OLD.locked_gold IS DISTINCT FROM NEW.locked_gold)
    EXECUTE FUNCTION public.market_mark_activity();
CREATE TRIGGER market_initial_gold AFTER INSERT ON public.user_data
    FOR EACH ROW WHEN (NEW.locked_gold <> 0) EXECUTE FUNCTION public.market_mark_activity();
CREATE TRIGGER market_card_activity AFTER UPDATE OF sale_available_at,is_locked ON public.user_card
    FOR EACH ROW WHEN (OLD.sale_available_at IS DISTINCT FROM NEW.sale_available_at
        OR OLD.is_locked IS DISTINCT FROM NEW.is_locked) EXECUTE FUNCTION public.market_mark_activity();

DO $$
DECLARE
    tbl text;
    seq regclass;
    fn regprocedure;
    client name;
BEGIN
    FOREACH tbl IN ARRAY ARRAY['user_card_owner','ad_state','trade_offer_state','market_notification_type',
        'ad','ad_auction','ad_trade','to_sell','bid','trade_offer','to_form','trade_wish','favorite_ad',
        'auction_sale','market_notification','market_command','market_activity'] LOOP
        EXECUTE format('ALTER TABLE public.%I ENABLE ROW LEVEL SECURITY',tbl);
        EXECUTE format('REVOKE ALL ON public.%I FROM PUBLIC, anon, authenticated',tbl);
        IF tbl IN ('ad','user_card_owner','auction_sale','market_notification','market_command') THEN
            EXECUTE format('CREATE TRIGGER market_activity AFTER INSERT OR UPDATE OR DELETE ON public.%I
                FOR EACH ROW EXECUTE FUNCTION public.market_mark_activity()',tbl);
        END IF;
        IF tbl IN ('ad','bid','trade_offer','trade_wish','auction_sale','market_notification') THEN
            seq := pg_get_serial_sequence('public.'||tbl,'id')::regclass;
            EXECUTE format('REVOKE ALL ON SEQUENCE %s FROM PUBLIC, anon, authenticated',seq);
            IF has_sequence_privilege('anon',seq,'USAGE,SELECT,UPDATE')
                OR has_sequence_privilege('authenticated',seq,'USAGE,SELECT,UPDATE')
            THEN RAISE EXCEPTION 'Inherited client access to %', seq; END IF;
        END IF;
        FOREACH client IN ARRAY ARRAY['anon','authenticated'] LOOP
            IF has_table_privilege(client,'public.'||tbl,'SELECT,INSERT,UPDATE,DELETE,TRUNCATE,TRIGGER,REFERENCES,MAINTAIN')
            THEN RAISE EXCEPTION 'Inherited client access to %',tbl; END IF;
        END LOOP;
    END LOOP;
    FOREACH fn IN ARRAY ARRAY['public.market_acquire()'::regprocedure,'public.market_destroy_card()',
        'public.market_specialization()','public.market_fixed_parent()','public.market_mark_activity()'] LOOP
        EXECUTE format('REVOKE ALL ON FUNCTION %s FROM PUBLIC, anon, authenticated',fn);
        IF has_function_privilege('anon',fn,'EXECUTE') OR has_function_privilege('authenticated',fn,'EXECUTE')
        THEN RAISE EXCEPTION 'Inherited client access to %',fn; END IF;
    END LOOP;
    FOREACH client IN ARRAY ARRAY['anon','authenticated'] LOOP
        IF has_function_privilege(client,'public.fuse_card(uuid,bigint,bigint,bigint[],bigint[],text)','EXECUTE')
            OR has_any_column_privilege(client,'public.user_data','UPDATE')
            OR has_any_column_privilege(client,'public.user_card','INSERT')
            OR has_table_privilege(client,'public.user_card','DELETE,TRUNCATE,TRIGGER')
            OR has_table_privilege(client,'public.user_data','DELETE,TRUNCATE,TRIGGER')
            OR EXISTS (SELECT FROM pg_attribute WHERE attrelid='public.user_card'::regclass
                AND attnum>0 AND NOT attisdropped AND has_column_privilege(client,attrelid,attnum,'UPDATE')
                    IS DISTINCT FROM (client='authenticated' AND attname='is_favorite'))
        THEN RAISE EXCEPTION 'Unsafe effective grants for %',client; END IF;
    END LOOP;
END $$;
COMMIT;
