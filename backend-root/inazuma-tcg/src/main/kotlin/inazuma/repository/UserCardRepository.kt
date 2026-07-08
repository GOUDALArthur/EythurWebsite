package com.example.inazuma.repository

import com.example.inazuma.entity.PlayerCard
import com.example.inazuma.entity.UserCards
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.transactions.transaction
import java.util.UUID

class UserCardRepository {

    fun saveUserCards(userUuid: UUID, cards: List<PlayerCard>) = transaction {
        cards.forEach { card ->
            UserCards.insert {
                it[userId] = userUuid
                it[playerCard] = card.id.value
                it[isUpgraded] = false
                it[isFavorite] = false
                it[isLocked] = false
                it[matchesPlayed] = 0
            }
        }
    }

}