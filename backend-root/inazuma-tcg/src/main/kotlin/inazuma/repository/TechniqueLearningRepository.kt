package com.example.inazuma.repository

import com.example.inazuma.entity.TechniquesLearnt
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update

data class TechniqueLearntInfo(
    val userCardId: Long,
    val techniqueId: Long,
    val masteryLevel: Int,
    val masteryProgress: Int
)

class TechniqueLearningRepository {

    fun deleteAllForCard(cardId: Long) = TechniquesLearnt.deleteWhere { userCard eq cardId }

    fun deleteTechniqueLearning(cardId: Long, techniqueId: Long) = TechniquesLearnt.deleteWhere {
        (userCard eq cardId) and (technique eq techniqueId)
    }

    fun getTechniqueLearning(userCardId: Long, techniqueId: Long): TechniqueLearntInfo? {
        return TechniquesLearnt
            .selectAll()
            .where { (TechniquesLearnt.userCard eq userCardId) and (TechniquesLearnt.technique eq techniqueId) }
            .singleOrNull()
            ?.let { row ->
                TechniqueLearntInfo(
                    userCardId = row[TechniquesLearnt.userCard].value,
                    techniqueId = row[TechniquesLearnt.technique].value,
                    masteryLevel = row[TechniquesLearnt.masteryLevel],
                    masteryProgress = row[TechniquesLearnt.masteryProgress]
                )
            }
    }

    fun getAllTechniquesLearningForCard(userCardId: Long): List<TechniqueLearntInfo> = TechniquesLearnt
        .selectAll()
        .where { TechniquesLearnt.userCard eq userCardId }
        .map { row ->
            TechniqueLearntInfo(
                userCardId = row[TechniquesLearnt.userCard].value,
                techniqueId = row[TechniquesLearnt.technique].value,
                masteryLevel = row[TechniquesLearnt.masteryLevel],
                masteryProgress = row[TechniquesLearnt.masteryProgress]
            )
        }

    fun getAllTechniquesLearningForCards(userCardIds: List<Long>): Map<Long, List<TechniqueLearntInfo>> {
        if (userCardIds.isEmpty()) return emptyMap()

        return TechniquesLearnt.selectAll()
            .where { TechniquesLearnt.userCard inList userCardIds }
            .map { row ->
                TechniqueLearntInfo(
                    userCardId = row[TechniquesLearnt.userCard].value,
                    techniqueId = row[TechniquesLearnt.technique].value,
                    masteryLevel = row[TechniquesLearnt.masteryLevel],
                    masteryProgress = row[TechniquesLearnt.masteryProgress]
                )
            }
            .groupBy { it.userCardId }
    }

    fun insertTechniqueLearning(userCardId: Long, techniqueId: Long): Boolean {
        if (getTechniqueLearning(userCardId, techniqueId) != null) {
            return false
        }
        TechniquesLearnt.insert {
            it[userCard] = userCardId
            it[technique] = techniqueId
        }
        return true
    }

    fun updateTechniqueLearning(userCardId: Long, techniqueId: Long, newMasteryLevel: Int, newMasteryProgress: Int): Boolean {
        return TechniquesLearnt.update({ (TechniquesLearnt.userCard eq userCardId) and (TechniquesLearnt.technique eq techniqueId) }) {
            it[TechniquesLearnt.masteryLevel] = newMasteryLevel
            it[TechniquesLearnt.masteryProgress] = newMasteryProgress
        } == 1
    }

}
