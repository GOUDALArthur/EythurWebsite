package com.example.inazuma.service

import com.example.inazuma.controller.auctionRoutes
import com.example.inazuma.controller.tradeRoutes
import com.example.inazuma.service.TradeAction.*
import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import com.zaxxer.hikari.metrics.IMetricsTracker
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
import java.net.http.*
import java.sql.Connection
import java.util.UUID
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.*

internal class TradeTest : MarketScenario() {
    private val trade = TradeService(rules,deadlines,notices,commands,clock)
    private val view = TradeDetail(rules,deadlines,{ emptyMap() },clock)
    private val end = start.plusSeconds(1800)
    private val fifth = UUID(0,5)
    private val signals = CopyOnWriteArrayList<Invalidation>()

    private fun test(block: Connection.() -> Unit) = scenario {
        sql("""INSERT INTO user_data(user_id,gold,badge) VALUES('$fifth',1000,0);
            INSERT INTO user_card(id,user_id,player_card_id,is_locked,is_favorite)
            SELECT i, CASE WHEN i<40 THEN '$c' WHEN i<50 THEN '$d' WHEN i<60 THEN '$fifth'
                WHEN i<200 THEN '$a' ELSE '$b' END::uuid,5000000001,false,false
            FROM generate_series(30,216)i""")
        val listener: (Invalidation) -> Unit = { signals.add(it) }
        MarketEvents.listeners.add(listener)
        try {
            block()
            verify("""NOT EXISTS(SELECT FROM user_card u WHERE id<>14 AND is_locked IS DISTINCT FROM
                (EXISTS(SELECT FROM to_sell WHERE user_card_id=u.id) OR EXISTS(SELECT FROM to_form f
                JOIN trade_offer o ON o.id=f.trade_offer_id WHERE f.user_card_id=u.id AND o.state_id=2)))""")
        } finally { MarketEvents.listeners.remove(listener) }
    }

    private fun Connection.number(q: String) = createStatement().use { st ->
        st.executeQuery(q).use { assertTrue(it.next(),q); it.getLong(1) }
    }
    private fun Connection.version(id: Long) = number("SELECT version FROM ad WHERE id=$id")
    private fun Connection.target(id: Long, user: UUID) = createStatement().use { st ->
        st.executeQuery("SELECT id,version FROM trade_offer WHERE ad_id=$id AND user_id='$user' AND state_id IN (1,2)").use {
            assertTrue(it.next())
            Target(it.getLong(1),it.getLong(2))
        }
    }
    private fun open(card: Long = 10, minutes: Long = 30) = trade.publish(a,key(),listOf(card),minutes)
    private fun Connection.offer(actor: UUID = b, card: Long = 21, id: Long = 1, lot: List<Long> = listOf(card)) =
        trade.mutate(actor,key(),id,version(id),CREATE,lot=lot)
    private fun Connection.act(action: TradeAction, user: UUID = b, id: Long = 1, lot: List<Long> = emptyList()) =
        trade.mutate(if (action in listOf(EDIT,WITHDRAW)) user else a,key(),id,version(id),action,target(id,user),lot)
    private fun Connection.pair(id: Long = 1, first: Long = 21, second: Long = 30) {
        offer(b,first,id)
        offer(c,second,id)
        act(VALIDATE,b,id)
        act(VALIDATE,c,id)
    }
    private fun Connection.contest(vararg actions: () -> Unit) {
        val outcomes = ConcurrentLinkedQueue<String>()
        race(*actions.map { action -> {
            try { action(); outcomes.add("ok") } catch (e: MarketConflict) { outcomes.add(e.code) }
            Unit
        } }.toTypedArray())
        assertEquals(1,outcomes.count { it == "ok" },outcomes.toString())
    }

    @Test fun t01() = test {
        val later = start.plusSeconds(43200)
        for (lot in listOf(emptyList(),listOf(10L,10L),(100L..116).toList()))
            rejected("invalid_lot") { trade.publish(a,key(),lot,30) }
        rejected("invalid_schedule") { open(minutes=29) }
        rejected("invalid_schedule") { trade.publish(a,key(),listOf(10),721,later) }
        rejected("invalid_schedule") { trade.publish(a,key(),listOf(10),30,later.plusSeconds(60)) }
        sql("UPDATE user_card SET sale_available_at='$end' WHERE id=11")
        for (id in listOf(11L,14L,21L)) rejected("unavailable") { open(id) }
        trade.publish(a,key(),(100L..115).toList(),720,later)
        val id = number("SELECT id FROM ad")
        assertEquals(JsonPrimitive("SCHEDULED"),view.read(id,b)["state"])
        rejected("forbidden") { offer(id=id) }
        verify("(SELECT count(*)=16 FROM user_card WHERE is_locked AND id>=100) AND (SELECT end_at='${start.plusSeconds(86400)}' FROM ad)")
        rejected("card_engaged") { open(100) }
        open()
        verify("(SELECT state_id=2 AND end_at='$end' FROM ad WHERE id<>$id)")
        time = later
        assertEquals(JsonPrimitive("ACTIVE"),view.read(id,b)["state"])
        offer(id=id)
    }

    @Test fun t02() = test {
        sql("UPDATE player_card SET can_be_full_art=true WHERE id=2")
        val w = Wish(2,3,true,true,true)
        val lines = listOf(w,w,w.copy(upgraded=true),w.copy(maxed=true),w.copy(upgraded=true,maxed=true,quantity=4))
        trade.publish(a,key(),listOf(10),30,start.plusSeconds(60),wishes=lines)
        verify("(SELECT count(*)=4 AND sum(quantity)=16 AND max(quantity)=6 FROM trade_wish)")
        fun replace(values: List<Wish>) = trade.mutate(a,key(),1,version(1),WISHES,wishes=values)
        for (invalid in listOf(listOf(Wish(2,0)),listOf(Wish(3,1)),listOf(Wish(5000000001,1,fullArt=true)),listOf(w,w.copy(quantity=Long.MAX_VALUE))))
            rejected("invalid_wish") { replace(invalid) }
        replace(lines + Wish(2, 20))
        verify("(SELECT count(*)=5 AND sum(quantity)=36 FROM trade_wish)")
        replace(listOf(w))
        replace(emptyList())
        time = start.plusSeconds(60)
        deadlines.wake(1)
        replace(lines)
        offer()
        replace(emptyList())
        verify("NOT EXISTS(TABLE trade_wish) AND (SELECT count(*)=1 FROM trade_offer)")
    }

