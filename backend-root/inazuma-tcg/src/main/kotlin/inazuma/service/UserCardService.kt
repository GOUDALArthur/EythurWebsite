package com.example.inazuma.service

import com.example.inazuma.dto.UserCardDTO
import com.example.inazuma.dto.hasAllAtLevel
import com.example.inazuma.dto.TechniqueLearningDTO
import com.example.inazuma.entity.UserCard
import com.example.inazuma.repository.TechniqueCardRepository
import com.example.inazuma.repository.TechniqueLearningRepository
import com.example.inazuma.repository.TechniqueLearntInfo
import com.example.inazuma.repository.UserCardRepository
import com.example.inazuma.repository.UserRepository
import com.example.inazuma.database.InazumaDatabaseFactory
import org.jetbrains.exposed.sql.transactions.transaction
import java.util.UUID

sealed interface TechniqueLearningResult {
    data object OperationConflict : TechniqueLearningResult
    data class Success(val learning: TechniqueLearningDTO) : TechniqueLearningResult
    data object Rejected : TechniqueLearningResult
    data object InsufficientTokens : TechniqueLearningResult
}

class UserCardService(
    private val userCardRepository: UserCardRepository,
    private val inventoryTechniqueService: InventoryTechniqueService,
    private val techniqueCardRepository: TechniqueCardRepository,
    private val techniqueLearningRepository: TechniqueLearningRepository,
    private val userRepository: UserRepository,
    private val techniqueLearningPricing: TechniqueLearningPricing,
    private val clock: (() -> java.time.Instant)? = null
) {

    private fun mapTechniquesToDto(
        userCard: UserCard,
        learnedTechniques: List<TechniqueLearntInfo>?
    ): List<UserCardDTO.TechniqueLearntDTO> {

        val learnedMap = learnedTechniques?.associateBy { it.techniqueId } ?: emptyMap()

        val playerTechniques = userCard.playerCard.player.techniques.toList()
        val cardTechniques = userCard.playerCard.techniques.toList()
        val allObtainableTechniques = (playerTechniques + cardTechniques).distinctBy { it.id.value }

        return allObtainableTechniques.map { technique ->
            val techniqueId = technique.id.value
            val learned = learnedMap[techniqueId]

            if (learned != null) {
                UserCardDTO.TechniqueLearntDTO(
                    id = techniqueId,
                    masteryLevel = learned.masteryLevel,
                    masteryProgress = learned.masteryProgress
                )
            } else {
                UserCardDTO.TechniqueLearntDTO(
                    id = techniqueId,
                    masteryLevel = 0,
                    masteryProgress = 0
                )
            }
        }
    }

    fun findUserCardsByPlayerCardId(userUuid: UUID, playerCardId: Long): List<UserCardDTO> = transaction(InazumaDatabaseFactory.db) {
        val userCards = userCardRepository.findUserCardsByPlayerCardId(userUuid, playerCardId)
        val userCardIds = userCards.map { it.id.value }
        val techniquesMap = techniqueLearningRepository.getAllTechniquesLearningForCards(userCardIds)

        userCards.mapIndexed { index, userCard ->
            val learnedForThisCard = techniquesMap[userCard.id.value]
            val techniquesDto = mapTechniquesToDto(userCard, learnedForThisCard)
            UserCardDTO.fromEntity(
                userCard = userCard,
                techniquesLearnt = techniquesDto,
                instanceNumber = index + 1
            )
        }
    }

    fun appearances(owner: UUID) = transaction(InazumaDatabaseFactory.db) {
        userCardRepository.appearances(owner)
    }

    fun setFavorite(userUuid: UUID, cardId: Long, favorite: Boolean): Boolean =
        marketWrite {
            owners(listOf(userUuid))
            userCardRepository.setFavorite(userUuid, cardId, favorite).also {
                if (it) events += Invalidation("inventory", userUuid)
            }
        }

    fun getAllTechniquesLearnt(userUuid: UUID, cardId: Long): List<UserCardDTO.TechniqueLearntDTO> = transaction(InazumaDatabaseFactory.db) {
        val userCard = userCardRepository.findUserCardById(userUuid, cardId) ?: return@transaction emptyList()
        val learned = techniqueLearningRepository.getAllTechniquesLearningForCard(cardId)
        return@transaction mapTechniquesToDto(userCard, learned)
    }

    internal fun refreshStatus(card: UserCard) {
        val techniques = mapTechniquesToDto(card, techniqueLearningRepository.getAllTechniquesLearningForCard(card.id.value))
        card.isUpgraded = techniques.hasAllAtLevel(1)
        card.isMaxed = techniques.hasAllAtLevel(3)
    }

    fun transferTechniques(userUuid: UUID, sourceId: Long, targetId: Long): List<UserCardDTO>? =
        marketWrite(evolution = true) {
            owners(listOf(userUuid))
            if (sourceId == targetId) return@marketWrite null
            val refs = references(listOf(sourceId, targetId))
            val cards = listOf(sourceId, targetId).sorted().associateWith { id ->
                userCardRepository.findUserCardById(userUuid, id, forUpdate = true) ?: return@marketWrite null
            }
            val source = cards.getValue(sourceId)
            val target = cards.getValue(targetId)
            if (source.isLocked || target.isLocked || !source.playerCard.isAvailable || !target.playerCard.isAvailable) return@marketWrite null
            val learnt = techniqueLearningRepository.getAllTechniquesLearningForCards(cards.keys.toList())
            fun snapshot(card: UserCard) = TransferCard(
                id = card.id.value,
                playerCardId = card.playerCard.id.value,
                playerId = card.playerCard.player.player.id.value,
                rank = card.playerCard.rarity.rank,
                techniques = mapTechniquesToDto(card, learnt[card.id.value])
            )

            val transfers = snapshot(source).transferableTo(snapshot(target))
            if (transfers.isEmpty()) return@marketWrite null
            val techniques = (source.playerCard.player.techniques.toList() + source.playerCard.techniques.toList())
                .associateBy { it.id.value }
            for ((from, to) in transfers) {
                val mastery = techniques.getValue(from.id).mastery
                val (remaining, received) = MasterySteps(mastery.stepOne, mastery.stepTwo).transfer(from, to)
                if (remaining.masteryLevel == 0) {
                    check(techniqueLearningRepository.deleteTechniqueLearning(sourceId, from.id) == 1)
                } else {
                    check(techniqueLearningRepository.updateTechniqueLearning(
                        sourceId, from.id, remaining.masteryLevel, remaining.masteryProgress
                    ))
                }
                if (to.masteryLevel == 0) check(techniqueLearningRepository.insertTechniqueLearning(targetId, to.id))
                check(techniqueLearningRepository.updateTechniqueLearning(
                    targetId, to.id, received.masteryLevel, received.masteryProgress
                ))
            }
            refs.changed(this)
            events += Invalidation("inventory", userUuid)
            cards.values.forEach { refreshStatus(it) }
            cards.values.map { it.playerCard.id.value }.distinct().flatMap { findUserCardsByPlayerCardId(userUuid, it) }
        }

    fun learnTechnique(userUuid: UUID, cardId: Long, techniqueCardId: Long, operation: UUID = UUID.randomUUID()): TechniqueLearningResult =
        try {
            marketWrite(graph = true, clock = clock) {
                owners(listOf(userUuid))
                query("""SELECT card_id,player_instance,result FROM technique_spend
                    WHERE user_id=? AND operation_id=?""", userUuid, operation) {
                    if (it.getLong(1) != techniqueCardId || it.getLong(2) != cardId)
                        TechniqueLearningResult.OperationConflict
                    else TechniqueLearningResult.Success(kotlinx.serialization.json.Json.decodeFromString(
                        TechniqueLearningDTO.serializer(), it.getString(3)))
                }.singleOrNull()?.let { return@marketWrite it }
                val refs = references(listOf(cardId), techniqueTargets = listOf(userUuid to setOf(techniqueCardId)))
                val user = userRepository.findByIdForUpdate(userUuid)
                    ?: return@marketWrite TechniqueLearningResult.Rejected
                val userCard = userCardRepository.findUserCardById(userUuid, cardId, forUpdate = true)
                    ?: return@marketWrite TechniqueLearningResult.Rejected
                if (userCard.isLocked) return@marketWrite TechniqueLearningResult.Rejected
                val techniqueCard = techniqueCardRepository.findCardById(techniqueCardId)
                    ?: return@marketWrite TechniqueLearningResult.Rejected

                val techniqueId = techniqueCard.technique.id.value
                val availableTechniques = (userCard.playerCard.player.techniques.toList() +
                    userCard.playerCard.techniques.toList()).map { it.id.value }.toSet()
                if (techniqueId !in availableTechniques) return@marketWrite TechniqueLearningResult.Rejected

                val currentLearning = techniqueLearningRepository.getTechniqueLearning(cardId, techniqueId)
                if ((currentLearning?.masteryLevel ?: 0) >= 3) return@marketWrite TechniqueLearningResult.Rejected
                val mastery = techniqueCard.technique.mastery
                val tokenCost = techniqueLearningPricing.getTokenCost(mastery.id.value)
                if (user.token < tokenCost) return@marketWrite TechniqueLearningResult.InsufficientTokens
                if (!inventoryTechniqueService.useCard(this, userUuid, techniqueCardId)) {
                    return@marketWrite TechniqueLearningResult.Rejected
                }

                val techniqueLearnt = if (currentLearning == null) {
                    check(techniqueLearningRepository.insertTechniqueLearning(cardId, techniqueId))
                    UserCardDTO.TechniqueLearntDTO(techniqueId, 1, 0)
                } else {
                    val threshold = if (currentLearning.masteryLevel == 1) mastery.stepOne else mastery.stepTwo
                    val progress = currentLearning.masteryProgress + 1
                    val shouldLevelUp = progress >= threshold
                    val nextLevel = if (shouldLevelUp) currentLearning.masteryLevel + 1 else currentLearning.masteryLevel
                    val nextProgress = if (shouldLevelUp) 0 else progress

                    check(techniqueLearningRepository.updateTechniqueLearning(cardId, techniqueId, nextLevel, nextProgress))
                    UserCardDTO.TechniqueLearntDTO(techniqueId, nextLevel, nextProgress)
                }
                refs.changed(this)
                events += Invalidation("inventory", userUuid)
                events += Invalidation("balance", userUuid)
                refreshStatus(userCard)
                val newTokenBalance = user.token - tokenCost
                user.token = newTokenBalance
                val receipt = TechniqueLearningDTO(techniqueLearnt, newTokenBalance)
                ids("""INSERT INTO technique_spend(user_id,operation_id,card_id,player_instance,result)
                    VALUES(?,?,?,?,?::jsonb) RETURNING card_id""", userUuid, operation, techniqueCardId, cardId,
                    kotlinx.serialization.json.Json.encodeToString(TechniqueLearningDTO.serializer(), receipt)).single()
                TechniqueLearningResult.Success(receipt)
            }
        } catch (_: MarketConflict) {
            TechniqueLearningResult.Rejected
        }

}
