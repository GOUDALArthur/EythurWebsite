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
 * Lot 12C · Marché des cartes techniques et lots mixtes (C01 à C14 + migration/rollback + overflow + HTTP/SSE).
 */
internal class MarketLot12cTest : MarketScenario() {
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
    private val debug = DebugService(
        PlayerCardRepository(), techCardRepo, userCardRepo, inventory, learningRepo, users, progression, clock = clock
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

    private fun Connection.seed12cCatalog() {
        sql("""
            INSERT INTO expansion(id, name) VALUES (2, 'Chrono') ON CONFLICT (id) DO NOTHING;
            INSERT INTO player(id, name, element_id) VALUES (2, 'Mark', 2) ON CONFLICT (id) DO NOTHING;
            INSERT INTO player_variant(id, nickname, player_id, position_id) VALUES (2, 'GK', 2, 1) ON CONFLICT (id) DO NOTHING;
            INSERT INTO player_card(id, title, image_url, is_available, can_be_full_art, rarity_id, expansion_id, player_id) VALUES
                (8, 'Player Eight', 'p8.png', true, true, 4, 1, 1),
                (101, 'Player 101', 'p101.png', true, true, 5, 1, 2),
                (102, 'Player 102', 'p102.png', true, false, 3, 2, 1)
            ON CONFLICT (id) DO NOTHING;
            INSERT INTO player_card(id, title, image_url, is_available, can_be_full_art, rarity_id, expansion_id, player_id)
            SELECT i, 'P' || i, 'p.png', true, true, 2, 1, 1 FROM generate_series(201, 220) i
            ON CONFLICT (id) DO NOTHING;

            INSERT INTO technique(id, name, description, power, element_id, type_id, mastery_id) VALUES
                (8, 'Technique Eight', 'desc8', 80, 1, 1, 1),
                (9, 'Fire Tornado', 'desc9', 95, 1, 1, 1),
                (10, 'God Hand', 'desc10', 92, 2, 2, 1)
            ON CONFLICT (id) DO NOTHING;
            INSERT INTO player_technique(player_id, technique_id) VALUES (1, 9), (1, 10) ON CONFLICT DO NOTHING;

            INSERT INTO technique_card(id, image_url, is_available, technique_id, rarity_id, expansion_id) VALUES
                (8, 't8.png', true, 8, 3, 1),
                (71, 't71.png', true, 9, 5, 1),
                (72, 't72.png', true, 9, 4, 2),
                (73, 't73.png', true, 10, 4, 1),
                (74, 't74.png', false, 10, 2, 2)
            ON CONFLICT (id) DO NOTHING;

            INSERT INTO user_card(id, user_id, player_card_id, is_locked, is_favorite)
            SELECT i, CASE WHEN i < 30 THEN '$a' WHEN i < 50 THEN '$b' WHEN i < 60 THEN '$c' ELSE '$d' END::uuid,
                   5000000001, false, false
            FROM generate_series(23, 65) i
            ON CONFLICT (id) DO NOTHING;
        """)
    }

    private fun Connection.giveTech(user: UUID, cardId: Long, qty: Int, obtained: Int = qty, bound: Int = 0, consumed: Int = 0, obtainedAt: String = "2026-01-10T00:00:00Z") {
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

    // Queue contenders behind real graph advisory lock in deterministic order (both orders tested).
    private fun Connection.ordered(first: () -> Unit, second: () -> Unit) {
        val workers = Executors.newFixedThreadPool(2)
        sql("BEGIN; SELECT pg_advisory_xact_lock(20261225,2)")
        try {
            val tasks = listOf(first, second).mapIndexed { i, work ->
                val job = workers.submit<Unit> { work() }
                val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
                while (value("""SELECT count(*) FROM pg_locks WHERE locktype='advisory'
                    AND classid=20261225 AND objid=2 AND NOT granted
                    AND database=(SELECT oid FROM pg_database WHERE datname=current_database())""").toInt() != i + 1) {
                    if (job.isDone) job.get()
                    check(System.nanoTime() < until)
                    Thread.sleep(5)
                }
                job
            }
            sql("COMMIT")
            tasks.forEach { it.get(15, TimeUnit.SECONDS) }
        } finally {
            sql("ROLLBACK")
            workers.shutdownNow()
        }
    }

    private fun withHttpServer(
        broker: MarketRealtimeBroker? = null,
        relay: PostgresMarketRelay? = null,
        block: (Int, Algorithm, HttpClient) -> Unit
    ) {
        val alg = Algorithm.HMAC256("12c-synthetic-" + UUID.randomUUID())
        val server = embeddedServer(Netty, host = "127.0.0.1", port = 0) {
            install(ContentNegotiation) { json() }
            install(Authentication) {
                jwt("auth-jwt") {
                    verifier(JWT.require(alg).build())
                    validate { JWTPrincipal(it.payload) }
                }
            }
            routing {
                authenticate("auth-jwt") {
                    auctionRoutes(engine, auctionDetail)
                    tradeRoutes(trade, tradeDetail)
                    marketQueryRoutes(query)
                    techniqueCardRoutes(techCardSvc)
                    if (broker != null) marketRealtimeRoutes(broker, notices, clock)
                }
            }
        }.start(wait = false)
        try {
            val port = runBlocking { server.resolvedConnectors().single().port }
            MarketRealtimeDispatch.withBroker(broker) {
                block(port, alg, HttpClient.newHttpClient())
            }
        } finally {
            if (relay != null) runBlocking { relay.stop() }
            broker?.closeAll()
            server.stop(0, 2000)
        }
    }

    private fun http(
        port: Int, alg: Algorithm, client: HttpClient, actor: UUID?, path: String,
        body: String? = null, expected: Int = 200, prefix: String = "/api/inazuma/market/"
    ): Pair<Int, JsonElement> {
        val req = HttpRequest.newBuilder(URI("http://127.0.0.1:$port$prefix$path"))
        actor?.let {
            val tok = JWT.create().withSubject(it.toString())
                .withExpiresAt(Date.from(Instant.now().plusSeconds(3600))).sign(alg)
            req.header("Authorization", "Bearer $tok")
        }
        if (body != null) req.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body))
        else req.GET()
        val resp = client.send(req.build(), HttpResponse.BodyHandlers.ofString())
        assertEquals(expected, resp.statusCode(), "path=$prefix$path body=${resp.body()}")
        val elem = if (resp.body().isBlank()) buildJsonObject {} else Json.parseToJsonElement(resp.body())
        return resp.statusCode() to elem
    }

    @Test fun migration12cDeltaRollbackAndReplay() = MarketPostgresTest().database {
        sql(File("src/test/resources/technique-11b.sql").readText())
        sql(File("src/test/resources/core.sql").readText())
        sql(File("migrations/20261229120000_technique_stock.sql").readText())
        val up12c = File("migrations/20261230120000_market_techniques_12c.sql").readText()
        val down12c = File("rollback/20261230120000_market_techniques_12c.sql").readText()
        val down12b = File("rollback/20261229120000_technique_stock.sql").readText()

        // Populate existing 12B data: counters B>0, C>0, O>32767, receipts, wishes, player ads, favorites, notices
        sql("""
            UPDATE inventory_technique SET quantity_obtained=40000, quantity_held=10, quantity_bound=2, quantity_consumed=5,
                obtained_at='2026-02-01T12:00:00Z'::timestamptz WHERE user_id='$a' AND card_id=1;
            INSERT INTO technique_spend(user_id, operation_id, card_id, player_instance, result)
                VALUES('$a', '11111111-1111-4111-8111-000000000001', 1, 10, '{"ok":true}'::jsonb);
            INSERT INTO booster_receipt(user_id, operation_id, booster_id, result)
                VALUES('$a', '22222222-2222-4222-8222-000000000001', 1, '{"success":true}'::jsonb);
            INSERT INTO favorite_ad(user_id, ad_id) VALUES('$a', 1);
        """)
        val snapshotSql = """SELECT concat(
            (SELECT jsonb_agg(to_jsonb(i) ORDER BY user_id, card_id) FROM inventory_technique i),
            (SELECT jsonb_agg(to_jsonb(a) ORDER BY id) FROM ad a),
            (SELECT jsonb_agg(to_jsonb(s) ORDER BY user_id, operation_id) FROM technique_spend s),
            (SELECT jsonb_agg(to_jsonb(r) ORDER BY user_id, operation_id) FROM booster_receipt r),
            (SELECT jsonb_agg(to_jsonb(f) ORDER BY user_id, ad_id) FROM favorite_ad f)
        )"""
        val beforeSnap = value(snapshotSql)

        // Simulate interrupted migration (rollback midway) then apply cleanly and reapply idempotently
        sql(up12c.substringBefore("CREATE INDEX") + "ROLLBACK;")
        assertEquals(beforeSnap, value(snapshotSql))
        sql(up12c)
        assertEquals(beforeSnap, value(snapshotSql))
        sql(up12c)
        assertEquals(beforeSnap, value(snapshotSql))

        // Verify RLS and grants on market_settlement_block
        for (role in listOf("anon", "authenticated", "market_inherited")) {
            verify("NOT has_table_privilege('$role', 'market_settlement_block', 'SELECT,INSERT,UPDATE,DELETE')")
        }
        verify("has_table_privilege('service_role', 'market_settlement_block', 'SELECT,INSERT,UPDATE,DELETE')")

        // Active block refuses 12C rollback
        sql("INSERT INTO market_settlement_block(ad_id, reason, recipient_user_id, technique_card_id, required_quantity) VALUES(1, 'recipient_capacity_exceeded', '$a', 1, 1)")
        val err = assertFailsWith<SQLException> { sql(down12c) }
        assertEquals("P0001", err.sqlState)
        sql("ROLLBACK")

        // Clearing block permits clean 12C local rollback without touching 12B data; re-apply works
        sql("DELETE FROM market_settlement_block")
        sql(down12c)
        assertEquals(beforeSnap, value(snapshotSql))
        verify("to_regclass('public.market_settlement_block') IS NULL")
        sql(up12c)
        assertEquals(beforeSnap, value(snapshotSql))

        // 12B rollback still refused when 12B counters/receipts exist
        val err12b = assertFailsWith<SQLException> { sql(down12b) }
        assertEquals("P0001", err12b.sqlState)
        sql("ROLLBACK")
    }