    @Test fun t03() = test {
        trade.publish(a,key(),listOf(10,11),30)
        sql("""INSERT INTO user_card_owner VALUES(11,'$c','$start'),(22,'$a','$start');
            UPDATE user_card SET sale_available_at='$end' WHERE id=21""")
        rejected("forbidden") { offer(a,12) }
        for (invalid in listOf(emptyList(),listOf(21L,21L),(200L..216).toList()))
            rejected("invalid_lot") { offer(lot=invalid) }
        rejected("unavailable") { offer(c,30) }
        assertEquals(JsonPrimitive(false),view.read(1,c)["canOffer"])
        rejected("unavailable") { offer(lot=listOf(21,22)) }
        assertEquals(JsonPrimitive("INCOMPATIBLE"),view.check(1,b,listOf(21,22))["unavailable"]!!.jsonObject["22"])
        contest({ trade.mutate(b,key(),1,1,CREATE,lot=listOf(21)) },{ trade.mutate(b,key(),1,1,CREATE,lot=listOf(21)) })
        rejected("offer_open") { offer() }
        act(VALIDATE)
        rejected("offer_open") { offer(b,201) }
        verify("(SELECT count(*)=1 FROM trade_offer)")
    }

    @Test fun t04() = test {
        open()
        val first = listOf(21L,22L)
        val last = listOf(200L)
        offer(lot=first)
        rejected("invalid_request") { trade.mutate(c,key(),1,2,CREATE,target(1,b),listOf(30)) }
        rejected("forbidden") { trade.mutate(c,key(),1,2,EDIT,target(1,b),listOf(30)) }
        rejected("unchanged") { act(EDIT,lot=first.reversed()) }
        rejected("unchanged") { trade.mutate(b,key(),1,2,EDIT,target(1,b),first,true) }
        time = start.plusSeconds(10)
        trade.mutate(b,key(),1,2,EDIT,target(1,b),last,true)
        verify("(SELECT id=1 AND version=2 AND is_anonymous AND created_at='$start' AND updated_at='$time' FROM trade_offer)")
        act(REJECT)
        offer(lot=first)
        act(REJECT)
        for (lot in listOf(first.reversed(),last)) {
            rejected("previously_rejected") { offer(lot=lot) }
            assertEquals(JsonPrimitive(true),view.check(1,b,lot)["previouslyRejected"])
        }
        offer()
        for (lot in listOf(first.reversed(),last)) rejected("previously_rejected") { act(EDIT,lot=lot) }
        act(WITHDRAW)
        offer()
        verify("(SELECT count(*)=3 FROM trade_offer)")
    }

    @Test fun t05() = test {
        for (i in 1L..4) open(99+i)
        offer(id=1)
        act(REJECT)
        offer(id=1,lot=listOf(21,22))
        offer(id=2)
        offer(id=3,card=201)
        signals.clear()
        act(VALIDATE,id=2)
        verify("""(SELECT version=5 FROM ad WHERE id=1) AND (SELECT version=3 FROM ad WHERE id=2)
            AND NOT EXISTS(SELECT FROM to_form WHERE user_card_id=22)
            AND EXISTS(SELECT FROM trade_offer WHERE state_id=3) AND EXISTS(SELECT FROM trade_offer WHERE ad_id=3)""")
        assertFalse(signals.any { it.topic == "rejected" })
        act(WITHDRAW,id=2)
        verify("NOT EXISTS(SELECT FROM trade_offer WHERE ad_id=1 AND state_id=1)")
        offer(id=2)
        trade.publish(b,key(),listOf(21),30)
        verify("NOT EXISTS(SELECT FROM trade_offer WHERE ad_id=2)")
        offer(id=4,lot=listOf(201,202))
        act(ACCEPT,id=3)
        verify("NOT EXISTS(SELECT FROM trade_offer WHERE ad_id=4) AND (SELECT version=3 FROM ad WHERE id=4)")
    }

    @Test fun t06() = test {
        open()
        open(11)
        offer(lot=listOf(21,22))
        time = start.plusSeconds(10)
        marketWrite(evolution=true,clock=clock) { played(b,listOf(21)) }
        verify("(SELECT version=2 AND updated_at='$time' FROM trade_offer) AND (SELECT version=3 FROM ad WHERE id=1)")
        act(REJECT)
        offer(id=2)
        act(VALIDATE,id=2)
        marketWrite(evolution=true,clock=clock) { played(b,listOf(21)) }
        act(ACCEPT,id=2)
        val history = view.read(1,c)["offers"]!!.jsonArray.single().toString()
        assertTrue(history.contains("\"matchesPlayed\":\"2\""))
        assertFalse(history.contains("userCardId") || history.contains(a.toString()))
        offer(lot=listOf(22,201))
        assertTrue(LineupService(6,clock).fuse(b,FusionRequest(202,5000000001,listOf(22),emptyList(),Cosmetic.isFoil)))
        verify("NOT EXISTS(TABLE trade_offer) AND NOT EXISTS(TABLE to_form)")
    }

    @Test fun t07() = test {
        for (i in 1L..6) open(99+i)
        trade.publish(a,key(),listOf(106),30,start.plusSeconds(60))
        sql("UPDATE user_card SET sale_available_at='$end' WHERE id=21")
        offer(id=2)
        act(WITHDRAW,id=2)
        offer(id=3)
        act(VALIDATE,id=3)
        act(REJECT,id=3)
        offer(id=4)
        offer(id=5,card=22)
        trade.mutate(a,key(),6,1,CANCEL)
        trade.mutate(a,key(),7,1,CANCEL)
        time = end
        rejected("phase_changed") { trade.publish(b,key(),listOf(22),30) }
        verify("NOT EXISTS(SELECT FROM ad WHERE id=5) AND NOT (SELECT is_locked FROM user_card WHERE id=22)")
        rejected("missing_ad") { act(WITHDRAW,id=4) }
        runBlocking { deadlines.sweep() }
        verify("""NOT EXISTS(TABLE ad) AND (SELECT bool_and(sale_available_at IS NULL) FROM user_card WHERE id IN (100,101,22))
            AND (SELECT bool_and(sale_available_at IS NOT DISTINCT FROM '${end+rules.cooldown}'::timestamptz) FROM user_card WHERE id BETWEEN 102 AND 104)
            AND (SELECT bool_and(sale_available_at='${start+rules.cooldown}') FROM user_card WHERE id IN (105,106))
            AND (SELECT sale_available_at='$end' FROM user_card WHERE id=21)""")
    }

