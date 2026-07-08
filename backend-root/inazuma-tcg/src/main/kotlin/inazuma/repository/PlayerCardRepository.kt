package com.example.inazuma.repository

import com.example.inazuma.entity.*
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.transactions.transaction
import java.util.UUID

class PlayerCardRepository {

    fun getAllCards(): List<PlayerCard> = transaction {
        PlayerCard.all().toList()
    }

    fun getAvailableCards(): List<PlayerCard> = transaction {
        val query = (PlayerCards innerJoin CardTeams innerJoin Teams)
            .selectAll()
            .where { PlayerCards.isAvailable eq true }
            .orderBy(Teams.name to SortOrder.ASC, CardTeams.teamOrder to SortOrder.ASC)

        PlayerCard.wrapRows(query).toList().distinctBy { it.id.value }
    }

    fun getUnavailableCards(): List<PlayerCard> = transaction {
        val query = (PlayerCards innerJoin CardTeams innerJoin Teams)
            .selectAll()
            .where { PlayerCards.isAvailable eq false }
            .orderBy(Teams.name to SortOrder.ASC, CardTeams.teamOrder to SortOrder.ASC)

        PlayerCard.wrapRows(query).toList().distinctBy { it.id.value }
    }

    fun getUserCardIds(userUuid: UUID): List<Long> = transaction {
        UserCards
            .select(UserCards.playerCard)
            .where { UserCards.userId eq userUuid }
            .map { it[UserCards.playerCard].value }
    }

    fun getAllCardTeams(): Map<Long, List<Pair<Team, Int?>>> = transaction {
        val results = (CardTeams innerJoin Teams).selectAll()
        val map = mutableMapOf<Long, MutableList<Pair<Team, Int?>>>()

        for (row in results) {
            val cardId = row[CardTeams.card].value
            val team = Team.wrapRow(row)
            val teamOrder = row[CardTeams.teamOrder]?.toInt()

            map.getOrPut(cardId) { mutableListOf() }.add(Pair(team, teamOrder))
        }
        map
    }
}