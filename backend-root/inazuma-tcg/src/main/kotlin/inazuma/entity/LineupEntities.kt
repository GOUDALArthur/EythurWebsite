package com.example.inazuma.entity

import org.jetbrains.exposed.dao.LongEntity
import org.jetbrains.exposed.dao.LongEntityClass
import org.jetbrains.exposed.dao.id.EntityID
import org.jetbrains.exposed.dao.id.LongIdTable
import org.jetbrains.exposed.sql.Table
import org.jetbrains.exposed.sql.javatime.timestampWithTimeZone
import org.postgresql.util.PGobject

enum class CoordinatesTypeLabel { Player, Goalkeeper, Substitute }

object CoordinatesTypes : LongIdTable("coordinates_type") {
    val label = customEnumeration("label", "coordinates_type_enum",
        { CoordinatesTypeLabel.valueOf(it.toString()) },
        { PGobject().apply { type = "coordinates_type_enum"; value = it.name } }).uniqueIndex()
}

object PitchZones : LongIdTable("pitch_zone") {
    val label = text("label").uniqueIndex()
}

object PitchCoordinatesTable : LongIdTable("pitch_coordinates") {
    val x = short("x")
    val y = short("y")
    val zone = reference("zone_id", PitchZones)
    val type = reference("type_id", CoordinatesTypes)
    val isEditable = bool("is_editable").default(true)
}

object Lineups : LongIdTable("lineup") {
    val title = text("title")
    val isFavorite = bool("is_favorite").default(false)
    val isValid = bool("is_valid").default(false)
    val userId = uuid("user_id")
    val createdAt = timestampWithTimeZone("created_at")
    val modifiedAt = timestampWithTimeZone("modified_at").nullable()
}

object LineupPlayers : Table("lineup_player") {
    val lineup = reference("lineup_id", Lineups)
    val card = reference("card_id", UserCards)
    val coordinates = reference("coordinates_id", PitchCoordinatesTable)
    override val primaryKey = PrimaryKey(lineup, card)
}

class CoordinatesType(id: EntityID<Long>) : LongEntity(id) {
    companion object : LongEntityClass<CoordinatesType>(CoordinatesTypes)
    var label by CoordinatesTypes.label
}

class PitchZone(id: EntityID<Long>) : LongEntity(id) {
    companion object : LongEntityClass<PitchZone>(PitchZones)
    var label by PitchZones.label
}

class PitchCoordinates(id: EntityID<Long>) : LongEntity(id) {
    companion object : LongEntityClass<PitchCoordinates>(PitchCoordinatesTable)
    var x by PitchCoordinatesTable.x
    var y by PitchCoordinatesTable.y
    var zone by PitchZone referencedOn PitchCoordinatesTable.zone
    var type by CoordinatesType referencedOn PitchCoordinatesTable.type
    var isEditable by PitchCoordinatesTable.isEditable
}

class Lineup(id: EntityID<Long>) : LongEntity(id) {
    companion object : LongEntityClass<Lineup>(Lineups)
    var title by Lineups.title
    var isFavorite by Lineups.isFavorite
    var isValid by Lineups.isValid
    var userId by Lineups.userId
    var createdAt by Lineups.createdAt
    var modifiedAt by Lineups.modifiedAt
}
