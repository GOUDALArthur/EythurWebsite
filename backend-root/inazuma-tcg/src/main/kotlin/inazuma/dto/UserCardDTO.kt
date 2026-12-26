package com.example.inazuma.dto

import com.example.inazuma.entity.UserCard
import kotlinx.serialization.Serializable

internal fun List<UserCardDTO.TechniqueLearntDTO>.hasAllAtLevel(level: Int) =
    isNotEmpty() && all { it.masteryLevel >= level }

@Serializable
data class CardAppearance(val id: Long, val modelId: Long, val isFoil: Boolean,
                          val isPrismatic: Boolean, val isFullArt: Boolean, val isLocked: Boolean)

@Serializable
data class UserCardFavoriteDTO(val isFavorite: Boolean)

@Serializable
data class UserCardDTO (
    val id: Long,
    val card: PlayerCardDTO,
    val userId: String,
    val matchesPlayed: Long,
    val isUpgraded: Boolean,
    val isMaxed: Boolean,
    val isFavorite: Boolean,
    val isFoil: Boolean,
    val isPrismatic: Boolean,
    val isFullArt: Boolean,
    val isLocked: Boolean,
    val obtainedAt: String,
    val saleAvailableAt: String?,

    val techniquesLearnt: List<TechniqueLearntDTO>? = null,

    val instanceNumber: Int? = null
) {
    @Serializable
    data class TechniqueLearntDTO(val id: Long, val masteryLevel: Int, val masteryProgress: Int)

    companion object {
        fun fromEntity(
            userCard: UserCard,
            techniquesLearnt: List<TechniqueLearntDTO>? = null,
            instanceNumber: Int? = null
        ): UserCardDTO {
            return UserCardDTO(
                id = userCard.id.value,
                card = PlayerCardDTO.fromEntity(userCard.playerCard),
                userId = userCard.userId.toString(),
                matchesPlayed = userCard.matchesPlayed,
                isUpgraded = techniquesLearnt?.hasAllAtLevel(1) ?: userCard.isUpgraded,
                isMaxed = techniquesLearnt?.hasAllAtLevel(3) ?: userCard.isMaxed,
                isFavorite = userCard.isFavorite,
                isFoil = userCard.isFoil,
                isPrismatic = userCard.isPrismatic,
                isFullArt = userCard.isFullArt,
                isLocked = userCard.isLocked,
                saleAvailableAt = userCard.saleAvailableAt?.toString(),
                obtainedAt = userCard.obtainedAt.toString(),
                techniquesLearnt = techniquesLearnt,
                instanceNumber = instanceNumber
            )
        }
    }
}
