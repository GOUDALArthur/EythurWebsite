package com.example.inazuma.service

import org.junit.Assume.assumeTrue
import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import java.sql.SQLException
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.*

class MarketPostgresTest {
    private val a = UUID(0, 1)
    private val b = UUID(0, 2)
    private val c = UUID(0, 3)
    private val name = "20261225154404_market.sql"
    private val up = File("migrations/$name").readText()
    private val down = File("rollback/$name").readText()
    private val team = File("migrations/20261221_teambuilder.sql").readText()
    private val fusion = File("migrations/20261223112526_fusion.sql").readText()
    private fun resource(part: String) = File("src/test/resources/market-$part.sql").readText()

    private fun Connection.sql(query: String) = createStatement().use { it.execute(query) }
    private fun Connection.value(query: String) = createStatement().use { st ->
        st.executeQuery(query).use { rows ->
            assertTrue(rows.next(), query)
            rows.getString(1)
        }
    }
    private fun Connection.verify(expr: String) = assertEquals("t", value("SELECT $expr"), expr)
    private fun Connection.reject(state: String, query: String, diagnostic: String = "") {
        val failure = assertFailsWith<SQLException>(query.take(120)) { sql(query) }
        assertEquals(state, failure.sqlState, failure.message)
        assertTrue(failure.message.orEmpty().contains(diagnostic), failure.message)
        sql("ROLLBACK")
    }

    private fun connect(url: String) = DriverManager.getConnection(url, "postgres", "").apply {
        sql("SET statement_timeout='30s'; SET lock_timeout='8s'")
    }

    internal fun database(active: Boolean = true, populated: Boolean = true, install: Boolean = true,
                         test: Connection.() -> Unit) {
        val port = System.getenv("INAZUMA_TEST_PG_PORT")?.toIntOrNull()
        assumeTrue("Requires disposable PostgreSQL", port != null)
        val url = "jdbc:postgresql://127.0.0.1:$port/"
        val db = "market_test_" + UUID.randomUUID().toString().replace("-", "")
        connect(url + "postgres").use { admin ->
            admin.verify("current_setting('cluster_name')='inazuma_market_disposable' AND inet_server_addr()='127.0.0.1'")
            admin.sql("CREATE DATABASE $db")
            try {
                connect(url + db).use {
                    it.prepareSchema(active)
                    if (populated) it.sql(resource("data"))
                    if (install) it.sql(up)
                    it.test()
                }
            } finally {
                admin.sql("DROP DATABASE $db WITH (FORCE)")
            }
        }
    }

    private fun Connection.prepareSchema(active: Boolean) {
        val fixture = resource("fixture")
        if (active) {
            // Share only the audited routine bodies and Unicode trim literal.
            fun routine(source: String) = "CREATE FUNCTION " +
                source.substringAfter("CREATE FUNCTION ").substringBefore("END $$;") + "END $$;"
            val title = team.substringAfter("ADD CONSTRAINT lineup_title_length ").substringBefore(";")
            sql(fixture.replace("/*required*/", "NOT NULL")
                .replace("/*favorite*/", ", is_favorite boolean NOT NULL DEFAULT false, CONSTRAINT lineup_title_length $title")
                .replace("/*slot*/", ", UNIQUE(lineup_id,coordinates_id)")
                .replace("/*cost*/", ", fusion_cost integer NOT NULL CHECK (fusion_cost>0)")
                .replace("is_full_art", "can_be_full_art")
                .replace("/*effects*/", """, is_foil boolean NOT NULL DEFAULT false,
                    is_prismatic boolean NOT NULL DEFAULT false, is_full_art boolean NOT NULL DEFAULT false"""))
            sql(resource("active").replace("/*detach*/",routine(team)).replace("/*fuse*/",routine(fusion)))
            sql("INSERT INTO card_rarity(id,label,rank,fusion_cost) SELECT i,'R'||i,i,(ARRAY[20,10,5,2,1])[i] FROM generate_series(1,5)i")
        } else {
            sql(fixture)
            sql("INSERT INTO card_rarity(id,label,rank) SELECT i,'R'||i,i FROM generate_series(1,5)i")
            sql(team)
            sql(fusion)
        }
    }

    private fun Connection.schema() = value(resource("schema"))