    @Test fun C01_lotLimitsAndAggregation() = scenario {
        seed12cCatalog()
        giveTech(a, 71, 30)
        giveTech(b, 72, 30)

        withHttpServer { port, alg, client ->
            fun op(u: UUID) = http(port, alg, client, u, "operations", "{}").second.jsonObject["operationId"]!!.jsonPrimitive.content

            // Auction: technique x1 passes; x2, player+technique, empty, 0, negative, fraction, overflow fail
            http(port, alg, client, a, "auctions",
                """{"operationId":"${op(a)}","techniques":[{"techniqueCardId":"71","quantity":"1"}],"startingPrice":"10","reservePrice":"20","durationMinutes":30}""", 200)
            verify("(SELECT count(*)=1 AND sum(quantity)=1 FROM to_sell_technique WHERE ad_id=1) AND NOT EXISTS(SELECT FROM to_sell WHERE ad_id=1)")

            for (badBody in listOf(
                """{"operationId":"${op(a)}","techniques":[{"techniqueCardId":"71","quantity":"2"}],"startingPrice":"10","reservePrice":"20","durationMinutes":30}""",
                """{"operationId":"${op(a)}","cards":["10"],"techniques":[{"techniqueCardId":"71","quantity":"1"}],"startingPrice":"10","reservePrice":"20","durationMinutes":30}""",
                """{"operationId":"${op(a)}","cards":[],"techniques":[],"startingPrice":"10","reservePrice":"20","durationMinutes":30}""",
                """{"operationId":"${op(a)}","techniques":[{"techniqueCardId":"71","quantity":"0"}],"startingPrice":"10","reservePrice":"20","durationMinutes":30}""",
                """{"operationId":"${op(a)}","techniques":[{"techniqueCardId":"71","quantity":"-1"}],"startingPrice":"10","reservePrice":"20","durationMinutes":30}""",
                """{"operationId":"${op(a)}","techniques":[{"techniqueCardId":"71","quantity":"1.5"}],"startingPrice":"10","reservePrice":"20","durationMinutes":30}""",
                """{"operationId":"${op(a)}","techniques":[{"techniqueCardId":"71","quantity":"99999999999999999999"}],"startingPrice":"10","reservePrice":"20","durationMinutes":30}""",
                """{"operationId":"${op(a)}","techniques":[{"techniqueCardId":"9999","quantity":"1"}],"startingPrice":"10","reservePrice":"20","durationMinutes":30}""",
                """{"operationId":"${op(a)}","cards":["10","10"],"startingPrice":"10","reservePrice":"20","durationMinutes":30}"""
            )) {
                http(port, alg, client, a, "auctions", badBody, 400)
            }

            // Trade ad: 2 players + 7 + 7 of same technique = 16 units (1 aggregated row x14); +1 = 17 rejected
            http(port, alg, client, a, "trades",
                """{"operationId":"${op(a)}","cards":["10","11"],"techniques":[{"techniqueCardId":"71","quantity":"7"},{"techniqueCardId":"71","quantity":"7"}],"durationMinutes":60}""", 200)
            val adMixed = num("SELECT max(id) FROM ad")
            verify("(SELECT count(*)=2 FROM to_sell WHERE ad_id=$adMixed) AND (SELECT count(*)=1 AND sum(quantity)=14 FROM to_sell_technique WHERE ad_id=$adMixed)")

            http(port, alg, client, a, "trades",
                """{"operationId":"${op(a)}","cards":["12","13"],"techniques":[{"techniqueCardId":"71","quantity":"7"},{"techniqueCardId":"71","quantity":"8"}],"durationMinutes":60}""", 400)

            // Trade offer: 2 players + 7 + 7 = 16 passes; 17 rejected
            http(port, alg, client, b, "trades/$adMixed/offers",
                """{"operationId":"${op(b)}","version":"1","cards":["30","31"],"techniques":[{"techniqueCardId":"72","quantity":"7"},{"techniqueCardId":"72","quantity":"7"}]}""", 200)
            val offerId = num("SELECT max(id) FROM trade_offer")
            verify("(SELECT count(*)=2 FROM to_form WHERE trade_offer_id=$offerId) AND (SELECT count(*)=1 AND sum(quantity)=14 FROM to_form_technique WHERE trade_offer_id=$offerId)")

            http(port, alg, client, b, "trades/$adMixed/offers/$offerId/edit",
                """{"operationId":"${op(b)}","version":"2","offerVersion":"1","cards":["30","31"],"techniques":[{"techniqueCardId":"72","quantity":"7"},{"techniqueCardId":"72","quantity":"8"}]}""", 400)

            // Pure technique 16 passes, 17 fails
            giveTech(a, 73, 20)
            http(port, alg, client, a, "trades",
                """{"operationId":"${op(a)}","techniques":[{"techniqueCardId":"73","quantity":"16"}],"durationMinutes":60}""", 200)
            http(port, alg, client, a, "trades",
                """{"operationId":"${op(a)}","techniques":[{"techniqueCardId":"73","quantity":"17"}],"durationMinutes":60}""", 400)

            // Legacy player-only request fingerprint preservation
            val opLegacy = op(a)
            http(port, alg, client, a, "auctions",
                """{"operationId":"$opLegacy","cards":["12"],"startingPrice":"10","reservePrice":"20","durationMinutes":30}""", 200)
            // Exact replay returns 200 without creating a second ad
            val beforeAds = num("SELECT count(*) FROM ad")
            http(port, alg, client, a, "auctions",
                """{"operationId":"$opLegacy","cards":["12"],"startingPrice":"10","reservePrice":"20","durationMinutes":30}""", 200)
            assertEquals(beforeAds, num("SELECT count(*) FROM ad"))
        }
        checkAllInvariants()
    }

    @Test fun C02_wishesBothFamiliesAndLimits() = scenario {
        seed12cCatalog()
        giveTech(a, 71, 5)
        // 15 distinct player wishes + 1 technique wish (14 + 20 = 34 on 1 slot) => 16 total keys OK
        val fifteenPlayers = (201L..215L).map { Wish(it, 5) }
        val mergedTechWishes = listOf(TechniqueWish(71, 14), TechniqueWish(71, 20))
        trade.publish(a, key(), emptyList(), 60, techniques = listOf(71L to 1L),
            wishes = fifteenPlayers, techniqueWishes = mergedTechWishes)
        val adId = num("SELECT max(id) FROM ad")
        verify("(SELECT count(*)=15 FROM trade_wish WHERE ad_id=$adId) AND (SELECT count(*)=1 AND sum(quantity)=34 FROM trade_wish_technique WHERE ad_id=$adId)")

        // 17th model (technique or player) rejected
        rejected("invalid_wish") {
            trade.mutate(a, key(), adId, ver(adId), WISHES,
                wishes = fifteenPlayers, techniqueWishes = mergedTechWishes + TechniqueWish(72, 1))
        }
        rejected("invalid_wish") {
            trade.mutate(a, key(), adId, ver(adId), WISHES,
                wishes = fifteenPlayers + Wish(216, 1), techniqueWishes = mergedTechWishes)
        }

        // Player #8 and Technique #8 occupy 2 distinct slots; foil and maxed variants occupy separate slots
        val polyPlayers = listOf(
            Wish(8, 1), Wish(8, 2, foil = true), Wish(8, 3, maxed = true),
            Wish(8, 4, foil = true) // merges with foil=true -> qty 6
        ) + (201L..211L).map { Wish(it, 1) } // 3 + 11 = 14 player keys
        val polyTechs = listOf(TechniqueWish(8, Long.MAX_VALUE), TechniqueWish(71, 1)) // + 2 = 16 keys!
        trade.mutate(a, key(), adId, ver(adId), WISHES, wishes = polyPlayers, techniqueWishes = polyTechs)
        verify("""(SELECT count(*)=14 FROM trade_wish WHERE ad_id=$adId)
            AND (SELECT quantity=6 FROM trade_wish WHERE ad_id=$adId AND player_card_id=8 AND is_foil)
            AND (SELECT count(*)=2 FROM trade_wish_technique WHERE ad_id=$adId)
            AND (SELECT quantity=${Long.MAX_VALUE} FROM trade_wish_technique WHERE ad_id=$adId AND technique_card_id=8)""")

        // Long.MAX_VALUE + 1 rejected
        rejected("invalid_wish") {
            trade.mutate(a, key(), adId, ver(adId), WISHES,
                techniqueWishes = listOf(TechniqueWish(8, Long.MAX_VALUE), TechniqueWish(8, 1)))
        }
        checkAllInvariants()
    }

    @Test fun C03_overlapRuleSameTechniqueDifferentEditionAndPureTechTrade() = scenario {
        seed12cCatalog()
        giveTech(a, 71, 4, obtainedAt = "2026-01-01T00:00:00Z")
        giveTech(b, 71, 3, obtainedAt = "2026-01-05T00:00:00Z")
        giveTech(b, 72, 2, obtainedAt = "2026-01-06T00:00:00Z")

        // Ad selling 71x2 (technique 9), wishing 71x5 (indicative only!)
        trade.publish(a, key(), emptyList(), 60, techniques = listOf(71L to 2L),
            techniqueWishes = listOf(TechniqueWish(71, 5)))
        val adId = num("SELECT max(id) FROM ad")

        // Offer with same technique_card_id 71 (even different qty 1) -> rejected (Decision 331)
        rejected("invalid_lot") {
            trade.mutate(b, key(), adId, ver(adId), CREATE, techniques = listOf(71L to 1L))
        }
        // Selection check marks 71 INCOMPATIBLE
        val check71 = tradeDetail.check(adId, b, emptyList(), listOf(71L to 1L))
        assertEquals("INCOMPATIBLE", check71["unavailableTechniques"]!!.jsonObject["71"]!!.jsonPrimitive.content)

        // Offer with distinct edition 72 of SAME technique 9, NOT matching wish 71 -> admitted!
        trade.mutate(b, key(), adId, ver(adId), CREATE, techniques = listOf(72L to 1L))
        val detailJson = tradeDetail.read(adId, a)
        assertTrue(detailJson["cards"]!!.jsonArray.isEmpty())
        assertEquals("71", detailJson["techniques"]!!.jsonArray.single().jsonObject["techniqueCardId"]!!.jsonPrimitive.content)

        val goldABefore = num("SELECT gold FROM user_data WHERE user_id='$a'")
        val goldBBefore = num("SELECT gold FROM user_data WHERE user_id='$b'")

        // Accept pure technique trade (0 player cards on both sides)
        trade.mutate(a, key(), adId, ver(adId), ACCEPT, offerTarget(adId, b))

        // Verify stocks, O/H, first dates preserved/created, 72h delays, 0 gold change, 0 auction sales, v2 notices
        assertEquals(InventoryQuantities(4, 2), stock(a, 71))
        assertEquals(InventoryQuantities(1, 1, delayed = 1), stock(a, 72))
        assertEquals(InventoryQuantities(5, 5, delayed = 2), stock(b, 71))
        assertEquals(InventoryQuantities(2, 1), stock(b, 72))
        assertEquals("2026-01-01T00:00:00Z", value("SELECT to_char(obtained_at AT TIME ZONE 'UTC','YYYY-MM-DD\"T\"HH24:MI:SS\"Z\"') FROM inventory_technique WHERE user_id='$a' AND card_id=71"))
        assertEquals("2026-01-05T00:00:00Z", value("SELECT to_char(obtained_at AT TIME ZONE 'UTC','YYYY-MM-DD\"T\"HH24:MI:SS\"Z\"') FROM inventory_technique WHERE user_id='$b' AND card_id=71"))
        assertEquals(time, Instant.parse(value("SELECT to_char(obtained_at AT TIME ZONE 'UTC','YYYY-MM-DD\"T\"HH24:MI:SS\"Z\"') FROM inventory_technique WHERE user_id='$a' AND card_id=72")))
        assertEquals(goldABefore, num("SELECT gold FROM user_data WHERE user_id='$a'"))
        assertEquals(goldBBefore, num("SELECT gold FROM user_data WHERE user_id='$b'"))
        assertEquals(0L, num("SELECT count(*) FROM auction_sale"))
        assertEquals(0L, num("SELECT count(*) FROM auction_sale_technique"))
        val noticesA = notices.pending(a)
        assertEquals(1, noticesA.size)
        assertEquals(2, noticesA.single().payload["payloadVersion"]!!.jsonPrimitive.int)
        checkAllInvariants()
    }

