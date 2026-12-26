package com.example.inazuma.service

import com.example.inazuma.dto.UserCardDTO.TechniqueLearntDTO
import com.example.inazuma.dto.hasAllAtLevel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TechniqueTransferTest {
    private fun skill(level: Int, progress: Int = 0, id: Long = 1) = TechniqueLearntDTO(id, level, progress)

    @Test
    fun eligibilityAndIdentity() {
        val source = TransferCard(1, 100, 10, 2, listOf(skill(2), skill(1, id = 2), skill(1, id = 3)))
        val target = TransferCard(2, 101, 10, 3, listOf(skill(3, id = 2), skill(0)))
        assertEquals(listOf(skill(2) to skill(0)), source.transferableTo(target))
        assertTrue(source.transferableTo(target.copy(rank = 2)).isEmpty())
        assertTrue(source.transferableTo(source.copy(id = 2)).isNotEmpty())
        assertTrue(source.transferableTo(source).isEmpty())
        assertTrue(source.transferableTo(target.copy(playerId = 11)).isEmpty())
        assertTrue(source.transferableTo(source.copy(id = 2, rank = 1)).isEmpty())
        assertTrue(source.transferableTo(target.copy(techniques = listOf(skill(3)))).isEmpty())
        assertTrue(source.transferableTo(target.copy(techniques = listOf(skill(1, id = 4)))).isEmpty())
        assertTrue(source.copy(techniques = listOf(skill(0))).transferableTo(target).isEmpty())
    }

    @Test
    fun equalRankRequiresUpgradeOnlyAcrossModels() {
        val source = TransferCard(1, 100, 10, 2, listOf(skill(2)))
        val sameModel = source.copy(id = 2, techniques = listOf(skill(0)))
        val otherModel = sameModel.copy(playerCardId = 101)

        assertEquals(listOf(skill(2) to skill(0)), source.transferableTo(sameModel))
        assertTrue(source.transferableTo(otherModel).isEmpty())
        assertTrue(source.transferableTo(otherModel.copy(techniques = listOf(skill(1)))).isNotEmpty())
    }

    @Test
    fun badgesFollowAllTechniques() {
        val (remaining, received) = MasterySteps(2, 3).transfer(skill(3), skill(0))
        val unchanged = skill(3, id = 2)
        for (threshold in listOf(1, 3)) {
            assertTrue(!listOf(remaining, unchanged).hasAllAtLevel(threshold))
            assertTrue(listOf(received, unchanged).hasAllAtLevel(threshold))
        }
        assertTrue(listOf(skill(1), unchanged).hasAllAtLevel(1))
        assertTrue(!listOf(skill(1), unchanged).hasAllAtLevel(3))
    }

    @Test
    fun conservesEveryManuscript() {
        for ((first, second) in listOf(1 to 1, 1 to 2, 2 to 3, 3 to 3, 4 to 4)) {
            val levels = listOf(skill(0)) + List(first) { skill(1, it) } + List(second) { skill(2, it) } + skill(3)
            for ((i, from) in levels.withIndex()) for ((j, to) in levels.withIndex()) {
                val result = MasterySteps(first, second).transfer(from, to)
                assertEquals(levels[maxOf(0, i + j - levels.lastIndex)] to levels[minOf(i + j, levels.lastIndex)], result)
            }
        }
    }
}
