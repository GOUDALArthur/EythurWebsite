package com.example.inazuma.service

import com.example.inazuma.repository.*
import com.example.inazuma.dto.DebugMasteryDTO
import java.io.File
import java.sql.Connection
import java.sql.SQLException
import java.util.UUID
import java.util.concurrent.*
import kotlin.test.*

internal class TechniqueStockTest : MarketScenario() {
    private val inventory = InventoryTechniqueRepository()
    private val cards = UserCardRepository()
    private val models = TechniqueCardRepository()
    private val learning = TechniqueLearningRepository()
    private val service = InventoryTechniqueService(inventory)
    private val progression = UserCardService(cards, service, models, learning, users,
        TechniqueLearningPricing(io.ktor.server.config.HoconApplicationConfig(
            com.typesafe.config.ConfigFactory.parseResources("technique-learning.conf").getConfig("inazuma.technique-learning"))))
    private val debug = DebugService(PlayerCardRepository(), models, cards, inventory, learning, users, progression)
    private val migration = "20261229120000_technique_stock.sql"
    private val up = File("migrations/$migration").readText()
    private val down = File("rollback/$migration").readText()
    private val before = File("src/test/resources/technique-11b.sql").readText()
    private val pair = "user_id='$a' AND card_id=1"

    private fun Connection.failSql(statement: String, state: String? = null) {
        val e = assertFailsWith<SQLException> { sql(statement) }
        if (state != null) assertEquals(state, e.sqlState, e.message)
        sql("ROLLBACK")
    }
    private fun Connection.value(statement: String) = createStatement().use { st ->
        st.executeQuery(statement).use { check(it.next()); it.getString(1) }
    }
    private fun stock() = marketWrite { inventory.getAllForUser(a)[1L]!! }
    private fun bind(n: Long, approved: Long = n) = marketWrite(graph = true) {
        owners(listOf(a))
        TechniqueStock(this, inventory, a, setOf(1L)).bind(listOf(1L to n), mapOf(1L to approved))
    }
    private fun Connection.trade(id: Int, seller: UUID = b) {
        sql("""BEGIN; INSERT INTO ad(id,user_id,state_id,begin_at,end_at,is_anonymous)
          VALUES($id,'$seller',2,now(),now()+interval '6 hours',false);
          INSERT INTO ad_trade VALUES($id); COMMIT""")
    }
    private fun Connection.offer(n: Int = 1) {
        trade(90)
        sql("""INSERT INTO trade_offer(id,ad_id,user_id,state_id,is_anonymous) VALUES(91,90,'$a',1,false);
            INSERT INTO to_form_technique VALUES(91,1,$n)""")
    }
    private fun reserve(n: Int = 1) = marketWrite(graph = true) {
        owners(listOf(a,b))
        ids("SELECT id FROM ad WHERE id=90 FOR UPDATE")
        ids("SELECT id FROM trade_offer WHERE id=91 FOR UPDATE")
        val snapshot = TechniqueStock(this, inventory, a, setOf(1L))
        if (snapshot.values.getValue(1L).tradable < n) return@marketWrite false
        snapshot.takeFree(1L, n, 91L)
        ids("UPDATE trade_offer SET state_id=2 WHERE id=91 AND state_id=1 RETURNING id").single()
        true
    }

