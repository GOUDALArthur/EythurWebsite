package com.example.inazuma.service

import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.ConnectException
import java.net.Socket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.sql.Connection
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.*

/**
 * Lot 10B · B2 · Reprise réelle après interruption du serveur (deux processus JVM OS distincts
 * sur la même base PostgreSQL 17 jetable, zéro requête client sur le processus redémarré).
 */
internal class MarketRestartRecoveryTest : MarketScenario() {
    private val fifth = UUID(0, 5)
    private val prettyJson = Json { prettyPrint = true }

    private data class ChildServer(
        val process: Process,
        val pid: Long,
        val port: Int,
        val dbIdentity: String,
        val clockIso: String,
        val startupHandler: String,
        val pollMs: Long,
        val logs: CopyOnWriteArrayList<String>,
        private val readerThread: Thread
    ) {
        fun stopAndVerifyClosed() {
            process.destroy()
            val exited = process.waitFor(10, TimeUnit.SECONDS)
            if (!exited) {
                process.destroyForcibly()
                process.waitFor(5, TimeUnit.SECONDS)
            }
            assertFalse(process.isAlive, "Child process PID=$pid must be stopped")
            readerThread.join(2000)
            // Confirm TCP port is actually closed
            val until = System.currentTimeMillis() + 3000
            var closed = false
            while (System.currentTimeMillis() < until) {
                try {
                    Socket("127.0.0.1", port).use { }
                    Thread.sleep(50)
                } catch (_: ConnectException) {
                    closed = true
                    break
                } catch (_: Exception) {
                    closed = true
                    break
                }
            }
            assertTrue(closed, "Port $port of stopped PID=$pid must no longer accept connections")
        }
    }

    private fun launchChildServer(
        role: String,
        dbUrl: String,
        clockIso: String,
        jwtSecret: String,
        allowClockStep: Boolean
    ): ChildServer {
        val javaBin = File(System.getProperty("java.home"), "bin/java" + if (System.getProperty("os.name").lowercase().contains("win")) ".exe" else "").absolutePath
        val classpath = System.getProperty("java.class.path")
        val pb = ProcessBuilder(javaBin, "-cp", classpath, "com.example.inazuma.service.MarketRestartProcessMainKt")
        pb.environment()["MARKET_RESTART_ROLE"] = role
        pb.environment()["MARKET_RESTART_DB_URL"] = dbUrl
        pb.environment()["MARKET_RESTART_DB_USER"] = "postgres"
        pb.environment()["MARKET_RESTART_DB_PASS"] = ""
        pb.environment()["MARKET_RESTART_CLOCK_ISO"] = clockIso
        pb.environment()["MARKET_RESTART_JWT_SECRET"] = jwtSecret
        pb.environment()["MARKET_RESTART_ALLOW_CLOCK_STEP"] = allowClockStep.toString()
        pb.redirectErrorStream(true)

        val proc = pb.start()
        val logs = CopyOnWriteArrayList<String>()
        val readyLatch = CountDownLatch(1)
        val parsed = java.util.concurrent.ConcurrentHashMap<String, String>()

        val reader = Thread {
            BufferedReader(InputStreamReader(proc.inputStream, Charsets.UTF_8)).use { br ->
                while (true) {
                    val line = br.readLine() ?: break
                    logs += line
                    for (prefix in listOf(
                        "RESTART_PROC_PID=",
                        "RESTART_PROC_PORT=",
                        "RESTART_PROC_DB=",
                        "RESTART_PROC_CLOCK=",
                        "RESTART_PROC_POLL_MS=",
                        "RESTART_PROC_STARTUP_HANDLER="
                    )) {
                        if (line.startsWith(prefix)) {
                            parsed[prefix.removeSuffix("=")] = line.removePrefix(prefix)
                        }
                    }
                    if (line == "RESTART_PROC_READY=true") {
                        readyLatch.countDown()
                    }
                }
            }
        }
        reader.isDaemon = true
        reader.start()

        val ready = readyLatch.await(20, TimeUnit.SECONDS)
        if (!ready) {
            proc.destroyForcibly()
            fail("Child server ($role) failed to start. Logs:\n${logs.joinToString("\n")}")
        }
        return ChildServer(
            process = proc,
            pid = parsed["RESTART_PROC_PID"]!!.toLong(),
            port = parsed["RESTART_PROC_PORT"]!!.toInt(),
            dbIdentity = parsed["RESTART_PROC_DB"]!!,
            clockIso = parsed["RESTART_PROC_CLOCK"]!!,
            startupHandler = parsed["RESTART_PROC_STARTUP_HANDLER"]!!,
            pollMs = parsed["RESTART_PROC_POLL_MS"]!!.toLong(),
            logs = logs,
            readerThread = reader
        )
    }

