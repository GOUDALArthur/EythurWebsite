package com.example.inazuma.repository

import com.example.inazuma.entity.*
import com.example.inazuma.dto.DebugCardDTO
import org.jetbrains.exposed.dao.with
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.selectAll
import java.util.UUID

class PlayerCardRepository {

    fun getRecentCardsForUser(userUuid: UUID): List<PlayerCard> {
        val cardIds = UserCards.selectAll()
            .where { UserCards.userId eq userUuid }
            .orderBy(UserCards.obtainedAt to SortOrder.DESC, UserCards.id to SortOrder.DESC)
            .asSequence()
            .map { it[UserCards.playerCard].value }
            .distinct()
            .take(3)
            .toList()
        return cardIds.mapNotNull { PlayerCard.findById(it) }
    }

    fun getAvailableDebugCards(): List<DebugCardDTO> =
        (PlayerCards innerJoin PlayerVariants innerJoin Players innerJoin CardRarities)
            .select(PlayerCards.id, Players.name, PlayerVariants.nickname, PlayerCards.title, CardRarities.label)
            .where { PlayerCards.isAvailable eq true }
            .map { row ->
                val label = listOfNotNull(row[Players.name], row[PlayerVariants.nickname],
                    row[PlayerCards.title], row[CardRarities.label]).joinToString(" · ")
                DebugCardDTO(row[PlayerCards.id].value, label)
            }

    fun getAllCards(): List<PlayerCard> {
        // Draft cards may have no rarity, which is required by PlayerCardDTO.
        return PlayerCard.find { PlayerCards.rarity.isNotNull() }
            .with(
                PlayerCard::player,
                PlayerCard::rarity,
                PlayerCard::expansion,
                PlayerCard::techniques
            )
            .toList()
    }

    fun getAvailableCards(): List<PlayerCard> {
        val query = (PlayerCards innerJoin CardTeams innerJoin Teams)
            .selectAll()
            .where { PlayerCards.isAvailable eq true }
            .orderBy(Teams.name to SortOrder.ASC, CardTeams.teamOrder to SortOrder.ASC)

        return PlayerCard.wrapRows(query)
            .with(
                PlayerCard::player,
                PlayerCard::rarity,
                PlayerCard::expansion,
                PlayerCard::techniques
            )
            .toList()
            .distinctBy { it.id.value }
    }

    fun getUnavailableCards(): List<PlayerCard> {
        val query = (PlayerCards innerJoin CardTeams innerJoin Teams)
            .selectAll()
            .where { (PlayerCards.isAvailable eq false) and PlayerCards.rarity.isNotNull() }
            .orderBy(Teams.name to SortOrder.ASC, CardTeams.teamOrder to SortOrder.ASC)

        return PlayerCard.wrapRows(query)
            .with(
                PlayerCard::player,
                PlayerCard::rarity,
                PlayerCard::expansion,
                PlayerCard::techniques
            )
            .toList()
            .distinctBy { it.id.value }
    }

    fun getAllCardTeams(): Map<Long, List<Pair<Team, Int?>>> {
        val results = (CardTeams innerJoin Teams).selectAll()
        val map = mutableMapOf<Long, MutableList<Pair<Team, Int?>>>()

        for (row in results) {
            val cardId = row[CardTeams.card].value
            val team = Team.wrapRow(row)
            val teamOrder = row[CardTeams.teamOrder]?.toInt()

            map.getOrPut(cardId) { mutableListOf() }.add(Pair(team, teamOrder))
        }
        return map
    }

    fun getCardsForPlayer(playerId: Long): List<PlayerCard> {
        val query =
            (PlayerCards innerJoin PlayerVariants innerJoin CardRarities)
                .selectAll().where { PlayerVariants.player eq playerId }
                .orderBy(CardRarities.rank to SortOrder.ASC, PlayerCards.id to SortOrder.ASC)

        return PlayerCard.wrapRows(query)
            .with(
                PlayerCard::player,
                PlayerCard::rarity,
                PlayerCard::expansion,
                PlayerCard::techniques
            )
            .toList()
            .distinctBy { it.id.value }
    }

    fun getCardsIdsForPlayer(playerId: Long): List<Long> {
        return PlayerCards
            .selectAll().where { PlayerCards.player eq playerId }
            .map { it[PlayerCards.id].value }
    }

    fun getUserCardsIds(userUuid: UUID): List<Long> {
        return UserCards
            .select(UserCards.playerCard)
            .where { UserCards.userId eq userUuid }
            .map { it[UserCards.playerCard].value }
    }
}
