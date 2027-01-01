package com.example.inazuma.dto

import com.example.inazuma.entity.TechniqueCard
import kotlinx.serialization.Serializable

@Serializable
data class TechniqueCardDTO(
    val id: Long,
    val imageUrl: String,
    val isAvailable: Boolean,
    val quantityObtained: Int,
    val quantityHeld: Int,

    val techniqueId: Long,
    val rarityId: Long,
    val quantityBound: Int? = null,
    val quantityConsumed: Int? = null,
    val quantityReserved: Int? = null,
    val quantityLearnable: Int? = null,
    val quantityTradable: Int? = null,
    val quantityPublishable: Int? = null,
    val nextAvailableAt: String? = null
) {
    companion object {
        fun fromEntity(card: TechniqueCard, quantityObtained: Int = 0, quantityHeld: Int = 0) = TechniqueCardDTO(
            id = card.id.value,
            imageUrl = card.imageUrl,
            isAvailable = card.isAvailable,
            quantityObtained = quantityObtained,
            quantityHeld = quantityHeld,
            techniqueId = card.technique.id.value,
            rarityId = card.rarity.id.value
        )
    }
}