package com.example.inazuma.entity

import org.jetbrains.exposed.dao.IntEntity
import org.jetbrains.exposed.dao.IntEntityClass
import org.jetbrains.exposed.dao.LongEntity
import org.jetbrains.exposed.dao.LongEntityClass
import org.jetbrains.exposed.dao.id.EntityID
import org.jetbrains.exposed.dao.id.IntIdTable
import org.jetbrains.exposed.dao.id.LongIdTable
import org.jetbrains.exposed.sql.Table

// === Tables ===

object BoosterCooldowns : IntIdTable("booster_cooldown") {
    val cooldown = integer("cooldown")
}

object BoosterFamilies : IntIdTable("booster_family") {
    val name = varchar("name", 255)
    val imageUrl = varchar("image_url", 255)
}

object BoosterGains : IntIdTable("booster_gain") {
    val lowRange = integer("low_range")
    val highRange = integer("high_range")
    val dropRate = float("drop_rate")
}

object BoosterGroups : IntIdTable("booster_group") {
    val label = varchar("label", 255)
    val isDisplayed = bool("is_displayed")
    val isOnTheBill = bool("is_on_the_bill")
    val isOnHome = bool("is_on_home")
}

object BoosterLevels : IntIdTable("booster_level") {
    val label = varchar("label", 255)
    val rank = integer("rank")
    val description = varchar("description", 255).nullable()
}

object Boosters : LongIdTable("booster") {
    val name = varchar("name", 255)
    val description = varchar("description", 1000).nullable()
    val price = long("price")
    val groupOrder = integer("group_order")
    val tokenLowRange = integer("token_low_range")
    val tokenHighRange = integer("token_high_range")
    val playerNumber = integer("player_number")
    val techniqueNumber = integer("technique_number")
    val goldCoefficient = float("gold_coefficient")

    val cooldown = reference("cooldown_id", BoosterCooldowns)
    val group = reference("group_id", BoosterGroups)
    val level = reference("level_id", BoosterLevels)
    val family = reference("family_id", BoosterFamilies)
}

object BoosterLevelProbabilities : Table("booster_level_probability") {
    val boosterLevel = reference("booster_level_id", BoosterLevels)
    val cardRarity = reference("card_rarity_id", CardRarities)
    val weight = float("weight")
    override val primaryKey = PrimaryKey(boosterLevel, cardRarity)
}

object BoosterGuaranteedCards : Table("booster_guaranteed_card") {
    val booster = reference("booster_id", Boosters)
    val cardRarity = reference("card_rarity_id", CardRarities)
    val type = varchar("type", 255)
    val iteration = integer("iteration")
    override val primaryKey = PrimaryKey(booster, cardRarity, type)
}

object BoosterTeams : Table("booster_team") {
    val booster = reference("booster_id", Boosters)
    val team = reference("team_id", Teams)
    override val primaryKey = PrimaryKey(booster, team)
}

// === Entities ===

class BoosterCooldown(id: EntityID<Int>) : IntEntity(id) {
    companion object : IntEntityClass<BoosterCooldown>(BoosterCooldowns)
    var cooldown by BoosterCooldowns.cooldown
}

class BoosterFamily(id: EntityID<Int>) : IntEntity(id) {
    companion object : IntEntityClass<BoosterFamily>(BoosterFamilies)
    var name by BoosterFamilies.name
    var imageUrl by BoosterFamilies.imageUrl
}

class BoosterGain(id: EntityID<Int>) : IntEntity(id) {
    companion object : IntEntityClass<BoosterGain>(BoosterGains)
    var lowRange by BoosterGains.lowRange
    var highRange by BoosterGains.highRange
    var dropRate by BoosterGains.dropRate
}

class BoosterGroup(id: EntityID<Int>) : IntEntity(id) {
    companion object : IntEntityClass<BoosterGroup>(BoosterGroups)
    var label by BoosterGroups.label
    var isDisplayed by BoosterGroups.isDisplayed
    var isOnTheBill by BoosterGroups.isOnTheBill
    var isOnHome by BoosterGroups.isOnHome
}

class BoosterLevel(id: EntityID<Int>) : IntEntity(id) {
    companion object : IntEntityClass<BoosterLevel>(BoosterLevels)
    var label by BoosterLevels.label
    var rank by BoosterLevels.rank
    var description by BoosterLevels.description
}

class Booster(id: EntityID<Long>) : LongEntity(id) {
    companion object : LongEntityClass<Booster>(Boosters)
    var name by Boosters.name
    var description by Boosters.description
    var price by Boosters.price
    var groupOrder by Boosters.groupOrder
    var tokenLowRange by Boosters.tokenLowRange
    var tokenHighRange by Boosters.tokenHighRange
    var playerNumber by Boosters.playerNumber
    var techniqueNumber by Boosters.techniqueNumber
    var goldCoefficient by Boosters.goldCoefficient

    var cooldown by BoosterCooldown referencedOn Boosters.cooldown
    var group by BoosterGroup referencedOn Boosters.group
    var level by BoosterLevel referencedOn Boosters.level
    var family by BoosterFamily referencedOn Boosters.family
}
