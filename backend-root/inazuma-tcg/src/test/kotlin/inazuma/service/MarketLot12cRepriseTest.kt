package com.example.inazuma.service

import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import com.example.inazuma.controller.auctionRoutes
import com.example.inazuma.controller.marketQueryRoutes
import com.example.inazuma.controller.marketRealtimeRoutes
import com.example.inazuma.controller.techniqueCardRoutes
import com.example.inazuma.controller.tradeRoutes
import com.example.inazuma.repository.*
import com.example.inazuma.service.TradeAction.*
import io.ktor.serialization.kotlinx.json.*
import io.ktor.server.application.*
import io.ktor.server.auth.*
import io.ktor.server.auth.jwt.*
import io.ktor.server.engine.*
import io.ktor.server.netty.*
import io.ktor.server.plugins.contentnegotiation.*
import io.ktor.server.routing.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.sql.Connection
import java.sql.SQLException
import java.time.Duration
import java.time.Instant
import java.util.Date
import java.util.UUID
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.*

/**
 * Reprise ciblée 12C :
 * - R01a..R01c : libération collective des offres mixtes validées (défaut 1)
 * - R02a..R02d : dépassement de capacité manuel vs automatique, delta SQL, courses, lectures répétées et reprise (défaut 2)
 * - R03 : C13 barrières déterministes deux ordres sur lots mixtes inversés + crédit booster
 * - R04 : C14 coupure SSE pendant validation et suppression PENDING mixte + isolement tiers sans droits
 */
internal class MarketLot12cRepriseTest : MarketScenario() {
    private val inventory = InventoryTechniqueRepository()
    private val userCardRepo = UserCardRepository()
    private val techCardRepo = TechniqueCardRepository()
    private val learningRepo = TechniqueLearningRepository()
    private val invTechSvc = InventoryTechniqueService(inventory)
    private val techCardSvc = TechniqueCardService(techCardRepo, invTechSvc)
    private val progression = UserCardService(
        userCardRepo, invTechSvc, techCardRepo, learningRepo, users,
        TechniqueLearningPricing(
            io.ktor.server.config.HoconApplicationConfig(
                com.typesafe.config.ConfigFactory.parseResources("technique-learning.conf")
                    .getConfig("inazuma.technique-learning")
            )
        ),
        clock = clock
    )
    private val trade = TradeService(rules, deadlines, notices, commands, clock)
    private val names = mapOf(a to "Alpha", b to "Beta", c to "Gamma", d to "Delta")
    private val tradeDetail = TradeDetail(rules, deadlines, { ids -> names.filterKeys { it in ids } }, clock)
    private val auctionDetail = AuctionDetail(rules, deadlines, { ids -> names.filterKeys { it in ids } }, clock)
    private val query = MarketQueryService(rules, deadlines, commands, clock = clock)

    private fun Connection.value(q: String): String = createStatement().use { st ->
        st.executeQuery(q).use { check(it.next()) { q }; it.getString(1) }
    }

    private fun Connection.num(q: String): Long = value(q).toLong()
    private fun Connection.ver(id: Long): Long = num("SELECT version FROM ad WHERE id=$id")
    private fun Connection.offerTarget(adId: Long, user: UUID): Target = createStatement().use { st ->
        st.executeQuery("SELECT id,version FROM trade_offer WHERE ad_id=$adId AND user_id='$user' AND state_id IN (1,2)")
            .use { check(it.next()); Target(it.getLong(1), it.getLong(2)) }
    }

    private fun stock(user: UUID, cardId: Long, at: Instant = time): InventoryQuantities =
        marketWrite(clock = { at }) { inventory.getAllForUser(user, at)[cardId] ?: InventoryQuantities(0, 0) }

    private fun Connection.seedRepriseCatalog() {
        sql("""
            INSERT INTO expansion(id, name) VALUES (2, 'Chrono') ON CONFLICT (id) DO NOTHING;
            INSERT INTO player(id, name, element_id) VALUES (2, 'Mark', 2) ON CONFLICT (id) DO NOTHING;
            INSERT INTO player_variant(id, nickname, player_id, position_id) VALUES (2, 'GK', 2, 1) ON CONFLICT (id) DO NOTHING;
            INSERT INTO player_card(id, title, image_url, is_available, can_be_full_art, rarity_id, expansion_id, player_id) VALUES
                (101, 'Player 101', 'p101.png', true, true, 5, 1, 2),
                (102, 'Player 102', 'p102.png', true, false, 3, 2, 1)
            ON CONFLICT (id) DO NOTHING;
            INSERT INTO technique(id, name, description, power, element_id, type_id, mastery_id) VALUES
                (9, 'Fire Tornado', 'desc9', 95, 1, 1, 1),
                (10, 'God Hand', 'desc10', 92, 2, 2, 1)
            ON CONFLICT (id) DO NOTHING;
            INSERT INTO player_technique(player_id, technique_id) VALUES (1, 9), (1, 10) ON CONFLICT DO NOTHING;
            INSERT INTO technique_card(id, image_url, is_available, technique_id, rarity_id, expansion_id) VALUES
                (71, 't71.png', true, 9, 5, 1),
                (72, 't72.png', true, 9, 4, 2),
                (73, 't73.png', true, 10, 4, 1)
            ON CONFLICT (id) DO NOTHING;
            INSERT INTO user_card(id, user_id, player_card_id, is_locked, is_favorite)
            SELECT i, CASE WHEN i < 30 THEN '$a' WHEN i < 50 THEN '$b' WHEN i < 60 THEN '$c' ELSE '$d' END::uuid,
                   5000000001, false, false
            FROM generate_series(23, 65) i
            ON CONFLICT (id) DO NOTHING;
        """)
    }

    private fun Connection.giveTech(
        user: UUID,
        cardId: Long,
        qty: Int,
        obtained: Int = qty,
        bound: Int = 0,
        consumed: Int = 0,
        obtainedAt: String = "2026-01-10T00:00:00Z"
    ) {
        sql("""INSERT INTO inventory_technique(user_id, card_id, quantity_obtained, quantity_held, quantity_bound, quantity_consumed, obtained_at)
            VALUES('$user', $cardId, $obtained, $qty, $bound, $consumed, '$obtainedAt'::timestamptz)
            ON CONFLICT (user_id, card_id) DO UPDATE SET
              quantity_obtained = $obtained, quantity_held = $qty, quantity_bound = $bound, quantity_consumed = $consumed""")
    }

    private fun Connection.checkAllInvariants(at: Instant = time) {
        verify("""NOT EXISTS(SELECT FROM user_card u WHERE id<>14 AND is_locked IS DISTINCT FROM
            (EXISTS(SELECT FROM to_sell WHERE user_card_id=u.id) OR EXISTS(SELECT FROM to_form f
            JOIN trade_offer o ON o.id=f.trade_offer_id WHERE f.user_card_id=u.id AND o.state_id=2)))""")
        for (u in listOf(a, b, c, d)) {
            verify("""NOT EXISTS(SELECT FROM technique_stock('$u', '$at'::timestamptz) s
                WHERE s.bound < 0 OR s.consumed < 0 OR s.held::bigint + s.consumed > s.obtained
                   OR s.reserved + s.bound > s.held OR s.allocated > s.delayed
                   OR s.delayed - s.allocated > s.held - s.bound - s.reserved)""")
        }
    }

