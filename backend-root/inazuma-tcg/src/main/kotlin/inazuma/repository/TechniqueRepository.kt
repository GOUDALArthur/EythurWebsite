package com.example.inazuma.repository

import com.example.inazuma.entity.*
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.transactions.transaction

class TechniqueRepository {

    fun getAllTechniques(): List<Technique> {
        return Technique.all().toList()
    }

    fun getTechniqueById(id: Long): Technique? {
        return Technique.findById(id)
    }

    fun getAllTechniqueByPlayer(playerId: Long): List<Technique> = transaction {
        val query = Techniques
            .innerJoin(PlayerTechniques)
            .selectAll().where { PlayerTechniques.player eq playerId }
            .orderBy(Techniques.type to SortOrder.ASC, Techniques.name to SortOrder.ASC)
        Technique.wrapRows(query).toList()
    }
}