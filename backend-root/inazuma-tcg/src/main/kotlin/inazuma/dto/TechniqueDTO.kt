package com.example.inazuma.dto

import com.example.inazuma.entity.Technique
import kotlinx.serialization.Serializable

@Serializable
data class TechniqueDTO(
    val id: Long,
    val name: String,
    val description: String,
    val power: Int,

    val element: ElementDTO,
    val type: TechniqueTypeDTO,
    val mastery: TechniqueMasteryDTO
) {
    @Serializable
    data class ElementDTO(val id: Long, val label: String, val imageUrl: String)

    @Serializable
    data class TechniqueTypeDTO(val id: Long, val label: String, val imageUrl: String)

    @Serializable
    data class TechniqueMasteryDTO(val id: Long, val stepOne: Int, val stepTwo: Int)

    companion object {
        fun fromEntity(technique: Technique) = TechniqueDTO(
            id = technique.id.value,
            name = technique.name,
            description = technique.description,
            power = technique.power,
            element = ElementDTO(
                id = technique.element.id.value,
                label = technique.element.label,
                imageUrl = technique.element.imageUrl
            ),
            type = TechniqueTypeDTO(
                id = technique.type.id.value,
                label = technique.type.label,
                imageUrl = technique.type.imageUrl
            ),
            mastery = TechniqueMasteryDTO(
                id = technique.mastery.id.value,
                stepOne = technique.mastery.stepOne,
                stepTwo = technique.mastery.stepTwo
            )
        )
    }
}