package com.example.inazuma.dto

import com.example.inazuma.entity.Position
import kotlinx.serialization.Serializable

@Serializable
data class PositionDTO(
    val id: Long,
    val label: String,
    val pitchZone: PitchZoneDTO? = null
) {
    companion object {
        fun fromEntity(position: Position) = PositionDTO(
            id = position.id.value,
            label = position.label,
            pitchZone = position.pitchZone?.let(PitchZoneDTO::fromEntity)
        )
    }
}