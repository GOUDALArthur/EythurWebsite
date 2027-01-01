package com.example.inazuma.service

import com.example.inazuma.database.InazumaDatabaseFactory
import com.example.inazuma.dto.*
import com.example.inazuma.entity.*
import com.example.inazuma.repository.InventoryQuantities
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
    private val progression: UserCardService,
    private val clock: (() -> java.time.Instant)? = null
) {
    fun getState(userUuid: UUID): DebugStateDTO = transaction(InazumaDatabaseFactory.db) {
        val user = UserData.findById(userUuid) ?: fail("Compte Inazuma TCG introuvable")
        val stock = inventory.getAllForUser(userUuid).mapValues { it.value.held }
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

    fun changeManuscripts(userUuid: UUID, cardId: Long, quantity: Int, absolute: Boolean = false) =
        try {
            change(userUuid, techniqueCardId = cardId) {
                if (techniqueCards.findCardById(cardId)?.isAvailable != true) fail("Manuscrit indisponible")
                val stock = TechniqueStock(this, inventory, userUuid, setOf(cardId))
                val current = stock.values[cardId] ?: InventoryQuantities(0, 0)
                val held = adjustedQuantity(current.held, quantity, absolute)
                if (held < current.held - current.tradable) fail("Stock indisponible")
                if (held > current.held) adjustedQuantity(current.obtained, held - current.held)
                stock.adjust(cardId, held)
            }
        } catch (_: MarketConflict) {
            fail("Stock indisponible")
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

    private fun change(
        userUuid: UUID,
        card: Long? = null,
        destruction: Boolean = false,
        techniqueCardId: Long? = null,
        action: MarketTx.() -> Unit
    ) {
        marketWrite(graph = destruction || card == null, evolution = card != null, clock = clock) {
            owners(listOf(userUuid))
            val techTargets = listOfNotNull(techniqueCardId?.let { userUuid to setOf(it) })
            val refs = if (card != null || techTargets.isNotEmpty()) {
                references(listOfNotNull(card), techniqueTargets = techTargets)
            } else null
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