    @Test fun B01_schemaRightsAndRoundTrip() {
        var witness = ""
        repeat(2) { copy ->
            MarketPostgresTest().database {
                sql(before)
                sql("""INSERT INTO technique_card VALUES(1,'x',true,1,1,1);
                    INSERT INTO inventory_technique VALUES('$a',1,5,0,'2026-03-20 12:00+02')""")
                val snapshot = """SELECT concat((SELECT jsonb_agg(to_jsonb(i)) FROM inventory_technique i),
                    (SELECT jsonb_agg(to_jsonb(u) ORDER BY id) FROM user_card u),
                    (SELECT jsonb_agg(to_jsonb(l) ORDER BY user_card_id) FROM technique_learnt l))"""
                val old = value(snapshot)
                if (copy == 0) witness = value("SELECT row(user_id,card_id,quantity_obtained,quantity_held,obtained_at)::text FROM inventory_technique")
                else assertEquals(witness, value("SELECT row(user_id,card_id,quantity_obtained,quantity_held,obtained_at)::text FROM inventory_technique"))
                failSql("INSERT INTO inventory_technique VALUES('$a',1,2)", "23505")
                failSql("INSERT INTO inventory_technique VALUES('$a',2,2)", "23503")
                failSql("UPDATE inventory_technique SET quantity_held=6", "23514")
                failSql("UPDATE inventory_technique SET quantity_obtained=32768", "22003")
                sql(up)
                for (role in listOf("anon","authenticated","market_inherited")) {
                    verify("""NOT EXISTS (SELECT FROM unnest(ARRAY['inventory_technique','technique_spend','technique_delay',
                        'technique_allocation','trade_wish_technique','to_form_technique','to_sell_technique',
                        'auction_sale_technique','booster_receipt']) t WHERE has_table_privilege('$role',t,'SELECT,INSERT,UPDATE,DELETE'))
                        AND NOT has_function_privilege('$role','technique_stock(uuid,timestamptz)','execute')""")
                }
                verify("has_table_privilege('service_role','technique_spend','INSERT') AND NOT has_table_privilege('service_role','technique_spend','DELETE')")
                failSql("UPDATE inventory_technique SET quantity_consumed=-1","23514")
                failSql("UPDATE inventory_technique SET quantity_bound=1","23514")
                failSql("UPDATE inventory_technique SET quantity_held=5,quantity_consumed=2147483647","23514")
                sql(down)
                assertEquals(old,value(snapshot))
                verify("(SELECT pg_typeof(quantity_held)='smallint'::regtype FROM inventory_technique)")
                sql(up)
                verify("(SELECT quantity_held=0 AND quantity_obtained=5 AND obtained_at='2026-03-20 10:00Z' FROM inventory_technique)")
            }
        }
    }

    @Test fun rejectUnexpectedSchemaAndUnrepairableRows() = MarketPostgresTest().database {
        sql(before)
        sql("INSERT INTO technique_card VALUES(1,'x',true,1,1,1)")
        sql("INSERT INTO inventory_technique(user_id,card_id,quantity_obtained,quantity_held) VALUES('$a',1,5,-1)")
        failSql(up,"23514")
        verify("(SELECT quantity_held=-1 FROM inventory_technique) AND to_regclass('technique_spend') IS NULL")
        sql("ALTER TABLE inventory_technique ALTER COLUMN obtained_at DROP NOT NULL")
        failSql(up,"P0001")
        verify("(SELECT quantity_held=-1 FROM inventory_technique)")
    }

    @Test fun B02_decision339() = MarketPostgresTest().database {
        sql(before)
        sql("""INSERT INTO technique_card SELECT i,'x',true,1,1,1 FROM generate_series(1,3)i;
            -- Same balances from consumption, manual reduction and unknown legacy history.
            INSERT INTO inventory_technique SELECT '$a',i,5,5,'2026-01-02 00:00Z' FROM generate_series(1,2)i;
            UPDATE inventory_technique SET quantity_held=quantity_held-1 WHERE card_id=1;
            UPDATE inventory_technique SET quantity_held=quantity_held-1 WHERE card_id=1;
            UPDATE inventory_technique SET quantity_held=3 WHERE card_id=2;
            INSERT INTO inventory_technique VALUES('$a',3,5,3,'2026-01-02 00:00Z')""")
        fun preserved() = verify("""(SELECT count(*)=3 AND bool_and(quantity_obtained=5 AND quantity_held=3
            AND obtained_at='2026-01-02 00:00Z') FROM inventory_technique)
            AND (SELECT sum(mastery_progress)=42 FROM technique_learnt)""")
        preserved()
        sql(up.substringBefore("CREATE TABLE IF NOT EXISTS to_form_technique") + "ROLLBACK")
        preserved()
        sql(up)
        preserved()
        verify("(SELECT bool_and(quantity_consumed=0 AND quantity_bound=0) FROM inventory_technique)")
        sql("""UPDATE inventory_technique SET quantity_consumed=1,quantity_held=2 WHERE card_id=1;
            UPDATE inventory_technique SET quantity_bound=1 WHERE card_id=2""")
        sql(up.substringBefore("CREATE TABLE IF NOT EXISTS to_form_technique") + "ROLLBACK")
        sql(up)
        verify("""(SELECT sum(quantity_consumed)=1 AND sum(quantity_bound)=1 AND sum(quantity_held)=8
            AND sum(quantity_obtained)=15 AND bool_and(obtained_at='2026-01-02 00:00Z') FROM inventory_technique)""")
        failSql(down,"P0001")
    }