    @Test fun t07BeforeDeadline() = test {
        open()
        offer()
        time = end.minusSeconds(1)
        engine.publish(b,key(),request(21))
        verify("NOT EXISTS(TABLE trade_offer) AND (SELECT version=3 FROM ad WHERE id=1)")
        time = end
        deadlines.wake(1)
        verify("(SELECT sale_available_at IS NULL AND NOT is_locked FROM user_card WHERE id=10)")
    }

    @Test fun t07ExpiredDestruction() = test {
        open()
        offer()
        act(REJECT)
        time = end
        val fusion = FusionRequest(22,5000000001,listOf(21),emptyList(),Cosmetic.isFoil)
        rejected("selection_changed") { LineupService(6,clock).fuse(b,fusion) }
        verify("(SELECT state_id=3 FROM trade_offer) AND EXISTS(SELECT FROM user_card WHERE id=21)")
        deadlines.wake(1)
        assertTrue(LineupService(6,clock).fuse(b,fusion))
        verify("(SELECT sale_available_at='${end+rules.cooldown}' FROM user_card WHERE id=10)")
    }

    @Test fun t08() = test {
        sql("""UPDATE user_card SET is_favorite=true WHERE id IN (10,11,21);
            UPDATE user_card SET sale_available_at='${end.plusSeconds(999999)}' WHERE id=21;
            INSERT INTO lineup(id,title,is_valid,user_id) VALUES(5,'Team B',true,'$b');
            INSERT INTO lineup_player VALUES(5,21,1)""")
        trade.publish(a,key(),listOf(10,11),30,wishes=listOf(Wish(2,1)))
        sql("INSERT INTO favorite_ad VALUES('$d',1)")
        offer()
        offer(c,30)
        act(VALIDATE,c)
        act(ACCEPT)
        verify("""(SELECT count(*)=3 AND bool_and(NOT is_favorite AND NOT is_locked AND obtained_at='$time'
            AND sale_available_at='${time+rules.cooldown}' AND user_id=CASE WHEN id=21 THEN '$a' ELSE '$b' END::uuid)
            FROM user_card WHERE id IN (10,11,21)) AND (SELECT count(*)=6 FROM user_card_owner WHERE user_card_id IN (10,11,21))
            AND NOT EXISTS(SELECT FROM lineup_player WHERE card_id IN (10,11,21))
            AND (SELECT bool_and(NOT is_valid) FROM lineup WHERE id IN (1,2,5))
            AND (SELECT matches_played=8 AND is_prismatic AND is_upgraded FROM user_card WHERE id=10)
            AND (SELECT mastery_progress=31 FROM technique_learnt WHERE user_card_id=10)
            AND NOT EXISTS(TABLE favorite_ad) AND NOT EXISTS(TABLE trade_wish) AND NOT EXISTS(TABLE to_form)""")
        trade.publish(a,key(),(100L..115).toList(),30)
        offer(id=2,lot=(200L..215).toList())
        offer(c,30,2)
        act(VALIDATE,c,2)
        act(VALIDATE,b,2)
        act(ACCEPT,b,2)
        verify("""(SELECT count(*)=32 AND bool_and(user_id=CASE WHEN id<200 THEN '$b' ELSE '$a' END::uuid
            AND sale_available_at='${time+rules.cooldown}') FROM user_card WHERE id BETWEEN 100 AND 115 OR id BETWEEN 200 AND 215)
            AND (SELECT count(*)=64 FROM user_card_owner WHERE user_card_id BETWEEN 100 AND 115 OR user_card_id BETWEEN 200 AND 215)
            AND NOT EXISTS(TABLE auction_sale) AND NOT EXISTS(TABLE ad) AND NOT EXISTS(TABLE trade_offer)
            AND (SELECT count(*)=4 AND count(DISTINCT event_id)=2 FROM market_notification WHERE type_id=3)
            AND (SELECT (gold,token,badge)=(100,71,9) FROM user_data WHERE user_id='$a')
            AND (SELECT (gold,token,badge)=(1000,0,0) FROM user_data WHERE user_id='$b')""")
    }

    @Test fun t09() = test {
        open()
        open(11)
        open(12)
        open(13,180)
        offer()
        act(VALIDATE)
        offer(c,30)
        offer(d,40)
        offer(fifth,50)
        offer(d,41,2)
        pair(3,22,31)
        pair(4,200,32)
        offer(d,42,3)
        time = end.minusSeconds(1)
        offer(fifth,51,4)
        time = end.plusSeconds(1)
        runBlocking { deadlines.sweep() }
        verify("""(SELECT user_id='$b' FROM user_card WHERE id=10) AND (SELECT user_id='$a' FROM user_card WHERE id=21)
            AND (SELECT user_id='$a' AND NOT is_locked FROM user_card WHERE id=11)
            AND (SELECT count(*)=2 FROM market_notification)
            AND (SELECT state_id=3 AND decision_at='${end.plusSeconds(1800)}' FROM ad WHERE id=3)
            AND (SELECT state_id=3 FROM trade_offer WHERE ad_id=3 AND user_id='$d')""")
        assertEquals(setOf(c,d,fifth),signals.filter { it.topic=="rejected" && it.ad==1L }.map { it.recipient }.toSet())
        time = start.plusSeconds(11000)
        deadlines.wake(4)
        verify("(SELECT end_at='${start.plusSeconds(10800)}' AND decision_at='${start.plusSeconds(18000)}' FROM ad WHERE id=4)")
    }

