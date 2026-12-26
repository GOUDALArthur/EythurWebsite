package com.example.inazuma.service

import com.example.inazuma.database.InazumaDatabaseFactory as DB
import org.jetbrains.exposed.sql.transactions.transaction
import org.junit.Assume.assumeTrue
import java.io.File
import java.sql.DriverManager
import java.util.UUID
import kotlin.test.*

class LineupPostgresTest {
    @Test
    fun lifecycle() {
        val port = System.getenv("INAZUMA_TEST_PG_PORT")?.toIntOrNull()
        assumeTrue("Requires a local PostgreSQL test cluster", port != null)
        val url = "jdbc:postgresql://127.0.0.1:$port/"
        val database = "lineup_test_" + UUID.randomUUID().toString().replace("-", "")
        DriverManager.getConnection(url + "postgres", "postgres", "").use { admin ->
            val statement = admin.createStatement()
            statement.execute("CREATE DATABASE $database")
            try {
                DriverManager.getConnection(url + database, "postgres", "").use { conn ->
                    conn.createStatement().use {
                        it.execute(File("src/test/resources/lineup-fixture.sql").readText())
                        it.execute(File("migrations/20261221_teambuilder.sql").readText())
                        val migration = File("migrations/20261223112526_fusion.sql").readText()
                        it.execute(migration)
                        it.execute(File("rollback/20261223112526_fusion.sql").readText())
                        it.execute(migration)
                        // Legacy fixture predates the market. No associations during this suite.
                        it.execute("""
                            CREATE TABLE to_sell(ad_id bigint,user_card_id bigint);
                            CREATE TABLE ad(id bigint,state_id bigint,end_at timestamptz);
                            CREATE TABLE trade_offer(id bigint,ad_id bigint,state_id bigint);
                            CREATE TABLE to_form(trade_offer_id bigint,user_card_id bigint)
                        """)
                    }
                }
                DB.init(url + database, "postgres", "")
                verifyLifecycle()
                verifyFusion()
                DriverManager.getConnection(url + database, "postgres", "").use { conn ->
                    val failure = assertFailsWith<java.sql.SQLException> {
                        conn.createStatement().use { it.execute(File("rollback/20261223112526_fusion.sql").readText()) }
                    }
                    assertEquals("P0001", failure.sqlState)
                }
            } finally {
                statement.execute("DROP DATABASE $database WITH (FORCE)")
            }
        }
    }

    private fun verifyLifecycle() {
        val service = LineupService(6)
        val a = UUID(0, 1)
        val b = UUID(0, 2)
        fun sql(q:String)=transaction(DB.db) { exec(q)}
        sql("insert into user_card(id,user_id,player_card_id,is_upgraded) values(52,'$a',2,true) on conflict do nothing")
        sql("update player_variant set player_id=2 where id=51")
        val inv = service.inventory(a)
        assertFalse(46L in inv.targets.getValue(2))
        assertTrue(46L in inv.targets.getValue(52))
        assertEquals(52, inv.cards.size)
        assertEquals(51, inv.cells.size)
        val draft = service.open(a, null).draft
        assertEquals("Composition 01", draft.title)
        assertTrue(service.list(a).isEmpty())
        val empty = service.save(a, null, Draft("  ⚽🔥É  ", emptyList()))
        assertFalse(empty.team!!.isValid)
        assertEquals("⚽🔥É", empty.draft.title)
        service.delete(a, empty.team!!.id)
        val slots = listOf(2, 4, 6, 8, 10, 12, 16, 18, 20, 22, 46, 47, 48, 49, 50, 51).map {Placement(it.toLong(), it.toLong())}
        val full = draft.copy(slots = slots)
        for (extra in listOf(51L, 52L)) {
            val check = service.save(a, null, Draft("duplicate", slots.dropLast(1)+Placement(51, extra)))
            assertTrue(check.reasons.single().contains("plusieurs"))
            service.delete(a, check.team!!.id)
        }
        sql("update player_variant set player_id=51 where id=51")
        val orig = service.save(a, null, full)
        assertTrue(orig.reasons.isEmpty(), orig.reasons.toString())
        val id = orig.team!!.id
        val swapped = slots.map{ when(it.cardId) { 46L->Placement(47, 46);47L->Placement(46, 47);else->it} }
        assertTrue(service.save(a, id, Draft(full.title, swapped)).reasons.single().contains("poste"))
        assertEquals(swapped.toSet(), service.open(a, id).draft.slots.toSet())
        assertTrue(service.save(a, id, full).reasons.isEmpty())
        val modified = service.list(a).single().modifiedAt
        sql("update player_variant set player_id=2 where id=51")
        assertTrue(service.open(a, id).reasons.isEmpty())
        sql("update player_variant set player_id=51 where id=51")
        assertEquals(16, service.requireMatchTeam(a, id).size)
        assertFailsWith<NoSuchElementException> { service.open(b, id)}
        assertFailsWith<NoSuchElementException> { service.delete(b, id)}
        assertFailsWith<NoSuchElementException> { service.save(b, id, full)}
        assertFailsWith<IllegalArgumentException> { service.save(a, null, full)}
        service.save(b, null, draft)
        service.save(a, null, draft.copy(title = draft.title.lowercase()))
        assertEquals(modified, service.favorite(a, id, true).modifiedAt)
        val copy = service.duplicate(a, id)
        assertFalse(copy.isFavorite)
        assertEquals(id, service.list(a).first().id)
        assertEquals(modified, service.favorite(a, id, false).modifiedAt)
        assertEquals(copy.id, service.list(a).first().id)
        sql("update user_card set user_id='$b' where id=47")
        assertTrue(service.list(a).none{it.isValid})
        assertTrue(service.open(a, id).team!!.isValid)
        assertTrue(service.list(a).first{it.id == id}.isValid)
        assertEquals(15, service.open(a, copy.id).draft.slots.size)
        val lost = service.save(a, id, full)
        assertFalse(lost.team!!.isValid)
        assertTrue(lost.reasons.single().contains("appartient"))
        sql("update user_card set user_id='$b' where id=46")
        assertTrue(service.open(a, id).reasons.any{it.contains("Gardien")})
        assertFailsWith<IllegalArgumentException> { service.requireMatchTeam(a, id)}
        service.favorite(a, id, true)
        val invalid = service.duplicate(a, id)
        assertFalse(invalid.isValid || invalid.isFavorite)
        assertEquals(service.open(a, id).draft.slots.toSet(), service.open(a, invalid.id).draft.slots.toSet())
        assertNotEquals(service.open(a, id).draft.title, invalid.title)
        assertTrue(service.list(a).first{it.id == id}.isFavorite)
        service.delete(a, id)
        repeat(95) { service.save(a, null, Draft("test$it", emptyList()))}
        val jobs = (1..2).map {
            java.util.concurrent.CompletableFuture.supplyAsync {
                runCatching { service.duplicate(a, copy.id) }
            }
        }
        assertEquals("Limite de 99 compositions atteinte.", jobs.mapNotNull { it.join().exceptionOrNull() }.single().message)
        assertEquals(1, jobs.count{it.join().isSuccess})
        assertEquals(99, service.list(a).size)
        service.delete(a, copy.id)
        assertEquals(98, service.list(a).size)
    }
}