    private fun http(
        port: Int,
        alg: Algorithm,
        client: HttpClient,
        user: UUID?,
        path: String,
        body: String? = null,
        prefix: String = "/api/inazuma/market/"
    ): Pair<Int, JsonElement> {
        val b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port$prefix$path"))
        if (user != null) {
            val token = JWT.create()
                .withSubject(user.toString())
                .withIssuer("inazuma-test")
                .withAudience("inazuma-test")
                .withExpiresAt(Date.from(Instant.now().plusSeconds(3600)))
                .sign(alg)
            b.header("Authorization", "Bearer $token")
        }
        if (body != null) b.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body))
        else b.GET()
        val r = client.send(b.build(), HttpResponse.BodyHandlers.ofString())
        val parsed = if (r.body().isBlank()) JsonNull else Json.parseToJsonElement(r.body())
        return r.statusCode() to parsed
    }

    // --- DEFECT 1: Collective release of validated mixed offers ---

    @Test fun R01a_cancelWithValidatedMixedOfferAndHttpAndReplay() = scenario {
        seedRepriseCatalog()
        giveTech(a, 73, 2)
        giveTech(b, 71, 4)
        val delayExp = time + Duration.ofHours(30)
        sql("INSERT INTO technique_delay(user_id, card_id, expires_at, remaining) VALUES ('$b', 71, '$delayExp'::timestamptz, 2)")

        val alg = Algorithm.HMAC256("test-reprise-12c-secret")
        val client = HttpClient.newHttpClient()
        val eventsCaptured = CopyOnWriteArrayList<Invalidation>()
        val listener: (Invalidation) -> Unit = { eventsCaptured += it }
        MarketEvents.listeners += listener
        val aucEngine = engine
        val server = embeddedServer(Netty, port = 0, host = "127.0.0.1") {
            install(ContentNegotiation) { json() }
            install(Authentication) {
                jwt("auth-jwt") {
                    verifier(JWT.require(alg).withIssuer("inazuma-test").withAudience("inazuma-test").build())
                    validate { cred -> cred.payload.subject?.let { JWTPrincipal(cred.payload) } }
                }
            }
            routing {
                authenticate("auth-jwt") {
                    tradeRoutes(trade, tradeDetail)
                    auctionRoutes(aucEngine, auctionDetail)
                    marketQueryRoutes(query)
                }
            }
        }.start(wait = false)
        val port = runBlocking { server.resolvedConnectors().single().port }
        try {
            fun op(u: UUID) = http(port, alg, client, u, "operations", "{}").second.jsonObject["operationId"]!!.jsonPrimitive.content

            assertEquals(200, http(port, alg, client, a, "trades",
                """{"operationId":"${op(a)}","cards":["10"],"techniques":[{"techniqueCardId":"73","quantity":"1"}],"durationMinutes":60,"anonymous":false}""").first)
            val adId = num("SELECT max(id) FROM ad")
            assertEquals(200, http(port, alg, client, b, "trades/$adId/offers",
                """{"operationId":"${op(b)}","version":"1","cards":["30","31"],"techniques":[{"techniqueCardId":"71","quantity":"3"}],"anonymous":false}""").first)
            val bTarget = offerTarget(adId, b)
            assertEquals(200, http(port, alg, client, a, "trades/$adId/offers/${bTarget.id}/validate",
                """{"operationId":"${op(a)}","version":"${ver(adId)}","offerVersion":"${bTarget.version}"}""").first)

            assertEquals("t", value("SELECT is_locked FROM user_card WHERE id=30"))
            assertEquals("t", value("SELECT is_locked FROM user_card WHERE id=31"))
            assertEquals(InventoryQuantities(4, 4, reserved = 3, delayed = 2, allocated = 2), stock(b, 71))
            assertEquals(1L, num("SELECT count(*) FROM technique_allocation WHERE trade_offer_id=${bTarget.id}"))

            eventsCaptured.clear()
            val cancelOp = op(a)
            val cancelVer = ver(adId)
            val cancelRes = http(port, alg, client, a, "trades/$adId/cancel",
                """{"operationId":"$cancelOp","version":"$cancelVer"}""")
            assertEquals(200, cancelRes.first, "Cancel with validated mixed offer must succeed via HTTP, got: ${cancelRes.second}")

            // Replay same cancel key -> idempotent 200 without double effect
            val replayRes = http(port, alg, client, a, "trades/$adId/cancel",
                """{"operationId":"$cancelOp","version":"$cancelVer"}""")
            assertEquals(200, replayRes.first)
            assertEquals(cancelRes.second, replayRes.second)

            assertEquals(0L, num("SELECT count(*) FROM ad WHERE id=$adId"))
            assertEquals(404, http(port, alg, client, b, "trades/$adId").first)
            assertEquals(b.toString(), value("SELECT user_id::text FROM user_card WHERE id=30"))
            assertEquals(b.toString(), value("SELECT user_id::text FROM user_card WHERE id=31"))
            assertEquals("f", value("SELECT is_locked FROM user_card WHERE id=30"))
            assertEquals("f", value("SELECT is_locked FROM user_card WHERE id=31"))
            verify("(SELECT sale_available_at IS NULL FROM user_card WHERE id=30)")
            verify("(SELECT sale_available_at IS NULL FROM user_card WHERE id=31)")
            assertEquals(InventoryQuantities(4, 4, reserved = 0, delayed = 2, allocated = 0), stock(b, 71))
            assertEquals(2, stock(b, 71).publishable)
            assertEquals(0L, num("SELECT count(*) FROM technique_allocation"))
            assertEquals(InventoryQuantities(2, 2, delayed = 1), stock(a, 73))
            assertEquals(0L, num("SELECT count(*) FROM market_notification"))
            assertTrue(eventsCaptured.any { it.topic == "cancelled" && it.recipient == b && it.ad == adId })
            assertTrue(eventsCaptured.any { it.topic == "inventory" && it.recipient == b })
            checkAllInvariants()
        } finally {
            MarketEvents.listeners -= listener
            server.stop(100, 500)
        }
    }

    @Test fun R01b_directPendingAcceptAndValidatedMixedAcceptWithCompetingMixedValidated() = scenario {
        seedRepriseCatalog()
        giveTech(a, 73, 4)
        giveTech(b, 71, 4)
        giveTech(c, 72, 4)
        giveTech(d, 71, 4)

        // (1) Direct accept of a PENDING offer while a competing VALIDATED mixed offer exists
        val delayB = time + Duration.ofHours(20)
        sql("INSERT INTO technique_delay(user_id, card_id, expires_at, remaining) VALUES ('$b', 71, '$delayB'::timestamptz, 2)")
        trade.publish(a, key(), listOf(10), 60, techniques = listOf(73L to 1L)); val ad1 = num("SELECT max(id) FROM ad")
        trade.mutate(b, key(), ad1, ver(ad1), CREATE, lot = listOf(30, 31), techniques = listOf(71L to 2L))
        trade.mutate(a, key(), ad1, ver(ad1), VALIDATE, offerTarget(ad1, b))
        trade.mutate(c, key(), ad1, ver(ad1), CREATE, lot = listOf(50), techniques = listOf(72L to 2L))

        trade.mutate(a, key(), ad1, ver(ad1), ACCEPT, offerTarget(ad1, c))
        assertEquals(0L, num("SELECT count(*) FROM ad WHERE id=$ad1"))
        assertEquals(c.toString(), value("SELECT user_id::text FROM user_card WHERE id=10"))
        assertEquals(a.toString(), value("SELECT user_id::text FROM user_card WHERE id=50"))
        assertEquals(b.toString(), value("SELECT user_id::text FROM user_card WHERE id=30"))
        assertEquals(b.toString(), value("SELECT user_id::text FROM user_card WHERE id=31"))
        assertEquals("f", value("SELECT is_locked FROM user_card WHERE id=30"))
        assertEquals("f", value("SELECT is_locked FROM user_card WHERE id=31"))
        verify("(SELECT sale_available_at IS NULL FROM user_card WHERE id=30)")
        assertEquals(InventoryQuantities(4, 4, reserved = 0, delayed = 2, allocated = 0), stock(b, 71))
        assertEquals(0L, num("SELECT count(*) FROM technique_allocation"))

        // (2) Accept of a VALIDATED mixed winner while TWO competing validated offers (including mixed with multi-players + imputed tranche) lose
        val delayD = time + Duration.ofHours(25)
        sql("INSERT INTO technique_delay(user_id, card_id, expires_at, remaining) VALUES ('$d', 71, '$delayD'::timestamptz, 2)")
        trade.publish(a, key(), listOf(11), 60, techniques = listOf(73L to 1L)); val ad2 = num("SELECT max(id) FROM ad")
        trade.mutate(b, key(), ad2, ver(ad2), CREATE, lot = listOf(30), techniques = listOf(71L to 1L))
        trade.mutate(a, key(), ad2, ver(ad2), VALIDATE, offerTarget(ad2, b))
        trade.mutate(d, key(), ad2, ver(ad2), CREATE, lot = listOf(60, 61), techniques = listOf(71L to 3L))
        trade.mutate(a, key(), ad2, ver(ad2), VALIDATE, offerTarget(ad2, d))
        trade.mutate(c, key(), ad2, ver(ad2), CREATE, lot = listOf(51))
        trade.mutate(a, key(), ad2, ver(ad2), VALIDATE, offerTarget(ad2, c))

        val opAcc = key()
        val accVer = ver(ad2)
        val bT = offerTarget(ad2, b)
        val ack = trade.mutate(a, opAcc, ad2, accVer, ACCEPT, bT)
        assertEquals(ack, trade.mutate(a, opAcc, ad2, accVer, ACCEPT, bT))

        assertEquals(b.toString(), value("SELECT user_id::text FROM user_card WHERE id=11"))
        assertEquals(a.toString(), value("SELECT user_id::text FROM user_card WHERE id=30"))
        assertEquals(d.toString(), value("SELECT user_id::text FROM user_card WHERE id=60"))
        assertEquals(d.toString(), value("SELECT user_id::text FROM user_card WHERE id=61"))
        assertEquals("f", value("SELECT is_locked FROM user_card WHERE id=60"))
        assertEquals("f", value("SELECT is_locked FROM user_card WHERE id=61"))
        assertEquals("f", value("SELECT is_locked FROM user_card WHERE id=51"))
        verify("(SELECT sale_available_at IS NULL FROM user_card WHERE id=60)")
        verify("(SELECT sale_available_at IS NULL FROM user_card WHERE id=61)")
        assertEquals(InventoryQuantities(4, 4, reserved = 0, delayed = 2, allocated = 0), stock(d, 71))
        assertEquals(0L, num("SELECT count(*) FROM technique_allocation"))
        checkAllInvariants()
    }

    @Test fun R01c_decisionExpirySweepWithMixedValidatedAndIndividualControlsAndRollbackAndIncoherence() = scenario {
        seedRepriseCatalog()
        giveTech(a, 73, 5)
        giveTech(b, 71, 4)
        giveTech(c, 72, 4)
        giveTech(d, 71, 4)

        // (1) Decision timeout via sweep() with multiple validated offers including mixed
        val delayB = time + Duration.ofHours(30)
        sql("INSERT INTO technique_delay(user_id, card_id, expires_at, remaining) VALUES ('$b', 71, '$delayB'::timestamptz, 2)")
        trade.publish(a, key(), listOf(10), 60, techniques = listOf(73L to 1L)); val adExp = num("SELECT max(id) FROM ad")
        trade.mutate(b, key(), adExp, ver(adExp), CREATE, lot = listOf(30, 31), techniques = listOf(71L to 3L))
        trade.mutate(a, key(), adExp, ver(adExp), VALIDATE, offerTarget(adExp, b))
        trade.mutate(c, key(), adExp, ver(adExp), CREATE, lot = listOf(50), techniques = listOf(72L to 2L))
        trade.mutate(a, key(), adExp, ver(adExp), VALIDATE, offerTarget(adExp, c))

        time = time.plusSeconds(3600)
        runBlocking { deadlines.sweep() }
        assertEquals(3L, num("SELECT state_id FROM ad WHERE id=$adExp"))

        time = time.plusSeconds(3600)
        runBlocking { deadlines.sweep() }
        assertEquals(0L, num("SELECT count(*) FROM ad WHERE id=$adExp"))
        assertFalse(deadlines.wake(adExp))
        assertEquals("f", value("SELECT is_locked FROM user_card WHERE id=30"))
        assertEquals("f", value("SELECT is_locked FROM user_card WHERE id=31"))
        assertEquals("f", value("SELECT is_locked FROM user_card WHERE id=50"))
        assertEquals(InventoryQuantities(4, 4, reserved = 0, delayed = 2, allocated = 0), stock(b, 71))
        assertEquals(InventoryQuantities(4, 4, reserved = 0), stock(c, 72))
        assertEquals(0L, num("SELECT count(*) FROM technique_allocation"))
        assertEquals(InventoryQuantities(5, 5, delayed = 1), stock(a, 73))

        // (2) Individual REJECT and WITHDRAW controls on validated mixed offers
        trade.publish(a, key(), listOf(11), 60, techniques = listOf(73L to 1L)); val adCtrl = num("SELECT max(id) FROM ad")
        trade.mutate(b, key(), adCtrl, ver(adCtrl), CREATE, lot = listOf(30), techniques = listOf(71L to 1L))
        trade.mutate(a, key(), adCtrl, ver(adCtrl), VALIDATE, offerTarget(adCtrl, b))
        trade.mutate(a, key(), adCtrl, ver(adCtrl), REJECT, offerTarget(adCtrl, b))
        assertEquals("f", value("SELECT is_locked FROM user_card WHERE id=30"))
        assertEquals(0, stock(b, 71).reserved)

        trade.mutate(c, key(), adCtrl, ver(adCtrl), CREATE, lot = listOf(50), techniques = listOf(72L to 1L))
        trade.mutate(a, key(), adCtrl, ver(adCtrl), VALIDATE, offerTarget(adCtrl, c))
        trade.mutate(c, key(), adCtrl, ver(adCtrl), WITHDRAW, offerTarget(adCtrl, c))
        assertEquals("f", value("SELECT is_locked FROM user_card WHERE id=50"))
        assertEquals(0, stock(c, 72).reserved)

        // (3) Injected failure mid-release -> full atomic rollback, then clean retry
        trade.mutate(d, key(), adCtrl, ver(adCtrl), CREATE, lot = listOf(60), techniques = listOf(71L to 2L))
        trade.mutate(a, key(), adCtrl, ver(adCtrl), VALIDATE, offerTarget(adCtrl, d))
        val dOffer = offerTarget(adCtrl, d)
        val failOnce = AtomicInteger(0)
        MarketTx.queryObserver.set { sqlStr, _ ->
            if (sqlStr.contains("UPDATE trade_offer SET state_id=3") && failOnce.incrementAndGet() == 1) {
                throw SQLException("injected_mid_release", "XX000")
            }
        }
        try {
            assertFailsWith<SQLException> { trade.mutate(a, key(), adCtrl, ver(adCtrl), CANCEL) }
        } finally {
            MarketTx.queryObserver.remove()
        }
        assertEquals(1L, num("SELECT count(*) FROM ad WHERE id=$adCtrl"))
        assertEquals("t", value("SELECT is_locked FROM user_card WHERE id=60"))
        assertEquals(2, stock(d, 71).reserved)
        assertEquals(2L, num("SELECT state_id FROM trade_offer WHERE id=${dOffer.id}"))

        trade.mutate(a, key(), adCtrl, ver(adCtrl), CANCEL)
        assertEquals(0L, num("SELECT count(*) FROM ad WHERE id=$adCtrl"))
        assertEquals("f", value("SELECT is_locked FROM user_card WHERE id=60"))
        assertEquals(0, stock(d, 71).reserved)

        // (4) Real commitment incoherence MUST remain rejected (player lock + technique row mismatch)
        trade.publish(a, key(), listOf(12), 60, techniques = listOf(73L to 1L)); val adBad = num("SELECT max(id) FROM ad")
        trade.mutate(d, key(), adBad, ver(adBad), CREATE, lot = listOf(60), techniques = listOf(71L to 1L))
        trade.mutate(a, key(), adBad, ver(adBad), VALIDATE, offerTarget(adBad, d))
        sql("UPDATE user_card SET is_locked=false WHERE id=60")
        assertFailsWith<MarketConflict> { trade.mutate(a, key(), adBad, ver(adBad), CANCEL) }
        assertEquals(1L, num("SELECT count(*) FROM ad WHERE id=$adBad"))
        sql("UPDATE user_card SET is_locked=true WHERE id=60")
        trade.mutate(a, key(), adBad, ver(adBad), CANCEL)
        checkAllInvariants()
    }

    // --- DEFECT 2: Manual choice capacity overflow vs mandatory automatic settlement ---

    @Test fun R02a_manualTradeAcceptOverflowPreservesCalendarOtherChoicesAndNormalExpiry() = scenario {
        seedRepriseCatalog()
        giveTech(a, 73, 5)
        giveTech(b, 71, 3)
        giveTech(c, 72, 3)
        giveTech(b, 73, 1, obtained = Int.MAX_VALUE - 1)

        // Case 1: Active trade -> manual ACCEPT overflows -> incident traced, NO settlement block -> reject -> normal expiry via sweep
        trade.publish(a, key(), emptyList(), 60, techniques = listOf(73L to 1L)); val ad1 = num("SELECT max(id) FROM ad")
        trade.mutate(b, key(), ad1, ver(ad1), CREATE, techniques = listOf(71L to 1L))
        val bOffer1 = offerTarget(ad1, b)
        val verBefore = ver(ad1)
        sql("UPDATE inventory_technique SET quantity_obtained=${Int.MAX_VALUE} WHERE user_id='$b' AND card_id=73")

        rejected("capacity_exceeded") { trade.mutate(a, key(), ad1, verBefore, ACCEPT, bOffer1) }
        assertEquals(verBefore, ver(ad1))
        assertTrue(deadlines.blockedAds().isEmpty(), "Manual capacity overflow must NOT create a market_settlement_block")
        val inc1 = deadlines.capacityIncidents(ad1)
        assertEquals(1, inc1.size)
        assertEquals("MANUAL_TRADE_ACCEPT", inc1.single().source)
        assertEquals(bOffer1.id, inc1.single().offerId)
        assertEquals(a, inc1.single().actorUserId)
        assertEquals(b, inc1.single().recipientUserId)

        trade.mutate(a, key(), ad1, ver(ad1), REJECT, offerTarget(ad1, b))
        time = time.plusSeconds(3600)
        runBlocking { deadlines.sweep() }
        assertEquals(0L, num("SELECT count(*) FROM ad WHERE id=$ad1"))

        // Case 2: Another valid offer wins automatically at end_at after failed manual ACCEPT on b
        sql("UPDATE inventory_technique SET quantity_obtained=${Int.MAX_VALUE - 1} WHERE user_id='$b' AND card_id=73")
        trade.publish(a, key(), emptyList(), 60, techniques = listOf(73L to 1L)); val ad2 = num("SELECT max(id) FROM ad")
        trade.mutate(b, key(), ad2, ver(ad2), CREATE, techniques = listOf(71L to 1L))
        trade.mutate(c, key(), ad2, ver(ad2), CREATE, techniques = listOf(72L to 1L))
        trade.mutate(a, key(), ad2, ver(ad2), VALIDATE, offerTarget(ad2, c))
        sql("UPDATE inventory_technique SET quantity_obtained=${Int.MAX_VALUE} WHERE user_id='$b' AND card_id=73")
        rejected("capacity_exceeded") { trade.mutate(a, key(), ad2, ver(ad2), ACCEPT, offerTarget(ad2, b)) }
        assertTrue(deadlines.blockedAds().isEmpty())
        assertEquals(1, deadlines.capacityIncidents(ad2).size)

        time = time.plusSeconds(3600)
        runBlocking { deadlines.sweep() }
        assertEquals(0L, num("SELECT count(*) FROM ad WHERE id=$ad2"))
        assertEquals(InventoryQuantities(1, 1, delayed = 1), stock(c, 73))
        checkAllInvariants()
    }

    @Test fun R02b_manualDecisionTradeAndBelowReserveAuctionOverflowAndExplicitRetryAfterCorrection() = scenario {
        seedRepriseCatalog()
        giveTech(a, 73, 5)
        giveTech(b, 71, 3)
        giveTech(c, 72, 3)
        giveTech(b, 73, 1, obtained = Int.MAX_VALUE - 1)

        // (1) Private trade decision (AWAITING_DECISION) before decision_at
        trade.publish(a, key(), emptyList(), 60, techniques = listOf(73L to 1L)); val adTrade = num("SELECT max(id) FROM ad")
        trade.mutate(b, key(), adTrade, ver(adTrade), CREATE, techniques = listOf(71L to 1L))
        trade.mutate(c, key(), adTrade, ver(adTrade), CREATE, techniques = listOf(72L to 1L))
        trade.mutate(a, key(), adTrade, ver(adTrade), VALIDATE, offerTarget(adTrade, b))
        trade.mutate(a, key(), adTrade, ver(adTrade), VALIDATE, offerTarget(adTrade, c))

        time = time.plusSeconds(3600)
        runBlocking { deadlines.sweep() }
        assertEquals(3L, num("SELECT state_id FROM ad WHERE id=$adTrade"))

        sql("UPDATE inventory_technique SET quantity_obtained=${Int.MAX_VALUE} WHERE user_id='$b' AND card_id=73")
        val vDec = ver(adTrade)
        rejected("capacity_exceeded") { trade.mutate(a, key(), adTrade, vDec, ACCEPT, offerTarget(adTrade, b)) }
        assertEquals(vDec, ver(adTrade))
        assertTrue(deadlines.blockedAds().isEmpty())
        assertEquals(1, deadlines.capacityIncidents(adTrade).size)

        // Neither before nor after capacity correction does sweep/wake automatically replay the rejected manual choice
        assertFalse(deadlines.wake(adTrade))
        sql("UPDATE inventory_technique SET quantity_obtained=${Int.MAX_VALUE - 5} WHERE user_id='$b' AND card_id=73")
        runBlocking { deadlines.sweep() }
        assertEquals(1L, num("SELECT count(*) FROM ad WHERE id=$adTrade"))

        // Explicit new manual ACCEPT succeeds
        trade.mutate(a, key(), adTrade, ver(adTrade), ACCEPT, offerTarget(adTrade, b))
        assertEquals(0L, num("SELECT count(*) FROM ad WHERE id=$adTrade"))

        // (2) Below-reserve auction decision before decision_at -> manual ACCEPT overflows -> decision_at expires UNSOLD via sweep
        sql("UPDATE inventory_technique SET quantity_obtained=${Int.MAX_VALUE - 1} WHERE user_id='$b' AND card_id=73")
        engine.publish(a, key(), Publication(emptyList(), 10, 50, 30, autoReject = false, techniques = listOf(73L to 1L)))
        val adAuc = num("SELECT max(id) FROM ad")
        engine.bid(b, key(), adAuc, 1, 20, false)
        time = time.plusSeconds(1800)
        runBlocking { deadlines.sweep() }
        assertEquals(3L, num("SELECT state_id FROM ad WHERE id=$adAuc"))

        sql("UPDATE inventory_technique SET quantity_obtained=${Int.MAX_VALUE} WHERE user_id='$b' AND card_id=73")
        val vAuc = ver(adAuc)
        rejected("capacity_exceeded") { engine.decide(a, key(), adAuc, vAuc, AuctionAction.ACCEPT) }
        assertEquals(vAuc, ver(adAuc))
        assertTrue(deadlines.blockedAds().isEmpty())
        assertEquals("MANUAL_AUCTION_ACCEPT", deadlines.capacityIncidents(adAuc).single().source)

        time = time.plusSeconds(1800)
        runBlocking { deadlines.sweep() }
        assertEquals(0L, num("SELECT count(*) FROM ad WHERE id=$adAuc"))
        assertEquals(0L, num("SELECT locked_gold FROM user_data WHERE user_id='$b'"))
        assertEquals(0L, num("SELECT count(*) FROM auction_sale_technique"))
        checkAllInvariants()
    }

    @Test fun R02c_automaticTradeAndAuctionBlockedRecoveryAfterRestartAndRepeatedReadsNoLoop() = scenario {
        seedRepriseCatalog()
        giveTech(a, 73, 5)
        giveTech(b, 71, 3)
        giveTech(c, 72, 3)
        giveTech(b, 73, 1, obtained = Int.MAX_VALUE - 1)
        giveTech(d, 73, 1, obtained = Int.MAX_VALUE - 1)

        // 1) Auto-winning trade (sole validated offer b) due at T+60m
        trade.publish(a, key(), emptyList(), 60, techniques = listOf(73L to 1L)); val adTradeBlk = num("SELECT max(id) FROM ad")
        trade.mutate(b, key(), adTradeBlk, ver(adTradeBlk), CREATE, techniques = listOf(71L to 1L))
        val offerBlk = offerTarget(adTradeBlk, b)
        trade.mutate(a, key(), adTradeBlk, ver(adTradeBlk), VALIDATE, offerBlk)

        // 2) Auto-winning auction (reserve reached by d) due at T+60m
        engine.publish(a, key(), Publication(emptyList(), 10, 10, 60, techniques = listOf(73L to 1L))); val adAucBlk = num("SELECT max(id) FROM ad")
        engine.bid(d, key(), adAucBlk, 1, 20, false)

        // 3) Unrelated normal trade due at same time -> must continue advancing!
        trade.publish(a, key(), emptyList(), 60, techniques = listOf(73L to 1L)); val adOk = num("SELECT max(id) FROM ad")
        trade.mutate(c, key(), adOk, ver(adOk), CREATE, techniques = listOf(72L to 1L))
        trade.mutate(a, key(), adOk, ver(adOk), VALIDATE, offerTarget(adOk, c))

        sql("UPDATE inventory_technique SET quantity_obtained=${Int.MAX_VALUE} WHERE user_id IN ('$b','$d') AND card_id=73")

        time = time.plusSeconds(3600)
        runBlocking {
            deadlines.sweep()
            deadlines.sweep()
        }

        assertEquals(0L, num("SELECT count(*) FROM ad WHERE id=$adOk"))
        assertEquals(1L, num("SELECT count(*) FROM ad WHERE id=$adTradeBlk"))
        assertEquals(1L, num("SELECT count(*) FROM ad WHERE id=$adAucBlk"))
        val blks = deadlines.blockedAds().associateBy { it.adId }
        assertEquals(2, blks.size)
        assertEquals(offerBlk.id, blks.getValue(adTradeBlk).offerId)
        assertNull(blks.getValue(adAucBlk).offerId)
        assertTrue(blks.values.all { it.attemptCount == 1 })

        // Repeated reads on blocked trade & blocked auction return settlement_blocked WITHOUT looping or inflating attemptCount!
        repeat(4) {
            rejected("settlement_blocked") { tradeDetail.read(adTradeBlk, a) }
            rejected("settlement_blocked") { auctionDetail.read(adAucBlk, a) }
        }
        assertTrue(deadlines.blockedAds().all { it.attemptCount == 1 })

        // Simulate restart with fresh MarketDeadlines + TradeService + AuctionService!
        val restartedDeadlines = MarketDeadlines(rules, notices, clock)
        AuctionService(rules, users, restartedDeadlines, notices, commands, clock)
        TradeService(rules, restartedDeadlines, notices, commands, clock)

        // New normal ad due at T+120m advances while blocked ads still do not spin
        trade.publish(a, key(), emptyList(), 60, techniques = listOf(73L to 1L)); val adLater = num("SELECT max(id) FROM ad")
        time = time.plusSeconds(3600)
        runBlocking { restartedDeadlines.sweep() }
        assertEquals(0L, num("SELECT count(*) FROM ad WHERE id=$adLater"))
        assertTrue(restartedDeadlines.blockedAds().all { it.attemptCount == 1 })

        // Operator/fixture corrects capacity -> idempotent recovery of BOTH blocked trade and blocked auction
        sql("UPDATE inventory_technique SET quantity_obtained=${Int.MAX_VALUE - 5} WHERE user_id IN ('$b','$d') AND card_id=73")
        assertTrue(restartedDeadlines.recoverBlocked(adTradeBlk))
        assertFalse(restartedDeadlines.recoverBlocked(adTradeBlk))
        assertTrue(restartedDeadlines.recoverBlocked(adAucBlk))
        assertFalse(restartedDeadlines.recoverBlocked(adAucBlk))

        assertEquals(0L, num("SELECT count(*) FROM ad WHERE id IN ($adTradeBlk, $adAucBlk)"))
        assertTrue(restartedDeadlines.blockedAds().isEmpty())
        assertEquals(1L, num("SELECT count(*) FROM auction_sale_technique"))
        checkAllInvariants()
    }

    @Test fun R02d_migrationRepriseRollbackRaceAfterRollbackAndStaleMarkerNeverMasks() {
        // Part 1: Additive migration 20261230150000 backfill, idempotence, RLS/grants, rollback refusal when active block exists, clean rollback + re-apply
        MarketPostgresTest().database {
            sql(File("src/test/resources/technique-11b.sql").readText())
            sql(File("src/test/resources/core.sql").readText())
            sql(File("migrations/20261229120000_technique_stock.sql").readText())
            sql(File("migrations/20261230120000_market_techniques_12c.sql").readText())
            val upReprise = File("migrations/20261230150000_market_settlement_scope_12c.sql").readText()
            val downReprise = File("rollback/20261230150000_market_settlement_scope_12c.sql").readText()

            // Seed a pre-existing 12C market_settlement_block row before applying 20261230150000 -> must backfill scope columns!
            sql("""BEGIN;
                INSERT INTO ad(id,user_id,state_id,begin_at,end_at,version,is_anonymous)
                VALUES(999,'$a',2,'2026-12-25T17:00:00Z','2026-12-25T18:00:00Z',3,false) ON CONFLICT DO NOTHING;
                INSERT INTO ad_trade(ad_id) VALUES(999) ON CONFLICT DO NOTHING;
                INSERT INTO market_settlement_block(ad_id,reason,recipient_user_id,technique_card_id,required_quantity)
                VALUES(999,'recipient_capacity_exceeded','$b',1,1);
                -- Legacy manual acceptance failure, then a different version with no automatic transfer.
                UPDATE ad SET version=4 WHERE id=999;
                COMMIT;""")

            sql(upReprise)
            sql(upReprise) // Idempotent!
            assertEquals(2L, num("SELECT ad_state_id FROM market_settlement_block WHERE ad_id=999"))
            assertEquals(4L, num("SELECT ad_version FROM market_settlement_block WHERE ad_id=999"))
            // The sweep exclusion now matches even though the trade has no accepted offer.
            verify("""EXISTS(SELECT FROM market_settlement_block b JOIN ad a ON a.id=b.ad_id
                WHERE a.id=999 AND b.ad_version=a.version AND b.ad_state_id=a.state_id
                  AND b.due_at=a.end_at AND b.offer_id IS NULL
                  AND NOT EXISTS(SELECT FROM trade_offer WHERE ad_id=a.id))""")
            verify("(SELECT relrowsecurity FROM pg_class WHERE oid='public.market_capacity_incident'::regclass)")
            verify("(SELECT NOT has_table_privilege('anon','public.market_capacity_incident','SELECT'))")
            verify("(SELECT NOT has_table_privilege('authenticated','public.market_capacity_incident','SELECT'))")
            verify("(SELECT has_table_privilege('service_role','public.market_capacity_incident','SELECT,INSERT,UPDATE,DELETE'))")

            // Active block refuses local rollback
            assertEquals("P0001", assertFailsWith<SQLException> { sql(downReprise) }.sqlState)
            sql("ROLLBACK")

            // Clear block -> clean local rollback -> re-apply cleanly
            sql("DELETE FROM market_settlement_block WHERE ad_id=999; DELETE FROM ad WHERE id=999")
            sql(downReprise)
            verify("(SELECT to_regclass('public.market_capacity_incident') IS NULL)")
            verify("(SELECT count(*)=0 FROM pg_attribute WHERE attrelid='public.market_settlement_block'::regclass AND attname IN ('offer_id','ad_state_id','ad_version','due_at') AND NOT attisdropped)")
            sql(upReprise)
            verify("(SELECT to_regclass('public.market_capacity_incident') IS NOT NULL)")
        }

        // Part 2: Concurrent race between rollback and block recording + stale marker never masking another deadline
        scenario {
            seedRepriseCatalog()
            giveTech(a, 73, 5)
            giveTech(b, 71, 3)
            giveTech(b, 73, 1, obtained = Int.MAX_VALUE - 1)

            // (a) Race after rollback: ad overflows at wake(), but before recordAutomaticSettlementBlock acquires lock,
            //     capacity is corrected (or ad closed) -> re-check under lock records ZERO stale block!
            trade.publish(a, key(), emptyList(), 60, techniques = listOf(73L to 1L)); val adRace = num("SELECT max(id) FROM ad")
            trade.mutate(b, key(), adRace, ver(adRace), CREATE, techniques = listOf(71L to 1L))
            trade.mutate(a, key(), adRace, ver(adRace), VALIDATE, offerTarget(adRace, b))
            sql("UPDATE inventory_technique SET quantity_obtained=${Int.MAX_VALUE} WHERE user_id='$b' AND card_id=73")

            time = time.plusSeconds(3600)
            deadlines.beforeAutomaticBlockRecord = { targetAd ->
                if (targetAd == adRace) {
                    // Simulate concurrent resolution before block recording acquires lock
                    sql("UPDATE inventory_technique SET quantity_obtained=${Int.MAX_VALUE - 5} WHERE user_id='$b' AND card_id=73")
                }
            }
            try {
                assertFalse(deadlines.wake(adRace))
            } finally {
                deadlines.beforeAutomaticBlockRecord = null
            }
            assertTrue(deadlines.blockedAds().isEmpty(), "Re-check under lock must NOT record stale block when overflow already resolved")
            // Next sweep settles adRace cleanly!
            runBlocking { deadlines.sweep() }
            assertEquals(0L, num("SELECT count(*) FROM ad WHERE id=$adRace"))

            // (b) Stale marker with outdated ad_version MUST NEVER mask a legitimate deadline!
            trade.publish(a, key(), emptyList(), 60, techniques = listOf(73L to 1L)); val adStale = num("SELECT max(id) FROM ad")
            val staleEnd = value("SELECT end_at FROM ad WHERE id=$adStale")
            sql("""INSERT INTO market_settlement_block
                (ad_id,reason,recipient_user_id,technique_card_id,required_quantity,ad_state_id,ad_version,due_at)
                VALUES($adStale,'recipient_capacity_exceeded','$b',73,1,2,0,'$staleEnd'::timestamptz)""")
            time = time.plusSeconds(3600)
            runBlocking { deadlines.sweep() }
            assertEquals(0L, num("SELECT count(*) FROM ad WHERE id=$adStale"), "Stale marker with old version must never mask legitimate deadline")
            assertTrue(deadlines.blockedAds().isEmpty())
            checkAllInvariants()
        }
    }

    // --- COMPLEMENT C13: Deterministic two-order barriers on reverse mixed lots + booster credit ---

    @Test fun R03_C13_deterministicBarriersReverseMixedLotsAndBoosterCredit() {
        for (firstIsAB in listOf(true, false)) scenario {
            seedRepriseCatalog()
            giveTech(a, 71, 5)
            giveTech(b, 72, 5)
            sql("UPDATE technique_card SET rarity_id=5 WHERE id=1; UPDATE booster SET technique_number=1, player_number=0 WHERE id=1")
            val shop = BoosterService(
                BoosterRepository(), PlayerCardRepository(), techCardRepo, userCardRepo, invTechSvc, users,
                object : kotlin.random.Random() { override fun nextBits(bitCount: Int) = 0 }
            )

            trade.publish(a, key(), listOf(10), 60, techniques = listOf(71L to 2L)); val adAB = num("SELECT max(id) FROM ad")
            trade.mutate(b, key(), adAB, ver(adAB), CREATE, lot = listOf(30), techniques = listOf(72L to 2L))
            trade.publish(b, key(), listOf(31), 60, techniques = listOf(72L to 2L)); val adBA = num("SELECT max(id) FROM ad")
            trade.mutate(a, key(), adBA, ver(adBA), CREATE, lot = listOf(11), techniques = listOf(71L to 2L))

            val vAB = ver(adAB); val tAB = offerTarget(adAB, b)
            val vBA = ver(adBA); val tBA = offerTarget(adBA, a)
            val opAB = key(); val opBA = key(); val opBoost = UUID.randomUUID()

            val taskAB: () -> Unit = { trade.mutate(a, opAB, adAB, vAB, ACCEPT, tAB) }
            val taskBA: () -> Unit = { trade.mutate(b, opBA, adBA, vBA, ACCEPT, tBA) }
            val orderedTasks = if (firstIsAB) listOf(taskAB, taskBA) else listOf(taskBA, taskAB)

            val workers = Executors.newFixedThreadPool(3)
            val observedWaiters = mutableListOf<Int>()
            val boosterFuture = CompletableFuture<BoosterOpeningResult>()
            // Hold real PostgreSQL graph lock to queue both market settlements in strict deterministic order,
            // AND hold a's owner advisory lock so the concurrent booster credit also waits effectively!
            sql("BEGIN; SELECT pg_advisory_xact_lock(20261225,2); SELECT pg_advisory_xact_lock(hashtextextended('$a',0))")
            try {
                val futures = orderedTasks.mapIndexed { idx, task ->
                    val f = workers.submit<Unit> { task() }
                    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
                    while (num("""SELECT count(*) FROM pg_locks WHERE locktype='advisory'
                        AND classid=20261225 AND objid=2 AND NOT granted
                        AND database=(SELECT oid FROM pg_database WHERE datname=current_database())""").toInt() != idx + 1) {
                        if (f.isDone) f.get()
                        check(System.nanoTime() < deadline) { "Deterministic barrier timeout for slot $idx" }
                        Thread.sleep(5)
                    }
                    observedWaiters += (idx + 1)
                    f
                }
                val boostTask = workers.submit<Unit> {
                    boosterFuture.complete(shop.openBooster(a, 1, opBoost))
                    Unit
                }
                val creditDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
                while (num("""SELECT count(DISTINCT w.pid) FROM pg_locks w
                    JOIN pg_locks h USING (locktype, database, classid, objid, objsubid)
                    WHERE h.pid=pg_backend_pid() AND h.granted AND NOT w.granted
                      AND w.locktype='advisory' AND w.objsubid=1 AND w.mode='ExclusiveLock'
                      AND h.pid=ANY(pg_blocking_pids(w.pid))""") != 1L) {
                    if (boostTask.isDone) error("Credit finished before owner barrier: ${boostTask.get()}")
                    check(System.nanoTime() < creditDeadline) { "Owner barrier timeout (firstIsAB=$firstIsAB)" }
                    Thread.sleep(5)
                }
                assertEquals(3L, num("""SELECT count(DISTINCT pid) FROM pg_locks
                    WHERE locktype='advisory' AND NOT granted AND pg_backend_pid()=ANY(pg_blocking_pids(pid))"""))
                println("R03 firstIsAB=$firstIsAB graph=2 owner=1")
                sql("COMMIT")
                futures.forEach { it.get(15, TimeUnit.SECONDS) }
                boostTask.get(15, TimeUnit.SECONDS)
            } finally {
                sql("ROLLBACK")
                workers.shutdownNow()
            }

            // Explicit proof of effective lock queueing in strict deterministic order
            assertEquals(listOf(1, 2), observedWaiters)
            assertTrue(boosterFuture.get().success, "Concurrent booster credit must succeed (firstIsAB=$firstIsAB)")
            assertEquals(InventoryQuantities(5, 1), stock(a, 71))
            assertEquals(InventoryQuantities(4, 4, delayed = 4), stock(a, 72))
            assertEquals(InventoryQuantities(5, 1), stock(b, 72))
            assertEquals(InventoryQuantities(4, 4, delayed = 4), stock(b, 71))
            assertEquals(b.toString(), value("SELECT user_id::text FROM user_card WHERE id=10"))
            assertEquals(b.toString(), value("SELECT user_id::text FROM user_card WHERE id=11"))
            assertEquals(a.toString(), value("SELECT user_id::text FROM user_card WHERE id=30"))
            assertEquals(a.toString(), value("SELECT user_id::text FROM user_card WHERE id=31"))
            verify("(SELECT count(*)=1 FROM booster_receipt WHERE user_id='$a')")
            checkAllInvariants()
        }
    }

    // --- COMPLEMENT C14: SSE cut during validation & mixed PENDING prune + third-party isolation ---

    @Test fun R04_C14_sseCutDuringValidationAndMixedPendingPruneAndThirdPartyIsolation() = scenario {
        seedRepriseCatalog()
        giveTech(a, 73, 4)
        giveTech(b, 71, 2) // b holds 2 of 71
        giveTech(c, 72, 2)

        val broker = MarketRealtimeBroker(nodeId = "reprise-c14-node", clock = clock)
        val relay = PostgresMarketRelay(metaData.url, "postgres", "", broker, pollMs = 50, livenessMs = 5_000L)
        val relayScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO)
        relay.start(relayScope)
        val relayWait = System.currentTimeMillis() + 5000
        while (!relay.connectedOnce.get() && System.currentTimeMillis() < relayWait) Thread.sleep(20)
        assertTrue(relay.connectedOnce.get())
        val alg = Algorithm.HMAC256("test-reprise-c14-secret")
        val client = HttpClient.newHttpClient()
        val aucEngine = engine
        val server = embeddedServer(Netty, port = 0, host = "127.0.0.1") {
            install(ContentNegotiation) { json() }
            install(Authentication) {
                jwt("auth-jwt") {
                    verifier(JWT.require(alg).withIssuer("inazuma-test").withAudience("inazuma-test").build())
                    validate { cred -> cred.payload.subject?.let { JWTPrincipal(cred.payload) } }
                }
            }
            routing {
                authenticate("auth-jwt") {
                    tradeRoutes(trade, tradeDetail)
                    auctionRoutes(aucEngine, auctionDetail)
                    marketQueryRoutes(query)
                    techniqueCardRoutes(techCardSvc)
                    marketRealtimeRoutes(broker, notices, clock)
                }
            }
        }.start(wait = false)
        val port = runBlocking { server.resolvedConnectors().single().port }

        fun openSse(actor: UUID): Pair<CopyOnWriteArrayList<String>, AutoCloseable> {
            val lines = CopyOnWriteArrayList<String>()
            val tok = JWT.create().withSubject(actor.toString())
                .withIssuer("inazuma-test").withAudience("inazuma-test")
                .withExpiresAt(Date.from(Instant.now().plusSeconds(3600))).sign(alg)
            val req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/api/inazuma/market/events"))
                .header("Authorization", "Bearer $tok").GET().build()
            val resp = client.send(req, HttpResponse.BodyHandlers.ofInputStream())
            assertEquals(200, resp.statusCode())
            val stream = resp.body()
            val t = Thread {
                try {
                    BufferedReader(InputStreamReader(stream)).use { br ->
                        while (true) {
                            val ln = br.readLine() ?: break
                            if (ln.isNotBlank()) lines += ln
                        }
                    }
                } catch (_: Exception) {}
            }
            t.isDaemon = true
            t.start()
            val until = System.currentTimeMillis() + 5000
            while (lines.none { it.contains("event: connected") } && System.currentTimeMillis() < until) Thread.sleep(20)
            return lines to AutoCloseable { runCatching { stream.close() }; t.interrupt() }
        }

        try {
            MarketRealtimeDispatch.withBroker(broker) {
                fun op(u: UUID) = http(port, alg, client, u, "operations", "{}").second.jsonObject["operationId"]!!.jsonPrimitive.content

                // Open SSE for Beta and Gamma (uninvolved third party!)
                val (betaFrames1, betaClose1) = openSse(b)
                val (gammaFrames, gammaClose) = openSse(c)
                try {
                    // Alpha publishes 2 ads: adVal (for validation+close) and adPrune (for mixed PENDING pruning)
                    assertEquals(200, http(port, alg, client, a, "trades",
                        """{"operationId":"${op(a)}","cards":["10"],"techniques":[{"techniqueCardId":"73","quantity":"1"}],"durationMinutes":60,"anonymous":false}""").first)
                    val adVal = num("SELECT max(id) FROM ad")
                    assertEquals(200, http(port, alg, client, a, "trades",
                        """{"operationId":"${op(a)}","cards":["11"],"techniques":[{"techniqueCardId":"73","quantity":"1"}],"durationMinutes":60,"anonymous":false}""").first)
                    val adPrune = num("SELECT max(id) FROM ad")

                    // Beta favorites adVal and submits mixed offers on BOTH ads (using b's 71x1 on adVal and 71x2 on adPrune)
                    assertEquals(200, http(port, alg, client, b, "ads/$adVal/favorite",
                        """{"operationId":"${op(b)}","favorite":true}""").first)
                    assertEquals(200, http(port, alg, client, b, "trades/$adVal/offers",
                        """{"operationId":"${op(b)}","version":"${ver(adVal)}","cards":["30"],"techniques":[{"techniqueCardId":"71","quantity":"1"}],"anonymous":false}""").first)
                    assertEquals(200, http(port, alg, client, b, "trades/$adPrune/offers",
                        """{"operationId":"${op(b)}","version":"${ver(adPrune)}","cards":["31"],"techniques":[{"techniqueCardId":"71","quantity":"2"}],"anonymous":false}""").first)
                    val valOffer = offerTarget(adVal, b)

                    // CUT Beta's SSE BEFORE validation AND mixed PENDING pruning!
                    betaClose1.close()
                    Thread.sleep(100)

                    // While Beta's SSE is DISCONNECTED:
                    // 1) Alpha validates Beta's mixed offer on adVal (reserves 71x1 -> F drops from 2 to 1 ->
                    //    Beta's mixed PENDING offer 31 + 71x2 on adPrune becomes impossible and is PHYSICALLY DELETED!)
                    assertEquals(200, http(port, alg, client, a, "trades/$adVal/offers/${valOffer.id}/validate",
                        """{"operationId":"${op(a)}","version":"${ver(adVal)}","offerVersion":"${valOffer.version}"}""").first)

                    // Verify physical deletion of mixed PENDING offer on adPrune (including player 31!)
                    assertEquals(0L, num("SELECT count(*) FROM trade_offer WHERE ad_id=$adPrune AND user_id='$b'"))
                    assertEquals("f", value("SELECT is_locked FROM user_card WHERE id=31"))

                    // 2) Alpha accepts Beta's validated mixed offer on adVal while Beta is still offline
                    val valOffer2 = offerTarget(adVal, b)
                    assertEquals(200, http(port, alg, client, a, "trades/$adVal/offers/${valOffer2.id}/accept",
                        """{"operationId":"${op(a)}","version":"${ver(adVal)}","offerVersion":"${valOffer2.version}"}""").first)

                    // 3) Third-party isolation check on Gamma (connected throughout!)
                    Thread.sleep(250)
                    val gammaDump = gammaFrames.joinToString("\n")
                    for (forbidden in listOf("quantityObtained", "quantityHeld", "quantityBound", "quantityConsumed", "publishable", "tradable", "offer_validated", "inventory.changed", "notices.changed")) {
                        assertFalse(gammaDump.contains(forbidden), "Third-party Gamma SSE must NEVER leak $forbidden:\n$gammaDump")
                    }
                    // Gamma cannot read Alpha's private technique stock (403) and sees no private counters in catalog/public cards
                    assertEquals(403, http(port, alg, client, c, "techniques/cards?userId=$a", prefix = "/api/inazuma/").first)
                    val publicCards = http(port, alg, client, c, "techniques/cards", prefix = "/api/inazuma/").second.jsonArray
                    assertTrue(publicCards.all { elem ->
                        val o = elem.jsonObject
                        val na = o["nextAvailableAt"]
                        (na == null || na is JsonNull) &&
                            (o["quantityObtained"]?.jsonPrimitive?.intOrNull ?: 0) == 0 &&
                            (o["quantityHeld"]?.jsonPrimitive?.intOrNull ?: 0) == 0
                    }, "Public /techniques/cards must expose zero personal counters or nextAvailableAt")
                    val catBody = http(port, alg, client, c, "catalog").second.toString()
                    assertFalse(catBody.contains("quantityHeld"))
                    assertFalse(catBody.contains("quantityObtained"))

                    // 4) Beta reconnects SSE and reconciles all authoritative views (lists, favorites, detail 404, stock, balance, alerts, unique v2 notice)
                    val (betaFrames2, betaClose2) = openSse(b)
                    try {
                        assertTrue(betaFrames2.any { it.contains("event: connected") })
                        // Closed ad detail inaccessible (404)
                        assertEquals(404, http(port, alg, client, b, "trades/$adVal").first)
                        // Favorites no longer list closed adVal
                        val favs = http(port, alg, client, b, "ads?tab=FAVORITES").second.jsonObject["items"]!!.jsonArray
                        assertTrue(favs.none { it.jsonObject["id"]!!.jsonPrimitive.content == adVal.toString() })
                        // MY_OFFERS empty (adPrune PENDING was pruned; adVal closed)
                        val myOffers = http(port, alg, client, b, "ads?tab=MY_OFFERS").second.jsonObject["items"]!!.jsonArray
                        assertTrue(myOffers.isEmpty())
                        // Private stock reflects H=1 on 71 (2-1) and H=1,P=0 (delayed 72h) on 73
                        val inv = http(port, alg, client, b, "inventory").second.jsonObject["techniques"]!!.jsonArray
                            .associateBy { it.jsonObject["techniqueCardId"]!!.jsonPrimitive.content }
                        assertEquals(1, inv.getValue("71").jsonObject["quantityHeld"]!!.jsonPrimitive.int)
                        assertEquals(1, inv.getValue("73").jsonObject["quantityHeld"]!!.jsonPrimitive.int)
                        assertEquals(0, inv.getValue("73").jsonObject["quantityPublishable"]!!.jsonPrimitive.int)
                        assertNotNull(inv.getValue("73").jsonObject["nextAvailableAt"]?.jsonPrimitive?.contentOrNull)
                        // Balance & alerts accessible
                        assertEquals(200, http(port, alg, client, b, "balance").first)
                        assertEquals(200, http(port, alg, client, b, "alerts").first)
                        // Offline v2 notice is unique, readable, and acknowledgeable once
                        val noticesBody = http(port, alg, client, b, "notices").second.jsonObject["notices"]!!.jsonArray
                        assertEquals(1, noticesBody.size)
                        val nid = noticesBody.single().jsonObject["id"]!!.jsonPrimitive.content
                        assertEquals(2, noticesBody.single().jsonObject["payload"]!!.jsonObject["payloadVersion"]!!.jsonPrimitive.int)
                        assertEquals(200, http(port, alg, client, b, "notices/ack", """{"ids":["$nid"]}""").first)
                        assertTrue(http(port, alg, client, b, "notices").second.jsonObject["notices"]!!.jsonArray.isEmpty())
                    } finally {
                        betaClose2.close()
                    }
                } finally {
                    betaClose1.close()
                    gammaClose.close()
                }
            }
            checkAllInvariants()
        } finally {
            runBlocking { relay.stop() }
            broker.closeAll()
            server.stop(100, 500)
        }
    }
}
