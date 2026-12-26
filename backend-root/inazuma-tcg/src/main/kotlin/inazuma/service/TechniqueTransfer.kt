package com.example.inazuma.service

import com.example.inazuma.dto.UserCardDTO.TechniqueLearntDTO

internal data class MasterySteps(val first: Int, val second: Int) {
    private val maximum = 1 + first + second

    // The first manuscript unlocks level one.
    private fun count(t: TechniqueLearntDTO) = when (t.masteryLevel) {
        0 -> 0
        1 -> 1 + t.masteryProgress
        2 -> 1 + first + t.masteryProgress
        3 -> maximum
        else -> error("Invalid mastery level")
    }

    private fun learning(id: Long, count: Int) = when {
        count == 0 -> TechniqueLearntDTO(id, 0, 0)
        count < 1 + first -> TechniqueLearntDTO(id, 1, count - 1)
        count < maximum -> TechniqueLearntDTO(id, 2, count - first - 1)
        else -> TechniqueLearntDTO(id, 3, 0)
    }

    fun transfer(source: TechniqueLearntDTO, target: TechniqueLearntDTO): Pair<TechniqueLearntDTO, TechniqueLearntDTO> {
        val total = count(source) + count(target)
        return learning(source.id, (total - maximum).coerceAtLeast(0)) to
            learning(target.id, total.coerceAtMost(maximum))
    }
}

internal data class TransferCard(
    val id: Long,
    val playerCardId: Long,
    val playerId: Long,
    val rank: Int,
    val techniques: List<TechniqueLearntDTO>
) {
    fun transferableTo(target: TransferCard): List<Pair<TechniqueLearntDTO, TechniqueLearntDTO>> {
        if (id == target.id || playerId != target.playerId || rank > target.rank) return emptyList()
        if (playerCardId != target.playerCardId && rank == target.rank && target.techniques.any { it.masteryLevel < 1 }) {
            return emptyList()
        }
        val destinations = target.techniques.associateBy { it.id }
        return techniques.mapNotNull { source ->
            val destination = destinations[source.id] ?: return@mapNotNull null
            if (source.masteryLevel > 0 && destination.masteryLevel < 3) source to destination else null
        }
    }
}
