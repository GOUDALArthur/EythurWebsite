package com.example.inazuma.dto

import com.example.inazuma.entity.PlayerVariant
import kotlinx.serialization.Serializable

@Serializable
data class PlayerVariantDTO(
    val id: Long,
    val nickname: String?,
    val description: String?,
    val position: PositionDTO,
    val element: ElementDTO,
    val secondPosition: PositionDTO,
    val player: PlayerDTO,
    val techniques: List<TechniqueDTO>
) {
    @Serializable
    data class PositionDTO(val id: Long, val label: String)

    @Serializable
    data class ElementDTO(val id: Long, val label: String, val imageUrl: String)

    companion object {
        fun fromEntity(variant: PlayerVariant) = PlayerVariantDTO(
            id = variant.id.value,
            nickname = variant.nickname,
            description = variant.description,
            position = PositionDTO(
                id = variant.position.id.value,
                label = variant.position.label
            ),
            element = ElementDTO(
                id = variant.element.id.value,
                label = variant.element.label,
                imageUrl = variant.element.imageUrl
            ),
            secondPosition = PositionDTO(
                id = variant.secondPosition.id.value,
                label = variant.secondPosition.label
            ),
            player = PlayerDTO.fromEntity(variant.player),
            techniques = variant.techniques
                .map { TechniqueDTO.fromEntity(it) }
                .sortedWith(compareBy({ - it.type.id }, { it.name }))
        )
    }
}