package com.example.inazuma.service

import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import com.example.inazuma.controller.*
import com.example.inazuma.repository.*
import com.example.inazuma.service.TradeAction.*
import io.ktor.serialization.kotlinx.json.*
import io.ktor.server.application.*
import io.ktor.server.auth.*
import io.ktor.server.auth.jwt.*
import io.ktor.server.config.HoconApplicationConfig
import io.ktor.server.engine.*
import io.ktor.server.netty.*
import io.ktor.server.plugins.contentnegotiation.*
import io.ktor.server.routing.*
import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.sql.Connection
import java.time.Duration
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.*

/**
 * Lot 10B · Robustesse et confidentialité · Preuves durables pour B1, B3 (cas §9 + Z09) et B4.
 */
internal class MarketLot10bTest : MarketScenario() {
    private val fifth = UUID(0, 5)
    private val names = mapOf(a to "Alpha", b to "Beta", c to "Gamma", d to "Delta", fifth to "Epsilon")
    private val trade = TradeService(rules, deadlines, notices, commands, clock)
    private val tradeDetail = TradeDetail(rules, deadlines, { ids -> names.filterKeys { it in ids } }, clock)
    private val auctionDetail = AuctionDetail(rules, deadlines, { ids -> names.filterKeys { it in ids } }, clock)
    private val snapshotStore = MarketSnapshotStore(ttl = Duration.ofMinutes(5), maxSnapshots = 32, maxIdsPerSnapshot = 5000)
    private val query = MarketQueryService(rules, deadlines, commands, snapshotStore, clock)
    private val lineups = LineupService(16, clock)
    private val prettyJson = Json { prettyPrint = true }

    private data class ServerHandle(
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

    private class SseHandle(
        val received: CopyOnWriteArrayList<Triple<Long, String, JsonObject>>,
        val connected: CountDownLatch,
        private val reader: Thread,
        private val closeFn: () -> Unit
    ) {
        fun awaitConnected(timeoutMs: Long = 5000) {
            assertTrue(connected.await(timeoutMs, TimeUnit.MILLISECONDS), "SSE did not connect")
        }
        fun awaitEvent(fromIndex: Int = 0, timeoutMs: Long = 5000, predicate: (JsonObject) -> Boolean): JsonObject {
            val deadline = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < deadline) {
                val snap = received.toList()
                for (i in fromIndex until snap.size) {
                    if (snap[i].second == "market" && predicate(snap[i].third)) return snap[i].third
                }
                Thread.sleep(15)
            }
            fail("Timed out waiting for SSE event fromIndex=$fromIndex received=${received.map { it.third }}")
        }
        fun close() {
            closeFn()
            reader.interrupt()
            reader.join(2000)
        }
    }

