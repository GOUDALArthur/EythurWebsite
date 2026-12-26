package com.example.inazuma.repository

import com.example.inazuma.entity.*
import org.jetbrains.exposed.dao.with
import org.jetbrains.exposed.sql.*

class TechniqueRepository {

    fun getAllTechniques(): List<Technique> {
        return Technique.all()
            .with(
                Technique::element,
                Technique::type,
                Technique::mastery
            ).toList()
    }

    fun findTechniqueById(id: Long): Technique? {
        return Technique.findById(id)
    }

    fun getAllTechniqueByPlayer(playerId: Long): List<Technique> {
        val query = Techniques
            .innerJoin(PlayerTechniques)
            .selectAll().where { PlayerTechniques.player eq playerId }
            .orderBy(Techniques.type to SortOrder.ASC, Techniques.power to SortOrder.ASC, Techniques.name to SortOrder.ASC)

        return Technique.wrapRows(query)
            .with(
                Technique::element,
                Technique::type,
                Technique::mastery
            ).toList()
    }

    fun findTechniqueMasteryById(id: Long): TechniqueMastery? {
        return TechniqueMastery.findById(id)
    }
}