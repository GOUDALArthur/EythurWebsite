package com.example.inazuma.dto

import com.example.inazuma.entity.UserData
import kotlinx.serialization.Serializable

@Serializable
data class UserDataDTO(
    val userId: String,
    val gold: Int,
    val token: Int,
    val badge: Int,
    val createdAt: String
) {
    companion object {
        fun fromEntity(userData: UserData) = UserDataDTO(
            userId = userData.id.value.toString(),
            gold = userData.gold,
            token = userData.token,
            badge = userData.badge,
            createdAt = userData.createdAt.toString()
        )
    }
}