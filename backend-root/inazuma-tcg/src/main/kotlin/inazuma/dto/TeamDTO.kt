package com.example.inazuma.dto

import com.example.inazuma.entity.Team
import kotlinx.serialization.Serializable

@Serializable
data class TeamDTO(
    val id: Long,
    val name: String,
    val logo: String?,
    val isReal: Boolean
) {
    companion object {
        fun fromEntity(team: Team) = TeamDTO(
            id = team.id.value,
            name = team.name,
            logo = team.logo,
            isReal = team.isReal
        )
    }
}