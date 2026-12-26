-- OID-independent, including column grants and privilege-bearing functions.
WITH objects AS (SELECT * FROM pg_class WHERE relnamespace='public'::regnamespace),
definitions AS (
    SELECT concat_ws('|',relname,relkind,relrowsecurity,relacl::text) AS line FROM objects
    UNION ALL SELECT concat_ws('|',relname,attname,row_number() OVER (PARTITION BY attrelid ORDER BY attnum),atttypid::regtype,attnotnull,attidentity,
        attacl::text,pg_get_expr(adbin,adrelid)) FROM objects JOIN pg_attribute ON attrelid=oid
        LEFT JOIN pg_attrdef ON adrelid=attrelid AND adnum=attnum WHERE attnum>0 AND NOT attisdropped AND relkind='r'
    UNION ALL SELECT concat_ws('|',conrelid::regclass,conname,pg_get_constraintdef(oid)) FROM pg_constraint
        WHERE connamespace='public'::regnamespace
    UNION ALL SELECT indexdef FROM pg_indexes WHERE schemaname='public'
    UNION ALL SELECT p::text FROM pg_policies p WHERE schemaname='public'
    UNION ALL SELECT pg_get_triggerdef(oid) FROM pg_trigger WHERE NOT tgisinternal AND tgrelid IN (SELECT oid FROM objects)
    UNION ALL SELECT pg_get_functiondef(oid)||coalesce(proacl::text,'') FROM pg_proc WHERE pronamespace='public'::regnamespace
)
SELECT string_agg(line,E'\n' ORDER BY line) FROM definitions;
