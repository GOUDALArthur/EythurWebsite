package com.example.inazuma.service

import com.example.inazuma.database.InazumaDatabaseFactory
import com.example.inazuma.dto.*
import com.example.inazuma.entity.*
import com.example.inazuma.repository.InventoryTechniqueRepository
import com.example.inazuma.repository.PlayerCardRepository
import com.example.inazuma.repository.TechniqueCardRepository
import com.example.inazuma.repository.TechniqueLearningRepository
import com.example.inazuma.repository.UserCardRepository
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import java.util.UUID

class DebugService(
    private val playerCards: PlayerCardRepository,
    private val techniqueCards: TechniqueCardRepository,
    private val userCards: UserCardRepository,
    private val inventory: InventoryTechniqueRepository,
    private val learning: TechniqueLearningRepository,
    private val users: com.example.inazuma.repository.UserRepository,
    private val progression: UserCardService
) {
    fun getState(userUuid: UUID): DebugStateDTO = transaction(InazumaDatabaseFactory.db) {
        val user = UserData.findById(userUuid) ?: fail("Compte Inazuma TCG introuvable")
        val stock = inventory.getAllForUser(userUuid).associate { it.cardId to it.quantities.held }
        val players = playerCards.getAvailableDebugCards().sortedBy { it.label }
        val techniques = techniqueCards.getAvailableDebugCards().map { card ->
            card.copy(quantity = stock[card.id] ?: 0)
        }.sortedBy { it.label }
        val availablePlayerIds = players.map { it.id }.toSet()
        val availableInstances = userCards.findDebugUserCards(userUuid).filter { it.playerCardId in availablePlayerIds }

        DebugStateDTO(user.gold, user.token, players, techniques, availableInstances)
    }

    fun getTechniques(userUuid: UUID, cardId: Long): List<DebugTechniqueDTO> = transaction(InazumaDatabaseFactory.db) {
        val card = findAvailableInstance(userUuid, cardId)
        val learned = learning.getAllTechniquesLearningForCard(cardId).associateBy { it.techniqueId }
        card.availableTechniques().map { technique ->
            val current = learned[technique.id.value]
            DebugTechniqueDTO(technique.id.value, technique.name, technique.mastery.stepOne, technique.mastery.stepTwo,
                current?.masteryLevel ?: 0, current?.masteryProgress ?: 0)
        }.sortedBy { it.name }
    }

    fun changeCurrency(userUuid: UUID, currency: String, quantity: Long, absolute: Boolean = false) {
        if (currency !in setOf("gold", "token")) fail("Monnaie inconnue")
        if (!absolute && quantity == 0L) fail("La quantité doit être différente de zéro")
        try {
            marketWrite {
                owners(listOf(userUuid))
                val user = users.findByIdForUpdate(userUuid) ?: fail("Compte Inazuma TCG introuvable")
                adjust(user, quantity, absolute, currency == "gold")
            }
        } catch (_: ArithmeticException) {
            fail("Limite dépassée")
        } catch (_: MarketConflict) {
            fail("Solde disponible insuffisant")
        }
    }

    fun addPlayers(userUuid: UUID, cardId: Long, quantity: Int) = change(userUuid) {
        if (quantity !in 1..100) fail("Choisis entre 1 et 100 exemplaires")
        val card = PlayerCard.findById(cardId)?.takeIf { it.isAvailable }
            ?: fail("Carte joueur indisponible")
        userCards.insertUserCards(userUuid, List(quantity) { card })
    }

    fun removePlayer(userUuid: UUID, cardId: Long) = change(userUuid, cardId, destruction = true) {
        editable(userUuid, cardId)
        learning.deleteAllForCard(cardId)
        check(userCards.deleteUserCard(userUuid, cardId) == 1)
    }

    fun changeManuscripts(userUuid: UUID, cardId: Long, quantity: Int, absolute: Boolean = false) = change(userUuid) {
        if (techniqueCards.findCardById(cardId)?.isAvailable != true) fail("Manuscrit indisponible")
        val current = inventory.findCard(userUuid, cardId, forUpdate = true)?.quantities
        val previous = current?.held ?: 0
        val held = adjustedQuantity(previous, quantity, absolute)
        if (held == previous) return@change
        if (current == null) {
            inventory.insertCard(userUuid, cardId, held)
        } else {
            val obtained = if (held > previous) adjustedQuantity(current.obtained, held - previous) else current.obtained
            inventory.updateCard(userUuid, cardId, obtained, held)
        }
    }

    fun setMastery(userUuid: UUID, cardId: Long, techniqueId: Long, mastery: DebugMasteryDTO) = change(userUuid, cardId) {
        val card = editable(userUuid, cardId)
        val technique = card.availableTechniques().find { it.id.value == techniqueId }
            ?: fail("Technique indisponible pour cet exemplaire")
        val level = mastery.masteryLevel
        val progress = mastery.masteryProgress
        val maxProgress = when (level) {
            0, 3 -> 0
            1 -> (technique.mastery.stepOne.toLong() - 1).coerceAtLeast(0).toInt()
            2 -> (technique.mastery.stepTwo.toLong() - 1).coerceAtLeast(0).toInt()
            else -> fail("Le niveau doit être compris entre 0 et 3")
        }
        if (progress !in 0..maxProgress) fail("La progression doit être comprise entre 0 et $maxProgress")

        if (level == 0) {
            learning.deleteTechniqueLearning(cardId, techniqueId)
        } else {
            learning.insertTechniqueLearning(cardId, techniqueId)
            check(learning.updateTechniqueLearning(cardId, techniqueId, level, progress))
        }
        progression.refreshStatus(card)
    }

    private fun editable(owner: UUID, id: Long) =
        findAvailableInstance(owner, id, forUpdate = true).takeUnless { it.isLocked }
            ?: fail("Exemplaire verrouillé")

    private fun findAvailableInstance(userUuid: UUID, cardId: Long, forUpdate: Boolean = false): UserCard =
        userCards.findUserCardById(userUuid, cardId, forUpdate)?.takeIf { it.playerCard.isAvailable }
            ?: fail("Exemplaire introuvable ou indisponible")

    private fun UserCard.availableTechniques(): List<Technique> =
        (playerCard.player.techniques.toList() + playerCard.techniques.toList()).distinctBy { it.id.value }

    private fun adjustedQuantity(current: Int, quantity: Int, absolute: Boolean = false): Int {
        if (absolute) {
            if (quantity < 0) fail("La valeur cible doit être positive ou nulle")
            return quantity
        }
        if (quantity == 0) fail("La quantité doit être différente de zéro")
        val result = current.toLong() + quantity
        if (result !in 0L..Int.MAX_VALUE.toLong()) fail("Quantité insuffisante ou limite dépassée")
        return result.toInt()
    }

    private fun change(userUuid: UUID, card: Long? = null, destruction: Boolean = false, action: () -> Unit) {
        marketWrite(graph = destruction, evolution = card != null) {
            owners(listOf(userUuid))
            val refs = card?.let { references(listOf(it)) }
            UserDatas.selectAll().where { UserDatas.id eq userUuid }.forUpdate().singleOrNull()
                ?: fail("Compte Inazuma TCG introuvable")
            val affectedPending = if (destruction && card != null) {
                protectExpiry(listOf(card), destroying = true)
                if (refs?.hasOffers == true) query(
                    """SELECT DISTINCT o.user_id, a.user_id FROM trade_offer o
                       JOIN to_form f ON o.id=f.trade_offer_id
                       JOIN ad a ON a.id=o.ad_id
                       WHERE o.state_id=1 AND f.user_card_id=?""",
                    card
                ) { it.getObject(1, UUID::class.java) to it.getObject(2, UUID::class.java) } else emptyList()
            } else emptyList()
            action()
            refs?.changed(this)
            for ((offerAuthor, adSeller) in affectedPending) {
                signals += MarketRealtimeSignal("alerts.changed", "PRIVATE", recipients = setOf(offerAuthor))
                signals += MarketRealtimeSignal("alerts.changed", "PRIVATE", recipients = setOf(adSeller))
            }
            events += Invalidation("inventory", userUuid)
            if (destruction) events += Invalidation("lineups", userUuid)
        }
    }

    private fun fail(message: String): Nothing = throw DebugActionException(message)
}

class DebugActionException(message: String) : RuntimeException(message)
