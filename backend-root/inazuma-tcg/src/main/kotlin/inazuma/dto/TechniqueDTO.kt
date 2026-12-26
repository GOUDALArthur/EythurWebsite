package com.example.inazuma.dto

import com.example.inazuma.entity.Technique
import kotlinx.serialization.Serializable

@Serializable
data class TechniqueDTO(
    val id: Long,
    val name: String,
    val description: String,
    val power: Int,
    val blockade: Boolean,
    val longShot: Boolean,
    val chain: Boolean,

    val elementId: Long,
    val typeId: Long,
    val masteryId: Long,
    val learningTokenCost: Int
) {
    companion object {
        fun fromEntity(technique: Technique, learningTokenCost: Int) = TechniqueDTO(
            id = technique.id.value,
            name = technique.name,
            description = technique.description,
            power = technique.power,
            blockade = technique.blockade,
            longShot = technique.longShot,
            chain = technique.chain,
            elementId = technique.element.id.value,
            typeId = technique.type.id.value,
            masteryId = technique.mastery.id.value,
            learningTokenCost = learningTokenCost
        )
    }
}