    @Test fun C04_previouslyRejectedSignatureAndIndependence() = scenario {
        seed12cCatalog()
        giveTech(a, 73, 5)
        giveTech(b, 71, 6)
        giveTech(c, 71, 6)
        // Ad 1 and Ad 2 by a
        trade.publish(a, key(), emptyList(), 60, techniques = listOf(73L to 1L))
        val ad1 = num("SELECT max(id) FROM ad")
        trade.publish(a, key(), emptyList(), 60, techniques = listOf(73L to 1L))
        val ad2 = num("SELECT max(id) FROM ad")

        // Mixed offer {players: [30, 31], techniques: [71x3]} rejected
        trade.mutate(b, key(), ad1, ver(ad1), CREATE, lot = listOf(30, 31), techniques = listOf(71L to 3L), anonymous = false)
        trade.mutate(a, key(), ad1, ver(ad1), REJECT, offerTarget(ad1, b))

        // Recreate with reversed order, split 71x1 + 71x2, and flipped anonymity -> previously_rejected!
        rejected("previously_rejected") {
            trade.mutate(b, key(), ad1, ver(ad1), CREATE, lot = listOf(31, 30), techniques = listOf(71L to 1L, 71L to 2L), anonymous = true)
        }
        // Create a different offer (71x2) -> admitted!
        trade.mutate(b, key(), ad1, ver(ad1), CREATE, lot = listOf(30, 31), techniques = listOf(71L to 2L), anonymous = true)
        // Edit that offer back to rejected signature (reversed order, split 1+2, flipped anonymity) -> previously_rejected!
        rejected("previously_rejected") {
            trade.mutate(b, key(), ad1, ver(ad1), EDIT, offerTarget(ad1, b),
                lot = listOf(31, 30), techniques = listOf(71L to 2L, 71L to 1L), anonymous = false)
        }
        // Swapping one player instance (30 -> 32) -> admitted!
        trade.mutate(b, key(), ad1, ver(ad1), EDIT, offerTarget(ad1, b),
            lot = listOf(32, 31), techniques = listOf(71L to 3L))

        // Repeat with pure technique (no players) + independence across authors (c) and ads (ad2)
        trade.mutate(b, key(), ad1, ver(ad1), WITHDRAW, offerTarget(ad1, b))
        trade.mutate(b, key(), ad1, ver(ad1), CREATE, techniques = listOf(71L to 3L))
        trade.mutate(a, key(), ad1, ver(ad1), REJECT, offerTarget(ad1, b))
        rejected("previously_rejected") {
            trade.mutate(b, key(), ad1, ver(ad1), CREATE, techniques = listOf(71L to 1L, 71L to 2L), anonymous = true)
        }
        // Different author (c) on ad1 -> admitted!
        trade.mutate(c, key(), ad1, ver(ad1), CREATE, techniques = listOf(71L to 3L))
        // Same author (b) on ad2 -> admitted!
        trade.mutate(b, key(), ad2, ver(ad2), CREATE, techniques = listOf(71L to 3L))

        // Exhaust b's stock of 71 to H=0 and verify rejected offer detail remains readable!
        trade.mutate(b, key(), ad2, ver(ad2), WITHDRAW, offerTarget(ad2, b))
        debug.changeManuscripts(b, 71, 0, absolute = true)
        assertEquals(0, stock(b, 71).held)
        val detailAfterExhaust = tradeDetail.read(ad1, b)
        val rejectedOffers = detailAfterExhaust["offers"]!!.jsonArray.filter {
            it.jsonObject["state"]!!.jsonPrimitive.content == "REJECTED" && it.jsonObject["isMine"]!!.jsonPrimitive.boolean
        }
        assertEquals(2, rejectedOffers.size)
        assertTrue(rejectedOffers.all { it.jsonObject["techniques"]!!.jsonArray.single().jsonObject["quantity"]!!.jsonPrimitive.content == "3" })
        checkAllInvariants()
    }

    @Test fun C05_scheduledReservationActivationAndCancelCooldown() = scenario {
        seed12cCatalog()
        giveTech(a, 71, 4)

        // Part 1: scheduled -> activate -> cancel
        val begin1 = start.plusSeconds(3600)
        trade.publish(a, key(), emptyList(), 120, beginAt = begin1, techniques = listOf(71L to 2L))
        val ad1 = num("SELECT max(id) FROM ad")
        assertEquals(InventoryQuantities(4, 4, reserved = 2), stock(a, 71))

        time = begin1
        assertTrue(deadlines.wake(ad1))
        assertEquals("ACTIVE", tradeDetail.read(ad1, b)["state"]!!.jsonPrimitive.content)
        // No double reservation on activation
        assertEquals(InventoryQuantities(4, 4, reserved = 2), stock(a, 71))

        val cancelAt1 = begin1.plusSeconds(600)
        time = cancelAt1
        trade.mutate(a, key(), ad1, ver(ad1), CANCEL)
        assertEquals(InventoryQuantities(4, 4, reserved = 0, delayed = 2), stock(a, 71, cancelAt1))
        assertEquals(2, stock(a, 71, cancelAt1).publishable)
        assertEquals(cancelAt1 + rules.cooldown, Instant.parse(value("SELECT to_char(expires_at AT TIME ZONE 'UTC','YYYY-MM-DD\"T\"HH24:MI:SS\"Z\"') FROM technique_delay WHERE user_id='$a' AND card_id=71")))

        // Part 2: scheduled -> cancel BEFORE beginAt
        val begin2 = cancelAt1.plusSeconds(3600)
        trade.publish(a, key(), emptyList(), 120, beginAt = begin2, techniques = listOf(71L to 2L))
        val ad2 = num("SELECT max(id) FROM ad")
        assertEquals(InventoryQuantities(4, 4, reserved = 2, delayed = 2), stock(a, 71, cancelAt1))

        val cancelAt2 = cancelAt1.plusSeconds(1200)
        time = cancelAt2
        trade.mutate(a, key(), ad2, ver(ad2), CANCEL)
        assertEquals(InventoryQuantities(4, 4, reserved = 0, delayed = 4), stock(a, 71, cancelAt2))
        assertEquals(0, stock(a, 71, cancelAt2).publishable)
        // At cancelAt1 + 72h, first 2 expire leaving 2 publishable; at cancelAt2 + 72h, all 4 publishable
        assertEquals(2, stock(a, 71, cancelAt1 + rules.cooldown).publishable)
        assertEquals(4, stock(a, 71, cancelAt2 + rules.cooldown).publishable)
        checkAllInvariants(cancelAt2)
    }

