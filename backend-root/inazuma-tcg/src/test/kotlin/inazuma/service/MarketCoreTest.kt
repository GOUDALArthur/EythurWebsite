package com.example.inazuma.service

import com.example.inazuma.database.InazumaDatabaseFactory as DB
import com.example.inazuma.dto.*
import com.example.inazuma.repository.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import kotlinx.coroutines.*
import java.time.Duration
import java.util.concurrent.atomic.AtomicInteger
import java.io.File
import java.sql.Connection
import java.util.UUID
import java.util.concurrent.*
import kotlin.test.*

class MarketCoreTest {
    private val a = UUID(0,1)
    private val b = UUID(0,2)
    private val c = UUID(0,3)
    private val users = UserRepository()
    private val inventory = InventoryTechniqueRepository()
    private val cards = UserCardRepository()
    private val learning = TechniqueLearningRepository()
    private fun config(file: String) = io.ktor.server.config.HoconApplicationConfig(
        com.typesafe.config.ConfigFactory.parseResources("$file.conf").getConfig("inazuma.$file"))
    private val rules = MarketRules(config("market"))
    private val market = MarketCards(rules)
    private val progression = UserCardService(cards, InventoryTechniqueService(inventory), TechniqueCardRepository(),
        learning, users, TechniqueLearningPricing(config("technique-learning")))
    private val debug = DebugService(PlayerCardRepository(), TechniqueCardRepository(), cards, inventory, learning, users, progression)
    private val shop = BoosterService(BoosterRepository(), PlayerCardRepository(), TechniqueCardRepository(),
        cards, InventoryTechniqueService(inventory), users, object : kotlin.random.Random() {
            override fun nextBits(bitCount: Int) = 0
        })

    private fun Connection.sql(s: String) = createStatement().use { it.execute(s) }
    private fun Connection.verify(s: String) = createStatement().use { st ->
        st.executeQuery("SELECT $s").use { assertTrue(it.next() && it.getBoolean(1), s) }
    }

    private fun scenario(block: Connection.() -> Unit) = MarketPostgresTest().database {
        sql(File("src/test/resources/technique-11b.sql").readText())
        sql(File("src/test/resources/core.sql").readText())
        sql(File("migrations/20261229120000_technique_stock.sql").readText())
        sql(File("migrations/20261230120000_market_techniques_12c.sql").readText())
        sql(File("migrations/20261230150000_market_settlement_scope_12c.sql").readText())
        DB.init(metaData.url + "?options=-c%20role=service_role%20-c%20lock_timeout=8000", "postgres", "").use {
            assertEquals(3, it.maximumPoolSize)
            marketWrite { assertEquals("service_role", query("SELECT current_user") { r -> r.getString(1) }.single()) }
            block()
        }
    }

    private fun Connection.race(vararg tasks: () -> Unit) {
        val barrier = CyclicBarrier(tasks.size)
        val pool = Executors.newFixedThreadPool(tasks.size)
        try {
            // The observing session holds both entry locks until the two independent
            // sessions have actually reached PostgreSQL. Do not gate the benchmark.
            if (tasks.size == 2) sql("""BEGIN; SELECT pg_advisory_xact_lock(20261225,2);
                SELECT pg_advisory_xact_lock(hashtextextended('$a',0))""")
            val workers = tasks.map { task -> pool.submit<Unit> {
                barrier.await(5, TimeUnit.SECONDS)
                task()
            } }
            if (tasks.size == 2) {
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
                createStatement().use { st ->
                    while (!st.executeQuery("""SELECT count(DISTINCT pid)=2 FROM pg_locks
                        WHERE database=(SELECT oid FROM pg_database WHERE datname=current_database())
                        AND locktype='advisory' AND NOT granted""").use { it.next() && it.getBoolean(1) }) {
                        workers.filter { it.isDone }.forEach { it.get() }
                        assertTrue(System.nanoTime()<deadline, "Both connections must be waiting")
                        Thread.sleep(5)
                    }
                }
                sql("COMMIT")
            }
            workers.forEach { it.get(20, TimeUnit.SECONDS) }
        } finally {
            if (tasks.size == 2) sql("ROLLBACK")
            pool.shutdownNow()
        }
    }

