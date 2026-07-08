package com.example.inazuma.service

import com.example.inazuma.dto.PlayerCardDTO
import com.example.inazuma.dto.TechniqueCardDTO
import com.example.inazuma.repository.TechniqueCardRepository
import org.jetbrains.exposed.sql.transactions.transaction
import java.util.UUID

class TechniqueCardService(
    private val techniqueCardRepository: TechniqueCardRepository
) {

    fun getAllCards(): List<TechniqueCardDTO> = transaction  {
        techniqueCardRepository.getAllCards().map { card ->
            TechniqueCardDTO.fromEntity(card, isObtained = false)
        }
    }

    fun getAvailableCards(): List<TechniqueCardDTO> = transaction  {
        techniqueCardRepository.getAvailableCards().map { card ->
            TechniqueCardDTO.fromEntity(card, isObtained = false)
        }
    }

    fun getUnavailableCards(): List<TechniqueCardDTO> = transaction  {
        techniqueCardRepository.getUnavailableCards().map { card ->
            TechniqueCardDTO.fromEntity(card, isObtained = false)
        }
    }

    fun getCardsForUser(userId: String): List<TechniqueCardDTO> = transaction {
        val allAvailableCards = techniqueCardRepository.getAvailableCards()

        val userUuid = try {
            UUID.fromString(userId)
        } catch (e: IllegalArgumentException) {
            return@transaction emptyList()
        }
        val userCardIds = techniqueCardRepository.getUserCardIds(userUuid)

        allAvailableCards.map { card ->
            val isObtained = userCardIds.contains(card.id.value)
            TechniqueCardDTO.fromEntity(card, isObtained)
        }
    }
}