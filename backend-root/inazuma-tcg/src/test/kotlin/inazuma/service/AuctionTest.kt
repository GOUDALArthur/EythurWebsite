package com.example.inazuma.service

import com.example.inazuma.controller.auctionRoutes
import com.example.inazuma.database.InazumaDatabaseFactory
import com.example.inazuma.repository.*
import com.zaxxer.hikari.HikariDataSource
import com.zaxxer.hikari.metrics.IMetricsTracker
import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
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
import java.io.File
import java.net.URI
import java.net.http.*
import java.sql.Connection
import java.time.Instant
import java.util.UUID
import java.util.concurrent.*
import kotlin.test.*

internal class AuctionTest : MarketScenario() {
    @Test fun r1Overflow() = scenario {
        sql("UPDATE user_data SET gold=1 WHERE user_id='$a'; UPDATE user_data SET gold=${Long.MAX_VALUE} WHERE user_id='$b'")
        publish()
        bid(c, amount=90)
        time = start.plusSeconds(1799)
        val attempt = runCatching { bid(version=2, amount=Long.MAX_VALUE) }
        if (attempt.isSuccess) {
            time = start.plusSeconds(1900)
            repeat(2) { assertFailsWith<ArithmeticException> { deadlines.wake(1) } }
            verify("EXISTS(SELECT FROM ad) AND NOT EXISTS(SELECT FROM auction_sale)")
            fail("Unpayable bid admitted, two failed settlements")
        }
        assertEquals("unavailable", (attempt.exceptionOrNull() as MarketConflict).code)
        verify("""(SELECT version=2 AND end_at='${start.plusSeconds(1800)}' FROM ad)
            AND (SELECT current_price=90 FROM ad_auction) AND (SELECT count(*)=1 FROM bid)
            AND (SELECT locked_gold=90 FROM user_data WHERE user_id='$c') AND NOT EXISTS(SELECT FROM market_notification)""")
    }

    @Test fun r1Aggregate() = scenario {
        sql("UPDATE user_data SET gold=${Long.MAX_VALUE-200} WHERE user_id='$a'")
        publish(reserve=200,auto=false)
        publish(11)
        bid(amount=90)
        bid(c,1,2,100)
        bid(b,2,1,100)
        rejected("unavailable") { bid(d,2,2,105) }
        time = start.plusSeconds(1800)
        deadlines.wake(1)
        deadlines.wake(2)
        rejected("unavailable") { marketWrite { owners(listOf(a)); adjust(users.findByIdForUpdate(a)!!,1,false,true) } }
        decide(AuctionAction.ACCEPT,4)
        verify("(SELECT gold=${Long.MAX_VALUE} FROM user_data WHERE user_id='$a') AND (SELECT count(*)=2 FROM auction_sale)")
    }

    @Test fun r1Credit() = scenario {
        sql("UPDATE user_data SET gold=${Long.MAX_VALUE-100} WHERE user_id='$a'")
        publish()
        bid(amount=100)
        rejected("unavailable") { marketWrite { owners(listOf(a)); adjust(users.findByIdForUpdate(a)!!,Long.MAX_VALUE,true,true) } }
        val shop = BoosterService(BoosterRepository(), PlayerCardRepository(), TechniqueCardRepository(),
            UserCardRepository(), InventoryTechniqueService(InventoryTechniqueRepository()), users,
            object : kotlin.random.Random() { override fun nextBits(bitCount: Int) = 0 })
        rejected("unavailable") { shop.openBooster(a,1) }
        verify("(SELECT gold=${Long.MAX_VALUE-100} AND token=71 FROM user_data WHERE user_id='$a')")
    }

    @Test fun r1ConcurrentCredit() = scenario {
        sql("UPDATE user_data SET gold=${Long.MAX_VALUE-100} WHERE user_id='$a'")
        publish()
        val conflicts = ConcurrentLinkedQueue<String>()
        fun tryWrite(task: () -> Unit) {
            try { task() } catch (e: MarketConflict) { conflicts.add(e.code) }
        }
        race({ tryWrite { bid(amount=100) } }, {
            tryWrite { marketWrite { owners(listOf(a)); adjust(users.findByIdForUpdate(a)!!,1,false,true) } }
        })
        assertEquals("unavailable",conflicts.single())
        time = start.plusSeconds(1800)
        deadlines.wake(1)
        verify("""NOT EXISTS(TABLE ad) AND (SELECT gold=${Long.MAX_VALUE-99}+
            CASE WHEN EXISTS(TABLE auction_sale) THEN 99 ELSE 0 END FROM user_data WHERE user_id='$a')""")
    }