    private fun Connection.snapshotJson(label: String): JsonObject = buildJsonObject {
        put("label", label)
        fun rowsOf(q: String): JsonArray = buildJsonArray {
            createStatement().use { st ->
                st.executeQuery(q).use { rs ->
                    val md = rs.metaData
                    while (rs.next()) {
                        add(buildJsonObject {
                            for (i in 1..md.columnCount) {
                                val k = md.getColumnLabel(i)
                                val v = rs.getObject(i)
                                when (v) {
                                    null -> put(k, JsonNull)
                                    is Boolean -> put(k, v)
                                    is Number -> put(k, v.toLong())
                                    else -> put(k, v.toString())
                                }
                            }
                        })
                    }
                }
            }
        }
        fun who(col: String) =
            "CASE $col WHEN '$a'::uuid THEN 'A' WHEN '$b'::uuid THEN 'B' WHEN '$c'::uuid THEN 'C' WHEN '$d'::uuid THEN 'D' WHEN '$fifth'::uuid THEN 'E' ELSE 'OTHER' END"

        put("user_data", rowsOf("SELECT ${who("user_id")} AS account, gold, locked_gold, token, badge FROM user_data ORDER BY account"))
        put("user_card", rowsOf("SELECT id, ${who("user_id")} AS owner, player_card_id, matches_played, is_favorite, is_locked, obtained_at, sale_available_at FROM user_card ORDER BY id"))
        put("user_card_owner", rowsOf("SELECT user_card_id, ${who("user_id")} AS owner, acquired_at FROM user_card_owner ORDER BY user_card_id, acquired_at, owner"))
        put("ad", rowsOf("SELECT id, ${who("user_id")} AS seller, state_id, begin_at, end_at, decision_at, version FROM ad ORDER BY id"))
        put("ad_auction", rowsOf("SELECT ad_id, starting_price, reserve_price, current_price, auto_reject FROM ad_auction ORDER BY ad_id"))
        put("ad_trade", rowsOf("SELECT ad_id FROM ad_trade ORDER BY ad_id"))
        put("to_sell", rowsOf("SELECT ad_id, user_card_id FROM to_sell ORDER BY ad_id, user_card_id"))
        put("bid", rowsOf("SELECT id, auction_id, ${who("user_id")} AS bidder, amount FROM bid ORDER BY id"))
        put("trade_offer", rowsOf("SELECT id, ad_id, ${who("user_id")} AS author, state_id, version FROM trade_offer ORDER BY id"))
        put("to_form", rowsOf("SELECT trade_offer_id, user_card_id FROM to_form ORDER BY trade_offer_id, user_card_id"))
        put("lineup", rowsOf("SELECT id, ${who("user_id")} AS owner, title, is_valid FROM lineup ORDER BY id"))
        put("lineup_player", rowsOf("SELECT lineup_id, card_id FROM lineup_player ORDER BY lineup_id, card_id"))
        put("auction_sale", rowsOf("SELECT id, player_card_id, price, is_foil, is_prismatic, is_full_art, is_upgraded, is_maxed, sold_at FROM auction_sale ORDER BY id"))
        put("market_notification", rowsOf("SELECT id, ${who("user_id")} AS recipient, type_id, created_at, payload::text AS payload FROM market_notification ORDER BY id"))
    }