    private fun Connection.startServer(algorithm: Algorithm, pollMs: Int = 50, fullRoutes: Boolean = false): ServerHandle {
        val dbUrl = metaData.url
        val broker = MarketRealtimeBroker(
            nodeId = "lot10b-${UUID.randomUUID()}",
            clock = clock,
            queueCapacity = 64,
            keepaliveMs = 5_000L
        )
        val relay = PostgresMarketRelay(dbUrl, "postgres", "", broker, pollMs = pollMs, livenessMs = 5_000L)
        val boosterRepository = BoosterRepository()
        val cardRarityRepository = CardRarityRepository()
        val elementRepository = ElementRepository()
        val inventoryTechniqueRepository = InventoryTechniqueRepository()
        val playerRepository = PlayerRepository()
        val playerCardRepository = PlayerCardRepository()
        val positionRepository = PositionRepository()
        val teamRepository = TeamRepository()
        val techniqueRepository = TechniqueRepository()
        val techniqueCardRepository = TechniqueCardRepository()
        val techniqueLearningRepository = TechniqueLearningRepository()
        val techniqueMasteryRepository = TechniqueMasteryRepository()
        val techniqueTypeRepository = TechniqueTypeRepository()
        val userRepository = UserRepository()
        val userCardRepository = UserCardRepository()
        val inventoryTechniqueService = InventoryTechniqueService(inventoryTechniqueRepository)
        val boosterService = BoosterService(boosterRepository, playerCardRepository, techniqueCardRepository, userCardRepository, inventoryTechniqueService, userRepository)
        val pricing = TechniqueLearningPricing(HoconApplicationConfig(
            com.typesafe.config.ConfigFactory.parseResources("technique-learning.conf").getConfig("inazuma.technique-learning")
        ))
        val profileRules = InazumaProfileRules(HoconApplicationConfig(
            com.typesafe.config.ConfigFactory.parseResources("profile.conf").getConfig("inazuma.profile")
        ))
        val userCardService = UserCardService(
            userCardRepository, inventoryTechniqueService, techniqueCardRepository, techniqueLearningRepository,
            userRepository, pricing
        )
        val debugService = DebugService(
            playerCardRepository, techniqueCardRepository, userCardRepository,
            inventoryTechniqueRepository, techniqueLearningRepository, userRepository, userCardService
        )

        val server = embeddedServer(Netty, host = "127.0.0.1", port = 0) {
            intercept(ApplicationCallPipeline.Plugins) {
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
                    marketRealtimeRoutes(broker, notices, clock)
                    if (fullRoutes) {
                        lineupRoutes(lineups)
                        boosterRoutes(boosterService = boosterService)
                        cardStuffRoutes(cardStuffService = CardStuffService(cardRarityRepository))
                        debugRoutes(debugService, isAdmin = { false })
                        elementRoutes(elementService = ElementService(elementRepository))
                        inazumaUserRoutes(userService = UserService(userRepository, profileRules))
                        playerRoutes(playerService = PlayerService(playerRepository))
                        playerCardRoutes(playerCardService = PlayerCardService(playerCardRepository))
                        positionRoutes(positionService = PositionService(positionRepository))
                        teamRoutes(teamService = TeamService(teamRepository))
                        techniqueRoutes(techniqueService = TechniqueService(techniqueRepository, pricing))
                        techniqueCardRoutes(techniqueCardService = TechniqueCardService(techniqueCardRepository, inventoryTechniqueService))
                        techniqueStuffRoutes(techniqueStuffService = TechniqueStuffService(techniqueTypeRepository, techniqueMasteryRepository))
                        userCardRoutes(userCardService = userCardService, lineups = lineups)
                    }
                }
            }
        }.start(wait = false)
        val port = runBlocking { server.resolvedConnectors().single().port }
        val until = System.currentTimeMillis() + 5000
        while (relay.state.get() != RelayState.CONNECTED && System.currentTimeMillis() < until) Thread.sleep(20)
        assertEquals(RelayState.CONNECTED, relay.state.get())
        return ServerHandle(server, port, broker, relay)
    }

    private fun openSse(client: HttpClient, port: Int, token: String): SseHandle {
        val req = HttpRequest.newBuilder(URI("http://127.0.0.1:$port/api/inazuma/market/events"))
            .header("Authorization", "Bearer $token")
            .header("Accept", "text/event-stream")
            .GET().build()
        val resp = client.send(req, HttpResponse.BodyHandlers.ofInputStream())
        assertEquals(200, resp.statusCode())
        val received = CopyOnWriteArrayList<Triple<Long, String, JsonObject>>()
        val connected = CountDownLatch(1)
        val stream = resp.body()
        val t = Thread {
            try {
                BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { br ->
                    var eventName = "message"
                    val data = StringBuilder()
                    while (!Thread.currentThread().isInterrupted) {
                        val line = br.readLine() ?: break
                        when {
                            line.startsWith(":") -> Unit
                            line.startsWith("event:") -> eventName = line.removePrefix("event:").trim()
                            line.startsWith("data:") -> {
                                if (data.isNotEmpty()) data.append('\n')
                                data.append(line.removePrefix("data:").trim())
                            }
                            line.isEmpty() -> {
                                if (data.isNotEmpty()) {
                                    val json = Json.parseToJsonElement(data.toString()).jsonObject
                                    received += Triple(System.nanoTime(), eventName, json)
                                    if (eventName == "connected") connected.countDown()
                                    data.setLength(0)
                                    eventName = "message"
                                }
                            }
                        }
                    }
                }
            } catch (_: Exception) {}
        }
        t.isDaemon = true
        t.start()
        return SseHandle(received, connected, t) { runCatching { stream.close() } }
    }

    private fun httpCall(
        client: HttpClient,
        port: Int,
        alg: Algorithm,
        actor: UUID,
        method: String,
        path: String,
        body: String? = null,
        expectedStatus: Int = 200
    ): Pair<String, JsonObject> {
        val bld = HttpRequest.newBuilder(URI("http://127.0.0.1:$port/api/inazuma/market/$path"))
            .header("Authorization", "Bearer " + JWT.create().withSubject(actor.toString()).sign(alg))
        if (method == "POST") bld.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body ?: "{}"))
        else bld.GET()
        val resp = client.send(bld.build(), HttpResponse.BodyHandlers.ofString())
        val raw = resp.body()
        assertEquals(expectedStatus, resp.statusCode(), "path=$path status=${resp.statusCode()} body=$raw")
        val json = if (raw.isBlank()) buildJsonObject {} else Json.parseToJsonElement(raw).jsonObject
        return raw to json
    }

    private fun Connection.seedExtraCards() {
        sql("""
            INSERT INTO user_data(user_id, gold, badge) VALUES ('$fifth', 1000, 0) ON CONFLICT (user_id) DO NOTHING;
            INSERT INTO user_card(id, user_id, player_card_id, is_locked, is_favorite)
            SELECT i, CASE WHEN i < 40 THEN '$c' WHEN i < 50 THEN '$d' WHEN i < 60 THEN '$fifth'
                           WHEN i < 200 THEN '$a' ELSE '$b' END::uuid,
                   5000000001, false, false
            FROM generate_series(30, 210) i ON CONFLICT (id) DO NOTHING;
        """)
    }

    private fun Connection.number(q: String) = createStatement().use { st ->
        st.executeQuery(q).use { assertTrue(it.next(), q); it.getLong(1) }
    }

    private fun Connection.offerTarget(adId: Long, user: UUID) = createStatement().use { st ->
        st.executeQuery("SELECT id, version FROM trade_offer WHERE ad_id=$adId AND user_id='$user' AND state_id IN (1,2)").use {
            assertTrue(it.next(), "No open offer for ad=$adId user=$user")
            Target(it.getLong(1), it.getLong(2))
        }
    }

    // ============================================================================================
    // B1 · Preuve du mécanisme de relais sur préparation sans withBroker + dédoublonnage ACK mixte
    // ============================================================================================
    @Test fun b1RelayOrderingAndAckEchoDeduplication() = scenario {
        val alg = Algorithm.HMAC256(UUID.randomUUID().toString())
        val inst = startServer(alg, pollMs = 50)
        val client = HttpClient.newHttpClient()
        val tokB = JWT.create().withSubject(b.toString()).sign(alg)
        val device = openSse(client, inst.port, tokB)
        device.awaitConnected()
        try {
            // Seed initial notice that will expire at exactly +7 days
            MarketRealtimeDispatch.withBroker(inst.broker) {
                marketWrite(clock = clock) {
                    notices.record(this, UUID.randomUUID(), b, Outcome.AUCTION_WON, listOf(5000000001L), amount = 30)
                }
            }
            val expiredId = httpCall(client, inst.port, alg, b, "GET", "notices").second["notices"]!!
                .jsonArray.single().jsonObject["id"]!!.jsonPrimitive.content
            val wait1 = System.currentTimeMillis() + 2000
            while ((inst.relay.receivedNotifyCount.get() < 1 || inst.broker.echoDedupCount.get() < 1) && System.currentTimeMillis() < wait1) Thread.sleep(10)
            assertEquals(1L, inst.relay.receivedNotifyCount.get())
            assertEquals(1L, inst.broker.echoDedupCount.get(), "withBroker write MUST be echo-deduplicated")

            time = start + rules.retention

            // Preparation WITHOUT withBroker -> NOT marked seen in inst.broker, delivered via PG LISTEN/NOTIFY with noticeIds=[own]!
            val relayBeforePrep = inst.relay.receivedNotifyCount.get()
            val dedupBeforePrep = inst.broker.echoDedupCount.get()
            val idxBeforePrep = device.received.size
            marketWrite(clock = clock) {
                for (owner in listOf(a, b)) {
                    notices.record(this, UUID.randomUUID(), owner, Outcome.AUCTION_WON, listOf(5000000001L), amount = 30)
                }
            }
            val own = httpCall(client, inst.port, alg, b, "GET", "notices").second["notices"]!!
                .jsonArray.single().jsonObject["id"]!!.jsonPrimitive.content
            val foreign = httpCall(client, inst.port, alg, a, "GET", "notices").second["notices"]!!
                .jsonArray.single().jsonObject["id"]!!.jsonPrimitive.content

            val prepNotice = device.awaitEvent(fromIndex = idxBeforePrep) {
                it["type"]?.jsonPrimitive?.content == "notices.changed" &&
                    it["noticeIds"]?.jsonArray?.map { n -> n.jsonPrimitive.content } == listOf(own)
            }
            val prepBatchId = prepNotice["id"]!!.jsonPrimitive.content.substringBefore(':')
            device.awaitEvent(fromIndex = idxBeforePrep) {
                it["type"]?.jsonPrimitive?.content == "alerts.changed" &&
                    it["id"]!!.jsonPrimitive.content.substringBefore(':') == prepBatchId
            }
            // Confirm relay processed prep (+1) WITHOUT echo-dedup (dedup unchanged!) -> proves why un-awaited prep could race into silence window!
            assertEquals(relayBeforePrep + 1, inst.relay.receivedNotifyCount.get())
            assertEquals(dedupBeforePrep, inst.broker.echoDedupCount.get())

            // Mixed ACK -> delivered once locally (noticeIds=null), relay echo deduplicated (+1)
            val relayBeforeAck = inst.relay.receivedNotifyCount.get()
            val dedupBeforeAck = inst.broker.echoDedupCount.get()
            val idxBeforeAck = device.received.size
            val mixed = """{"ids":["$expiredId","$own","$foreign"]}"""
            httpCall(client, inst.port, alg, b, "POST", "notices/ack", mixed)
            val ackNotice = device.awaitEvent(fromIndex = idxBeforeAck) {
                it["type"]?.jsonPrimitive?.content == "notices.changed" && it["noticeIds"] == null
            }
            val ackBatchId = ackNotice["id"]!!.jsonPrimitive.content.substringBefore(':')
            assertNotEquals(prepBatchId, ackBatchId)
            val wait2 = System.currentTimeMillis() + 2000
            while ((inst.relay.receivedNotifyCount.get() < relayBeforeAck + 1 || inst.broker.echoDedupCount.get() < dedupBeforeAck + 1) && System.currentTimeMillis() < wait2) Thread.sleep(10)
            assertEquals(relayBeforeAck + 1, inst.relay.receivedNotifyCount.get())
            assertEquals(dedupBeforeAck + 1, inst.broker.echoDedupCount.get())

            // Repeat & expired-only -> ZERO pg_notify, ZERO SSE event
            val relayBeforeSilent = inst.relay.receivedNotifyCount.get()
            val idxBeforeSilent = device.received.size
            httpCall(client, inst.port, alg, b, "POST", "notices/ack", mixed)
            httpCall(client, inst.port, alg, b, "POST", "notices/ack", """{"ids":["$expiredId"]}""")
            Thread.sleep(250)
            assertEquals(relayBeforeSilent, inst.relay.receivedNotifyCount.get())
            assertTrue(device.received.drop(idxBeforeSilent).none { it.third["type"]?.jsonPrimitive?.content in setOf("notices.changed", "alerts.changed") })
            println("B1_RELAY_ORDER_PROVED prepBatchId=$prepBatchId ackBatchId=$ackBatchId relay=${inst.relay.receivedNotifyCount.get()} dedup=${inst.broker.echoDedupCount.get()}")
        } finally {
            device.close()
            inst.stop()
        }
    }

    // ============================================================================================
    // B3 · Cas métier du §9 (C09-05, C09-06, C09-07, C09-09, C09-10) et atomicité Z09
    // ============================================================================================

    /** C09-05: Dès le dernier retrait en décision, perte d'accès du dernier sortant, clôture, libération et délai vendeur. */
    @Test fun b3_c09_05_lastWithdrawalInDecisionRevokesAccessAndSetsSellerCooldown() = scenario {
        seedExtraCards()
        val alg = Algorithm.HMAC256(UUID.randomUUID().toString())
        val inst = startServer(alg)
        val client = HttpClient.newHttpClient()
        try {
            // Prepare Trade #1 (A card #10) with 2 validated offers (B=#21, D=#40) + neutral witness C (#30, gold=1000)
            trade.publish(a, key(), listOf(10L), 30L)
            trade.mutate(b, key(), 1L, 1L, CREATE, lot = listOf(21L))
            trade.mutate(d, key(), 1L, 2L, CREATE, lot = listOf(40L))
            trade.mutate(a, key(), 1L, 3L, VALIDATE, offerTarget(1L, b))
            trade.mutate(a, key(), 1L, 4L, VALIDATE, offerTarget(1L, d))

            time = start.plusSeconds(1800)
            runBlocking { deadlines.sweep() }
            verify("(SELECT state_id=3 AND decision_at='${start.plusSeconds(3600)}' FROM ad WHERE id=1)")
            // Before withdrawals: A, B, D can read; witness C gets 404
            httpCall(client, inst.port, alg, a, "GET", "trades/1", expectedStatus = 200)
            httpCall(client, inst.port, alg, b, "GET", "trades/1", expectedStatus = 200)
            httpCall(client, inst.port, alg, d, "GET", "trades/1", expectedStatus = 200)
            httpCall(client, inst.port, alg, c, "GET", "trades/1", expectedStatus = 404)

            // First withdrawal (B): B immediately loses access, ad stays open in decision for A and D
            trade.mutate(b, key(), 1L, number("SELECT version FROM ad WHERE id=1"), WITHDRAW, offerTarget(1L, b))
            httpCall(client, inst.port, alg, b, "GET", "trades/1", expectedStatus = 404)
            httpCall(client, inst.port, alg, d, "GET", "trades/1", expectedStatus = 200)
            verify("EXISTS(SELECT FROM ad WHERE id=1 AND state_id=3) AND (SELECT is_locked FROM user_card WHERE id=10)")

            // Last withdrawal (D): IMMEDIATE closure, access loss for D (last withdrawing offeror!), release & 72h seller cooldown!
            val lastTarget = offerTarget(1L, d)
            val adVerBeforeLast = number("SELECT version FROM ad WHERE id=1")
            trade.mutate(d, key(), 1L, adVerBeforeLast, WITHDRAW, lastTarget)

            // Access loss for D (the last withdrawing offeror) on detail, MY_OFFERS, and direct mutation!
            val (_, dDetail) = httpCall(client, inst.port, alg, d, "GET", "trades/1", expectedStatus = 404)
            assertEquals(JsonPrimitive("missing_ad"), dDetail["code"])
            val (_, dMyOffers) = httpCall(client, inst.port, alg, d, "GET", "ads?tab=MY_OFFERS", expectedStatus = 200)
            assertTrue(dMyOffers["items"]!!.jsonArray.isEmpty(), "Last withdrawing offeror D must no longer see closed ad in MY_OFFERS")
            httpCall(client, inst.port, alg, a, "GET", "trades/1", expectedStatus = 404)
            httpCall(client, inst.port, alg, b, "GET", "trades/1", expectedStatus = 404)

            // SQL verification: closed, unlocked, seller cooldown=72h, offerors NO new cooldown, witness C untouched!
            verify("NOT EXISTS(TABLE ad) AND NOT EXISTS(TABLE trade_offer) AND NOT EXISTS(TABLE to_form) AND NOT EXISTS(TABLE auction_sale) AND NOT EXISTS(TABLE market_notification)")
            verify("(SELECT user_id='$a' AND NOT is_locked AND sale_available_at='${time + rules.cooldown}' FROM user_card WHERE id=10)")
            verify("(SELECT user_id='$b' AND NOT is_locked AND sale_available_at IS NULL FROM user_card WHERE id=21)")
            verify("(SELECT user_id='$d' AND NOT is_locked AND sale_available_at IS NULL FROM user_card WHERE id=40)")
            verify("(SELECT user_id='$c' AND NOT is_locked AND sale_available_at IS NULL FROM user_card WHERE id=30)")
            verify("(SELECT gold=1000 AND locked_gold=0 FROM user_data WHERE user_id='$c')")
        } finally {
            inst.stop()
        }
    }

    /** C09-06: Après refus puis rejet du même ensemble réordonné, réussir un remplacement réel avec nouveau choix d'anonymat (C09-18 préservé). */
    @Test fun b3_c09_06_rejectedReorderedThenRealReplacementWithNewAnonymity() = scenario {
        seedExtraCards()
        val alg = Algorithm.HMAC256(UUID.randomUUID().toString())
        val inst = startServer(alg)
        val client = HttpClient.newHttpClient()
        try {
            trade.publish(a, key(), listOf(10L), 30L, anonymous = false)
            // Offer 1 (identified: anonymous=false) -> rejected
            trade.mutate(b, key(), 1L, 1L, CREATE, lot = listOf(21L, 22L), anonymous = false)
            trade.mutate(a, key(), 1L, 2L, REJECT, offerTarget(1L, b))
            // Offer 2 (identified: anonymous=false) -> rejected (preserves C09-18 two-rejected sets!)
            trade.mutate(b, key(), 1L, 3L, CREATE, lot = listOf(200L), anonymous = false)
            trade.mutate(a, key(), 1L, 4L, REJECT, offerTarget(1L, b))

            // Attempt reordered set [22, 21] with anonymous=true -> MUST FAIL previously_rejected!
            val verAfterTwoRejects = number("SELECT version FROM ad WHERE id=1")
            rejected("previously_rejected") {
                trade.mutate(b, key(), 1L, verAfterTwoRejects, CREATE, lot = listOf(22L, 21L), anonymous = true)
            }
            assertEquals(JsonPrimitive(true), tradeDetail.check(1L, b, listOf(22L, 21L))["previouslyRejected"])
            // Second rejected set [200] also still rejected (C09-18)
            rejected("previously_rejected") {
                trade.mutate(b, key(), 1L, verAfterTwoRejects, CREATE, lot = listOf(200L), anonymous = true)
            }

            // Real replacement AFTER rejections: [21, 201] with NEW anonymity choice anonymous=true!
            trade.mutate(b, key(), 1L, verAfterTwoRejects, CREATE, lot = listOf(21L, 201L), anonymous = true)
            val newOffer = offerTarget(1L, b)
            verify("""(SELECT is_anonymous AND state_id=1 FROM trade_offer WHERE id=${newOffer.id})
                AND (SELECT array_agg(user_card_id ORDER BY user_card_id)=ARRAY[21,201]::bigint[] FROM to_form WHERE trade_offer_id=${newOffer.id})""")

            // Check exposed HTTP views for B (author), A (seller), and C (witness):
            val (_, bView) = httpCall(client, inst.port, alg, b, "GET", "trades/1")
            val bNewOfferJson = bView["offers"]!!.jsonArray.map { it.jsonObject }.single { it["id"]!!.jsonPrimitive.content == newOffer.id.toString() }
            assertEquals(JsonPrimitive(true), bNewOfferJson["myAnonymous"])
            assertEquals(JsonPrimitive(true), bNewOfferJson["isMine"])
            assertNull(bNewOfferJson["username"])
            assertEquals(setOf("21", "201"), bNewOfferJson["cards"]!!.jsonArray.map { it.jsonObject["userCardId"]!!.jsonPrimitive.content }.toSet())

            val (_, aView) = httpCall(client, inst.port, alg, a, "GET", "trades/1")
            val aNewOfferJson = aView["offers"]!!.jsonArray.map { it.jsonObject }.single { it["id"]!!.jsonPrimitive.content == newOffer.id.toString() }
            assertNull(aNewOfferJson["username"], "Anonymous replacement offer must omit username for seller A")
            assertFalse("Beta" in aNewOfferJson.toString() || "Anonyme" in aNewOfferJson.toString())
            // Earlier rejected offers remain identified ("Beta")
            val aRejectedOffers = aView["offers"]!!.jsonArray.map { it.jsonObject }.filter { it["state"]!!.jsonPrimitive.content == "REJECTED" }
            assertEquals(2, aRejectedOffers.size)
            assertTrue(aRejectedOffers.all { it["username"] == JsonPrimitive("Beta") })

            // Witness C unaffected
            verify("(SELECT user_id='$c' AND NOT is_locked FROM user_card WHERE id=30) AND (SELECT gold=1000 AND locked_gold=0 FROM user_data WHERE user_id='$c')")
        } finally {
            inst.stop()
        }
    }

    /** C09-07: Prix de départ égal à la réserve sans mise — vérifier séparément annulation possible et échéance sans vente. */
    @Test fun b3_c09_07_startingEqualsReserveNoBidsCancelAndExpirySeparately() = scenario {
        seedExtraCards()
        // Three auctions with startingPrice == reservePrice == 50, ZERO bids:
        // Ad 1 (#10, autoReject=true): cancelled voluntarily
        // Ad 2 (#11, autoReject=true): reaches end_at with 0 bids -> closed without sale
        // Ad 3 (#12, autoReject=false): reaches end_at with 0 bids -> closed without sale (NO decision phase!)
        engine.publish(a, key(), Publication(listOf(10L), 50L, 50L, 30L, autoReject = true))
        engine.publish(a, key(), Publication(listOf(11L), 50L, 50L, 30L, autoReject = true))
        engine.publish(a, key(), Publication(listOf(12L), 50L, 50L, 30L, autoReject = false))

        for (adId in 1L..3L) {
            val view = auctionDetail.read(adId, a)
            assertEquals(JsonNull, view["currentPrice"])
            assertEquals(JsonPrimitive(false), view["reserveReached"])
            assertEquals(JsonPrimitive(true), view["canCancel"])
        }

        // (a) Voluntary cancellation on Ad 1 (50 == 50, 0 bids)
        decide(AuctionAction.CANCEL, 1L, 1L)
        verify("NOT EXISTS(SELECT FROM ad WHERE id=1) AND NOT EXISTS(TABLE auction_sale) AND NOT EXISTS(TABLE market_notification)")
        verify("(SELECT user_id='$a' AND NOT is_locked AND sale_available_at='${start + rules.cooldown}' FROM user_card WHERE id=10)")

        // (b) Expiry on Ads 2 & 3 (50 == 50, 0 bids) -> NO sale, NO auction_sale, unlocked, 72h seller cooldown, 2 UNSOLD notices!
        time = start.plusSeconds(1800)
        runBlocking { deadlines.sweep() }
        verify("NOT EXISTS(TABLE ad) AND NOT EXISTS(TABLE bid) AND NOT EXISTS(TABLE auction_sale)")
        verify("(SELECT bool_and(user_id='$a' AND NOT is_locked AND sale_available_at='${time + rules.cooldown}') FROM user_card WHERE id IN (11,12))")
        verify("(SELECT count(*)=1 FROM user_card_owner WHERE user_card_id=11) AND (SELECT count(*)=1 FROM user_card_owner WHERE user_card_id=12)")
        verify("(SELECT gold=100 AND locked_gold=0 FROM user_data WHERE user_id='$a') AND (SELECT gold=1000 AND locked_gold=0 FROM user_data WHERE user_id='$b') AND (SELECT gold=1000 AND locked_gold=0 FROM user_data WHERE user_id='$c')")
        val aNotices = notices.pending(a)
        assertEquals(2, aNotices.size)
        assertTrue(aNotices.all { it.type == Outcome.AUCTION_UNSOLD && it.payload["role"] == JsonPrimitive("SELLER") })
        assertTrue(notices.pending(b).isEmpty() && notices.pending(c).isEmpty())
    }

    /** C09-09: Rapprocher meilleures mises par annonce du total immobilisé, dépense réelle, conservation des autres réservations et absence de double débit. */
    @Test fun b3_c09_09_concurrentBidsAndShopSpendReconcileBestBidsLockedAndDebit() = scenario {
        seedExtraCards()
        sql("UPDATE user_data SET gold=100, locked_gold=0, token=0 WHERE user_id='$b'")
        // Auction 1 (30m, reserve=45) and Auction 2 (60m, reserve=45)
        engine.publish(a, key(), Publication(listOf(10L), 5L, 45L, 30L, autoReject = true))
        engine.publish(a, key(), Publication(listOf(11L), 5L, 45L, 60L, autoReject = true))

        val bCardsBefore = number("SELECT count(*) FROM user_card WHERE user_id='$b'")
        val shop = BoosterService(
            BoosterRepository(), PlayerCardRepository(), TechniqueCardRepository(),
            UserCardRepository(), InventoryTechniqueService(InventoryTechniqueRepository()), users,
            object : kotlin.random.Random() { override fun nextBits(bitCount: Int) = 0 }
        )
        var shopSucceeded = false
        val conflicts = ConcurrentLinkedQueue<String>()
        fun tryBid(adId: Long) {
            try { bid(b, adId, 1L, 45L) } catch (e: MarketConflict) { conflicts.add(e.code) }
        }
        race(
            { tryBid(1L) },
            { tryBid(2L) },
            {
                val res = shop.openBooster(b, 1)
                shopSucceeded = res.success
            }
        )
        assertTrue(conflicts.isEmpty(), "Both 45-gold bids fit inside 100 gold; conflicts=$conflicts")

        // Reconcile best bid per auction vs total locked_gold vs real shop spend (-10 + 29 = +19 gold, +1 token, +1 card)
        val expectedGoldBeforeSettle = if (shopSucceeded) 119L else 100L
        val expectedTokens = if (shopSucceeded) 1L else 0L
        val expectedCards = bCardsBefore + if (shopSucceeded) 1L else 0L
        verify("""(SELECT count(*)=2 AND sum(current_price)=90 FROM ad_auction WHERE ad_id IN (1,2) AND current_price=45)
            AND (SELECT count(*)=2 FROM bid WHERE user_id='$b' AND amount=45 AND auction_id IN (1,2))
            AND (SELECT gold=$expectedGoldBeforeSettle AND locked_gold=90 AND token=$expectedTokens FROM user_data WHERE user_id='$b')
            AND (SELECT count(*)=$expectedCards FROM user_card WHERE user_id='$b')
            AND (SELECT gold=1000 AND locked_gold=0 FROM user_data WHERE user_id='$c')""")

        // Settle Auction 1 at +30m while Auction 2 (+60m) remains open -> SINGLE debit of 45, Auction 2 reservation (45) preserved!
        time = start.plusSeconds(1800)
        runBlocking { deadlines.sweep() }
        val expectedGoldAfterSettle = expectedGoldBeforeSettle - 45L
        verify("""(SELECT count(*)=1 FROM auction_sale WHERE price=45)
            AND (SELECT count(*)=1 FROM ad WHERE id=2 AND state_id=2)
            AND (SELECT gold=$expectedGoldAfterSettle AND locked_gold=45 FROM user_data WHERE user_id='$b')
            AND (SELECT gold=145 AND locked_gold=0 FROM user_data WHERE user_id='$a')
            AND (SELECT gold=1000 AND locked_gold=0 FROM user_data WHERE user_id='$c')
            AND (SELECT user_id='$b' AND NOT is_locked FROM user_card WHERE id=10)
            AND (SELECT user_id='$a' AND is_locked FROM user_card WHERE id=11)""")
        // Second sweep -> zero double debit!
        runBlocking { deadlines.sweep() }
        verify("(SELECT gold=$expectedGoldAfterSettle AND locked_gold=45 FROM user_data WHERE user_id='$b') AND (SELECT count(*)=1 FROM auction_sale)")
        println("B3_C09_09 shopSucceeded=$shopSucceeded bGoldBeforeSettle=$expectedGoldBeforeSettle bGoldAfterSettle=$expectedGoldAfterSettle bLockedAfterSettle=45")
    }

    /** C09-10: Deux validations concurrentes sur une carte commune (#200) avec au moins une carte non partagée dans chaque lot (#201 vs #202). */
    @Test fun b3_c09_10_concurrentValidationsSharedCardWithUnsharedCardsEachLot() = scenario {
        seedExtraCards()
        val alg = Algorithm.HMAC256(UUID.randomUUID().toString())
        val inst = startServer(alg)
        val client = HttpClient.newHttpClient()
        try {
            // Ad 1 (A #100), Ad 2 (A #101), Ad 3 (A #102 unrelated)
            trade.publish(a, key(), listOf(100L), 30L)
            trade.publish(a, key(), listOf(101L), 30L)
            trade.publish(a, key(), listOf(102L), 30L)

            // Competing offers by B sharing card #200, EACH with a distinct non-shared card (#201 vs #202):
            trade.mutate(b, key(), 1L, 1L, CREATE, lot = listOf(200L, 201L))
            trade.mutate(b, key(), 2L, 1L, CREATE, lot = listOf(200L, 202L))
            // Unrelated offers that must be preserved untouched: D (#40) on Ad 1, B (#203) on Ad 3
            trade.mutate(d, key(), 1L, 2L, CREATE, lot = listOf(40L))
            trade.mutate(b, key(), 3L, 1L, CREATE, lot = listOf(203L))

            val off1 = offerTarget(1L, b)
            val off2 = offerTarget(2L, b)
            val offD = offerTarget(1L, d)
            val offB3 = offerTarget(3L, b)
            val ad1Ver = number("SELECT version FROM ad WHERE id=1")
            val ad2Ver = number("SELECT version FROM ad WHERE id=2")

            val winners = ConcurrentLinkedQueue<Long>()
            val losers = ConcurrentLinkedQueue<Pair<Long, String>>()
            fun tryValidate(adId: Long, ver: Long, target: Target) {
                try {
                    trade.mutate(a, key(), adId, ver, VALIDATE, target)
                    winners.add(adId)
                } catch (e: MarketConflict) {
                    losers.add(adId to e.code)
                }
            }
            race({ tryValidate(1L, ad1Ver, off1) }, { tryValidate(2L, ad2Ver, off2) })

            assertEquals(1, winners.size, "Exactly one concurrent validation must succeed; winners=$winners losers=$losers")
            assertEquals(1, losers.size)
            val winnerAd = winners.single()
            val (loserAd, loserCode) = losers.single()
            assertTrue(loserCode in setOf("selection_changed", "card_engaged"), "Unexpected loser conflict code: $loserCode")

            val winnerOffer = if (winnerAd == 1L) off1.id else off2.id
            val loserOffer = if (winnerAd == 1L) off2.id else off1.id
            val winnerUnshared = if (winnerAd == 1L) 201L else 202L
            val loserUnshared = if (winnerAd == 1L) 202L else 201L

            // Dynamically verify EVERY card, offer, and to_form link from the ACTUAL winner!
            verify("""(SELECT state_id=2 FROM trade_offer WHERE id=$winnerOffer)
                AND NOT EXISTS(SELECT FROM trade_offer WHERE id=$loserOffer)
                AND NOT EXISTS(SELECT FROM to_form WHERE trade_offer_id=$loserOffer)
                AND NOT EXISTS(SELECT FROM to_form WHERE user_card_id=$loserUnshared)
                AND (SELECT count(*)=3 FROM trade_offer)
                AND (SELECT array_agg(user_card_id ORDER BY user_card_id)=ARRAY[200,$winnerUnshared]::bigint[] FROM to_form WHERE trade_offer_id=$winnerOffer)
                AND (SELECT bool_and(user_id='$b' AND is_locked) FROM user_card WHERE id IN (200,$winnerUnshared))
                AND (SELECT user_id='$b' AND NOT is_locked FROM user_card WHERE id=$loserUnshared)
                AND (SELECT state_id=1 FROM trade_offer WHERE id=${offD.id})
                AND (SELECT state_id=1 FROM trade_offer WHERE id=${offB3.id})
                AND (SELECT user_id='$d' AND NOT is_locked FROM user_card WHERE id=40)
                AND (SELECT user_id='$b' AND NOT is_locked FROM user_card WHERE id=203)
                AND (SELECT user_id='$c' AND NOT is_locked FROM user_card WHERE id=30)""")

            // Verify exposed HTTP views match SQL!
            val (_, winView) = httpCall(client, inst.port, alg, a, "GET", "trades/$winnerAd")
            val (_, loseView) = httpCall(client, inst.port, alg, a, "GET", "trades/$loserAd")
            assertTrue(winView["offers"]!!.jsonArray.any { it.jsonObject["id"]!!.jsonPrimitive.content == winnerOffer.toString() && it.jsonObject["state"] == JsonPrimitive("VALIDATED") })
            assertTrue(loseView["offers"]!!.jsonArray.none { it.jsonObject["id"]!!.jsonPrimitive.content == loserOffer.toString() })
            println("B3_C09_10 winnerAd=$winnerAd winnerOffer=$winnerOffer loserAd=$loserAd loserOffer=$loserOffer loserCode=$loserCode winnerUnshared=$winnerUnshared loserUnshared=$loserUnshared")
        } finally {
            inst.stop()
        }
    }

    /** Z09 · Échec au cours du traitement transactionnel sur le banc jetable -> retour atomique complet -> reprise unique réussie (enchère + échange + témoin C). */
    @Test fun b3_z09_midTransactionFailureRollbackAndUniqueRetry() = scenario {
        seedExtraCards()
        val alg = Algorithm.HMAC256(UUID.randomUUID().toString())
        val inst = startServer(alg)
        val client = HttpClient.newHttpClient()
        try {
            // (a) Auction mid-tx failure on settlement (card #10 in valid lineup #1, reserve=30, B bids 30)
            sql("UPDATE user_card SET is_favorite=true WHERE id=10")
            engine.publish(a, key(), Publication(listOf(10L), 5L, 30L, 30L, autoReject = true))
            bid(b, 1L, 1L, 30L)
            // (b) Trade mid-tx failure on explicit ACCEPT (card #11 <-> B card #21)
            trade.publish(a, key(), listOf(11L), 60L)
            trade.mutate(b, key(), 2L, 1L, CREATE, lot = listOf(21L))
            trade.mutate(a, key(), 2L, 2L, VALIDATE, offerTarget(2L, b))

            // Inject mid-tx failure trigger on market_notification (fires AFTER transfers/gold/auction_sale/lineup detach!)
            sql("""
                CREATE FUNCTION z09_mid_tx_abort() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN RAISE EXCEPTION 'z09_injected_mid_tx_fault'; END $$;
                CREATE TRIGGER trg_z09_abort BEFORE INSERT ON market_notification
                    FOR EACH ROW EXECUTE FUNCTION z09_mid_tx_abort();
            """)

            val events = CopyOnWriteArrayList<Invalidation>()
            val listener: (Invalidation) -> Unit = { events.add(it) }
            MarketEvents.listeners.add(listener)
            try {
                // Attempt 1 (Auction settlement at end_at): MUST FAIL & ROLLBACK COMPLETELY!
                time = start.plusSeconds(1800)
                val auctionErr = assertFailsWith<java.sql.SQLException> { deadlines.wake(1L) }
                assertContains(auctionErr.message!!, "z09_injected_mid_tx_fault")
                assertTrue(events.isEmpty(), "Rollback must emit ZERO invalidation events")
                verify("""EXISTS(SELECT FROM ad WHERE id=1) AND NOT EXISTS(TABLE auction_sale) AND NOT EXISTS(TABLE market_notification)
                    AND (SELECT user_id='$a' AND is_locked AND is_favorite FROM user_card WHERE id=10)
                    AND (SELECT count(*)=1 FROM user_card_owner WHERE user_card_id=10)
                    AND (SELECT count(*)=2 FROM lineup_player WHERE card_id=10) AND (SELECT is_valid FROM lineup WHERE id=1)
                    AND (SELECT gold=100 AND locked_gold=0 FROM user_data WHERE user_id='$a')
                    AND (SELECT gold=1000 AND locked_gold=30 FROM user_data WHERE user_id='$b')
                    AND (SELECT gold=1000 AND locked_gold=0 FROM user_data WHERE user_id='$c')""")
                // Exposed balance still shows B locked=30, A=100!
                val (_, bBalRollback) = httpCall(client, inst.port, alg, b, "GET", "balance")
                assertEquals(JsonPrimitive("1000"), bBalRollback["gold"])
                assertEquals(JsonPrimitive("30"), bBalRollback["lockedGold"])

                // Attempt 2 (Trade accept with explicit opKey): MUST FAIL & ROLLBACK COMPLETELY (including market_command!)
                val acceptOp = key()
                val offer2 = offerTarget(2L, b)
                val tradeVerBefore = number("SELECT version FROM ad WHERE id=2")
                val tradeErr = assertFailsWith<java.sql.SQLException> {
                    trade.mutate(a, acceptOp, 2L, tradeVerBefore, ACCEPT, offer2)
                }
                assertContains(tradeErr.message!!, "z09_injected_mid_tx_fault")
                assertTrue(events.isEmpty(), "Trade rollback must emit ZERO invalidation events")
                verify("""EXISTS(SELECT FROM ad WHERE id=2 AND version=$tradeVerBefore)
                    AND NOT EXISTS(SELECT FROM market_command WHERE operation_id='$acceptOp')
                    AND (SELECT user_id='$a' AND is_locked FROM user_card WHERE id=11)
                    AND (SELECT user_id='$b' AND is_locked FROM user_card WHERE id=21)
                    AND (SELECT count(*)=1 FROM user_card_owner WHERE user_card_id=11)
                    AND (SELECT count(*)=1 FROM user_card_owner WHERE user_card_id=21)
                    AND NOT EXISTS(TABLE market_notification)""")
                // Exposed HTTP detail of Trade #2 is still intact!
                val (_, tradeExposedAfterRollback) = httpCall(client, inst.port, alg, a, "GET", "trades/2")
                assertEquals(JsonPrimitive(tradeVerBefore.toString()), tradeExposedAfterRollback["version"])

                // Remove fault trigger -> RETRY BOTH -> UNIQUE SUCCESS!
                sql("DROP TRIGGER trg_z09_abort ON market_notification; DROP FUNCTION z09_mid_tx_abort()")

                assertTrue(deadlines.wake(1L))
                assertFalse(deadlines.wake(1L)) // Idempotent second pass
                val ack = buildJsonObject { put("ok", true) }
                assertEquals(ack, trade.mutate(a, acceptOp, 2L, tradeVerBefore, ACCEPT, offer2))
                assertEquals(ack, trade.mutate(a, acceptOp, 2L, tradeVerBefore, ACCEPT, offer2)) // Idempotent replay with same opKey!

                // Verify final unique effects on BOTH + witness C untouched!
                verify("""NOT EXISTS(TABLE ad)
                    AND (SELECT count(*)=1 FROM auction_sale WHERE price=30)
                    AND (SELECT count(*)=4 FROM market_notification)
                    AND (SELECT user_id='$b' AND NOT is_locked AND NOT is_favorite FROM user_card WHERE id=10)
                    AND NOT EXISTS(SELECT FROM lineup_player WHERE card_id=10) AND (SELECT NOT is_valid FROM lineup WHERE id=1)
                    AND (SELECT user_id='$b' AND NOT is_locked FROM user_card WHERE id=11)
                    AND (SELECT user_id='$a' AND NOT is_locked FROM user_card WHERE id=21)
                    AND (SELECT gold=130 AND locked_gold=0 FROM user_data WHERE user_id='$a')
                    AND (SELECT gold=970 AND locked_gold=0 FROM user_data WHERE user_id='$b')
                    AND (SELECT gold=1000 AND locked_gold=0 FROM user_data WHERE user_id='$c')
                    AND (SELECT user_id='$c' AND NOT is_locked FROM user_card WHERE id=30)""")
                httpCall(client, inst.port, alg, a, "GET", "auctions/1", expectedStatus = 404)
                httpCall(client, inst.port, alg, a, "GET", "trades/2", expectedStatus = 404)
            } finally {
                MarketEvents.listeners.remove(listener)
            }
        } finally {
            inst.stop()
        }
    }

    // ============================================================================================
    // B4 · Confidentialité, droits effectifs, transition publique -> décision privée -> clôture
    // ============================================================================================
    @Test fun b4ConfidentialityRightsAndPrivateTransition() = scenario {
        seedExtraCards()
        // Record past ownership of card #10 and #12 by D so D is ineligible by history (must NOT leak history/owner!)
        sql("INSERT INTO user_card_owner(user_card_id, user_id, acquired_at) VALUES (10, '$d', '2025-01-01T00:00:00Z'), (12, '$d', '2025-01-01T00:00:00Z')")

        val alg = Algorithm.HMAC256(UUID.randomUUID().toString())
        val inst = startServer(alg)
        val client = HttpClient.newHttpClient()
        val sseA = openSse(client, inst.port, JWT.create().withSubject(a.toString()).sign(alg))
        val sseB = openSse(client, inst.port, JWT.create().withSubject(b.toString()).sign(alg))
        val sseC = openSse(client, inst.port, JWT.create().withSubject(c.toString()).sign(alg))
        val sseD = openSse(client, inst.port, JWT.create().withSubject(d.toString()).sign(alg))
        listOf(sseA, sseB, sseC, sseD).forEach { it.awaitConnected() }

        fun assertNoLeaks(raw: String, forbidden: List<String>, label: String) {
            for (tok in forbidden) assertFalse(raw.contains(tok), "LEAK [$tok] in $label: ${raw.take(600)}")
        }
        val allUuids = listOf(a.toString(), b.toString(), c.toString(), d.toString(), fifth.toString())

        try {
            fun op(actor: UUID) = httpCall(client, inst.port, alg, actor, "POST", "operations", "{}").second["operationId"]!!.jsonPrimitive.content

            // 1) Ad 1: ANONYMOUS auction by A (#10, reserve=100, autoReject=false, 30m)
            httpCall(client, inst.port, alg, a, "POST", "auctions",
                """{"operationId":"${op(a)}","cards":["10"],"startingPrice":"10","reservePrice":"100","durationMinutes":30,"anonymous":true,"autoReject":false}""")
            // B favorites Ad 1 (private favorite of B — C & D must NEVER see isFavorite=true!)
            httpCall(client, inst.port, alg, b, "POST", "ads/1/favorite", """{"operationId":"${op(b)}","favorite":true}""")
            // C bids ANONYMOUSLY (30), then B bids IDENTIFIED (40) -> C is outbid former participant!
            httpCall(client, inst.port, alg, c, "POST", "auctions/1/bids", """{"operationId":"${op(c)}","version":"1","amount":"30","anonymous":true}""")
            httpCall(client, inst.port, alg, b, "POST", "auctions/1/bids", """{"operationId":"${op(b)}","version":"2","amount":"40","anonymous":false}""")

            // 2) Ad 2: IDENTIFIED auction by A (#11, reserve=50, 60m) with IDENTIFIED bid by B (60)
            httpCall(client, inst.port, alg, a, "POST", "auctions",
                """{"operationId":"${op(a)}","cards":["11"],"startingPrice":"10","reservePrice":"50","durationMinutes":60,"anonymous":false,"autoReject":true}""")
            httpCall(client, inst.port, alg, b, "POST", "auctions/2/bids", """{"operationId":"${op(b)}","version":"1","amount":"60","anonymous":false}""")

            // 3) Ad 3: ANONYMOUS trade by A (#12, 30m): B ANONYMOUS VALIDATED (#21), E IDENTIFIED VALIDATED (#50), C IDENTIFIED PENDING (#30 -> will be rejected at end_at!)
            httpCall(client, inst.port, alg, a, "POST", "trades",
                """{"operationId":"${op(a)}","cards":["12"],"durationMinutes":30,"anonymous":true}""")
            httpCall(client, inst.port, alg, b, "POST", "trades/3/offers", """{"operationId":"${op(b)}","version":"1","cards":["21"],"anonymous":true}""")
            httpCall(client, inst.port, alg, fifth, "POST", "trades/3/offers", """{"operationId":"${op(fifth)}","version":"2","cards":["50"],"anonymous":false}""")
            httpCall(client, inst.port, alg, c, "POST", "trades/3/offers", """{"operationId":"${op(c)}","version":"3","cards":["30"],"anonymous":false}""")
            val offB = offerTarget(3L, b)
            val offE = offerTarget(3L, fifth)
            httpCall(client, inst.port, alg, a, "POST", "trades/3/offers/${offB.id}/validate", """{"operationId":"${op(a)}","version":"4","offerVersion":"${offB.version}"}""")
            httpCall(client, inst.port, alg, a, "POST", "trades/3/offers/${offE.id}/validate", """{"operationId":"${op(a)}","version":"5","offerVersion":"${offE.version}"}""")

            // 4) Ad 4: IDENTIFIED trade by A (#13, 60m)
            httpCall(client, inst.port, alg, a, "POST", "trades",
                """{"operationId":"${op(a)}","cards":["13"],"durationMinutes":60,"anonymous":false}""")

            // === COMPARE LISTS & DETAILS DURING PUBLIC ACTIVE PHASE ===
            // List MARKET for B, C, D: check private favorites, past-owner eligibility, zero confidential fields!
            val (rawListB, listB) = httpCall(client, inst.port, alg, b, "GET", "ads?tab=MARKET")
            val (rawListC, listC) = httpCall(client, inst.port, alg, c, "GET", "ads?tab=MARKET")
            val (rawListD, listD) = httpCall(client, inst.port, alg, d, "GET", "ads?tab=MARKET")
            for ((lbl, raw) in listOf("listB" to rawListB, "listC" to rawListC, "listD" to rawListD)) {
                assertNoLeaks(raw, allUuids + listOf("Alpha", "Beta", "Gamma", "Delta", "Epsilon", "Anonyme", "reservePrice", "autoReject", "userId", "userCardId"), lbl)
            }
            val ad1InB = listB["items"]!!.jsonArray.map { it.jsonObject }.single { it["id"] == JsonPrimitive("1") }
            val ad1InC = listC["items"]!!.jsonArray.map { it.jsonObject }.single { it["id"] == JsonPrimitive("1") }
            val ad1InD = listD["items"]!!.jsonArray.map { it.jsonObject }.single { it["id"] == JsonPrimitive("1") }
            assertEquals(JsonPrimitive(true), ad1InB["isFavorite"])
            assertEquals(JsonPrimitive(false), ad1InC["isFavorite"], "C must NOT see B's private favorite")
            assertEquals(JsonPrimitive(false), ad1InD["isFavorite"], "D must NOT see B's private favorite")
            assertEquals(JsonPrimitive(false), ad1InB["ineligibleByHistory"])
            assertEquals(JsonPrimitive(true), ad1InD["ineligibleByHistory"], "Past owner D must see legitimate personal ineligibility flag")

            // Detail Ad 1 (ANONYMOUS auction) across A, B, C, D:
            val (rawA1, detA1) = httpCall(client, inst.port, alg, a, "GET", "auctions/1")
            val (rawB1, detB1) = httpCall(client, inst.port, alg, b, "GET", "auctions/1")
            val (rawC1, detC1) = httpCall(client, inst.port, alg, c, "GET", "auctions/1")
            val (rawD1, detD1) = httpCall(client, inst.port, alg, d, "GET", "auctions/1")

            // Authorized presence for A (seller): reservePrice & autoReject & cooldown present, sellerName absent (anonymous!)
            assertEquals(JsonPrimitive("100"), detA1["reservePrice"])
            assertEquals(JsonPrimitive(false), detA1["autoReject"])
            assertEquals(JsonPrimitive(72), detA1["resaleCooldownHours"])
            assertNull(detA1["sellerName"])
            assertNoLeaks(rawA1, allUuids + listOf("Alpha", "Gamma", "Anonyme", "userId", "userCardId", "obtainedAt"), "detA1")
            assertEquals(JsonPrimitive("Beta"), detA1["bids"]!!.jsonArray[0].jsonObject["username"])
            assertNull(detA1["bids"]!!.jsonArray[1].jsonObject["username"])

            // Non-sellers (B, C, D): reservePrice, autoReject, resaleCooldownHours, Alpha, Gamma, Anonyme, UUIDs ABSENT!
            for ((lbl, raw, det) in listOf(Triple("detB1", rawB1, detB1), Triple("detC1", rawC1, detC1), Triple("detD1", rawD1, detD1))) {
                assertNoLeaks(raw, allUuids + listOf("Alpha", "Gamma", "Anonyme", "reservePrice", "autoReject", "resaleCooldownHours", "userId", "userCardId", "obtainedAt"), lbl)
                assertNull(det["sellerName"])
                assertEquals(JsonPrimitive("Beta"), det["bids"]!!.jsonArray[0].jsonObject["username"])
                assertNull(det["bids"]!!.jsonArray[1].jsonObject["username"])
            }
            assertEquals(JsonPrimitive(true), detB1["isFavorite"])
            assertEquals(JsonPrimitive(false), detC1["isFavorite"])
            assertEquals(JsonPrimitive(false), detD1["isFavorite"])
            assertEquals(JsonPrimitive(true), detC1["myAnonymous"])
            assertEquals(JsonPrimitive(false), detD1["canBid"])

            // Detail Ad 2 (IDENTIFIED auction): sellerName="Alpha" PRESENT for all; reservePrice ONLY for A!
            val (_, detA2) = httpCall(client, inst.port, alg, a, "GET", "auctions/2")
            val (rawC2, detC2) = httpCall(client, inst.port, alg, c, "GET", "auctions/2")
            assertEquals(JsonPrimitive("Alpha"), detA2["sellerName"])
            assertEquals(JsonPrimitive("50"), detA2["reservePrice"])
            assertEquals(JsonPrimitive("Alpha"), detC2["sellerName"])
            assertNull(detC2["reservePrice"])
            assertNoLeaks(rawC2, allUuids + listOf("reservePrice", "autoReject", "userId", "userCardId"), "detC2")

            // Detail Ad 3 (ANONYMOUS trade) across A, B, C, D:
            val (rawA3, detA3) = httpCall(client, inst.port, alg, a, "GET", "trades/3")
            val (rawB3, detB3) = httpCall(client, inst.port, alg, b, "GET", "trades/3")
            val (rawC3, detC3) = httpCall(client, inst.port, alg, c, "GET", "trades/3")
            val (rawD3, detD3) = httpCall(client, inst.port, alg, d, "GET", "trades/3")
            for ((lbl, raw, det) in listOf(Triple("detA3", rawA3, detA3), Triple("detB3", rawB3, detB3), Triple("detC3", rawC3, detC3), Triple("detD3", rawD3, detD3))) {
                assertNoLeaks(raw, allUuids + listOf("Alpha", "Beta", "Anonyme", "userId", "obtainedAt"), lbl)
                assertNull(det["sellerName"])
                // Identified offers (Gamma & Epsilon) present; anonymous offer (B) has NO username!
                val offers = det["offers"]!!.jsonArray.map { it.jsonObject }
                assertTrue(offers.any { it["username"] == JsonPrimitive("Gamma") })
                assertTrue(offers.any { it["username"] == JsonPrimitive("Epsilon") })
                val anonOffer = offers.single { it["id"] == JsonPrimitive(offB.id.toString()) }
                assertNull(anonOffer["username"])
                if (lbl != "detB3") assertNull(anonOffer["myAnonymous"])
                if (lbl != "detC3") assertFalse("userCardId" in raw, "Only editable own PENDING offer exposes userCardId ($lbl)")
            }
            assertEquals(JsonPrimitive(true), detB3["offers"]!!.jsonArray.map { it.jsonObject }.single { it["id"] == JsonPrimitive(offB.id.toString()) }["myAnonymous"])
            assertEquals(JsonPrimitive(false), detD3["canOffer"])

            // Detail Ad 4 (IDENTIFIED trade): sellerName="Alpha" present!
            val (_, detC4) = httpCall(client, inst.port, alg, c, "GET", "trades/4")
            assertEquals(JsonPrimitive("Alpha"), detC4["sellerName"])
            assertNull(detC4["resaleCooldownHours"])

            // === TRANSITION PUBLIC -> PRIVATE AWAITING_DECISION (+1800s) ===
            val idxA = sseA.received.size
            val idxB = sseB.received.size
            val idxC = sseC.received.size
            val idxD = sseD.received.size
            time = start.plusSeconds(1800)
            MarketRealtimeDispatch.withBroker(inst.broker) {
                runBlocking { deadlines.sweep() }
            }
            verify("(SELECT state_id=3 FROM ad WHERE id=1) AND (SELECT state_id=3 FROM ad WHERE id=3)")

            // SSE assertions: A & B receive private AWAITING_DECISION + toast:decision;
            // C (former outbid bidder on #1 & rejected PENDING offeror on #3) & D receive ONLY legitimate ad.access_lost (+ C own offer_rejected), NEVER private decision update!
            sseA.awaitEvent(fromIndex = idxA) { it["type"] == JsonPrimitive("ad.updated") && it["adId"] == JsonPrimitive("1") && it["state"] == JsonPrimitive("AWAITING_DECISION") }
            sseB.awaitEvent(fromIndex = idxB) { it["type"] == JsonPrimitive("ad.updated") && it["adId"] == JsonPrimitive("1") && it["state"] == JsonPrimitive("AWAITING_DECISION") }
            sseC.awaitEvent(fromIndex = idxC) { it["type"] == JsonPrimitive("ad.access_lost") && it["adId"] == JsonPrimitive("1") }
            sseC.awaitEvent(fromIndex = idxC) { it["type"] == JsonPrimitive("ad.access_lost") && it["adId"] == JsonPrimitive("3") }
            sseD.awaitEvent(fromIndex = idxD) { it["type"] == JsonPrimitive("ad.access_lost") && it["adId"] == JsonPrimitive("1") }
            Thread.sleep(200)
            val cTransitionEvents = sseC.received.drop(idxC).map { it.third }
            val dTransitionEvents = sseD.received.drop(idxD).map { it.third }
            assertTrue(cTransitionEvents.none { it["type"] == JsonPrimitive("ad.updated") && it["adId"] in setOf(JsonPrimitive("1"), JsonPrimitive("3")) }, "Ineligible former participant C must NOT receive private ad.updated: $cTransitionEvents")
            assertTrue(cTransitionEvents.none { it["toastKind"] == JsonPrimitive("decision") }, "C must NOT receive decision toast: $cTransitionEvents")
            assertTrue(dTransitionEvents.none { it["type"] == JsonPrimitive("ad.updated") && it["adId"] in setOf(JsonPrimitive("1"), JsonPrimitive("3")) }, "D must NOT receive private ad.updated: $dTransitionEvents")
            assertNoLeaks(cTransitionEvents.toString(), allUuids + listOf("Alpha", "Beta", "reservePrice", "autoReject"), "sseC_transition")
            assertNoLeaks(dTransitionEvents.toString(), allUuids + listOf("Alpha", "Beta", "Gamma", "reservePrice", "autoReject"), "sseD_transition")

            // Lists during AWAITING_DECISION:
            // Public MARKET excludes #1 and #3 for everyone; MY_OFFERS & FAVORITES exclude #1 and #3 for ineligible C!
            for (actor in listOf(a, b, c, d)) {
                val mktIds = httpCall(client, inst.port, alg, actor, "GET", "ads?tab=MARKET").second["items"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content }
                assertFalse("1" in mktIds || "3" in mktIds, "Private decision ads must exit public MARKET for $actor: $mktIds")
            }
            val aMyAds = httpCall(client, inst.port, alg, a, "GET", "ads?tab=MY_ADS").second["items"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content }
            assertTrue("1" in aMyAds && "3" in aMyAds)
            val bMyOffers = httpCall(client, inst.port, alg, b, "GET", "ads?tab=MY_OFFERS").second["items"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content }
            val bFavs = httpCall(client, inst.port, alg, b, "GET", "ads?tab=FAVORITES").second["items"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content }
            assertTrue("1" in bMyOffers && "3" in bMyOffers && "1" in bFavs)
            val cMyOffers = httpCall(client, inst.port, alg, c, "GET", "ads?tab=MY_OFFERS").second["items"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content }
            assertFalse("1" in cMyOffers || "3" in cMyOffers, "Ineligible former participant C must lose #1 and #3 in MY_OFFERS: $cMyOffers")

            // Direct GET, POST /ads/recheck, and Role Actions during AWAITING_DECISION:
            assertEquals(JsonPrimitive("AWAITING_DECISION"), httpCall(client, inst.port, alg, a, "GET", "auctions/1").second["state"])
            assertEquals(JsonPrimitive("AWAITING_DECISION"), httpCall(client, inst.port, alg, b, "GET", "auctions/1").second["state"])
            httpCall(client, inst.port, alg, c, "GET", "auctions/1", expectedStatus = 404)
            httpCall(client, inst.port, alg, d, "GET", "auctions/1", expectedStatus = 404)
            assertEquals(JsonPrimitive("AWAITING_DECISION"), httpCall(client, inst.port, alg, a, "GET", "trades/3").second["state"])
            assertEquals(JsonPrimitive("AWAITING_DECISION"), httpCall(client, inst.port, alg, b, "GET", "trades/3").second["state"])
            httpCall(client, inst.port, alg, c, "GET", "trades/3", expectedStatus = 404)
            httpCall(client, inst.port, alg, d, "GET", "trades/3", expectedStatus = 404)

            val recheckB = httpCall(client, inst.port, alg, b, "GET", "ads?ids=1,3").second["items"]!!.jsonArray
            val recheckC = httpCall(client, inst.port, alg, c, "GET", "ads?ids=1,3").second["items"]!!.jsonArray
            assertEquals(2, recheckB.size)
            assertEquals(0, recheckC.size, "Recheck must return 0 items for ineligible former participant C")

            val ver1 = number("SELECT version FROM ad WHERE id=1")
            val ver3 = number("SELECT version FROM ad WHERE id=3")
            // Ineligible C cannot bid, accept, favorite, or offer on private ads -> 404 (no existence leak!)
            httpCall(client, inst.port, alg, c, "POST", "auctions/1/bids", """{"operationId":"${op(c)}","version":"$ver1","amount":"50"}""", expectedStatus = 404)
            httpCall(client, inst.port, alg, c, "POST", "auctions/1/accept", """{"operationId":"${op(c)}","version":"$ver1"}""", expectedStatus = 404)
            httpCall(client, inst.port, alg, c, "POST", "ads/1/favorite", """{"operationId":"${op(c)}","favorite":true}""", expectedStatus = 404)
            httpCall(client, inst.port, alg, c, "POST", "trades/3/offers", """{"operationId":"${op(c)}","version":"$ver3","cards":["31"]}""", expectedStatus = 404)
            // Authorized non-seller B cannot accept (403) or bid in decision (409)
            httpCall(client, inst.port, alg, b, "POST", "auctions/1/accept", """{"operationId":"${op(b)}","version":"$ver1"}""", expectedStatus = 403)
            httpCall(client, inst.port, alg, b, "POST", "auctions/1/bids", """{"operationId":"${op(b)}","version":"$ver1","amount":"50"}""", expectedStatus = 409)
            // Seller A cannot cancel in decision (409), CAN accept!
            httpCall(client, inst.port, alg, a, "POST", "auctions/1/cancel", """{"operationId":"${op(a)}","version":"$ver1"}""", expectedStatus = 409)

            // === CLOSURE & AUTHORIZED NOTICES AFTER DELETION ===
            httpCall(client, inst.port, alg, a, "POST", "auctions/1/accept", """{"operationId":"${op(a)}","version":"$ver1"}""", expectedStatus = 200)
            val offBNow = offerTarget(3L, b)
            httpCall(client, inst.port, alg, a, "POST", "trades/3/offers/${offBNow.id}/accept",
                """{"operationId":"${op(a)}","version":"$ver3","offerVersion":"${offBNow.version}"}""", expectedStatus = 200)

            // Both ads deleted -> 404 for ALL accounts
            for (actor in listOf(a, b, c, d, fifth)) {
                httpCall(client, inst.port, alg, actor, "GET", "auctions/1", expectedStatus = 404)
                httpCall(client, inst.port, alg, actor, "GET", "trades/3", expectedStatus = 404)
            }

            // Authorized notices after deletion: A & B receive ONLY their own completion notices with ZERO leaked identities; C & D & E receive ZERO!
            val (rawNotA, notA) = httpCall(client, inst.port, alg, a, "GET", "notices")
            val (rawNotB, notB) = httpCall(client, inst.port, alg, b, "GET", "notices")
            val (_, notC) = httpCall(client, inst.port, alg, c, "GET", "notices")
            val (_, notD) = httpCall(client, inst.port, alg, d, "GET", "notices")
            val (_, notE) = httpCall(client, inst.port, alg, fifth, "GET", "notices")

            assertEquals(setOf("AUCTION_SOLD", "TRADE_COMPLETED"), notA["notices"]!!.jsonArray.map { it.jsonObject["type"]!!.jsonPrimitive.content }.toSet())
            assertEquals(setOf("AUCTION_WON", "TRADE_COMPLETED"), notB["notices"]!!.jsonArray.map { it.jsonObject["type"]!!.jsonPrimitive.content }.toSet())
            assertTrue(notC["notices"]!!.jsonArray.isEmpty(), "Former ineligible participant C must receive 0 notices")
            assertTrue(notD["notices"]!!.jsonArray.isEmpty(), "Witness D must receive 0 notices")
            assertTrue(notE["notices"]!!.jsonArray.isEmpty(), "Rejected competing offeror E must receive 0 durable notices")
            assertNoLeaks(rawNotA, allUuids + listOf("Alpha", "Beta", "Gamma", "Delta", "Epsilon", "Anonyme", "reservePrice", "autoReject"), "noticesA")
            assertNoLeaks(rawNotB, allUuids + listOf("Alpha", "Beta", "Gamma", "Delta", "Epsilon", "Anonyme", "reservePrice", "autoReject"), "noticesB")

            // Persist redacted raw proof artifact if MARKET_LOT10B_OUT_DIR is set
            val outDir = System.getenv("MARKET_LOT10B_OUT_DIR")
            if (!outDir.isNullOrBlank()) {
                val b4Dir = File(outDir, "b4-privacy")
                b4Dir.mkdirs()
                File(b4Dir, "b4-server-privacy-proof.json").writeText(prettyJson.encodeToString(buildJsonObject {
                    put("detA1_seller_anon_auction", detA1)
                    put("detB1_leader_anon_auction", detB1)
                    put("detC1_outbid_anon_auction", detC1)
                    put("detD1_pastOwner_anon_auction", detD1)
                    put("detC2_identified_auction", detC2)
                    put("detA3_seller_anon_trade", detA3)
                    put("detC3_pending_anon_trade", detC3)
                    put("detD3_pastOwner_anon_trade", detD3)
                    put("noticesA", notA)
                    put("noticesB", notB)
                    put("noticesC", notC)
                    put("noticesD", notD)
                    putJsonArray("sseC_transition") { cTransitionEvents.forEach { add(it) } }
                    putJsonArray("sseD_transition") { dTransitionEvents.forEach { add(it) } }
                }))
            }
            println("B4_SERVER_CONFIDENTIALITY_AND_TRANSITION_OK")
        } finally {
            listOf(sseA, sseB, sseC, sseD).forEach { it.close() }
            inst.stop()
        }
    }

    // ============================================================================================
    // B4 · Navigateur Chrome même contexte A -> B -> A sans vider les préférences + réponse tardive
    // ============================================================================================
    @Test fun b4BrowserSameContextSessionSwitchAndLateResponse() = scenario {
        val frontend = System.getenv("MARKET_BROWSER_FRONTEND")
        org.junit.Assume.assumeTrue("Local Chrome 10B B4 single-context A->B->A test", frontend != null)

        sql("""
            CREATE TABLE IF NOT EXISTS element(id bigint PRIMARY KEY, label text NOT NULL, image_url text NOT NULL);
            CREATE TABLE IF NOT EXISTS technique_type(id bigint PRIMARY KEY, label text NOT NULL, image_url text NOT NULL);
            CREATE TABLE IF NOT EXISTS booster_cooldown(id int PRIMARY KEY, cooldown int NOT NULL);
            CREATE TABLE IF NOT EXISTS booster_group(
                id int PRIMARY KEY, label text NOT NULL,
                is_displayed boolean NOT NULL, is_on_the_bill boolean NOT NULL, is_on_home boolean NOT NULL
            );
            INSERT INTO element(id, label, image_url) VALUES (1, 'Feu', '/images/inz-tcg/tokens/training-token.png'), (2, 'Montagne', '/images/inz-tcg/tokens/training-token.png') ON CONFLICT (id) DO NOTHING;
            INSERT INTO technique_type(id, label, image_url) VALUES (1, 'Tir', '/images/inz-tcg/tokens/training-token.png') ON CONFLICT (id) DO NOTHING;
            INSERT INTO booster_cooldown(id, cooldown) VALUES (1, 0) ON CONFLICT (id) DO NOTHING;
            INSERT INTO booster_group(id, label, is_displayed, is_on_the_bill, is_on_home) VALUES (1, 'Raimon', true, true, true) ON CONFLICT (id) DO NOTHING;
            UPDATE booster_family SET image_url='/images/inz-tcg/boosters/booster_raimon.png' WHERE id=1;
            UPDATE card_rarity SET color_class='rarity-legendary' WHERE id=5;
            INSERT INTO expansion(id, name) VALUES (2, 'Chrono') ON CONFLICT (id) DO NOTHING;
            INSERT INTO "position"(id, label, pitch_zone_id) VALUES (2, 'MIL', 1), (4, 'GAR', 1) ON CONFLICT (id) DO NOTHING;
            INSERT INTO player(id, name, element_id) VALUES (2, 'Mark Evans', 2), (3, 'Axel Blaze', 1) ON CONFLICT (id) DO NOTHING;
            INSERT INTO player_variant(id, nickname, description, player_id, position_id, second_position_id, energy, endurance, recovery, fight, combativeness, ardor) VALUES
                (2, 'Capitaine', 'Gardien', 2, 4, 2, 90, 92, 88, 5, 5, 5),
                (3, 'Buteur', 'Attaquant', 3, 1, 2, 94, 86, 84, 5, 4, 5)
            ON CONFLICT (id) DO NOTHING;
            INSERT INTO team(id, name, logo, is_real) VALUES (2, 'Raimon', '/images/inz-tcg/teams/raimon.png', true) ON CONFLICT (id) DO NOTHING;
            INSERT INTO player_card(id, title, image_url, is_available, can_be_full_art, rarity_id, expansion_id, player_id) VALUES
                (101, 'Gardien Legendaire', '/images/inz-tcg/cards/le_roi_des_gardiens_fullart.png', true, true, 5, 1, 2),
                (102, 'Tornade de Feu', '/images/inz-tcg/cards/l_attaquant_de_feu_fullart.jpg', true, true, 4, 2, 3)
            ON CONFLICT (id) DO NOTHING;
            INSERT INTO card_team(id_card, id_team, team_order) VALUES (101, 2, 1), (102, 2, 1) ON CONFLICT DO NOTHING;

            DELETE FROM ad; DELETE FROM lineup_player; DELETE FROM lineup; DELETE FROM technique_learnt;
            UPDATE user_card SET is_locked=false; DELETE FROM user_card_owner; DELETE FROM user_card;
            DELETE FROM market_notification; DELETE FROM auction_sale;
            UPDATE player_card SET is_available=false WHERE id NOT IN (101, 102);

            UPDATE user_data SET gold=5000, locked_gold=0 WHERE user_id='$a';
            UPDATE user_data SET gold=10000, locked_gold=0 WHERE user_id='$b';
            UPDATE user_data SET gold=7000, locked_gold=0 WHERE user_id='$c';
            INSERT INTO user_card(id, user_id, player_card_id, matches_played, is_favorite, is_locked, obtained_at, is_foil, is_prismatic, is_full_art, is_upgraded, is_maxed) VALUES
                (100, '$a', 101, 2, false, false, '2026-12-20T10:00:00Z', true, false, true, true, false),
                (101, '$a', 102, 1, false, false, '2026-12-20T10:01:00Z', false, false, false, false, false),
                (140, '$b', 102, 3, false, false, '2026-12-21T10:00:00Z', false, true, false, false, false),
                (141, '$b', 101, 1, false, false, '2026-12-21T10:01:00Z', false, false, false, false, false);
        """)

        // Seed 1 Auction by A (ad #1, reserve=200 confidential!) and 1 Trade by B (ad #2, anonymous=true)
        engine.publish(a, key(), Publication(listOf(100L), 50L, 200L, 60L, anonymous = true, autoReject = false))
        trade.publish(b, key(), listOf(140L), 60L, anonymous = true)

        val alg = Algorithm.HMAC256(UUID.randomUUID().toString())
        val inst = startServer(alg, fullRoutes = true)
        try {
            val nodeBin = System.getenv("MARKET_NODE_BIN") ?: "node"
            val builder = ProcessBuilder(nodeBin, "tests/lot10bPrivacySession.browser.mjs").directory(File(frontend!!))
            builder.environment()["MARKET_KTOR_PORT"] = inst.port.toString()
            val child = builder.redirectErrorStream(true).start()
            child.outputStream.bufferedWriter().use {
                it.write(JWT.create().withSubject(a.toString()).sign(alg)); it.newLine()
                it.write(JWT.create().withSubject(b.toString()).sign(alg)); it.newLine()
                it.write(a.toString()); it.newLine()
                it.write(b.toString())
            }
            val log = child.inputStream.bufferedReader().readText()
            println(log)
            assertEquals(0, child.waitFor(), log)
            assertTrue("10B_B4_BROWSER_ABA_PRIVACY_OK" in log, log)
        } finally {
            inst.stop()
        }
    }
}
