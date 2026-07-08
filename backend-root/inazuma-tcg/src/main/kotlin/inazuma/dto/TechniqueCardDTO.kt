package com.example.inazuma.dto

import com.example.inazuma.entity.TechniqueCard
import kotlinx.serialization.Serializable

@Serializable
data class TechniqueCardDTO(
    val id: Long,
    val imageUrl: String,
    val isAvailable: Boolean,
    val isObtained: Boolean,

    val technique: TechniqueInfoDTO,
    val rarity: RarityInfoDTO
) {
    @Serializable
    data class TechniqueInfoDTO(
        val id: Long,
        val name: String,
        val power: Int,
        val element: ElementInfoDTO,
        val type: TypeInfoDTO
    )

    @Serializable
    data class RarityInfoDTO(val id: Long, val label: String, val level: Int)

    @Serializable
    data class ElementInfoDTO(val id: Long, val label: String, val imageUrl: String)

    @Serializable
    data class TypeInfoDTO(val id: Long, val label: String, val imageUrl: String)

    companion object {
        fun fromEntity(card: TechniqueCard, isObtained: Boolean) = TechniqueCardDTO(
            id = card.id.value,
            imageUrl = card.imageUrl,
            isAvailable = card.isAvailable,
            isObtained = isObtained,
            technique = TechniqueInfoDTO(
                id = card.technique.id.value,
                name = card.technique.name,
                power = card.technique.power,
                element = ElementInfoDTO(
                    id = card.technique.element.id.value,
                    label = card.technique.element.label,
                    imageUrl = card.technique.element.imageUrl
                ),
                type = TypeInfoDTO(
                    id = card.technique.type.id.value,
                    label = card.technique.type.label,
                    imageUrl = card.technique.type.imageUrl
                )
            ),
            rarity = RarityInfoDTO(
                id = card.rarity.id.value,
                label = card.rarity.label,
                level = card.rarity.rank
            )
        )
    }
}

