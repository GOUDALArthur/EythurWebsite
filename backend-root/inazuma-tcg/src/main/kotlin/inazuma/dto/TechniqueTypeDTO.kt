package com.example.inazuma.dto

import com.example.inazuma.entity.TechniqueType
import kotlinx.serialization.Serializable

@Serializable
data class TechniqueTypeDTO(
    val id: Long,
    val label: String,
    val imageUrl: String
) {
    companion object {
        fun fromEntity(techniqueType: TechniqueType) = TechniqueTypeDTO(
            id = techniqueType.id.value,
            label = techniqueType.label,
            imageUrl = techniqueType.imageUrl
        )
    }
}