    @Test fun r2() = scenario {
        val worker = smallWorker()
        publish()
        bid(amount=90)
        publish(11)
        blockFirst()
        time = start.plusSeconds(1800)
        runBlocking { repeat(2) { worker.sweep() } }
        verify("(SELECT array_agg(id)=ARRAY[1::bigint] FROM ad) AND NOT EXISTS(SELECT FROM auction_sale)")
        sql("DROP TRIGGER block_first ON ad; REVOKE DELETE ON market_command FROM service_role")
        runBlocking { repeat(2) { worker.sweep() } }
        verify("NOT EXISTS(SELECT FROM ad) AND (SELECT count(*)=1 FROM auction_sale)")
    }

    @Test fun r3() = scenario {
        engine.publish(a,key(),request(auto=false).copy(beginAt=start.plusSeconds(60)))
        time = start.plusSeconds(60)
        assertEquals(JsonPrimitive("ACTIVE"),detail.read(1,c)["state"])
        bid(version=2)
        val across = AuctionDetail(rules, deadlines,{ time = start.plusSeconds(1860); emptyMap() },clock)
        assertEquals(JsonPrimitive("AWAITING_DECISION"),across.read(1,b)["state"])
        rejected("missing_ad") { detail.read(1,c) }
        assertEquals(JsonPrimitive(true),detail.read(1,a)["canDecide"])
    }

    @Test fun e01() = scenario {
        val later = request(11).copy(beginAt = start.plusSeconds(43200), durationMinutes = 720)
        for (invalid in listOf(later.copy(durationMinutes=721), request().copy(durationMinutes=29),
                later.copy(beginAt=start.plusSeconds(43260)), later.copy(beginAt=start.plusSeconds(61))))
            rejected("invalid_schedule") { engine.publish(a,key(),invalid) }
        for (lot in listOf(emptyList(), listOf(10L,11L)))
            rejected("invalid_lot") { engine.publish(a,key(),request().copy(cards=lot)) }
        rejected("invalid_price") { publish(reserve=4) }
        rejected("unavailable") { publish(14) }
        rejected("unavailable") { publish(21) }
        sql("UPDATE user_card SET sale_available_at='$start'::timestamptz+interval '1 second' WHERE id=12")
        rejected("unavailable") { publish(12) }
        publish()
        rejected("card_engaged") { publish() }
        engine.publish(a,key(),later)
        verify("""(SELECT count(*)=2 AND bool_and(version=1 AND decision_at IS NULL AND current_price IS NULL
            AND auto_reject) FROM ad JOIN ad_auction ON ad_id=id)
            AND EXISTS(SELECT FROM ad WHERE state_id=2 AND begin_at='$start' AND end_at='${start.plusSeconds(1800)}')
            AND EXISTS(SELECT FROM ad WHERE state_id=1 AND begin_at='${later.beginAt}' AND end_at='${start.plusSeconds(86400)}')""")
    }

    @Test fun e02() = scenario {
        sql("""BEGIN; INSERT INTO ad(id,user_id,state_id,begin_at,end_at,is_anonymous)
            VALUES(50,'$b',2,'$start','${start.plusSeconds(3600)}',false);
            INSERT INTO ad_trade VALUES(50); INSERT INTO to_sell VALUES(50,21);
            UPDATE user_card SET is_locked=true WHERE id=21;
            INSERT INTO trade_offer(id,ad_id,user_id,state_id,is_anonymous)
            VALUES(1,50,'$a',1,false),(2,50,'$a',3,false);
            INSERT INTO to_form VALUES(1,10),(1,11),(2,10); COMMIT""")
        for (card in 10L..11) engine.publish(a,key(),request(card).copy(beginAt=start.plusSeconds(60)))
        verify("""(SELECT is_locked FROM user_card WHERE id=10) AND NOT EXISTS(SELECT FROM trade_offer WHERE id=1)
            AND NOT EXISTS(SELECT FROM to_form WHERE trade_offer_id=1)
            AND EXISTS(SELECT FROM trade_offer WHERE id=2 AND state_id=3)""")
        assertEquals(JsonPrimitive(false),detail.read(1,c)["canBid"])
        rejected("closed") { bid() }
        time = start.plusSeconds(60)
        assertTrue(deadlines.wake(1))
        bid(version=2)
        time = start.plusSeconds(99)
        assertTrue(deadlines.wake(2))
        verify("(SELECT state_id=2 AND version=2 FROM ad WHERE id=2)")
    }

