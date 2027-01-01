package com.example.inazuma.service

import com.example.inazuma.dto.BoosterDTO
import com.example.inazuma.dto.PlayerCardDTO
import com.example.inazuma.dto.TechniqueCardDTO
import com.example.inazuma.entity.CardRarity
import com.example.inazuma.entity.PlayerCard
import com.example.inazuma.entity.Team
import com.example.inazuma.entity.TechniqueCard
import com.example.inazuma.repository.UserRepository
import com.example.inazuma.repository.BoosterRepository
import com.example.inazuma.repository.PlayerCardRepository
import com.example.inazuma.repository.TechniqueCardRepository
import com.example.inazuma.repository.UserCardRepository
import kotlinx.serialization.Serializable
import kotlinx.serialization.EncodeDefault
import com.example.inazuma.database.InazumaDatabaseFactory
import org.jetbrains.exposed.sql.transactions.transaction
import java.util.UUID
import kotlin.random.Random

@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
@Serializable
data class BoosterOpeningResult(
    val success: Boolean,
    val message: String,
    val evolved: List<Boolean> = emptyList(),
    @EncodeDefault val earnedGold: Long = 0,
    @EncodeDefault val newGoldBalance: Long = 0,
    @EncodeDefault val earnedToken: Long = 0,
    @EncodeDefault val newTokenBalance: Long = 0,
    @EncodeDefault val availableGold: Long = 0,
    val cards: List<PulledCardDTO> = emptyList()
)

@Serializable
data class PulledCardDTO(
    val type: String, // "Player" ou "Technique"
    val player: PlayerCardDTO? = null,
    val technique: TechniqueCardDTO? = null,
    val rarityRank: Int
)

