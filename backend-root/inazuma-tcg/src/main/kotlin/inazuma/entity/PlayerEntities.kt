package com.example.inazuma.entity

import org.jetbrains.exposed.dao.LongEntity
import org.jetbrains.exposed.dao.LongEntityClass
import org.jetbrains.exposed.dao.id.EntityID
import org.jetbrains.exposed.dao.id.LongIdTable
import org.jetbrains.exposed.sql.Table

// === Tables ===

object Positions : LongIdTable("position") {
    val label = varchar("label", 255)
}

object Teams : LongIdTable("team") {
    val name = text("name")
    val logo = text("logo").nullable()
    val isReal = bool("is_real").default(true)
}

object Elements : LongIdTable("element") {
    val label = varchar("label", 255)
    val imageUrl = varchar("image_url", 255)
}

object Players : LongIdTable("player") {
    val name = text("name")
}

object PlayerVariants : LongIdTable("player_variant") {
    val nickname = text("nickname").nullable()
    val position = reference("position_id", Positions)
    val element = reference("element_id", Elements)
    val secondPosition = reference("second_position_id", Positions)
    val description = text("description").nullable()
    val player = reference("player_id", Players)
}

object PlayerTechniques : Table("player_technique") {
    val player = reference("player_id", PlayerVariants)
    val technique = reference("technique_id", Techniques)

    override val primaryKey = PrimaryKey(player, technique)
}

// === Entities ===

class Position(id: EntityID<Long>) : LongEntity(id) {
    companion object : LongEntityClass<Position>(Positions)
    var label by Positions.label
}

class Team(id: EntityID<Long>) : LongEntity(id) {
    companion object : LongEntityClass<Team>(Teams)
    var name by Teams.name
    var logo by Teams.logo
    var isReal by Teams.isReal
}

class Element(id: EntityID<Long>) : LongEntity(id) {
    companion object : LongEntityClass<Element>(Elements)
    var label by Elements.label
    var imageUrl by Elements.imageUrl
}

class Player(id: EntityID<Long>) : LongEntity(id) {
    companion object : LongEntityClass<Player>(Players)
    var name by Players.name
}

class PlayerVariant(id: EntityID<Long>) : LongEntity(id) {
    companion object : LongEntityClass<PlayerVariant>(PlayerVariants)
    var nickname by PlayerVariants.nickname
    var position by Position referencedOn PlayerVariants.position
    var element by Element referencedOn PlayerVariants.element
    var secondPosition by Position referencedOn PlayerVariants.secondPosition
    var description by PlayerVariants.description
    var player by Player referencedOn PlayerVariants.player

    var techniques by Technique via PlayerTechniques
}