    private fun bid(id: Long, amount: Long) = marketWrite(graph = true) {
        owners(listOf(a,b))
        with(GoldService(users)) { changeLeader(id, null, Leader(a, amount)) }
    }

    private fun close(id: Long, amount: Long, sale: Boolean) = marketWrite(graph = true) {
        owners(listOf(a,b))
        with(GoldService(users)) { changeLeader(id, Leader(a, amount), null, sell = sale) }
        if (sale) market.transfer(this,id,a) else market.unsold(this,id,false)
        ids("DELETE FROM ad WHERE id=? RETURNING id", id).single()
    }

    private val profileRules = InazumaProfileRules(config("profile"))
    @Test fun a1() = scenario {
        val service = UserService(users, profileRules)
        assertNull(service.findDataById(UUID.randomUUID()))
        debug.changeCurrency(a, "gold", 5000000000, true)
        assertEquals(5000000000L, service.findDataById(a)!!.availableGold)
        bid(1,5000000000)
        assertEquals(0L, service.findDataById(a)!!.availableGold)
        val request = FusionRequest(9007199254740993, Long.MAX_VALUE, listOf(9007199254740994), listOf(), Cosmetic.isFoil)
        assertEquals(request, Json.decodeFromString<FusionRequest>(Json.encodeToString(request)))
        assertEquals(request, Json.decodeFromString<FusionRequest>(
            Json.encodeToString(request).replace(Regex("[0-9]{16,}"), "\"$0\"")))
        debug.changeCurrency(a, "gold", Long.MAX_VALUE, true)
        assertFailsWith<DebugActionException> { debug.changeCurrency(a, "gold", 1) }
    }

    @Test fun a2() = scenario {
        bid(1,30)
        bid(2,40)
        sql("UPDATE ad SET state_id=3,begin_at=now()-interval '61 min',end_at=now()-interval '1 min',decision_at=now()+interval '59 min' WHERE id=2")
        verify("(SELECT locked_gold=70 AND gold-locked_gold=30 FROM user_data WHERE user_id='$a')")
        assertFailsWith<MarketConflict> { marketWrite { spend(users.findByIdForUpdate(a)!!,31) } }
        assertFailsWith<MarketConflict> { close(1,40,false) }
        assertFailsWith<MarketConflict> { marketWrite(graph=true) {
            owners(listOf(a,b,c))
            with(GoldService(users)) { changeLeader(1,Leader(a,30),Leader(c,45)) }
        } }
        close(1,30,false)
        verify("(SELECT locked_gold=(SELECT sum(current_price) FROM ad_auction) AND gold=100 FROM user_data WHERE user_id='$a')")
        close(2,40,true)
        verify("(SELECT (gold,locked_gold,token,badge)=(60,0,71,9) FROM user_data WHERE user_id='$a')")
        verify("(SELECT gold=40 FROM user_data WHERE user_id='$b')")
        assertFailsWith<MarketConflict> { close(2,40,true) }
    }

    @Test fun a3() = scenario {
        race({ bid(1,70) }, {
            val result = shop.openBooster(a,1)
            if (result.success) assertEquals(119L,result.newGoldBalance)
        })
        verify("(SELECT locked_gold=70 AND (gold,token) IN ((119,72),(100,71)) FROM user_data WHERE user_id='$a')")
        debug.changeCurrency(a,"gold",101,true)
        val purchase = shop.openBooster(a,1)
        assertEquals(120L,purchase.newGoldBalance)
        assertEquals(5000000001L,purchase.cards.single().player!!.id)
        verify("""NOT EXISTS(SELECT id,user_id,obtained_at FROM user_card EXCEPT TABLE user_card_owner)""")
        val count = progression.appearances(a).size
        debug.changeCurrency(a,"gold",100,true)
        val before = UserService(users, profileRules).findDataById(a)
        assertFalse(shop.openBooster(a,1).success)
        assertEquals(count, progression.appearances(a).size)
        assertEquals(before, UserService(users, profileRules).findDataById(a))
        race({ assertFailsWith<DebugActionException> { debug.changeCurrency(a,"gold",-31) } },
             { assertFailsWith<DebugActionException> { debug.changeCurrency(a,"gold",69,true) } })
        assertEquals(before, UserService(users, profileRules).findDataById(a))
        debug.changeCurrency(a,"gold",-30)
        verify("(SELECT gold=locked_gold FROM user_data WHERE user_id='$a')")
    }