    @Test fun C06_pendingPruningOnFreeDropBoundAndBoundLearning() = scenario {
        seed12cCatalog()
        // H=5 for a on 71: 2 announced on adSelf, 1 validated on adVal => R=3, F=2
        giveTech(a, 71, 5)
        giveTech(b, 73, 10)
        trade.publish(a, key(), emptyList(), 120, techniques = listOf(71L to 2L))
        trade.publish(b, key(), emptyList(), 120, techniques = listOf(73L to 1L))
        val adVal = num("SELECT max(id) FROM ad")
        trade.mutate(a, key(), adVal, ver(adVal), CREATE, techniques = listOf(71L to 1L))
        trade.mutate(b, key(), adVal, ver(adVal), VALIDATE, offerTarget(adVal, a))

        // Three distinct ads with PENDING offers from a: two x2 (one mixed with player 11!) and one x1
        trade.publish(b, key(), emptyList(), 120, techniques = listOf(73L to 1L)); val adP1 = num("SELECT max(id) FROM ad")
        trade.publish(b, key(), emptyList(), 120, techniques = listOf(73L to 1L)); val adP2 = num("SELECT max(id) FROM ad")
        trade.publish(b, key(), emptyList(), 120, techniques = listOf(73L to 1L)); val adP3 = num("SELECT max(id) FROM ad")

        trade.mutate(a, key(), adP1, ver(adP1), CREATE, lot = listOf(11), techniques = listOf(71L to 2L))
        trade.mutate(a, key(), adP2, ver(adP2), CREATE, techniques = listOf(71L to 2L))
        trade.mutate(a, key(), adP3, ver(adP3), CREATE, techniques = listOf(71L to 1L))
        val vP1Before = ver(adP1); val vP2Before = ver(adP2); val vP3Before = ver(adP3)
        assertEquals(3L, num("SELECT count(*) FROM trade_offer WHERE user_id='$a' AND state_id=1"))

        // Learn 1 free unit (B=0) -> H=4, R=3, F=1, C=1
        assertIs<TechniqueLearningResult.Success>(progression.learnTechnique(a, 10, 71))
        assertEquals(InventoryQuantities(5, 4, bound = 0, consumed = 1, reserved = 3), stock(a, 71))

        // Both x2 offers physically deleted (including player card 11!), NOT rejected; x1 remains!
        assertEquals(0L, num("SELECT count(*) FROM trade_offer WHERE ad_id IN ($adP1, $adP2)"))
        assertEquals(0L, num("SELECT count(*) FROM to_form WHERE user_card_id=11"))
        assertEquals(1L, num("SELECT count(*) FROM trade_offer WHERE ad_id=$adP3 AND state_id=1"))
        assertTrue(ver(adP1) > vP1Before && ver(adP2) > vP2Before)
        assertEquals(vP3Before, ver(adP3))

        // Later credit does NOT restore deleted offers
        debug.changeManuscripts(a, 71, 2)
        assertEquals(0L, num("SELECT count(*) FROM trade_offer WHERE ad_id IN ($adP1, $adP2)"))

        // Now H=6, R=3, F=3. Create PENDING x3 on adP1. Bind 2 units -> F drops to 1 -> adP1 deleted, adP3 (x1) survives!
        trade.mutate(a, key(), adP1, ver(adP1), CREATE, techniques = listOf(71L to 3L))
        assertTrue(marketWrite(graph = true, clock = clock) {
            owners(listOf(a))
            TechniqueStock(this, inventory, a, setOf(71L)).bind(listOf(71L to 3L), mapOf(71L to 2L)) // C=1, B+2 -> prog 3
        })
        assertEquals(InventoryQuantities(7, 6, bound = 2, consumed = 1, reserved = 3), stock(a, 71))
        assertEquals(0L, num("SELECT count(*) FROM trade_offer WHERE ad_id=$adP1"))
        assertEquals(1L, num("SELECT count(*) FROM trade_offer WHERE ad_id=$adP3 AND state_id=1"))

        // Bound learning (B=2 > 0) keeps F=1 stable -> adP3 (x1) SURVIVES!
        assertIs<TechniqueLearningResult.Success>(progression.learnTechnique(a, 10, 71))
        assertEquals(InventoryQuantities(7, 5, bound = 1, consumed = 2, reserved = 3), stock(a, 71))
        assertEquals(1L, num("SELECT count(*) FROM trade_offer WHERE ad_id=$adP3 AND state_id=1"))

        // Debug decrease reducing F from 1 to 0 -> adP3 (x1) deleted!
        debug.changeManuscripts(a, 71, -1)
        assertEquals(0L, num("SELECT count(*) FROM trade_offer WHERE ad_id=$adP3"))

        // Expiry protection: consume remaining bound unit first so B=0, then free unit backs PENDING on adDue.
        assertIs<TechniqueLearningResult.Success>(progression.learnTechnique(a, 10, 71)) // B: 1 -> 0
        debug.changeManuscripts(a, 71, 1) // F=1, B=0
        trade.publish(b, key(), emptyList(), 30, techniques = listOf(73L to 1L)); val adDue = num("SELECT max(id) FROM ad")
        trade.mutate(a, key(), adDue, ver(adDue), CREATE, techniques = listOf(71L to 1L))
        time = time.plusSeconds(1800) // adDue is now due!
        assertEquals(TechniqueLearningResult.Rejected, progression.learnTechnique(a, 10, 71))
        assertEquals(1L, num("SELECT count(*) FROM trade_offer WHERE ad_id=$adDue AND state_id=1"))
        assertTrue(deadlines.wake(adDue)) // worker settles adDue -> PENDING becomes REJECTED, seller delay preserved!
        assertIs<TechniqueLearningResult.Success>(progression.learnTechnique(a, 10, 71))
        checkAllInvariants()
    }

    @Test fun C07_deterministicRacesLearnVsValidateAndDirectAcceptAndDualValidate() {
        // (a) Learn vs Validate on last unit (both orders)
        for (learnFirst in listOf(true, false)) scenario {
            seed12cCatalog()
            giveTech(a, 71, 1)
            giveTech(b, 73, 1)
            trade.publish(b, key(), emptyList(), 60, techniques = listOf(73L to 1L))
            val adId = num("SELECT max(id) FROM ad")
            trade.mutate(a, key(), adId, ver(adId), CREATE, techniques = listOf(71L to 1L))
            val t = offerTarget(adId, a)
            val v = ver(adId)
            val learnRes = CompletableFuture<TechniqueLearningResult>()
            val valRes = CompletableFuture<String>()
            val learnTask = { learnRes.complete(progression.learnTechnique(a, 10, 71)); Unit }
            val valTask = {
                try { trade.mutate(b, key(), adId, v, VALIDATE, t); valRes.complete("ok") }
                catch (e: MarketConflict) { valRes.complete(e.code) }
                Unit
            }
            if (learnFirst) ordered(learnTask, valTask) else ordered(valTask, learnTask)
            if (learnFirst) {
                assertIs<TechniqueLearningResult.Success>(learnRes.get())
                assertEquals("selection_changed", valRes.get())
                assertEquals(InventoryQuantities(1, 0, consumed = 1), stock(a, 71))
                assertEquals(0L, num("SELECT count(*) FROM trade_offer WHERE ad_id=$adId"))
            } else {
                assertEquals("ok", valRes.get())
                assertEquals(TechniqueLearningResult.Rejected, learnRes.get())
                assertEquals(InventoryQuantities(1, 1, reserved = 1), stock(a, 71))
                assertEquals(71L, num("SELECT token FROM user_data WHERE user_id='$a'"))
            }
            checkAllInvariants()
        }

        // (b) Learn vs Direct Accept on last unit (both orders)
        for (learnFirst in listOf(true, false)) scenario {
            seed12cCatalog()
            giveTech(a, 71, 1)
            giveTech(b, 73, 1)
            trade.publish(b, key(), emptyList(), 60, techniques = listOf(73L to 1L))
            val adId = num("SELECT max(id) FROM ad")
            trade.mutate(a, key(), adId, ver(adId), CREATE, techniques = listOf(71L to 1L))
            val t = offerTarget(adId, a)
            val v = ver(adId)
            val learnRes = CompletableFuture<TechniqueLearningResult>()
            val accRes = CompletableFuture<String>()
            val learnTask = { learnRes.complete(progression.learnTechnique(a, 10, 71)); Unit }
            val accTask = {
                try { trade.mutate(b, key(), adId, v, ACCEPT, t); accRes.complete("ok") }
                catch (e: MarketConflict) { accRes.complete(e.code) }
                Unit
            }
            if (learnFirst) ordered(learnTask, accTask) else ordered(accTask, learnTask)
            if (learnFirst) {
                assertIs<TechniqueLearningResult.Success>(learnRes.get())
                assertEquals("selection_changed", accRes.get())
                assertEquals(InventoryQuantities(1, 0, consumed = 1), stock(a, 71))
                assertEquals(InventoryQuantities(0, 0), stock(b, 71))
            } else {
                assertEquals("ok", accRes.get())
                assertEquals(TechniqueLearningResult.Rejected, learnRes.get())
                assertEquals(InventoryQuantities(1, 0), stock(a, 71))
                assertEquals(InventoryQuantities(1, 1, delayed = 1), stock(b, 71))
                assertEquals(71L, num("SELECT token FROM user_data WHERE user_id='$a'"))
            }
            checkAllInvariants()
        }

        // (c) Two concurrent validations on the last free unit (both orders)
        for (firstAdWins in listOf(true, false)) scenario {
            seed12cCatalog()
            giveTech(a, 71, 1)
            giveTech(b, 73, 2)
            trade.publish(b, key(), emptyList(), 60, techniques = listOf(73L to 1L)); val ad1 = num("SELECT max(id) FROM ad")
            trade.publish(b, key(), emptyList(), 60, techniques = listOf(73L to 1L)); val ad2 = num("SELECT max(id) FROM ad")
            trade.mutate(a, key(), ad1, ver(ad1), CREATE, techniques = listOf(71L to 1L))
            trade.mutate(a, key(), ad2, ver(ad2), CREATE, techniques = listOf(71L to 1L))
            val t1 = offerTarget(ad1, a); val v1 = ver(ad1)
            val t2 = offerTarget(ad2, a); val v2 = ver(ad2)
            val r1 = CompletableFuture<String>(); val r2 = CompletableFuture<String>()
            val task1 = { try { trade.mutate(b, key(), ad1, v1, VALIDATE, t1); r1.complete("ok") } catch (e: MarketConflict) { r1.complete(e.code) }; Unit }
            val task2 = { try { trade.mutate(b, key(), ad2, v2, VALIDATE, t2); r2.complete("ok") } catch (e: MarketConflict) { r2.complete(e.code) }; Unit }
            if (firstAdWins) ordered(task1, task2) else ordered(task2, task1)
            assertEquals(if (firstAdWins) "ok" else "selection_changed", r1.get())
            assertEquals(if (firstAdWins) "selection_changed" else "ok", r2.get())
            assertEquals(InventoryQuantities(1, 1, reserved = 1), stock(a, 71))
            checkAllInvariants()
        }

        // (d) Replay B08, B09, B11, B12 with REAL 12C market commitments
        scenario {
            seed12cCatalog()
            // B08 real: obtain 1, trade it away -> O=1, H=0, discovery preserved, bind fails, return raises O to 2
            giveTech(a, 71, 1)
            giveTech(b, 73, 2)
            trade.publish(b, key(), emptyList(), 60, techniques = listOf(73L to 1L)); val ad1 = num("SELECT max(id) FROM ad")
            trade.mutate(a, key(), ad1, ver(ad1), CREATE, techniques = listOf(71L to 1L))
            trade.mutate(b, key(), ad1, ver(ad1), ACCEPT, offerTarget(ad1, a))
            assertEquals(InventoryQuantities(1, 0), stock(a, 71))
            assertFalse(marketWrite(graph = true, clock = clock) { owners(listOf(a)); TechniqueStock(this, inventory, a, setOf(71L)).bind(listOf(71L to 1L), mapOf(71L to 1L)) })
            // Return via another trade (after b's cooldown expires)
            time = time + rules.cooldown
            trade.publish(b, key(), emptyList(), 60, techniques = listOf(71L to 1L)); val ad2 = num("SELECT max(id) FROM ad")
            trade.mutate(a, key(), ad2, ver(ad2), CREATE, techniques = listOf(73L to 1L))
            trade.mutate(b, key(), ad2, ver(ad2), ACCEPT, offerTarget(ad2, a))
            assertEquals(InventoryQuantities(2, 1, delayed = 1), stock(a, 71))
            assertEquals(0, stock(a, 71).bound)
            checkAllInvariants()
        }
    }

