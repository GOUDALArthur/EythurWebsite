package com.example.inazuma.service

import com.example.inazuma.dto.TechniqueCardDTO
import com.example.inazuma.entity.TechniqueCard
import com.example.inazuma.repository.InventoryQuantities
import com.example.inazuma.repository.TechniqueCardRepository
import com.example.inazuma.database.InazumaDatabaseFactory
import org.jetbrains.exposed.sql.transactions.transaction
import java.util.UUID

class TechniqueCardService(
    private val techniqueCardRepository: TechniqueCardRepository,
    private val inventoryTechniqueService: InventoryTechniqueService
) {

    fun getCards(onlyAvailable: Boolean? = null, userUuid: UUID? = null): List<TechniqueCardDTO> = transaction(InazumaDatabaseFactory.db) {
        val baseCards = techniqueCardRepository.getAllCards(onlyAvailable)

        if (userUuid == null) {
            return@transaction baseCards.map { TechniqueCardDTO.fromEntity(it) }
        }

        associateQuantities(baseCards, userUuid)
    }

    fun getCardsForTechnique(techniqueId: Long, onlyAvailable: Boolean? = null, userUuid: UUID? = null): List<TechniqueCardDTO> = transaction(InazumaDatabaseFactory.db) {
        val cards = techniqueCardRepository.getCardsForTechnique(techniqueId, onlyAvailable)
        if (userUuid == null) {
            return@transaction cards.map { TechniqueCardDTO.fromEntity(it) }
        }
        associateQuantities(cards, userUuid)
    }

    private fun associateQuantities(cards: List<TechniqueCard>, userUuid: UUID): List<TechniqueCardDTO> {
        val inventoryMap = inventoryTechniqueService.getUserInventoryMap(userUuid)
        val nextAvailableMap = inventoryTechniqueService.getUserNextAvailableAtMap(userUuid)

        return cards.map { card ->
            val cardId = card.id.value
            val quantities = inventoryMap[cardId] ?: InventoryQuantities(0, 0)
            TechniqueCardDTO.fromEntity(card, quantities.obtained, quantities.held).copy(
                quantityBound = quantities.bound,
                quantityConsumed = quantities.consumed,
                quantityReserved = quantities.reserved,
                quantityLearnable = quantities.learnable,
                quantityTradable = quantities.tradable,
                quantityPublishable = quantities.publishable,
                nextAvailableAt = nextAvailableMap[cardId]?.toString()
            )
        }
    }
}