    @Test fun a4() = scenario {
        val waits = ConcurrentLinkedQueue<Long>()
        repeat(30) {
            marketWrite {
                owners(listOf(a))
                users.findByIdForUpdate(a)
            }
        }
        for (shared in listOf(false,true)) for (global in listOf(false,true)) {
            waits.clear()
            val start = System.nanoTime()
            race(*listOf(a,b,c).map { owner -> {
                val user = if (shared) a else owner
                repeat(40) {
                    marketWrite {
                        val t = System.nanoTime()
                        if (global) query("SELECT pg_advisory_xact_lock(20261225,2)") {}
                        owners(listOf(user))
                        val account = users.findByIdForUpdate(user)!!
                        waits.add(System.nanoTime()-t)
                        adjust(account,1,false,true)
                    }
                }
            } }.toTypedArray())
            println("shared=$shared global=$global ops/s=${120000000000L/(System.nanoTime()-start)} meanUs=${waits.average()/1000} p95Us=${waits.sorted()[113]/1000} attempts=${waits.size}")
        }
        verify("(SELECT sum(gold)=580 FROM user_data)")
    }

    private val teams = LineupService(6)
    private val instant = java.time.Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS)

    private fun Connection.trade(id: Long, owner: UUID, vararg lot: Long) {
        sql("""BEGIN; INSERT INTO ad(id,user_id,state_id,begin_at,end_at,is_anonymous)
            VALUES($id,'$owner',2,'$instant'::timestamptz-interval '30 min','$instant'::timestamptz+interval '30 min',false);
            INSERT INTO ad_trade VALUES($id); COMMIT""")
        marketWrite(graph=true, clock={ instant }) { market.publish(this,id,owner,lot.toList()) }
    }

    private fun Connection.offer(id: Long, root: Long, owner: UUID, vararg lot: Long, rejected: Boolean = false) {
        sql("""INSERT INTO trade_offer(id,ad_id,user_id,state_id,is_anonymous)
            VALUES($id,$root,'$owner',${if (rejected) 3 else 1},false);
            INSERT INTO to_form SELECT $id,unnest(ARRAY[${lot.joinToString()}])""")
    }

    private fun exchange(ad: Long, buyer: UUID, offer: Long) = marketWrite(graph=true, clock={ instant }) {
        market.transfer(this,ad,buyer,offer)
        ids("DELETE FROM ad WHERE id=? RETURNING id",ad).single()
    }

    @Test fun b1() = scenario {
        sql("UPDATE user_card SET matches_played=7 WHERE id=10")
        trade(3,a,10)
        assertTrue(progression.setFavorite(a,10,true))
        assertTrue(teams.requireMatchTeam(a,1).any { it.cardId == 10L })
        val saved = teams.save(a,null,Draft("Banc",listOf(Placement(1,10))))
        teams.duplicate(a,saved.team!!.id)
        assertEquals(TechniqueLearningResult.Rejected,progression.learnTechnique(a,10,1))
        assertNull(progression.transferTechniques(a,10,11))
        assertNull(progression.transferTechniques(a,11,10))
        for ((target,donor) in listOf(10L to 11L,11L to 10L))
            assertFalse(teams.fuse(a,FusionRequest(target,5000000001,listOf(donor),emptyList(),Cosmetic.isFoil)))
        assertFailsWith<DebugActionException> { debug.removePlayer(a,10) }
        assertFailsWith<DebugActionException> { debug.setMastery(a,10,1,DebugMasteryDTO(0,0)) }
        verify("(SELECT quantity_held=2 FROM inventory_technique) AND (SELECT token=71 FROM user_data WHERE user_id='$a')")
        verify("(SELECT matches_played=7 AND is_favorite FROM user_card WHERE id=10)")
        marketWrite(evolution=true) { played(a,listOf(10)) }
        debug.addPlayers(b,5000000001,2)
        verify("(SELECT count(*)=2 FROM user_card_owner WHERE user_card_id IN (1,2))")
        offer(1,3,b,1)
        exchange(3,b,1)
        verify("(SELECT matches_played=8 AND NOT is_favorite AND is_prismatic AND user_id='$b' FROM user_card WHERE id=10)")
        verify("(SELECT mastery_progress=31 FROM technique_learnt WHERE user_card_id=10)")
        verify("NOT EXISTS(SELECT FROM lineup_player WHERE card_id=10)")
        verify("(SELECT bool_and(sale_available_at='$instant'::timestamptz+interval '72 hours') FROM user_card WHERE id IN (1,10))")
    }

    @Test fun b2() = scenario {
        debug.addPlayers(b,5000000001,1)
        debug.addPlayers(c,5000000001,1)
        trade(3,b,1)
        trade(4,c,2)
        offer(1,3,a,10,11)
        offer(2,4,a,12,10)
        offer(3,3,a,10,rejected=true)
        assertFailsWith<IllegalStateException> {
            marketWrite(graph=true) {
                market.validate(this,3,1,1)
                check(ids("SELECT id FROM trade_offer WHERE id=2").isEmpty())
                error("failure after cleanup")
            }
        }
        verify("(SELECT count(*)=3 FROM trade_offer) AND (SELECT count(*)=5 FROM to_form)")
        val wins = ConcurrentLinkedQueue<Long>()
        fun validate(id: Long) {
            try {
                marketWrite(graph=true) { market.validate(this,id+2,id,1) }
                wins.add(id)
            } catch (_: MarketConflict) {}
        }
        race({ validate(1) }, { validate(2) })
        assertEquals(1,wins.size)
        verify("(SELECT count(*)=2 FROM trade_offer) AND (SELECT count(*)=3 FROM to_form)")
        verify("(SELECT state_id=2 FROM trade_offer WHERE id=${wins.single()})")
        verify("(SELECT state_id=3 FROM trade_offer WHERE id=3)")
        verify("(SELECT count(*)=2 FROM user_card WHERE id IN (10,11,12) AND is_locked)")
        assertFailsWith<MarketConflict> { marketWrite(graph=true) { market.releaseOffer(this,3,3,false) } }
        assertFailsWith<MarketConflict> { marketWrite(graph=true) { played(a,listOf(999)) } }
        verify("(SELECT is_locked FROM user_card WHERE id=14)")
    }

    @Test fun b3() = scenario {
        debug.addPlayers(b,5000000001,1)
        debug.addPlayers(c,5000000001,2)
        trade(3,a,10)
        offer(1,3,b,1)
        race({ teams.save(a,null,Draft("Concurrent", listOf(Placement(1,10)))) }, { exchange(3,b,1) })
        verify("NOT EXISTS(SELECT FROM lineup_player WHERE card_id=10)")
        trade(4,c,2)
        offer(2,4,b,10)
        exchange(4,b,2)
        trade(5,a,11)
        offer(3,5,c,3,10)
        assertFailsWith<MarketConflict> { exchange(5,c,3) }
        verify("(SELECT count(*)=3 FROM user_card_owner WHERE user_card_id=10)")
        verify("(SELECT bool_and(user_id='$c') FROM user_card WHERE id IN (3,10))")
        verify("(SELECT user_id='$a' AND is_locked FROM user_card WHERE id=11)")
        verify("(SELECT count(*)=2 FROM lineup_player WHERE card_id=11) AND (SELECT count(*)=2 FROM technique_learnt)")
    }

    @Test fun b4() = scenario {
        debug.addPlayers(b,5000000001,1)
        trade(3,b,1)
        offer(1,3,a,10,11)
        offer(2,3,a,10,rejected=true)
        debug.setMastery(a,10,1,DebugMasteryDTO(3,0))
        verify("(SELECT is_maxed AND is_upgraded FROM user_card WHERE id=10)")
        verify("(SELECT bool_and(version=2 AND updated_at>created_at) FROM trade_offer)")
        assertFailsWith<MarketConflict> { marketWrite(graph=true) { market.validate(this,3,1,1) } }
        assertFailsWith<IllegalStateException> {
            marketWrite(graph=true) {
                market.validate(this,3,1,2)
                error("rollback")
            }
        }
        verify("(SELECT state_id=1 AND version=2 FROM trade_offer WHERE id=1)")
        assertNotNull(progression.transferTechniques(a,10,11))
        assertIs<TechniqueLearningResult.Success>(progression.learnTechnique(a,10,1))
        trade(4,a,10)
        verify("NOT EXISTS(SELECT FROM trade_offer WHERE id=1)")
        debug.addPlayers(c,5000000001,1)
        offer(3,4,c,2)
        exchange(4,c,3)
        verify("(SELECT state_id=3 AND version>2 FROM trade_offer WHERE id=2)")
        debug.removePlayer(c,10)
        verify("NOT EXISTS(TABLE trade_offer) AND NOT EXISTS(SELECT FROM user_card_owner WHERE user_card_id=10)")
        offer(4,3,a,11,12)
        assertTrue(teams.fuse(a,FusionRequest(12,5000000001,listOf(11),emptyList(),Cosmetic.isFoil)))
        verify("NOT EXISTS(TABLE trade_offer) AND (SELECT count(*)=1 FROM user_card_owner WHERE user_card_id=12)")
    }

    @Test fun b5() = scenario {
        fun end(id: Long, cancel: Boolean = false) = marketWrite(graph=true,clock={ instant }) {
            market.unsold(this,id,cancel)
            ids("DELETE FROM ad WHERE id=? RETURNING id",id).single()
        }
        trade(3,a,10)
        trade(4,a,11)
        trade(5,a,12)
        trade(6,a,13)
        sql("UPDATE ad SET state_id=1,begin_at=begin_at+interval '1 hour',end_at=end_at+interval '1 hour' WHERE id=3")
        end(3,true)
        end(4)
        debug.addPlayers(b,5000000001,1)
        sql("UPDATE user_card SET sale_available_at='$instant'::timestamptz+interval '1 hour' WHERE id=1")
        for (withdraw in listOf(false,true)) {
            val root = if (withdraw) 6L else 5L
            offer(root,root,b,1)
            marketWrite(graph=true) { market.validate(this,root,root,1) }
            if (withdraw) sql("UPDATE ad SET state_id=3,decision_at=end_at+interval '1 hour' WHERE id=6")
            marketWrite(graph=true) { market.releaseOffer(this,root,root,withdraw) }
            end(root)
        }
        end(1)
        verify("(SELECT sale_available_at IS NULL FROM user_card WHERE id=11)")
        verify("(SELECT sale_available_at='$instant'::timestamptz+interval '1 hour' FROM user_card WHERE id=1)")
        verify("(SELECT bool_and(sale_available_at IS NOT DISTINCT FROM '$instant'::timestamptz+interval '72 hours') FROM user_card WHERE id IN (10,12,13,21))")
        marketWrite(clock={ instant }) {
            assertEquals(CardBlock.COOLDOWN,market.unavailable(this,a,listOf(10),true)[10])
            assertTrue(market.unavailable(this,a,listOf(10),false).isEmpty())
        }
        marketWrite(clock={ instant + rules.cooldown }) { assertTrue(market.unavailable(this,a,listOf(10),true).isEmpty()) }
    }


    @Test fun acquisitionGuard() {
        for (commit in listOf(false,true)) MarketPostgresTest().database {
            verify("NOT EXISTS(TABLE market_activity) AND NOT EXISTS(TABLE ad)")
            sql("""SET ROLE service_role; BEGIN;
                INSERT INTO user_card(user_id,player_card_id,is_locked,is_favorite) VALUES('$b',2,false,false);
                ${if (commit) "COMMIT" else "ROLLBACK"}; RESET ROLE""")
            verify("EXISTS(TABLE market_activity)=$commit")
            val rollback = File("rollback/20261225154404_market.sql").readText()
            if (commit) {
                val failure = assertFailsWith<java.sql.SQLException> { sql(rollback) }
                assertContains(failure.message!!,"rollback refused")
                sql("ROLLBACK")
            } else {
                sql(rollback)
                verify("to_regclass('market_activity') IS NULL")
            }
        }
    }


    @Test fun bidAtAdmission() = scenario {
        var time = instant
        val deadlines = MarketDeadlines(rules, MarketNotifications(rules)) { time }
        sql("""UPDATE ad SET begin_at='$instant'::timestamptz-interval '31 minutes',
            end_at='$instant'::timestamptz+interval '1 second' WHERE id=1""")
        marketWrite(graph=true,clock={ time }) {
            val root = deadlines.current(this,1,a)
            val admitted = root.effectiveAt
            time = root.window.end
            with(GoldService(users)) { changeLeader(1,null,Leader(a,30), admittedAt=admitted) }
            val end = root.window.extended(admitted,rules).end
            ids("UPDATE ad SET end_at=? WHERE id=1 RETURNING id",end)
        }
        verify("(SELECT created_at='$instant' AND end_at=created_at+interval '60 seconds' FROM bid JOIN ad ON auction_id=ad.id)")
    }

    @Test fun c1() = scenario {
        val window = rules.schedule(instant,720,720)
        assertEquals(instant.plusSeconds(86400),window.end)
        assertFails { rules.schedule(instant,720,721) }
        assertFails { rules.schedule(instant,721,30) }
        assertFails { rules.schedule(instant,0,29) }
        val short = rules.schedule(instant,0,30)
        assertEquals(short,short.extended(short.end.minusSeconds(60),rules))
        val extended = short.extended(short.end.minusSeconds(20),rules)
            .extended(short.end.plusSeconds(25),rules)
        assertEquals(short.end.plusSeconds(85),extended.end)
        assertEquals(instant.plusSeconds(3770),extended.decision(rules))
        assertEquals(window.end.plusSeconds(7200),window.decision(rules))
        assertFailsWith<MarketConflict> { extended.extended(extended.end,rules) }
        assertEquals(104L,rules.nextPrice(99))
        assertEquals(158L,rules.nextPrice(150))
        assertFailsWith<ArithmeticException> { rules.nextPrice(Long.MAX_VALUE) }
        assertFails { OfferState.from(0) }
        assertFails { AdState.from(4) }

        val time = java.util.concurrent.atomic.AtomicReference(short.begin)
        sql("BEGIN; SELECT id FROM ad WHERE id=1 FOR UPDATE")
        val executor = Executors.newSingleThreadExecutor()
        try {
            val waiter = executor.submit<Boolean> {
                marketWrite(graph=true,clock=time::get) {
                    ids("SELECT id FROM ad WHERE id=1 FOR UPDATE")
                    short.open(now())
                }
            }
            val until = System.nanoTime()+TimeUnit.SECONDS.toNanos(5)
            createStatement().use { st ->
                while (true) {
                    val blocked = st.executeQuery("""SELECT EXISTS(SELECT FROM pg_stat_activity WHERE datname=current_database()
                        AND pg_backend_pid()=ANY(pg_blocking_pids(pid)))""").use { it.next() && it.getBoolean(1) }
                    if (blocked) break
                    assertTrue(System.nanoTime()<until)
                    Thread.sleep(5)
                }
            }
            time.set(short.end)
            sql("COMMIT")
            assertFalse(waiter.get(10,TimeUnit.SECONDS))
        } finally {
            sql("ROLLBACK")
            executor.shutdownNow()
        }
    }

    @Test fun c2() = scenario {
        var time = instant
        val notices = MarketNotifications(rules) { time }
        fun scheduler() = MarketDeadlines(rules,notices) { time }
        sql("""UPDATE ad SET state_id=1,begin_at='$instant'::timestamptz-interval '4 hours',
            end_at='$instant'::timestamptz-interval '3 hours' WHERE id=1;
            UPDATE ad SET begin_at='$instant'::timestamptz-interval '30 minutes',
            end_at='$instant'::timestamptz+interval '40 seconds' WHERE id=2""")
        assertFalse(scheduler().wake(1))
        verify("(SELECT state_id=1 FROM ad WHERE id=1)")
        var failOnce = true
        val handler: Transition = { root ->
            when (root.state) {
                AdState.SCHEDULED -> {
                    ids("UPDATE ad SET state_id=? WHERE id=? RETURNING id",AdState.ACTIVE.id,root.id)
                    revise(root.id)
                }
                AdState.ACTIVE -> {
                    ids("UPDATE ad SET state_id=?,decision_at=? WHERE id=? RETURNING id",
                        AdState.AWAITING_DECISION.id,root.window.decision(rules),root.id)
                    revise(root.id)
                }
                AdState.AWAITING_DECISION -> {
                    market.unsold(this,root.id,false)
                    notices.record(this,UUID(1,root.id),b,Outcome.AUCTION_UNSOLD,listOf(5000000001))
                    ids("DELETE FROM ad WHERE id=? RETURNING id",root.id)
                    if (failOnce) {
                        failOnce = false
                        error("before commit")
                    }
                }
            }
        }
        val first = scheduler()
        first.register(MarketType.AUCTION,handler)
        assertFalse(first.wake(2))
        assertFailsWith<IllegalStateException> { first.wake(1) }
        verify("(SELECT state_id=1 AND version=1 FROM ad WHERE id=1) AND NOT EXISTS(TABLE market_notification)")
        val second = scheduler()
        second.register(MarketType.AUCTION,handler)
        race({ first.wake(1) }, { second.wake(1) })
        assertFalse(second.wake(1))
        verify("(SELECT count(*)=1 FROM market_notification) AND NOT EXISTS(SELECT FROM ad WHERE id=1)")
        time = instant.plusSeconds(8000)
        runBlocking {
            val job = second.start(this)
            try {
                withTimeout(5000) { while (notices.pending(b).size != 2) delay(20) }
            } finally { job.cancelAndJoin() }
            assertTrue(job.isCompleted)
        }
        verify("NOT EXISTS(TABLE ad) AND (SELECT count(*)=2 FROM market_notification)")
        trade(10,a,10)
        second.register(MarketType.TRADE) {
            market.unsold(this,it.id,false)
            ids("DELETE FROM ad WHERE id=? RETURNING id",it.id)
        }
        val commands = MarketCommands(rules) { time }
        val late = assertFailsWith<MarketConflict> {
            second.guarded {
                commands.execute(c,commands.issue(time),"late",buildJsonObject { put("ad","10") }) {
                    second.current(this,10,c)
                    error("late command ran")
                }
            }
        }
        assertEquals("phase_changed",late.code)
        verify("NOT EXISTS(TABLE ad) AND NOT EXISTS(TABLE market_command)")
        verify("(SELECT NOT is_locked FROM user_card WHERE id=10)")
    }

    @Test fun c3() = scenario {
        var time = instant
        val commands = MarketCommands(rules) { time }
        val id = commands.issue(instant)
        val calls = AtomicInteger()
        val sent = AtomicInteger()
        val listener: (Invalidation) -> Unit = {
            sent.incrementAndGet()
            error("after commit")
        }
        fun execute(key: UUID = id, value: Long = 1, fail: Boolean = false) =
            commands.execute(a,key,"credit",buildJsonObject { put("amount",value.toString()) }) {
                calls.incrementAndGet()
                owners(listOf(a))
                adjust(users.findByIdForUpdate(a)!!,value,false,true)
                if (fail) error("abort")
            }
        MarketEvents.listeners.add(listener)
        try {
            assertFailsWith<IllegalStateException> { execute(fail=true) }
            assertEquals(0,sent.get())
            verify("NOT EXISTS(TABLE market_command) AND (SELECT gold=100 FROM user_data WHERE user_id='$a')")
            race({ execute() }, { execute() })
            assertEquals(2,calls.get())
            assertEquals(1,sent.get())
            assertEquals(buildJsonObject { put("ok",true) },execute())
            assertFailsWith<MarketConflict> { execute(value=2) }
            verify("(SELECT count(*)=1 FROM market_command) AND (SELECT gold=101 FROM user_data WHERE user_id='$a')")
            time += rules.validity
            MarketNotifications(rules) { time }.purge()
            verify("NOT EXISTS(TABLE market_command)")
            assertFailsWith<MarketConflict> { execute() }
            assertEquals(2,calls.get())
            var attempts = 0
            marketWrite {
                events += Invalidation("balance",a)
                when (++attempts) {
                    1 -> throw java.sql.SQLException("retry", "40001")
                    2 -> throw java.sql.SQLException("retry", "40P01")
                    else -> Unit
                }
            }
            assertEquals(3,attempts)
            assertEquals(2,sent.get())
        } finally { MarketEvents.listeners.remove(listener) }
    }

    @Test fun c4() = scenario {
        var time = instant
        val notices = MarketNotifications(rules) { time }
        bid(1,50)
        val event = UUID.randomUUID()
        val emitted = mutableListOf<Invalidation>()
        val listener: (Invalidation) -> Unit = { emitted.add(it) }
        MarketEvents.listeners.add(listener)
        try {
            assertFailsWith<IllegalStateException> {
                marketWrite {
                    notices.record(this,event,a,Outcome.AUCTION_WON,listOf(5000000001),50)
                    error("rollback")
                }
            }
            assertTrue(emitted.isEmpty())
            assertTrue(notices.pending(a).isEmpty())
            marketWrite(graph=true,clock={ time }) {
                repeat(2) { notices.record(this,event,a,Outcome.AUCTION_WON,listOf(5000000001),50) }
                notices.record(this,event,b,Outcome.AUCTION_SOLD,listOf(5000000001),50)
                with(GoldService(users)) { changeLeader(1,Leader(a,50),null,sell=true) }
                market.transfer(this,1,a)
                ids("DELETE FROM ad WHERE id=1 RETURNING id")
                assertTrue(emitted.isEmpty())
            }
            assertEquals(2,emitted.count { it.topic=="notices" })
            marketWrite(graph=true) {
                market.unsold(this,2,true)
                ids("DELETE FROM ad WHERE id=2 RETURNING id")
                events += Invalidation("cancelled",c)
            }
            assertTrue(notices.pending(c).isEmpty())
            val won = notices.pending(a).single()
            assertEquals(won,notices.pending(a).single())
            assertEquals("50",won.payload.getValue("amount").jsonPrimitive.content)
            assertFalse(won.payload.toString().contains(b.toString()))
            val sold = notices.pending(b).single()
            notices.acknowledge(a,setOf(sold.id.toLong(),won.id.toLong()))
            assertTrue(notices.pending(a).isEmpty())
            time += Duration.ofDays(7).minusMillis(1)
            assertEquals(sold,notices.pending(b).single())
            time = instant + Duration.ofDays(7)
            assertTrue(notices.pending(b).isEmpty())
            notices.purge()
            verify("NOT EXISTS(TABLE market_notification)")
        } finally { MarketEvents.listeners.remove(listener) }
    }


    @Test fun outbidAndIntegrity() = scenario {
        bid(1,30)
        bid(2,40)
        debug.changeCurrency(c,"gold",100,true)
        marketWrite(graph=true) {
            with(GoldService(users)) { changeLeader(1, Leader(a,30), Leader(c,50)) }
        }
        verify("""NOT EXISTS(SELECT FROM user_data u WHERE locked_gold<>(
            SELECT coalesce(sum(amount),0) FROM bid JOIN ad_auction ON auction_id=ad_id
            AND amount=current_price WHERE bid.user_id=u.user_id))""")
        verify("(SELECT locked_gold=40 FROM user_data WHERE user_id='$a')")
        verify("(SELECT locked_gold=50 FROM user_data WHERE user_id='$c')")
        for ((statement,code) in listOf(
            "INSERT INTO to_sell VALUES(1,22) RETURNING ad_id" to "card_engaged",
            "INSERT INTO to_sell VALUES(1,999) RETURNING ad_id" to "selection_changed",
            "UPDATE user_data SET locked_gold=gold+1 RETURNING gold" to "insufficient_gold"
        )) {
            assertEquals(code,assertFailsWith<MarketConflict> { marketWrite { ids(statement) } }.code)
        }
        assertFailsWith<java.sql.SQLException> { marketWrite { ids("UPDATE ad SET version=0 RETURNING id") } }
    }

}