    @Test fun b2RealProcessRestartRecoveryAcrossAllDeadlines() = MarketPostgresTest().database {
        sql(File("src/test/resources/technique-11b.sql").readText())
        sql(File("src/test/resources/core.sql").readText())
        sql(File("migrations/20261229120000_technique_stock.sql").readText())
        sql(File("migrations/20261230120000_market_techniques_12c.sql").readText())
        sql(File("migrations/20261230150000_market_settlement_scope_12c.sql").readText())
        sql("""
            DELETE FROM ad;
            DELETE FROM lineup_player;
            DELETE FROM lineup;
            DELETE FROM technique_learnt;
            UPDATE user_card SET is_locked=false;
            DELETE FROM user_card_owner;
            DELETE FROM user_card;
            DELETE FROM market_notification;
            DELETE FROM auction_sale;

            INSERT INTO user_data(user_id, gold, locked_gold, token, badge) VALUES
                ('$d', 8000, 0, 10, 0),
                ('$fifth', 7000, 0, 10, 0)
            ON CONFLICT (user_id) DO UPDATE SET gold=EXCLUDED.gold, locked_gold=0;
            UPDATE user_data SET gold=5000, locked_gold=0 WHERE user_id='$a';
            UPDATE user_data SET gold=10000, locked_gold=0 WHERE user_id='$b';
            UPDATE user_data SET gold=6000, locked_gold=0 WHERE user_id='$c';

            -- Distinct models for readability
            INSERT INTO player_card(id, title, image_url, is_available, can_be_full_art, rarity_id, expansion_id, player_id) VALUES
                (101, 'Modele 101', '/img/101.png', true, true, 1, 1, 1),
                (102, 'Modele 102', '/img/102.png', true, false, 1, 1, 1),
                (103, 'Modele 103', '/img/103.png', true, false, 1, 1, 1),
                (104, 'Modele 104', '/img/104.png', true, false, 1, 1, 1),
                (105, 'Modele 105', '/img/105.png', true, false, 1, 1, 1)
            ON CONFLICT (id) DO NOTHING;

            -- Distinct exemplars:
            -- Seller A: #100 (Ad 1), #101 (Ad 2), #102 (Ad 3), #103 (Ad 4), #104 (Ad 5)
            -- Buyer/Offeror B: #140 (Ad 4 validated), #141 (Ad 5 validated -> auto-accepted at decision_at)
            -- Witness C: #30 (untouched, in valid lineup #7)
            -- Participant D: #150 (Ad 4 validated), #151 (Ad 5 validated then withdrawn during decision)
            -- Participant E: #160 (Ad 4 pending)
            INSERT INTO user_card(id, user_id, player_card_id, matches_played, is_favorite, is_locked, obtained_at, is_foil, is_prismatic, is_full_art, is_upgraded, is_maxed) VALUES
                (100, '$a', 101, 7, true,  false, '2026-12-20T10:00:00Z', true,  false, true,  true,  false),
                (101, '$a', 102, 2, false, false, '2026-12-20T10:01:00Z', false, true,  false, false, false),
                (102, '$a', 103, 3, false, false, '2026-12-20T10:02:00Z', false, false, false, true,  false),
                (103, '$a', 104, 4, false, false, '2026-12-20T10:03:00Z', false, false, false, false, false),
                (104, '$a', 105, 5, true,  false, '2026-12-20T10:04:00Z', true,  true,  false, false, false),
                (140, '$b', 101, 1, false, false, '2026-12-21T10:00:00Z', false, false, false, false, false),
                (141, '$b', 102, 6, true,  false, '2026-12-21T10:01:00Z', false, false, false, true,  false),
                (30,  '$c', 103, 9, true,  false, '2026-12-19T10:00:00Z', false, false, false, true,  false),
                (150, '$d', 104, 2, false, false, '2026-12-21T10:02:00Z', false, false, false, false, false),
                (151, '$d', 105, 3, false, false, '2026-12-21T10:03:00Z', false, false, false, false, false),
                (160, '$fifth', 101, 1, false, false, '2026-12-21T10:04:00Z', false, false, false, false, false);

            INSERT INTO technique_learnt(user_card_id, technique_id, mastery_level, mastery_progress) VALUES
                (100, 1, 2, 5),
                (104, 1, 1, 3),
                (141, 1, 2, 1);

            INSERT INTO lineup(id, title, is_valid, user_id) VALUES
                (5, 'Equipe A Sold', true, '$a'),
                (6, 'Equipe A Trade', true, '$a'),
                (7, 'Equipe C Witness', true, '$c'),
                (8, 'Equipe B Trade', true, '$b');
            INSERT INTO lineup_player(lineup_id, card_id, coordinates_id) VALUES
                (5, 100, 1),
                (6, 104, 1),
                (7, 30,  1),
                (8, 141, 1);
        """)

        val dbUrl = metaData.url + "?options=-c%20role=service_role"
        val jwtSecret = "b2-restart-synthetic-" + UUID.randomUUID().toString()
        val algorithm = Algorithm.HMAC256(jwtSecret)
        val http = HttpClient.newHttpClient()

        val t0Iso = "2026-12-25T17:30:00Z"
        val tPreStopIso = "2026-12-25T18:05:00Z" // Past 30m end_at (18:00), before 60m end_at (18:30) & 30m decision_at (18:30)
        val tRestartIso = "2026-12-25T20:00:00Z" // Well past ALL end_at (18:30) AND ALL decision_at (18:30, 19:30)!
        val expectedCooldownAtRestart = Instant.parse(tRestartIso) + rules.cooldown

        val snapT0 = snapshotJson("B2_T0_INITIAL")

        // === PROCESS 1: Start real OS JVM #1 and prepare all 5 ads through REAL HTTP business routes ===
        val proc1 = launchChildServer("proc1", dbUrl, t0Iso, jwtSecret, allowClockStep = true)
        val snapBeforeStop: JsonObject
        try {
            fun callP1(actor: UUID, method: String, path: String, body: String? = null): JsonObject {
                val bld = HttpRequest.newBuilder(URI("http://127.0.0.1:${proc1.port}/api/inazuma/market/$path"))
                    .header("Authorization", "Bearer " + JWT.create().withSubject(actor.toString()).sign(algorithm))
                if (method == "POST") bld.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body ?: "{}"))
                else bld.GET()
                val resp = http.send(bld.build(), HttpResponse.BodyHandlers.ofString())
                assertEquals(200, resp.statusCode(), "P1 $method $path -> ${resp.body()}")
                return Json.parseToJsonElement(resp.body()).jsonObject
            }
            fun op(actor: UUID) = callP1(actor, "POST", "operations", "{}")["operationId"]!!.jsonPrimitive.content