    @Test fun e03() = scenario {
        engine.publish(a,key(),request().copy(startingPrice=99,reservePrice=99))
        val before = detail.read(1,a)
        assertEquals(JsonNull,before["currentPrice"])
        assertEquals(JsonPrimitive(true),before["canCancel"])
        assertEquals(JsonPrimitive(false),before["reserveReached"])
        rejected("low_bid") { bid(amount=98) }
        bid(amount=99)
        assertEquals(JsonPrimitive("104"),detail.read(1,c)["minimum"])
        rejected("low_bid") { bid(c,1,2,103) }
        bid(c,1,2,150)
        assertEquals(JsonPrimitive("158"),detail.read(1,b)["minimum"])
        sql("UPDATE user_data SET gold=0 WHERE user_id='$a'; UPDATE user_data SET gold=${Long.MAX_VALUE} WHERE user_id='$b'")
        bid(b,1,3,Long.MAX_VALUE)
        val max = detail.read(1,c)
        assertEquals(JsonNull,max["minimum"])
        assertEquals(JsonPrimitive(Long.MAX_VALUE.toString()),max["currentPrice"])
        rejected("price_limit") { bid(c,1,4,Long.MAX_VALUE) }
        time = start.plusSeconds(1800)
        deadlines.wake(1)
        verify("(SELECT price=${Long.MAX_VALUE} FROM auction_sale)")
    }

    @Test fun e04() = scenario {
        sql("INSERT INTO user_card_owner VALUES(10,'$d','2025-01-01')")
        publish()
        for (user in listOf(a,d)) rejected("ineligible") { bid(user) }
        bid(anonymous=true)
        rejected("ineligible") { bid(version=2,amount=50) }
        bid(c,1,2,40)
        bid(b,1,3,50)
        verify("(SELECT count(*)=2 AND bool_and(is_anonymous) FROM bid WHERE user_id='$b')")
        assertEquals(listOf(true,false,true),detail.read(1,b)["bids"]!!.jsonArray.map { it.jsonObject["isMine"]!!.jsonPrimitive.boolean })
    }

    @Test fun e05() = scenario {
        sql("UPDATE user_data SET gold=100 WHERE user_id='$b'")
        for (card in 10L..12) publish(card)
        bid()
        bid(id=2,amount=40)
        rejected("insufficient_gold") { bid(id=3,amount=31) }
        balances()
        bid(c,1,2,50)
        verify("""(SELECT (gold,locked_gold)=(100,40) FROM user_data WHERE user_id='$b') AND
            (SELECT (gold,locked_gold)=(1000,50) FROM user_data WHERE user_id='$c') AND
            (SELECT (gold,locked_gold)=(100,0) FROM user_data WHERE user_id='$a')""")
    }

    @Test fun e06() = scenario {
        sql("UPDATE user_data SET gold=100 WHERE user_id='$b'")
        publish()
        publish(11)
        val conflicts = ConcurrentLinkedQueue<String>()
        fun trySpend(action: () -> Unit) {
            try { action() } catch (e: MarketConflict) { conflicts.add(e.code) }
        }
        val shop = BoosterService(BoosterRepository(), PlayerCardRepository(), TechniqueCardRepository(),
            UserCardRepository(), InventoryTechniqueService(InventoryTechniqueRepository()), users,
            object : kotlin.random.Random() { override fun nextBits(bitCount: Int) = 0 })
        race({ trySpend { bid(amount=45) } }, { trySpend { bid(id=2,amount=45) } }, {
            val result = shop.openBooster(b,1)
            if (result.success) assertEquals(119L,result.newGoldBalance)
        })
        assertTrue(conflicts.isEmpty())
        verify("""(SELECT (gold,locked_gold,token) IN ((119,90,1),(100,90,0)) FROM user_data WHERE user_id='$b')
            AND (SELECT gold=100 FROM user_data WHERE user_id='$a')""")
        publish(12)
        race({ trySpend { bid(c,3,1,35) } }, { trySpend { bid(d,3,1,70) } })
        assertEquals("version_changed",conflicts.single())
        verify("(SELECT count(*)=1 FROM bid WHERE auction_id=3) AND (SELECT version=2 FROM ad WHERE id=3)")
    }

