package com.example.inazuma.service

import com.example.inazuma.dto.*
import kotlin.test.*

class LineupRulesTest {
    private fun cell(id: Int, zone: Long, x: Int, y: Int, type: String = "Player") =
        PitchCoordinatesDTO(id.toLong(), x.toShort(), y.toShort(), PitchZoneDTO(zone, "$zone"),
            CoordinatesTypeDTO(1, type), true)

    private val cells = (1..12).map { cell(it, if (it <= 6) 3 else 2, it * 2, 0) } +
        cell(13, 3, -1, 2, "Goalkeeper") + (14..18).map { cell(it, 4, it, -1, "Substitute") }
    private val rules = LineupRules(cells, 6)
    private val owned = cells.associate { it.id to Eligibility(it.id, setOf(it.zone.id), it.id == 13L) }
    private fun slots(n: Int, bench: Int = 0) =
        ((1 until n).toList() + (13..13 + bench)).map { Placement(it.toLong(), it.toLong()) }

    @Test fun limits() {
        for ((n, bench) in listOf(7 to 0, 10 to 1, 12 to 0, 12 to 5))
            assertTrue(rules.reasons(slots(n, bench), owned).isNotEmpty())
        for ((n, bench) in listOf(8 to 0, 11 to 5))
            assertTrue(rules.reasons(slots(n, bench), owned).isEmpty())
        assertTrue(rules.reasons(emptyList(), owned).size >= 2)
        assertTrue(LineupRules(cells, 5).reasons(slots(8), owned).single().contains("Maximum"))
        val seven = cells.map { if (it.id == 7L) it.copy(zone = cells.first().zone) else it }
        assertTrue(LineupRules(seven, 6).reasons(slots(8), owned).any { it.contains("Maximum") })
    }

    @Test fun identityOwnershipAndRoles() {
        val full = slots(11, 5)
        assertTrue(rules.reasons(full, owned - 14L).single().contains("appartient"))
        assertTrue(rules.reasons(full, owned + (14L to owned.getValue(1))).single().contains("plusieurs"))
        val keeper = cells[12]
        val defender = owned.getValue(1)
        assertFalse(defender.accepts(keeper))
        assertTrue(defender.copy(keeper = true).accepts(keeper))
        assertFalse(Eligibility(1, emptySet(), true).accepts(cells.first()))
        assertTrue(rules.reasons(full, owned + (13L to defender.copy(player=13))).single().contains("poste"))
    }

    @Test fun structure() {
        val grid = LineupRules(listOf(cell(1,1,1,1), cell(2,1,1,2), cell(3,1,2,2),
            cell(4,2,2,1), cell(5,1,0,1,"Goalkeeper"), cell(6,1,4,4).copy(isEditable=false)), 6)
        fun check(id: Long, card: Long = id) = grid.checkStructure(listOf(Placement(1,1),Placement(id,card)))
        for (i in 3L..5L) check(i)
        for (i in listOf(1L,2L,6L,7L)) assertFailsWith<IllegalArgumentException> { check(i,9) }
        assertFailsWith<IllegalArgumentException> { check(3,1) }
    }

    @Test fun unicode() {
        assertEquals("⚽🔥É",cleanTitle("  ⚽🔥É  "))
        assertEquals("🔥".repeat(25), cleanTitle("🔥".repeat(25)))
        for (n in listOf(2,26)) assertFailsWith<IllegalArgumentException> { cleanTitle("🔥".repeat(n)) }
    }
}