    @Test fun installationsAndCleanRollback() {
        val signatures = mutableSetOf<String>()
        for (active in listOf(false,true)) for (full in listOf(false,true)) database(active,full,false) {
            val original = schema()
            sql(up)
            val installed = schema()
            signatures += installed
            verify("(SELECT count(*) FROM user_card_owner)=${if (full) 6 else 0}")
            verify("NOT EXISTS (SELECT id,user_id,obtained_at FROM user_card EXCEPT TABLE user_card_owner)")
            verify("(SELECT string_agg(id||label,',' ORDER BY id) FROM ad_state)='1SCHEDULED,2ACTIVE,3AWAITING_DECISION'")
            verify("(SELECT string_agg(id||label,',' ORDER BY id) FROM trade_offer_state)='1PENDING,2VALIDATED,3REJECTED,4ACCEPTED'")
            verify("(SELECT string_agg(id||label,',' ORDER BY id) FROM market_notification_type)='1AUCTION_WON,2AUCTION_SOLD,3TRADE_COMPLETED,4AUCTION_UNSOLD'")
            sql("BEGIN; UPDATE user_data SET locked_gold=1; ROLLBACK")
            sql(down)
            assertEquals(original,schema())
            if (full) verify("(SELECT is_locked FROM user_card WHERE id=14)")
            sql(up)
            assertEquals(installed,schema())
        }
        assertEquals(1, signatures.size)
    }

    @Test fun atomicFailures() = database(install=false) {
        val original = schema()
        for ((change, reason) in listOf(
            "CREATE POLICY extra ON user_card USING(true)" to "Unexpected client policies",
            "DROP TRIGGER detach_lineup_card ON user_card" to "detach_lineup_card",
            "ALTER TABLE user_card ALTER COLUMN matches_played TYPE integer" to "user_card.matches_played",
            "UPDATE user_data SET gold=-1" to "Negative gold",
            "GRANT UPDATE(is_locked) ON user_card TO market_inherited" to "Unsafe effective grants",
            "ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT SELECT ON TABLES TO market_inherited" to "Inherited client access"
        )) {
            reject("P0001", "BEGIN; $change; " + up.substringAfter("BEGIN;"),reason)
            assertEquals(original,schema())
        }
        sql(up)
        verify("(SELECT gold=5000000000 FROM user_data)")
    }

    @Test fun balancesAndRollbackGuard() = database {
        verify("(SELECT (gold,token,badge,locked_gold)=(5000000000,71,9,0) FROM user_data)")
        verify("NOT EXISTS(SELECT FROM user_card WHERE sale_available_at IS NOT NULL)")
        val installed = schema()
        reject("23514","UPDATE user_data SET locked_gold=-1")
        reject("23514","UPDATE user_data SET locked_gold=5000000001")
        sql("UPDATE user_data SET locked_gold=gold")
        reject("23514","UPDATE user_data SET gold=gold-1")
        reject("P0001",down,"rollback refused")
        verify("(SELECT locked_gold=5000000000 FROM user_data)")
        sql("UPDATE user_data SET locked_gold=0")
        reject("P0001",down)
        assertEquals(installed,schema())
    }

    private fun Connection.client(user: UUID) =
        sql("SET ROLE authenticated; SET request.jwt.claim.sub='$user'")