    @Test fun B03_concurrentFirstCreditAndBoosterReceipt() = scenario {
        fun credit(n: Int) = marketWrite { owners(listOf(b)); inventory.credit(this,b,1,n) }
        race({ credit(2) }, { credit(3) })
        verify("(SELECT count(*)=1 AND sum(quantity_obtained)=5 AND sum(quantity_held)=5 FROM inventory_technique WHERE user_id='$b')")
        // Both ranks must grant two techniques, even if the opening evolves.
        sql("UPDATE technique_card SET rarity_id=5; UPDATE booster SET technique_number=2 WHERE id IN (1,2)")
        val shop = BoosterService(BoosterRepository(), PlayerCardRepository(), models, cards, service, users)
        val op = UUID.randomUUID()
        val first = shop.openBooster(a,1,op)
        assertTrue(first.success)
        assertEquals(first,shop.openBooster(a,1,op))
        assertFalse(shop.openBooster(a,2,op).success)
        assertEquals(2, first.cards.count { it.type == "Technique" })
        val forceEvolution = object : kotlin.random.Random() {
            override fun nextBits(bitCount: Int) = 0
        }
        val second = BoosterService(BoosterRepository(), PlayerCardRepository(), models, cards, service, users,
            forceEvolution).openBooster(a,1,UUID.randomUUID())
        assertTrue(second.success)
        assertTrue(second.evolved.any { it })
        assertEquals(2, second.cards.count { it.type == "Technique" })
        verify("(SELECT count(*)=2 FROM booster_receipt)")
        assertEquals(InventoryQuantities(6,6),stock())
        failSql(down,"P0001")
    }

    @Test fun B04_capacity() = scenario {
        sql("UPDATE inventory_technique SET quantity_obtained=32767,quantity_held=1")
        marketWrite { owners(listOf(a)); inventory.credit(this,a,1,1) }
        assertEquals(InventoryQuantities(32768,2),stock())
        failSql(down,"P0001")
        sql("UPDATE inventory_technique SET quantity_obtained=2147483647")
        assertFailsWith<SQLException> { marketWrite {
            owners(listOf(a,b))
            inventory.credit(this,b,1,1)
            inventory.credit(this,a,1,1)
        } }
        verify("NOT EXISTS(SELECT FROM inventory_technique WHERE user_id='$b')")
        assertEquals(2,stock().held)
    }

    @Test fun B05_learningReceipt() = scenario {
        sql("""INSERT INTO technique_card VALUES(72,'x',true,1,1,1);
           INSERT INTO inventory_technique(user_id,card_id,quantity_obtained,quantity_held) VALUES('$a',72,2,2)""")
        val op = UUID.randomUUID()
        fun learn() = progression.learnTechnique(a,10,72,op)
        val answers = ConcurrentLinkedQueue<TechniqueLearningResult>()
        race({ answers.add(learn()) }, { answers.add(learn()) })
        val receipt = assertIs<TechniqueLearningResult.Success>(answers.first())
        assertEquals(2, answers.size)
        assertEquals(receipt, answers.last())
        assertEquals(receipt, learn())
        assertEquals(TechniqueLearningResult.OperationConflict,progression.learnTechnique(a,10,1,op))
        assertEquals(TechniqueLearningResult.OperationConflict,progression.learnTechnique(a,11,72,op))
        verify("""(SELECT count(*)=1 FROM technique_spend) AND (SELECT token=69 FROM user_data WHERE user_id='$a')
            AND (SELECT mastery_progress=32 FROM technique_learnt WHERE user_card_id=10)
            AND (SELECT quantity_held=1 AND quantity_consumed=1 FROM inventory_technique WHERE card_id=72)""")
        assertEquals(InventoryQuantities(2,2),stock())
        assertTrue(bind(1))
        val beforeRetry = value("SELECT jsonb_agg(to_jsonb(i) ORDER BY card_id) FROM inventory_technique i")
        sql(up.substringBefore("CREATE TABLE IF NOT EXISTS to_form_technique") + "ROLLBACK")
        sql(up)
        assertEquals(beforeRetry,value("SELECT jsonb_agg(to_jsonb(i) ORDER BY card_id) FROM inventory_technique i"))
        assertEquals(receipt,learn())
        sql("UPDATE user_data SET token=0 WHERE user_id='$a'")
        assertEquals(TechniqueLearningResult.InsufficientTokens,progression.learnTechnique(a,10,1))
        debug.setMastery(a,10,1,DebugMasteryDTO(3,0))
        assertEquals(TechniqueLearningResult.Rejected,progression.learnTechnique(a,10,1))
        assertNotNull(progression.transferTechniques(a,10,11))
        assertEquals(InventoryQuantities(2,2,1),stock())
        verify("(SELECT sum(quantity_consumed)=1 FROM inventory_technique)")
    }