    @Test fun e07() = scenario {
        publish()
        val end = start.plusSeconds(1800)
        time = end.minusSeconds(60)
        bid()
        verify("(SELECT end_at='$end' FROM ad)")
        val op = key()
        race({ bid(c,1,2,40,operation=op) }, { deadlines.wake(1) }, beforeRelease={ time=end.minusSeconds(20) })
        time = end
        assertFalse(deadlines.wake(1))
        bid(c,1,2,40,operation=op)
        rejected("low_bid") { bid(b,1,3,41) }
        verify("""(SELECT end_at='${end.plusSeconds(40)}' AND version=3 FROM ad)
            AND (SELECT created_at='${end.minusSeconds(20)}' FROM bid WHERE amount=40)""")
        time = end.plusSeconds(25)
        bid(b,1,3,50)
        time = end.plusSeconds(85)
        verify("(SELECT end_at='$time' AND version=4 FROM ad) AND (SELECT count(*)=3 FROM bid)")
        rejected("missing_ad") { bid(c,1,4,60) }
        verify("NOT EXISTS(TABLE ad) AND NOT EXISTS(TABLE auction_sale)")
    }

    @Test fun e08() = scenario {
        val events = CopyOnWriteArrayList<Invalidation>()
        val listener: (Invalidation) -> Unit = { events.add(it) }
        MarketEvents.listeners.add(listener)
        try {
            engine.publish(a,key(),request().copy(beginAt=start.plusSeconds(60)))
            decide(AuctionAction.CANCEL,1)
            publish(11,5)
            decide(AuctionAction.CANCEL,1,2)
            publish(12)
            sql("INSERT INTO favorite_ad VALUES('$c',3); UPDATE user_card SET is_favorite=true WHERE id=12")
            bid(id=3)
            bid(c,3,2,40)
            decide(AuctionAction.CANCEL,3,3)
            verify("""NOT EXISTS(TABLE ad) AND NOT EXISTS(TABLE favorite_ad) AND NOT EXISTS(TABLE market_notification)
                AND (SELECT is_favorite FROM user_card WHERE id=12)
                AND (SELECT bool_and(NOT is_locked AND sale_available_at='${start+rules.cooldown}') FROM user_card WHERE id BETWEEN 10 AND 12)
                AND (SELECT bool_and(gold=1000 AND locked_gold=0) FROM user_data WHERE user_id IN ('$b','$c'))""")
            assertEquals(setOf(b,c),events.filter { it.topic=="cancelled" }.map { it.recipient }.toSet())
            publish(13)
            val lost = ConcurrentLinkedQueue<String>()
            fun attempt(task: () -> Unit) {
                try { task() } catch (e: MarketConflict) { lost.add(e.code) }
            }
            race({ attempt { bid(id=4,amount=90) } }, { attempt { decide(AuctionAction.CANCEL,1,4) } })
            when (lost.single()) {
                "version_changed" -> rejected("cannot_cancel") { decide(AuctionAction.CANCEL,2,4) }
                "missing_ad" -> verify("NOT EXISTS(TABLE ad) AND NOT EXISTS(TABLE bid)")
                else -> fail()
            }
        } finally { MarketEvents.listeners.remove(listener) }
    }

    @Test fun e09() = scenario {
        for (card in 10L..13) publish(card)
        bid(id=2,amount=90)
        bid(c,3,1,101)
        bid(d,4,1,89)
        rejected("cannot_cancel") { decide(AuctionAction.CANCEL,2,2) }
        time = start.plusSeconds(1799)
        runBlocking { deadlines.sweep() }
        verify("(SELECT count(*)=4 FROM ad) AND NOT EXISTS(TABLE auction_sale)")
        time = time.plusSeconds(1)
        runBlocking { deadlines.sweep() }
        verify("""NOT EXISTS(TABLE ad) AND (SELECT array_agg(price ORDER BY price)=ARRAY[90,101]::bigint[] FROM auction_sale)
            AND (SELECT gold=291 FROM user_data WHERE user_id='$a')
            AND (SELECT bool_and(NOT is_locked AND sale_available_at='${time+rules.cooldown}' AND user_id='$a')
                FROM user_card WHERE id IN (10,13))""")
        assertEquals(2,notices.pending(a).count { it.type==Outcome.AUCTION_UNSOLD })
        assertEquals(2,notices.pending(a).count { it.type==Outcome.AUCTION_SOLD })
        assertEquals(Outcome.AUCTION_UNSOLD,notices.pending(d).single().type)
        for (actor in listOf(b,c)) assertEquals(Outcome.AUCTION_WON,notices.pending(actor).single().type)
    }

