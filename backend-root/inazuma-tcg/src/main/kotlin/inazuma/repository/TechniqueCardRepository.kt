package com.example.inazuma.repository

import com.example.inazuma.entity.*
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.transactions.transaction
import java.util.UUID

class TechniqueCardRepository {

    fun getAllCards(): List<TechniqueCard> = transaction {
        val query = TechniqueCards
            .innerJoin(Techniques)
            .innerJoin(CardRarities)
            .selectAll()
            .orderBy(TechniqueCards.id to SortOrder.ASC)
        TechniqueCard.wrapRows(query).toList()
    }

    fun getAvailableCards(): List<TechniqueCard> = transaction {
        val query = TechniqueCards
            .innerJoin(Techniques)
            .innerJoin(CardRarities)
            .selectAll().where { TechniqueCards.isAvailable eq true }
            .orderBy(CardRarities.rank to SortOrder.ASC, Techniques.name to SortOrder.ASC)
        TechniqueCard.wrapRows(query).toList()
    }

    fun getUnavailableCards(): List<TechniqueCard> = transaction {
        val query = TechniqueCards
            .innerJoin(Techniques)
            .innerJoin(CardRarities)
            .selectAll().where { TechniqueCards.isAvailable eq false }
            .orderBy(TechniqueCards.id to SortOrder.ASC)
        TechniqueCard.wrapRows(query).toList()
    }

    fun getUserCardIds(userUuid: UUID): List<Long> = transaction {
        InventoryTechniques
            .selectAll().where { InventoryTechniques.userId eq userUuid }
            .map { it[InventoryTechniques.card].value }
    }
}