package com.example.inazuma.dto

import kotlinx.serialization.Serializable

@Serializable
data class DebugAccessDTO(val allowed: Boolean)

@Serializable
data class DebugCardDTO(val id: Long, val label: String, val quantity: Int = 0)

@Serializable
data class DebugUserCardDTO(val id: Long, val playerCardId: Long)

@Serializable
data class DebugStateDTO(
    val gold: Long,
    val token: Long,
    val playerCards: List<DebugCardDTO>,
    val techniqueCards: List<DebugCardDTO>,
    val userCards: List<DebugUserCardDTO>
)

@Serializable
data class DebugTechniqueDTO(
    val id: Long,
    val name: String,
    val stepOne: Int,
    val stepTwo: Int,
    val masteryLevel: Int,
    val masteryProgress: Int
)

@Serializable
data class DebugCurrencyDTO(val quantity: Long)

@Serializable
data class DebugQuantityDTO(val quantity: Int)

@Serializable
data class DebugMasteryDTO(val masteryLevel: Int, val masteryProgress: Int)

@Serializable
data class DebugCollectionItemDTO(val cardId: Long, val quantity: Int, val condition: String? = null)

@Serializable
data class DebugCollectionDTO(
    val name: String,
    val players: List<DebugCollectionItemDTO>,
    val techniques: List<DebugCollectionItemDTO>,
    val playerRewards: List<DebugCollectionItemDTO>,
    val techniqueRewards: List<DebugCollectionItemDTO>,
    val id: Long? = null,
    val version: String? = null
)