    @Test fun C08_validatedAcceptVsDirectAcceptAndReplayAndStaleVersion() {
        for (validated in listOf(true, false)) scenario {
            seed12cCatalog()
            giveTech(a, 73, 2)
            giveTech(b, 71, 3)
            giveTech(c, 72, 2)
            trade.publish(a, key(), emptyList(), 60, techniques = listOf(73L to 1L))
            val adId = num("SELECT max(id) FROM ad")
            trade.mutate(b, key(), adId, ver(adId), CREATE, techniques = listOf(71L to 3L))
            trade.mutate(c, key(), adId, ver(adId), CREATE, techniques = listOf(72L to 2L))
            // Validate losing offer c so we prove losing validations are released too
            trade.mutate(a, key(), adId, ver(adId), VALIDATE, offerTarget(adId, c))
            if (validated) {
                trade.mutate(a, key(), adId, ver(adId), VALIDATE, offerTarget(adId, b))
                assertEquals(InventoryQuantities(3, 3, reserved = 3), stock(b, 71))
            } else {
                assertEquals(InventoryQuantities(3, 3, reserved = 0), stock(b, 71))
            }

            // Stale version fails without effect
            val staleVersion = ver(adId) - 1
            rejected("version_changed") { trade.mutate(a, key(), adId, staleVersion, ACCEPT, offerTarget(adId, b)) }

            val opAccept = key()
            val curVer = ver(adId)
            val bTarget = offerTarget(adId, b)
            val ack = trade.mutate(a, opAccept, adId, curVer, ACCEPT, bTarget)
            assertEquals(JsonPrimitive(true), ack["ok"])

            // Replay same key -> same ack, no double debit
            assertEquals(ack, trade.mutate(a, opAccept, adId, curVer, ACCEPT, bTarget))
            // Same key with modified target -> command_conflict
            rejected("command_conflict") { trade.mutate(a, opAccept, adId, curVer + 1, ACCEPT, bTarget) }

            assertEquals(InventoryQuantities(3, 0), stock(b, 71))
            assertEquals(InventoryQuantities(3, 3, delayed = 3), stock(a, 71))
            assertEquals(InventoryQuantities(2, 2, reserved = 0), stock(c, 72)) // losing validation released!
            checkAllInvariants()
        }
    }

    @Test fun C09_exactCooldownAtT71hAndT73hWithdrawRejectAccept() {
        data class Case(val action: TradeAction, val hours: Long)
        val cases = listOf(
            Case(WITHDRAW, 71), Case(WITHDRAW, 73),
            Case(REJECT, 71), Case(REJECT, 73),
            Case(ACCEPT, 71)
        )
        for ((action, hours) in cases) scenario {
            seed12cCatalog()
            // 5 old units of 71 for b, plus b buys 2 units of 71 at T (expires T+72h)
            val t0 = start
            time = t0
            giveTech(b, 71, 5, obtainedAt = "2025-12-01T00:00:00Z")
            giveTech(c, 71, 2)
            giveTech(a, 73, 2)
            // Real purchase of 2 units at T via 2 technique auctions by c
            repeat(2) {
                engine.publish(c, key(), Publication(emptyList(), 10, 10, 30, techniques = listOf(71L to 1L)))
                val aucId = num("SELECT max(id) FROM ad")
                engine.bid(b, key(), aucId, 1, 10, false)
            }
            time = t0.plusSeconds(1800) // T+30m settlement
            val purchaseInstant = time
            assertTrue(deadlines.wake(1))
            assertTrue(deadlines.wake(2))
            assertEquals(InventoryQuantities(7, 7, delayed = 2), stock(b, 71, purchaseInstant))
            assertEquals(5, stock(b, 71, purchaseInstant).publishable)

            // Open trade ad sufficiently late (T+68h, duration 10h => active until T+78h; NEVER a 73h-long ad!)
            time = purchaseInstant + Duration.ofHours(68)
            trade.publish(a, key(), emptyList(), 600, techniques = listOf(73L to 1L))
            val adId = num("SELECT max(id) FROM ad")

            // Offer and validate 3 units at T+70h
            time = purchaseInstant + Duration.ofHours(70)
            trade.mutate(b, key(), adId, ver(adId), CREATE, techniques = listOf(71L to 3L))
            trade.mutate(a, key(), adId, ver(adId), VALIDATE, offerTarget(adId, b))
            val at70 = stock(b, 71, time)
            assertEquals(InventoryQuantities(7, 7, reserved = 3, delayed = 2, allocated = 2), at70)
            assertEquals(4, at70.publishable)

            // Execute action at exact T+hours (71h or 73h)
            val actionInstant = purchaseInstant + Duration.ofHours(hours)
            time = actionInstant
            val actor = if (action == WITHDRAW) b else a
            trade.mutate(actor, key(), adId, ver(adId), action, offerTarget(adId, b))

            val bAfter = stock(b, 71, actionInstant)
            when (action) {
                WITHDRAW, REJECT -> {
                    assertEquals(7, bAfter.held)
                    assertEquals(0, bAfter.reserved)
                    assertEquals(if (hours == 71L) 5 else 7, bAfter.publishable)
                    assertEquals(if (hours == 71L) 2 else 0, bAfter.delayed)
                }
                ACCEPT -> {
                    // 4 old units remain publishable immediately; 2 delayed units left with the offer
                    assertEquals(InventoryQuantities(7, 4, reserved = 0, delayed = 0, allocated = 0), bAfter)
                    assertEquals(4, bAfter.publishable)
                    // Beneficiary a has 3 units delayed until actionInstant + 72h (T+143h)
                    val aAfter = stock(a, 71, actionInstant)
                    assertEquals(InventoryQuantities(3, 3, delayed = 3), aAfter)
                    assertEquals(0, aAfter.publishable)
                    assertEquals(0, stock(a, 71, actionInstant + rules.cooldown - Duration.ofSeconds(1)).publishable)
                    assertEquals(3, stock(a, 71, actionInstant + rules.cooldown).publishable)
                }
                else -> error("unexpected")
            }
            checkAllInvariants(actionInstant)
        }
    }

    @Test fun C10_latestExpiryPriorityAndExactBoundary() = scenario {
        seed12cCatalog()
        giveTech(a, 71, 5)
        giveTech(b, 73, 1)
        val t10 = start + Duration.ofHours(10)
        val t20 = start + Duration.ofHours(20)
        sql("""INSERT INTO technique_delay(user_id, card_id, expires_at, remaining) VALUES
            ('$a', 71, '$t10'::timestamptz, 2),
            ('$a', 71, '$t20'::timestamptz, 3)""")
        assertEquals(0, stock(a, 71, start).publishable)

        // Open trade at start + 5h (duration 20h -> active until start + 25h)
        time = start + Duration.ofHours(5)
        trade.publish(b, key(), emptyList(), 1200, techniques = listOf(73L to 1L))
        val adId = num("SELECT max(id) FROM ad")
        trade.mutate(a, key(), adId, ver(adId), CREATE, techniques = listOf(71L to 1L))
        trade.mutate(b, key(), adId, ver(adId), VALIDATE, offerTarget(adId, a))
        // Learn 1 free unit -> BOTH consume from T+20h tranche!
        assertIs<TechniqueLearningResult.Success>(progression.learnTechnique(a, 10, 71))

        // Verify T+10h tranche still remaining=2, T+20h tranche remaining=2 with 1 allocated
        assertEquals(2L, num("SELECT remaining FROM technique_delay WHERE user_id='$a' AND card_id=71 AND expires_at='$t10'::timestamptz"))
        assertEquals(2L, num("SELECT remaining FROM technique_delay WHERE user_id='$a' AND card_id=71 AND expires_at='$t20'::timestamptz"))
        assertEquals(1L, num("SELECT sum(quantity) FROM technique_allocation"))

        // At T+10h exact -> 2 publishable (H=4, R=1, D=2, I=1 => P = 4-1-(2-1) = 2)
        assertEquals(2, stock(a, 71, t10).publishable)
        // At T+20h exact -> 3 publishable (H=4, R=1, D=0, I=0 => P = 3), 1 still reserved
        assertEquals(3, stock(a, 71, t20).publishable)
        assertEquals(1, stock(a, 71, t20).reserved)

        // Release validation at T+20h -> 4 publishable
        time = t20
        trade.mutate(a, key(), adId, ver(adId), WITHDRAW, offerTarget(adId, a))
        assertEquals(4, stock(a, 71, t20).publishable)
        assertEquals(0, stock(a, 71, t20).reserved)
        checkAllInvariants(t20)
    }

