package com.example.inazuma.dto

import com.example.inazuma.entity.Booster
import kotlinx.serialization.Serializable

@Serializable
data class BoosterDTO(
    val id: Long,
    val name: String,
    val description: String?,
    val price: Long,
    val cssClass: String? = null,
    val groupOrder: Int,
    val playerNumber: Int,
    val techniqueNumber: Int,
    val tokenLowRange: Int,
    val tokenHighRange: Int,

    val group: BoosterGroupDTO,
    val level: BoosterLevelDTO,
    val family: BoosterFamilyDTO
) {
    @Serializable
    data class BoosterGroupDTO(val id: Int, val label: String, val isDisplayed: Boolean, val isOnTheBill: Boolean, val isOnHome: Boolean)

    @Serializable
    data class BoosterLevelDTO(val id: Int, val label: String, val rank: Int, val description: String?)

    @Serializable
    data class BoosterFamilyDTO(val id: Int, val name: String, val imageUrl: String)

    companion object {
        fun fromEntity(booster: Booster) = BoosterDTO(
            id = booster.id.value,
            name = booster.name,
            description = booster.description,
            price = booster.price,
            groupOrder = booster.groupOrder,
            playerNumber = booster.playerNumber,
            techniqueNumber = booster.techniqueNumber,
            tokenLowRange = booster.tokenLowRange,
            tokenHighRange = booster.tokenHighRange,
            group = BoosterGroupDTO(
                id = booster.group.id.value,
                label = booster.group.label,
                isDisplayed = booster.group.isDisplayed,
                isOnTheBill = booster.group.isOnTheBill,
                isOnHome = booster.group.isOnHome
            ),
            level = BoosterLevelDTO(
                id = booster.level.id.value,
                label = booster.level.label,
                rank = booster.level.rank,
                description = booster.level.description
            ),
            family = BoosterFamilyDTO(
                id = booster.family.id.value,
                name = booster.family.name,
                imageUrl = booster.family.imageUrl
            )
        )
    }
}
