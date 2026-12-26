package com.example.inazuma.dto

import com.example.inazuma.entity.CoordinatesType
import kotlinx.serialization.Serializable

@Serializable
data class CoordinatesTypeDTO(
    val id: Long, val label: String
) {
    companion object {
        fun fromEntity(entity: CoordinatesType) = CoordinatesTypeDTO(
            entity.id.value, entity.label.name
        )
    }
}