    @Test fun e10() = scenario {
        for (card in 10L..12) publish(card,auto=false)
        engine.publish(a,key(),request(13,auto=false).copy(durationMinutes=1440))
        time = start.plusSeconds(1780)
        for (id in 1L..3) bid(id=id)
        time = start.plusSeconds(1840)
        runBlocking { deadlines.sweep() }
        verify("""(SELECT count(*)=3 FROM ad WHERE state_id=3 AND decision_at='${start.plusSeconds(3680)}')
            AND (SELECT locked_gold=90 FROM user_data WHERE user_id='$b')
            AND (SELECT bool_and(is_locked) FROM user_card WHERE id BETWEEN 10 AND 12)""")
        assertEquals(JsonPrimitive("Vendeur"),AuctionDetail(rules, deadlines,{ ids ->
            assertEquals(setOf(a,b),ids)
            mapOf(a to "Vendeur")
        },clock).read(1,b)["sellerName"])
        assertFalse("username" in detail.read(1,b)["bids"]!!.jsonArray.first().jsonObject)
        assertFalse("reservePrice" in detail.read(1,b))
        assertEquals(JsonPrimitive("90"),detail.read(1,a)["reservePrice"])
        rejected("missing_ad") { detail.read(1,c) }
        rejected("missing_ad") { bid(c,1,3,40) }
        rejected("closed") { bid(b,1,3,40) }
        rejected("forbidden") { engine.decide(b,key(),1,3,AuctionAction.ACCEPT) }
        rejected("cannot_cancel") { decide(AuctionAction.CANCEL,3) }
        decide(AuctionAction.ACCEPT,3)
        decide(AuctionAction.REJECT,3,2)
        time = start.plusSeconds(3680)
        rejected("missing_ad") { decide(AuctionAction.ACCEPT,3,3) }
        verify("""(SELECT count(*)=1 FROM auction_sale) AND (SELECT count(*)=1 FROM ad)
            AND (SELECT (gold,locked_gold)=(970,0) FROM user_data WHERE user_id='$b')""")
        time = start.plusSeconds(86399)
        bid(id=4)
        time = time.plusSeconds(60)
        deadlines.wake(4)
        verify("(SELECT end_at='$time' AND decision_at='${time.plusSeconds(7200)}' FROM ad)")
    }

    @Test fun e11() = scenario {
        sql("UPDATE user_card SET is_favorite=true WHERE id IN (10,11)")
        publish(reserve=30)
        publish(11,auto=false)
        bid()
        bid(c,2,1,40)
        time = start.plusSeconds(1800)
        runBlocking { deadlines.sweep() }
        decide(AuctionAction.ACCEPT,3,2)
        verify("""NOT EXISTS(TABLE ad) AND NOT EXISTS(TABLE bid)
            AND (SELECT count(*)=2 AND bool_and(player_card_id=5000000001 AND sold_at='$time' AND
                is_prismatic=(price=30) AND NOT is_foil AND NOT is_full_art AND is_upgraded AND NOT is_maxed) FROM auction_sale)
            AND (SELECT count(*)=4 AND count(DISTINCT event_id)=2 FROM market_notification)
            AND (SELECT bool_and(matches_played=8 AND NOT is_favorite AND NOT is_locked AND obtained_at='$time'
                AND sale_available_at='${time+rules.cooldown}') FROM user_card WHERE id IN (10,11))
            AND (SELECT count(*)=4 FROM user_card_owner WHERE user_card_id IN (10,11))
            AND (SELECT user_id='$b' FROM user_card WHERE id=10) AND (SELECT user_id='$c' FROM user_card WHERE id=11)
            AND (SELECT sum(mastery_progress)=42 FROM technique_learnt WHERE user_card_id IN (10,11))
            AND NOT EXISTS(SELECT FROM lineup_player WHERE card_id IN (10,11))
            AND (SELECT bool_and(NOT is_valid) FROM lineup WHERE id IN (1,2))
            AND (SELECT gold=170 FROM user_data WHERE user_id='$a') AND (SELECT gold=970 FROM user_data WHERE user_id='$b')
            AND (SELECT gold=960 FROM user_data WHERE user_id='$c')""")
        for ((actor,amount) in listOf(b to "30",c to "40")) {
            val won = notices.pending(actor).single()
            assertEquals(Outcome.AUCTION_WON,won.type)
            assertEquals(JsonPrimitive(amount),won.payload["amount"])
            assertEquals(setOf("models","amount"),won.payload.keys)
        }
    }

