package com.example.inazuma.dto

import com.example.inazuma.entity.UserData
import com.example.inazuma.service.availableGold
import kotlinx.serialization.Serializable

@Serializable
data class UserDataDTO(
    val userId: String,
    val lockedGold: Long,
    val availableGold: Long,
    val gold: Long,
    val token: Long,
    val badge: Long,
    val createdAt: String
) {
    companion object {
        fun fromEntity(userData: UserData) = UserDataDTO(
            userId = userData.id.value.toString(),
            lockedGold = userData.lockedGold,
            availableGold = userData.availableGold,
            gold = userData.gold,
            token = userData.token,
            badge = userData.badge,
            createdAt = userData.createdAt.toString()
        )
    }
}

@Serializable
data class UserProfileInitializationDTO(
    val userId: String,
    val lockedGold: Long,
    val availableGold: Long,
    val gold: Long,
    val token: Long,
    val badge: Long,
    val createdAt: String,
    val created: Boolean
)