            // Ad 1 (Auction, #100): reserve=50, 60m (end=18:30), B bids 60 (>= reserve) -> crosses end_at offline -> SOLD
            callP1(a, "POST", "auctions", """{"operationId":"${op(a)}","cards":["100"],"startingPrice":"10","reservePrice":"50","durationMinutes":60,"anonymous":false,"autoReject":true}""")
            callP1(b, "POST", "auctions/1/bids", """{"operationId":"${op(b)}","version":"1","amount":"60","anonymous":false}""")

            // Ad 2 (Auction, #101): reserve=100, autoReject=false, 30m (end=18:00, decision=18:30), B bids 40 (< reserve) -> enters decision BEFORE stop -> crosses decision_at offline -> UNSOLD
            callP1(a, "POST", "auctions", """{"operationId":"${op(a)}","cards":["101"],"startingPrice":"10","reservePrice":"100","durationMinutes":30,"anonymous":false,"autoReject":false}""")
            callP1(b, "POST", "auctions/2/bids", """{"operationId":"${op(b)}","version":"1","amount":"40","anonymous":false}""")

            // Ad 3 (Auction, #102): reserve=100, autoReject=false, 60m (end=18:30, theoretical decision=19:30), D bids 30 (< reserve) -> crosses BOTH end_at & decision_at offline -> UNSOLD (no new decision window!)
            callP1(a, "POST", "auctions", """{"operationId":"${op(a)}","cards":["102"],"startingPrice":"10","reservePrice":"100","durationMinutes":60,"anonymous":false,"autoReject":false}""")
            callP1(d, "POST", "auctions/3/bids", """{"operationId":"${op(d)}","version":"1","amount":"30","anonymous":false}""")

