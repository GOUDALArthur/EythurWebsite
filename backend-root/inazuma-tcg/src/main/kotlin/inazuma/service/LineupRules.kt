package com.example.inazuma.service

import com.example.inazuma.dto.PitchCoordinatesDTO
import kotlinx.serialization.Serializable

@Serializable
data class Placement(val coordinatesId: Long, val cardId: Long)

@Serializable
data class Eligibility(val player: Long, val zones: Set<Long>, val keeper: Boolean) {
    fun accepts(cell: PitchCoordinatesDTO) = when (cell.type.label) {
        "Substitute" -> true
        "Goalkeeper" -> keeper
        else -> cell.zone.id in zones
    }
}

fun cleanTitle(value: String): String {
    val title = value.trim { it == '\uFEFF' || it in '\t'..'\r' || Character.isSpaceChar(it) }
    require(title.codePointCount(0, title.length) in 3..25) { "Le nom doit contenir entre 3 et 25 caractères." }
    return title
}

class LineupRules(val cells: List<PitchCoordinatesDTO>, private val limit: Int) {
    private val grid = cells.associateBy { it.id }

    fun checkStructure(slots: List<Placement>) {
        require(slots.distinctBy { it.cardId }.size == slots.size &&
            slots.distinctBy { it.coordinatesId }.size == slots.size) { "Case ou exemplaire en double." }
        val field = slots.map {
            require(grid[it.coordinatesId]?.isEditable == true) { "Case inaccessible." }
            grid.getValue(it.coordinatesId)
        }.filter { it.type.label == "Player" }
        require(field.none { a -> field.any { b ->
            a.zone.id == b.zone.id && kotlin.math.abs(a.x - b.x) + kotlin.math.abs(a.y - b.y) == 1
        } }) { "Deux cases voisines dans une même zone." }
    }

    fun reasons(requested: List<Placement>, owned: Map<Long, Eligibility>): List<String> = buildList {
        val slots = requested.filter { it.cardId in owned }
        val occupied = slots.map { grid.getValue(it.coordinatesId) }
        val starters = occupied.count { it.type.label != "Substitute" }
        if (slots.size != requested.size) add("Un exemplaire ne vous appartient plus et a été retiré.")
        if (slots.size !in 8..16) add("Il faut entre 8 et 16 joueurs.")
        if (starters > 11) add("Maximum 11 titulaires.")
        if (starters < slots.size && starters != 11) add("Le banc exige 11 titulaires.")
        if (occupied.none { it.type.label == "Goalkeeper" }) add("Gardien manquant.")
        if (slots.any { owned[it.cardId]?.accepts(grid.getValue(it.coordinatesId)) == false })
            add("Un ou plusieurs joueurs sont hors poste.")
        occupied.filter { it.type.label == "Player" }.groupingBy { it.zone }.eachCount()
            .filterValues { it > limit }.keys.forEach { add("Maximum $limit joueurs de champ en zone « ${it.label} ».") }
        val players = slots.mapNotNull { owned[it.cardId]?.player }
        if (players.distinct().size != players.size) add("Un joueur apparaît plusieurs fois.")
    }
}
