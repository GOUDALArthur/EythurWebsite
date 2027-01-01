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
import org.jetbrains.exposed.sql.javatime.timestampWithTimeZone
import java.util.UUID

// === Tables ===

object UserDatas : IdTable<UUID>("user_data") {
    override val id = uuid("user_id").entityId()
    val lockedGold = long("locked_gold")
    val gold = long("gold")
    val token = long("token")
    val badge = long("badge")
    val createdAt = timestampWithTimeZone("created_at")
    override val primaryKey = PrimaryKey(id)
}

object InventoryTechniques : Table("inventory_technique") {
    val userId = uuid("user_id")
    val card = reference("card_id", TechniqueCards)
    val quantityObtained = integer("quantity_obtained")
    val quantityHeld = integer("quantity_held")
    val quantityBound = integer("quantity_bound")
    val quantityConsumed = integer("quantity_consumed")
    val obtainedAt = timestampWithTimeZone("obtained_at").databaseGenerated()
    override val primaryKey = PrimaryKey(userId, card)
}

object UserCards : LongIdTable("user_card") {
    val userId = uuid("user_id")
    val playerCard = reference("player_card_id", PlayerCards)
    val matchesPlayed = long("matches_played").default(0L)
    val isUpgraded = bool("is_upgraded").default(false)
    val isMaxed = bool("is_maxed").default(false)
    val isFavorite = bool("is_favorite").default(false)
    val isFoil = bool("is_foil").default(false)
    val isPrismatic = bool("is_prismatic").default(false)
    val isFullArt = bool("is_full_art").default(false)
    val isLocked = bool("is_locked").default(false)
    val obtainedAt = timestampWithTimeZone("obtained_at").databaseGenerated()
    val saleAvailableAt = timestampWithTimeZone("sale_available_at").nullable()
}

object Expansions : LongIdTable("expansion") {
    val name = varchar("name", 255)
    val createdAt = datetime("created_at")
}

// === Entities ===

class UserData(id: EntityID<UUID>) : Entity<UUID>(id) {
    companion object : EntityClass<UUID, UserData>(UserDatas)
    var lockedGold by UserDatas.lockedGold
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
    var isMaxed by UserCards.isMaxed
    var isFavorite by UserCards.isFavorite
    val isFoil by UserCards.isFoil
    val isPrismatic by UserCards.isPrismatic
    val isFullArt by UserCards.isFullArt
    var isLocked by UserCards.isLocked
    val saleAvailableAt by UserCards.saleAvailableAt
    var obtainedAt by UserCards.obtainedAt
}

class Expansion(id: EntityID<Long>) : LongEntity(id) {
    companion object : LongEntityClass<Expansion>(Expansions)
    var name by Expansions.name
    var createdAt by Expansions.createdAt
}