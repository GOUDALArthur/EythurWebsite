package com.example.inazuma.dto

import com.example.inazuma.entity.PitchZone
import kotlinx.serialization.Serializable

@Serializable
data class PitchZoneDTO(
    val id: Long, val label: String
) {
    companion object {
        fun fromEntity(entity: PitchZone) = PitchZoneDTO(
            entity.id.value, entity.label
        )
    }
}