    @Test fun t10() = test {
        for (i in 1L..6) {
            open(99+i)
            pair(i,199+i,29+i)
        }
        time = end
        runBlocking { deadlines.sweep() }
        assertEquals(setOf(a,b,c),signals.filter { it.ad==1L && it.topic=="decision" }.map { it.recipient }.toSet())
        rejected("forbidden") { trade.mutate(a,key(),1,version(1),WISHES) }
        rejected("forbidden") { act(EDIT,b,1,listOf(21)) }
        rejected("forbidden") { act(VALIDATE,b,1) }
        for (i in 1L..4) {
            act(if (i%2L==0L) WITHDRAW else REJECT,b,i)
            rejected("missing_ad") { view.read(i,b) }
            assertEquals(JsonPrimitive("AWAITING_DECISION"),view.read(i,c)["state"])
            verify("NOT EXISTS(TABLE market_notification) AND (SELECT is_locked AND user_id='$a' FROM user_card WHERE id=${99+i})")
        }
        act(REJECT,c,3)
        act(WITHDRAW,c,4)
        trade.mutate(a,key(),6,version(6),CANCEL)
        verify("(SELECT count(*)=3 FROM ad) AND (SELECT bool_and(sale_available_at='${time+rules.cooldown}') FROM user_card WHERE id IN (102,103,105))")
        time = end.plusSeconds(1800)
        rejected("missing_ad") { act(REJECT,c,1) }
        runBlocking { deadlines.sweep() }
        verify("""NOT EXISTS(TABLE ad) AND (SELECT count(*)=4 FROM market_notification)
            AND (SELECT bool_and(user_id='$c') FROM user_card WHERE id IN (100,101))
            AND (SELECT user_id='$a' AND sale_available_at='${time+rules.cooldown}' FROM user_card WHERE id=104)""")
    }

    @Test fun t10ExplicitDecision() = test {
        open()
        pair()
        time = end
        rejected("phase_changed") { act(ACCEPT) }
        verify("(SELECT state_id=3 FROM ad) AND NOT EXISTS(TABLE market_notification)")
        act(ACCEPT,c)
        verify("""NOT EXISTS(TABLE ad) AND (SELECT user_id='$c' FROM user_card WHERE id=10)
            AND (SELECT user_id='$a' FROM user_card WHERE id=30)
            AND (SELECT user_id='$b' AND NOT is_locked AND sale_available_at IS NULL FROM user_card WHERE id=21)""")
    }

    @Test fun t11() = test {
        for (i in 1L..6) open(99+i)
        offer()
        val ref = target(1,b)
        contest({ trade.mutate(a,key(),1,2,VALIDATE,ref) },{ trade.mutate(b,key(),1,2,EDIT,ref,listOf(22)) })
        verify("(SELECT version=3 FROM ad WHERE id=1) AND (SELECT version=2 FROM trade_offer WHERE ad_id=1)")
        offer(b,200,2)
        offer(b,200,3)
        val left = target(2,b)
        val right = target(3,b)
        contest({ trade.mutate(a,key(),2,2,VALIDATE,left) },{ trade.mutate(a,key(),3,2,VALIDATE,right) })
        verify("(SELECT count(*)=1 FROM trade_offer WHERE ad_id IN (2,3) AND state_id=2) AND (SELECT bool_and(version=3) FROM ad WHERE id IN (2,3))")
        offer(b,201,4)
        val fourth = target(4,b)
        contest({ trade.mutate(a,key(),4,2,ACCEPT,fourth) },{ trade.mutate(b,key(),4,2,WITHDRAW,fourth) })
        verify("(SELECT (user_id='$b')=NOT EXISTS(SELECT FROM ad WHERE id=4) FROM user_card WHERE id=103)")
        offer(b,202,5)
        offer(c,30,5)
        val b5 = target(5,b)
        val c5 = target(5,c)
        contest({ trade.mutate(a,key(),5,3,ACCEPT,b5) },{ trade.mutate(a,key(),5,3,ACCEPT,c5) })
        verify("(SELECT user_id IN ('$b','$c') FROM user_card WHERE id=104) AND (SELECT count(*)=2 FROM user_card_owner WHERE user_card_id=104)")
        offer(b,203,6)
        val sixth = target(6,b)
        contest({ engine.publish(b,key(),request(203)) },{ trade.mutate(a,key(),6,2,VALIDATE,sixth) })
        verify("(SELECT is_locked FROM user_card WHERE id=203) AND (SELECT version=3 FROM ad WHERE id=6)")
        open(106)
        val last = number("SELECT max(id) FROM ad")
        race({ rejected("missing_ad") { trade.mutate(a,key(),last,1,CANCEL) } },{ deadlines.wake(last) },
            beforeRelease={ time=end })
        verify("(SELECT NOT is_locked AND sale_available_at IS NULL FROM user_card WHERE id=106)")
    }

    @Test fun t12() = test {
        open()
        offer()
        act(VALIDATE)
        open(11)
        pair(2,22,30)
        sql("""CREATE FUNCTION fail_notice() RETURNS trigger LANGUAGE plpgsql AS $$
            BEGIN RAISE EXCEPTION 'rollback'; END $$;
            CREATE TRIGGER fail_notice BEFORE INSERT ON market_notification FOR EACH ROW EXECUTE FUNCTION fail_notice()""")
        signals.clear()
        time = end
        assertFailsWith<java.sql.SQLException> { deadlines.wake(1) }
        assertTrue(signals.isEmpty())
        verify("""(SELECT user_id='$a' AND is_locked FROM user_card WHERE id=10)
            AND (SELECT user_id='$b' AND is_locked FROM user_card WHERE id=21)
            AND (SELECT count(*)=2 FROM lineup_player WHERE card_id=10)
            AND (SELECT count(*)=2 FROM user_card_owner WHERE user_card_id IN (10,21)) AND NOT EXISTS(TABLE market_notification)""")
        sql("DROP TRIGGER fail_notice ON market_notification")
        val worker = smallWorker()
        TradeService(rules,worker,notices,commands,clock)
        val broken: (Invalidation) -> Unit = { error("offline") }
        MarketEvents.listeners.add(broken)
        try {
            time = start.plusSeconds(4000)
            race({ worker.wake(1) },{ deadlines.wake(1) })
            runBlocking { repeat(2) { worker.sweep() } }
        } finally { MarketEvents.listeners.remove(broken) }
        assertFalse(signals.any { it.topic=="decision" })
        verify("NOT EXISTS(TABLE ad) AND (SELECT count(*)=2 FROM market_notification) AND (SELECT count(*)=4 FROM user_card_owner WHERE user_card_id IN (10,21))")
    }

    @Test fun t12ForeignLock() = test {
        open()
        pair()
        sql("UPDATE user_card SET is_locked=false WHERE id=30")
        rejected("card_engaged") { trade.mutate(a,key(),1,version(1),CANCEL) }
        verify("(SELECT count(*)=2 FROM trade_offer WHERE state_id=2) AND (SELECT is_locked FROM user_card WHERE id=21)")
        sql("UPDATE user_card SET is_locked=true WHERE id=30")
        trade.mutate(a,key(),1,version(1),CANCEL)
        verify("NOT EXISTS(TABLE ad)")
    }