    @Test fun e12() = scenario {
        publish(reserve=30)
        publish(11,auto=false)
        bid()
        bid(c,2)
        time = start.plusSeconds(1800)
        sql("""CREATE FUNCTION abort_notice() RETURNS trigger LANGUAGE plpgsql AS
            'BEGIN RAISE EXCEPTION ''after transfer''; END';
            CREATE TRIGGER abort_notice BEFORE INSERT ON market_notification FOR EACH ROW EXECUTE FUNCTION abort_notice()""")
        val listener: (Invalidation) -> Unit = { error("offline") }
        val events = CopyOnWriteArrayList<Invalidation>()
        val observe: (Invalidation) -> Unit = { events.add(it) }
        MarketEvents.listeners.add(observe)
        try {
            assertContains(assertFailsWith<java.sql.SQLException> { deadlines.wake(1) }.message!!,"after transfer")
            assertTrue(events.isEmpty())
        } finally { MarketEvents.listeners.remove(observe) }
        verify("""NOT EXISTS(TABLE auction_sale) AND NOT EXISTS(TABLE market_notification)
            AND (SELECT user_id='$a' AND is_locked FROM user_card WHERE id=10)
            AND (SELECT count(*)=2 FROM lineup_player WHERE card_id=10)
            AND (SELECT (gold,locked_gold)=(1000,30) FROM user_data WHERE user_id='$b')
            AND (SELECT gold=100 FROM user_data WHERE user_id='$a')""")
        sql("DROP TRIGGER abort_notice ON market_notification")
        val restarted = MarketDeadlines(rules,notices,clock)
        AuctionService(rules,users,restarted,notices,commands,clock)
        MarketEvents.listeners.add(listener)
        try {
            race({ deadlines.wake(1) }, { restarted.wake(1) })
        } finally { MarketEvents.listeners.remove(listener) }
        time = start.plusSeconds(4000)
        runBlocking { restarted.sweep() }
        assertFalse(deadlines.wake(1))
        verify("""NOT EXISTS(TABLE ad) AND (SELECT count(*)=1 FROM auction_sale)
            AND (SELECT gold=130 FROM user_data WHERE user_id='$a')
            AND (SELECT gold=970 FROM user_data WHERE user_id='$b')
            AND (SELECT user_id='$b' FROM user_card WHERE id=10)
            AND (SELECT user_id='$a' AND NOT is_locked FROM user_card WHERE id=11)
            AND (SELECT count(*)=4 FROM market_notification)""")
    }

    @Test fun e13() = scenario {
        val publication = key()
        val ack = buildJsonObject { put("ok",true) }
        val request = request(auto=false)
        race({ engine.publish(a,publication,request) }, { engine.publish(a,publication,request) })
        assertEquals(ack,engine.publish(a,publication,request))
        rejected("command_conflict") { engine.publish(a,publication,request.copy(reservePrice=91)) }
        time = start.plusSeconds(1790)
        val operation = key()
        race({ bid(operation=operation) }, { bid(operation=operation) })
        time = time.plusSeconds(20)
        assertEquals(ack,bid(operation=operation))
        verify("(SELECT count(*)=1 FROM bid) AND (SELECT version=2 AND end_at='${start.plusSeconds(1850)}' FROM ad)")
        time = start.plusSeconds(1850)
        deadlines.wake(1)
        val close = key()
        repeat(2) { assertEquals(ack,decide(AuctionAction.ACCEPT,3,operation=close)) }
        assertEquals(ack,bid(operation=operation))
        assertEquals(ack,engine.publish(a,publication,request))
        rejected("command_conflict") { decide(AuctionAction.REJECT,3,operation=close) }
        rejected("missing_ad") { engine.decide(c,close,1,3,AuctionAction.ACCEPT) }
        time += rules.validity
        notices.purge()
        rejected("expired_command") { decide(AuctionAction.ACCEPT,3,operation=close) }
        verify("""NOT EXISTS(TABLE market_command) AND NOT EXISTS(TABLE ad) AND (SELECT count(*)=1 FROM auction_sale)
            AND (SELECT count(*)=2 FROM market_notification) AND (SELECT gold=130 FROM user_data WHERE user_id='$a')
            AND (SELECT gold=970 FROM user_data WHERE user_id='$b')""")
    }

