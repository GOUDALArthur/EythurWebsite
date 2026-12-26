package com.example.inazuma.service

import com.example.inazuma.dto.PlayerCardDTO
import com.example.inazuma.entity.Team
import com.example.inazuma.repository.PlayerCardRepository
import com.example.inazuma.database.InazumaDatabaseFactory
import org.jetbrains.exposed.sql.transactions.transaction
import java.util.UUID



class PlayerCardService(
    private val playerCardRepository: PlayerCardRepository
) {

    private fun mapTeamsToDto(teams: List<Pair<Team, Int?>>?): List<PlayerCardDTO.CardTeamDTO> {
        return teams?.map { (team, order) ->
            PlayerCardDTO.CardTeamDTO(
                teamId = team.id.value,
                teamOrder = order
            )
        } ?: emptyList()
    }

    fun getAllCards(): List<PlayerCardDTO> = transaction(InazumaDatabaseFactory.db) {
        val cards = playerCardRepository.getAllCards()
        val cardTeamsMap = playerCardRepository.getAllCardTeams()

        cards.map { card ->
            PlayerCardDTO.fromEntity(card, mapTeamsToDto(cardTeamsMap[card.id.value]))
        }
    }

    fun getAvailableCards(): List<PlayerCardDTO> = transaction(InazumaDatabaseFactory.db) {
        val cards = playerCardRepository.getAvailableCards()
        val cardTeamsMap = playerCardRepository.getAllCardTeams()

        cards.map { card ->
            PlayerCardDTO.fromEntity(card, mapTeamsToDto(cardTeamsMap[card.id.value]))
        }
    }

    fun getUnavailableCards(): List<PlayerCardDTO> = transaction(InazumaDatabaseFactory.db) {
        val cards = playerCardRepository.getUnavailableCards()
        val cardTeamsMap = playerCardRepository.getAllCardTeams()

        cards.map { card ->
            PlayerCardDTO.fromEntity(card, mapTeamsToDto(cardTeamsMap[card.id.value]))
        }
    }

    fun getCardsForPlayer(playerId: Long): List<PlayerCardDTO> = transaction(InazumaDatabaseFactory.db) {
        val cards = playerCardRepository.getCardsForPlayer(playerId)
        val cardTeamsMap = playerCardRepository.getAllCardTeams()

        cards.map { card ->
            PlayerCardDTO.fromEntity(card, mapTeamsToDto(cardTeamsMap[card.id.value]))
        }
    }

    fun getCardsIdsForUser(userUuid: UUID): List<Long> = transaction(InazumaDatabaseFactory.db) {
        playerCardRepository.getUserCardsIds(userUuid)
    }

    fun getRecentCardsForUser(userUuid: UUID): List<PlayerCardDTO> = transaction(InazumaDatabaseFactory.db) {
        val cards = playerCardRepository.getRecentCardsForUser(userUuid)
        val cardTeamsMap = playerCardRepository.getAllCardTeams()
        cards.map { card ->
            PlayerCardDTO.fromEntity(card, mapTeamsToDto(cardTeamsMap[card.id.value]))
        }
    }

    fun getCardsIdsForPlayer(playerId: Long): List<Long> = transaction(InazumaDatabaseFactory.db) {
        playerCardRepository.getCardsIdsForPlayer(playerId)
    }
}