    @Test fun incompatibleLockedOrRemovedInstance() = scenario {
        sql("INSERT INTO technique VALUES(2); INSERT INTO technique_card VALUES(2,'x',true,2,1,1)")
        debug.changeManuscripts(a,2,1)
        assertEquals(TechniqueLearningResult.Rejected,progression.learnTechnique(a,10,2))
        assertEquals(TechniqueLearningResult.Rejected,progression.learnTechnique(a,14,1))
        verify("NOT EXISTS(TABLE technique_spend) AND (SELECT token=71 FROM user_data WHERE user_id='$a')")
        val id = UUID.randomUUID()
        val success = assertIs<TechniqueLearningResult.Success>(progression.learnTechnique(a,12,1,id))
        debug.removePlayer(a,12)
        verify("NOT EXISTS(SELECT FROM user_card WHERE id=12) AND (SELECT count(*)=1 FROM technique_spend)")
        assertEquals(success,progression.learnTechnique(a,12,1,id))
        assertEquals(InventoryQuantities(2,1,0,1),stock())
    }

    @Test fun B06_debug() = scenario {
        debug.changeManuscripts(a,1,4,true)
        assertTrue(bind(2))
        offer()
        assertTrue(reserve())
        assertFailsWith<DebugActionException> { debug.changeManuscripts(a,1,2,true) }
        debug.changeManuscripts(a,1,-1)
        debug.changeManuscripts(a,1,5,true)
        assertEquals(InventoryQuantities(6,5,2,0,1),stock())
    }

    @Test fun B07_sharedProgression() = scenario {
        debug.changeManuscripts(a,1,5,true)
        assertEquals(0,stock().bound)
        assertTrue(bind(3))
        assertIs<TechniqueLearningResult.Success>(progression.learnTechnique(a,10,1))
        assertEquals(InventoryQuantities(5,4,2,1),stock())
        assertTrue(bind(5))
        assertEquals(InventoryQuantities(5,4,4,1),stock())
        debug.changeManuscripts(a,1,1)
        assertEquals(1,stock().tradable)
        debug.changeManuscripts(a,1,-1)
        assertIs<TechniqueLearningResult.Success>(progression.learnTechnique(a,10,1))
        assertEquals(InventoryQuantities(6,3,3,2),stock())
    }

    @Test fun B08_discoveryAfterDeparture() = scenario {
        sql("UPDATE inventory_technique SET quantity_obtained=1, quantity_held=1")
        marketWrite(graph=true) {
            owners(listOf(a,b))
            TechniqueStock(this,inventory,a,setOf(1L)).adjust(1,0)
            inventory.credit(this,b,1,1)
        }
        assertEquals(InventoryQuantities(1,0),stock())
        assertFalse(bind(1))
        assertEquals(TechniqueLearningResult.Rejected, progression.learnTechnique(a,10,1))
        debug.changeManuscripts(a,1,1)
        assertEquals(InventoryQuantities(2,1),stock())
    }

    @Test fun B09_delayAndApproval() = scenario {
        sql("""UPDATE inventory_technique SET quantity_obtained=5,quantity_held=4,quantity_bound=1,quantity_consumed=1;
            INSERT INTO technique_delay(user_id,card_id,remaining,expires_at) VALUES
            ('$a',1,1,now()+interval '10 hours'),('$a',1,1,now()+interval '20 hours')""")
        offer()
        assertTrue(reserve())
        assertFalse(bind(3,0))
        assertEquals(2,stock().delayed)
        assertTrue(marketWrite(graph=true) {
            owners(listOf(a))
            TechniqueStock(this,inventory,a,setOf(1L)).bind(listOf(1L to 1L,1L to 2L),mapOf(1L to 1L))
        })
        assertEquals(InventoryQuantities(5,4,2,1,1,1,1),stock())
        verify("(SELECT expires_at>now()+interval '15 hours' FROM technique_delay)")
    }

