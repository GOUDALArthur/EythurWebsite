package com.example.inazuma.dto

import com.example.inazuma.entity.PitchCoordinates
import kotlinx.serialization.Serializable

@Serializable
data class PitchCoordinatesDTO(
    val id: Long, val x: Short, val y: Short,
    val zone: PitchZoneDTO, val type: CoordinatesTypeDTO, val isEditable: Boolean
) {
    companion object {
        fun fromEntity(entity: PitchCoordinates) = PitchCoordinatesDTO(
            entity.id.value, entity.x, entity.y,
            PitchZoneDTO.fromEntity(entity.zone), CoordinatesTypeDTO.fromEntity(entity.type), entity.isEditable
        )
    }
}
