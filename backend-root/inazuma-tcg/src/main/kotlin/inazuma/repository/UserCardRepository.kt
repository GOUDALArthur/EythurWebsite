package com.example.inazuma.repository

import com.example.inazuma.entity.PlayerCard
import com.example.inazuma.entity.UserCard
import com.example.inazuma.entity.UserCards
import com.example.inazuma.dto.DebugUserCardDTO
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update
import java.util.UUID

class UserCardRepository {

    fun appearances(owner: UUID) = UserCards
        .select(UserCards.id, UserCards.playerCard, UserCards.isFoil, UserCards.isPrismatic, UserCards.isFullArt, UserCards.isLocked)
        .where { UserCards.userId eq owner }.orderBy(UserCards.id)
        .map { com.example.inazuma.dto.CardAppearance(it[UserCards.id].value, it[UserCards.playerCard].value,
            it[UserCards.isFoil], it[UserCards.isPrismatic], it[UserCards.isFullArt], it[UserCards.isLocked]) }

    fun findDebugUserCards(userUuid: UUID): List<DebugUserCardDTO> = UserCards.selectAll()
        .where { UserCards.userId eq userUuid }
        .orderBy(UserCards.id)
        .map { DebugUserCardDTO(it[UserCards.id].value, it[UserCards.playerCard].value) }

    fun deleteUserCard(userUuid: UUID, cardId: Long): Int = UserCards.deleteWhere {
        (userId eq userUuid) and (id eq cardId)
    }

    fun setFavorite(userUuid: UUID, cardId: Long, favorite: Boolean): Boolean =
        UserCards.update({ (UserCards.userId eq userUuid) and (UserCards.id eq cardId) }) {
            it[isFavorite] = favorite
        } == 1

    fun insertUserCards(userUuid: UUID, cards: List<PlayerCard>) {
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

    fun findUserCardsByPlayerCardId(userUuid: UUID, cardId: Long): List<UserCard> {
        return UserCards
            .selectAll().where { (UserCards.userId eq userUuid) and (UserCards.playerCard eq cardId) }
            .orderBy(UserCards.id)
            .map { UserCard.wrapRow(it) }
    }

    fun findUserCardById(userUuid: UUID, cardId: Long, forUpdate: Boolean = false): UserCard? {
        val query = UserCards
            .selectAll().where { (UserCards.userId eq userUuid) and (UserCards.id eq cardId) }
        if (forUpdate) query.forUpdate()
        return query.singleOrNull()?.let { UserCard.wrapRow(it) }
    }

}