    @Test fun B10_concurrentCollections() = scenario {
        debug.changeManuscripts(a,1,5,true)
        race({ assertTrue(bind(3)) }, { assertTrue(bind(5)) })
        assertTrue(bind(5))
        assertTrue(bind(3))
        assertEquals(5,stock().bound)
    }

    // Queue contenders behind a real lock and verify their order before releasing it.
    private fun Connection.ordered(first: () -> Unit, second: () -> Unit) {
        val workers = Executors.newFixedThreadPool(2)
        sql("BEGIN; SELECT pg_advisory_xact_lock(20261225,2)")
        try {
            val tasks = listOf(first,second).mapIndexed { i, work ->
                val job = workers.submit<Unit> { work() }
                val end = System.nanoTime()+TimeUnit.SECONDS.toNanos(8)
                while (value("""SELECT count(*) FROM pg_locks WHERE locktype='advisory'
                    AND classid=20261225 AND objid=2 AND NOT granted
                    AND database=(SELECT oid FROM pg_database WHERE datname=current_database())""").toInt() != i+1) {
                    if (job.isDone) job.get()
                    check(System.nanoTime() < end)
                }
                job
            }
            sql("COMMIT")
            tasks.forEach { it.get(15,TimeUnit.SECONDS) }
        } finally {
            sql("ROLLBACK")
            workers.shutdownNow()
        }
    }

    @Test fun B11_bothOrders() {
        for (learn in listOf(false,true)) for (reservationFirst in listOf(false,true)) scenario {
            debug.changeManuscripts(a,1,1,true)
            offer()
            val reservation = { assertEquals(reservationFirst,reserve()) }
            val other = {
                val ok = if (learn) progression.learnTechnique(a,10,1) is TechniqueLearningResult.Success else bind(1)
                assertEquals(!reservationFirst,ok)
            }
            if (reservationFirst) ordered(reservation,other) else ordered(other,reservation)
            val snapshot = stock()
            assertEquals(1,snapshot.bound+snapshot.reserved+snapshot.consumed)
            verify("(SELECT token=${if (learn && !reservationFirst) 69 else 71} FROM user_data WHERE user_id='$a')")
        }
    }

    @Test fun B12_atomicity() = scenario {
        fun attempt(fail: Boolean) = marketWrite(graph=true) {
            owners(listOf(a))
            val ok = TechniqueStock(this,inventory,a,setOf(1L,2L)).bind(
                listOf(1L to 1L,2L to 1L),mapOf(1L to 1L,2L to 1L))
            if (ok && fail) error("after binding")
            ok
        }
        assertFalse(attempt(false))
        assertEquals(0,stock().bound)
        sql("""INSERT INTO technique_card VALUES(2,'x',true,1,1,1);
            INSERT INTO inventory_technique(user_id,card_id,quantity_obtained,quantity_held) VALUES('$a',2,1,1);
            INSERT INTO technique_delay(user_id,card_id,remaining,expires_at) VALUES('$a',1,1,now()+interval '1 hour')""")
        assertFailsWith<IllegalStateException> { attempt(true) }
        assertEquals(InventoryQuantities(2,2,0,0,0,1),stock())
        assertTrue(attempt(false))
        assertTrue(attempt(false))
        verify("(SELECT sum(quantity_bound)=2 FROM inventory_technique) AND NOT EXISTS(TABLE technique_delay)")
        sql("""CREATE FUNCTION abort_receipt() RETURNS trigger LANGUAGE plpgsql AS
            'BEGIN RAISE EXCEPTION ''injected''; END';
            CREATE TRIGGER abort_spend BEFORE INSERT ON technique_spend FOR EACH ROW EXECUTE FUNCTION abort_receipt()""")
        assertFailsWith<SQLException> { progression.learnTechnique(a,10,1) }
        verify("""(SELECT token=71 FROM user_data WHERE user_id='$a') AND NOT EXISTS(TABLE technique_spend)
            AND (SELECT mastery_progress=31 FROM technique_learnt WHERE user_card_id=10)
            AND (SELECT quantity_bound=1 AND quantity_held=2 AND quantity_consumed=0 FROM inventory_technique WHERE $pair)""")
    }

