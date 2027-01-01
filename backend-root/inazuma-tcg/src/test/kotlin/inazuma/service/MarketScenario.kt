package com.example.inazuma.service

import com.example.inazuma.database.InazumaDatabaseFactory
import com.example.inazuma.repository.*
import com.zaxxer.hikari.HikariDataSource
import java.io.File
import java.sql.Connection
import java.time.Instant
import java.util.UUID
import java.util.concurrent.*
import kotlin.test.*

internal abstract class MarketScenario {
    protected val a = UUID(0, 1)
    protected val b = UUID(0, 2)
    protected val c = UUID(0, 3)
    protected val d = UUID(0, 4)
    protected val start = Instant.parse("2026-12-25T17:30:00Z")
    @Volatile protected var time = start
    protected val clock = { time }
    protected val rules = MarketRules(io.ktor.server.config.HoconApplicationConfig(
        com.typesafe.config.ConfigFactory.parseResources("market.conf").getConfig("inazuma.market")))
    protected val users = UserRepository()
    protected val notices = MarketNotifications(rules, clock)
    protected val deadlines = MarketDeadlines(rules, notices, clock)
    protected val commands = MarketCommands(rules, clock)
    protected val engine = AuctionService(rules, users, deadlines, notices, commands, clock)
    protected val detail = AuctionDetail(rules, deadlines, { emptyMap() }, clock)
    protected lateinit var pool: HikariDataSource
    protected fun key() = commands.issue(time)
    protected fun request(card: Long = 10, reserve: Long = 90, auto: Boolean = true) =
        Publication(listOf(card), 5, reserve, 30, autoReject = auto)
    protected fun publish(card: Long = 10, reserve: Long = 90, auto: Boolean = true) =
        engine.publish(a, key(), request(card, reserve, auto))
    protected fun bid(actor: UUID = b, id: Long = 1, version: Long = 1, amount: Long = 30,
                    anonymous: Boolean = false, operation: UUID = key()) =
        engine.bid(actor, operation, id, version, amount, anonymous)
    protected fun decide(action: AuctionAction, version: Long, id: Long = 1, operation: UUID = key()) =
        engine.decide(a, operation, id, version, action)
    protected fun rejected(code: String, task: () -> Unit) =
        assertEquals(code, assertFailsWith<MarketConflict> { task() }.code)

    protected fun Connection.sql(s: String) = createStatement().use { it.execute(s) }
    protected fun Connection.verify(s: String) = createStatement().use { st ->
        st.executeQuery("SELECT $s").use { assertTrue(it.next() && it.getBoolean(1), s) }
    }
    protected fun Connection.balances() = verify("""NOT EXISTS(SELECT FROM user_data u WHERE locked_gold<>(
        SELECT coalesce(sum(amount),0) FROM bid JOIN ad_auction ON auction_id=ad_id
        AND amount=current_price WHERE bid.user_id=u.user_id))""")

    protected fun scenario(block: Connection.() -> Unit) = MarketPostgresTest().database {
        sql(File("src/test/resources/technique-11b.sql").readText())
        sql(File("src/test/resources/core.sql").readText())
        sql(File("migrations/20261229120000_technique_stock.sql").readText())
        sql(File("migrations/20261230120000_market_techniques_12c.sql").readText())
        sql(File("migrations/20261230150000_market_settlement_scope_12c.sql").readText())
        sql("""DELETE FROM ad; UPDATE user_card SET is_locked=false WHERE id IN (21,22);
            INSERT INTO user_data(user_id,gold,badge) VALUES('$d',1000,0);
            UPDATE user_data SET gold=1000 WHERE user_id<>'$a'""")
        InazumaDatabaseFactory.init(metaData.url + "?options=-c%20role=service_role", "postgres", "").use {
            pool = it
            assertEquals(3, pool.maximumPoolSize)
            marketWrite { assertEquals("service_role", query("SELECT current_user") { row -> row.getString(1) }.single()) }
            block()
            balances()
        }
    }

    // Hold both entry points until every worker has reached PostgreSQL.
    protected fun Connection.race(vararg tasks: () -> Unit, beforeRelease: () -> Unit = {}) {
        val executor = Executors.newFixedThreadPool(tasks.size)
        sql("""BEGIN; SELECT pg_advisory_xact_lock(20261225,2);
            SELECT pg_advisory_xact_lock(hashtextextended('$a',0));
            SELECT pg_advisory_xact_lock(hashtextextended('$b',0))""")
        try {
            val futures = tasks.map { executor.submit<Unit> { it() } }
            val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(6)
            createStatement().use { st ->
                while (!st.executeQuery("""SELECT count(DISTINCT pid)=${tasks.size} FROM pg_locks WHERE NOT granted
                    AND locktype='advisory' AND database=(SELECT oid FROM pg_database WHERE datname=current_database())""")
                        .use { it.next() && it.getBoolean(1) }) {
                    futures.filter { it.isDone }.forEach { it.get() }
                    assertTrue(System.nanoTime() < until)
                    Thread.sleep(5)
                }
            }
            beforeRelease()
            sql("COMMIT")
            futures.forEach { it.get(15, TimeUnit.SECONDS) }
        } finally {
            sql("ROLLBACK")
            executor.shutdownNow()
        }
    }

    protected fun smallWorker(): MarketDeadlines {
        val config = com.typesafe.config.ConfigFactory.parseString("batch=1")
            .withFallback(com.typesafe.config.ConfigFactory.parseResources("market.conf").getConfig("inazuma.market"))
        val small = MarketRules(io.ktor.server.config.HoconApplicationConfig(config))
        return MarketDeadlines(small, notices, clock).also { AuctionService(small,users,it,notices,commands,clock) }
    }

    protected fun Connection.blockFirst() {
        sql("""CREATE FUNCTION block_first() RETURNS trigger LANGUAGE plpgsql AS $$
            BEGIN IF OLD.id=1 THEN RAISE EXCEPTION 'synthetic'; END IF; RETURN OLD; END $$;
            CREATE TRIGGER block_first BEFORE DELETE ON ad FOR EACH ROW EXECUTE FUNCTION block_first()""")
    }

}
