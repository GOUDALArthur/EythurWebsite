package com.example.inazuma.service

import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import com.example.inazuma.controller.auctionRoutes
import com.example.inazuma.controller.inazumaUserRoutes
import com.example.inazuma.controller.lineupRoutes
import com.example.inazuma.controller.marketQueryRoutes
import com.example.inazuma.controller.marketRealtimeRoutes
import com.example.inazuma.controller.tradeRoutes
import com.example.inazuma.controller.userCardRoutes
import com.example.inazuma.repository.*
import com.example.inazuma.service.TradeAction.*
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.*
import io.ktor.server.application.*
import io.ktor.server.auth.*
import io.ktor.server.auth.jwt.*
import io.ktor.server.config.HoconApplicationConfig
import io.ktor.server.engine.*
import io.ktor.server.netty.*
import io.ktor.server.plugins.contentnegotiation.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.sql.Connection
import java.time.Duration
import java.time.Instant
import java.util.Date
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.*

internal class MarketRealtimeTest : MarketScenario() {
    private val fifth = UUID(0, 5)
    private val names = mapOf(a to "Alpha", b to "Beta", c to "Gamma", d to "Delta", fifth to "Epsilon")
    private val trade = TradeService(rules, deadlines, notices, commands, clock)
    private val tradeDetail = TradeDetail(rules, deadlines, { ids -> names.filterKeys { it in ids } }, clock)
    private val auctionDetail = AuctionDetail(rules, deadlines, { ids -> names.filterKeys { it in ids } }, clock)
    private val snapshotStore = MarketSnapshotStore(ttl = Duration.ofMinutes(5), maxSnapshots = 32, maxIdsPerSnapshot = 5000)
    private val query = MarketQueryService(rules, deadlines, commands, snapshotStore, clock)
    private val lineups = LineupService(6, clock)

    private fun rtScenario(block: Connection.() -> Unit) = scenario {
        snapshotStore.clear()
        sql("""
            INSERT INTO user_data(user_id, gold, badge) VALUES ('$fifth', 5000, 0);
            INSERT INTO expansion(id, name) VALUES (2, 'Chrono'), (3, 'Galaxy');
            INSERT INTO "position"(id, label, pitch_zone_id) VALUES (2, 'MIL', 1), (3, 'DEF', 1), (4, 'GAR', 1);
            INSERT INTO player(id, name, element_id) VALUES (2, 'Mark Evans', 2), (3, 'Axel Blaze', 1), (4, 'Jude Sharp', 3);
            INSERT INTO player_variant(id, nickname, player_id, position_id, second_position_id)
                VALUES (2, 'Capitaine', 2, 4, 3), (3, 'Attaquant de Feu', 3, 1, 2), (4, 'Stratege', 4, 2, 3);
            INSERT INTO team(id, name, logo, is_real) VALUES (2, 'Raimon', NULL, true), (3, 'Inazuma Japon', NULL, true);
            INSERT INTO player_card(id, title, image_url, is_available, can_be_full_art, rarity_id, expansion_id, player_id) VALUES
                (101, 'Gardien Legendaire', '/images/inz-tcg/cards/le_roi_des_gardiens_fullart.png', true, true, 5, 1, 2),
                (102, 'Tornade de Feu', '/images/inz-tcg/cards/l_attaquant_de_feu_fullart.jpg', true, true, 4, 2, 3),
                (103, 'Meneur de Genie', '/images/inz-tcg/cards/le_capitaine_fullart.jpg', true, false, 3, 3, 4),
                (104, 'Ouragan', '/images/inz-tcg/cards/meneur_de_genie_fullart.jpg', true, false, 2, 2, 2),
                (105, 'Modele Absent', '/images/inz-tcg/cards/l_ouragan_fullart.jpg', true, false, 2, 1, 3);
            INSERT INTO card_team(id_card, id_team, team_order) VALUES (101, 2, 1), (102, 2, 1), (103, 3, 1), (104, 2, 1);
            INSERT INTO user_card(id, user_id, player_card_id, is_locked, is_favorite, is_foil, is_prismatic, is_full_art, is_upgraded, is_maxed)
            SELECT i, CASE WHEN i < 40 THEN '$c' WHEN i < 50 THEN '$d' WHEN i < 60 THEN '$fifth'
                           WHEN i < 140 THEN '$a' ELSE '$b' END::uuid,
                   CASE WHEN i % 4 = 0 THEN 101 WHEN i % 4 = 1 THEN 102 WHEN i % 4 = 2 THEN 103 ELSE 104 END,
                   false, false, false, false, false, false, false
            FROM generate_series(30, 170) i;
        """)
        block()
    }

    private data class KtorInstance(
        val name: String,
        val server: ApplicationEngine,
        val port: Int,
        val broker: MarketRealtimeBroker,
        val relay: PostgresMarketRelay
    ) {
        fun stop() {
            runBlocking { relay.stop() }
            broker.closeAll()
            server.stop(0, 2000)
        }
    }

