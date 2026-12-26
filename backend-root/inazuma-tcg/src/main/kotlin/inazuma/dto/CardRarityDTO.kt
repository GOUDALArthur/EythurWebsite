package com.example.inazuma.dto

import com.example.inazuma.entity.CardRarity
import kotlinx.serialization.Serializable

@Serializable
data class CardRarityDTO(
    val id: Long,
    val label: String,
    val fusionCost: Int,
    val level: Int,
    val colorClass: String
) {
    companion object {
        fun fromEntity(rarity: CardRarity) = CardRarityDTO(
            id = rarity.id.value,
            label = rarity.label,
            fusionCost = rarity.fusionCost,
            level = rarity.rank,
            colorClass = rarity.colorClass
        )
    }
}