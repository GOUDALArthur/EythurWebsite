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
    val power: Int,
    val imageUrl: String,
    val isAvailable: Boolean,
    val isFullArt: Boolean,
    val isObtained: Boolean,

    val player: PlayerVariantDTO?,
    val teams: List<CardTeamDTO>,
    val rarity: RarityInfoDTO?
) {
    @Serializable
    data class CardTeamDTO(val team: TeamInfoDTO, val teamOrder: Int?)

    @Serializable
    data class TeamInfoDTO(val id: Long, val name: String, val logo: String?, val isReal: Boolean)

    @Serializable
    data class RarityInfoDTO(val id: Long, val label: String, val level: Int)

    companion object {
        fun fromEntity(card: PlayerCard, isObtained: Boolean, teams: List<CardTeamDTO>) = PlayerCardDTO(
            id = card.id.value,
            title = card.title,
            general = card.general,
            strike = card.strike.toInt(),
            attack = card.attack.toInt(),
            defense = card.defense.toInt(),
            speed = card.speed.toInt(),
            physical = card.physical.toInt(),
            agility = card.agility.toInt(),
            power = card.power.toInt(),
            imageUrl = card.imageUrl,
            isAvailable = card.isAvailable,
            isFullArt = card.isFullArt,
            isObtained = isObtained,
            player = card.player.let { PlayerVariantDTO.fromEntity(it) },
            teams = teams,
            rarity = card.rarity.let { RarityInfoDTO(it.id.value, it.label, it.rank) }
        )
    }
}