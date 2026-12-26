package com.example.inazuma.dto

import com.example.inazuma.entity.LineupPlayers
import kotlinx.serialization.Serializable
import org.jetbrains.exposed.sql.ResultRow

@Serializable
data class LineupPlayerDTO(val lineupId: Long, val cardId: Long, val coordinatesId: Long) {
    companion object {
        fun fromRow(row: ResultRow) = LineupPlayerDTO(
            row[LineupPlayers.lineup].value,
            row[LineupPlayers.card].value,
            row[LineupPlayers.coordinates].value
        )
    }
}
