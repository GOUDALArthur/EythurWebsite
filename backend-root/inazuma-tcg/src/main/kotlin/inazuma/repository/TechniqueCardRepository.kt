package com.example.inazuma.repository

import com.example.inazuma.entity.*
import com.example.inazuma.dto.DebugCardDTO
import org.jetbrains.exposed.dao.with
import org.jetbrains.exposed.sql.*

class TechniqueCardRepository {

    fun getAvailableDebugCards(): List<DebugCardDTO> =
        (TechniqueCards innerJoin Techniques innerJoin CardRarities)
            .select(TechniqueCards.id, Techniques.name, CardRarities.label)
            .where { TechniqueCards.isAvailable eq true }
            .map { row ->
                DebugCardDTO(row[TechniqueCards.id].value, "${row[Techniques.name]} · ${row[CardRarities.label]}")
            }

    fun getAllCards(onlyAvailable: Boolean? = null): List<TechniqueCard> {
        val query = TechniqueCards
            .innerJoin(Techniques)
            .innerJoin(CardRarities)
            .selectAll()
            .where {
                onlyAvailable?.let { TechniqueCards.isAvailable eq it } ?: Op.TRUE // Op.TRUE = pas de filtre
            }
            .orderBy(CardRarities.rank to SortOrder.ASC, Techniques.name to SortOrder.ASC)

        return TechniqueCard.wrapRows(query)
            .with(
                TechniqueCard::technique,
                TechniqueCard::rarity,
                TechniqueCard::expansion
            )
            .toList()
    }

    fun findCardById(id: Long): TechniqueCard? {
        return TechniqueCard.findById(id)
    }

    fun getCardsForTechnique(techniqueId: Long, onlyAvailable: Boolean? = null) : List<TechniqueCard> {
        val query = TechniqueCards
            .innerJoin(Techniques)
            .innerJoin(CardRarities)
            .selectAll()
            .where {
                val baseCondition = Techniques.id eq techniqueId
                onlyAvailable?.let { baseCondition and (TechniqueCards.isAvailable eq it) } ?: baseCondition
            }
            .orderBy(CardRarities.rank to SortOrder.ASC, Techniques.name to SortOrder.ASC)

        return TechniqueCard.wrapRows(query)
            .with(
                TechniqueCard::technique,
                TechniqueCard::rarity,
                TechniqueCard::expansion
            )
            .toList()
    }
}