    @Test fun t12Mixed() = test {
        val worker = smallWorker()
        TradeService(rules,worker,notices,commands,clock)
        publish()
        open(11)
        offer(id=2)
        act(VALIDATE,id=2)
        blockFirst()
        time = end
        runBlocking { repeat(2) { worker.sweep() } }
        verify("(SELECT id=1 FROM ad) AND (SELECT user_id='$b' FROM user_card WHERE id=11)")
        sql("DROP TRIGGER block_first ON ad")
        runBlocking { repeat(2) { worker.sweep() } }
        verify("NOT EXISTS(TABLE ad) AND (SELECT count(*)=3 FROM market_notification)")
    }

    @Test fun t13() = test {
        val creation = key()
        val ack = buildJsonObject { put("ok",true) }
        fun replay(task: () -> JsonObject) {
            race({ assertEquals(ack,task()) },{ assertEquals(ack,task()) })
            assertEquals(ack,task())
        }
        replay { trade.publish(a,creation,listOf(10,11),30) }
        assertEquals(ack,trade.publish(a,creation,listOf(11,10),30))
        rejected("command_conflict") { trade.publish(a,creation,listOf(11),30) }
        val create = key()
        replay { trade.mutate(b,create,1,1,CREATE,lot=listOf(21)) }
        val ref = target(1,b)
        val edit = key()
        replay { trade.mutate(b,edit,1,2,EDIT,ref,listOf(22)) }
        rejected("version_changed") { trade.mutate(b,key(),1,3,WITHDRAW,ref) }
        val next = target(1,b)
        val remove = key()
        replay { trade.mutate(b,remove,1,3,WITHDRAW,next) }
        offer()
        val final = target(1,b)
        val close = key()
        replay { trade.mutate(a,close,1,5,ACCEPT,final) }
        assertEquals(ack,trade.mutate(b,create,1,1,CREATE,lot=listOf(21)))
        verify("NOT EXISTS(TABLE ad) AND (SELECT count(*)=2 FROM market_notification) AND (SELECT count(*)=6 FROM market_command)")
        time = start + rules.validity
        notices.purge()
        rejected("expired_command") { trade.publish(a,creation,listOf(10,11),30) }
        verify("NOT EXISTS(TABLE market_command)")
    }