            // Ad 4 (Trade, #103): 60m (end=18:30, theoretical decision=19:30), 2 validated offers (B=#140, D=#150) + 1 pending offer (E=#160) -> crosses BOTH deadlines offline -> NO TRADE, all unlocked!
            callP1(a, "POST", "trades", """{"operationId":"${op(a)}","cards":["103"],"durationMinutes":60,"anonymous":false}""")
            callP1(b, "POST", "trades/4/offers", """{"operationId":"${op(b)}","version":"1","cards":["140"],"anonymous":false}""")
            callP1(d, "POST", "trades/4/offers", """{"operationId":"${op(d)}","version":"2","cards":["150"],"anonymous":false}""")
            callP1(fifth, "POST", "trades/4/offers", """{"operationId":"${op(fifth)}","version":"3","cards":["160"],"anonymous":false}""")
            callP1(a, "POST", "trades/4/offers/1/validate", """{"operationId":"${op(a)}","version":"4","offerVersion":"1"}""")
            callP1(a, "POST", "trades/4/offers/2/validate", """{"operationId":"${op(a)}","version":"5","offerVersion":"1"}""")

            // Ad 5 (Trade, #104): 30m (end=18:00, decision=18:30), 2 validated offers (B=#141, D=#151) -> enters decision BEFORE stop, D withdraws leaving B alone -> crosses decision_at offline -> AUTO-ACCEPTED!
            callP1(a, "POST", "trades", """{"operationId":"${op(a)}","cards":["104"],"durationMinutes":30,"anonymous":false}""")
            callP1(b, "POST", "trades/5/offers", """{"operationId":"${op(b)}","version":"1","cards":["141"],"anonymous":false}""")
            callP1(d, "POST", "trades/5/offers", """{"operationId":"${op(d)}","version":"2","cards":["151"],"anonymous":false}""")
            callP1(a, "POST", "trades/5/offers/4/validate", """{"operationId":"${op(a)}","version":"3","offerVersion":"1"}""")
            callP1(a, "POST", "trades/5/offers/5/validate", """{"operationId":"${op(a)}","version":"4","offerVersion":"1"}""")

            // Advance Process 1 clock to 18:05:00Z so Process 1's own autonomous deadlines.start() loop moves Ad 2 & Ad 5 into AWAITING_DECISION BEFORE shutdown!
            val stepReq = HttpRequest.newBuilder(URI("http://127.0.0.1:${proc1.port}/internal/clock"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("""{"iso":"$tPreStopIso"}""")).build()
            assertEquals(200, http.send(stepReq, HttpResponse.BodyHandlers.ofString()).statusCode())

            val waitDecisionUntil = System.currentTimeMillis() + 8000
            while (System.currentTimeMillis() < waitDecisionUntil) {
                val ready = createStatement().use { st ->
                    st.executeQuery("SELECT count(*)=2 FROM ad WHERE id IN (2,5) AND state_id=3").use { it.next() && it.getBoolean(1) }
                }
                if (ready) break
                Thread.sleep(100)
            }
            verify("(SELECT count(*)=2 FROM ad WHERE id IN (2,5) AND state_id=3 AND decision_at='2026-12-25T18:30:00Z'::timestamptz)")
            verify("(SELECT count(*)=3 FROM ad WHERE id IN (1,3,4) AND state_id=2 AND end_at='2026-12-25T18:30:00Z'::timestamptz)")

            // On Ad 5 (already in AWAITING_DECISION), D withdraws offer #5 -> Ad 5 stays AWAITING_DECISION with sole validated offer #4 (B, #141)
            val ad5Ver = createStatement().use { st ->
                st.executeQuery("SELECT version FROM ad WHERE id=5").use { assertTrue(it.next()); it.getLong(1) }
            }
            val off5Ver = createStatement().use { st ->
                st.executeQuery("SELECT version FROM trade_offer WHERE id=5").use { assertTrue(it.next()); it.getLong(1) }
            }
            callP1(d, "POST", "trades/5/offers/5/withdraw", """{"operationId":"${op(d)}","version":"$ad5Ver","offerVersion":"$off5Ver"}""")
            verify("(SELECT state_id=3 AND decision_at='2026-12-25T18:30:00Z'::timestamptz FROM ad WHERE id=5)")
            verify("(SELECT count(*)=1 FROM trade_offer WHERE ad_id=5 AND state_id=2 AND user_id='$b')")

            snapBeforeStop = snapshotJson("B2_T1_BEFORE_SHUTDOWN")
            println("B2_PROC1_STOPPING pid=${proc1.pid} port=${proc1.port} db=[${proc1.dbIdentity}] clock=$tPreStopIso ads=5")
        } finally {
            proc1.stopAndVerifyClosed()
        }