    @Test fun C11_tradeEndingsAndDecisionPrivateMatrix() = scenario {
        seed12cCatalog()
        giveTech(a, 71, 20)
        giveTech(b, 72, 10)
        giveTech(c, 73, 10)

        // 1) Active expiry with ZERO offers -> unsold, NO seller delay
        trade.publish(a, key(), emptyList(), 30, techniques = listOf(71L to 1L)); val adEmpty = num("SELECT max(id) FROM ad")
        // 2) Active expiry with PENDING only -> rejected, unsold, WITH seller delay
        trade.publish(a, key(), emptyList(), 30, techniques = listOf(71L to 1L)); val adPend = num("SELECT max(id) FROM ad")
        trade.mutate(b, key(), adPend, ver(adPend), CREATE, techniques = listOf(72L to 1L))
        // 3) Active expiry after WITHDRAW (no offer row remaining) -> unsold, NO seller delay
        trade.publish(a, key(), emptyList(), 30, techniques = listOf(71L to 1L)); val adWithdrawn = num("SELECT max(id) FROM ad")
        trade.mutate(b, key(), adWithdrawn, ver(adWithdrawn), CREATE, techniques = listOf(72L to 1L))
        trade.mutate(b, key(), adWithdrawn, ver(adWithdrawn), WITHDRAW, offerTarget(adWithdrawn, b))
        // 4) Active expiry with 1 VALIDATED -> auto-accepted
        trade.publish(a, key(), emptyList(), 30, techniques = listOf(71L to 1L)); val adOneVal = num("SELECT max(id) FROM ad")
        trade.mutate(b, key(), adOneVal, ver(adOneVal), CREATE, techniques = listOf(72L to 1L))
        trade.mutate(a, key(), adOneVal, ver(adOneVal), VALIDATE, offerTarget(adOneVal, b))
        // 5) Active expiry with 2 VALIDATED -> AWAITING_DECISION; withdraw 1 leaves 1 (NO immediate accept; accepts at decision_at)
        trade.publish(a, key(), emptyList(), 30, techniques = listOf(71L to 1L)); val adDecOne = num("SELECT max(id) FROM ad")
        trade.mutate(b, key(), adDecOne, ver(adDecOne), CREATE, techniques = listOf(72L to 1L))
        trade.mutate(c, key(), adDecOne, ver(adDecOne), CREATE, techniques = listOf(73L to 1L))
        trade.mutate(a, key(), adDecOne, ver(adDecOne), VALIDATE, offerTarget(adDecOne, b))
        trade.mutate(a, key(), adDecOne, ver(adDecOne), VALIDATE, offerTarget(adDecOne, c))
        // 6) Active expiry with 2 VALIDATED -> AWAITING_DECISION; withdraw BOTH closes immediately on last withdrawal!
        trade.publish(a, key(), emptyList(), 30, techniques = listOf(71L to 1L)); val adDecZero = num("SELECT max(id) FROM ad")
        trade.mutate(b, key(), adDecZero, ver(adDecZero), CREATE, techniques = listOf(72L to 1L))
        trade.mutate(c, key(), adDecZero, ver(adDecZero), CREATE, techniques = listOf(73L to 1L))
        trade.mutate(a, key(), adDecZero, ver(adDecZero), VALIDATE, offerTarget(adDecZero, b))
        trade.mutate(a, key(), adDecZero, ver(adDecZero), VALIDATE, offerTarget(adDecZero, c))
        // 7) Active expiry with 2 VALIDATED -> AWAITING_DECISION timeout with 2 remaining -> unsold + seller delay
        trade.publish(a, key(), emptyList(), 30, techniques = listOf(71L to 1L)); val adDecTwo = num("SELECT max(id) FROM ad")
        trade.mutate(b, key(), adDecTwo, ver(adDecTwo), CREATE, techniques = listOf(72L to 1L))
        trade.mutate(c, key(), adDecTwo, ver(adDecTwo), CREATE, techniques = listOf(73L to 1L))
        trade.mutate(a, key(), adDecTwo, ver(adDecTwo), VALIDATE, offerTarget(adDecTwo, b))
        trade.mutate(a, key(), adDecTwo, ver(adDecTwo), VALIDATE, offerTarget(adDecTwo, c))

        time = start.plusSeconds(1800)
        assertTrue(deadlines.wake(adEmpty))
        assertEquals(0, stock(a, 71).delayed) // NO delay!
        assertTrue(deadlines.wake(adWithdrawn))
        assertEquals(0, stock(a, 71).delayed) // NO delay!
        assertTrue(deadlines.wake(adPend))
        assertEquals(1, stock(a, 71).delayed) // 1 unit delayed (PENDING turned REJECTED)
        assertTrue(deadlines.wake(adOneVal))
        assertEquals(InventoryQuantities(1, 1, delayed = 1), stock(b, 71)) // auto-accepted!

        assertTrue(deadlines.wake(adDecOne))
        assertTrue(deadlines.wake(adDecZero))
        assertTrue(deadlines.wake(adDecTwo))
        assertEquals("AWAITING_DECISION", tradeDetail.read(adDecOne, a)["state"]!!.jsonPrimitive.content)
        rejected("missing_ad") { tradeDetail.read(adDecOne, d) } // private!

        // On adDecOne: c withdraws leaving b alone -> stays AWAITING_DECISION until decision_at!
        trade.mutate(c, key(), adDecOne, ver(adDecOne), WITHDRAW, offerTarget(adDecOne, c))
        assertEquals("AWAITING_DECISION", tradeDetail.read(adDecOne, a)["state"]!!.jsonPrimitive.content)

        // On adDecZero: b withdraws, then c withdraws -> closes IMMEDIATELY on last withdrawal with seller delay!
        trade.mutate(b, key(), adDecZero, ver(adDecZero), WITHDRAW, offerTarget(adDecZero, b))
        assertEquals(1L, num("SELECT count(*) FROM ad WHERE id=$adDecZero"))
        trade.mutate(c, key(), adDecZero, ver(adDecZero), WITHDRAW, offerTarget(adDecZero, c))
        assertEquals(0L, num("SELECT count(*) FROM ad WHERE id=$adDecZero"))
        assertEquals(2, stock(a, 71).delayed) // +1 seller delay from adDecZero!

        // At decision_at: adDecOne auto-accepts b; adDecTwo closes unsold with seller delay and releases validations
        time = start.plusSeconds(3600)
        assertTrue(deadlines.wake(adDecOne))
        assertTrue(deadlines.wake(adDecTwo))
        assertEquals(2, stock(b, 71).held) // won adOneVal + adDecOne!
        assertEquals(3, stock(a, 71).delayed) // adPend + adDecZero + adDecTwo
        assertEquals(0, stock(b, 72).reserved)
        assertEquals(0, stock(c, 73).reserved)
        checkAllInvariants()
    }

    @Test fun C12_techniqueAuctionLifecycleSaleHistoryAndRestart() = scenario {
        seed12cCatalog()
        giveTech(a, 71, 10)
        val goldA0 = num("SELECT gold FROM user_data WHERE user_id='$a'")
        val goldB0 = num("SELECT gold FROM user_data WHERE user_id='$b'")

        // 1) No bid -> unsold + seller delay + AUCTION_UNSOLD, 0 auction_sale_technique
        engine.publish(a, key(), Publication(emptyList(), 20, 50, 30, techniques = listOf(71L to 1L))); val aNoBid = num("SELECT max(id) FROM ad")
        // 2) Below reserve + autoReject=true -> unsold + gold freed + seller delay
        engine.publish(a, key(), Publication(emptyList(), 20, 50, 30, autoReject = true, techniques = listOf(71L to 1L))); val aAutoRej = num("SELECT max(id) FROM ad")
        engine.bid(b, key(), aAutoRej, 1, 25, false)
        // 3) Below reserve + autoReject=false -> decision ACCEPT -> sale!
        engine.publish(a, key(), Publication(emptyList(), 20, 50, 30, autoReject = false, techniques = listOf(71L to 1L))); val aDecAcc = num("SELECT max(id) FROM ad")
        engine.bid(b, key(), aDecAcc, 1, 30, false)
        // 4) Below reserve + autoReject=false -> decision REJECT -> unsold!
        engine.publish(a, key(), Publication(emptyList(), 20, 50, 30, autoReject = false, techniques = listOf(71L to 1L))); val aDecRej = num("SELECT max(id) FROM ad")
        engine.bid(c, key(), aDecRej, 1, 35, false)
        // 5) Below reserve + autoReject=false -> decision silence -> unsold!
        engine.publish(a, key(), Publication(emptyList(), 20, 50, 30, autoReject = false, techniques = listOf(71L to 1L))); val aDecSil = num("SELECT max(id) FROM ad")
        engine.bid(d, key(), aDecSil, 1, 40, false)
        // 6) Reserve reached + last-minute extension -> sale!
        engine.publish(a, key(), Publication(emptyList(), 20, 50, 30, autoReject = true, techniques = listOf(71L to 1L))); val aExt = num("SELECT max(id) FROM ad")

        // Bid at T+29m50s triggers last-minute extension!
        time = start.plusSeconds(1790)
        engine.bid(b, key(), aExt, 1, 60, false)
        val extendedEnd = Instant.parse(auctionDetail.read(aExt, b)["endAt"]!!.jsonPrimitive.content)
        assertTrue(extendedEnd > start.plusSeconds(1800))

        // At T+30m: settle 1..5
        time = start.plusSeconds(1800)
        for (id in listOf(aNoBid, aAutoRej, aDecAcc, aDecRej, aDecSil)) assertTrue(deadlines.wake(id))
        assertEquals("AWAITING_DECISION", auctionDetail.read(aDecAcc, a)["state"]!!.jsonPrimitive.content)
        assertEquals("AWAITING_DECISION", auctionDetail.read(aDecRej, a)["state"]!!.jsonPrimitive.content)
        assertEquals("AWAITING_DECISION", auctionDetail.read(aDecSil, a)["state"]!!.jsonPrimitive.content)

        // Decision ACCEPT and REJECT
        engine.decide(a, key(), aDecAcc, ver(aDecAcc), AuctionAction.ACCEPT)
        engine.decide(a, key(), aDecRej, ver(aDecRej), AuctionAction.REJECT)

        // Advance past extendedEnd and decision_at -> simulate restart with fresh MarketDeadlines instance
        time = start.plusSeconds(4000)
        val restartedDeadlines = MarketDeadlines(rules, notices, clock)
        AuctionService(rules, users, restartedDeadlines, notices, commands, clock)
        runBlocking {
            restartedDeadlines.sweep()
            restartedDeadlines.sweep() // idempotent: zero double settlement!
        }

        // Exactly 2 anonymous technique sales (30 + 60 = 90 golds), zero player sales
        assertEquals(0L, num("SELECT count(*) FROM auction_sale"))
        assertEquals(2L, num("SELECT count(*) FROM auction_sale_technique"))
        verify("(SELECT array_agg(price ORDER BY price)=ARRAY[30::bigint,60::bigint] AND bool_and(quantity=1 AND technique_card_id=71) FROM auction_sale_technique)")
        assertEquals(goldA0 + 90, num("SELECT gold FROM user_data WHERE user_id='$a'"))
        assertEquals(goldB0 - 90, num("SELECT gold FROM user_data WHERE user_id='$b'"))
        assertEquals(0L, num("SELECT locked_gold FROM user_data WHERE user_id='$b'"))
        assertEquals(0L, num("SELECT locked_gold FROM user_data WHERE user_id='$c'"))
        assertEquals(0L, num("SELECT locked_gold FROM user_data WHERE user_id='$d'"))
        assertEquals(InventoryQuantities(2, 2, delayed = 2), stock(b, 71))
        assertEquals(InventoryQuantities(10, 8, delayed = 4), stock(a, 71)) // 4 unsold delayed!
        checkAllInvariants()
    }

