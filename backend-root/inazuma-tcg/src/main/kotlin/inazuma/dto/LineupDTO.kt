package com.example.inazuma.dto

import com.example.inazuma.entity.Lineup
import kotlinx.serialization.Serializable

@Serializable
data class LineupDTO(
    val id: Long, val isFavorite: Boolean, val title: String, val isValid: Boolean,
    val userId: String, val createdAt: String, val modifiedAt: String?
) {
    companion object {
        fun fromEntity(entity: Lineup) = LineupDTO(
            entity.id.value, entity.isFavorite, entity.title, entity.isValid,
            entity.userId.toString(), entity.createdAt.toString(), entity.modifiedAt?.toString()
        )
    }
}