        // Confirm after Process 1 stopped that ALL 5 ads are still open in PostgreSQL (zero premature closure)
        verify("(SELECT count(*)=5 FROM ad) AND NOT EXISTS(TABLE auction_sale) AND NOT EXISTS(TABLE market_notification)")
        println("B2_PROC1_STOPPED pid=${proc1.pid} port=${proc1.port} confirmedClosed=true")

        // === PROCESS 2: Start BRAND NEW OS JVM #2 on the EXACT SAME preserved DB with clock at 20:00:00Z ===
        // STRICT RULE: ZERO HTTP CLIENT REQUESTS sent to Process 2!
        val proc2 = launchChildServer("proc2", dbUrl, tRestartIso, jwtSecret, allowClockStep = false)
        val snapAfterCatchup: JsonObject
        val snapAfterExtraSweeps: JsonObject
        try {
            assertNotEquals(proc1.pid, proc2.pid, "Restarted server MUST have a distinct OS PID")
            assertEquals(proc1.dbIdentity, proc2.dbIdentity, "Restarted server MUST connect to the exact same local PostgreSQL database")
            println("B2_PROC2_STARTED pid=${proc2.pid} port=${proc2.port} db=[${proc2.dbIdentity}] clock=${proc2.clockIso} handler=[${proc2.startupHandler}] pollMs=${proc2.pollMs}")

            // Wait passively (polling PostgreSQL directly via JDBC, ZERO HTTP request to proc2!) for autonomous catch-up
            val tStartWait = System.nanoTime()
            val catchupDeadline = System.currentTimeMillis() + 15_000L
            while (System.currentTimeMillis() < catchupDeadline) {
                val remaining = createStatement().use { st ->
                    st.executeQuery("SELECT count(*) FROM ad").use { it.next(); it.getLong(1) }
                }
                if (remaining == 0L) break
                Thread.sleep(100)
            }
            val catchupMs = (System.nanoTime() - tStartWait) / 1_000_000L
            snapAfterCatchup = snapshotJson("B2_T2_AFTER_RESTART_CATCHUP")
            println("B2_PROC2_CATCHUP_DONE elapsedMs=$catchupMs clientRequestsSent=0")

            // Assert EVERY contract invariant on the catch-up state:
            // 1) Zero ads left — NO new decision window computed from restart time (20:00:00Z)!
            verify("NOT EXISTS(TABLE ad) AND NOT EXISTS(TABLE ad_auction) AND NOT EXISTS(TABLE ad_trade) AND NOT EXISTS(TABLE to_sell) AND NOT EXISTS(TABLE bid) AND NOT EXISTS(TABLE trade_offer) AND NOT EXISTS(TABLE to_form)")

            // 2) Exactly ONE auction_sale row (Ad 1: model 101, price 60, exact cosmetics, sold_at=20:00:00Z), ZERO for Ads 2-5!
            verify("""(SELECT count(*)=1 FROM auction_sale)
                AND EXISTS(SELECT FROM auction_sale WHERE player_card_id=101 AND price=60
                    AND is_foil AND NOT is_prismatic AND is_full_art AND is_upgraded AND NOT is_maxed
                    AND sold_at='$tRestartIso'::timestamptz)""")

            // 3) Balances: A=5060/0, B=9940/0 (40 released without debit!), D=8000/0 (30 released!), E=7000/0, Witness C=6000/0
            verify("(SELECT gold=5060 AND locked_gold=0 FROM user_data WHERE user_id='$a')")
            verify("(SELECT gold=9940 AND locked_gold=0 FROM user_data WHERE user_id='$b')")
            verify("(SELECT gold=6000 AND locked_gold=0 FROM user_data WHERE user_id='$c')")
            verify("(SELECT gold=8000 AND locked_gold=0 FROM user_data WHERE user_id='$d')")
            verify("(SELECT gold=7000 AND locked_gold=0 FROM user_data WHERE user_id='$fifth')")

            // 4) Cards, owners, locks (ALL unlocked!), cooldowns, history, techniques & lineups:
            verify("(SELECT bool_and(NOT is_locked) FROM user_card)")
            // Ad 1 (#100): sold A -> B, 72h cooldown, history=2, lineup #5 invalidated
            verify("""(SELECT user_id='$b' AND NOT is_favorite AND matches_played=7 AND sale_available_at='$expectedCooldownAtRestart'::timestamptz FROM user_card WHERE id=100)
                AND (SELECT count(*)=2 FROM user_card_owner WHERE user_card_id=100 AND user_id IN ('$a','$b'))
                AND (SELECT count(*)=1 FROM technique_learnt WHERE user_card_id=100 AND mastery_level=2 AND mastery_progress=5)
                AND NOT EXISTS(SELECT FROM lineup_player WHERE lineup_id=5) AND (SELECT NOT is_valid FROM lineup WHERE id=5)""")
            // Ad 2 (#101, already in decision -> expired unsold): stays A, 72h cooldown
            verify("(SELECT user_id='$a' AND sale_available_at='$expectedCooldownAtRestart'::timestamptz FROM user_card WHERE id=101)")
            // Ad 3 (#102, crossed BOTH end_at & decision_at offline -> unsold): stays A, 72h cooldown
            verify("(SELECT user_id='$a' AND sale_available_at='$expectedCooldownAtRestart'::timestamptz FROM user_card WHERE id=102)")
            // Ad 4 (#103, trade crossed BOTH deadlines with 2 validated + 1 pending -> no trade): seller A gets 72h cooldown; offerors #140(B), #150(D), #160(E) stay with owners, NO cooldown!
            verify("""(SELECT user_id='$a' AND sale_available_at='$expectedCooldownAtRestart'::timestamptz FROM user_card WHERE id=103)
                AND (SELECT user_id='$b' AND sale_available_at IS NULL FROM user_card WHERE id=140)
                AND (SELECT user_id='$d' AND sale_available_at IS NULL FROM user_card WHERE id=150)
                AND (SELECT user_id='$fifth' AND sale_available_at IS NULL FROM user_card WHERE id=160)""")
            // Ad 5 (#104 <-> #141, sole remaining validated offer in decision -> auto-accepted!): bidirectional transfer + 72h cooldown both sides + lineups #6 & #8 invalidated; D's withdrawn #151 untouched
            verify("""(SELECT user_id='$b' AND NOT is_favorite AND sale_available_at='$expectedCooldownAtRestart'::timestamptz FROM user_card WHERE id=104)
                AND (SELECT user_id='$a' AND NOT is_favorite AND sale_available_at='$expectedCooldownAtRestart'::timestamptz FROM user_card WHERE id=141)
                AND (SELECT count(*)=2 FROM user_card_owner WHERE user_card_id=104 AND user_id IN ('$a','$b'))
                AND (SELECT count(*)=2 FROM user_card_owner WHERE user_card_id=141 AND user_id IN ('$b','$a'))
                AND NOT EXISTS(SELECT FROM lineup_player WHERE lineup_id IN (6,8))
                AND (SELECT bool_and(NOT is_valid) FROM lineup WHERE id IN (6,8))
                AND (SELECT user_id='$d' AND sale_available_at IS NULL FROM user_card WHERE id=151)""")
            // Witness C untouched!
            verify("""(SELECT user_id='$c' AND is_favorite AND matches_played=9 AND sale_available_at IS NULL FROM user_card WHERE id=30)
                AND EXISTS(SELECT FROM lineup_player WHERE lineup_id=7 AND card_id=30)
                AND (SELECT is_valid FROM lineup WHERE id=7)""")

            // 5) Notices: exact 8 rows (Ad 1 SOLD/WON, Ad 2 UNSOLD A/B, Ad 3 UNSOLD A/D, Ad 5 TRADE_COMPLETED A/B; 0 for Ad 4; 0 for Witness C!)
            verify("(SELECT count(*)=8 FROM market_notification)")
            verify("(SELECT count(*)=1 FROM market_notification WHERE user_id='$a' AND type_id=2)") // AUCTION_SOLD
            verify("(SELECT count(*)=1 FROM market_notification WHERE user_id='$b' AND type_id=1)") // AUCTION_WON
            verify("(SELECT count(*)=2 FROM market_notification WHERE user_id='$a' AND type_id=4 AND payload->>'role'='SELLER')") // Ad 2 & Ad 3
            verify("(SELECT count(*)=1 FROM market_notification WHERE user_id='$b' AND type_id=4 AND payload->>'role'='BUYER')") // Ad 2
            verify("(SELECT count(*)=1 FROM market_notification WHERE user_id='$d' AND type_id=4 AND payload->>'role'='BUYER')") // Ad 3
            verify("(SELECT count(*)=1 FROM market_notification WHERE user_id='$a' AND type_id=3)") // Ad 5 TRADE_COMPLETED
            verify("(SELECT count(*)=1 FROM market_notification WHERE user_id='$b' AND type_id=3)") // Ad 5 TRADE_COMPLETED
            verify("NOT EXISTS(SELECT FROM market_notification WHERE user_id='$c')")
            verify("NOT EXISTS(SELECT FROM market_notification WHERE user_id='$fifth')")

            // 6) Wait for at least 2 subsequent automatic sweep cycles (pollMs=1000 -> wait 2600ms) -> PROVE IDEMPOTENCY!
            Thread.sleep(proc2.pollMs * 2 + 600L)
            snapAfterExtraSweeps = snapshotJson("B2_T3_AFTER_SUBSEQUENT_SWEEPS")
            assertEquals(snapAfterCatchup["auction_sale"], snapAfterExtraSweeps["auction_sale"])
            assertEquals(snapAfterCatchup["market_notification"], snapAfterExtraSweeps["market_notification"])
            assertEquals(snapAfterCatchup["user_data"], snapAfterExtraSweeps["user_data"])
            assertEquals(snapAfterCatchup["user_card"], snapAfterExtraSweeps["user_card"])
            assertEquals(snapAfterCatchup["user_card_owner"], snapAfterExtraSweeps["user_card_owner"])
            println("B2_IDEMPOTENCY_AFTER_SUBSEQUENT_SWEEPS=OK")

            // Persist raw proof artifact if MARKET_LOT10B_OUT_DIR is set
            val outDir = System.getenv("MARKET_LOT10B_OUT_DIR")
            if (!outDir.isNullOrBlank()) {
                val b2Dir = File(outDir, "b2-restart")
                b2Dir.mkdirs()
                val proof = buildJsonObject {
                    put("proc1", buildJsonObject {
                        put("pid", proc1.pid)
                        put("port", proc1.port)
                        put("dbIdentity", proc1.dbIdentity)
                        put("startClock", proc1.clockIso)
                        put("preStopClock", tPreStopIso)
                        put("startupHandler", proc1.startupHandler)
                        put("pollMs", proc1.pollMs)
                    })
                    put("proc2", buildJsonObject {
                        put("pid", proc2.pid)
                        put("port", proc2.port)
                        put("dbIdentity", proc2.dbIdentity)
                        put("restartClock", proc2.clockIso)
                        put("startupHandler", proc2.startupHandler)
                        put("pollMs", proc2.pollMs)
                        put("clientRequestsSent", 0)
                        put("catchupElapsedMs", catchupMs)
                    })
                    put("theoreticalDeadlines", buildJsonObject {
                        put("ad1_auction_reserve_reached", "end_at=2026-12-25T18:30:00Z")
                        put("ad2_auction_under_reserve_already_decision", "end_at=2026-12-25T18:00:00Z, decision_at=2026-12-25T18:30:00Z")
                        put("ad3_auction_under_reserve_crosses_both", "end_at=2026-12-25T18:30:00Z, decision_at=2026-12-25T19:30:00Z")
                        put("ad4_trade_2val_1pend_crosses_both", "end_at=2026-12-25T18:30:00Z, decision_at=2026-12-25T19:30:00Z")
                        put("ad5_trade_1val_already_decision", "end_at=2026-12-25T18:00:00Z, decision_at=2026-12-25T18:30:00Z")
                    })
                    put("snapshots", buildJsonObject {
                        put("t0_initial", snapT0)
                        put("t1_before_shutdown", snapBeforeStop)
                        put("t2_after_restart_catchup", snapAfterCatchup)
                        put("t3_after_subsequent_sweeps", snapAfterExtraSweeps)
                    })
                    putJsonArray("proc1Logs") { proc1.logs.forEach { add(it) } }
                    putJsonArray("proc2Logs") { proc2.logs.forEach { add(it) } }
                }
                File(b2Dir, "b2-restart-proof.json").writeText(prettyJson.encodeToString(proof))
            }
        } finally {
            proc2.stopAndVerifyClosed()
        }
    }
}
