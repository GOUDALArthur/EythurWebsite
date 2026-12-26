package com.example.inazuma.service

import com.example.inazuma.database.InazumaDatabaseFactory as DB
import java.util.UUID
import java.util.concurrent.CompletableFuture
import org.jetbrains.exposed.sql.transactions.transaction
import kotlin.test.*

internal fun verifyFusion() {
    val service = LineupService(6)
    val owner = UUID(0, 1)
    val other = UUID(0, 2)
    fun sql(query: String) = transaction(DB.db) { exec(query) }
    fun checkDb(condition: String) = transaction(DB.db) {
        assertTrue(exec("SELECT $condition") { it.next() && it.getBoolean(1) } == true, condition)
    }
    checkDb("NOT EXISTS (SELECT FROM user_card WHERE is_foil OR is_full_art OR is_prismatic)")
    checkDb("(SELECT can_be_full_art FROM player_card WHERE id=5)")
    checkDb("NOT has_function_privilege('authenticated','public.fuse_card(uuid,bigint,bigint,bigint[],bigint[],text)','EXECUTE')")
    checkDb("NOT has_column_privilege('authenticated','user_card','is_foil','UPDATE')")
    var next = 100L
    fun copies(model: Long, count: Int): List<Long> {
        val ids = (next until next + count).toList()
        next += count
        sql("INSERT INTO user_card(id,user_id,player_card_id) SELECT generate_series(${ids.first()},${ids.last()}),'$owner',$model")
        return ids
    }
    fun request(model: Long, cost: Int) = FusionRequest(copies(model, 1).single(), model,
        copies(model, cost), emptyList(), Cosmetic.isFoil)
    fun fuse(r: FusionRequest) = service.fuse(owner, r)
    for ((index, cost) in listOf(20,10,5,2,1).withIndex()) {
        val r = request(index + 1L, cost)
        assertFalse(fuse(r.copy(donors = r.donors.drop(1))))
        assertFalse(fuse(r.copy(donors = r.donors + copies(r.model, 1))))
        assertTrue(fuse(r))
        assertFalse(fuse(r))
    }
    val r = request(4, 2)
    val (first, last) = r.donors
    assertFalse(fuse(r.copy(effect = Cosmetic.isFullArt)))
    assertFalse(fuse(r.copy(donors = listOf(first, first))))
    assertFalse(fuse(r.copy(donors = listOf(first, r.target))))
    assertFalse(fuse(r.copy(donors = listOf(first, 5))))
    assertFalse(service.fuse(other, r))
    sql("UPDATE user_card SET user_id='$other' WHERE id=$first")
    assertFalse(fuse(r))
    sql("UPDATE user_card SET user_id='$owner', is_locked=true WHERE id=$first")
    assertFalse(fuse(r))
    sql("UPDATE user_card SET is_locked=(id=${r.target})")
    assertFalse(fuse(r))
    sql("UPDATE user_card SET is_locked=false, matches_played=42, is_favorite=true WHERE id IN ($first,${r.target})")
    assertFalse(fuse(r))
    sql("UPDATE card_rarity SET fusion_cost=1 WHERE id=4")
    assertFalse(fuse(r.copy(favorites=listOf(first))))
    sql("INSERT INTO technique_learnt VALUES ($first,1,2,10),(${r.target},1,3,11)")
    sql("UPDATE user_card SET user_id='$owner' WHERE id=46")
    val remaining = listOf(2L,6L,8L,10L,12L,16L,46L).map { Placement(it,it) } + Placement(4, r.target)
    val team = service.save(owner, null, Draft("Fusion", remaining + Placement(14, first))).team!!
    assertFalse(team.isValid)
    val final = r.copy(donors=listOf(first), favorites=listOf(first))
    sql("CREATE FUNCTION fail_delete() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'injected'; END $$")
    sql("CREATE TRIGGER fail_delete AFTER DELETE ON user_card FOR EACH ROW EXECUTE FUNCTION fail_delete()")
    assertFails { fuse(final) }
    checkDb("(SELECT NOT is_foil FROM user_card WHERE id=${r.target}) AND (SELECT count(*)=2 FROM technique_learnt)")
    assertEquals(9, service.open(owner, team.id).draft.slots.size)
    sql("DROP TRIGGER fail_delete ON user_card")
    assertTrue(fuse(final))
    // Check the persisted flag before open() has a chance to repair it.
    assertTrue(service.list(owner).single { it.id == team.id }.isValid)
    assertEquals(remaining.toSet(), service.open(owner, team.id).draft.slots.toSet())
    checkDb("(SELECT is_foil AND matches_played=42 AND is_favorite FROM user_card WHERE id=${r.target})")
    checkDb("(SELECT count(*)=1 AND max(mastery_progress)=11 FROM technique_learnt)")
    checkDb("EXISTS(SELECT FROM user_card WHERE id=$last)")
    for (a in Cosmetic.entries) for (b in Cosmetic.entries.filter { it != a }) {
        val base = request(5, 1)
        for (effect in listOf(a,b,Cosmetic.entries.single { it != a && it != b })) {
            val step = base.copy(effect=effect, donors=copies(5,1))
            assertTrue(fuse(step))
            assertFalse(fuse(step.copy(donors=base.donors)))
        }
        sql("UPDATE user_card SET user_id='$other' WHERE id=${base.target}")
        checkDb("(SELECT is_full_art AND is_prismatic AND is_foil AND user_id='$other' FROM user_card WHERE id=${base.target})")
    }
    for (replay in listOf(false, true)) {
        val one = request(5,1)
        val two = if (replay) one else one.copy(target=copies(5,1).single())
        val jobs = listOf(one,two).map { CompletableFuture.supplyAsync { fuse(it) } }
        assertEquals(1, jobs.count { it.join() })
    }
}