class BoosterService(
    private val boosterRepository: BoosterRepository,
    private val playerCardRepository: PlayerCardRepository,
    private val techniqueCardRepository: TechniqueCardRepository,
    private val userCardRepository: UserCardRepository,
    private val inventoryTechniqueService: InventoryTechniqueService,
    private val users: UserRepository,
    private val random: Random = Random.Default
) {

    fun getAllBoostersForShop(): List<BoosterDTO> = transaction(InazumaDatabaseFactory.db) {
        boosterRepository.getShopBoosters().map { BoosterDTO.fromEntity(it) }
    }

    private fun mapTeamsToDto(teams: List<Pair<Team, Int?>>?): List<PlayerCardDTO.CardTeamDTO> {
        return teams?.map { (team, order) ->
            PlayerCardDTO.CardTeamDTO(
                teamId = team.id.value,
                teamOrder = order
            )
        } ?: emptyList()
    }

    fun openBooster(userUuid: UUID, boosterId: Long, operation: UUID = UUID.randomUUID()): BoosterOpeningResult {
        return marketWrite {
            owners(listOf(userUuid))
            query("SELECT booster_id,result FROM booster_receipt WHERE user_id=? AND operation_id=?", userUuid, operation) {
                if (it.getLong(1) != boosterId) BoosterOpeningResult(false, "Opération incompatible")
                else kotlinx.serialization.json.Json.decodeFromString(BoosterOpeningResult.serializer(), it.getString(2))
            }.singleOrNull()?.let { return@marketWrite it }
            val user = users.findByIdForUpdate(userUuid)
                ?: return@marketWrite BoosterOpeningResult(false, "Utilisateur introuvable")

            var booster = boosterRepository.findBoosterById(boosterId)
                ?: return@marketWrite BoosterOpeningResult(false, "Booster introuvable")

            // Mécanique d'évolution
            val evolvedList = mutableListOf(false, false, false)
            val stepEvolutionChance = 10.0 / 3.0

            for (step in 0..2) {
                if (booster.level.rank < 3 && random.nextDouble(100.0) < stepEvolutionChance) {
                    val evolvedBooster = boosterRepository.findEvolvedBooster(
                        booster.family.id.value,
                        booster.level.rank
                    )
                    if (evolvedBooster != null) {
                        booster = evolvedBooster
                        evolvedList[step] = true
                    }
                }
            }

            if (booster.price < 0 || booster.price > user.availableGold)
                return@marketWrite BoosterOpeningResult(false, "Fonds insuffisants")

            // Génération des golds
            val gainsList = boosterRepository.getAllBoosterGains()
            var earnedGold = 0L

            // Tirage de la fourchette
            if (gainsList.isNotEmpty()) {
                val totalWeight = gainsList.sumOf { it.dropRate.toDouble() }
                val randomDrop = random.nextDouble(totalWeight)

                var cumulativeWeight = 0.0
                var selectedGain = gainsList.last()

                for (gain in gainsList) {
                    cumulativeWeight += gain.dropRate
                    if (randomDrop <= cumulativeWeight) {
                        selectedGain = gain
                        break
                    }
                }
                // Tirage du nombre de golds dans la fourchette
                val selectedGold = random.nextLong(selectedGain.lowRange.toLong(), selectedGain.highRange + 1L)
                // Multiplication par le coefficient du booster
                earnedGold = booster.goldCoefficient.toBigDecimal().multiply(selectedGold.toBigDecimal())
                    .toBigInteger().longValueExact()
            }

            // Génération des tokens
            val earnedToken = random.nextLong(booster.tokenLowRange.toLong(), booster.tokenHighRange + 1L)
            // ----

            // --- Gestion des cartes ---

            // Règles de tirage
            val probabilities = boosterRepository.getLevelProbabilities(booster.level.id.value)
            val guarantees = boosterRepository.getGuaranteedDrops(booster.id.value)

            // Filtres
            val rarityRanks = CardRarity.all().associate { it.id.value to it.rank }
            val teamIds = boosterRepository.getBoosterTeamIds(booster.id.value)

            // Pools de cartes
            val allAvailablePlayers = playerCardRepository.getAvailableCards()
            val cardTeamsMap = playerCardRepository.getAllCardTeams()
            val validPlayers = if (teamIds.isNotEmpty()) {
                allAvailablePlayers.filter { card ->
                    val teamsForCard = cardTeamsMap[card.id.value] ?: emptyList()
                    teamsForCard.any { teamIds.contains(it.first.id.value) }
                }
            } else {
                allAvailablePlayers
            }

            val availablePlayers = validPlayers.groupBy { it.rarity.id.value }
            val availableTechniques = techniqueCardRepository.getAllCards(true).groupBy { it.rarity.id.value }

            // Variables de stockage du tirage
            val pulledCards = mutableListOf<PulledCardDTO>()
            val pulledPlayers = mutableListOf<PlayerCard>()
            val pulledTechniques = mutableListOf<TechniqueCard>()

            // Fonction interne de tirage
            fun <T> pullCard(pool: Map<Long, List<T>>, minRarityRank: Int = 1): T? {
                val adjustedProbabilities = mutableMapOf<Long, Float>()
                var absorbedWeight = 0f

                val sortedRarities = probabilities.keys.sortedBy { rarityRanks[it] ?: 0 }

                for (rarityId in sortedRarities) {
                    val rank = rarityRanks[rarityId] ?: 0
                    val weight = probabilities[rarityId] ?: 0f
                    val hasCards = !pool[rarityId].isNullOrEmpty()

                    if (rank < minRarityRank || !hasCards) {
                        // Si la rareté est inférieure au palier garanti son poids est absorbé pour être redistribué plus haut.
                        absorbedWeight += weight
                    } else {
                        // Attribution des poids absorbés à la rareté assurée
                        adjustedProbabilities[rarityId] = weight + absorbedWeight
                        absorbedWeight = 0f
                    }
                }

                if (adjustedProbabilities.isEmpty()) return null

                // Tirage
                val totalWeight = adjustedProbabilities.values.sum().toDouble()
                val random = random.nextDouble(totalWeight)
                var current = 0.0
                var selectedRarity = adjustedProbabilities.keys.first()

                for ((rarityId, weight) in adjustedProbabilities) {
                    current += weight.toDouble()
                    if (random < current) {
                        selectedRarity = rarityId
                        break
                    }
                }
                return pool[selectedRarity]?.random()
            }

            // Tirage des joueurs
            var remainingPlayersToPull = booster.playerNumber
            val playerGuarantees = guarantees.filter { it.type == "Player" }

            // Tirages garantis
            for ((_, quantity, rarityId) in playerGuarantees) {
                val guaranteedRank = rarityRanks[rarityId] ?: 1
                for (i in 1..quantity) {
                    val pulled = pullCard(availablePlayers, minRarityRank = guaranteedRank)
                    if (pulled != null) {
                        pulledPlayers.add(pulled)
                        pulledCards.add(PulledCardDTO(
                            type = "Player",
                            player = PlayerCardDTO.fromEntity(pulled, mapTeamsToDto(cardTeamsMap[pulled.id.value])),
                            rarityRank = pulled.rarity.rank
                        ))
                        remainingPlayersToPull--
                    }
                }
            }

            // Tirages aléatoires
            for (i in 1..remainingPlayersToPull) {
                val pulled = pullCard(availablePlayers)
                if (pulled != null) {
                    pulledPlayers.add(pulled)
                    pulledCards.add(PulledCardDTO(
                        type = "Player",
                        player = PlayerCardDTO.fromEntity(pulled, mapTeamsToDto(cardTeamsMap[pulled.id.value])),
                        rarityRank = pulled.rarity.rank
                    ))
                }
            }

            // Tirage des techniques
            var remainingTechniquesToPull = booster.techniqueNumber
            val techniqueGuarantees = guarantees.filter { it.type == "Technique" }

            // Tirages garantis
            for ((_, quantity, rarityId) in techniqueGuarantees) {
                val guaranteedRank = rarityRanks[rarityId] ?: 1
                for (i in 1..quantity) {
                    val pulled = pullCard(availableTechniques, minRarityRank = guaranteedRank)
                    if (pulled != null) {
                        pulledTechniques.add(pulled)
                        pulledCards.add(PulledCardDTO(
                            type = "Technique",
                            technique = TechniqueCardDTO.fromEntity(pulled, 1),
                            rarityRank = pulled.rarity.rank
                        ))
                        remainingTechniquesToPull--
                    }
                }
            }

            // Tirages aléatoires
            for (i in 1..remainingTechniquesToPull) {
                val pulled = pullCard(availableTechniques)
                if (pulled != null) {
                    pulledTechniques.add(pulled)
                    pulledCards.add(PulledCardDTO(
                        type = "Technique",
                        technique = TechniqueCardDTO.fromEntity(pulled, 1),
                        rarityRank = pulled.rarity.rank
                    ))
                }
            }

            pulledCards.sortBy { it.rarityRank }

            if (pulledPlayers.size != booster.playerNumber ||
                pulledTechniques.size != booster.techniqueNumber
            ) {
                return@marketWrite BoosterOpeningResult(false, "Cartes insuffisantes pour ouvrir ce booster")
            }

            spend(user, booster.price)
            adjust(user, earnedGold, absolute = false, gold = true)
            adjust(user, earnedToken, absolute = false, gold = false)
            events += Invalidation("inventory", userUuid)

            // Sauvegarde en BD

            // Sauvegarde des cartes joueurs
            if (pulledPlayers.isNotEmpty()) {
                userCardRepository.insertUserCards(userUuid, pulledPlayers)
            }

            // Sauvegarde des cartes techniques
            if (pulledTechniques.isNotEmpty()) {
                inventoryTechniqueService.saveCards(this, userUuid, pulledTechniques)
            }

            // Retour au front
            BoosterOpeningResult(
                success = true,
                message = "Booster ouvert avec succès !",
                evolved = evolvedList,
                earnedGold = earnedGold,
                newGoldBalance = user.gold,
                availableGold = user.availableGold,
                earnedToken = earnedToken,
                newTokenBalance = user.token,
                cards = pulledCards
            ).also { result ->
                ids("""INSERT INTO booster_receipt(user_id,operation_id,booster_id,result)
                    VALUES(?,?,?,?::jsonb) RETURNING booster_id""", userUuid, operation, boosterId,
                    kotlinx.serialization.json.Json.encodeToString(BoosterOpeningResult.serializer(), result)).single()
            }

            // ----
        }
    }
}
