package com.example.inazuma.service

import com.example.inazuma.dto.BoosterDTO
import com.example.inazuma.dto.PlayerCardDTO
import com.example.inazuma.dto.TechniqueCardDTO
import com.example.inazuma.entity.CardRarity
import com.example.inazuma.entity.PlayerCard
import com.example.inazuma.entity.TechniqueCard
import com.example.inazuma.entity.UserData
import com.example.inazuma.repository.BoosterRepository
import com.example.inazuma.repository.InventoryTechniqueRepository
import com.example.inazuma.repository.PlayerCardRepository
import com.example.inazuma.repository.TechniqueCardRepository
import com.example.inazuma.repository.UserCardRepository
import kotlinx.serialization.Serializable
import org.jetbrains.exposed.sql.transactions.transaction
import java.util.UUID
import kotlin.random.Random

@Serializable
data class BoosterOpeningResult(
    val success: Boolean,
    val message: String,
    val evolved: List<Boolean> = emptyList(),
    val earnedGold: Int = 0,
    val newGoldBalance: Int = 0,
    val earnedToken: Int = 0,
    val newTokenBalance: Int = 0,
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
    private val inventoryTechniqueRepository: InventoryTechniqueRepository
) {

    fun getAllBoostersForShop(): List<BoosterDTO> = transaction {
        boosterRepository.getShopBoosters().map { BoosterDTO.fromEntity(it) }
    }

    private fun mapTeamsToDTO(teams: List<Pair<com.example.inazuma.entity.Team, Int?>>?): List<PlayerCardDTO.CardTeamDTO> {
        return teams?.map { (team, order) ->
            PlayerCardDTO.CardTeamDTO(
                team = PlayerCardDTO.TeamInfoDTO(team.id.value, team.name, team.logo, team.isReal),
                teamOrder = order
            )
        } ?: emptyList()
    }

    fun openBooster(userIdStr: String, boosterId: Long): BoosterOpeningResult {
        val userUuid = try {
            UUID.fromString(userIdStr)
        } catch (e: Exception) {
            return BoosterOpeningResult(false,"ID utilisateur invalide")
        }

        return transaction {
            val user = UserData.findById(userUuid)
                ?: return@transaction BoosterOpeningResult(false, "Utilisateur introuvable")

            var booster = boosterRepository.getBoosterById(boosterId)
                ?: return@transaction BoosterOpeningResult(false, "Booster introuvable")

            if (user.gold < booster.price) {
                return@transaction BoosterOpeningResult(false, "Fonds insuffisants")
            }

            // Mécanique d'évolution
            val evolvedList = mutableListOf(false, false, false)
            val stepEvolutionChance = 10.0 / 3.0

            for (step in 0..2) {
                if (booster.level.rank < 3 && Random.nextDouble(100.0) < stepEvolutionChance) {
                    val evolvedBooster = boosterRepository.getEvolvedBooster(
                        booster.family.id.value,
                        booster.level.rank
                    )
                    if (evolvedBooster != null) {
                        booster = evolvedBooster
                        evolvedList[step] = true
                    }
                }
            }

            // --- Gestion des monnaies ---

            // Déduction de la monnaie
            user.gold -= booster.price

            // Génération des golds
            val gainsList = boosterRepository.getAllBoosterGains()
            var earnedGold = 0

            // Tirage de la fourchette
            if (gainsList.isNotEmpty()) {
                val totalWeight = gainsList.sumOf { it.dropRate.toDouble() }
                val randomDrop = Random.nextDouble(totalWeight)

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
                val selectedGold = Random.nextInt(selectedGain.lowRange, selectedGain.highRange + 1)
                // Multiplication par le coefficient du booster
                earnedGold = (selectedGold * booster.goldCoefficient).toInt()
                // Attribution au joueur
                user.gold += earnedGold
            }

            // Génération des tokens
            val earnedToken = Random.nextInt(booster.tokenLowRange, booster.tokenHighRange + 1)
            user.token += earnedToken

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
            val availableTechniques = techniqueCardRepository.getAvailableCards().groupBy { it.rarity.id.value }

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
                val random = Random.nextDouble(totalWeight)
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
            for (guarantee in playerGuarantees) {
                val quantity = guarantee.iteration
                val guaranteedRank = rarityRanks[guarantee.rarityId] ?: 1
                for (i in 1..quantity) {
                    val pulled = pullCard(availablePlayers, minRarityRank = guaranteedRank)
                    if (pulled != null) {
                        pulledPlayers.add(pulled)
                        pulledCards.add(PulledCardDTO(
                            type = "Player",
                            player = PlayerCardDTO.fromEntity(pulled, true, mapTeamsToDTO(cardTeamsMap[pulled.id.value])),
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
                        player = PlayerCardDTO.fromEntity(pulled, true, mapTeamsToDTO(cardTeamsMap[pulled.id.value])),
                        rarityRank = pulled.rarity.rank
                    ))
                }
            }

            // Tirage des techniques
            var remainingTechniquesToPull = booster.techniqueNumber
            val techniqueGuarantees = guarantees.filter { it.type == "Technique" }

            // Tirages garantis
            for (guarantee in techniqueGuarantees) {
                val quantity = guarantee.iteration
                val guaranteedRank = rarityRanks[guarantee.rarityId] ?: 1
                for (i in 1..quantity) {
                    val pulled = pullCard(availableTechniques, minRarityRank = guaranteedRank)
                    if (pulled != null) {
                        pulledTechniques.add(pulled)
                        pulledCards.add(PulledCardDTO(
                            type = "Technique",
                            technique = TechniqueCardDTO.fromEntity(pulled, true),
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
                        technique = TechniqueCardDTO.fromEntity(pulled, true),
                        rarityRank = pulled.rarity.rank
                    ))
                }
            }

            pulledCards.sortBy { it.rarityRank }

            // ----

            // -- Sauvegarde en BD et retour --

            // Sauvegarde des cartes joueurs
            if (pulledPlayers.isNotEmpty()) {
                userCardRepository.saveUserCards(userUuid, pulledPlayers)
            }

            // Sauvegarde des cartes techniques
            if (pulledTechniques.isNotEmpty()) {
                inventoryTechniqueRepository.saveCards(userUuid, pulledTechniques)
            }

            // Retour au front
            BoosterOpeningResult(
                success = true,
                message = "Booster ouvert avec succès !",
                evolved = evolvedList,
                earnedGold = earnedGold,
                newGoldBalance = user.gold,
                earnedToken = earnedToken,
                newTokenBalance = user.token,
                cards = pulledCards
            )

            // ----
        }
    }
}