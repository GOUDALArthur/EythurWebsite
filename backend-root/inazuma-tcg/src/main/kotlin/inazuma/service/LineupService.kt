package com.example.inazuma.service

import com.example.inazuma.database.InazumaDatabaseFactory
import com.example.inazuma.dto.*
import com.example.inazuma.entity.*
import com.example.inazuma.repository.*
import kotlinx.serialization.Serializable
import org.jetbrains.exposed.sql.transactions.transaction
import java.time.OffsetDateTime
import java.util.UUID

@Serializable
data class BuilderCard(val id: Long, val modelId: Long, val eligibility: Eligibility, val isUpgraded: Boolean,
                       val isMaxed: Boolean, val isFavorite: Boolean, val isFoil: Boolean, val isPrismatic: Boolean, val isFullArt: Boolean, val isLocked: Boolean, val instanceNumber: Int)
@Serializable
data class BuilderData(val cells: List<PitchCoordinatesDTO>, val cards: List<BuilderCard>,
                       val targets: Map<Long, List<Long>>,
                       val techniques: Map<Long, List<UserCardDTO.TechniqueLearntDTO>>)
@Serializable
enum class Cosmetic { isFoil, isPrismatic, isFullArt }
@Serializable
data class FusionRequest(val target: Long, val model: Long, val donors: List<Long>,
                         val favorites: List<Long>, val effect: Cosmetic)
@Serializable
data class Draft(val title: String, val slots: List<Placement>)
@Serializable
data class Editor(val team: LineupDTO?, val draft: Draft, val reasons: List<String>)

class LineupService(private val limit: Int, private val clock: (() -> java.time.Instant)? = null) {
    // At READ COMMITTED the count sees the previous creator's commit after waiting for the lock.
    private fun <T> write(owner: UUID, changed: Boolean = false, block: LineupRepository.() -> T) =
        marketWrite {
            owners(listOf(owner))
            if (changed) events += Invalidation("lineups", owner)
            LineupRepository(owner).block()
        }

    fun fuse(owner: UUID, request: FusionRequest) = marketWrite(graph = true, clock = clock) {
        owners(listOf(owner))
        val refs = references(request.donors + request.target)
        protectExpiry(request.donors, destroying = true)
        val affectedPending = if (request.donors.isEmpty() || !refs.hasOffers) emptyList() else query(
            """SELECT DISTINCT o.user_id, a.user_id FROM trade_offer o
               JOIN to_form f ON o.id=f.trade_offer_id
               JOIN ad a ON a.id=o.ad_id
               WHERE o.state_id=1 AND f.user_card_id IN (${request.donors.joinToString()})"""
        ) { it.getObject(1, UUID::class.java) to it.getObject(2, UUID::class.java) }
        val repo = LineupRepository(owner)
        val affected = repo.affectedTeams(request.donors)
        if (!repo.applyFusion(request)) return@marketWrite false
        refs.changed(this)
        for ((offerAuthor, adSeller) in affectedPending) {
            signals += MarketRealtimeSignal("alerts.changed", "PRIVATE", recipients = setOf(offerAuthor))
            signals += MarketRealtimeSignal("alerts.changed", "PRIVATE", recipients = setOf(adSeller))
        }
        events += Invalidation("inventory", owner)
        events += Invalidation("lineups", owner)
        with(repo) {
            if (affected.isNotEmpty()) {
                val rules = LineupRules(grid(), limit)
                for (id in affected) {
                    val lineup = team(id)
                    val slots = placements(lineup)
                    val owned = cards(slots.map { it.cardId }).associate { it.id to it.eligibility }
                    lineup.isValid = rules.reasons(slots, owned).isEmpty()
                }
            }
        }
        true
    }

    fun list(owner: UUID) = transaction(InazumaDatabaseFactory.db) {
        LineupRepository(owner).teams().sortedWith(compareByDescending<Lineup> { it.isFavorite }
            .thenByDescending { (it.modifiedAt ?: it.createdAt).toInstant() }.thenByDescending { it.id.value })
            .map(LineupDTO::fromEntity)
    }

    fun inventory(owner: UUID) = transaction(InazumaDatabaseFactory.db) {
        val repo = LineupRepository(owner)
        val cards = repo.cards()
        val techniques = TechniqueLearningRepository().getAllTechniquesLearningForCards(cards.map { it.id })
        val cells = repo.grid()
        val targets = cards.map { it.eligibility }.distinct().associateWith { role ->
            cells.filter(role::accepts).map { it.id }
        }
        BuilderData(cells, cards, cards.associate { it.id to targets.getValue(it.eligibility) }, techniques.mapValues { (_, rows) ->
            rows.map { UserCardDTO.TechniqueLearntDTO(it.techniqueId, it.masteryLevel, it.masteryProgress) }
        })
    }

    fun open(owner: UUID, id: Long?) = write(owner) {
        if (id == null) return@write Editor(null, Draft(next(false), emptyList()), emptyList())
        val team = team(id)
        val slots = placements(team)
        val reasons = if (team.isValid) emptyList() else {
            val owned = cards(slots.map { it.cardId }).associate { it.id to it.eligibility }
            LineupRules(grid(), limit).reasons(slots, owned).also { if (it.isEmpty()) team.isValid = true }
        }
        Editor(LineupDTO.fromEntity(team), Draft(team.title, slots), reasons)
    }

    private fun create(owner: UUID, name: String, valid: Boolean) = Lineup.new {
        userId = owner
        title = name
        isValid = valid
        isFavorite = false
        createdAt = OffsetDateTime.now()
    }

    fun save(owner: UUID, id: Long?, draft: Draft) = write(owner, changed = true) {
        val title = cleanTitle(draft.title)
        val current = id?.let { team(it) }
        val names = titles()
        require(current?.title == title || title !in names) { "Ce nom est déjà utilisé." }
        val rules = LineupRules(grid(), limit)
        rules.checkStructure(draft.slots)
        val owned = cards(draft.slots.map { it.cardId }).associate { it.id to it.eligibility }
        val slots = draft.slots.filter { it.cardId in owned }
        val reasons = rules.reasons(draft.slots, owned)
        val team = current ?: run {
            next(true, names)
            create(owner, title, reasons.isEmpty())
        }
        val moved = current == null || placements(team).toSet() != slots.toSet()
        if (current != null && (moved || team.title != title)) team.modifiedAt = OffsetDateTime.now()
        team.title = title
        team.isValid = reasons.isEmpty()
        if (moved) replace(team, slots)
        Editor(LineupDTO.fromEntity(team), Draft(title, slots), reasons)
    }

    fun duplicate(owner: UUID, id: Long) = write(owner, changed = true) {
        val original = team(id)
        val slots = placements(original)
        require(cards(slots.map { it.cardId }).size == slots.size) { "La composition a changé. Rechargez la liste." }
        val copy = create(owner, next(true), original.isValid)
        replace(copy, slots)
        LineupDTO.fromEntity(copy)
    }

    fun favorite(owner: UUID, id: Long, value: Boolean) = write(owner, changed = true) {
        val team = team(id)
        team.isFavorite = value
        LineupDTO.fromEntity(team)
    }

    fun delete(owner: UUID, id: Long) = write(owner, changed = true) {
        val team = team(id)
        replace(team, emptyList())
        team.delete()
        true
    }

    fun requireMatchTeam(owner: UUID, id: Long) = write(owner) {
        val team = team(id)
        require(team.isValid) { "Composition invalide." }
        placements(team)
    }
}