    @Test fun effectiveRoles() = database {
        client(a)
        sql("UPDATE user_card SET is_favorite=true WHERE id=14")
        verify("(SELECT is_locked AND is_favorite FROM user_card WHERE id=14)")
        for (change in listOf("is_locked=false","sale_available_at=now()","user_id='$b'")) {
            reject("42501","UPDATE user_card SET $change WHERE id=14")
            reject("42501","UPDATE user_card SET is_favorite=false,$change WHERE id=14")
        }
        client(b)
        sql("UPDATE user_card SET is_favorite=false WHERE id=14")
        verify("NOT EXISTS(TABLE user_card)")
        reject("42501","INSERT INTO user_data(user_id,badge) VALUES ('$c',0)")
        reject("42501","INSERT INTO user_data(user_id,badge,gold,locked_gold) VALUES ('$b',0,1,1)")
        reject("42501","INSERT INTO user_data(user_id,badge,locked_gold) VALUES ('$b',0,1)")
        sql("INSERT INTO user_data(user_id,badge) VALUES ('$b',0)")
        verify("(SELECT locked_gold=0 AND gold=0 FROM user_data)")
        for (role in listOf("authenticated","anon")) {
            sql("SET ROLE $role")
            for (column in listOf("gold","locked_gold","token","badge"))
                reject("42501","UPDATE user_data SET $column=1")
            reject("42501","SELECT * FROM ad")
            reject("42501","INSERT INTO market_command DEFAULT VALUES")
            reject("42501","SELECT nextval('ad_id_seq')")
            reject("42501","SELECT market_acquire()")
            reject("42501","SELECT fuse_card('$a',10,5000000001,'{11}','{}','isFoil')")
            if (role=="anon") {
                reject("42501","UPDATE user_card SET is_favorite=false")
                reject("42501","INSERT INTO user_data(user_id,badge) VALUES ('$c',0)")
                verify("NOT EXISTS(TABLE user_data) AND NOT EXISTS(TABLE user_card)")
            }
        }
        sql("SET ROLE service_role")
        verify("(SELECT is_favorite AND is_locked AND user_id='$a' AND sale_available_at IS NULL FROM user_card WHERE id=14)")
        verify("(SELECT count(*)=2 AND sum(gold)=5000000000 AND sum(locked_gold)=0 FROM user_data)")
        sql("INSERT INTO user_card(user_id,player_card_id,is_locked,is_favorite) VALUES('$b',2,false,false)")
        verify("(SELECT acquired_at=obtained_at FROM user_card_owner o JOIN user_card u ON u.id=o.user_card_id AND u.user_id=o.user_id WHERE u.user_id='$b')")
        sql("UPDATE user_data SET locked_gold=123 WHERE user_id='$a'")
        sql("UPDATE user_card SET sale_available_at=now(),is_locked=true WHERE id=13")
        verify("(SELECT locked_gold=123 FROM user_data WHERE user_id='$a')")
        verify("(SELECT sale_available_at IS NOT NULL AND is_locked FROM user_card WHERE id=13)")
    }
    private fun ad(id: Int) = """INSERT INTO ad(id,user_id,state_id,begin_at,end_at,is_anonymous)
        VALUES($id,'$a',2,now(),now()+interval '1 hour',false)"""
    private fun Connection.ads() {
        sql("""BEGIN; ${ad(1)}; INSERT INTO ad_trade VALUES(1);
            ${ad(2)}; INSERT INTO ad_auction(ad_id,starting_price,reserve_price) VALUES(2,5,10);
            ${ad(3)}; INSERT INTO ad_trade VALUES(3); COMMIT""")
    }
    private fun offer(id: Int, state: Int, root: Int = 1) =
        "INSERT INTO trade_offer(id,ad_id,user_id,state_id,is_anonymous) VALUES ($id,$root,'$b',$state,false)"

    @Test fun ownersAndPlacements() = database {
        sql("SET ROLE service_role")
        ads()
        sql("${offer(1,3)}; INSERT INTO to_form VALUES(1,10)")
        sql("UPDATE user_card SET user_id=user_id WHERE id=10")
        verify("(SELECT count(*)=1 FROM user_card_owner WHERE user_card_id=10)")
        verify("(SELECT count(*)=5 FROM lineup_player)")
        sql("""UPDATE user_card SET user_id='$b',obtained_at='2026-03-01 00:00Z' WHERE id=10""")
        verify("(SELECT count(*)=2 FROM lineup WHERE NOT is_valid AND modified_at IS NOT NULL AND id IN (1,2))")
        verify("(SELECT is_valid AND modified_at IS NULL FROM lineup WHERE id=3)")
        verify("(SELECT count(*)=3 AND bool_and(card_id<>10) FROM lineup_player)")
        client(a)
        verify("NOT EXISTS(SELECT FROM technique_learnt WHERE user_card_id=10)")
        client(b)
        verify("(SELECT mastery_progress=31 FROM technique_learnt WHERE user_card_id=10)")
        sql("SET ROLE service_role")
        sql("UPDATE user_card SET user_id='$c',obtained_at='2026-04-01 00:00Z' WHERE id=10")
        sql("INSERT INTO lineup(id,title,is_valid,user_id) VALUES(4,'New',true,'$c'); INSERT INTO lineup_player VALUES(4,10,1)")
        reject("23505","BEGIN; UPDATE user_card SET user_id='$c' WHERE id=11; UPDATE user_card SET user_id='$a' WHERE id=10; COMMIT")
        verify("(SELECT user_id='$a' FROM user_card WHERE id=11)")
        verify("(SELECT is_valid AND modified_at IS NULL FROM lineup WHERE id=4)")
        verify("(SELECT count(*)=4 FROM lineup_player)")
        verify("(SELECT user_id='$c' AND is_prismatic AND matches_played=8 AND player_card_id=5000000001 FROM user_card WHERE id=10)")
        verify("""(SELECT array_agg(user_id ORDER BY acquired_at)=ARRAY['$a','$b','$c']::uuid[]
            AND array_agg(acquired_at ORDER BY acquired_at)=ARRAY['2026-02-01 00:00Z','2026-03-01 00:00Z','2026-04-01 00:00Z']::timestamptz[]
            FROM user_card_owner WHERE user_card_id=10)""")
        verify("EXISTS(SELECT FROM to_form WHERE user_card_id=10)")
        sql("RESET ROLE")
        reject("P0001",down)
    }