    private fun Connection.startInstance(
        name: String,
        algorithm: Algorithm,
        queueCapacity: Int = 64,
        keepaliveMs: Long = 5_000L,
        useWallClockForJwt: Boolean = true,
        allowTestClockControl: Boolean = false,
        beforeReconnect: () -> Unit = {}
    ): KtorInstance {
        val dbUrl = metaData.url
        val brokerClock: () -> Instant = if (useWallClockForJwt) { { Instant.now() } } else clock
        val broker = MarketRealtimeBroker(
            nodeId = "$name-${UUID.randomUUID()}",
            clock = brokerClock,
            queueCapacity = queueCapacity,
            keepaliveMs = keepaliveMs
        )
        val pause = java.util.concurrent.CountDownLatch(1)
        val resume = java.util.concurrent.CountDownLatch(1)
        val relay = PostgresMarketRelay(dbUrl, "postgres", "", broker, pollMs = 50, livenessMs = 5_000L, beforeReconnect = {
            if (allowTestClockControl && pause.count == 0L) check(resume.await(15, java.util.concurrent.TimeUnit.SECONDS))
            beforeReconnect()
        })
        val uCardRepo = UserCardRepository()
        val uCardSvc = UserCardService(
            uCardRepo,
            InventoryTechniqueService(InventoryTechniqueRepository()),
            TechniqueCardRepository(),
            TechniqueLearningRepository(),
            users,
            TechniqueLearningPricing(HoconApplicationConfig(com.typesafe.config.ConfigFactory.parseResources("technique-learning.conf").getConfig("inazuma.technique-learning")))
        )
        val profileRules = InazumaProfileRules(HoconApplicationConfig(
            com.typesafe.config.ConfigFactory.parseResources("profile.conf").getConfig("inazuma.profile")
        ))
        val userService = UserService(users, profileRules)
        val server = embeddedServer(Netty, host = "127.0.0.1", port = 0) {
            intercept(ApplicationCallPipeline.Plugins) {
                val origin = call.request.headers[HttpHeaders.Origin]
                if (origin != null) {
                    call.response.header(HttpHeaders.AccessControlAllowOrigin, origin)
                    call.response.header(HttpHeaders.AccessControlAllowCredentials, "true")
                    call.response.header(HttpHeaders.AccessControlAllowMethods, "GET, POST, PUT, DELETE, OPTIONS")
                    call.response.header(HttpHeaders.AccessControlAllowHeaders, "Authorization, Content-Type, Last-Event-ID, Accept")
                    call.response.header("Access-Control-Allow-Private-Network", "true")
                }
                if (call.request.httpMethod == HttpMethod.Options) {
                    call.respond(HttpStatusCode.NoContent)
                    finish()
                    return@intercept
                }
                withContext(MarketRealtimeDispatch.scopedBroker.asContextElement(broker)) {
                    proceed()
                }
            }
            install(ContentNegotiation) { json() }
            install(Authentication) {
                jwt("auth-jwt") {
                    verifier(JWT.require(algorithm).acceptLeeway(0).build())
                    validate { JWTPrincipal(it.payload) }
                }
            }
            relay.start(this)
            routing {
                authenticate("auth-jwt") {
                    auctionRoutes(engine, auctionDetail)
                    tradeRoutes(trade, tradeDetail)
                    marketQueryRoutes(query)
                    marketRealtimeRoutes(broker, notices, brokerClock)
                    inazumaUserRoutes(userService)
                    lineupRoutes(lineups)
                    userCardRoutes(uCardSvc, lineups)
                }
                if (allowTestClockControl) {
                    post("/test-control/clock") {
                        val body = Json.parseToJsonElement(call.receiveText()).jsonObject
                        val offsetSec = body["offsetSeconds"]!!.jsonPrimitive.long
                        val doSweep = body["sweep"]?.jsonPrimitive?.booleanOrNull ?: false
                        time = start.plusSeconds(offsetSec)
                        if (doSweep) {
                            MarketRealtimeDispatch.withBroker(broker) {
                                runBlocking { deadlines.sweep() }
                            }
                        }
                        call.respond(buildJsonObject {
                            put("serverTime", time.toString())
                            put("swept", doSweep)
                        })
                    }
                    post("/test-control/pause-relay") {
                        pause.countDown()
                        relay.forceDropConnection()
                        call.respondText("ok")
                    }
                    post("/test-control/resume-relay") {
                        resume.countDown()
                        call.respondText("ok")
                    }
                    post("/test-control/recap-stock") {
                        pool.connection.use { sql ->
                            val rows = sql.prepareStatement("""INSERT INTO market_notification(event_id,user_id,type_id,created_at,payload) SELECT gen_random_uuid(),?,4,?, '{"models":["101"],"role":"SELLER"}'::jsonb FROM generate_series(1,101) RETURNING id""")
                            rows.use {
                                it.setObject(1,b)
                                it.setTimestamp(2,java.sql.Timestamp.from(time))
                                val ids = mutableListOf<String>()
                                it.executeQuery().use { r -> while(r.next()) ids.add(r.getString(1)) }
                                if (!sql.autoCommit) sql.commit()
                                call.respond(buildJsonArray { ids.forEach { id -> add(id) } })
                            }
                        }
                    }
                    post("/test-control/drop-relay") {
                        relay.forceDropConnection()
                        call.respond(buildJsonObject { put("ok", true) })
                    }
                    get("/test-control/metrics") {
                        call.respond(buildJsonObject {
                            pool.connection.use { sql ->
                                sql.createStatement().use { st ->
                                    st.executeQuery("SELECT version FROM ad WHERE id=62").use {
                                        if (it.next()) put("targetVersion", it.getString(1))
                                    }
                                    st.executeQuery("SELECT current_price FROM ad_auction WHERE ad_id=1").use {
                                        if (it.next()) put("price", it.getString(1))
                                    }
                                    st.executeQuery("SELECT a.id, a.version, s.user_card_id FROM ad a JOIN to_sell s ON s.ad_id=a.id JOIN user_card c ON c.id=s.user_card_id WHERE c.is_locked ORDER BY a.id DESC LIMIT 1").use {
                                        if (it.next()) {
                                            put("latestAd", it.getString(1))
                                            put("latestVersion", it.getString(2))
                                            put("latestLockedCopy", it.getString(3))
                                        }
                                    }
                                    st.executeQuery("SELECT count(*) FROM market_notification WHERE user_id='$b'").use {
                                        check(it.next())
                                        put("betaPending", it.getInt(1))
                                    }
                                    st.executeQuery("SELECT count(*) FROM pg_stat_activity WHERE datname=current_database()").use {
                                        check(it.next())
                                        put("sqlSessions", it.getInt(1))
                                    }
                                }
                            }
                            put("node", name)
                            put("activeSessions", broker.activeSessionCount())
                            put("dispatched", broker.dispatchedCount.get())
                            put("echoDedup", broker.echoDedupCount.get())
                            put("resyncEmit", broker.resyncEmitCount.get())
                            put("slowCoalesce", broker.slowClientCoalesceCount.get())
                            put("relayState", relay.state.get().name)
                            put("relayReconnects", relay.reconnectCount.get())
                            put("relayReceived", relay.receivedNotifyCount.get())
                            put("hikariActive", pool.hikariPoolMXBean?.activeConnections ?: -1)
                            put("hikariTotal", pool.hikariPoolMXBean?.totalConnections ?: -1)
                        })
                    }
                }
            }
        }.start(wait = false)
        val port = runBlocking { server.resolvedConnectors().single().port }
        val waitUntil = System.currentTimeMillis() + 5000
        while (relay.state.get() != RelayState.CONNECTED && System.currentTimeMillis() < waitUntil) {
            Thread.sleep(20)
        }
        assertEquals(RelayState.CONNECTED, relay.state.get(), "Relay $name must connect")
        return KtorInstance(name, server, port, broker, relay)
    }

    private fun jwtFor(algorithm: Algorithm, user: UUID, expiresInSeconds: Long? = null): String {
        val builder = JWT.create().withSubject(user.toString())
        if (expiresInSeconds != null) {
            builder.withExpiresAt(Date.from(Instant.now().plusSeconds(expiresInSeconds)))
        }
        return builder.sign(algorithm)
    }

    private class SseClientHandle(
        val received: CopyOnWriteArrayList<Pair<String, JsonObject>>,
        val connectedLatch: CountDownLatch,
        val closedLatch: CountDownLatch,
        private val readerThread: Thread,
        private val closeAction: () -> Unit
    ) {
        fun awaitConnected(timeoutMs: Long = 5000) {
            assertTrue(connectedLatch.await(timeoutMs, TimeUnit.MILLISECONDS), "SSE did not connect")
        }

        fun awaitEvent(timeoutMs: Long = 5000, fromIndex: Int = 0, predicate: (JsonObject) -> Boolean): JsonObject {
            val deadline = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < deadline) {
                val snapshot = received.toList()
                for (idx in fromIndex until snapshot.size) {
                    val entry = snapshot[idx]
                    if (entry.first == "market" && predicate(entry.second)) return entry.second
                }
                Thread.sleep(20)
            }
            fail("Timed out waiting for SSE event (fromIndex=$fromIndex). Received=${received.map { it.second }}")
        }

