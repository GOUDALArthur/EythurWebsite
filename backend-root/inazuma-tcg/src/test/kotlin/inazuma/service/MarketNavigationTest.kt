package com.example.inazuma.service

import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import com.example.inazuma.controller.auctionRoutes
import com.example.inazuma.controller.inazumaUserRoutes
import com.example.inazuma.controller.marketQueryRoutes
import com.example.inazuma.controller.tradeRoutes
import com.example.inazuma.controller.userCardRoutes
import com.example.inazuma.repository.*
import com.example.inazuma.service.TradeAction.*
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.request.receiveText
import io.ktor.server.response.respond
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
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.sql.Connection
import java.time.Duration
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.test.*

internal class MarketNavigationTest : MarketScenario() {
    private val trade = TradeService(rules, deadlines, notices, commands, clock)
    private val tradeDetail = TradeDetail(rules, deadlines, { ids ->
        mapOf(a to "Alpha", b to "Beta", c to "Gamma", d to "Delta").filterKeys { it in ids }
    }, clock)
    private val auctionDetail = AuctionDetail(rules, deadlines, { ids ->
        mapOf(a to "Alpha", b to "Beta", c to "Gamma", d to "Delta").filterKeys { it in ids }
    }, clock)
    private val snapshotStore = MarketSnapshotStore(ttl = Duration.ofMinutes(5), maxSnapshots = 16, maxIdsPerSnapshot = 5000)
    private val query = MarketQueryService(rules, deadlines, commands, snapshotStore, clock)
    private val profileRules = InazumaProfileRules(io.ktor.server.config.HoconApplicationConfig(
        com.typesafe.config.ConfigFactory.parseResources("profile.conf").getConfig("inazuma.profile")
    ))
    private val userService = UserService(UserRepository(), profileRules)
    private val fifth = UUID(0, 5)
    private val noProfile = UUID(0, 9)

    private fun navTest(block: Connection.() -> Unit) = scenario {
        snapshotStore.clear()
        sql("""
            INSERT INTO user_data(user_id, gold, badge) VALUES ('$fifth', 5000, 0);
            INSERT INTO expansion(id, name) VALUES (2, 'Chrono'), (3, 'Galaxy');
            INSERT INTO "position"(id, label, pitch_zone_id) VALUES (2, 'MIL', 1), (3, 'DEF', 1), (4, 'GAR', 1);
            INSERT INTO player(id, name, element_id) VALUES (2, 'Mark Evans', 2), (3, 'Axel Blaze', 1), (4, 'Mark Evans', 3);
            INSERT INTO player_variant(id, nickname, player_id, position_id, second_position_id)
                VALUES (2, 'Capitaine', 2, 4, 3), (3, 'Attaquant de Feu', 3, 1, 2), (4, 'Libero', 4, 3, 2);
            INSERT INTO team(id, name, logo, is_real) VALUES (2, 'Raimon', NULL, true), (3, 'Inazuma Japon', NULL, true);
            INSERT INTO player_card(id, title, image_url, is_available, can_be_full_art, rarity_id, expansion_id, player_id) VALUES
                (101, 'Gardien Legendaire', 'img101', true, true, 5, 1, 2),
                (102, 'Tornade de Feu', 'img102', true, true, 4, 2, 3),
                (103, 'Homonyme Libero', 'img103', false, false, 3, 3, 4),
                (104, 'Modele Sans Rarete', 'img104', true, false, NULL, 2, 2),
                (105, 'Modele Absent', 'img105', true, false, 2, 1, 3);
            INSERT INTO card_team(id_card, id_team, team_order) VALUES
                (101, 2, 1), (101, 3, 2),
                (102, 2, 1),
                (103, 3, 1),
                (104, 2, 1);
            INSERT INTO user_card(id, user_id, player_card_id, is_locked, is_favorite, is_foil, is_prismatic, is_full_art, is_upgraded, is_maxed)
            SELECT i, CASE WHEN i < 40 THEN '$c' WHEN i < 50 THEN '$d' WHEN i < 60 THEN '$fifth'
                           WHEN i < 140 THEN '$a' ELSE '$b' END::uuid,
                   CASE WHEN i % 4 = 0 THEN 101 WHEN i % 4 = 1 THEN 102 WHEN i % 4 = 2 THEN 103 ELSE 5000000001 END,
                   false, false, false, false, false, false, false
            FROM generate_series(30, 170) i;
        """)
        block()
    }

    private fun withServer(block: (Int, Algorithm, HttpClient) -> Unit) {
        val algorithm = Algorithm.HMAC256(UUID.randomUUID().toString())
        val server = embeddedServer(Netty, host = "127.0.0.1", port = 0) {
            install(ContentNegotiation) { json() }
            install(Authentication) {
                jwt("auth-jwt") {
                    verifier(JWT.require(algorithm).build())
                    validate { JWTPrincipal(it.payload) }
                }
            }
            routing {
                authenticate("auth-jwt") {
                    auctionRoutes(engine, auctionDetail)
                    tradeRoutes(trade, tradeDetail)
                    marketQueryRoutes(query)
                    inazumaUserRoutes(userService)
                }
            }
        }.start(wait = false)
        try {
            val port = runBlocking { server.resolvedConnectors().single().port }
            block(port, algorithm, HttpClient.newHttpClient())
        } finally {
            server.stop(0, 2000)
        }
    }