    @Test fun destructionAndFusion() = database {
        sql("SET ROLE service_role")
        ads()
        sql("""${offer(1,1)}; ${offer(2,3)}; ${offer(3,3)}; ${offer(4,2,3)};
            INSERT INTO to_form VALUES(1,11),(1,12),(2,11),(2,13),(3,10),(4,12);
            INSERT INTO to_sell VALUES(2,13)""")
        for (id in listOf(12,13,14)) reject("23514","DELETE FROM user_card WHERE id=$id")
        val fuse = "fuse_card('$a',10,5000000001,'{11}','{}','isFoil')"
        verify("NOT " + fuse.replace("{11}","{14}"))
        verify("(SELECT count(*)=4 FROM trade_offer)")
        sql("BEGIN")
        verify(fuse)
        verify("NOT EXISTS(SELECT FROM to_form WHERE trade_offer_id IN (1,2))")
        sql("ROLLBACK")
        verify("(SELECT count(*)=6 FROM to_form)")
        verify("(SELECT count(*)=5 FROM lineup_player)")
        verify("(SELECT count(*)=2 FROM technique_learnt)")
        verify("(SELECT count(*)=6 FROM user_card_owner)")
        verify("(SELECT NOT is_foil FROM user_card WHERE id=10)")
        verify(fuse)
        verify("(SELECT is_foil FROM user_card WHERE id=10)")
        verify("(SELECT count(*)=2 AND min(id)=3 FROM trade_offer)")
        verify("(SELECT count(*)=2 AND min(trade_offer_id)=3 FROM to_form)")
        verify("(SELECT count(*)=3 AND bool_and(card_id<>11) FROM lineup_player)")
        verify("(SELECT count(*)=2 FROM lineup WHERE NOT is_valid AND modified_at IS NOT NULL)")
        verify("(SELECT count(*)=1 AND min(user_card_id)=10 FROM technique_learnt)")
        verify("(SELECT count(*)=5 AND bool_and(user_card_id<>11) FROM user_card_owner)")
    }

    @Test fun specializationAndDates() = database {
        reject("23514","BEGIN; ${ad(1)}; COMMIT")
        reject("23514","BEGIN; ${ad(1)}; INSERT INTO ad_trade VALUES(1); INSERT INTO ad_auction VALUES(1,1,1); SET CONSTRAINTS ALL IMMEDIATE")
        ads()
        reject("23514","BEGIN; DELETE FROM ad_trade WHERE ad_id=1; COMMIT")
        reject("23514","BEGIN; DELETE FROM ad_auction; COMMIT")
        reject("23514","UPDATE ad_trade SET ad_id=2 WHERE ad_id=1")
        reject("23514","UPDATE ad_auction SET ad_id=1")
        reject("23503",offer(4,1,2))
        reject("23503","INSERT INTO bid VALUES(1,1,'$b',1,now(),false)")
        for (change in listOf("state_id=3","end_at=begin_at","decision_at=end_at+interval '1 hour'",
            "state_id=3,decision_at=end_at","version=0")) reject("23514","UPDATE ad SET $change")
        sql("UPDATE ad SET state_id=3,decision_at=end_at+interval '1 hour',version=version+1")
        verify("(SELECT auto_reject AND current_price IS NULL FROM ad_auction)")
        for (change in listOf("starting_price=0","reserve_price=4","current_price=1"))
            reject("23514","UPDATE ad_auction SET $change")
        sql("DELETE FROM ad")
        verify("NOT EXISTS(TABLE ad_trade) AND NOT EXISTS(TABLE ad_auction)")
        reject("P0001",down)
    }