    @Test fun C13_reverseMixedLotsConcurrentBoosterLastCreditFailureAndCapacityOverflow() = scenario {
        seed12cCatalog()
        giveTech(a, 71, 5)
        giveTech(b, 72, 5)
        sql("UPDATE technique_card SET rarity_id=5 WHERE id=1; UPDATE booster SET technique_number=1, player_number=0 WHERE id=1")
        val shop = BoosterService(BoosterRepository(), PlayerCardRepository(), techCardRepo, userCardRepo, invTechSvc, users,
            object : kotlin.random.Random() { override fun nextBits(bitCount: Int) = 0 })

        // 1) Two mixed lots in reverse order + concurrent booster credit -> zero deadlock, all succeed
        trade.publish(a, key(), listOf(10), 60, techniques = listOf(71L to 2L)); val adAB = num("SELECT max(id) FROM ad")
        trade.mutate(b, key(), adAB, ver(adAB), CREATE, lot = listOf(30), techniques = listOf(72L to 2L))
        trade.publish(b, key(), listOf(31), 60, techniques = listOf(72L to 2L)); val adBA = num("SELECT max(id) FROM ad")
        trade.mutate(a, key(), adBA, ver(adBA), CREATE, lot = listOf(11), techniques = listOf(71L to 2L))

        val vAB = ver(adAB); val tAB = offerTarget(adAB, b)
        val vBA = ver(adBA); val tBA = offerTarget(adBA, a)
        val boosterOp = UUID.randomUUID()
        val boosterResult = CompletableFuture<BoosterOpeningResult>()
        race(
            { trade.mutate(a, key(), adAB, vAB, ACCEPT, tAB) },
            { trade.mutate(b, key(), adBA, vBA, ACCEPT, tBA) },
            { boosterResult.complete(shop.openBooster(a, 1, boosterOp)); Unit }
        )
        assertTrue(boosterResult.get().success)
        assertEquals(InventoryQuantities(5, 1), stock(a, 71))
        assertEquals(InventoryQuantities(4, 4, delayed = 4), stock(a, 72))
        assertEquals(InventoryQuantities(5, 1), stock(b, 72))
        assertEquals(InventoryQuantities(4, 4, delayed = 4), stock(b, 71))
        assertEquals(b.toString(), value("SELECT user_id::text FROM user_card WHERE id=10"))
        assertEquals(b.toString(), value("SELECT user_id::text FROM user_card WHERE id=11"))
        assertEquals(a.toString(), value("SELECT user_id::text FROM user_card WHERE id=30"))
        assertEquals(a.toString(), value("SELECT user_id::text FROM user_card WHERE id=31"))
        // Independent booster credit preserved
        verify("(SELECT count(*)=1 FROM booster_receipt WHERE user_id='$a')")

        // 2) Inject failure on LAST credit (technique_delay insert for seller a) -> full atomic rollback!
        giveTech(a, 73, 2)
        giveTech(c, 71, 2)
        trade.publish(a, key(), listOf(12), 60, techniques = listOf(73L to 1L)); val adFail = num("SELECT max(id) FROM ad")
        trade.mutate(c, key(), adFail, ver(adFail), CREATE, lot = listOf(50), techniques = listOf(71L to 1L))
        trade.mutate(a, key(), adFail, ver(adFail), VALIDATE, offerTarget(adFail, c))
        val cDelayBefore = num("SELECT count(*) FROM technique_allocation")
        val noticesBefore = num("SELECT count(*) FROM market_notification")

        sql("""CREATE FUNCTION fail_last_credit() RETURNS trigger LANGUAGE plpgsql AS $$
            BEGIN IF NEW.user_id='$a'::uuid AND NEW.card_id=71 THEN RAISE EXCEPTION 'injected_last_credit'; END IF; RETURN NEW; END $$;
            CREATE TRIGGER fail_last_credit BEFORE INSERT ON technique_delay FOR EACH ROW EXECUTE FUNCTION fail_last_credit()""")
        assertFailsWith<SQLException> { trade.mutate(a, key(), adFail, ver(adFail), ACCEPT, offerTarget(adFail, c)) }
        // Zero partial mutation: player owners, stock, allocations, ad, notices all intact!
        assertEquals(a.toString(), value("SELECT user_id::text FROM user_card WHERE id=12"))
        assertEquals(c.toString(), value("SELECT user_id::text FROM user_card WHERE id=50"))
        assertEquals(InventoryQuantities(2, 2, reserved = 1), stock(a, 73))
        assertEquals(InventoryQuantities(2, 2, reserved = 1), stock(c, 71))
        assertEquals(cDelayBefore, num("SELECT count(*) FROM technique_allocation"))
        assertEquals(noticesBefore, num("SELECT count(*) FROM market_notification"))
        assertEquals(1L, num("SELECT count(*) FROM ad WHERE id=$adFail"))
        sql("DROP TRIGGER fail_last_credit ON technique_delay; DROP FUNCTION fail_last_credit()")

        // 3) Transient 40001 retry -> bounded single commit
        val attempts = AtomicInteger(0)
        val okKey = key()
        val retryVer = ver(adFail); val retryTarget = offerTarget(adFail, c)
        MarketTx.queryObserver.set { sqlStr, _ ->
            if (sqlStr.contains("DELETE FROM ad") && attempts.incrementAndGet() == 1) {
                throw SQLException("serialization_failure", "40001")
            }
        }
        try {
            trade.mutate(a, okKey, adFail, retryVer, ACCEPT, retryTarget)
        } finally {
            MarketTx.queryObserver.remove()
        }
        assertEquals(2, attempts.get())
        assertEquals(0L, num("SELECT count(*) FROM ad WHERE id=$adFail"))
        assertEquals(noticesBefore + 2, num("SELECT count(*) FROM market_notification"))

        // 4) Late capacity overflow (O = Int.MAX_VALUE) -> atomic rollback, block persisted, other ads keep settling, idempotent recovery!
        giveTech(a, 73, 5)
        // Engagement-time check: if d already has O=Int.MAX_VALUE on 73, bidding is rejected immediately!
        giveTech(d, 73, 1, obtained = Int.MAX_VALUE)
        engine.publish(a, key(), Publication(emptyList(), 10, 10, 30, techniques = listOf(73L to 1L))); val adBlocked = num("SELECT max(id) FROM ad")
        rejected("capacity_exceeded") { engine.bid(d, key(), adBlocked, 1, 10, false) }

        // Now d has O = Int.MAX_VALUE - 1 -> bidding succeeds at engagement time!
        giveTech(d, 73, 1, obtained = Int.MAX_VALUE - 1)
        engine.bid(d, key(), adBlocked, 1, 20, false)
        // Second ad (normal technique auction by a, bid by c) due at same time!
        engine.publish(a, key(), Publication(emptyList(), 10, 10, 30, techniques = listOf(73L to 1L))); val adOther = num("SELECT max(id) FROM ad")
        engine.bid(c, key(), adOther, 1, 25, false)

        // Simulate late capacity overflow on d BEFORE settlement!
        sql("UPDATE inventory_technique SET quantity_obtained=${Int.MAX_VALUE} WHERE user_id='$d' AND card_id=73")
        val dGoldBefore = num("SELECT gold FROM user_data WHERE user_id='$d'")
        val dLockedBefore = num("SELECT locked_gold FROM user_data WHERE user_id='$d'")

        time = time.plusSeconds(1800)
        runBlocking {
            deadlines.sweep()
            deadlines.sweep() // Second sweep must NOT loop on adBlocked!
        }

        // adBlocked rolled back & preserved with block recorded; adOther settled normally!
        assertEquals(1L, num("SELECT count(*) FROM ad WHERE id=$adBlocked"))
        assertEquals(0L, num("SELECT count(*) FROM ad WHERE id=$adOther"))
        assertEquals(1L, num("SELECT count(*) FROM auction_sale_technique"))
        assertEquals(dGoldBefore, num("SELECT gold FROM user_data WHERE user_id='$d'"))
        assertEquals(dLockedBefore, num("SELECT locked_gold FROM user_data WHERE user_id='$d'"))
        val blocks = deadlines.blockedAds()
        assertEquals(1, blocks.size)
        assertEquals(adBlocked, blocks.single().adId)
        assertEquals(d, blocks.single().recipientUserId)
        assertEquals(73L, blocks.single().techniqueCardId)
        assertEquals(1, blocks.single().attemptCount) // Did NOT spin on second sweep!

        // Fixture corrects capacity on d -> idempotent recovery settles adBlocked once!
        sql("UPDATE inventory_technique SET quantity_obtained=${Int.MAX_VALUE - 5} WHERE user_id='$d' AND card_id=73")
        assertTrue(deadlines.recoverBlocked(adBlocked))
        assertFalse(deadlines.recoverBlocked(adBlocked)) // Idempotent!
        assertEquals(0L, num("SELECT count(*) FROM ad WHERE id=$adBlocked"))
        assertTrue(deadlines.blockedAds().isEmpty())
        assertEquals(2L, num("SELECT count(*) FROM auction_sale_technique"))
        assertEquals(dGoldBefore - 20, num("SELECT gold FROM user_data WHERE user_id='$d'"))
        assertEquals(0L, num("SELECT locked_gold FROM user_data WHERE user_id='$d'"))
        checkAllInvariants()
    }

    @Test fun C14_httpRoutesFiltersPaginationAndDualAccountSseRecovery() = scenario {
        seed12cCatalog()
        giveTech(a, 71, 6) // elem 1, rarity 5, exp 1
        giveTech(a, 73, 4) // elem 2, rarity 4, exp 1
        giveTech(b, 72, 6) // elem 1, rarity 4, exp 2

        val broker = MarketRealtimeBroker(nodeId = "12c-node", clock = clock)
        val relay = PostgresMarketRelay(metaData.url, "postgres", "", broker, pollMs = 50, livenessMs = 5_000L)
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO)
        relay.start(scope)
        val waitUntil = System.currentTimeMillis() + 5000
        while (!relay.connectedOnce.get() && System.currentTimeMillis() < waitUntil) Thread.sleep(20)
        assertTrue(relay.connectedOnce.get())

