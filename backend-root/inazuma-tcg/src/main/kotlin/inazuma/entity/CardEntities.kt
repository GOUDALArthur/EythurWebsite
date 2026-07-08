package com.example.inazuma.entity

import org.jetbrains.exposed.dao.LongEntity
import org.jetbrains.exposed.dao.LongEntityClass
import org.jetbrains.exposed.dao.id.EntityID
import org.jetbrains.exposed.dao.id.LongIdTable
import org.jetbrains.exposed.sql.Table

// === Tables ===

object CardRarities : LongIdTable("card_rarity") {
    val label = varchar("label", 255)
    val rank = integer("rank")
}

object PlayerCards : LongIdTable("player_card") {
    val title = text("title").nullable()
    val strike = short("strike").default(100)
    val attack = short("attack").default(100)
    val defense = short("defense").default(100)
    val speed = short("speed").default(100)
    val physical = short("physical").default(100)
    val agility = short("agility").default(100)
    val power = short("power").default(100)
    val imageUrl = text("image_url")
    val isAvailable = bool("is_available").default(false)
    val isFullArt = bool("is_full_art").default(false)

    val player = reference("player_id", PlayerVariants)
    val rarity = reference("rarity_id", CardRarities)
    val expansion = reference("expansion_id", Expansions)
}

object TechniqueCards : LongIdTable("technique_card") {
    val imageUrl = varchar("image_url", 255)
    val isAvailable = bool("is_available")

    val technique = reference("technique_id", Techniques)
    val rarity = reference("rarity_id", CardRarities)
    val expansion = reference("expansion_id", Expansions)
}

object CardTeams : Table("card_team") {
    val card = reference("id_card", PlayerCards)
    val team = reference("id_team", Teams)
    val teamOrder = short("team_order").nullable()
    override val primaryKey = PrimaryKey(card, team)
}

// === Entities ===

class CardRarity(id: EntityID<Long>) : LongEntity(id) {
    companion object : LongEntityClass<CardRarity>(CardRarities)
    var label by CardRarities.label
    var rank by CardRarities.rank
}

class PlayerCard(id: EntityID<Long>) : LongEntity(id) {
    companion object : LongEntityClass<PlayerCard>(PlayerCards)
    var title by PlayerCards.title
    var strike by PlayerCards.strike
    var attack by PlayerCards.attack
    var defense by PlayerCards.defense
    var speed by PlayerCards.speed
    var physical by PlayerCards.physical
    var agility by PlayerCards.agility
    var power by PlayerCards.power
    var imageUrl by PlayerCards.imageUrl
    var isAvailable by PlayerCards.isAvailable
    var isFullArt by PlayerCards.isFullArt

    var player by PlayerVariant referencedOn PlayerCards.player
    var rarity by CardRarity referencedOn PlayerCards.rarity
    var expansion by Expansion referencedOn PlayerCards.expansion

    val general: Int
        get() = (strike + attack + defense + speed + physical + agility) / 6
}

class TechniqueCard(id: EntityID<Long>) : LongEntity(id) {
    companion object : LongEntityClass<TechniqueCard>(TechniqueCards)
    var imageUrl by TechniqueCards.imageUrl
    var isAvailable by TechniqueCards.isAvailable

    var technique by Technique referencedOn TechniqueCards.technique
    var rarity by CardRarity referencedOn TechniqueCards.rarity
    var expansion by Expansion referencedOn TechniqueCards.expansion
}