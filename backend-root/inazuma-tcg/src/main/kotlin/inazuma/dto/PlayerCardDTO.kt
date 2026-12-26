package com.example.inazuma.dto

import com.example.inazuma.entity.PlayerCard
import kotlinx.serialization.Serializable

@Serializable
data class PlayerCardDTO(
    val id: Long,
    val title: String?,
    val general: Int,
    val strike: Int,
    val attack: Int,
    val defense: Int,
    val speed: Int,
    val physical: Int,
    val agility: Int,
    val imageUrl: String,
    val isAvailable: Boolean,
    val canBeFullArt: Boolean,

    val playerId: Long,
    val teams: List<CardTeamDTO>,
    val rarityId: Long,
    val techniquesIds: List<Long>? = null
) {
    @Serializable
    data class CardTeamDTO(val teamId: Long, val teamOrder: Int?)

    companion object {
        fun fromEntity(card: PlayerCard, teams: List<CardTeamDTO> = emptyList()) = PlayerCardDTO(
            id = card.id.value,
            title = card.title,
            general = card.general,
            strike = card.strike.toInt(),
            attack = card.attack.toInt(),
            defense = card.defense.toInt(),
            speed = card.speed.toInt(),
            physical = card.physical.toInt(),
            agility = card.agility.toInt(),
            imageUrl = card.imageUrl,
            isAvailable = card.isAvailable,
            canBeFullArt = card.canBeFullArt,
            playerId = card.player.id.value,
            teams = teams,
            rarityId = card.rarity.id.value,
            techniquesIds = card.techniques.map { it.id.value }
        )
    }
}