    @Test fun mixedDelaysExactExpiry() = scenario {
        debug.changeManuscripts(a,1,7,true)
        assertTrue(bind(1))
        trade(10,a)
        sql("""UPDATE ad SET state_id=1,begin_at=now()+interval '1 hour',end_at=now()+interval '2 hours' WHERE id=10;
            INSERT INTO to_sell_technique VALUES(10,1,1);
            INSERT INTO technique_delay(user_id,card_id,remaining,expires_at) VALUES('$a',1,3,now()+interval '2 hours')""")
        offer(2)
        assertTrue(reserve(2))
        val s = stock()
        assertEquals(InventoryQuantities(7,7,1,0,3,3,2),s)
        assertEquals(listOf(4,3,2),listOf(s.learnable,s.tradable,s.publishable))
        verify("""(SELECT delayed=0 AND allocated=0 AND reserved=3
            FROM technique_stock('$a',(SELECT expires_at FROM technique_delay)))""")
        failSql("UPDATE technique_allocation SET quantity=3")
        failSql("UPDATE technique_delay SET remaining=1")
        failSql("UPDATE trade_offer SET user_id='$c'")
        failSql("UPDATE trade_offer SET state_id=3")
        failSql("UPDATE technique_allocation SET delay_id=1000","23503")
        sql("DELETE FROM trade_offer")
        assertEquals(InventoryQuantities(7,7,1,0,1,3,0),stock())
        sql("UPDATE ad SET state_id=2,begin_at=now()-interval '2 hours',end_at=now()-interval '1 hour'")
        assertEquals(1,stock().reserved)
        sql("UPDATE ad SET state_id=3,decision_at=now()+interval '1 hour'")
        assertEquals(1,stock().reserved)
        assertIs<TechniqueLearningResult.Success>(progression.learnTechnique(a,10,1))
        assertIs<TechniqueLearningResult.Success>(progression.learnTechnique(a,10,1))
        assertEquals(InventoryQuantities(7,5,0,2,1,2),stock())
    }

    @Test fun restoreLogicalSnapshotOnAnotherCopy() {
        var backup = ""
        var origin = ""
        MarketPostgresTest().database {
            origin = catalog
            sql(before)
            sql("""INSERT INTO technique_card VALUES(1,'x',true,1,1,1);
                INSERT INTO inventory_technique VALUES('$a',1,5,3,'2026-03-20 12:00+02')""")
            backup = value("SELECT jsonb_agg(to_jsonb(i)) FROM inventory_technique i")
            sql(up)
            sql("UPDATE inventory_technique SET quantity_bound=1")
            failSql(down,"P0001")
            verify("(SELECT quantity_bound=1 FROM inventory_technique)")
        }
        MarketPostgresTest().database {
            assertNotEquals(origin,catalog)
            sql(before)
            sql("INSERT INTO technique_card VALUES(1,'x',true,1,1,1)")
            prepareStatement("""INSERT INTO inventory_technique
                SELECT * FROM jsonb_populate_recordset(NULL::inventory_technique,?::jsonb)""").use {
                it.setString(1,backup)
                assertEquals(1,it.executeUpdate())
            }
            assertEquals(backup,value("SELECT jsonb_agg(to_jsonb(i)) FROM inventory_technique i"))
            println("Independent 11B inventory snapshot restored and compared")
        }
    }

    @Test fun delayedReleaseAndDeparture() {
        for (elapsed in listOf(71L,73L)) for (depart in listOf(false,true)) scenario {
            debug.changeManuscripts(a,1,7,true)
            val purchase = java.time.Instant.now().minus(java.time.Duration.ofHours(70))
            offer(3)
            sql("""INSERT INTO technique_delay(user_id,card_id,remaining,expires_at)
                VALUES('$a',1,2,'$purchase'::timestamptz+interval '72 hours')""")
            assertEquals(5,stock().publishable)
            assertTrue(reserve(3))
            assertEquals(4,stock().publishable)
            val event = purchase.plus(java.time.Duration.ofHours(elapsed))
            marketWrite(graph=true,clock={event}) {
                owners(listOf(a,b))
                ids("SELECT id FROM ad WHERE id=90 FOR UPDATE")
                ids("SELECT id FROM trade_offer WHERE id=91 FOR UPDATE")
                val snap = TechniqueStock(this,inventory,a,setOf(1L))
                assertEquals(3,snap.values.getValue(1L).reserved)
                assertEquals(if (elapsed==71L) 2 else 0,snap.values.getValue(1L).allocated)
                snap.releaseValidated(1,91,depart)
                ids("DELETE FROM trade_offer WHERE id=91 RETURNING id").single()
            }
            val result = marketWrite { inventory.getAllForUser(a,event).getValue(1L) }
            assertEquals(if (depart) 4 else 7,result.held)
            assertEquals(if (depart) 4 else if (elapsed==71L) 5 else 7,result.publishable)
            assertEquals(0,result.reserved)
        }
    }

