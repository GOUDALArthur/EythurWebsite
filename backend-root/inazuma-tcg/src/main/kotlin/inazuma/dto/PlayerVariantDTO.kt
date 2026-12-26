package com.example.inazuma.dto

import com.example.inazuma.entity.PlayerVariant
import kotlinx.serialization.Serializable

@Serializable
data class PlayerVariantDTO(
    val id: Long,
    val nickname: String?,
    val description: String?,
    val positionId: Long,
    val secondPositionId: Long?,
    val player: PlayerDTO,
    val energy: Short,
    val endurance: Short,
    val recovery: Short,
    val fight: Short,
    val combativeness: Short,
    val ardor: Short,
    val techniquesIds: List<Long>
) {
    companion object {
        fun fromEntity(variant: PlayerVariant) = PlayerVariantDTO(
            id = variant.id.value,
            nickname = variant.nickname,
            description = variant.description,
            positionId = variant.position.id.value,
            secondPositionId = variant.secondPosition?.id?.value,
            player = PlayerDTO.fromEntity(variant.player),
            energy = variant.energy,
            endurance = variant.endurance,
            recovery = variant.recovery,
            fight = variant.fight,
            combativeness = variant.combativeness,
            ardor = variant.ardor,
            techniquesIds = variant.techniques.map { it.id.value }
        )
    }
}