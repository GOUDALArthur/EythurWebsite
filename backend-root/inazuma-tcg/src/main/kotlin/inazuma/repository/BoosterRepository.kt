package com.example.inazuma.repository

import com.example.inazuma.entity.*
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction

class BoosterRepository {

    fun getShopBoosters(): List<Booster> = transaction {
        val query = Boosters
            .innerJoin(BoosterGroups)
            .selectAll()
            .where { BoosterGroups.isDisplayed eq true }
            .orderBy(BoosterGroups.id to SortOrder.ASC, Boosters.groupOrder to SortOrder.ASC)
        Booster.wrapRows(query).toList()
    }

    fun getBoosterById(id: Long): Booster? = transaction {
        Booster.findById(id)
    }

    fun getAllBoosterGains(): List<BoosterGain> = transaction {
        BoosterGain.all().toList()
    }

    data class GuaranteedDrop(val type: String, val iteration: Int, val rarityId: Long)

    fun getLevelProbabilities(levelId: Int): Map<Long, Float> = transaction {
        BoosterLevelProbabilities
            .selectAll().where { BoosterLevelProbabilities.boosterLevel eq levelId }
            .associate {
                it[BoosterLevelProbabilities.cardRarity].value to it[BoosterLevelProbabilities.weight]
            }
    }

    fun getGuaranteedDrops(boosterId: Long): List<GuaranteedDrop> = transaction {
        BoosterGuaranteedCards
            .selectAll().where { BoosterGuaranteedCards.booster eq boosterId }
            .map {
                GuaranteedDrop(
                    type = it[BoosterGuaranteedCards.type],
                    iteration = it[BoosterGuaranteedCards.iteration],
                    rarityId = it[BoosterGuaranteedCards.cardRarity].value
                )
            }
    }

    fun getBoosterTeamIds(boosterId: Long): List<Long> = transaction {
        BoosterTeams
            .selectAll().where { BoosterTeams.booster eq boosterId }
            .map { it[BoosterTeams.team].value }
    }

    fun getEvolvedBooster(familyId: Int, currentRank: Int): Booster? = transaction {
        // Récupération du booster de la famille donnée dont le "rank" du niveau est currentRank + 1
        val query = Boosters.innerJoin(BoosterLevels)
            .selectAll().where {
                (Boosters.family eq familyId) and (BoosterLevels.rank eq (currentRank + 1))
            }
        Booster.wrapRows(query).firstOrNull()
    }
}