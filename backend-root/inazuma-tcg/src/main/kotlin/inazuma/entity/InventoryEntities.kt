package com.example.inazuma.entity

import org.jetbrains.exposed.dao.Entity
import org.jetbrains.exposed.dao.EntityClass
import org.jetbrains.exposed.dao.LongEntity
import org.jetbrains.exposed.dao.LongEntityClass
import org.jetbrains.exposed.dao.id.EntityID
import org.jetbrains.exposed.dao.id.IdTable
import org.jetbrains.exposed.dao.id.LongIdTable
import org.jetbrains.exposed.sql.Table
import org.jetbrains.exposed.sql.javatime.datetime
import java.time.LocalDateTime
import java.util.UUID

// === Tables ===

object UserDatas : IdTable<UUID>("user_data") {
    override val id = uuid("user_id").entityId()
    val gold = integer("gold")
    val token = integer("token")
    val badge = integer("badge")
    val createdAt = datetime("created_at")
    override val primaryKey = PrimaryKey(id)
}

object InventoryTechniques : Table("inventory_technique") {
    val userId = uuid("user_id")
    val card = reference("card_id", TechniqueCards)
    val quantity = integer("quantity")
    val obtainedAt = datetime("obtained_at").nullable()
    override val primaryKey = PrimaryKey(userId, card)
}

object UserCards : LongIdTable("user_card") {
    val userId = uuid("user_id")
    val playerCard = reference("player_card_id", PlayerCards)
    val matchesPlayed = integer("matches_played").default(0)
    val isUpgraded = bool("is_upgraded").default(false)
    val isFavorite = bool("is_favorite").default(false)
    val isLocked = bool("is_locked").default(false)
    val obtainedAt = datetime("obtained_at").default(LocalDateTime.now())
}

object Expansions : LongIdTable("expansion") {
    val name = varchar("name", 255)
    val createdAt = datetime("created_at")
}

// === Entities ===

class UserData(id: EntityID<UUID>) : Entity<UUID>(id) {
    companion object : EntityClass<UUID, UserData>(UserDatas)
    var gold by UserDatas.gold
    var token by UserDatas.token
    var badge by UserDatas.badge
    var createdAt by UserDatas.createdAt
}

class UserCard(id: EntityID<Long>) : LongEntity(id) {
    companion object : LongEntityClass<UserCard>(UserCards)
    var userId by UserCards.userId
    var playerCard by PlayerCard referencedOn UserCards.playerCard
    var matchesPlayed by UserCards.matchesPlayed
    var isUpgraded by UserCards.isUpgraded
    var isFavorite by UserCards.isFavorite
    var isLocked by UserCards.isLocked
    var obtainedAt by UserCards.obtainedAt
}

class Expansion(id: EntityID<Long>) : LongEntity(id) {
    companion object : LongEntityClass<Expansion>(Expansions)
    var name by Expansions.name
    var createdAt by Expansions.createdAt
}