    @Test fun malformedAllocationsAndMixedLots() = scenario {
        debug.changeManuscripts(a,1,20,true)
        offer(2)
        sql("""INSERT INTO technique_card VALUES(2,'x',true,1,1,1);
            INSERT INTO inventory_technique(user_id,card_id,quantity_obtained,quantity_held)
                VALUES('$a',2,5,5),('$b',1,5,5);
            INSERT INTO technique_delay(user_id,card_id,remaining,expires_at) VALUES
                ('$a',2,2,now()+interval '2 hours'),('$b',1,2,now()+interval '2 hours'),
                ('$a',1,2,now()+interval '2 hours')""")
        failSql("INSERT INTO technique_allocation VALUES(3,91,1,1)")
        assertTrue(reserve(2))
        failSql("INSERT INTO technique_allocation VALUES(1,91,1,1)")
        failSql("INSERT INTO technique_allocation VALUES(2,91,1,1)")
        failSql("INSERT INTO to_sell_technique VALUES(90,1,1)")
        failSql("UPDATE inventory_technique SET quantity_bound=19 WHERE $pair")
        failSql("UPDATE to_form_technique SET quantity=1 WHERE trade_offer_id=91")
        sql("INSERT INTO to_form_technique VALUES(91,2,3)")
        failSql("UPDATE to_form_technique SET quantity=15 WHERE technique_card_id=1")
        failSql(down,"P0001")
        sql("""BEGIN; DELETE FROM technique_allocation; UPDATE trade_offer SET state_id=3; COMMIT""")
        assertEquals(0,stock().reserved)
        assertEquals(2,stock().delayed)
        sql("""BEGIN; INSERT INTO ad(id,user_id,state_id,begin_at,end_at,is_anonymous)
            VALUES(15,'$a',2,now(),now()+interval '1 hour',false);
            INSERT INTO ad_auction VALUES(15,1,1,NULL,false); COMMIT""")
        failSql("INSERT INTO to_sell_technique VALUES(15,1,2)")
        sql("INSERT INTO to_sell_technique VALUES(15,1,1)")
        failSql("INSERT INTO to_sell VALUES(15,10)")
    }

    @Test fun groupedPlanAndLimits() = scenario {
        trade(10,a)
        sql("""INSERT INTO technique_card SELECT i,'x',true,1,1,1 FROM generate_series(2,501)i;
            INSERT INTO inventory_technique(user_id,card_id,quantity_obtained,quantity_held)
            SELECT md5(u::text)::uuid,i,20,20 FROM generate_series(1,100)u CROSS JOIN generate_series(1,500)i;
            INSERT INTO inventory_technique(user_id,card_id,quantity_obtained,quantity_held)
            SELECT '$a',i,20,20 FROM generate_series(2,501)i;
            INSERT INTO trade_wish_technique SELECT 10,i,100 FROM generate_series(1,16)i;
            INSERT INTO to_sell_technique VALUES(10,2,16);
            INSERT INTO technique_delay(user_id,card_id,remaining,expires_at)
              SELECT '$a',i,1,now()+interval '72 hours' FROM generate_series(3,302)i;
            ANALYZE technique_delay;
            ANALYZE inventory_technique""")
        failSql("INSERT INTO trade_wish_technique VALUES(10,17,1)")
        failSql("INSERT INTO to_sell_technique VALUES(10,3,1)")
        failSql("INSERT INTO auction_sale_technique(technique_card_id,quantity,price,sold_at) VALUES(2,2,10,now())")
        verify("(SELECT count(*)=501 FROM technique_stock('$a',now()))")
        verify("(SELECT sum(delayed)=300 AND sum(reserved)=16 FROM technique_stock('$a',now()))")
        val body = value("SELECT prosrc FROM pg_proc WHERE oid='technique_stock(uuid,timestamptz)'::regprocedure")
        createStatement().use { st ->
            st.executeQuery("EXPLAIN (ANALYZE,BUFFERS) " + body.replace("p_owner","'$a'::uuid").replace("p_at","now()")).use {
                while(it.next()) println(it.getString(1))
            }
        }
    }
}
