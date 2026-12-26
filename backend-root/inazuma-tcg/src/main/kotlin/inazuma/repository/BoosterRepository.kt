package com.example.inazuma.repository

import com.example.inazuma.entity.*
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.selectAll

class BoosterRepository {

    fun getShopBoosters(): List<Booster> {
        val query = Boosters
            .innerJoin(BoosterGroups)
            .selectAll()
            .where { BoosterGroups.isDisplayed eq true }
            .orderBy(BoosterGroups.id to SortOrder.ASC, Boosters.groupOrder to SortOrder.ASC)
        return Booster.wrapRows(query).toList()
    }

    fun findBoosterById(id: Long): Booster? {
        return Booster.findById(id)
    }

    fun getAllBoosterGains(): List<BoosterGain> {
        return BoosterGain.all().toList()
    }

    fun getLevelProbabilities(levelId: Int): Map<Long, Float> {
        return BoosterLevelProbabilities
            .selectAll().where { BoosterLevelProbabilities.boosterLevel eq levelId }
            .associate {
                it[BoosterLevelProbabilities.cardRarity].value to it[BoosterLevelProbabilities.weight]
            }
    }

    fun getGuaranteedDrops(boosterId: Long): List<GuaranteedDrop> {
        return BoosterGuaranteedCards
            .selectAll().where { BoosterGuaranteedCards.booster eq boosterId }
            .map {
                GuaranteedDrop(
                    type = it[BoosterGuaranteedCards.type],
                    iteration = it[BoosterGuaranteedCards.iteration],
                    rarityId = it[BoosterGuaranteedCards.cardRarity].value
                )
            }
    }
    data class GuaranteedDrop(val type: String, val iteration: Int, val rarityId: Long)

    fun getBoosterTeamIds(boosterId: Long): List<Long> {
        return BoosterTeams
            .selectAll().where { BoosterTeams.booster eq boosterId }
            .map { it[BoosterTeams.team].value }
    }

    fun findEvolvedBooster(familyId: Int, currentRank: Int): Booster? {
        // Récupération du booster de la famille donnée dont le "rank" du niveau est currentRank + 1
        val query = Boosters.innerJoin(BoosterLevels)
            .selectAll().where {
                (Boosters.family eq familyId) and (BoosterLevels.rank eq (currentRank + 1))
            }
        return Booster.wrapRows(query).firstOrNull()
    }
}