        fun close() {
            closeAction()
            readerThread.interrupt()
            readerThread.join(2000)
        }
    }

    private fun openSse(client: HttpClient, port: Int, token: String): SseClientHandle {
        val req = HttpRequest.newBuilder(URI("http://127.0.0.1:$port/api/inazuma/market/events"))
            .header("Authorization", "Bearer $token")
            .header("Accept", "text/event-stream")
            .GET()
            .build()
        val resp = client.send(req, HttpResponse.BodyHandlers.ofInputStream())
        assertEquals(200, resp.statusCode())
        val cc = resp.headers().firstValue("Cache-Control").orElse("")
        assertTrue(cc.contains("private") && cc.contains("no-store"), "Cache-Control=$cc")
        val received = CopyOnWriteArrayList<Pair<String, JsonObject>>()
        val connected = CountDownLatch(1)
        val closed = CountDownLatch(1)
        val stream = resp.body()
        val thread = Thread {
            try {
                BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { br ->
                    var eventName = "message"
                    val data = StringBuilder()
                    while (true) {
                        val line = br.readLine() ?: break
                        if (line.isEmpty()) {
                            if (data.isNotEmpty()) {
                                val parsed = Json.parseToJsonElement(data.toString()).jsonObject
                                received.add(eventName to parsed)
                                if (eventName == "connected") connected.countDown()
                                data.setLength(0)
                            }
                            eventName = "message"
                        } else if (line.startsWith("event:")) {
                            eventName = line.substringAfter("event:").trim()
                        } else if (line.startsWith("data:")) {
                            if (data.isNotEmpty()) data.append('\n')
                            data.append(line.substringAfter("data:").trimStart())
                        }
                    }
                }
            } catch (_: Exception) {
            } finally {
                closed.countDown()
            }
        }
        thread.isDaemon = true
        thread.start()
        return SseClientHandle(received, connected, closed, thread) { runCatching { stream.close() } }
    }

    // Y01: Auth, URL token rejection, JWT expiry proactive stream close, private isolation
    @Test fun y01AuthUrlTokenRejectionExpiryAndIsolation() = rtScenario {
        val alg = Algorithm.HMAC256(UUID.randomUUID().toString())
        val inst = startInstance("inst1", alg, keepaliveMs = 200L)
        val client = HttpClient.newHttpClient()
        try {
            // Unauthenticated -> 401
            val r401 = client.send(
                HttpRequest.newBuilder(URI("http://127.0.0.1:${inst.port}/api/inazuma/market/events")).GET().build(),
                HttpResponse.BodyHandlers.ofString()
            )
            assertEquals(401, r401.statusCode())

            // Token in URL -> 400 rejected even with valid Authorization header!
            val tokA = jwtFor(alg, a)
            val rUrlTok = client.send(
                HttpRequest.newBuilder(URI("http://127.0.0.1:${inst.port}/api/inazuma/market/events?token=secret"))
                    .header("Authorization", "Bearer $tokA").GET().build(),
                HttpResponse.BodyHandlers.ofString()
            )
            assertEquals(400, rUrlTok.statusCode())

            // Short-lived JWT (expires in 1s) -> connects, then server closes stream cleanly on expiry!
            val shortTok = jwtFor(alg, b, expiresInSeconds = 1)
            val shortSse = openSse(client, inst.port, shortTok)
            shortSse.awaitConnected()
            assertTrue(shortSse.closedLatch.await(4, TimeUnit.SECONDS), "SSE must close automatically on JWT expiry")
            shortSse.close()
            Thread.sleep(100)
            assertEquals(0, inst.broker.activeSessionCountFor(b))

            // Private isolation: balance/notices for a NEVER reach b!
            val sseA = openSse(client, inst.port, tokA)
            val sseB = openSse(client, inst.port, jwtFor(alg, b))
            sseA.awaitConnected()
            sseB.awaitConnected()
            try {
                MarketRealtimeDispatch.withBroker(inst.broker) {
                    marketWrite {
                        events += Invalidation("balance", a)
                    }
                }
                sseA.awaitEvent { it["type"]?.jsonPrimitive?.content == "balance.changed" }
                Thread.sleep(200)
                assertTrue(sseB.received.none { it.second["type"]?.jsonPrimitive?.content == "balance.changed" })
            } finally {
                sseA.close()
                sseB.close()
            }
        } finally {
            inst.stop()
        }
    }

    // Y02: Two Ktor instances on same PG cluster, commit across instances, rollback=0, replay=0, echo dedup, private AWAITING_DECISION isolation
    @Test fun y02DualInstanceCommitRollbackReplayEchoAndPrivacy() = rtScenario {
        val alg = Algorithm.HMAC256(UUID.randomUUID().toString())
        val inst1 = startInstance("nodeA", alg)
        val inst2 = startInstance("nodeB", alg)
        val client = HttpClient.newHttpClient()
        val sseA1 = openSse(client, inst1.port, jwtFor(alg, a))
        val sseB2 = openSse(client, inst2.port, jwtFor(alg, b))
        val sseD2 = openSse(client, inst2.port, jwtFor(alg, d))
        try {
            sseA1.awaitConnected()
            sseB2.awaitConnected()
            sseD2.awaitConnected()

            // 1) Publish auction on Instance 1 -> Instance 2 receives via PostgreSQL LISTEN/NOTIFY!
            val pubKey = key()
            MarketRealtimeDispatch.withBroker(inst1.broker) {
                engine.publish(a, pubKey, request(100, reserve = 90, auto = false))
            }
            sseB2.awaitEvent { it["type"]?.jsonPrimitive?.content == "ad.updated" && it["adId"]?.jsonPrimitive?.content == "1" }
            sseA1.awaitEvent { it["type"]?.jsonPrimitive?.content == "ad.updated" && it["adId"]?.jsonPrimitive?.content == "1" }

            // Wait briefly for PG echo on inst1 -> verify single local delivery despite echo!
            Thread.sleep(250)
            assertEquals(1, sseA1.received.count { it.second["type"]?.jsonPrimitive?.content == "ad.updated" && it.second["adId"]?.jsonPrimitive?.content == "1" })
            assertTrue(inst1.broker.echoDedupCount.get() >= 1, "inst1 must deduplicate its own PG NOTIFY echo")
            assertTrue(inst2.relay.receivedNotifyCount.get() >= 1, "inst2 must receive PG NOTIFY via dedicated LISTEN connection")

            // 2) Idempotent replay with same operationId -> ZERO new SSE frames on either instance!
            val countA1BeforeReplay = sseA1.received.size
            val countB2BeforeReplay = sseB2.received.size
            MarketRealtimeDispatch.withBroker(inst1.broker) {
                engine.publish(a, pubKey, request(100, reserve = 90, auto = false))
            }
            Thread.sleep(250)
            assertEquals(countA1BeforeReplay, sseA1.received.size)
            assertEquals(countB2BeforeReplay, sseB2.received.size)

            // 3) Forced rollback -> ZERO SSE frames on either instance!
            assertFailsWith<IllegalStateException> {
                MarketRealtimeDispatch.withBroker(inst1.broker) {
                    marketWrite(graph = true, clock = clock) {
                        revise(1)
                        error("forced_rollback")
                    }
                }
            }
            Thread.sleep(250)
            assertEquals(countA1BeforeReplay, sseA1.received.size)
            assertEquals(countB2BeforeReplay, sseB2.received.size)

            // 4) Bid by b on Instance 2 -> reaches a on Instance 1; then move to AWAITING_DECISION ->
            //    b & a get private decision update, unauthorized d gets ONLY generic ad.removed (NO state="AWAITING_DECISION"!)
            MarketRealtimeDispatch.withBroker(inst2.broker) {
                bid(b, 1, 1, 30)
            }
            sseA1.awaitEvent { it["type"]?.jsonPrimitive?.content == "ad.updated" && it["version"]?.jsonPrimitive?.content == "2" }

            time = start.plusSeconds(1800)
            MarketRealtimeDispatch.withBroker(inst1.broker) {
                runBlocking { deadlines.sweep() }
            }
            val decB = sseB2.awaitEvent { it["type"]?.jsonPrimitive?.content == "ad.updated" && it["state"]?.jsonPrimitive?.content == "AWAITING_DECISION" }
            assertEquals("1", decB["adId"]?.jsonPrimitive?.content)
            val remD = sseD2.awaitEvent { it["type"]?.jsonPrimitive?.content == "ad.access_lost" && it["adId"]?.jsonPrimitive?.content == "1" }
            assertNull(remD["state"], "Unauthorized user must NOT see private state")

            // 5) Now ad 1 is PRIVATE (AWAITING_DECISION). Seller accepts on Instance 1 ->
            //    b (authorized) gets ad.removed + notices.changed on Instance 2, while unauthorized d gets ZERO frames!
            val countDBeforePrivateClose = sseD2.received.size
            MarketRealtimeDispatch.withBroker(inst1.broker) {
                decide(AuctionAction.ACCEPT, 3, 1)
            }
            sseB2.awaitEvent { it["type"]?.jsonPrimitive?.content == "notices.changed" }
            Thread.sleep(250)
            assertEquals(countDBeforePrivateClose, sseD2.received.size, "Unauthorized third party must receive ZERO frames for private ad closure")
        } finally {
            sseA1.close()
            sseB2.close()
            sseD2.close()
            inst1.stop()
            inst2.stop()
        }
    }

    // Y03: Dedicated LISTEN session drop -> automatic reconnect -> resync broadcast -> normal propagation restored
    @Test fun y03RelayDropReconnectAndResync() = rtScenario {
        val alg = Algorithm.HMAC256(UUID.randomUUID().toString())
        val inst1 = startInstance("node1", alg)
        val paused = java.util.concurrent.CountDownLatch(1)
        val resume = java.util.concurrent.CountDownLatch(1)
        val inst2 = startInstance("node2", alg, beforeReconnect = {
            paused.countDown()
            check(resume.await(8, java.util.concurrent.TimeUnit.SECONDS))
        })
        val client = HttpClient.newHttpClient()
        val sseB2 = openSse(client, inst2.port, jwtFor(alg, b))
        try {
            sseB2.awaitConnected()
            // Force drop of inst2's dedicated PostgreSQL LISTEN JDBC connection!
            inst2.relay.forceDropConnection()
            assertTrue(paused.await(5, java.util.concurrent.TimeUnit.SECONDS))
            try {
                assertEquals(RelayState.RECONNECTING, inst2.relay.state.get())
                MarketRealtimeDispatch.withBroker(inst1.broker) {
                    engine.publish(a, key(), request(101))
                }
                verify("EXISTS(SELECT FROM ad WHERE id=1)")
                assertTrue(sseB2.received.none { it.second["type"]?.jsonPrimitive?.content == "ad.updated" })
            } finally {
                resume.countDown()
            }
            // Wait for relay2 to reconnect and broadcast resync to connected SSE clients!
            val resyncEv = sseB2.awaitEvent(timeoutMs = 8000) {
                it["type"]?.jsonPrimitive?.content == "resync" && it["reason"]?.jsonPrimitive?.content == "relay_reconnected"
            }
            assertEquals("relay_reconnected", resyncEv["reason"]?.jsonPrimitive?.content)
            assertTrue(inst2.relay.reconnectCount.get() >= 1)

            val read = HttpRequest.newBuilder(URI("http://127.0.0.1:${inst2.port}/api/inazuma/market/auctions/1"))
                .header("Authorization", "Bearer ${jwtFor(alg, b)}").GET().build()
            assertEquals(200, client.send(read, HttpResponse.BodyHandlers.ofString()).statusCode())
            // Verify propagation works again after relay recovery!
            MarketRealtimeDispatch.withBroker(inst1.broker) {
                engine.publish(a, key(), request(100, reserve = 90, auto = false))
            }
            sseB2.awaitEvent { it["type"]?.jsonPrimitive?.content == "ad.updated" && it["adId"]?.jsonPrimitive?.content == "2" }

            // Business Hikari pool remains strictly bounded to 3 connections and idle!
            assertEquals(3, pool.maximumPoolSize)
            assertEquals(0, pool.hikariPoolMXBean?.activeConnections ?: 0)
        } finally {
            sseB2.close()
            inst1.stop()
            inst2.stop()
        }
    }

    // Y13 & Y14: Private notices read/ack security, foreign ID ignored without leak, exact 7-day boundary & background purge
    @Test fun y13AndY14NoticesAckSecurityAndExactSevenDayExpiry() = rtScenario {
        val alg = Algorithm.HMAC256(UUID.randomUUID().toString())
        val inst = startInstance("instNotices", alg, keepaliveMs = 300L)
        val client = HttpClient.newHttpClient()
        val tokA = jwtFor(alg, a)
        val tokB = jwtFor(alg, b)

        fun callJson(token: String, method: String, path: String, body: String? = null, expectedStatus: Int = 200): JsonObject {
            val bld = HttpRequest.newBuilder(URI("http://127.0.0.1:${inst.port}/api/inazuma/market/$path"))
                .header("Authorization", "Bearer $token")
            if (method == "POST") bld.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body ?: "{}"))
            else bld.GET()
            val resp = client.send(bld.build(), HttpResponse.BodyHandlers.ofString())
            assertEquals(expectedStatus, resp.statusCode(), "path=$path body=${resp.body()}")
            assertTrue(resp.headers().firstValue("Cache-Control").orElse("").contains("no-store"))
            return Json.parseToJsonElement(resp.body()).jsonObject
        }

        try {
            // Create 1 sold/won auction -> creates 1 notice for a (AUCTION_SOLD) and 1 for b (AUCTION_WON)
            MarketRealtimeDispatch.withBroker(inst.broker) {
                engine.publish(a, key(), request(100, reserve = 30, auto = true))
                bid(b, 1, 1, 30)
                time = start.plusSeconds(1800)
                runBlocking { deadlines.sweep() }
            }

            // Read is side-effect free (two reads return identical list)
            val aNotices1 = callJson(tokA, "GET", "notices")
            val aNotices2 = callJson(tokA, "GET", "notices")
            assertEquals(aNotices1["notices"], aNotices2["notices"])
            val aNoticeId = aNotices1["notices"]!!.jsonArray.single().jsonObject["id"]!!.jsonPrimitive.content
            val bNoticeId = callJson(tokB, "GET", "notices")["notices"]!!.jsonArray.single().jsonObject["id"]!!.jsonPrimitive.content
            assertNotEquals(aNoticeId, bNoticeId)

            // Reject invalid ack payloads (empty, non-numeric)
            callJson(tokA, "POST", "notices/ack", """{"ids":[]}""", expectedStatus = 400)
            callJson(tokA, "POST", "notices/ack", """{"ids":["abc"]}""", expectedStatus = 400)

            // a sends mixed [own, foreign bNoticeId, unknown 999999] -> acks ONLY own, b untouched, zero leak!
            val sseADev2 = openSse(client, inst.port, tokA)
            sseADev2.awaitConnected()
            try {
                val ackResp = callJson(tokA, "POST", "notices/ack", """{"ids":["$aNoticeId","$bNoticeId","999999"]}""")
                assertEquals(JsonPrimitive(true), ackResp["ok"])
                // Device 2 of account a receives notices.changed so it clears immediately!
                sseADev2.awaitEvent { it["type"]?.jsonPrimitive?.content == "notices.changed" }
            } finally {
                sseADev2.close()
            }

            assertTrue(callJson(tokA, "GET", "notices")["notices"]!!.jsonArray.isEmpty())
            // Idempotent repeat returns ok:true
            assertEquals(JsonPrimitive(true), callJson(tokA, "POST", "notices/ack", """{"ids":["$aNoticeId"]}""")["ok"])
            // b's notice is 100% untouched!
            assertEquals(1, callJson(tokB, "GET", "notices")["notices"]!!.jsonArray.size)

            marketWrite(clock = clock) {
                repeat(101) {
                    notices.record(this, UUID.randomUUID(), c, Outcome.AUCTION_WON, listOf(101L), amount = 30)
                }
            }
            val tokC = jwtFor(alg, c)
            val batch = callJson(tokC, "GET", "notices")
            assertEquals(JsonPrimitive(true), batch["hasMore"])
            val ids = batch["notices"]!!.jsonArray.map { it.jsonObject["id"]!! }
            assertEquals(100, ids.distinct().size)
            callJson(tokC, "POST", "notices/ack", """{"ids":${kotlinx.serialization.json.JsonArray(ids)}}""")
            val tail = callJson(tokC, "GET", "notices")
            assertEquals(JsonPrimitive(false), tail["hasMore"])
            val last = tail["notices"]!!.jsonArray.single().jsonObject["id"]!!
            assertTrue(last !in ids)
            callJson(tokC, "POST", "notices/ack", """{"ids":[$last]}""")
            assertTrue(notices.pending(c).isEmpty())

            // Y14 exact 7-day boundary test on b's notice (created at start + 1800s):
            val createdAt = start.plusSeconds(1800)
            // 7d - 1ms -> still visible in /notices AND hasPendingNotices=true in /alerts!
            time = createdAt + rules.retention.minusMillis(1)
            assertEquals(1, callJson(tokB, "GET", "notices")["notices"]!!.jsonArray.size)
            assertEquals(JsonPrimitive(true), callJson(tokB, "GET", "alerts")["hasPendingNotices"])

            // Exact 7d boundary -> excluded immediately from /notices AND /alerts EVEN BEFORE purge!
            time = createdAt + rules.retention
            assertEquals(0, callJson(tokB, "GET", "notices")["notices"]!!.jsonArray.size)
            assertEquals(JsonPrimitive(false), callJson(tokB, "GET", "alerts")["hasPendingNotices"])

            // Z11 / B1: an expired row belongs to the purge, even on a mixed ACK.
            // Deterministically separate: (1) preparation + relay delivery, (2) mixed ACK + echo dedup,
            // (3) repetition of mixed ACK, and (4) expired-only ACK, tracking batchId/seq, noticeIds, and relay counters.
            fun liveId(token: String) = callJson(token, "GET", "notices")["notices"]!!
                .jsonArray.single().jsonObject["id"]!!.jsonPrimitive.content
            fun batchOf(ev: JsonObject) = ev["id"]!!.jsonPrimitive.content.substringBefore(':')
            fun awaitRelayCount(target: Long, label: String) {
                val until = System.currentTimeMillis() + 3000
                while (inst.relay.receivedNotifyCount.get() < target && System.currentTimeMillis() < until) {
                    Thread.sleep(15)
                }
                assertTrue(inst.relay.receivedNotifyCount.get() >= target,
                    "Relay did not reach $target at $label (actual=${inst.relay.receivedNotifyCount.get()})")
            }

            // Drain/synchronize any prior relay notifications from earlier steps (e.g. account c's 101 notices)
            // before opening device for b, then open device BEFORE preparation so preparation delivery is explicitly observed!
            val device = openSse(client, inst.port, tokB)
            device.awaitConnected()
            try {
                // Phase 1 · Preparation: insert 1 live notice for a (foreign) and 1 for b (own) via PG NOTIFY relay
                val relayBeforePrep = inst.relay.receivedNotifyCount.get()
                val idxBeforePrep = device.received.size
                marketWrite(clock = clock) {
                    for (owner in listOf(a, b)) {
                        notices.record(this, UUID.randomUUID(), owner, Outcome.AUCTION_WON, listOf(101L), amount = 30)
                    }
                }
                val own = liveId(tokB)
                val foreign = liveId(tokA)
                val prepNoticeEv = device.awaitEvent(fromIndex = idxBeforePrep) {
                    it["type"]?.jsonPrimitive?.content == "notices.changed" &&
                        it["noticeIds"]?.jsonArray?.map { n -> n.jsonPrimitive.content } == listOf(own)
                }
                val prepBatchId = batchOf(prepNoticeEv)
                val prepAlertEv = device.awaitEvent(fromIndex = idxBeforePrep) {
                    it["type"]?.jsonPrimitive?.content == "alerts.changed" && batchOf(it) == prepBatchId
                }
                awaitRelayCount(relayBeforePrep + 1, "after_preparation")
                println("B1_PHASE1_PREP prepBatchId=$prepBatchId own=$own foreign=$foreign expired=$bNoticeId relay=${inst.relay.receivedNotifyCount.get()} dedup=${inst.broker.echoDedupCount.get()} evNotice=$prepNoticeEv evAlert=$prepAlertEv")

                // Phase 2 · Mixed ACK ([expired, own, foreign]): deletes ONLY own, emits ACK batch (no noticeIds),
                // local broker delivers once, PG relay echo is deduplicated!
                val relayBeforeMixed = inst.relay.receivedNotifyCount.get()
                val dedupBeforeMixed = inst.broker.echoDedupCount.get()
                val idxBeforeMixed = device.received.size
                val mixed = """{"ids":["$bNoticeId","$own","$foreign"]}"""
                assertEquals(JsonPrimitive(true), callJson(tokB, "POST", "notices/ack", mixed)["ok"])
                val mixedNoticeEv = device.awaitEvent(fromIndex = idxBeforeMixed) {
                    it["type"]?.jsonPrimitive?.content == "notices.changed" &&
                        batchOf(it) != prepBatchId &&
                        it["noticeIds"] == null
                }
                val mixedBatchId = batchOf(mixedNoticeEv)
                val mixedAlertEv = device.awaitEvent(fromIndex = idxBeforeMixed) {
                    it["type"]?.jsonPrimitive?.content == "alerts.changed" && batchOf(it) == mixedBatchId
                }
                awaitRelayCount(relayBeforeMixed + 1, "after_mixed_ack_echo")
                val dedupWait = System.currentTimeMillis() + 2000
                while (inst.broker.echoDedupCount.get() < dedupBeforeMixed + 1 && System.currentTimeMillis() < dedupWait) {
                    Thread.sleep(10)
                }
                assertTrue(inst.broker.echoDedupCount.get() >= dedupBeforeMixed + 1,
                    "Mixed ACK PG NOTIFY echo must be deduplicated (before=$dedupBeforeMixed after=${inst.broker.echoDedupCount.get()})")
                verify("(SELECT count(*)=2 FROM market_notification WHERE id IN ($bNoticeId,$foreign))")
                verify("NOT EXISTS(SELECT FROM market_notification WHERE id=$own)")
                val mixedPhaseEvents = device.received.drop(idxBeforeMixed).map { it.second }
                assertEquals(1, mixedPhaseEvents.count { it["type"]?.jsonPrimitive?.content == "notices.changed" && batchOf(it) == mixedBatchId })
                assertEquals(1, mixedPhaseEvents.count { it["type"]?.jsonPrimitive?.content == "alerts.changed" && batchOf(it) == mixedBatchId })
                println("B1_PHASE2_MIXED_ACK mixedBatchId=$mixedBatchId relay=${inst.relay.receivedNotifyCount.get()} dedup=${inst.broker.echoDedupCount.get()} evNotice=$mixedNoticeEv evAlert=$mixedAlertEv")

                // Phase 3 · Repetition of mixed ACK: idempotent ok=true, ZERO SQL deletion, ZERO pg_notify, ZERO SSE event!
                val relayBeforeRepeat = inst.relay.receivedNotifyCount.get()
                val idxBeforeRepeat = device.received.size
                assertEquals(JsonPrimitive(true), callJson(tokB, "POST", "notices/ack", mixed)["ok"])
                Thread.sleep(250)
                val repeatEvents = device.received.drop(idxBeforeRepeat).map { it.second }
                assertEquals(relayBeforeRepeat, inst.relay.receivedNotifyCount.get(),
                    "Repeat ACK must emit zero pg_notify (before=$relayBeforeRepeat after=${inst.relay.receivedNotifyCount.get()})")
                assertTrue(repeatEvents.none { it["type"]?.jsonPrimitive?.content in setOf("notices.changed", "alerts.changed") },
                    "Repeat ACK emitted unexpected SSE events: $repeatEvents")
                verify("(SELECT count(*)=2 FROM market_notification WHERE id IN ($bNoticeId,$foreign))")
                println("B1_PHASE3_REPEAT_ACK relay=${inst.relay.receivedNotifyCount.get()} events=$repeatEvents")

                // Phase 4 · Expired-only ACK ([expired]): idempotent ok=true, expired row preserved for purge, ZERO pg_notify, ZERO SSE event!
                val relayBeforeExpired = inst.relay.receivedNotifyCount.get()
                val idxBeforeExpired = device.received.size
                assertEquals(JsonPrimitive(true), callJson(tokB, "POST", "notices/ack", """{"ids":["$bNoticeId"]}""")["ok"])
                Thread.sleep(250)
                val expiredEvents = device.received.drop(idxBeforeExpired).map { it.second }
                assertEquals(relayBeforeExpired, inst.relay.receivedNotifyCount.get(),
                    "Expired-only ACK must emit zero pg_notify (before=$relayBeforeExpired after=${inst.relay.receivedNotifyCount.get()})")
                assertTrue(expiredEvents.none { it["type"]?.jsonPrimitive?.content in setOf("notices.changed", "alerts.changed") },
                    "Expired-only ACK emitted unexpected SSE events: $expiredEvents")
                verify("EXISTS(SELECT FROM market_notification WHERE id=$bNoticeId)")
                assertEquals(foreign, liveId(tokA))
                println("B1_PHASE4_EXPIRED_ONLY_ACK relay=${inst.relay.receivedNotifyCount.get()} events=$expiredEvents")

                callJson(tokA, "POST", "notices/ack", """{"ids":["$foreign"]}""")
            } finally {
                device.close()
            }

            time = time.plusMillis(1)
            verify("EXISTS(TABLE market_notification)")
            assertEquals(0, callJson(tokB, "GET", "notices")["notices"]!!.jsonArray.size)
            assertEquals(JsonPrimitive(false), callJson(tokB, "GET", "alerts")["hasPendingNotices"])
            // Background purge with ZERO connected clients physically deletes expired row, zero residual locks on auction card!
            val waitZero = System.currentTimeMillis() + 3000
            while (inst.broker.activeSessionCount() > 0 && System.currentTimeMillis() < waitZero) {
                Thread.sleep(25)
            }
            assertEquals(0, inst.broker.activeSessionCount())
            runBlocking { deadlines.sweep() }
            verify("NOT EXISTS(TABLE market_notification)")
            verify("(SELECT NOT is_locked FROM user_card WHERE id=100)")
        } finally {
            inst.stop()
        }
    }

    // Y15: Burst + slow reader isolation + bounded queue coalescing + clean shutdown
    @Test fun y06RefusalUnderReserve() = rtScenario {
        val alg = Algorithm.HMAC256(UUID.randomUUID().toString())
        val inst = startInstance("reject", alg)
        val client = HttpClient.newHttpClient()
        val streams = listOf(a,b).map { openSse(client, inst.port, jwtFor(alg, it)) }
        try {
            streams.forEach { it.awaitConnected() }
            MarketRealtimeDispatch.withBroker(inst.broker) {
                publish(100, auto = false)
                bid()
                time = start.plusSeconds(1800)
                runBlocking { deadlines.sweep() }
                verify("(SELECT locked_gold=30 FROM user_data WHERE user_id='$b')")
                decide(AuctionAction.REJECT, 3)
            }
            streams.forEach { it.awaitEvent { ev -> ev["type"]?.jsonPrimitive?.content == "notices.changed" } }
            for ((actor, role) in listOf(a to "SELLER", b to "BUYER")) {
                val result = notices.pending(actor).single()
                assertEquals(Outcome.AUCTION_UNSOLD, result.type)
                assertEquals(JsonPrimitive(role), result.payload["role"])
            }
            verify("NOT EXISTS(TABLE auction_sale) AND (SELECT user_id='$a' AND NOT is_locked FROM user_card WHERE id=100) AND (SELECT gold=1000 AND locked_gold=0 FROM user_data WHERE user_id='$b')")
        } finally {
            streams.forEach { it.close() }
            inst.stop()
        }
    }

    @Test fun y15BurstSlowReaderIsolationAndCleanShutdown() = rtScenario {
        val alg = Algorithm.HMAC256(UUID.randomUUID().toString())
        val inst = startInstance("instPerf", alg, queueCapacity = 4, keepaliveMs = 2_000L)
        val client = HttpClient.newHttpClient()

        // Normal reader actively draining SSE frames
        val fastSse = openSse(client, inst.port, jwtFor(alg, b))
        fastSse.awaitConnected()

        // Slow reader: register a broker session whose channel is NOT drained (simulates stalled TCP consumer!)
        val slowSession = inst.broker.register(c)

        try {
            val t0 = System.nanoTime()
            MarketRealtimeDispatch.withBroker(inst.broker) {
                for (i in 1..20) {
                    marketWrite(clock = clock) {
                        signals += MarketRealtimeSignal("ad.updated", "PUBLIC", adId = i.toLong(), adType = "AUCTION", version = 1L, state = "ACTIVE")
                    }
                }
            }
            // Fast reader receives the 20th event swiftly without being blocked by slow reader!
            fastSse.awaitEvent(timeoutMs = 5000) { it["adId"]?.jsonPrimitive?.content == "20" }
            val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0)
            println("Y15 burst 20 commits -> fast reader latency=${elapsedMs}ms slowCoalesce=${inst.broker.slowClientCoalesceCount.get()}")
            assertTrue(elapsedMs < 3000, "Fast reader must not be blocked by slow reader ($elapsedMs ms)")

            // Slow reader hit bounded capacity -> coalesced to a resync frame without growing unboundedly!
            assertTrue(inst.broker.slowClientCoalesceCount.get() >= 1, "Slow reader must trigger bounded resync coalescing")
            val drained = mutableListOf<String>()
            while (true) {
                val frame = slowSession.queue.tryReceive().getOrNull() ?: break
                drained += frame
            }
            assertTrue(drained.any { "\"type\":\"resync\"" in it && "\"reason\":\"buffer_overflow\"" in it }, "Slow reader must receive resync frame: $drained")
            assertEquals(0, pool.hikariPoolMXBean?.activeConnections ?: 0, "Zero business SQL connections retained")
        } finally {
            inst.broker.unregister(slowSession)
            fastSse.close()
            val stopStart = System.nanoTime()
            inst.stop()
            val stopMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - stopStart)
            assertEquals(0, inst.broker.activeSessionCount())
            assertTrue(stopMs < 3000, "Ktor shutdown must be clean and fast ($stopMs ms)")
        }
    }

    // Y04-Y13 Integrated Real Chrome -> Dual Ktor Instances -> PostgreSQL 17.12 proof
    // STRICT RULE: Zero syncMarket(), zero synthetic event injection, zero forced reload during propagation!
    @Test fun lot09RealtimeDualInstanceBrowser() = rtScenario {
        val frontend = System.getenv("MARKET_BROWSER_FRONTEND")
        org.junit.Assume.assumeTrue("Local Chrome Lot 09 integration", frontend != null)

        sql("""
            INSERT INTO technique(id, name, description, power, element_id, type_id, mastery_id)
                VALUES (2, 'Main Magique', '', 98, 1, 1, 1) ON CONFLICT (id) DO NOTHING;
            INSERT INTO player_technique(player_id, technique_id) VALUES (2, 1), (2, 2);

            UPDATE user_data SET gold=5000, locked_gold=0 WHERE user_id='$a';
            UPDATE user_data SET gold=8000, locked_gold=0 WHERE user_id='$b';
            UPDATE user_data SET gold=6000, locked_gold=0 WHERE user_id='$c';
            UPDATE user_data SET gold=4000, locked_gold=0 WHERE user_id='$d';

            UPDATE user_card SET player_card_id=102 WHERE user_id='$a' AND id<>100;
            -- Card 100 (Alpha): Auction 1 (reserve 100, autoReject=false, end in 50s -> triggers 60s extensions!)
            UPDATE user_card SET user_id='$a', player_card_id=101, matches_played=5, is_foil=true, is_full_art=true, is_upgraded=true WHERE id=100;
            -- Card 101 (Alpha): Trade 2 (Beta edit interrupted + private decision 2->1->auto-accept)
            UPDATE user_card SET user_id='$a', player_card_id=102, matches_played=3, is_prismatic=true WHERE id=101;
            -- Card 102 (Alpha): Trade 3 (voluntary cancel -> live toast on Collection/LineupEditor!)
            UPDATE user_card SET user_id='$a', player_card_id=103 WHERE id=102;
            -- Card 103 (Alpha): Auction 4 (settles while Beta is offline -> Home diode + first Market recap + cross-device ack!)
            UPDATE user_card SET user_id='$a', player_card_id=102, is_full_art=true WHERE id=103;
            -- Card 104 (Alpha): Scheduled Auction 5 (starts at +120s for Y04 grid test)
            UPDATE user_card SET user_id='$a', player_card_id=104 WHERE id=104;

            -- Lineup 5 for Beta (to test LineupEditor off-market toast + dirty edit preservation!)
            INSERT INTO lineup(id, title, is_valid, user_id) VALUES (5, 'Equipe Beta', true, '$b');
            INSERT INTO lineup_player(lineup_id, card_id, coordinates_id) VALUES (5, 145, 1);

            -- Lineup 6 for Alpha (card 100 attached -> detached on sale!)
            INSERT INTO lineup(id, title, is_valid, user_id) VALUES (6, 'Equipe Alpha', true, '$a');
            INSERT INTO lineup_player(lineup_id, card_id, coordinates_id) VALUES (6, 100, 1);

            -- Give Beta clean known cards 140..146
            UPDATE user_card SET user_id='$b', player_card_id=101, is_locked=false WHERE id=140;
            UPDATE user_card SET user_id='$b', player_card_id=102, is_locked=false WHERE id=141;
            UPDATE user_card SET user_id='$b', player_card_id=103, is_locked=false WHERE id=142;
            UPDATE user_card SET user_id='$b', player_card_id=101, is_locked=false WHERE id=145;
            UPDATE user_card SET user_id='$c', player_card_id=102, is_locked=false WHERE id=30;
            UPDATE user_card SET user_id='$c', player_card_id=103, is_locked=false WHERE id=31;
        """)

        val alg = Algorithm.HMAC256(UUID.randomUUID().toString())
        val inst1 = startInstance("ktor-1", alg, useWallClockForJwt = false, allowTestClockControl = true)
        val inst2 = startInstance("ktor-2", alg, useWallClockForJwt = false, allowTestClockControl = true)

        try {
            // Seed initial ads BEFORE browsers attach:
            // Ad 1: Auction (card 100, start=10, reserve=100, autoReject=false, 30m) — we'll advance clock to 1750s so 50s remain for extension!
            engine.publish(a, key(), Publication(listOf(100L), 10L, 100L, 30L, anonymous = false, autoReject = false))
            // Ad 2: Trade (card 101, 60m) with Beta PENDING (140) and Gamma VALIDATED (30)
            trade.publish(a, key(), listOf(101L), 60L, anonymous = false, wishes = listOf(Wish(101L, 1L)))
            trade.mutate(b, key(), 2L, 1L, CREATE, lot = listOf(140L))
            trade.mutate(c, key(), 2L, 2L, CREATE, lot = listOf(30L))
            val gammaOfferId = createStatement().use { st ->
                st.executeQuery("SELECT id FROM trade_offer WHERE ad_id=2 AND user_id='$c'").use { assertTrue(it.next()); it.getLong(1) }
            }
            trade.mutate(a, key(), 2L, 3L, VALIDATE, Target(gammaOfferId, 1L))
            // Ad 3: Trade (card 102, 60m) with Beta PENDING (141) — Alpha will cancel while Beta is on Collection/LineupEditor!
            trade.publish(a, key(), listOf(102L), 60L, anonymous = false)
            trade.mutate(b, key(), 3L, 1L, CREATE, lot = listOf(141L))
            // Ad 4: Auction (card 103, start=20, reserve=20, autoReject=true, 30m) with Beta leading at 25 -> will settle while Beta is offline!
            engine.publish(a, key(), Publication(listOf(103L), 20L, 20L, 30L, anonymous = false, autoReject = true))
            bid(b, 4L, 1L, 25L)
            // Ad 5: Scheduled Auction (card 104, beginAt = +120s, 180m -> stays ACTIVE past +7200s so Delta's grid shows live card + neutral slots!)
            engine.publish(a, key(), Publication(listOf(104L), 15L, 50L, 180L, beginAt = start.plusSeconds(120), anonymous = false))

            for (card in (60L..99L) + (105L..115L)) {
                engine.publish(a, key(), Publication(listOf(card), 20L, 20L, 240L, anonymous = false))
            }

            val nodeBin = System.getenv("MARKET_NODE_BIN") ?: "node"
            val builder = ProcessBuilder(nodeBin, "tests/realtime.browser.mjs").directory(java.io.File(frontend))
            builder.environment()["MARKET_KTOR_PORT_1"] = inst1.port.toString()
            builder.environment()["MARKET_KTOR_PORT_2"] = inst2.port.toString()
            val child = builder.redirectErrorStream(true).start()
            child.outputStream.bufferedWriter().use {
                it.write(jwtFor(alg, a)); it.newLine()
                it.write(jwtFor(alg, b)); it.newLine()
                it.write(jwtFor(alg, c)); it.newLine()
                it.write(jwtFor(alg, d)); it.newLine()
                it.write(jwtFor(alg, fifth)); it.newLine()
                it.write(a.toString()); it.newLine()
                it.write(b.toString()); it.newLine()
                it.write(c.toString()); it.newLine()
                it.write(d.toString()); it.newLine()
            }
            val log = child.inputStream.bufferedReader().readText()
            println(log)
            assertEquals(0, child.waitFor(), log)
            assertTrue("Lot 09 REAL dual-instance Chrome realtime checks passed" in log)

            // Final PostgreSQL state assertions!
            // 1) Ads 1, 2, 3, 4 are closed and physically deleted
            verify("NOT EXISTS(SELECT FROM ad WHERE id IN (1, 2, 3, 4))")
            // 2) Auction 1 sold to Beta at 50 golds, Auction 4 sold to Beta at 25 golds -> 2 auction_sale rows!
            verify("(SELECT count(*)=2 FROM auction_sale)")
            verify("(SELECT user_id='$b' AND NOT is_locked AND sale_available_at IS NOT NULL FROM user_card WHERE id=100)")
            verify("NOT EXISTS(SELECT FROM lineup_player WHERE lineup_id=6 AND card_id=100) AND (SELECT NOT is_valid FROM lineup WHERE id=6)")
            // 3) Trade 2 auto-accepted at decision_at: 101 -> b, 140 -> a; Gamma's card 30 released with NO new cooldown!
            verify("(SELECT user_id='$b' AND NOT is_locked AND sale_available_at IS NOT NULL FROM user_card WHERE id=101)")
            verify("(SELECT user_id='$a' AND NOT is_locked AND sale_available_at IS NOT NULL FROM user_card WHERE id=140)")
            verify("(SELECT user_id='$c' AND NOT is_locked AND sale_available_at IS NULL FROM user_card WHERE id=30)")
            // 4) Trade 3 cancelled -> card 102 stays with a with cooldown, Beta's 141 free
            verify("(SELECT user_id='$a' AND NOT is_locked AND sale_available_at IS NOT NULL FROM user_card WHERE id=102)")
            verify("(SELECT bool_and(NOT is_locked) FROM user_card WHERE id IN (31,32,35,41,50,51,119,141))")
            verify("NOT EXISTS(SELECT FROM market_notification WHERE user_id IN ('$fifth','$c'))")
            verify("NOT EXISTS(SELECT FROM ad WHERE id IN (58,59,60,61))")
            verify("(SELECT user_id='$a' AND NOT is_locked FROM user_card WHERE id=117)")
            verify("(SELECT count(*)=2 FROM user_card WHERE id IN (33,34) AND user_id='$c' AND NOT is_locked)")
            // 5) Exact gold balances: a = 5000 + 50 + 25 = 5075, b = 8000 - 50 - 25 = 7925, locked_gold = 0 for all!
            verify("(SELECT gold=5075 AND locked_gold=0 FROM user_data WHERE user_id='$a')")
            verify("(SELECT gold=7925 AND locked_gold=0 FROM user_data WHERE user_id='$b')")
            verify("(SELECT gold=6000 AND locked_gold=0 FROM user_data WHERE user_id='$c')")
            // 6) Beta's durable notices were ALL acknowledged after presentation (0 remaining for b!)
            verify("NOT EXISTS(SELECT FROM market_notification WHERE user_id='$b')")
            // 7) Cross-instance relay & echo dedup actually fired!
            assertTrue(inst1.relay.receivedNotifyCount.get() >= 1 && inst2.relay.receivedNotifyCount.get() >= 1)
            assertTrue(inst1.broker.echoDedupCount.get() >= 1 || inst2.broker.echoDedupCount.get() >= 1)
        } finally {
            inst1.stop()
            inst2.stop()
        }
    }
}