    @Test fun t14() = test {
        val id = 9007199254740993L
        sql("""ALTER TABLE ad ALTER COLUMN id RESTART WITH $id;
            ALTER TABLE trade_offer ALTER COLUMN id RESTART WITH $id;
            UPDATE user_card SET matches_played=$id WHERE id=10""")
        val algorithm = Algorithm.HMAC256(UUID.randomUUID().toString())
        var transition = false
        val projection = TradeDetail(rules,deadlines,{ ids ->
            assertEquals(setOf(c),ids)
            if (transition) time = end.plusSeconds(60)
            mapOf(c to "Public",a to "Secret",b to "Secret")
        },clock)
        val server = embeddedServer(Netty,host="127.0.0.1",port=0) {
            install(ContentNegotiation) { json() }
            install(Authentication) {
                jwt("auth-jwt") {
                    verifier(JWT.require(algorithm).build())
                    validate { JWTPrincipal(it.payload) }
                }
            }
            routing { authenticate("auth-jwt") {
                auctionRoutes(engine,detail)
                tradeRoutes(trade,projection)
            } }
        }.start(wait=false)
        try {
            val port = runBlocking { server.resolvedConnectors().single().port }
            val client = HttpClient.newHttpClient()
            fun http(actor: UUID?, path: String = "trades/$id", body: String? = null, status: Int = 200): JsonObject {
                val req = HttpRequest.newBuilder(URI("http://127.0.0.1:$port/api/inazuma/market/$path"))
                actor?.let { req.header("Authorization","Bearer "+JWT.create().withSubject(it.toString()).sign(algorithm)) }
                if (body != null) req.header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(body))
                val response = client.send(req.build(),HttpResponse.BodyHandlers.ofString())
                val raw = response.body()
                assertEquals(status,response.statusCode(),raw)
                for (secret in listOf(a,b,c,d,"Secret","userId","obtainedAt","Anonyme"))
                    assertFalse(secret.toString() in raw,raw)
                if (actor!=b) assertFalse("userCardId" in raw,raw)
                if (status==401) return buildJsonObject {}
                assertTrue(response.headers().firstValue("Cache-Control").get().contains("no-store"))
                val json = Json.parseToJsonElement(raw).jsonObject
                if (status>=400) assertEquals(setOf("code","error"),json.keys)
                return json
            }
            fun op(user: UUID) = http(user,"operations","{}")["operationId"]!!.jsonPrimitive.content
            http(null,status=401)
            http(a,"operations","""{"extra":true}""",400)
            val publish = """{"operationId":"${op(a)}","cards":["10"],"beginAt":"${start.plusSeconds(60)}","durationMinutes":30,"anonymous":true}"""
            http(a,"trades",publish.replace("\"10\"","10"),400)
            http(a,"trades",publish.dropLast(1)+""","seller":true}""",400)
            http(a,"trades",publish)
            assertEquals(JsonPrimitive("SCHEDULED"),http(d)["state"])
            time = start.plusSeconds(60)
            val opened = http(d)
            assertEquals(JsonPrimitive("ACTIVE"),opened["state"])
            assertEquals(JsonPrimitive(id.toString()),opened["id"])
            assertEquals(JsonPrimitive(id.toString()),opened["cards"]!!.jsonArray.first().jsonObject["matchesPlayed"])
            http(b,"trades/$id/selection","""{"cards":["21"]}""")
            val body = """{"operationId":"${op(b)}","cards":["21"],"version":"2","anonymous":true}"""
            http(b,"trades/$id/offers",body)
            assertTrue("userCardId" in http(b).toString())
            assertFalse("username" in http(a).toString())
            val path = "trades/$id/offers/$id/validate"
            fun validate(user: UUID, version: Long) = """{"operationId":"${op(user)}","version":"$version","offerVersion":"1"}"""
            http(d,path,validate(d,1),403)
            http(a,path,validate(a,2),409)
            open(11)
            http(a,"trades/${id+1}/offers/$id/validate",validate(a,1),409)
            http(a,path,validate(a,3))
            offer(c,30,id)
            act(VALIDATE,c,id)
            sql("INSERT INTO favorite_ad VALUES('$d',$id)")
            assertEquals(JsonPrimitive(true),http(d)["isFavorite"])
            transition = true
            val decision = http(b)
            println("T14 synthetic=$decision")
            assertEquals(JsonPrimitive("AWAITING_DECISION"),decision["state"])
            assertTrue("Public" in decision.toString())
            assertFalse("userCardId" in decision.toString())
            val missing = http(d,"trades/999",status=404)
            assertEquals(missing,http(d,status=404))
            http(b,"trades/$id/offers/$id/withdraw",validate(b,version(id)).replace("\"offerVersion\":\"1\"","\"offerVersion\":\"2\""))
            assertEquals(missing,http(b,status=404))
            assertEquals(missing,http(b,path,validate(b,1),404))
            assertEquals(JsonPrimitive(true),http(c)["isParticipating"])
            assertEquals(JsonPrimitive(false),http(a)["canEditWishes"])
            assertEquals(buildJsonObject { put("ok",true) },http(b,"trades/$id/offers",body))
            // Auction GETs without a prior worker pass, including the private phase.
            engine.publish(a,key(),request(12,auto=false).copy(beginAt=time.plusSeconds(60)))
            val auction = id+2
            time = time.plusSeconds(60)
            assertEquals(JsonPrimitive("ACTIVE"),http(d,"auctions/$auction")["state"])
            bid(id=auction,version=2)
            time = time.plusSeconds(1800)
            assertEquals(JsonPrimitive("AWAITING_DECISION"),http(b,"auctions/$auction")["state"])
            assertEquals(missing,http(d,"auctions/$auction",status=404))
        } finally { server.stop(0,2000) }
    }

    @Test fun a04() = test {
        val algorithm = Algorithm.HMAC256(UUID.randomUUID().toString())
        val resolvedLog = CopyOnWriteArrayList<Set<UUID>>()
        val projection = TradeDetail(rules,deadlines,{ ids ->
            resolvedLog.add(ids)
            mapOf(a to "Alpha",b to "Beta",c to "Gamma")
        },clock)
        val server = embeddedServer(Netty,host="127.0.0.1",port=0) {
            install(ContentNegotiation) { json() }
            install(Authentication) {
                jwt("auth-jwt") {
                    verifier(JWT.require(algorithm).build())
                    validate { JWTPrincipal(it.payload) }
                }
            }
            routing { authenticate("auth-jwt") {
                auctionRoutes(engine,detail)
                tradeRoutes(trade,projection)
            } }
        }.start(wait=false)
        try {
            val port = runBlocking { server.resolvedConnectors().single().port }
            val client = HttpClient.newHttpClient()
            fun rawHttp(actor: UUID, path: String, body: String? = null, status: Int = 200): Pair<String, JsonObject> {
                val req = HttpRequest.newBuilder(URI("http://127.0.0.1:$port/api/inazuma/market/$path"))
                    .header("Authorization","Bearer "+JWT.create().withSubject(actor.toString()).sign(algorithm))
                if (body != null) req.header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(body))
                val response = client.send(req.build(),HttpResponse.BodyHandlers.ofString())
                val raw = response.body()
                assertEquals(status,response.statusCode(),raw)
                return raw to Json.parseToJsonElement(raw).jsonObject
            }
            fun op(user: UUID) = rawHttp(user,"operations","{}").second["operationId"]!!.jsonPrimitive.content
            fun offerOf(doc: JsonObject) = doc["offers"]!!.jsonArray.single().jsonObject

            // 1. Publish active trade by a (public) and create anonymous PENDING offer by b
            rawHttp(a,"trades","""{"operationId":"${op(a)}","cards":["10"],"durationMinutes":30,"anonymous":false}""")
            rawHttp(b,"trades/1/offers","""{"operationId":"${op(b)}","cards":["21"],"version":"1","anonymous":true}""")
            val initialAuthor = offerOf(rawHttp(b,"trades/1").second)
            val createdId = initialAuthor["id"]!!.jsonPrimitive.content
            val createdAt = initialAuthor["createdAt"]!!.jsonPrimitive.content
            assertEquals(JsonPrimitive(true),initialAuthor["myAnonymous"])
            assertEquals(JsonPrimitive("1"),initialAuthor["version"])

            // 2. Edit anonymous offer replacing card 21 -> 22 while OMITTING anonymous
            time = start.plusSeconds(10)
            resolvedLog.clear()
            val omitAnonKey = op(b)
            val omitAnonBody = """{"operationId":"$omitAnonKey","version":"2","offerVersion":"1","cards":["22"]}"""
            rawHttp(b,"trades/1/offers/$createdId/edit",omitAnonBody)
            val afterOmitAuthor = offerOf(rawHttp(b,"trades/1").second)
            val (afterOmitThirdRaw, afterOmitThirdDoc) = rawHttp(c,"trades/1")
            val afterOmitThird = offerOf(afterOmitThirdDoc)
            assertEquals(JsonPrimitive(true),afterOmitAuthor["myAnonymous"],
                "A04: omitting anonymous on an anonymous offer must preserve anonymity (thirdRaw=$afterOmitThirdRaw)")
            assertNull(afterOmitThird["username"],afterOmitThirdRaw)
            assertFalse("Beta" in afterOmitThirdRaw,afterOmitThirdRaw)
            assertTrue(resolvedLog.all { b !in it },"Must not resolve anonymous author name: $resolvedLog")
            assertEquals(createdId,afterOmitAuthor["id"]!!.jsonPrimitive.content)
            assertEquals(createdAt,afterOmitAuthor["createdAt"]!!.jsonPrimitive.content)
            assertEquals(JsonPrimitive(time.toString()),afterOmitAuthor["updatedAt"])
            assertEquals(JsonPrimitive("2"),afterOmitAuthor["version"])
            assertEquals(JsonPrimitive("3"),afterOmitThirdDoc["version"])

            // 3. Replay identical omitted request -> 200 ok; divergent explicit false with same key -> 409 command_conflict
            assertEquals(buildJsonObject { put("ok",true) },
                rawHttp(b,"trades/1/offers/$createdId/edit",omitAnonBody).second)
            val divergentExplicitFalse = """{"operationId":"$omitAnonKey","version":"2","offerVersion":"1","cards":["22"],"anonymous":false}"""
            assertEquals(JsonPrimitive("command_conflict"),
                rawHttp(b,"trades/1/offers/$createdId/edit",divergentExplicitFalse,409).second["code"])

            // 4. Reject null and invalid types for anonymous on edit (and create)
            for (bad in listOf("null","\"true\"","1","[]")) {
                assertEquals(JsonPrimitive("invalid_request"),
                    rawHttp(b,"trades/1/offers/$createdId/edit",
                        """{"operationId":"${op(b)}","version":"3","offerVersion":"2","cards":["200"],"anonymous":$bad}""",400).second["code"])
            }

            // 5. Reject visibility-only or card-order-only edit
            assertEquals(JsonPrimitive("unchanged"),
                rawHttp(b,"trades/1/offers/$createdId/edit",
                    """{"operationId":"${op(b)}","version":"3","offerVersion":"2","cards":["22"],"anonymous":false}""",409).second["code"])
            assertEquals(JsonPrimitive("unchanged"),
                rawHttp(b,"trades/1/offers/$createdId/edit",
                    """{"operationId":"${op(b)}","version":"3","offerVersion":"2","cards":["22"]}""",409).second["code"])

            // 6. Explicit switch anonymous -> identified with card replacement
            time = start.plusSeconds(20)
            val explicitFalseKey = op(b)
            val explicitFalseBody = """{"operationId":"$explicitFalseKey","version":"3","offerVersion":"2","cards":["200","201"],"anonymous":false}"""
            rawHttp(b,"trades/1/offers/$createdId/edit",explicitFalseBody)
            val afterFalseAuthor = offerOf(rawHttp(b,"trades/1").second)
            val (afterFalseThirdRaw, afterFalseThirdDoc) = rawHttp(c,"trades/1")
            val afterFalseThird = offerOf(afterFalseThirdDoc)
            assertEquals(JsonPrimitive(false),afterFalseAuthor["myAnonymous"])
            assertEquals(JsonPrimitive("Beta"),afterFalseThird["username"],afterFalseThirdRaw)
            assertEquals(createdId,afterFalseAuthor["id"]!!.jsonPrimitive.content)
            assertEquals(createdAt,afterFalseAuthor["createdAt"]!!.jsonPrimitive.content)
            assertEquals(JsonPrimitive(time.toString()),afterFalseAuthor["updatedAt"])
            assertEquals(JsonPrimitive("3"),afterFalseAuthor["version"])
            assertEquals(JsonPrimitive("4"),afterFalseThirdDoc["version"])
            // Divergent omission using explicit-false key -> 409 command_conflict
            assertEquals(JsonPrimitive("command_conflict"),
                rawHttp(b,"trades/1/offers/$createdId/edit",
                    """{"operationId":"$explicitFalseKey","version":"3","offerVersion":"2","cards":["200","201"]}""",409).second["code"])
            // Reversed order alone rejected even with anonymous toggle
            assertEquals(JsonPrimitive("unchanged"),
                rawHttp(b,"trades/1/offers/$createdId/edit",
                    """{"operationId":"${op(b)}","version":"4","offerVersion":"3","cards":["201","200"],"anonymous":true}""",409).second["code"])

            // 7. Omission on an IDENTIFIED offer preserves identified=false
            time = start.plusSeconds(30)
            rawHttp(b,"trades/1/offers/$createdId/edit",
                """{"operationId":"${op(b)}","version":"4","offerVersion":"3","cards":["202"]}""")
            val afterOmitIdAuthor = offerOf(rawHttp(b,"trades/1").second)
            val afterOmitIdThird = offerOf(rawHttp(c,"trades/1").second)
            assertEquals(JsonPrimitive(false),afterOmitIdAuthor["myAnonymous"])
            assertEquals(JsonPrimitive("Beta"),afterOmitIdThird["username"])
            assertEquals(JsonPrimitive("4"),afterOmitIdAuthor["version"])
            assertEquals(JsonPrimitive(time.toString()),afterOmitIdAuthor["updatedAt"])

            // 8. Explicit switch identified -> anonymous with card replacement
            time = start.plusSeconds(40)
            resolvedLog.clear()
            rawHttp(b,"trades/1/offers/$createdId/edit",
                """{"operationId":"${op(b)}","version":"5","offerVersion":"4","cards":["203"],"anonymous":true}""")
            val afterTrueAuthor = offerOf(rawHttp(b,"trades/1").second)
            val (afterTrueThirdRaw, afterTrueThirdDoc) = rawHttp(c,"trades/1")
            val afterTrueThird = offerOf(afterTrueThirdDoc)
            assertEquals(JsonPrimitive(true),afterTrueAuthor["myAnonymous"])
            assertNull(afterTrueThird["username"],afterTrueThirdRaw)
            assertFalse("Beta" in afterTrueThirdRaw,afterTrueThirdRaw)
            assertTrue(resolvedLog.all { b !in it })
            assertEquals(JsonPrimitive("5"),afterTrueAuthor["version"])
            assertEquals(JsonPrimitive("6"),afterTrueThirdDoc["version"])

            // 9. Creation omitting anonymous still defaults to identified (false)
            rawHttp(c,"trades/1/offers","""{"operationId":"${op(c)}","cards":["30"],"version":"6"}""")
            val createdDefault = rawHttp(d,"trades/1").second["offers"]!!.jsonArray
                .map { it.jsonObject }.single { it["username"] == JsonPrimitive("Gamma") }
            assertEquals(JsonPrimitive("Gamma"),createdDefault["username"])

            // 10. Withdraw offer & cancel trade, then replay previous edit key -> 200 ok; divergent -> 409 command_conflict
            rawHttp(b,"trades/1/offers/$createdId/withdraw",
                """{"operationId":"${op(b)}","version":"7","offerVersion":"5"}""")
            rawHttp(a,"trades/1/cancel","""{"operationId":"${op(a)}","version":"8"}""")
            assertEquals(buildJsonObject { put("ok",true) },
                rawHttp(b,"trades/1/offers/$createdId/edit",omitAnonBody).second)
            assertEquals(JsonPrimitive("command_conflict"),
                rawHttp(b,"trades/1/offers/$createdId/edit",divergentExplicitFalse,409).second["code"])
        } finally { server.stop(0,2000) }
    }

    @Test fun t15() = test {
        trade.publish(a,key(),listOf(10,11),30)
        offer()
        offer(c,30)
        act(VALIDATE,c)
        act(ACCEPT)
        assertEquals(2,signals.count { it==Invalidation("received",a,1) })
        assertEquals(1,signals.count { it==Invalidation("validated",c,1) })
        assertEquals(1,signals.count { it==Invalidation("rejected",c,1) })
        assertEquals(setOf(a,b),signals.filter { it.topic=="notices" }.map { it.recipient }.toSet())
        assertTrue(notices.pending(c).isEmpty())
        val seller = notices.pending(a).single()
        val buyer = notices.pending(b).single()
        assertEquals(Outcome.TRADE_COMPLETED,seller.type)
        assertEquals(setOf("models","given"),seller.payload.keys)
        assertEquals(seller.payload["models"],buyer.payload["given"])
        assertEquals(seller.payload["given"],buyer.payload["models"])
        assertEquals(List(2) { JsonPrimitive("5000000001") },buyer.payload["models"]!!.jsonArray.toList())
        verify("(SELECT count(DISTINCT event_id)=1 FROM market_notification)")
        notices.acknowledge(b,setOf(seller.id.toLong(),buyer.id.toLong()))
        assertTrue(notices.pending(b).isEmpty())
        time = start + rules.retention.minusSeconds(1)
        assertEquals(seller,notices.pending(a).single())
        time = start + rules.retention
        assertTrue(notices.pending(a).isEmpty())
        notices.purge()
        verify("NOT EXISTS(TABLE market_notification)")
        open(12)
        offer(c,30,2)
        trade.mutate(a,key(),2,2,CANCEL)
        assertEquals(1,signals.count { it==Invalidation("cancelled",c,2) })
        verify("NOT EXISTS(TABLE market_notification)")
    }

    @Test fun t16() = test {
        val acquisitions = AtomicInteger()
        pool.metricsTrackerFactory = com.zaxxer.hikari.metrics.MetricsTrackerFactory { _, _ ->
            object : IMetricsTracker {
                override fun recordConnectionAcquiredNanos(elapsedAcquiredNanos: Long) { acquisitions.incrementAndGet() }
            }
        }
        fun report(mode: String, latencies: List<Long>, elapsed: Long, wins: Int, retries: Int) {
            val n = latencies.size
            val sorted = latencies.sorted()
            println("T16 $mode requests=$n successes=$wins conflicts=${n-wins} retries=$retries " +
                "medianUs=${(sorted[n/2-1]+sorted[n/2])/2000} p95Us=${sorted[(95*n+99)/100-1]/1000} " +
                "requests/s=${n*1e9/elapsed} successes/s=${wins*1e9/elapsed}")
        }
        val executor = Executors.newFixedThreadPool(3)
        val sellers = listOf(a,b,c)
        try {
            for (shared in listOf(false,true)) {
                if (shared) open(11) else listOf(10L,21L,30L).forEachIndexed { i,card ->
                    trade.publish(sellers[i],key(),listOf(card),30)
                }
                val samples = mutableListOf<Long>()
                var elapsed = 0L
                var wins = 0
                repeat(40) { round ->
                    if (round==4) acquisitions.set(0)
                    val barrier = CyclicBarrier(3)
                    val startNs = System.nanoTime()
                    val batch = (0..2).map { i ->
                        executor.submit<Pair<Boolean,Long>> {
                            val op = key()
                            barrier.await(10,TimeUnit.SECONDS)
                            val tick = System.nanoTime()
                            val success = try {
                                trade.mutate(if (shared) a else sellers[i],op,if (shared) 4 else i+1L,round+1L,WISHES,
                                    wishes=listOf(Wish(2,round%2+1L)))
                                true
                            } catch (e: MarketConflict) { assertEquals("version_changed",e.code); false }
                            success to System.nanoTime()-tick
                        }
                    }.map { it.get(15,TimeUnit.SECONDS) }
                    if (round>=4) {
                        elapsed += System.nanoTime()-startNs
                        wins += batch.count { it.first }
                        samples.addAll(batch.map { it.second })
                    }
                }
                assertEquals(if (shared) 36 else 108,wins)
                report(if (shared) "common" else "independent",samples,elapsed,wins,acquisitions.get()-samples.size)
            }
        } finally { executor.shutdownNow() }
        verify("(SELECT count(*)=4 AND bool_and(version=41) FROM ad)")
        val samples = mutableListOf<Long>()
        var retries = 0
        repeat(22) { i ->
            time = start.plusSeconds(3600L*i)
            val id = i+5L
            open(100L+i)
            // Synthetic setup outside the timed wake. Disjoint instances, eight commitments.
            sql("""INSERT INTO user_data(user_id,gold,badge) SELECT md5('$id-'||n)::uuid,0,0 FROM generate_series(1,40)n;
                INSERT INTO user_card(id,user_id,player_card_id,is_locked,is_favorite)
                SELECT $id*100+n,md5('$id-'||n)::uuid,5000000001,n<=8,false FROM generate_series(1,40)n;
                INSERT INTO trade_offer(id,ad_id,user_id,state_id,is_anonymous,created_at,updated_at)
                SELECT $id*100+n,$id,md5('$id-'||n)::uuid,CASE WHEN n<=8 THEN 2 ELSE 1 END,false,'$time','$time'
                FROM generate_series(1,40)n;
                INSERT INTO to_form SELECT id,id FROM trade_offer WHERE ad_id=$id""")
            time = time.plusSeconds(3600)
            acquisitions.set(0)
            val tick = System.nanoTime()
            val done = deadlines.wake(id)
            val elapsed = System.nanoTime()-tick
            assertTrue(done)
            if (i>=2) {
                samples.add(elapsed)
                retries += acquisitions.get()-1
            }
            verify("""NOT EXISTS(SELECT FROM ad WHERE id=$id) AND NOT EXISTS(SELECT FROM trade_offer WHERE ad_id=$id)
                AND (SELECT count(*)=40 AND bool_and(NOT is_locked) FROM user_card WHERE id BETWEEN $id*100+1 AND $id*100+40)
                AND (SELECT sale_available_at='${time+rules.cooldown}' FROM user_card WHERE id=${100+i})""")
        }
        report("wake40",samples,samples.sum(),samples.size,retries)
    }
}