    @Test fun setsAndCleanup() = database {
        sql("SET ROLE service_role")
        ads()
        sql("${offer(1,1)}; ${offer(2,3)}; ${offer(3,3)}; ${offer(4,1,3)}")
        reject("23505",offer(5,2))
        reject("23514","UPDATE trade_offer SET updated_at=created_at-interval '1 second'")
        sql("INSERT INTO to_form VALUES(1,10),(2,10),(4,10); INSERT INTO to_sell VALUES(1,11),(2,12)")
        reject("23505","INSERT INTO to_form VALUES(1,10)")
        reject("23505","INSERT INTO to_sell VALUES(3,11)")
        val wish = "INSERT INTO trade_wish VALUES(default,1,5000000001,1,false,false,false,false,false)"
        sql("""INSERT INTO trade_wish SELECT i,1,5000000001,1,false,false,false,i%2=0,i>6 FROM generate_series(5,8)i""")
        reject("23505",wish)
        reject("23514",wish.replace(",1,false",",0,false"))
        reject("23502",wish.replaceFirst("false","null"))
        sql("INSERT INTO favorite_ad VALUES('$b',1)")
        reject("23505","INSERT INTO favorite_ad VALUES('$b',1)")
        sql("INSERT INTO bid VALUES(1,2,'$b',10,now(),false)")
        reject("23505","INSERT INTO bid VALUES(2,2,'$c',10,now(),false)")
        sql("""UPDATE ad_auction SET current_price=10;
            UPDATE user_card SET user_id='$b',obtained_at=now(),sale_available_at=now()+interval '72 hours' WHERE id=12;
            INSERT INTO auction_sale SELECT 1,player_card_id,10,is_foil,is_prismatic,is_full_art,is_upgraded,is_maxed,now()
                FROM user_card WHERE id=12""")
        val notice = """INSERT INTO market_notification VALUES(default,'$c','$a',2,now(),'{"model":"5000000001","amount":"10"}')"""
        val command = """INSERT INTO market_command VALUES('$a','$b','hash','{"ok":true}',now()+interval '1 hour')"""
        sql("$notice; " + notice.replace("'$a',2","'$b',1") + "; $command; DELETE FROM ad")
        for (table in listOf("ad_trade","ad_auction","bid","trade_offer","to_sell","to_form","trade_wish","favorite_ad"))
            verify("NOT EXISTS(TABLE $table)")
        verify("(SELECT count(*)=2 FROM market_notification)")
        verify("(SELECT price=10 FROM auction_sale)")
        verify("(SELECT count(*)=7 FROM user_card_owner)")
        verify("(SELECT result->>'ok'='true' FROM market_command)")
        reject("23505",notice)
        reject("23505",command.replace("hash","different"))
        sql("RESET ROLE")
        reject("P0001",down)
        verify("(SELECT count(*)=2 FROM market_notification)")
    }

    // Observe the lock graph on the holding connection before releasing it.
    private fun Connection.race(first: String, second: String, commit: Boolean, conflict: Boolean = false) {
        connect(metaData.url).use { other ->
            val pid = other.value("SELECT pg_backend_pid()")
            val executor = Executors.newSingleThreadExecutor()
            try {
                sql("BEGIN; $first")
                val waiter = executor.submit<Unit> {
                    if (conflict) other.reject("23505","BEGIN; $second; COMMIT")
                    else other.sql("BEGIN; $second; COMMIT")
                }
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
                while (value("SELECT pg_backend_pid()=ANY(pg_blocking_pids($pid))") != "t") {
                    if (waiter.isDone) {
                        waiter.get()
                        fail("Second transaction did not wait")
                    }
                    assertTrue(System.nanoTime()<deadline,"No blocking edge")
                    Thread.sleep(10)
                }
                sql(if (commit) "COMMIT" else "ROLLBACK")
                waiter.get(12,TimeUnit.SECONDS)
            } finally {
                sql("ROLLBACK")
                executor.shutdownNow()
            }
        }
    }