    private fun http(
        port: Int,
        algorithm: Algorithm,
        client: HttpClient,
        actor: UUID?,
        path: String,
        body: String? = null,
        expectedStatus: Int = 200
    ): Pair<String, JsonObject> {
        val req = HttpRequest.newBuilder(URI("http://127.0.0.1:$port/api/inazuma/market/$path"))
        actor?.let {
            req.header("Authorization", "Bearer " + JWT.create().withSubject(it.toString()).sign(algorithm))
        }
        if (body != null) {
            req.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body))
        }
        val response = client.send(req.build(), HttpResponse.BodyHandlers.ofString())
        val raw = response.body()
        assertEquals(expectedStatus, response.statusCode(), "path=$path body=$raw")
        if (expectedStatus != 401) {
            assertTrue(response.headers().firstValue("Cache-Control").get().contains("no-store"))
        }
        val json = if (raw.isBlank()) buildJsonObject {} else Json.parseToJsonElement(raw).jsonObject
        return raw to json
    }

    // N01: Balance beyond JS MAX_SAFE_INTEGER, missing profile, unauthenticated 401, strict cache headers
    @Test fun n01BalanceAndAuth() = navTest {
        val hugeTotal = 9007199254740999L
        val hugeLocked = 9007199254740993L
        sql("UPDATE user_data SET gold=$hugeTotal, locked_gold=$hugeLocked WHERE user_id='$a'")
        try {
            withServer { port, alg, client ->
                http(port, alg, client, null, "balance", expectedStatus = 401)
                http(port, alg, client, null, "ads?tab=MARKET", expectedStatus = 401)
                val (raw, bal) = http(port, alg, client, a, "balance")
                assertEquals(JsonPrimitive(hugeTotal.toString()), bal["gold"], raw)
                assertEquals(JsonPrimitive(hugeLocked.toString()), bal["lockedGold"], raw)
                assertEquals(JsonPrimitive("6"), bal["availableGold"], raw)
                assertEquals(JsonPrimitive("missing_profile"),
                    http(port, alg, client, noProfile, "balance", expectedStatus = 409).second["code"])
            }
        } finally {
            sql("UPDATE user_data SET locked_gold=0 WHERE user_id='$a'")
        }
    }

    // N02: 4-tab visibility matrix across SCHEDULED, ACTIVE, AWAITING_DECISION, deleted & deduplication
    @Test fun n02FourTabsMatrix() = navTest {
        // 1) Scheduled auction by a (id=1)
        engine.publish(a, key(), request(10, reserve = 90, auto = false).copy(beginAt = start.plusSeconds(600)))
        // 2) Active auction by a (id=2, autoReject=false): b bids 30, c bids 40, b bids 50, c bids 60 (b outbid, c leader)
        engine.publish(a, key(), request(11, reserve = 90, auto = false))
        bid(b, 2, 1, 30)
        bid(c, 2, 2, 40)
        bid(b, 2, 3, 50)
        bid(c, 2, 4, 60)
        // 3) Active trade by a (id=3): b validated, c validated, d rejected twice, fifth withdrawn
        trade.publish(a, key(), listOf(12), 30)
        trade.mutate(b, key(), 3, 1, CREATE, lot = listOf(140))
        trade.mutate(c, key(), 3, 2, CREATE, lot = listOf(30))
        trade.mutate(d, key(), 3, 3, CREATE, lot = listOf(40))
        trade.mutate(fifth, key(), 3, 4, CREATE, lot = listOf(50))
        // Validate b & c, reject d twice, withdraw fifth
        fun offerTarget(adId: Long, u: UUID) = createStatement().use { st ->
            st.executeQuery("SELECT id, version FROM trade_offer WHERE ad_id=$adId AND user_id='$u' AND state_id IN (1,2)")
                .use { assertTrue(it.next()); Target(it.getLong(1), it.getLong(2)) }
        }
        fun adVer(adId: Long) = createStatement().use { st ->
            st.executeQuery("SELECT version FROM ad WHERE id=$adId").use { assertTrue(it.next()); it.getLong(1) }
        }
        trade.mutate(a, key(), 3, adVer(3), VALIDATE, offerTarget(3, b))
        trade.mutate(a, key(), 3, adVer(3), VALIDATE, offerTarget(3, c))
        trade.mutate(a, key(), 3, adVer(3), REJECT, offerTarget(3, d))
        trade.mutate(d, key(), 3, adVer(3), CREATE, lot = listOf(41))
        trade.mutate(a, key(), 3, adVer(3), REJECT, offerTarget(3, d))
        trade.mutate(fifth, key(), 3, adVer(3), WITHDRAW, offerTarget(3, fifth))

        fun idsOf(actor: UUID, tab: MarketTab): List<String> =
            query.list(actor, tab)["items"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content }

        // While SCHEDULED/ACTIVE:
        assertEquals(listOf("2", "3", "1"), idsOf(a, MarketTab.MARKET))
        assertEquals(listOf("2", "3", "1"), idsOf(d, MarketTab.MARKET))
        assertEquals(listOf("2", "3", "1"), idsOf(a, MarketTab.MY_ADS))
        assertEquals(emptyList(), idsOf(b, MarketTab.MY_ADS))
        // b has 2 bids on ad 2 + 1 validated offer on ad 3 -> each appears ONCE
        assertEquals(listOf("2", "3"), idsOf(b, MarketTab.MY_OFFERS))
        // c leads ad 2 + validated on ad 3 -> each appears ONCE
        assertEquals(listOf("2", "3"), idsOf(c, MarketTab.MY_OFFERS))
        // d has 2 rejected offers on ad 3 -> appears ONCE while ACTIVE
        assertEquals(listOf("3"), idsOf(d, MarketTab.MY_OFFERS))
        // fifth withdrew -> physical removal means NO LONGER participating!
        assertEquals(emptyList(), idsOf(fifth, MarketTab.MY_OFFERS))

        // Open scheduled ad 1 at +600s without worker pass: effective state becomes ACTIVE
        time = start.plusSeconds(600)
        val openedState = query.list(d, MarketTab.MARKET)["items"]!!.jsonArray
            .first { it.jsonObject["id"]!!.jsonPrimitive.content == "1" }.jsonObject["state"]!!.jsonPrimitive.content
        assertEquals("ACTIVE", openedState)

        // Advance to end_at (+1800s) WITHOUT running worker yet (delayed worker test!):
        // Ad 2 (auction under reserve, autoReject=false) -> effective AWAITING_DECISION (a & c only)
        // Ad 3 (trade with 2 validated offers) -> effective AWAITING_DECISION (a, b & c only)
        // Ad 1 (scheduled +600..+2400) -> still ACTIVE
        time = start.plusSeconds(1800)
        // Public MARKET excludes ads 2 and 3 even for participants a, b, c!
        assertEquals(listOf("1"), idsOf(a, MarketTab.MARKET))
        assertEquals(listOf("1"), idsOf(b, MarketTab.MARKET))
        assertEquals(listOf("1"), idsOf(c, MarketTab.MARKET))
        assertEquals(listOf("1"), idsOf(d, MarketTab.MARKET))
        // MY_ADS for seller a shows 2, 3 (in AWAITING_DECISION) + 1 (ACTIVE)
        val sellerItems = query.list(a, MarketTab.MY_ADS)["items"]!!.jsonArray
        assertEquals(setOf("1", "2", "3"), sellerItems.map { it.jsonObject["id"]!!.jsonPrimitive.content }.toSet())
        assertEquals("AWAITING_DECISION", sellerItems.first { it.jsonObject["id"]!!.jsonPrimitive.content == "2" }.jsonObject["state"]!!.jsonPrimitive.content)
        assertEquals("AWAITING_DECISION", sellerItems.first { it.jsonObject["id"]!!.jsonPrimitive.content == "3" }.jsonObject["state"]!!.jsonPrimitive.content)
        // MY_OFFERS:
        // b was outbid on 2 (loses access!), validated on 3 (keeps access!)
        assertEquals(listOf("3"), idsOf(b, MarketTab.MY_OFFERS))
        // c leads 2 AND validated on 3 -> sees both!
        assertEquals(listOf("2", "3"), idsOf(c, MarketTab.MY_OFFERS))
        // d had only rejected offers on 3 -> loses access!
        assertEquals(emptyList(), idsOf(d, MarketTab.MY_OFFERS))

        // Now run worker sweep and check deletion after decision_at
        runBlocking { deadlines.sweep() }
        assertEquals(listOf("3"), idsOf(b, MarketTab.MY_OFFERS))
        time = start.plusSeconds(3600) // past decision_at (1800+1800) and past ad 1 end_at (2400)
        assertEquals(emptyList(), idsOf(a, MarketTab.MY_ADS))
        assertEquals(emptyList(), idsOf(b, MarketTab.MY_OFFERS))
        assertEquals(emptyList(), idsOf(c, MarketTab.MY_OFFERS))
        runBlocking { deadlines.sweep() }
        verify("NOT EXISTS(TABLE ad)")
    }

    // N03: Favorites (scheduled, active, accessible decision, self forbidden, idempotency/replay, concurrency with closure, version untouched, hidden on access loss, cascade)
    @Test fun n03RepeatClosureRace() {
        repeat(5) { MarketNavigationTest().n03Favorites() }
    }

    @Test fun n03Favorites() = navTest {
        engine.publish(a, key(), request(10, reserve = 90, auto = false).copy(beginAt = start.plusSeconds(600))) // id=1 scheduled
        engine.publish(a, key(), request(11, reserve = 90, auto = false)) // id=2 active
        bid(b, 2, 1, 30)

        withServer { port, alg, client ->
            fun op(u: UUID) = http(port, alg, client, u, "operations", "{}").second["operationId"]!!.jsonPrimitive.content
            fun fav(u: UUID, adId: Long, value: Boolean, key: String = op(u), status: Int = 200) =
                http(port, alg, client, u, "ads/$adId/favorite", """{"operationId":"$key","favorite":$value}""", status)

            // Self-favorite rejected 403
            assertEquals(JsonPrimitive("forbidden"), fav(a, 1, true, status = 403).second["code"])
            assertEquals(JsonPrimitive("forbidden"), fav(a, 2, true, status = 403).second["code"])

            // Favorite on scheduled (1) and active (2) by b and d
            val k1 = op(b)
            fav(b, 1, true, k1)
            // Replay identical command -> 200 ok; divergent -> 409 command_conflict
            assertEquals(buildJsonObject { put("ok", true) }, fav(b, 1, true, k1).second)
            assertEquals(JsonPrimitive("command_conflict"), fav(b, 1, false, k1, status = 409).second["code"])

            fav(b, 2, true)
            fav(d, 2, true)

            // Verify version NOT bumped by favorites! Ad 2 version is still 2 (1 publish + 1 bid)
            verify("(SELECT version=2 FROM ad WHERE id=2)")
            // Bid with version=2 still succeeds (not perturbed by favorite!)
            bid(c, 2, 2, 40) // c is now leader, ad 2 version = 3

            // Repeated remove is idempotent
            fav(b, 1, false)
            fav(b, 1, false)
            assertEquals(listOf("2"), query.list(b, MarketTab.FAVORITES)["items"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content })

            // Move ad 2 to AWAITING_DECISION (a seller, c leader; b outbid, d third party)
            time = start.plusSeconds(1800)
            runBlocking { deadlines.sweep() }
            // c can favorite accessible decision ad
            fav(c, 2, true)
            assertEquals(listOf("2"), query.list(c, MarketTab.FAVORITES)["items"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content })
            // b & d STILL have rows in favorite_ad in DB, but hidden from all responses!
            verify("(SELECT count(*)=3 FROM favorite_ad WHERE ad_id=2)")
            assertEquals(emptyList(), query.list(b, MarketTab.FAVORITES)["items"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content })
            assertEquals(emptyList(), query.list(d, MarketTab.FAVORITES)["items"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content })
            // Direct favorite mutation on inaccessible ad gives same 404 as unknown ad
            val missing = fav(d, 999999, true, status = 404).second
            assertEquals(missing, fav(d, 2, false, status = 404).second)

            // Concurrency between favorite and closure: race favorite(d, 1) against cancel(a, 1)
            // Ad 1 transitioned from SCHEDULED (v1) to ACTIVE (v2) during the sweep above.
            val ad1Ver = createStatement().use { st ->
                st.executeQuery("SELECT version FROM ad WHERE id=1").use { assertTrue(it.next()); it.getLong(1) }
            }
            assertEquals(2L, ad1Ver)
            val outcomes = ConcurrentLinkedQueue<String>()
            val favKey = op(d)
            race(
                {
                    try {
                        query.favorite(d, UUID.fromString(favKey), 1, true)
                        outcomes.add("fav_ok")
                    } catch (e: MarketConflict) {
                        outcomes.add("fav_${e.code}")
                    }
                },
                {
                    engine.decide(a, key(), 1, ad1Ver, AuctionAction.CANCEL)
                    outcomes.add("cancel_ok")
                }
            )
            assertTrue("cancel_ok" in outcomes, outcomes.toString())
            println("N03 race $outcomes")
            // Ad 1 is gone and favorite cascaded (never resurrected!)
            verify("NOT EXISTS(SELECT FROM ad WHERE id=1) AND NOT EXISTS(SELECT FROM favorite_ad WHERE ad_id=1)")

            // Close ad 2 -> cascades all 3 favorite rows
            engine.decide(a, key(), 2, 4, AuctionAction.REJECT)
            verify("NOT EXISTS(SELECT FROM favorite_ad WHERE ad_id=2)")
            // Replay of earlier favorite key k1 still returns ok even after ad 1 was deleted!
            assertEquals(buildJsonObject { put("ok", true) }, fav(b, 1, true, k1).second)
        }
    }

    // N04 & N05: Complete catalog (unowned, no ad, null rarity, homonyms), wishes ignored, single-copy lot filtering, 16th card, dual positions, multi-team no duplicates, ownership
    @Test fun n04AndN05CatalogSearchAndSingleCopyFilters() = navTest {
        // Catalog includes model 104 (rarityId=null), model 105 (not in any ad & not owned), homonyms 101 & 103
        val cat = query.catalog(d)
        val modelIds = cat["models"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content }.toSet()
        assertTrue(setOf("101", "102", "103", "104", "105", "2", "5000000001").all { it in modelIds })
        val model104 = cat["models"]!!.jsonArray.first { it.jsonObject["id"]!!.jsonPrimitive.content == "104" }.jsonObject
        assertEquals(JsonNull, model104["rarityId"])
        assertEquals(JsonPrimitive("2"), model104["expansionId"])
        assertEquals(setOf("1", "2", "3"), cat["expansions"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content }.toSet())

        // Setup 16-card trade (id=1): cards 100..115 where 115 is model 104 (rarity NULL, foil+prismatic+upgraded+maxed)
        // and cards 100..114 are higher-rarity cards (so 115 is the 16th card, hidden from the 3-card fan!)
        sql("""
            UPDATE user_card SET player_card_id=101, is_foil=true, is_prismatic=false, is_full_art=true, is_upgraded=false, is_maxed=false WHERE id=100;
            UPDATE user_card SET player_card_id=102, is_foil=false, is_prismatic=true, is_full_art=false, is_upgraded=true, is_maxed=false WHERE id=101;
            UPDATE user_card SET player_card_id=101, is_foil=false, is_prismatic=false, is_full_art=false, is_upgraded=false, is_maxed=false WHERE id BETWEEN 102 AND 114;
            UPDATE user_card SET player_card_id=104, is_foil=true, is_prismatic=true, is_full_art=false, is_upgraded=true, is_maxed=true WHERE id=115;
            -- Give d ownership of model 101 only (not 102 or 104)
            UPDATE user_card SET player_card_id=101 WHERE user_id='$d';
        """)
        trade.publish(a, key(), (100L..115L).toList(), 30)

        // Setup trade id=2 with Mark Evans (101) Foil + Axel Blaze (102) Prismatic, AND wish for model 105!
        sql("""
            UPDATE user_card SET player_card_id=101, is_foil=true, is_prismatic=false, is_full_art=false, is_upgraded=false, is_maxed=false WHERE id=120;
            UPDATE user_card SET player_card_id=102, is_foil=false, is_prismatic=true, is_full_art=false, is_upgraded=false, is_maxed=false WHERE id=121;
        """)
        trade.publish(a, key(), listOf(120, 121), 30, wishes = listOf(Wish(105, 2)))

        // N04: Wish-only model 105 returns ZERO results!
        assertEquals(emptyList(), query.list(d, MarketTab.MARKET, filter = MarketFilter(modelId = 105))["items"]!!.jsonArray.toList())

        // N05: Find 16th hidden card (model 104) in ad 1
        val found16th = query.list(d, MarketTab.MARKET, filter = MarketFilter(modelId = 104, isFoil = true, isPrismatic = true, isMaxed = true))["items"]!!.jsonArray
        assertEquals(listOf("1"), found16th.map { it.jsonObject["id"]!!.jsonPrimitive.content })
        // Verify model 104 is indeed NOT in the 3-card preview fan (since 101/102 have higher rarity)
        val previewModels = found16th.single().jsonObject["previewCards"]!!.jsonArray.map { it.jsonObject["modelId"]!!.jsonPrimitive.content }
        assertFalse("104" in previewModels, "16th card should be hidden in fan: $previewModels")

        // N05: Reject false positive where Mark Evans (101) is Foil and Axel Blaze (102) is Prismatic on ad 2!
        val falsePos = query.list(d, MarketTab.MARKET, filter = MarketFilter(modelId = 101, isPrismatic = true))["items"]!!.jsonArray
        assertEquals(emptyList(), falsePos.toList())
        // By model 104 + isPrismatic=true -> ad 1 matches via card 115 (model 104 is player 2 & prismatic!), ad 2 does NOT!
        val byModelPrismatic = query.list(d, MarketTab.MARKET, filter = MarketFilter(modelId = 104, isPrismatic = true))["items"]!!.jsonArray
        assertEquals(listOf("1"), byModelPrismatic.map { it.jsonObject["id"]!!.jsonPrimitive.content })

        // N05: Secondary position (3=DEF is second_position of variant 2 / model 101; 2=MIL is second_position of variant 3 / model 102)
        val secPos = query.list(d, MarketTab.MARKET, filter = MarketFilter(positionIds = setOf(3), modelId = 101))["items"]!!.jsonArray
        assertEquals(setOf("1", "2"), secPos.map { it.jsonObject["id"]!!.jsonPrimitive.content }.toSet())
        // Multi-team card 101 belongs to teams 2 & 3 -> selecting BOTH teams yields NO duplicates!
        val multiTeam = query.list(d, MarketTab.MARKET, filter = MarketFilter(teamIds = setOf(2, 3), modelId = 101))["items"]!!.jsonArray
        assertEquals(2, multiTeam.size)
        assertEquals(setOf("1", "2"), multiTeam.map { it.jsonObject["id"]!!.jsonPrimitive.content }.toSet())

        // N05: Ownership (d owns 101, does NOT own 102 or 104)
        assertEquals(setOf("1", "2"), query.list(d, MarketTab.MARKET, filter = MarketFilter(modelId = 101, ownership = MarketOwnership.OWNED))["items"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content }.toSet())
        assertEquals(emptyList(), query.list(d, MarketTab.MARKET, filter = MarketFilter(modelId = 101, ownership = MarketOwnership.MISSING))["items"]!!.jsonArray.toList())
        assertEquals(setOf("1", "2"), query.list(d, MarketTab.MARKET, filter = MarketFilter(modelId = 102, ownership = MarketOwnership.MISSING))["items"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content }.toSet())

        // N04: Public filters have NO effect on personal tabs (MY_ADS)
        val myAdsWithFilter = query.list(a, MarketTab.MY_ADS, filter = MarketFilter(modelId = 105))["items"]!!.jsonArray
        assertEquals(2, myAdsWithFilter.size)
    }

    // N06: Starting vs current price, inclusive bounds, invalid bounds, type incompatibility, big prices, all 6 sorts & stable ties & trades last on price
    @Test fun n06PricesAndSorting() = navTest {
        val huge = 9007199254740995L
        sql("UPDATE user_data SET gold=${huge + 100} WHERE user_id='$b'")
        // Auction 1: starting=100, no bid -> displayPrice=100, lot=1
        engine.publish(a, key(), Publication(listOf(100), 100, 200, 60))
        // Auction 2: starting=50, bid=250 -> displayPrice=250, lot=1
        engine.publish(a, key(), Publication(listOf(101), 50, 300, 45))
        bid(b, 2, 1, 250)
        // Auction 3: starting=huge -> displayPrice=huge, lot=1
        engine.publish(a, key(), Publication(listOf(102), huge, huge, 90))
        // Trade 4: 3 cards, no price
        trade.publish(a, key(), listOf(103, 104, 105), 30)
        // Scheduled Auction 5: starting=100 (tie with auction 1!), begin=+600s
        engine.publish(a, key(), Publication(listOf(106), 100, 200, 30, beginAt = start.plusSeconds(600)))

        // Invalid bounds & trade+price rejected
        rejected("invalid_price") { query.list(d, MarketTab.MARKET, filter = MarketFilter(minPrice = 300, maxPrice = 200)) }
        rejected("invalid_price") { query.list(d, MarketTab.MARKET, filter = MarketFilter(type = MarketType.TRADE, minPrice = 10)) }

        // Inclusive bounds on display price (excludes trades!)
        assertEquals(listOf("1", "5", "2"), query.list(d, MarketTab.MARKET, MarketSort.PRICE_ASC, MarketFilter(minPrice = 100, maxPrice = 250))["items"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content })
        // Huge exact price
        assertEquals(listOf("3"), query.list(d, MarketTab.MARKET, filter = MarketFilter(minPrice = huge, maxPrice = huge))["items"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content })

        // TIME_ASC: actives by end_at (4=30m, 2=45m, 1=60m, 3=90m) then scheduled (5)
        assertEquals(listOf("4", "2", "1", "3", "5"), query.list(d, MarketTab.MARKET, MarketSort.TIME_ASC)["items"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content })
        // TIME_DESC: actives reversed (3, 1, 2, 4) then scheduled (5)
        assertEquals(listOf("3", "1", "2", "4", "5"), query.list(d, MarketTab.MARKET, MarketSort.TIME_DESC)["items"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content })
        // PRICE_ASC: 100 (id 1, then 5), 250 (2), huge (3), Trade LAST (4)
        assertEquals(listOf("1", "5", "2", "3", "4"), query.list(d, MarketTab.MARKET, MarketSort.PRICE_ASC)["items"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content })
        // PRICE_DESC: huge (3), 250 (2), 100 (5, then 1), Trade STILL LAST (4)!
        assertEquals(listOf("3", "2", "5", "1", "4"), query.list(d, MarketTab.MARKET, MarketSort.PRICE_DESC)["items"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content })
        // LOT_ASC & LOT_DESC: 4 has 3 cards, others have 1
        assertEquals("4", query.list(d, MarketTab.MARKET, MarketSort.LOT_DESC)["items"]!!.jsonArray.first().jsonObject["id"]!!.jsonPrimitive.content)
        assertEquals("4", query.list(d, MarketTab.MARKET, MarketSort.LOT_ASC)["items"]!!.jsonArray.last().jsonObject["id"]!!.jsonPrimitive.content)
    }

    // N07: Multi-page snapshotted pagination, mid-browse price/order mutation, addition, deletion, fully dead page, snapshot expiry + anchor reconstruction, cross-account cursor rejected
    @Test fun p11ConcurrentPublication() = navTest {
        val outcomes = java.util.concurrent.ConcurrentLinkedQueue<String>()
        fun publish() {
            try {
                trade.publish(a, key(), listOf(100L, 101L), 30)
                outcomes.add("ok")
            } catch (e: MarketConflict) {
                outcomes.add(e.code)
            }
        }
        race({ publish() }, { publish() })
        assertEquals(1, outcomes.count { it == "ok" }, outcomes.toString())
        verify("(SELECT count(*)=1 FROM ad)")
        verify("(SELECT count(*)=2 FROM to_sell)")
        assertFailsWith<MarketConflict> { trade.publish(a, key(), listOf(102L, 100L), 30) }
        verify("(SELECT NOT is_locked FROM user_card WHERE id=102)")
    }

    @Test fun localBrowser() = navTest {
        sql("""UPDATE user_card SET user_id='$d', player_card_id=101 WHERE id BETWEEN 40 AND 60;
            INSERT INTO lineup(id,title,is_valid,user_id) VALUES(5,'Synthetic',true,'$d');
            INSERT INTO lineup_player VALUES(5,40,1);
            UPDATE user_card SET is_locked=true WHERE id=59;
            UPDATE user_card SET sale_available_at='${start.plusSeconds(3600)}' WHERE id=60;
            UPDATE player_card SET image_url='/images/inz-tcg/cards/le_roi_des_gardiens_fullart.png',player_id=2,rarity_id=5 WHERE player_id=1;
            UPDATE player_card SET image_url='/images/inz-tcg/cards/le_roi_des_gardiens_fullart.png'""")
        val frontend = System.getenv("MARKET_BROWSER_FRONTEND")
        org.junit.Assume.assumeTrue("Local Chrome integration", frontend != null)
        sql("UPDATE player_card SET image_url='/images/inz-tcg/cards/le_roi_des_gardiens_fullart.png' WHERE id=101")
        // Ad 1: active auction by a
        engine.publish(a, key(), Publication(listOf(100L), 100L, 500L, 60))
        // Ad 2: active trade by a with a PENDING offer from d (card 41) to prove P08 pre-confirmation keeps offers intact
        trade.publish(a, key(), listOf(101L), 60)
        trade.mutate(d, key(), 2, 1, CREATE, lot = listOf(41L))
        withServer { port, alg, client ->
            val nodeBin = System.getenv("MARKET_NODE_BIN") ?: "node"
            val builder = ProcessBuilder(nodeBin, "tests/market.browser.mjs").directory(java.io.File(frontend))
            builder.environment()["MARKET_KTOR_PORT"] = port.toString()
            val child = builder.redirectErrorStream(true).start()
            child.outputStream.bufferedWriter().use {
                it.write(JWT.create().withSubject(d.toString()).sign(alg))
                it.newLine()
                it.write(JWT.create().withSubject(b.toString()).sign(alg))
            }
            val log = child.inputStream.bufferedReader().readText()
            println(log)
            assertEquals(0, child.waitFor(), log)
            assertTrue("Market Ktor browser checks passed" in log)
            // Ad 3 (auction by d with 1 card), Ad 4 (equal-price auction by d where b reached reserve!),
            // Ad 5 (scheduled 16-card trade by d), Ad 6 (quick trade published & cancelled by d).
            verify("(SELECT count(*)=3 FROM ad WHERE user_id='$d')")
            verify("(SELECT count(*)=18 FROM to_sell WHERE ad_id IN (3,4,5))")
            verify("(SELECT count(*)=18 FROM user_card WHERE id BETWEEN 40 AND 58 AND is_locked)")
            verify("(SELECT NOT is_locked AND sale_available_at='${start + rules.cooldown}' FROM user_card WHERE id=58)")
            verify("EXISTS(SELECT FROM lineup_player WHERE card_id=40)")
            // Foreign confidentiality check on anonymous auction 3
            val foreign = http(port, alg, client, b, "auctions/3").second
            for (field in listOf("sellerName", "autoReject", "resaleCooldownHours")) {
                assertTrue(field !in foreign || foreign[field] == kotlinx.serialization.json.JsonNull, "Leaked $field: $foreign")
            }
            assertFalse("reservePrice" in foreign && foreign["reservePrice"] != kotlinx.serialization.json.JsonNull)
            // Auction 4: reserve reached by b during d's cancel confirmation -> still active, reserveReached=true, canCancel=false!
            val contested = http(port, alg, client, d, "auctions/4").second
            assertEquals(JsonPrimitive(true), contested["reserveReached"])
            assertEquals(JsonPrimitive(false), contested["canCancel"])
            assertEquals(JsonPrimitive(rules.cooldown.toHours()), contested["resaleCooldownHours"])
            verify("(SELECT locked_gold=100 FROM user_data WHERE user_id='$b')")
            // Trade 5: wishes emptied, scheduled for third party, 403/409 verified
            val listing = http(port, alg, client, d, "trades/5").second
            assertTrue(listing["wishes"]!!.jsonArray.isEmpty())
            assertEquals(JsonPrimitive(rules.cooldown.toHours()), listing["resaleCooldownHours"])
            assertEquals("SCHEDULED", http(port, alg, client, b, "trades/5").second["state"]!!.jsonPrimitive.content)
            for ((user, status) in listOf(b to 403, d to 409)) {
                val stale = """{"operationId":"${key()}","version":"1","wishes":[]}"""
                http(port, alg, client, user, "trades/5/wishes", stale, status)
            }
            fun cancel(route: String, version: String) {
                val command = """{"operationId":"${key()}","version":"$version"}"""
                assertEquals("""{"ok":true}""", http(port, alg, client, d, route, command).first)
            }
            cancel("trades/5/cancel", listing["version"]!!.jsonPrimitive.content)
            cancel("auctions/3/cancel", "1")
            // Auction 4 remains locked (cannot cancel after reserve reached); 17 cards from ads 3 & 5 are freed!
            verify("(SELECT count(*)=1 FROM user_card WHERE id BETWEEN 40 AND 58 AND is_locked)")
        }
    }

    @Test fun p14AndP15SellerConflictsAndCooldown() = navTest {
        // 1) Publish auction (starting=100, reserve=200, autoReject=false) and trade
        engine.publish(a, key(), Publication(listOf(100L), 100L, 200L, 60, autoReject = false))
        trade.publish(a, key(), listOf(101L), 30, wishes = listOf(Wish(102L, 2L, foil = true)))

        withServer { port, alg, client ->
            fun op(u: UUID) = http(port, alg, client, u, "operations", "{}").second["operationId"]!!.jsonPrimitive.content

            // Verify resaleCooldownHours is exposed to seller ONLY, never to third parties
            val sellerAuc = http(port, alg, client, a, "auctions/1").second
            assertEquals(JsonPrimitive(rules.cooldown.toHours()), sellerAuc["resaleCooldownHours"])
            assertEquals(JsonPrimitive(true), sellerAuc["canCancel"])
            val foreignAuc = http(port, alg, client, b, "auctions/1").second
            assertTrue("resaleCooldownHours" !in foreignAuc)

            val sellerTrade = http(port, alg, client, a, "trades/2").second
            assertEquals(JsonPrimitive(rules.cooldown.toHours()), sellerTrade["resaleCooldownHours"])
            assertEquals(JsonPrimitive(true), sellerTrade["canEditWishes"])
            val foreignTrade = http(port, alg, client, b, "trades/2").second
            assertTrue("resaleCooldownHours" !in foreignTrade)

            // P15: Second account b reaches reserve while seller holds confirmation dialog at version=1
            http(port, alg, client, b, "auctions/1/bids", """{"operationId":"${op(b)}","version":"1","amount":"200","anonymous":false}""")
            // Stale seller cancel at version 1 -> 409 version_changed; card & b's gold stay locked!
            val staleCancel = http(port, alg, client, a, "auctions/1/cancel", """{"operationId":"${op(a)}","version":"1"}""", expectedStatus = 409).second
            assertEquals(JsonPrimitive("version_changed"), staleCancel["code"])
            // Fresh-version cancel at version 2 -> 409 cannot_cancel (reserve reached!)
            val forbiddenCancel = http(port, alg, client, a, "auctions/1/cancel", """{"operationId":"${op(a)}","version":"2"}""", expectedStatus = 409).second
            assertEquals(JsonPrimitive("cannot_cancel"), forbiddenCancel["code"])
            verify("(SELECT is_locked FROM user_card WHERE id=100) AND (SELECT locked_gold=200 FROM user_data WHERE user_id='$b')")
            val afterReserve = http(port, alg, client, a, "auctions/1").second
            assertEquals(JsonPrimitive(true), afterReserve["reserveReached"])
            assertEquals(JsonPrimitive(false), afterReserve["canCancel"])

            // P14: Trade enters AWAITING_DECISION while seller edits wishes -> edit rejected, canEditWishes=false
            trade.mutate(b, key(), 2, 1, CREATE, lot = listOf(140L))
            trade.mutate(c, key(), 2, 2, CREATE, lot = listOf(30L))
            fun offerOf(u: UUID) = createStatement().use { st ->
                st.executeQuery("SELECT id, version FROM trade_offer WHERE ad_id=2 AND user_id='$u'").use { assertTrue(it.next()); Target(it.getLong(1), it.getLong(2)) }
            }
            trade.mutate(a, key(), 2, 3, VALIDATE, offerOf(b))
            trade.mutate(a, key(), 2, 4, VALIDATE, offerOf(c))
            time = start.plusSeconds(1800)
            // Seller attempts to submit wishes with stale version 5 after decision started -> rejected!
            val staleWishes = http(port, alg, client, a, "trades/2/wishes", """{"operationId":"${op(a)}","version":"5","wishes":[]}""", expectedStatus = 409).second
            assertTrue(staleWishes["code"]!!.jsonPrimitive.content in setOf("version_changed", "phase_changed", "closed"), staleWishes.toString())
            val inDecision = http(port, alg, client, a, "trades/2").second
            assertEquals(JsonPrimitive("AWAITING_DECISION"), inDecision["state"])
            assertEquals(JsonPrimitive(false), inDecision["canEditWishes"])
            assertEquals(JsonPrimitive(true), inDecision["canCancel"])
            // Even with current version in decision -> 403 forbidden!
            val decVer = inDecision["version"]!!.jsonPrimitive.content
            val blockedWishes = http(port, alg, client, a, "trades/2/wishes", """{"operationId":"${op(a)}","version":"$decVer","wishes":[]}""", expectedStatus = 403).second
            assertEquals(JsonPrimitive("forbidden"), blockedWishes["code"])

            // Replay uniqueness for cancel on trade 2
            val cancelKey = op(a)
            val cancelBody = """{"operationId":"$cancelKey","version":"$decVer"}"""
            assertEquals("""{"ok":true}""", http(port, alg, client, a, "trades/2/cancel", cancelBody).first)
            assertEquals("""{"ok":true}""", http(port, alg, client, a, "trades/2/cancel", cancelBody).first)
            verify("NOT EXISTS(SELECT FROM ad WHERE id=2) AND (SELECT NOT is_locked AND sale_available_at='${time+rules.cooldown}' FROM user_card WHERE id=101)")
        }
    }

    @Test fun continuationAcrossWindows() = navTest {
        val small = MarketQueryService(rules, deadlines, commands, MarketSnapshotStore(maxIdsPerSnapshot = 5), clock)
        for (i in 1..12) engine.publish(a, key(), Publication(listOf(99L + i), 100L, 500L, 60))
        for (sort in MarketSort.entries) {
            var cursor: String? = null
            val result = mutableListOf<String>()
            repeat(4) { index ->
                val page = small.list(d, MarketTab.MARKET, sort, limit = 3, cursor = cursor)
                result += page["items"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content }
                cursor = page["nextCursor"]!!.jsonPrimitive.contentOrNull
                assertEquals(index == 3, cursor == null)
            }
            assertEquals((1..12).map { it.toString() }.let { if (sort.name.endsWith("DESC")) it.reversed() else it }, result)
        }
        val first = small.list(d, MarketTab.MARKET, limit = 3)
        val second = small.list(d, MarketTab.MARKET, limit = 3, cursor = first["nextCursor"]!!.jsonPrimitive.content)
        small.snapshots.clear()
        val rebuilt = small.list(d, MarketTab.MARKET, limit = 3, cursor = second["nextCursor"]!!.jsonPrimitive.content, anchor = 6)
        assertEquals(JsonPrimitive(true), rebuilt["reconstructed"])
        assertEquals(listOf("7","8","9"), rebuilt["items"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content })
        withServer { port, alg, client ->
            val response = http(port, alg, client, d, "ads?ids=1,2,999&minPrice=101").second
            assertEquals(2, response["items"]!!.jsonArray.size)
            assertTrue(response["members"]!!.jsonObject["MARKET"]!!.jsonArray.isEmpty())
        }
    }

    @Test fun n07PaginationSnapshotAndSecurity() = navTest {
        // Publish 9 auctions with increasing starting prices 100, 200, ..., 900
        for (i in 1..9) {
            engine.publish(a, key(), Publication(listOf(99L + i), i * 100L, i * 100L + 500, 60))
        }
        // Page 1 (limit=3) sorted by PRICE_ASC -> [1, 2, 3]
        val p1 = query.list(d, MarketTab.MARKET, MarketSort.PRICE_ASC, limit = 3)
        assertEquals(listOf("1", "2", "3"), p1["items"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content })
        val c1 = p1["nextCursor"]!!.jsonPrimitive.content

        // Cross-account cursor rejected with 403 forbidden!
        rejected("forbidden") { query.list(b, MarketTab.MARKET, MarketSort.PRICE_ASC, limit = 3, cursor = c1) }

        // Mid-browse mutations:
        // - Bid on ad 4 raising its price to 950 (would change sort order!) -> snapshot preserves order, live price updated!
        bid(b, 4, 1, 950)
        // - Add brand new ad 10 with price 50 -> does not shift existing snapshot pages!
        engine.publish(a, key(), Publication(listOf(120), 50, 500, 60))
        // - Cancel entire middle segment ads 5, 6, 7 so page 2 would hit a dead chunk!
        engine.decide(a, key(), 5, 1, AuctionAction.CANCEL)
        engine.decide(a, key(), 6, 1, AuctionAction.CANCEL)
        engine.decide(a, key(), 7, 1, AuctionAction.CANCEL)

        // Page 2 with c1: returns 4 (with LIVE displayPrice=950!), skips dead 5,6,7 seamlessly, collects 8 and 9!
        val p2 = query.list(d, MarketTab.MARKET, MarketSort.PRICE_ASC, limit = 3, cursor = c1)
        val p2Ids = p2["items"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content }
        assertEquals(listOf("4", "8", "9"), p2Ids)
        assertEquals(JsonPrimitive("950"), p2["items"]!!.jsonArray[0].jsonObject["displayPrice"])
        assertEquals(JsonNull, p2["nextCursor"])

        // Snapshot expiry & anchor reconstruction:
        // Advance clock past 5 min TTL, pass c1 with anchor=3
        time = start.plusSeconds(360)
        val rebuilt = query.list(d, MarketTab.MARKET, MarketSort.PRICE_ASC, limit = 3, cursor = c1, anchor = 3)
        assertEquals(JsonPrimitive(true), rebuilt["reconstructed"])
        // In current price order: 10(50), 1(100), 2(200), 3(300), 8(800), 9(900), 4(950) -> after anchor=3 comes [8, 9, 4]!
        assertEquals(listOf("8", "9", "4"), rebuilt["items"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content })

        // Neighbor fallback when anchor disappeared (anchor=5 cancelled, neighbor=3 still exists):
        val rebuiltNeighbor = query.list(d, MarketTab.MARKET, MarketSort.PRICE_ASC, limit = 3, cursor = c1, anchor = 5, neighbors = listOf(3, 2))
        assertEquals(JsonPrimitive(true), rebuiltNeighbor["reconstructed"])
        assertEquals(listOf("8", "9", "4"), rebuiltNeighbor["items"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content })
    }

    // N12 & N13: Off-page seller alerts (2 actions, stay on until all resolved), participant outbid -> re-outbid, validate -> reject, card evolution does NOT change key, home notices without ack + expiry at 7d
    @Test fun n12AndN13DiodesAndNotices() = navTest {
        // Seller a publishes 2 trades (id=1, id=2) and 1 auction (id=3)
        trade.publish(a, key(), listOf(100), 30)
        trade.publish(a, key(), listOf(101), 30)
        engine.publish(a, key(), Publication(listOf(102), 50, 200, 30, autoReject = false))

        // Initially no alerts for a or b
        val initA = query.alerts(a)
        assertEquals(emptyList(), initA["sellerAdIds"]!!.jsonArray.toList())
        assertEquals(JsonPrimitive(false), initA["hasPendingNotices"])

        // b submits PENDING offer on trade 1, c submits PENDING offer on trade 1
        trade.mutate(b, key(), 1, 1, CREATE, lot = listOf(140))
        trade.mutate(c, key(), 1, 2, CREATE, lot = listOf(30))
        assertEquals(listOf("1"), query.alerts(a)["sellerAdIds"]!!.jsonArray.map { it.jsonPrimitive.content })

        // Validate b's offer -> c's offer is STILL PENDING so seller alert on ad 1 stays ON!
        fun offerId(adId: Long, u: UUID) = createStatement().use { st ->
            st.executeQuery("SELECT id, version FROM trade_offer WHERE ad_id=$adId AND user_id='$u' AND state_id IN (1,2)")
                .use { assertTrue(it.next()); Target(it.getLong(1), it.getLong(2)) }
        }
        fun adVer(adId: Long) = createStatement().use { st ->
            st.executeQuery("SELECT version FROM ad WHERE id=$adId").use { assertTrue(it.next()); it.getLong(1) }
        }
        val bOffer = offerId(1, b)
        trade.mutate(a, key(), 1, adVer(1), VALIDATE, bOffer)
        assertEquals(listOf("1"), query.alerts(a)["sellerAdIds"]!!.jsonArray.map { it.jsonPrimitive.content })

        // Check b's participant alert key for VALIDATED
        val bKeyVal = query.alerts(b)["participantEvents"]!!.jsonArray.single().jsonObject["keys"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertEquals(listOf("ad:1:offer:${bOffer.id}:VALIDATED"), bKeyVal)

        // Card evolution (matches_played++) bumps offer.version and ad.version, MUST NOT change participant event key!
        marketWrite(evolution = true, clock = clock) { played(b, listOf(140)) }
        val bKeyAfterMatch = query.alerts(b)["participantEvents"]!!.jsonArray.single().jsonObject["keys"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertEquals(bKeyVal, bKeyAfterMatch)

        // Now seller rejects b's offer -> key transitions to REJECTED (new event key!)
        trade.mutate(a, key(), 1, adVer(1), REJECT, offerId(1, b))
        val bKeyRej = query.alerts(b)["participantEvents"]!!.jsonArray.single().jsonObject["keys"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertEquals(listOf("ad:1:offer:${bOffer.id}:REJECTED"), bKeyRej)

        // Reject c's offer too -> no more pending offers on ad 1 -> seller alert turns OFF!
        trade.mutate(a, key(), 1, adVer(1), REJECT, offerId(1, c))
        assertEquals(emptyList(), query.alerts(a)["sellerAdIds"]!!.jsonArray.toList())

        // Auction 3: b bids 60, c outbids at 70 -> outbid key = ad:3:outbid:60
        bid(b, 3, 1, 60)
        bid(c, 3, 2, 70)
        val outbid1 = query.alerts(b)["participantEvents"]!!.jsonArray
            .first { it.jsonObject["adId"]!!.jsonPrimitive.content == "3" }.jsonObject["keys"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertEquals(listOf("ad:3:outbid:60"), outbid1)

        // b bids 80, c outbids at 90 -> NEW outbid key = ad:3:outbid:80!
        bid(b, 3, 3, 80)
        bid(c, 3, 4, 90)
        val outbid2 = query.alerts(b)["participantEvents"]!!.jsonArray
            .first { it.jsonObject["adId"]!!.jsonPrimitive.content == "3" }.jsonObject["keys"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertEquals(listOf("ad:3:outbid:80"), outbid2)

        // Enter AWAITING_DECISION on auction 3 (c leads at 90 < reserve 200, autoReject=false):
        // b loses access (no alert for ad 3!), c gets decision key, a gets sellerAdIds=["3"]
        time = start.plusSeconds(1800)
        runBlocking { deadlines.sweep() }
        assertEquals(listOf("3"), query.alerts(a)["sellerAdIds"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertTrue(query.alerts(b)["participantEvents"]!!.jsonArray.none { it.jsonObject["adId"]!!.jsonPrimitive.content == "3" })
        val cDec = query.alerts(c)["participantEvents"]!!.jsonArray.single().jsonObject["keys"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertEquals(listOf("ad:3:decision"), cDec)

        // Reject auction 3 -> creates AUCTION_UNSOLD notice for a and c -> home diode ON without acknowledging!
        engine.decide(a, key(), 3, adVer(3), AuctionAction.REJECT)
        assertEquals(JsonPrimitive(true), query.alerts(a)["hasPendingNotices"])
        assertEquals(JsonPrimitive(true), query.alerts(c)["hasPendingNotices"])
        assertEquals(JsonPrimitive(false), query.alerts(d)["hasPendingNotices"])
        // Calling alerts repeatedly NEVER acknowledges notices!
        assertEquals(JsonPrimitive(true), query.alerts(a)["hasPendingNotices"])
        assertEquals(1, notices.pending(a).size)
        // Exact 7-day expiry turns home notice diode OFF
        time = start.plusSeconds(1800) + rules.retention
        assertEquals(JsonPrimitive(false), query.alerts(a)["hasPendingNotices"])
    }

    // N14: Volume benchmark, SQL query counts, EXPLAIN plans, payload sizes, snapshot store limits
    @Test fun n14VolumeAndSqlPlans() = navTest {
        // Generate 150 diverse ads (75 auctions, 75 trades including 16-card lots)
        sql("""
            INSERT INTO user_card(id, user_id, player_card_id, is_locked, is_favorite, is_foil, is_prismatic, is_full_art, is_upgraded, is_maxed)
            SELECT 1000 + i, CASE WHEN (CASE WHEN i > 150 THEN 76 + (i - 151) / 15 ELSE i END) % 2 = 0 THEN '$a' ELSE '$b' END::uuid,
                   CASE WHEN i % 5 = 0 THEN 101 WHEN i % 5 = 1 THEN 102 WHEN i % 5 = 2 THEN 103 WHEN i % 5 = 3 THEN 104 ELSE 5000000001 END,
                   true, false, (i % 3 = 0), (i % 4 = 0), (i % 5 = 0), (i % 2 = 0), (i % 6 = 0)
            FROM generate_series(1, 300) i;
        """)
        sql("""
            DO $$
            DECLARE idx int; aid bigint;
            BEGIN
              FOR idx IN 1..150 LOOP
                INSERT INTO ad(user_id, state_id, begin_at, end_at, is_anonymous)
                VALUES (CASE WHEN idx % 2 = 0 THEN '$a'::uuid ELSE '$b'::uuid END, 2,
                        '$start'::timestamptz, '$start'::timestamptz + make_interval(mins => 30 + idx), false)
                RETURNING id INTO aid;
                IF idx <= 75 THEN
                  INSERT INTO ad_auction(ad_id, starting_price, reserve_price, current_price, auto_reject)
                  VALUES (aid, 100 * idx, 200 * idx, NULL, true);
                  INSERT INTO to_sell(ad_id, user_card_id) VALUES (aid, 1000 + idx);
                ELSE
                  INSERT INTO ad_trade(ad_id) VALUES (aid);
                  INSERT INTO to_sell(ad_id, user_card_id) VALUES (aid, 1000 + idx);
                  IF idx <= 85 THEN
                    INSERT INTO to_sell(ad_id, user_card_id)
                    SELECT aid, 1150 + ((idx - 76) * 15) + k FROM generate_series(1, 15) k;
                  END IF;
                END IF;
              END LOOP;
            END $$;
        """)
        verify("NOT EXISTS(SELECT FROM to_sell s JOIN ad a ON a.id=s.ad_id JOIN user_card u ON u.id=s.user_card_id WHERE a.user_id<>u.user_id)")
        // Measure timings & payload sizes
        val t0 = System.nanoTime()
        val firstPage = query.list(d, MarketTab.MARKET, MarketSort.TIME_ASC, limit = 24)
        val firstMs = (System.nanoTime() - t0) / 1e6
        val cursor1 = firstPage["nextCursor"]!!.jsonPrimitive.content

        val t1 = System.nanoTime()
        val secondPage = query.list(d, MarketTab.MARKET, MarketSort.TIME_ASC, limit = 24, cursor = cursor1)
        val secondMs = (System.nanoTime() - t1) / 1e6

        val t2 = System.nanoTime()
        val filtered = query.list(d, MarketTab.MARKET, MarketSort.PRICE_DESC,
            MarketFilter(teamIds = setOf(2), isFoil = true, isUpgraded = true), limit = 24)
        val filterMs = (System.nanoTime() - t2) / 1e6

        val t3 = System.nanoTime()
        val alertRes = query.alerts(a)
        val alertMs = (System.nanoTime() - t3) / 1e6

        // Verify snapshot store bounded eviction (maxSnapshots = 16)
        repeat(20) { i ->
            query.list(d, MarketTab.MARKET, MarketSort.TIME_ASC, MarketFilter(minPrice = 100L + i), limit = 12)
        }
        assertTrue(snapshotStore.size() <= snapshotStore.maxSnapshots)

        var explain = ""
        fun measure(label: String, load: () -> JsonObject): JsonObject {
            val calls = mutableListOf<Pair<String, Array<out Any?>>>()
            MarketTx.queryObserver.set { sql, args -> calls.add(sql to args) }
            val begin = System.nanoTime()
            val response = try { load() } finally { MarketTx.queryObserver.remove() }
            val ms = (System.nanoTime() - begin) / 1e6
            println("N14 $label ms=$ms SQL=${calls.size} bytes=${response.toString().encodeToByteArray().size} items=${response["items"]?.jsonArray?.size}")
            if (label == "filtered") {
                val (sql, args) = calls.first { "ranked" in it.first }
                explain = prepareStatement("EXPLAIN (ANALYZE, COSTS OFF, TIMING OFF) $sql").use { st ->
                    args.forEachIndexed { i, v -> st.setObject(i+1, if (v is java.time.Instant) java.sql.Timestamp.from(v) else v) }
                    st.executeQuery().use { rs -> buildList { while (rs.next()) add(rs.getString(1)) }.joinToString("\n") }
                }
            }
            return response
        }
        val head = measure("auctions") { query.list(d, MarketTab.MARKET) }
        var cursor = head["nextCursor"]!!.jsonPrimitive.content
        for (page in 2..4) {
            cursor = measure("page$page") { query.list(d, MarketTab.MARKET, cursor = cursor) }["nextCursor"]!!.jsonPrimitive.content
        }
        measure("filtered") { query.list(d, MarketTab.MARKET, MarketSort.PRICE_DESC,
            MarketFilter(teamIds = setOf(2), isFoil = true, isUpgraded = true)) }
        measure("alerts") { query.alerts(a) }
        for (batch in (1L..96L).chunked(60)) measure("check${batch.first()}") { query.recheck(d, batch, MarketFilter()) }
        println("N14 metrics: ads=150 firstPageMs=%.2f bytes=%d items=%d nextPageMs=%.2f bytes=%d filterMs=%.2f matches=%d alertsMs=%.2f snapshots=%d/%d explain=[%s]"
            .format(firstMs, firstPage.toString().encodeToByteArray().size, firstPage["items"]!!.jsonArray.size,
                secondMs, secondPage.toString().encodeToByteArray().size, filterMs, filtered["items"]!!.jsonArray.size,
                alertMs, snapshotStore.size(), snapshotStore.maxSnapshots, explain))
        assertEquals(24, firstPage["items"]!!.jsonArray.size)
        assertEquals(24, secondPage["items"]!!.jsonArray.size)
        assertTrue(alertRes["serverTime"] != null)
    }

    // N09 & N11: Fan priority order (rarity > fullArt > foil > prismatic), whole-lot history check, zero excluded metadata in summary JSON, clock boundaries + access loss
    @Test fun n09AndN11HttpSummaryAndAccessLoss() = navTest {
        // 4-card trade with distinct rarity & cosmetic combinations to test fan ordering:
        // card 100: model 101 (rank 5), foil=false, prism=true, fullArt=false  -> #3 (rank 5, 0,0,1)
        // card 101: model 101 (rank 5), foil=true,  prism=false, fullArt=false -> #2 (rank 5, 0,1,0)
        // card 102: model 101 (rank 5), foil=false, prism=false, fullArt=true  -> #1 (rank 5, 1,0,0)
        // card 103: model 104 (rank NULL), foil=true, prism=true, fullArt=false -> #4 (hidden; ALSO owned previously by d!)
        sql("""
            UPDATE user_card SET player_card_id=101, is_foil=false, is_prismatic=true, is_full_art=false WHERE id=100;
            UPDATE user_card SET player_card_id=101, is_foil=true, is_prismatic=false, is_full_art=false WHERE id=101;
            UPDATE user_card SET player_card_id=101, is_foil=false, is_prismatic=false, is_full_art=true WHERE id=102;
            UPDATE user_card SET player_card_id=104, is_foil=true, is_prismatic=true, is_full_art=false WHERE id=103;
            INSERT INTO user_card_owner(user_card_id, user_id, acquired_at) VALUES (103, '$d', '$start');
        """)
        trade.publish(a, key(), listOf(100, 101, 102, 103), 30, wishes = listOf(Wish(102, 2, foil = true))) // id=1

        // Scheduled auction (id=2) with autoReject=false to test opening, extension, and decision transition
        engine.publish(a, key(), Publication(listOf(104), 50, 200, 30, beginAt = start.plusSeconds(60), autoReject = false))

        withServer { port, alg, client ->
            val (rawD, listD) = http(port, alg, client, d, "ads?tab=MARKET")
            // Assert zero forbidden keys or private identifiers in summary payload!
            for (forbidden in listOf(
                "sellerName", "username", "favoriteCount", "reservePrice", "reserveReached",
                "autoReject", "bids", "offers", "userCardId", "userId", "obtainedAt",
                "techniques", "Alpha", "Beta", a.toString(), b.toString()
            )) {
                assertFalse(forbidden in rawD, "Forbidden token '$forbidden' leaked in summary JSON: $rawD")
            }

            val items = listD["items"]!!.jsonArray.map { it.jsonObject }
            val tradeSummary = items.single { it["id"]!!.jsonPrimitive.content == "1" }
            assertEquals(JsonPrimitive(4), tradeSummary["cardCount"])
            assertEquals(JsonPrimitive(true), tradeSummary["ineligibleByHistory"]) // hidden 4th card makes whole lot ineligible!
            assertEquals(JsonPrimitive(true), tradeSummary["hasWishes"])
            val fan = tradeSummary["previewCards"]!!.jsonArray.map { it.jsonObject }
            assertEquals(3, fan.size)
            // Fan order: #1 fullArt, #2 foil, #3 prismatic
            assertEquals(JsonPrimitive(true), fan[0]["isFullArt"])
            assertEquals(JsonPrimitive(true), fan[1]["isFoil"])
            assertEquals(JsonPrimitive(true), fan[2]["isPrismatic"])

            // For seller a, own ad NEVER marked ineligibleByHistory
            val sellerSummary = http(port, alg, client, a, "ads?tab=MY_ADS").second["items"]!!.jsonArray
                .map { it.jsonObject }.single { it["id"]!!.jsonPrimitive.content == "1" }
            assertEquals(JsonPrimitive(true), sellerSummary["isMine"])
            assertEquals(JsonPrimitive(false), sellerSummary["ineligibleByHistory"])
            assertEquals(JsonPrimitive(false), sellerSummary["canFavorite"])

            // Trade private decision (N11 for both types): b & c validated on trade 1 -> at +1800s enters AWAITING_DECISION
            // (a, b, c keep access; d loses access -> 404 missing_ad)
            trade.mutate(b, key(), 1, 1, CREATE, lot = listOf(140))
            trade.mutate(c, key(), 1, 2, CREATE, lot = listOf(30))
            val bOff = createStatement().use { st ->
                st.executeQuery("SELECT id, version FROM trade_offer WHERE ad_id=1 AND user_id='$b'").use { assertTrue(it.next()); Target(it.getLong(1), it.getLong(2)) }
            }
            val cOff = createStatement().use { st ->
                st.executeQuery("SELECT id, version FROM trade_offer WHERE ad_id=1 AND user_id='$c'").use { assertTrue(it.next()); Target(it.getLong(1), it.getLong(2)) }
            }
            trade.mutate(a, key(), 1, 3, VALIDATE, bOff)
            trade.mutate(a, key(), 1, 4, VALIDATE, cOff)

            // N11: Open scheduled auction at +60s, bid at last 20s -> extends endAt by +60s from bid time!
            time = start.plusSeconds(60)
            val openedAuction = http(port, alg, client, b, "auctions/2").second
            assertEquals(JsonPrimitive("ACTIVE"), openedAuction["state"])
            time = start.plusSeconds(1840) // 20s before 1860s end
            bid(b, 2, 2, 60)
            val extended = http(port, alg, client, b, "auctions/2").second
            assertEquals(JsonPrimitive(start.plusSeconds(1900).toString()), extended["endAt"])

            // At 1840s, trade 1 (end_at=1800s) is ALREADY in private decision!
            assertEquals(JsonPrimitive("AWAITING_DECISION"), http(port, alg, client, a, "trades/1").second["state"])
            assertEquals(JsonPrimitive("AWAITING_DECISION"), http(port, alg, client, b, "trades/1").second["state"])
            assertEquals(JsonPrimitive("missing_ad"), http(port, alg, client, d, "trades/1", expectedStatus = 404).second["code"])

            // At 1900s (without worker pass), auction 2 enters private decision (a & b keep access, d loses access!)
            time = start.plusSeconds(1900)
            // Public MARKET excludes auction 2 and trade 1 for everyone
            assertTrue(http(port, alg, client, b, "ads?tab=MARKET").second["items"]!!.jsonArray.isEmpty())
            val authorized = http(port, alg, client, b, "ads?ids=1,2,999").second
            assertEquals(2, authorized["items"]!!.jsonArray.size)
            assertTrue(authorized["items"]!!.jsonArray.all { it.jsonObject["state"] == JsonPrimitive("AWAITING_DECISION") })
            assertTrue(authorized["members"]!!.jsonObject["MARKET"]!!.jsonArray.isEmpty())
            assertEquals(2, authorized["members"]!!.jsonObject["MY_OFFERS"]!!.jsonArray.size)
            val forbidden = http(port, alg, client, d, "ads?ids=1,2,999").second
            assertTrue(forbidden["items"]!!.jsonArray.isEmpty())
            assertTrue(forbidden["members"]!!.jsonObject.values.all { it.jsonArray.isEmpty() })
            // Detail: b (leader) and a (seller) keep access in AWAITING_DECISION; d gets 404 missing_ad!
            assertEquals(JsonPrimitive("AWAITING_DECISION"), http(port, alg, client, b, "auctions/2").second["state"])
            assertEquals(JsonPrimitive("AWAITING_DECISION"), http(port, alg, client, a, "auctions/2").second["state"])
            assertEquals(JsonPrimitive("missing_ad"), http(port, alg, client, d, "auctions/2", expectedStatus = 404).second["code"])
        }
    }

    // Lot 07: Real dual-session Chrome -> Ktor -> PostgreSQL integration (effective sale + seller refusal + 3rd actor outbid/privacy + U01-U15)
    @Test fun lot07AuctionBrowser() = navTest {
        val frontend = System.getenv("MARKET_BROWSER_FRONTEND")
        org.junit.Assume.assumeTrue("Local Chrome Lot 07 integration", frontend != null)

        // Setup synthetic balances, personal copies with real technique learnings, and seller lineup
        sql("""
            INSERT INTO technique(id, name, description, power, element_id, type_id, mastery_id)
                VALUES (2, 'Main Magique', '', 98, 1, 1, 1) ON CONFLICT (id) DO NOTHING;
            INSERT INTO player_technique(player_id, technique_id) VALUES (2, 1), (2, 2);
            UPDATE player_card SET image_url='/images/inz-tcg/cards/le_roi_des_gardiens_fullart.png' WHERE id=101;
            UPDATE player_card SET image_url='/images/inz-tcg/cards/l_attaquant_de_feu_fullart.jpg' WHERE id=102;
            UPDATE player_card SET image_url='/images/inz-tcg/cards/le_capitaine_fullart.jpg' WHERE id=103;
            UPDATE player_card SET image_url='/images/inz-tcg/cards/meneur_de_genie_fullart.jpg' WHERE id=104;
            UPDATE player_card SET image_url='/images/inz-tcg/cards/l_ouragan_fullart.jpg' WHERE id=105;
            UPDATE player_card SET image_url='/images/inz-tcg/cards/le_roi_des_gardiens_fullart.png' WHERE id NOT IN (101,102,103,104,105);

            -- Seller a: gold=5000, card 100 (model 101, fullArt+foil+upgraded, matches=7, in lineup 5), card 101 (model 102)
            UPDATE user_data SET gold=5000, locked_gold=0 WHERE user_id='$a';
            UPDATE user_card SET user_id='$a', player_card_id=101, matches_played=7,
                is_foil=true, is_prismatic=false, is_full_art=true, is_upgraded=true, is_maxed=false, is_favorite=true
                WHERE id=100;
            UPDATE user_card SET user_id='$a', player_card_id=102, matches_played=3,
                is_foil=false, is_prismatic=true, is_full_art=false, is_upgraded=true, is_maxed=false
                WHERE id=101;
            INSERT INTO technique_learnt(user_card_id, technique_id, mastery_level, mastery_progress)
                VALUES (100, 1, 2, 3), (100, 2, 1, 4) ON CONFLICT DO NOTHING;
            INSERT INTO lineup(id, title, is_valid, user_id) VALUES (5, 'Equipe Seller', true, '$a');
            INSERT INTO lineup_player(lineup_id, card_id, coordinates_id) VALUES (5, 100, 1);

            -- Buyer 1 (b): gold=100000 total; will hold 30000 locked on a background auction -> 70 000 (30 000) available!
            -- Also owns 2 personal copies of model 101 (cards 140, 144) with distinct technique learnings for U02!
            UPDATE user_data SET gold=100000, locked_gold=0 WHERE user_id='$b';
            UPDATE user_card SET player_card_id=103 WHERE user_id='$b' AND player_card_id=101 AND id NOT IN (140, 144);
            UPDATE user_card SET user_id='$b', player_card_id=101, is_favorite=true, is_foil=true, is_upgraded=true, is_maxed=false WHERE id=140;
            UPDATE user_card SET user_id='$b', player_card_id=101, is_favorite=false, is_prismatic=true, is_upgraded=false, is_maxed=false WHERE id=144;
            INSERT INTO technique_learnt(user_card_id, technique_id, mastery_level, mastery_progress)
                VALUES (140, 1, 3, 0), (140, 2, 2, 2), (144, 1, 1, 3) ON CONFLICT DO NOTHING;

            -- Buyer 2 (c) & observer (d)
            UPDATE user_data SET gold=50000, locked_gold=0 WHERE user_id='$c';
            UPDATE user_data SET gold=50000, locked_gold=0 WHERE user_id='$d';
        """)

        // Ad 1: Seller a publishes Auction 1 (starting=100, reserve=200, autoReject=false, duration=30m, card 100)
        engine.publish(a, key(), Publication(listOf(100L), 100L, 200L, 30, anonymous = false, autoReject = false))
        // Ad 2: Seller a publishes Auction 2 (starting=100, reserve=300, autoReject=false, duration=40m, card 101)
        engine.publish(a, key(), Publication(listOf(101L), 100L, 300L, 40, anonymous = false, autoReject = false))
        // Ad 3: Background auction by d where Buyer 1 (b) leads at 30 000 so b has 70 000 (30 000)!
        engine.publish(d, key(), Publication(listOf(40L), 30000L, 50000L, 120, anonymous = false, autoReject = true))
        bid(b, 3, 1, 30000L)

        val userCardService = UserCardService(
            UserCardRepository(),
            InventoryTechniqueService(InventoryTechniqueRepository()),
            TechniqueCardRepository(),
            TechniqueLearningRepository(),
            users,
            TechniqueLearningPricing(MapApplicationConfig(
                "base-cost" to "10",
                "uncommon-coefficient" to "1.5",
                "rare-coefficient" to "2",
                "epic-coefficient" to "3",
                "legendary-coefficient" to "4"
            ))
        )
        val lineupService = LineupService(16)

        val algorithm = Algorithm.HMAC256(UUID.randomUUID().toString())
        val server = embeddedServer(Netty, host = "127.0.0.1", port = 0) {
            install(ContentNegotiation) { json() }
            install(Authentication) {
                jwt("auth-jwt") {
                    verifier(JWT.require(algorithm).build())
                    validate { JWTPrincipal(it.payload) }
                }
            }
            routing {
                authenticate("auth-jwt") {
                    auctionRoutes(engine, auctionDetail)
                    tradeRoutes(trade, tradeDetail)
                    marketQueryRoutes(query)
                    inazumaUserRoutes(userService)
                    userCardRoutes(userCardService, lineupService)
                }
                // Test-only clock & sweep control for deterministic U10/U13/U14 transitions on disposable PG
                post("/test-control/clock") {
                    val body = Json.parseToJsonElement(call.receiveText()).jsonObject
                    val offsetSec = body["offsetSeconds"]!!.jsonPrimitive.long
                    val doSweep = body["sweep"]?.jsonPrimitive?.booleanOrNull ?: false
                    time = start.plusSeconds(offsetSec)
                    if (doSweep) runBlocking { deadlines.sweep() }
                    call.respond(buildJsonObject {
                        put("serverTime", time.toString())
                        put("swept", doSweep)
                    })
                }
            }
        }.start(wait = false)

        try {
            val port = runBlocking { server.resolvedConnectors().single().port }
            val client = HttpClient.newHttpClient()
            val nodeBin = System.getenv("MARKET_NODE_BIN") ?: "node"
            val builder = ProcessBuilder(nodeBin, "tests/auction.browser.mjs").directory(java.io.File(frontend))
            builder.environment()["MARKET_KTOR_PORT"] = port.toString()
            val child = builder.redirectErrorStream(true).start()
            child.outputStream.bufferedWriter().use {
                it.write(JWT.create().withSubject(a.toString()).sign(algorithm)) // seller Alpha
                it.newLine()
                it.write(JWT.create().withSubject(b.toString()).sign(algorithm)) // buyer1 Beta
                it.newLine()
                it.write(JWT.create().withSubject(c.toString()).sign(algorithm)) // buyer2 Gamma
                it.newLine()
                it.write(JWT.create().withSubject(d.toString()).sign(algorithm)) // observer Delta
                it.newLine()
                it.write(a.toString())
                it.newLine()
                it.write(b.toString())
                it.newLine()
                it.write(c.toString())
                it.newLine()
                it.write(d.toString())
            }
            val log = child.inputStream.bufferedReader().readText()
            println(log)
            assertEquals(0, child.waitFor(), log)
            assertTrue("Lot 07 Ktor dual-session browser checks passed" in log)

            // Final PostgreSQL assertions for Parcours 1 (effective sale at 180) & Parcours 2 (seller refusal at 100)
            // 1) Both Auction 1 and Auction 2 are closed & deleted; background Auction 3 stays alive
            verify("NOT EXISTS(SELECT FROM ad WHERE id IN (1, 2)) AND EXISTS(SELECT FROM ad WHERE id=3)")
            // 2) Exactly ONE auction_sale row (for Auction 1 at price=180, exact card flags; ZERO for refused Auction 2!)
            verify("""(SELECT count(*)=1 FROM auction_sale)
                AND EXISTS(SELECT FROM auction_sale WHERE player_card_id=101 AND price=180
                    AND is_foil AND NOT is_prismatic AND is_full_art AND is_upgraded AND NOT is_maxed)""")
            // 3) Card 100 transferred to b, unlocked, favorite reset, matches_played=7 preserved, 72h cooldown, owner history [a, b], lineup 5 detached & invalidated!
            verify("""(SELECT user_id='$b' AND NOT is_locked AND NOT is_favorite AND matches_played=7
                    AND sale_available_at IS NOT NULL FROM user_card WHERE id=100)
                AND (SELECT count(*)=2 FROM user_card_owner WHERE user_card_id=100 AND user_id IN ('$a','$b'))
                AND NOT EXISTS(SELECT FROM lineup_player WHERE lineup_id=5 AND card_id=100)
                AND (SELECT NOT is_valid FROM lineup WHERE id=5)""")
            // 4) Card 101 (refused Auction 2) remains owned by a, unlocked, 72h resale cooldown applied!
            verify("(SELECT user_id='$a' AND NOT is_locked AND sale_available_at IS NOT NULL FROM user_card WHERE id=101)")
            // 5) Exact balances: b = 100000 - 180 = 99820 with locked_gold = 30000 (Auction 3 preserved, Auction 2's 100 released);
            //    a = 5000 + 180 = 5180, locked_gold = 0; c = 50000, locked_gold = 0!
            verify("(SELECT gold=99820 AND locked_gold=30000 FROM user_data WHERE user_id='$b')")
            verify("(SELECT gold=5180 AND locked_gold=0 FROM user_data WHERE user_id='$a')")
            verify("(SELECT gold=50000 AND locked_gold=0 FROM user_data WHERE user_id='$c')")
            // 6) Verify zero direct access to closed ads
            http(port, algorithm, client, a, "auctions/1", expectedStatus = 404)
            http(port, algorithm, client, b, "auctions/2", expectedStatus = 404)
        } finally {
            server.stop(0, 2000)
        }
    }

    // Lot 08 (X13/X14): 3 -> 2 -> 1 in AWAITING_DECISION, 0 before deadline closes immediately with seller cooldown,
    // 0/1/2+ at end_at, no-offer vs rejected-offer seller cooldown comparison, and POST T/selection contract bounds.
    @Test fun x13AndX14DecisionLifecycleAndCooldowns() = navTest {
        // Trade 1 (card 100): 3 validated -> reject down to 2 -> withdraw down to 1 (stays open!) -> auto-accept at decision_at
        trade.publish(a, key(), listOf(100L), 30)
        // Trade 2 (card 101): 2 validated -> withdraw both in decision -> immediate closure + seller cooldown!
        trade.publish(a, key(), listOf(101L), 30)
        // Trade 3 (card 102): 0 offers at end_at -> NO seller cooldown!
        trade.publish(a, key(), listOf(102L), 30)
        // Trade 4 (card 103): 1 rejected offer at end_at -> seller cooldown APPLIED!
        trade.publish(a, key(), listOf(103L), 30)
        // Trade 5 (card 104): 2 validated still present at decision_at -> reject all + seller cooldown!
        trade.publish(a, key(), listOf(104L), 30)

        fun offerOf(adId: Long, u: UUID) = createStatement().use { st ->
            st.executeQuery("SELECT id, version FROM trade_offer WHERE ad_id=$adId AND user_id='$u' AND state_id IN (1,2)")
                .use { assertTrue(it.next()); Target(it.getLong(1), it.getLong(2)) }
        }
        fun adVer(adId: Long) = createStatement().use { st ->
            st.executeQuery("SELECT version FROM ad WHERE id=$adId").use { assertTrue(it.next()); it.getLong(1) }
        }

        // Trade 1: 3 offers (b=140, c=30, d=40) all validated!
        trade.mutate(b, key(), 1, adVer(1), CREATE, lot = listOf(140L))
        trade.mutate(c, key(), 1, adVer(1), CREATE, lot = listOf(30L))
        trade.mutate(d, key(), 1, adVer(1), CREATE, lot = listOf(40L))
        trade.mutate(a, key(), 1, adVer(1), VALIDATE, offerOf(1, b))
        trade.mutate(a, key(), 1, adVer(1), VALIDATE, offerOf(1, c))
        trade.mutate(a, key(), 1, adVer(1), VALIDATE, offerOf(1, d))

        // Trade 2: 2 offers (b=141, c=31) both validated!
        trade.mutate(b, key(), 2, adVer(2), CREATE, lot = listOf(141L))
        trade.mutate(c, key(), 2, adVer(2), CREATE, lot = listOf(31L))
        trade.mutate(a, key(), 2, adVer(2), VALIDATE, offerOf(2, b))
        trade.mutate(a, key(), 2, adVer(2), VALIDATE, offerOf(2, c))

        // Trade 4: 1 offer by b (142), rejected before end_at
        trade.mutate(b, key(), 4, adVer(4), CREATE, lot = listOf(142L))
        trade.mutate(a, key(), 4, adVer(4), REJECT, offerOf(4, b))

        // Trade 5: 2 offers (b=143, c=32) both validated!
        trade.mutate(b, key(), 5, adVer(5), CREATE, lot = listOf(143L))
        trade.mutate(c, key(), 5, adVer(5), CREATE, lot = listOf(32L))
        trade.mutate(a, key(), 5, adVer(5), VALIDATE, offerOf(5, b))
        trade.mutate(a, key(), 5, adVer(5), VALIDATE, offerOf(5, c))

        // Verify POST T/selection rejects empty cards, >16 cards, or operationId in body
        withServer { port, alg, client ->
            http(port, alg, client, b, "trades/1/selection", """{"cards":[]}""", expectedStatus = 400)
            http(port, alg, client, b, "trades/1/selection", """{"cards":["144"],"operationId":"${key()}"}""", expectedStatus = 400)
            http(port, alg, client, a, "trades/1/selection", """{"cards":["100"]}""", expectedStatus = 403)
        }

        // Advance to end_at (+1800s) and sweep!
        time = start.plusSeconds(1800)
        runBlocking { deadlines.sweep() }

        // Trade 3 (0 offers): closed, NO seller cooldown!
        verify("NOT EXISTS(SELECT FROM ad WHERE id=3) AND (SELECT NOT is_locked AND sale_available_at IS NULL FROM user_card WHERE id=102)")
        // Trade 4 (1 rejected offer): closed, seller cooldown APPLIED!
        verify("NOT EXISTS(SELECT FROM ad WHERE id=4) AND (SELECT NOT is_locked AND sale_available_at='${time + rules.cooldown}' FROM user_card WHERE id=103)")

        // Trade 1 in AWAITING_DECISION: 3 -> 2 (reject d) -> 1 (withdraw c): MUST STAY OPEN with NO immediate transfer!
        trade.mutate(a, key(), 1, adVer(1), REJECT, offerOf(1, d))
        verify("EXISTS(SELECT FROM ad WHERE id=1 AND state_id=3) AND (SELECT user_id='$a' FROM user_card WHERE id=100)")
        trade.mutate(c, key(), 1, adVer(1), WITHDRAW, offerOf(1, c))
        verify("EXISTS(SELECT FROM ad WHERE id=1 AND state_id=3) AND (SELECT user_id='$a' FROM user_card WHERE id=100)")
        // Neither c nor d got a new cooldown on their cards!
        verify("(SELECT NOT is_locked AND sale_available_at IS NULL FROM user_card WHERE id=30)")
        verify("(SELECT NOT is_locked AND sale_available_at IS NULL FROM user_card WHERE id=40)")

        // Trade 2 in AWAITING_DECISION: withdraw b (2 -> 1 stays open), then withdraw c (1 -> 0 closes IMMEDIATELY + seller cooldown!)
        trade.mutate(b, key(), 2, adVer(2), WITHDRAW, offerOf(2, b))
        verify("EXISTS(SELECT FROM ad WHERE id=2 AND state_id=3)")
        trade.mutate(c, key(), 2, adVer(2), WITHDRAW, offerOf(2, c))
        verify("NOT EXISTS(SELECT FROM ad WHERE id=2) AND (SELECT NOT is_locked AND sale_available_at='${time + rules.cooldown}' FROM user_card WHERE id=101)")

        // Advance to decision_at (+3600s) and sweep!
        time = start.plusSeconds(3600)
        runBlocking { deadlines.sweep() }

        // Trade 1: sole remaining validated offer (b, card 140) is AUTO-ACCEPTED!
        verify("""NOT EXISTS(SELECT FROM ad WHERE id=1)
            AND (SELECT user_id='$b' AND NOT is_locked AND sale_available_at='${time + rules.cooldown}' FROM user_card WHERE id=100)
            AND (SELECT user_id='$a' AND NOT is_locked AND sale_available_at='${time + rules.cooldown}' FROM user_card WHERE id=140)
            AND (SELECT count(*)=0 FROM auction_sale)""")
        // Trade 5: 2 validated offers still present at decision_at -> ALL rejected, seller cooldown applied, b & c unlocked without new cooldown!
        verify("""NOT EXISTS(SELECT FROM ad WHERE id=5)
            AND (SELECT user_id='$a' AND NOT is_locked AND sale_available_at='${time + rules.cooldown}' FROM user_card WHERE id=104)
            AND (SELECT user_id='$b' AND NOT is_locked AND sale_available_at IS NULL FROM user_card WHERE id=143)
            AND (SELECT user_id='$c' AND NOT is_locked AND sale_available_at IS NULL FROM user_card WHERE id=32)""")
    }

    // Lot 08: Real dual-session Chrome -> Ktor -> PostgreSQL integration (Parcours 1 create/edit/validate/accept + Parcours 2 decision 2->1->auto-accept + SQL assertions)
    @Test fun lot08TradeBrowser() = navTest {
        val frontend = System.getenv("MARKET_BROWSER_FRONTEND")
        org.junit.Assume.assumeTrue("Local Chrome Lot 08 integration", frontend != null)

        sql("""
            INSERT INTO technique(id, name, description, power, element_id, type_id, mastery_id)
                VALUES (2, 'Main Magique', '', 98, 1, 1, 1) ON CONFLICT (id) DO NOTHING;
            INSERT INTO player_technique(player_id, technique_id) VALUES (2, 1), (2, 2);
            UPDATE player_card SET image_url='/images/inz-tcg/cards/le_roi_des_gardiens_fullart.png' WHERE id=101;
            UPDATE player_card SET image_url='/images/inz-tcg/cards/l_attaquant_de_feu_fullart.jpg' WHERE id=102;
            UPDATE player_card SET image_url='/images/inz-tcg/cards/le_capitaine_fullart.jpg' WHERE id=103;
            UPDATE player_card SET image_url='/images/inz-tcg/cards/meneur_de_genie_fullart.jpg' WHERE id=104;
            UPDATE player_card SET image_url='/images/inz-tcg/cards/l_ouragan_fullart.jpg' WHERE id=105;
            UPDATE player_card SET image_url='/images/inz-tcg/cards/le_roi_des_gardiens_fullart.png' WHERE id NOT IN (101,102,103,104,105);

            -- Fixed starting balances (asserted unchanged after trades: zero gold movement!)
            UPDATE user_data SET gold=5000, locked_gold=0 WHERE user_id='$a';
            UPDATE user_data SET gold=8000, locked_gold=0 WHERE user_id='$b';
            UPDATE user_data SET gold=6000, locked_gold=0 WHERE user_id='$c';
            UPDATE user_data SET gold=4000, locked_gold=0 WHERE user_id='$d';

            -- Seller a cards for Trade 1 (100, 101, 102) and Trade 2 (103)
            UPDATE user_card SET user_id='$a', player_card_id=101, matches_played=7,
                is_foil=true, is_prismatic=false, is_full_art=true, is_upgraded=true, is_maxed=false, is_favorite=true
                WHERE id=100;
            UPDATE user_card SET user_id='$a', player_card_id=102, matches_played=2,
                is_foil=false, is_prismatic=true, is_full_art=false, is_upgraded=false, is_maxed=false, is_favorite=false
                WHERE id=101;
            UPDATE user_card SET user_id='$a', player_card_id=103, matches_played=4,
                is_foil=true, is_prismatic=false, is_full_art=false, is_upgraded=false, is_maxed=true, is_favorite=false
                WHERE id=102;
            UPDATE user_card SET user_id='$a', player_card_id=102, matches_played=1,
                is_foil=true, is_prismatic=false, is_full_art=false, is_upgraded=true, is_maxed=false, is_favorite=false
                WHERE id=103;
            INSERT INTO technique_learnt(user_card_id, technique_id, mastery_level, mastery_progress)
                VALUES (100, 1, 2, 3), (100, 2, 1, 4) ON CONFLICT DO NOTHING;
            INSERT INTO lineup(id, title, is_valid, user_id) VALUES (5, 'Equipe Trade Seller', true, '$a');
            INSERT INTO lineup_player(lineup_id, card_id, coordinates_id) VALUES (5, 100, 1);

            -- Offerer 1 (b): clean known inventory of 5 cards across models 101, 102, 103
            DELETE FROM technique_learnt WHERE user_card_id IN (SELECT id FROM user_card WHERE user_id='$b' AND id NOT IN (140,141,142,143,144));
            DELETE FROM user_card WHERE user_id='$b' AND id NOT IN (140,141,142,143,144);
            -- 140: model 101, in resale cooldown (+24h) -> MUST BE ELIGIBLE for trade offer!
            UPDATE user_card SET player_card_id=101, is_locked=false, sale_available_at='${start.plusSeconds(86400)}', is_foil=true, is_upgraded=true WHERE id=140;
            -- 141: model 101, previously owned by Seller a -> MUST BE INCOMPATIBLE!
            UPDATE user_card SET player_card_id=101, is_locked=false, sale_available_at=NULL WHERE id=141;
            INSERT INTO user_card_owner(user_card_id, user_id, acquired_at) VALUES (141, '$a', '${start.minusSeconds(3600)}') ON CONFLICT DO NOTHING;
            -- 142: model 101, locked -> MUST BE LOCKED!
            UPDATE user_card SET player_card_id=101, is_locked=true, sale_available_at=NULL WHERE id=142;
            -- 143: model 102, free -> added during EDIT!
            UPDATE user_card SET player_card_id=102, is_locked=false, sale_available_at=NULL, is_prismatic=true WHERE id=143;
            -- 144: model 103, free -> used for Trade 2!
            UPDATE user_card SET player_card_id=103, is_locked=false, sale_available_at=NULL, is_full_art=true WHERE id=144;
        """)

        // Trade 1: Seller a publishes 3 cards [100, 101, 102] with wishes qty=1 and qty=2
        trade.publish(a, key(), listOf(100L, 101L, 102L), 60, anonymous = false,
            wishes = listOf(Wish(102L, 1L, foil = true), Wish(103L, 2L, prismatic = true)))
        // Trade 2: Seller a publishes 1 card [103], 30m duration
        trade.publish(a, key(), listOf(103L), 30, anonymous = false)

        val algorithm = Algorithm.HMAC256(UUID.randomUUID().toString())
        val server = embeddedServer(Netty, host = "127.0.0.1", port = 0) {
            install(ContentNegotiation) { json() }
            install(Authentication) {
                jwt("auth-jwt") {
                    verifier(JWT.require(algorithm).build())
                    validate { JWTPrincipal(it.payload) }
                }
            }
            routing {
                authenticate("auth-jwt") {
                    auctionRoutes(engine, auctionDetail)
                    tradeRoutes(trade, tradeDetail)
                    marketQueryRoutes(query)
                    inazumaUserRoutes(userService)
                }
                post("/test-control/clock") {
                    val body = Json.parseToJsonElement(call.receiveText()).jsonObject
                    val offsetSec = body["offsetSeconds"]!!.jsonPrimitive.long
                    val doSweep = body["sweep"]?.jsonPrimitive?.booleanOrNull ?: false
                    time = start.plusSeconds(offsetSec)
                    if (doSweep) runBlocking { deadlines.sweep() }
                    call.respond(buildJsonObject {
                        put("serverTime", time.toString())
                        put("swept", doSweep)
                    })
                }
            }
        }.start(wait = false)

        try {
            val port = runBlocking { server.resolvedConnectors().single().port }
            val client = HttpClient.newHttpClient()
            val nodeBin = System.getenv("MARKET_NODE_BIN") ?: "node"
            val builder = ProcessBuilder(nodeBin, "tests/trade.browser.mjs").directory(java.io.File(frontend))
            builder.environment()["MARKET_KTOR_PORT"] = port.toString()
            val child = builder.redirectErrorStream(true).start()
            child.outputStream.bufferedWriter().use {
                it.write(JWT.create().withSubject(a.toString()).sign(algorithm))
                it.newLine()
                it.write(JWT.create().withSubject(b.toString()).sign(algorithm))
                it.newLine()
                it.write(JWT.create().withSubject(c.toString()).sign(algorithm))
                it.newLine()
                it.write(JWT.create().withSubject(d.toString()).sign(algorithm))
                it.newLine()
                it.write(a.toString())
                it.newLine()
                it.write(b.toString())
                it.newLine()
                it.write(c.toString())
                it.newLine()
                it.write(d.toString())
            }
            val log = child.inputStream.bufferedReader().readText()
            println(log)
            assertEquals(0, child.waitFor(), log)
            assertTrue("Lot 08 Ktor dual-session trade browser checks passed" in log)

            // Final PostgreSQL assertions for BOTH integrated trade journeys:
            // 1) Both trades closed and physically deleted; zero auction_sale rows; zero gold changes!
            verify("NOT EXISTS(SELECT FROM ad WHERE id IN (1, 2))")
            verify("(SELECT count(*)=0 FROM auction_sale)")
            verify("(SELECT gold=5000 AND locked_gold=0 FROM user_data WHERE user_id='$a')")
            verify("(SELECT gold=8000 AND locked_gold=0 FROM user_data WHERE user_id='$b')")
            verify("(SELECT gold=6000 AND locked_gold=0 FROM user_data WHERE user_id='$c')")
            verify("(SELECT gold=4000 AND locked_gold=0 FROM user_data WHERE user_id='$d')")

            // 2) Trade 1 atomic transfer: [100,101,102] -> b, [140,143] -> a; locks released; cooldowns on BOTH sides;
            //    matches_played=7, techniques preserved, favorite reset, lineup 5 detached & invalidated, owner history recorded!
            verify("""(SELECT count(*)=3 FROM user_card WHERE id IN (100,101,102)
                    AND user_id='$b' AND NOT is_locked AND NOT is_favorite AND sale_available_at IS NOT NULL)
                AND (SELECT matches_played=7 FROM user_card WHERE id=100)
                AND (SELECT count(*)=2 FROM technique_learnt WHERE user_card_id=100)
                AND NOT EXISTS(SELECT FROM lineup_player WHERE lineup_id=5 AND card_id=100)
                AND (SELECT NOT is_valid FROM lineup WHERE id=5)
                AND (SELECT count(*)=2 FROM user_card_owner WHERE user_card_id=100 AND user_id IN ('$a','$b'))
                AND (SELECT count(*)=2 FROM user_card WHERE id IN (140,143)
                    AND user_id='$a' AND NOT is_locked AND NOT is_favorite AND sale_available_at IS NOT NULL)""")

            // 3) Trade 2 auto-accepted at decision_at: [103] -> b, [144] -> a; cooldowns on BOTH sides;
            //    Gamma's rejected card 30 & Delta's rejected card 40 remain unlocked with NO new cooldown!
            verify("""(SELECT user_id='$b' AND NOT is_locked AND sale_available_at IS NOT NULL FROM user_card WHERE id=103)
                AND (SELECT user_id='$a' AND NOT is_locked AND sale_available_at IS NOT NULL FROM user_card WHERE id=144)
                AND (SELECT user_id='$c' AND NOT is_locked AND sale_available_at IS NULL FROM user_card WHERE id=30)
                AND (SELECT user_id='$d' AND NOT is_locked AND sale_available_at IS NULL FROM user_card WHERE id=40)""")

            // 4) Return of card 100 back to previous owner a MUST be refused!
            trade.publish(a, key(), listOf(105L), 30) // ad id=3
            val ad3Ver = createStatement().use { st ->
                st.executeQuery("SELECT version FROM ad WHERE id=3").use { assertTrue(it.next()); it.getLong(1) }
            }
            rejected("unavailable") { trade.mutate(b, key(), 3, ad3Ver, CREATE, lot = listOf(100L)) }

            // 5) Direct HTTP access to closed trades 1 & 2 returns 404
            http(port, algorithm, client, a, "trades/1", expectedStatus = 404)
            http(port, algorithm, client, b, "trades/2", expectedStatus = 404)
        } finally {
            server.stop(0, 2000)
        }
    }
}
