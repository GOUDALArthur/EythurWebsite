package com.example.inazuma.dto

import com.example.inazuma.entity.Player
import kotlinx.serialization.Serializable

@Serializable
data class PlayerDTO(
    val id: Long,
    val name: String,
    val elementId: Long
) {
    companion object {
        fun fromEntity(player: Player) = PlayerDTO(
            id = player.id.value,
            name = player.name,
            elementId = player.element.id.value
        )
    }
}