        withHttpServer(broker, relay) { port, alg, client ->
            fun op(u: UUID) = http(port, alg, client, u, "operations", "{}").second.jsonObject["operationId"]!!.jsonPrimitive.content

            // Connect two real SSE streams (Alpha and Beta)
            fun openSse(actor: UUID): Pair<CopyOnWriteArrayList<String>, AutoCloseable> {
                val frames = CopyOnWriteArrayList<String>()
                val connected = CountDownLatch(1)
                val tok = JWT.create().withSubject(actor.toString())
                    .withExpiresAt(Date.from(Instant.now().plusSeconds(3600))).sign(alg)
                val resp = client.send(
                    HttpRequest.newBuilder(URI("http://127.0.0.1:$port/api/inazuma/market/events"))
                        .header("Authorization", "Bearer $tok").header("Accept", "text/event-stream").GET().build(),
                    HttpResponse.BodyHandlers.ofInputStream()
                )
                assertEquals(200, resp.statusCode())
                val stream = resp.body()
                val t = Thread {
                    try {
                        BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { br ->
                            val buf = StringBuilder()
                            while (true) {
                                val line = br.readLine() ?: break
                                if (line.isEmpty()) {
                                    val f = buf.toString()
                                    if (f.isNotBlank()) {
                                        frames += f
                                        if (f.contains("event: connected")) connected.countDown()
                                    }
                                    buf.setLength(0)
                                } else buf.append(line).append('\n')
                            }
                        }
                    } catch (_: Exception) {}
                }.apply { isDaemon = true; start() }
                assertTrue(connected.await(5, TimeUnit.SECONDS))
                return frames to AutoCloseable { runCatching { stream.close() }; t.interrupt(); t.join(2000) }
            }

            val (framesA, closeA) = openSse(a)
            val (framesB, closeB) = openSse(b)
            try {
                // 1) Publish 3 ads via real HTTP: (1) technique auction, (2) pure tech trade, (3) mixed trade
                http(port, alg, client, a, "auctions",
                    """{"operationId":"${op(a)}","techniques":[{"techniqueCardId":"71","quantity":"1"}],"startingPrice":"20","reservePrice":"20","durationMinutes":30}""")
                val adTechAuc = num("SELECT max(id) FROM ad")

                http(port, alg, client, a, "trades",
                    """{"operationId":"${op(a)}","techniques":[{"techniqueCardId":"71","quantity":"2"}],"techniqueWishes":[{"techniqueCardId":"72","quantity":"3"}],"durationMinutes":60}""")
                val adPureTech = num("SELECT max(id) FROM ad")

                http(port, alg, client, a, "trades",
                    """{"operationId":"${op(a)}","cards":["10"],"techniques":[{"techniqueCardId":"73","quantity":"3"}],"wishes":[{"modelId":"101","quantity":"1"}],"techniqueWishes":[{"techniqueCardId":"72","quantity":"2"}],"durationMinutes":60}""")
                val adMixed = num("SELECT max(id) FROM ad")

                // Catalog check: NO personal stock counters, includes techniqueModels
                val catalog = http(port, alg, client, b, "catalog").second.jsonObject
                val techModels = catalog["techniqueModels"]!!.jsonArray
                assertTrue(techModels.any { it.jsonObject["id"]!!.jsonPrimitive.content == "71" })
                assertTrue(techModels.none { "quantityHeld" in it.jsonObject || "quantityReserved" in it.jsonObject })

                // Public TechniqueCardRoutes: no personal counters without userId; 403 on other account; private counters on own account
                val pubTechs = http(port, alg, client, b, "cards?onlyAvailable=true", prefix = "/api/inazuma/techniques/").second.jsonArray
                assertTrue(pubTechs.all { "quantityReserved" !in it.jsonObject || it.jsonObject["quantityReserved"] == JsonNull })
                http(port, alg, client, b, "cards?onlyAvailable=true&userId=$a", expected = 403, prefix = "/api/inazuma/techniques/")

                // Public filters: mixed lot found in BOTH family=PLAYER and family=TECHNIQUE without duplicate!
                val allAds = http(port, alg, client, b, "ads?tab=MARKET&sort=LOT_DESC").second.jsonObject["items"]!!.jsonArray
                assertEquals(listOf(adMixed.toString(), adPureTech.toString(), adTechAuc.toString()),
                    allAds.map { it.jsonObject["id"]!!.jsonPrimitive.content })
                assertEquals(4, allAds[0].jsonObject["cardCount"]!!.jsonPrimitive.int) // 1 player + 3 tech = 4 units!
                assertEquals(2, allAds[1].jsonObject["cardCount"]!!.jsonPrimitive.int)
                assertEquals(1, allAds[2].jsonObject["cardCount"]!!.jsonPrimitive.int)

                val playerAds = http(port, alg, client, b, "ads?tab=MARKET&family=PLAYER").second.jsonObject["items"]!!.jsonArray
                assertEquals(listOf(adMixed.toString()), playerAds.map { it.jsonObject["id"]!!.jsonPrimitive.content })

                val techAds = http(port, alg, client, b, "ads?tab=MARKET&family=TECHNIQUE").second.jsonObject["items"]!!.jsonArray
                assertEquals(setOf(adMixed.toString(), adPureTech.toString(), adTechAuc.toString()),
                    techAds.map { it.jsonObject["id"]!!.jsonPrimitive.content }.toSet())
                assertEquals(3, techAds.size) // zero duplicates!

                // Combined same-card criteria: element 2 (tech 73) + rarity 4 (tech 73) -> matches adMixed;
                // element 2 (tech 73) + rarity 5 (player 10 = 5000000001 has elem 1, tech 73 has rarity 4) -> empty!
                val matchSame = http(port, alg, client, b, "ads?tab=MARKET&elementIds=2&rarityIds=4").second.jsonObject["items"]!!.jsonArray
                assertEquals(listOf(adMixed.toString()), matchSame.map { it.jsonObject["id"]!!.jsonPrimitive.content })
                val mismatchCross = http(port, alg, client, b, "ads?tab=MARKET&elementIds=2&rarityIds=5").second.jsonObject["items"]!!.jsonArray
                assertTrue(mismatchCross.isEmpty())

                // Favorite works on technique-only ad
                http(port, alg, client, b, "ads/$adPureTech/favorite", """{"operationId":"${op(b)}","favorite":true}""")
                val favs = http(port, alg, client, b, "ads?tab=FAVORITES").second.jsonObject["items"]!!.jsonArray
                assertEquals(listOf(adPureTech.toString()), favs.map { it.jsonObject["id"]!!.jsonPrimitive.content })

                // Complete technique auction via real HTTP
                http(port, alg, client, b, "auctions/$adTechAuc/bids",
                    """{"operationId":"${op(b)}","version":"1","amount":"25","anonymous":false}""")
                val aucDet = http(port, alg, client, b, "auctions/$adTechAuc").second.jsonObject
                assertEquals("71", aucDet["technique"]!!.jsonObject["techniqueCardId"]!!.jsonPrimitive.content)

                // Complete pure technique trade via real HTTP
                http(port, alg, client, b, "trades/$adPureTech/offers",
                    """{"operationId":"${op(b)}","version":"1","techniques":[{"techniqueCardId":"72","quantity":"2"}]}""")
                val pureOfferId = num("SELECT max(id) FROM trade_offer")
                http(port, alg, client, a, "trades/$adPureTech/offers/$pureOfferId/validate",
                    """{"operationId":"${op(a)}","version":"2","offerVersion":"1"}""")

                // Verify Beta received private inventory.changed + offer_validated BEFORE disconnecting!
                val bWait = System.currentTimeMillis() + 3000
                while (framesB.none { it.contains("offer_validated") } && System.currentTimeMillis() < bWait) Thread.sleep(20)
                val combinedB = framesB.joinToString("\n")
                assertTrue(combinedB.contains("offer_validated"), combinedB)
                assertTrue(combinedB.contains("inventory.changed"), combinedB)
                assertFalse(combinedB.contains("quantityHeld"), "SSE frames must never leak stock counters")

                // Disconnect Beta SSE + drop PG relay while accepting & settling!
                closeB.close()
                relay.forceDropConnection()

                // Complete pure tech trade + mixed trade + settle tech auction while Beta SSE is disconnected
                http(port, alg, client, a, "trades/$adPureTech/offers/$pureOfferId/accept",
                    """{"operationId":"${op(a)}","version":"3","offerVersion":"1"}""")

                http(port, alg, client, b, "trades/$adMixed/offers",
                    """{"operationId":"${op(b)}","version":"1","cards":["30"],"techniques":[{"techniqueCardId":"72","quantity":"1"}]}""")
                val mixedOfferId = num("SELECT max(id) FROM trade_offer")
                http(port, alg, client, a, "trades/$adMixed/offers/$mixedOfferId/accept",
                    """{"operationId":"${op(a)}","version":"2","offerVersion":"1"}""")

                time = start.plusSeconds(1800)
                assertTrue(deadlines.wake(adTechAuc))

                // Wait for relay reconnect & check Alpha received resync and private inventory.changed (no stock numbers leaked!)
                val reconUntil = System.currentTimeMillis() + 5000
                while ((relay.reconnectCount.get() < 1 || framesA.none { it.contains("resync") }) && System.currentTimeMillis() < reconUntil) Thread.sleep(30)
                assertTrue(relay.reconnectCount.get() >= 1)
                val combinedA = framesA.joinToString("\n")
                assertTrue(combinedA.contains("inventory.changed"), combinedA)
                assertTrue(combinedA.contains("resync"), combinedA)
                assertFalse(combinedA.contains("quantityHeld"), "Public/SSE frames must never leak stock counters")

                // Beta reconnects SSE and re-reads authoritative inventory, closed ads (404), and offline notices!
                val (_, closeB2) = openSse(b)
                try {
                    http(port, alg, client, b, "auctions/$adTechAuc", expected = 404)
                    http(port, alg, client, b, "trades/$adPureTech", expected = 404)
                    http(port, alg, client, b, "trades/$adMixed", expected = 404)

                    val invB = http(port, alg, client, b, "inventory").second.jsonObject
                    val techInvB = invB["techniques"]!!.jsonArray.associateBy { it.jsonObject["techniqueCardId"]!!.jsonPrimitive.content }
                    assertEquals(3, techInvB["71"]!!.jsonObject["quantityHeld"]!!.jsonPrimitive.int) // 1 auction + 2 pure trade
                    assertEquals(0, techInvB["71"]!!.jsonObject["quantityPublishable"]!!.jsonPrimitive.int) // all under 72h delay
                    assertNotNull(techInvB["71"]!!.jsonObject["nextAvailableAt"]?.jsonPrimitive?.contentOrNull)
                    assertEquals(3, techInvB["73"]!!.jsonObject["quantityHeld"]!!.jsonPrimitive.int) // from mixed trade
                    assertEquals(3, techInvB["72"]!!.jsonObject["quantityHeld"]!!.jsonPrimitive.int) // 6 - 2 - 1

                    // Offline v2 notices readable, deduplicated, and acknowledgeable
                    val noticesB = http(port, alg, client, b, "notices").second.jsonObject["notices"]!!.jsonArray
                    assertEquals(3, noticesB.size) // AUCTION_WON + 2x TRADE_COMPLETED
                    assertTrue(noticesB.all { it.jsonObject["payload"]!!.jsonObject["payloadVersion"]!!.jsonPrimitive.int == 2 })
                    val idsToAck = noticesB.map { it.jsonObject["id"]!!.jsonPrimitive.content }
                    http(port, alg, client, b, "notices/ack", """{"ids":[${idsToAck.joinToString { "\"$it\"" }}]}""")
                    assertTrue(http(port, alg, client, b, "notices").second.jsonObject["notices"]!!.jsonArray.isEmpty())
                } finally {
                    closeB2.close()
                }
            } finally {
                closeA.close()
                runCatching { closeB.close() }
                runBlocking { relay.stop() }
            }
        }
        checkAllInvariants()
    }
}