    @Test fun e14() = scenario {
        val id = 9007199254740993L
        sql("""ALTER TABLE ad ALTER COLUMN id RESTART WITH $id;
            UPDATE user_data SET gold=10000000000000000 WHERE user_id IN ('$b','$c')""")
        val algorithm = Algorithm.HMAC256(UUID.randomUUID().toString())
        val lookups = CopyOnWriteArrayList<Set<UUID>>()
        val projection = AuctionDetail(rules, deadlines, { ids ->
            lookups.add(ids)
            mapOf(a to "SecretSeller", b to "SecretBidder", c to "PublicBidder").filterKeys { it in ids }
        }, clock)
        val server = embeddedServer(Netty, host="127.0.0.1", port=0) {
            install(ContentNegotiation) { json() }
            install(Authentication) {
                jwt("auth-jwt") {
                    verifier(JWT.require(algorithm).build())
                    validate { JWTPrincipal(it.payload) }
                }
            }
            routing { authenticate("auth-jwt") { auctionRoutes(engine,projection) } }
        }.start(wait=false)
        try {
            val port = runBlocking { server.resolvedConnectors().single().port }
            val client = HttpClient.newHttpClient()
            fun http(actor: UUID?, path: String = "auctions/$id", body: String? = null, status: Int = 200): JsonObject {
                val req = HttpRequest.newBuilder(URI("http://127.0.0.1:$port/api/inazuma/market/$path"))
                actor?.let {
                    val token = JWT.create().withSubject(it.toString()).sign(algorithm)
                    req.header("Authorization","Bearer $token")
                }
                if (body != null) req.header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(body))
                val response = client.send(req.build(),HttpResponse.BodyHandlers.ofString())
                val raw = response.body()
                assertEquals(status,response.statusCode(),raw)
                for (secret in listOf(a,b,c,d,"SecretSeller","SecretBidder","userId","obtainedAt","userCardId","Anonyme"))
                    assertFalse(raw.contains(secret.toString()),raw)
                if (actor != a || status != 200) for (secret in listOf("reservePrice","autoReject","9999999999999999"))
                    assertFalse(raw.contains(secret),raw)
                if (status==401) return buildJsonObject {}
                val json = Json.parseToJsonElement(raw).jsonObject
                if (status>=400) assertEquals(setOf("code","error"),json.keys)
                return json
            }
            fun op(actor: UUID) = http(actor,"operations","{}")["operationId"]!!.jsonPrimitive.content
            http(null,status=401)
            val publish = """{"operationId":"${op(a)}","cards":["10"],"startingPrice":"5",
                "durationMinutes":30,"anonymous":true,"autoReject":false}"""
            http(a,"auctions",publish,400)
            val valid = publish.dropLast(1) + ""","reservePrice":"9999999999999999"}"""
            val ack = buildJsonObject { put("ok",true) }
            repeat(2) { assertEquals(ack,http(a,"auctions",valid)) }
            assertEquals(JsonPrimitive("9999999999999999"),http(a)["reservePrice"])
            assertEquals(JsonPrimitive(id.toString()),http(d)["id"])
            val bids = "auctions/$id/bids"
            val first = """{"operationId":"${op(b)}","version":"1","amount":"$id","anonymous":true}"""
            for (value in listOf("1.5","0","-1","1e4","9223372036854775808"))
                http(b,bids,first.replace(id.toString(),value),400)
            http(b,bids,first.replace("\"$id\"","1.5"),400)
            http(b,bids,first.dropLast(1)+""","userId":"$a"}""",400)
            assertEquals(ack,http(b,bids,first))
            assertTrue(http(b)["isLeading"]!!.jsonPrimitive.boolean)
            assertTrue(lookups.isEmpty())
            http(b,bids,first.replace(id.toString(),"6"),409)
            val second = """{"operationId":"${op(c)}","version":"2","amount":"9600000000000000"}"""
            assertEquals(ack,http(c,bids,second))
            val view = http(b)
            println("E14 synthetic=$view")
            assertFalse(view["isLeading"]!!.jsonPrimitive.boolean)
            val entries = view["bids"]!!.jsonArray
            assertEquals(JsonPrimitive("PublicBidder"),entries.first().jsonObject["username"])
            assertEquals(JsonPrimitive(id.toString()),entries.last().jsonObject["amount"])
            assertFalse("username" in entries.last().jsonObject)
            assertFalse("sellerName" in view)
            assertFalse("isFavorite" in view["card"]!!.jsonObject)
            assertEquals(JsonPrimitive(31),view["card"]!!.jsonObject["techniques"]!!.jsonArray.single().jsonObject["masteryProgress"])
            assertTrue(lookups.all { it==setOf(c) })
            val close = """{"operationId":"${op(a)}","version":"4"}"""
            http(d,"auctions/$id/cancel",close.replace("\"4\"","\"3\""),403)
            // Change visibility while resolving a public name, outside all market locks.
            rejected("missing_ad") {
                AuctionDetail(rules, deadlines, {
                    time = start.plusSeconds(1800)
                    assertTrue(deadlines.wake(id))
                    emptyMap()
                },clock).read(id,d)
            }
            val missing = http(d,"auctions/999",status=404)
            for (actor in listOf(b,d)) {
                assertEquals(missing,http(actor,status=404))
                assertEquals(missing,http(actor,"auctions/$id/accept",close,404))
            }
            assertTrue(http(a)["canDecide"]!!.jsonPrimitive.boolean)
            assertTrue(http(c)["isLeading"]!!.jsonPrimitive.boolean)
            http(a,"auctions/$id/accept",close.dropLast(1)+""","amount":"1"}""",400)
            repeat(2) { assertEquals(ack,http(a,"auctions/$id/accept",close)) }
            assertEquals(ack,http(b,bids,first))
            assertEquals(missing,http(c,status=404))
            verify("(SELECT count(*)=1 FROM auction_sale)")
        } finally { server.stop(0,2000) }
    }

    @Test fun e15() = scenario {
        val sellers = listOf(a,b,c)
        val buyers = (5L..10).map { UUID(0,it) }
        buyers.forEach { sql("INSERT INTO user_data(user_id,gold,badge) VALUES('$it',100000,0)") }
        val single = ThreadLocal<Sample>()
        pool.metricsTrackerFactory = com.zaxxer.hikari.metrics.MetricsTrackerFactory { _, _ ->
            object : IMetricsTracker {
                override fun recordConnectionAcquiredNanos(elapsedAcquiredNanos: Long) {
                    single.get()?.apply {
                        acquisitions++
                        poolNs += elapsedAcquiredNanos
                        acquired = System.nanoTime()
                    }
                }
            }
        }
        // First command clock read follows the graph lock and the operation lookup.
        val measured = MarketCommands(rules) {
            single.get()?.apply { if (firstRead == 0L) firstRead = System.nanoTime() }
            time
        }
        val service = AuctionService(rules,users,MarketDeadlines(rules,notices,clock),notices,measured,clock)
        val executor = Executors.newFixedThreadPool(3)
        try {
            for ((modeIndex, mode) in listOf("independent","sameAccount","sameAuction").withIndex()) {
                val first = 1L + modeIndex * 3
                val count = if (mode=="sameAuction") 1 else 3
                repeat(count) { i ->
                    val card = 100 + first + i
                    sql("""INSERT INTO user_card(id,user_id,player_card_id,is_locked,is_favorite)
                        VALUES($card,'${sellers[i]}',5000000001,false,false)""")
                    service.publish(sellers[i],key(),request(card))
                }
                var amount = 5L
                val all = mutableListOf<Sample>()
                var elapsed = 0L
                repeat(40) { round ->
                    val barrier = CyclicBarrier(3)
                    val operations = List(3) { key() }
                    val batch = System.nanoTime()
                    val futures = (0..2).map { i ->
                        executor.submit<Sample> {
                            val sample = Sample()
                            val buyer = buyers[(if (mode=="sameAccount") 0 else i)*2 + round%2]
                            val id = first + i%count
                            barrier.await(5,TimeUnit.SECONDS)
                            single.set(sample)
                            val begin = System.nanoTime()
                            try {
                                service.bid(buyer,operations[i],id,round+1L,amount,false)
                            } catch (e: MarketConflict) {
                                assertEquals("version_changed",e.code)
                                sample.conflict = true
                            } finally {
                                val done = System.nanoTime()
                                sample.total = done-begin
                                sample.afterEntry = done-sample.firstRead
                                single.remove()
                            }
                            sample
                        }
                    }
                    val samples = futures.map { it.get(15,TimeUnit.SECONDS) }
                    val duration = System.nanoTime()-batch
                    assertEquals(3-count,samples.count { it.conflict })
                    if (round>=4) {
                        all.addAll(samples)
                        elapsed += duration
                    }
                    amount = rules.nextPrice(amount)
                }
                assertTrue(all.all { it.acquisitions>0 && it.firstRead>0 })
                fun stats(measure: (Sample) -> Long): String {
                    val sorted = all.map(measure).sorted()
                    return "${(sorted[53]+sorted[54])/2000}/${sorted[102]/1000}"
                }
                println("E15 $mode n=${all.size} conflicts=${all.count { it.conflict }} retries=${all.sumOf { it.acquisitions-1 }} " +
                    "ops/s=${all.size*1e9/elapsed} successes/s=${all.count { !it.conflict }*1e9/elapsed} poolUs=${stats { it.poolNs }} " +
                    "entryUs=${stats { it.firstRead-it.acquired }} afterUs=${stats { it.afterEntry }} totalUs=${stats { it.total }}")
                balances()
                verify("(SELECT count(*)=${40*count} FROM bid WHERE auction_id BETWEEN $first AND ${first+count-1})")
            }
        } finally { executor.shutdownNow() }
    }

    private class Sample {
        var poolNs = 0L
        var acquired = 0L
        var firstRead = 0L
        var total = 0L
        var afterEntry = 0L
        var acquisitions = 0
        var conflict = false
    }
}
