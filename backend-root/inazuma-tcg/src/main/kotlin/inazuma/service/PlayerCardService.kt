package com.example.inazuma.service

import com.example.inazuma.dto.PlayerCardDTO
import com.example.inazuma.entity.Team
import com.example.inazuma.repository.PlayerCardRepository
import org.jetbrains.exposed.sql.transactions.transaction
import java.util.UUID

class PlayerCardService(
    private val playerCardRepository: PlayerCardRepository
) {

    private fun mapTeamsToDTO(teams: List<Pair<Team, Int?>>?): List<PlayerCardDTO.CardTeamDTO> {
        return teams?.map { (team, order) ->
            PlayerCardDTO.CardTeamDTO(
                team = PlayerCardDTO.TeamInfoDTO(team.id.value, team.name, team.logo, team.isReal),
                teamOrder = order
            )
        } ?: emptyList()
    }

    fun getAllCards(): List<PlayerCardDTO> = transaction {
        val cards = playerCardRepository.getAllCards()
        val cardTeamsMap = playerCardRepository.getAllCardTeams()

        cards.map { card ->
            PlayerCardDTO.fromEntity(card, isObtained = false, teams = mapTeamsToDTO(cardTeamsMap[card.id.value]))
        }
    }

    fun getAvailableCards(): List<PlayerCardDTO> = transaction {
        val cards = playerCardRepository.getAvailableCards()
        val cardTeamsMap = playerCardRepository.getAllCardTeams()

        cards.map { card ->
            PlayerCardDTO.fromEntity(card, isObtained = false, teams = mapTeamsToDTO(cardTeamsMap[card.id.value]))
        }
    }

    fun getUnavailableCards(): List<PlayerCardDTO> = transaction {
        val cards = playerCardRepository.getUnavailableCards()
        val cardTeamsMap = playerCardRepository.getAllCardTeams()

        cards.map { card ->
            PlayerCardDTO.fromEntity(card, isObtained = false, teams = mapTeamsToDTO(cardTeamsMap[card.id.value]))
        }
    }

    fun getCardsForUser(userId: String): List<PlayerCardDTO> = transaction {
        val userUuid = try {
            UUID.fromString(userId)
        } catch (e: IllegalArgumentException) {
            return@transaction emptyList()
        }

        val allAvailableCards = playerCardRepository.getAvailableCards()
        val userCardIds = playerCardRepository.getUserCardIds(userUuid)
        val cardTeamsMap = playerCardRepository.getAllCardTeams()

        allAvailableCards.map { card ->
            val isObtained = userCardIds.contains(card.id.value)
            PlayerCardDTO.fromEntity(card, isObtained, teams = mapTeamsToDTO(cardTeamsMap[card.id.value]))
        }
    }
}