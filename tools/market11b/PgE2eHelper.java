import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

public class PgE2eHelper {
    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            System.err.println("Usage: PgE2eHelper <cmd> <port> [args...]");
            System.exit(2);
        }
        String cmd = args[0];
        int port = Integer.parseInt(args[1]);
        if ((port != 55432 && port != 55434) || !args[2].equals("bench_auth") || !args[3].equals("bench_tcg"))
            throw new IllegalArgumentException("Unexpected target");
        try (Connection check = DriverManager.getConnection("jdbc:postgresql://127.0.0.1:" + port + "/postgres", "postgres", "");
             Statement q = check.createStatement();
             ResultSet r = q.executeQuery("""
                SELECT current_setting('data_directory'), system_identifier::text, current_setting('cluster_name'),
                host(inet_server_addr()),inet_server_port(),current_user,current_database(),
                (SELECT string_agg(datname,',' ORDER BY datname) FROM pg_database),
                (SELECT string_agg(rolname,',' ORDER BY rolname) FROM pg_roles WHERE rolname !~ '^pg_')
                FROM pg_control_system()
             """)) {
            boolean fresh = cmd.equals("setup");
            Path data = Path.of(System.getenv("BENCH_DATA"));
            if (!r.next() || !Files.isSameFile(data, Path.of(r.getString(1))) ||
                !r.getString(2).equals(System.getenv("BENCH_ID")) ||
                !"inazuma_market_disposable".equals(r.getString(3)) || !"127.0.0.1".equals(r.getString(4)) ||
                port != r.getInt(5) || !"postgres".equals(r.getString(6)) || !"postgres".equals(r.getString(7)) ||
                !(fresh ? "postgres,template0,template1" : "bench_auth,bench_tcg,postgres,template0,template1").equals(r.getString(8)) ||
                !(fresh ? "postgres" : "anon,authenticated,market_inherited,postgres,service_role").equals(r.getString(9)))
                throw new IllegalStateException("Unsafe cluster");
            if (fresh || cmd.equals("verify")) System.out.printf("verified data=%s cluster=%s id=%s host=%s port=%s role=%s db=%s bases=%s roles=%s%n",
                data.getParent().getFileName()+"/data",r.getString(3),r.getString(2),r.getString(4),r.getString(5),
                r.getString(6),r.getString(7),r.getString(8),r.getString(9));
        }
        switch (cmd) {
            case "setup" -> setup(port, ".", args[2], args[3]);
            case "sessions" -> sessions(port, args[2], args[3]);
            case "price" -> bumpPrice(port, args[3], Long.parseLong(args[4]), Long.parseLong(args[5]), !args[5].equals("55"));
            case "verify" -> System.out.println("cluster verified");
            case "snapshot" -> snapshot(port, args[3]);
            default -> throw new IllegalArgumentException("Unknown cmd: " + cmd);
        }
    }

    private static void setup(int port, String repoRoot, String authDb, String tcgDb) throws Exception {
        String adminUrl = "jdbc:postgresql://127.0.0.1:" + port + "/postgres";
        try (Connection admin = DriverManager.getConnection(adminUrl, "postgres", "");
             Statement st = admin.createStatement()) {
            try (ResultSet rs = st.executeQuery(
                "SELECT current_setting('cluster_name'), host(inet_server_addr()), inet_server_port(), current_setting('ssl'), current_setting('server_version')"
            )) {
                rs.next();
                String cluster = rs.getString(1);
                String addr = rs.getString(2);
                int srvPort = rs.getInt(3);
                if (!"inazuma_market_disposable".equals(cluster) || !"127.0.0.1".equals(addr) || srvPort != port) {
                    throw new IllegalStateException("Unexpected PG cluster: " + cluster + " @ " + addr + ":" + srvPort);
                }
                System.out.println("E2E_PG_VERIFIED=" + cluster + "|" + addr + "|" + srvPort + "|ssl=" + rs.getString(4) + "|v=" + rs.getString(5));
            }
            st.execute("""
                DO $$
                BEGIN
                    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'anon') THEN CREATE ROLE anon NOLOGIN; END IF;
                    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'authenticated') THEN CREATE ROLE authenticated NOLOGIN; END IF;
                    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'service_role') THEN CREATE ROLE service_role NOLOGIN BYPASSRLS; END IF;
                    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'market_inherited') THEN CREATE ROLE market_inherited NOLOGIN; END IF;
                    GRANT market_inherited TO authenticated;
                END $$;
            """);
            st.execute("CREATE DATABASE " + authDb);
            st.execute("CREATE DATABASE " + tcgDb);
        }

        String userAlpha = "44444444-4444-4444-8444-000000000001";
        String userBeta = "44444444-4444-4444-8444-000000000002";

        try (Connection authConn = DriverManager.getConnection("jdbc:postgresql://127.0.0.1:" + port + "/" + authDb, "postgres", "");
             Statement st = authConn.createStatement()) {
            st.execute("""
                CREATE TABLE role (id bigserial PRIMARY KEY, name varchar(255) UNIQUE NOT NULL);
                CREATE TABLE profile (id uuid PRIMARY KEY, email varchar(255), username varchar(255));
                CREATE TABLE profile_role (profile_id uuid REFERENCES profile(id), role_id bigint REFERENCES role(id), PRIMARY KEY (profile_id, role_id));
                INSERT INTO role(id, name) VALUES (1, 'USER');
                INSERT INTO profile(id, email, username) VALUES
                    ('44444444-4444-4444-8444-000000000001', 'alpha@local.invalid', 'AlphaE2E'),
                    ('44444444-4444-4444-8444-000000000002', 'beta@local.invalid', 'BetaE2E');
                INSERT INTO profile_role(profile_id, role_id) VALUES
                    ('44444444-4444-4444-8444-000000000001', 1),
                    ('44444444-4444-4444-8444-000000000002', 1);
            """);
        }

        Path inazumaDir = Path.of(repoRoot, "backend-root", "inazuma-tcg");
        String fixtureSql = Files.readString(inazumaDir.resolve("src/test/resources/market-fixture.sql"));
        String dataSql = Files.readString(inazumaDir.resolve("src/test/resources/market-data.sql"));
        String coreSql = Files.readString(inazumaDir.resolve("src/test/resources/core.sql"));
        String teamSql = Files.readString(inazumaDir.resolve("migrations/20261221_teambuilder.sql"));
        String fusionSql = Files.readString(inazumaDir.resolve("migrations/20261223112526_fusion.sql"));
        String marketSql = Files.readString(inazumaDir.resolve("migrations/20261225154404_market.sql"));

        try (Connection tcgConn = DriverManager.getConnection("jdbc:postgresql://127.0.0.1:" + port + "/" + tcgDb, "postgres", "");
             Statement st = tcgConn.createStatement()) {
            st.execute(fixtureSql);
            st.execute("INSERT INTO card_rarity(id,label,rank) SELECT i,'R'||i,i FROM generate_series(1,5) i");
            st.execute(teamSql);
            st.execute(fusionSql);
            st.execute(dataSql);
            st.execute(marketSql);
            st.execute(Files.readString(inazumaDir.resolve("src/test/resources/technique-11b.sql")));
            st.execute(coreSql);
            st.execute(Files.readString(inazumaDir.resolve("migrations/20261229120000_technique_stock.sql")));
            st.execute(Files.readString(inazumaDir.resolve("migrations/20261230120000_market_techniques_12c.sql")));
            st.execute(Files.readString(inazumaDir.resolve("migrations/20261230150000_market_settlement_scope_12c.sql")));
            // Extra catalog tables used by Inazuma views/stores
            st.execute("""
                CREATE TABLE IF NOT EXISTS element(id bigint PRIMARY KEY, label text NOT NULL, image_url text NOT NULL);
                CREATE TABLE IF NOT EXISTS technique_type(id bigint PRIMARY KEY, label text NOT NULL, image_url text NOT NULL);
                CREATE TABLE IF NOT EXISTS booster_cooldown(id int PRIMARY KEY, cooldown int NOT NULL);
                CREATE TABLE IF NOT EXISTS booster_group(id int PRIMARY KEY, label text NOT NULL, is_displayed boolean NOT NULL, is_on_the_bill boolean NOT NULL, is_on_home boolean NOT NULL);
                INSERT INTO element(id, label, image_url) VALUES (1, 'Feu', '/images/inz-tcg/tokens/training-token.png') ON CONFLICT DO NOTHING;
                INSERT INTO technique_type(id, label, image_url) VALUES (1, 'Tir', '/images/inz-tcg/tokens/training-token.png') ON CONFLICT DO NOTHING;
                INSERT INTO booster_cooldown(id, cooldown) VALUES (1, 0) ON CONFLICT DO NOTHING;
                INSERT INTO booster_group(id, label, is_displayed, is_on_the_bill, is_on_home) VALUES (1, 'Raimon', true, true, true) ON CONFLICT DO NOTHING;

                DELETE FROM ad;
                DELETE FROM lineup_player;
                DELETE FROM lineup;
                DELETE FROM technique_learnt;
                UPDATE user_card SET is_locked = false;
                DELETE FROM user_card_owner;
                DELETE FROM user_card;
                DELETE FROM user_data;

                INSERT INTO player_card(id, title, image_url, is_available, can_be_full_art, rarity_id, expansion_id, player_id) VALUES
                    (201, 'Gardien Local 11B', '/images/inz-tcg/cards/le_roi_des_gardiens_fullart.png', true, true, 5, 1, 1),
                    (202, 'Tornade Locale 11B', '/images/inz-tcg/cards/l_attaquant_de_feu_fullart.jpg', true, true, 4, 1, 1),
                    (203, 'Meneur Local 11B', '/images/inz-tcg/cards/le_capitaine_fullart.jpg', true, false, 3, 1, 1)
                ON CONFLICT (id) DO NOTHING;

                INSERT INTO inventory_technique(user_id,card_id,quantity_obtained,quantity_held,quantity_bound)
                VALUES ('44444444-4444-4444-8444-000000000002',1,2,2,1);
                UPDATE technique_card SET image_url='/images/inz-tcg/cards/l_attaquant_de_feu_fullart.jpg';
                -- Seed ONLY Beta (existing profile = 777 golds) and 3 free cards for Beta to publish live auctions!
                -- Leave Alpha WITHOUT user_data to verify first entry = 2000 golds!
                INSERT INTO public.user_data(user_id, gold, locked_gold, token, badge, created_at)
                VALUES ('44444444-4444-4444-8444-000000000002', 777, 0, 2, 1, '2026-06-01T10:00:00Z');

                INSERT INTO public.user_card(id, user_id, player_card_id, matches_played, is_favorite, is_locked, is_foil, is_prismatic, is_full_art, is_upgraded, is_maxed) VALUES
                    (301, '44444444-4444-4444-8444-000000000002', 201, 2, false, false, false, false, false, false, false),
                    (302, '44444444-4444-4444-8444-000000000002', 202, 3, false, false, false, false, false, false, false),
                    (303, '44444444-4444-4444-8444-000000000002', 203, 4, false, false, false, false, false, false, false);
            """);
        }
        System.out.println("E2E_DBS_READY=" + authDb + "," + tcgDb + "|alpha=" + userAlpha + "|beta=" + userBeta);
    }

    private static void sessions(int port, String authDb, String tcgDb) throws Exception {
        try (Connection c = DriverManager.getConnection("jdbc:postgresql://127.0.0.1:" + port + "/postgres", "postgres", "");
             PreparedStatement ps = c.prepareStatement(
                 "SELECT datname, application_name, pid, state FROM pg_stat_activity WHERE datname IN (?, ?) ORDER BY datname, application_name, pid"
             )) {
            ps.setString(1, authDb);
            ps.setString(2, tcgDb);
            List<String> rows = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    rows.add("{\"db\":\"" + rs.getString(1) + "\",\"app\":\"" + rs.getString(2) + "\",\"pid\":" + rs.getInt(3) + ",\"state\":\"" + rs.getString(4) + "\"}");
                }
            }
            System.out.println("[" + String.join(",", rows) + "]");
        }
    }

    private static void bumpPrice(int port, String tcgDb, long adId, long newPrice, boolean emitNotify) throws Exception {
        try (Connection c = DriverManager.getConnection("jdbc:postgresql://127.0.0.1:" + port + "/" + tcgDb, "postgres", "");
             Connection admin = DriverManager.getConnection("jdbc:postgresql://127.0.0.1:" + port + "/postgres", "postgres", "");
             Statement gate = admin.createStatement();
             Statement st = c.createStatement()) {
            int oldPid = 0;
            if (!emitNotify) {
                gate.execute("ALTER DATABASE bench_tcg ALLOW_CONNECTIONS false");
            }
            long committed;
            try {
                if (!emitNotify) {
                    try (ResultSet r = st.executeQuery("SELECT pid,pg_terminate_backend(pid,5000) FROM pg_stat_activity WHERE datname=current_database() AND application_name='bench-relay'")) {
                        if (!r.next() || !r.getBoolean(2)) throw new IllegalStateException("No relay");
                        oldPid = r.getInt(1);
                        if (r.next()) throw new IllegalStateException("Multiple relays");
                    }
                }
                c.setAutoCommit(false);
                long newVersion;
                try (ResultSet rs = st.executeQuery(
                    "UPDATE public.ad SET version = version + 1 WHERE id = " + adId + " RETURNING version"
                )) {
                    rs.next();
                    newVersion = rs.getLong(1);
                }
                if (st.executeUpdate("UPDATE public.ad_auction SET current_price = " + newPrice + " WHERE ad_id = " + adId) != 1) throw new IllegalStateException();
                String batchId = java.util.UUID.randomUUID().toString();
                if (emitNotify) {
                    String payload = "{\"batchId\":\"" + batchId + "\",\"origin\":\"external-pg-b4\",\"emittedAt\":\"" + java.time.Instant.now() + "\",\"items\":[{\"seq\":1,\"k\":\"ad.updated\",\"s\":\"P\",\"a\":\"" + adId + "\",\"t\":\"AUCTION\",\"v\":\"" + newVersion + "\",\"st\":\"ACTIVE\"}]}";
                    try (PreparedStatement ps = c.prepareStatement("SELECT pg_notify('inazuma_market_events', ?)")) {
                        ps.setString(1, payload);
                        ps.executeQuery().close();
                    }
                }
                c.commit();
                committed = System.currentTimeMillis();
                c.setAutoCommit(true);
            } finally {
                if (!emitNotify) gate.execute("ALTER DATABASE bench_tcg ALLOW_CONNECTIONS true");
            }
            System.out.println("{\"oldPid\":" + oldPid + ",\"committed\":" + committed + ",\"released\":" + System.currentTimeMillis() + ",\"price\":" + newPrice + ",\"notify\":" + emitNotify + "}");

        }
    }

    private static void snapshot(int port, String tcgDb) throws Exception {
        try (Connection c = DriverManager.getConnection("jdbc:postgresql://127.0.0.1:" + port + "/" + tcgDb, "postgres", "");
             Statement st = c.createStatement()) {
            List<String> profiles = new ArrayList<>();
            try (ResultSet rs = st.executeQuery("SELECT user_id::text, gold, locked_gold, token, badge FROM public.user_data ORDER BY user_id")) {
                while (rs.next()) {
                    profiles.add("{\"userId\":\"" + rs.getString(1) + "\",\"gold\":" + rs.getLong(2) + ",\"lockedGold\":" + rs.getLong(3) + ",\"token\":" + rs.getLong(4) + ",\"badge\":" + rs.getLong(5) + "}");
                }
            }
            long ads;
            try (ResultSet rs = st.executeQuery("SELECT count(*) FROM public.ad")) { rs.next(); ads = rs.getLong(1); }
            System.out.println("{\"profiles\":[" + String.join(",", profiles) + "],\"adCount\":" + ads + "}");
        }
    }
}
