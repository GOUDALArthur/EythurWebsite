package com.example.inazuma.entity

import org.jetbrains.exposed.dao.LongEntity
import org.jetbrains.exposed.dao.LongEntityClass
import org.jetbrains.exposed.dao.id.EntityID
import org.jetbrains.exposed.dao.id.LongIdTable
import org.jetbrains.exposed.sql.Table

// === Tables ===

object TechniqueMasteries : LongIdTable("technique_mastery") {
    val stepOne = integer("step_one")
    val stepTwo = integer("step_two")
}

object TechniqueTypes : LongIdTable("technique_type") {
    val label = varchar("label", 255)
    val imageUrl = varchar("image_url", 255)
}

object Techniques : LongIdTable("technique") {
    val name = varchar("name", 255)
    val description = varchar("description", 1000)
    val power = integer("power")
    val blockade = bool("blockade").default(false)
    val longShot = bool("long_shot").default(false)
    val chain = bool("chain").default(false)

    val element = reference("element_id", Elements)
    val type = reference("type_id", TechniqueTypes)
    val mastery = reference("mastery_id", TechniqueMasteries)
}

object TechniquesLearnt : Table("technique_learnt") {
    val userCard = reference("user_card_id", UserCards)
    val technique = reference("technique_id", Techniques)
    val masteryLevel = integer("mastery_level").default(1)
    val masteryProgress = integer("mastery_progress").default(0)
    override val primaryKey = PrimaryKey(userCard, technique)
}

// === Entities ===

class TechniqueMastery(id: EntityID<Long>) : LongEntity(id) {
    companion object : LongEntityClass<TechniqueMastery>(TechniqueMasteries)
    var stepOne by TechniqueMasteries.stepOne
    var stepTwo by TechniqueMasteries.stepTwo
}

class TechniqueType(id: EntityID<Long>) : LongEntity(id) {
    companion object : LongEntityClass<TechniqueType>(TechniqueTypes)
    var label by TechniqueTypes.label
    var imageUrl by TechniqueTypes.imageUrl
}

class Technique(id: EntityID<Long>) : LongEntity(id) {
    companion object : LongEntityClass<Technique>(Techniques)
    var name by Techniques.name
    var description by Techniques.description
    var power by Techniques.power
    var blockade by Techniques.blockade
    var longShot by Techniques.longShot
    var chain by Techniques.chain

    var element by Element referencedOn Techniques.element
    var type by TechniqueType referencedOn Techniques.type
    var mastery by TechniqueMastery referencedOn Techniques.mastery
}