    @Test fun concurrentUniqueness() = database {
        ads()
        for (commit in listOf(true,false)) {
            race("INSERT INTO to_sell VALUES(1,10)","INSERT INTO to_sell VALUES(3,10)",commit,commit)
            verify("(SELECT count(*)=1 AND min(ad_id)=${if(commit) 1 else 3} FROM to_sell)")
            race(offer(1,1),offer(2,2),commit,commit)
            verify("(SELECT count(*)=1 AND min(state_id)=${if(commit) 1 else 2} FROM trade_offer)")
            sql("DELETE FROM trade_offer; DELETE FROM to_sell")
        }
    }

    @Test fun concurrentBackfill() {
        fun card(id: Int) = """INSERT INTO user_card(id,user_id,player_card_id,is_favorite,is_locked)
            VALUES($id,'$b',5000000001,false,false)"""
        for (commit in listOf(true,false)) database(install=false) {
            race(card(20),up.substringAfter("BEGIN;").substringBeforeLast("COMMIT;"),commit)
            verify("(SELECT count(*)=${if(commit) 7 else 6} FROM user_card_owner)")
            sql(down)
            race(up.substringAfter("BEGIN;").substringBeforeLast("COMMIT;"),card(21),commit)
            if (!commit) {
                verify("to_regclass('user_card_owner') IS NULL")
                sql(up)
            }
            verify("(SELECT count(*)=1 FROM user_card_owner WHERE user_card_id=21 AND user_id='$b')")
            verify("NOT EXISTS(SELECT id,user_id,obtained_at FROM user_card EXCEPT TABLE user_card_owner)")
        }
    }

    @Test fun plans() = database {
        sql(resource("volume"))
        for (query in resource("plans").split(';').filter { it.isNotBlank() }) {
            createStatement().use { st ->
                st.executeQuery("EXPLAIN (ANALYZE, BUFFERS) $query").use { rows ->
                    println(query.trim())
                    while (rows.next()) println(rows.getString(1))
                }
            }
        }
    }
    @Test fun privateObjectsAndIndependentRollbackGuards() = database {
        val tables = listOf("ad_state","trade_offer_state","market_notification_type","ad","ad_trade",
            "ad_auction","bid","trade_offer","to_sell","to_form","trade_wish","favorite_ad","user_card_owner",
            "auction_sale","market_notification","market_command","market_activity")
        for (table in tables) {
            verify("(SELECT relrowsecurity FROM pg_class WHERE oid='$table'::regclass)")
            for (role in listOf("anon","authenticated")) {
                verify("NOT has_table_privilege('$role','$table','SELECT,INSERT,UPDATE,DELETE,TRUNCATE,TRIGGER,REFERENCES,MAINTAIN')")
                sql("SET ROLE $role")
                reject("42501","TABLE $table")
                sql("RESET ROLE")
            }
        }
        sql("SET ROLE service_role")
        reject("42501","DELETE FROM user_card_owner")
        reject("42501","DELETE FROM market_activity")
        reject("42501","UPDATE ad_state SET label='other'")
        sql("RESET ROLE")
        val initial = schema()
        for (change in listOf(
            "UPDATE user_card SET is_locked=false WHERE id=14",
            "UPDATE user_card SET sale_available_at=now() WHERE id=13",
            "UPDATE user_card SET user_id='$c',obtained_at=now() WHERE id=10",
            "INSERT INTO auction_sale VALUES(1,5000000001,10,false,false,false,false,false,now())",
            """INSERT INTO market_notification VALUES(default,'$c','$a',2,now(),'{"model":"5000000001"}')""",
            "INSERT INTO market_command VALUES('$a','$b','hash','{}',now())"
        )) {
            reject("P0001","BEGIN; $change; " + down.substringAfter("BEGIN;"),"rollback refused")
            assertEquals(initial,schema())
            verify("NOT EXISTS(TABLE market_activity)")
        }
        sql(down)
    }
}
