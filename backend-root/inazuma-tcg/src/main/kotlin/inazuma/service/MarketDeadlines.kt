package com.example.inazuma.service

import kotlinx.coroutines.*
import kotlin.coroutines.coroutineContext
import org.slf4j.LoggerFactory
import java.time.Duration
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

internal data class Window(val begin: Instant, val end: Instant) {
    fun open(at: Instant) = at >= begin && at < end
    fun decision(rules: MarketRules) = end + minOf(rules.decision, Duration.between(begin,end))
    fun extended(at: Instant, rules: MarketRules): Window {
        if (!open(at)) throw MarketConflict("closed")
        return copy(end = maxOf(end, at + rules.extension))
    }
}

internal fun MarketRules.schedule(at: Instant, delayMinutes: Long, durationMinutes: Long): Window {
    val delay = Duration.ofMinutes(delayMinutes)
    val duration = Duration.ofMinutes(durationMinutes)
    require(!delay.isNegative && delay <= startLimit && duration >= minimum && duration <= endLimit - delay)
    return Window(at + delay, at + delay + duration)
}

internal enum class MarketType(val table: String) { AUCTION("ad_auction"), TRADE("ad_trade") }

internal data class Deadline(val id: Long, val type: MarketType, val state: AdState,
                             val window: Window, val decision: Instant?, val version: Long, val effectiveAt: Instant) {
    val due get() = when (state) {
        AdState.SCHEDULED -> window.begin
        AdState.ACTIVE -> window.end
        AdState.AWAITING_DECISION -> checkNotNull(decision)
    }
}

internal typealias Transition = MarketTx.(Deadline) -> Unit

internal data class SettlementBlock(
    val adId: Long,
    val reason: String,
    val recipientUserId: UUID,
    val techniqueCardId: Long,
    val requiredQuantity: Int,
    val detectedAt: Instant,
    val lastAttemptAt: Instant,
    val attemptCount: Int,
    val offerId: Long? = null,
    val adStateId: Long = 0,
    val adVersion: Long = 0,
    val dueAt: Instant = detectedAt
)

internal data class CapacityIncident(
    val id: Long,
    val adId: Long,
    val offerId: Long?,
    val source: String,
    val actorUserId: UUID,
    val recipientUserId: UUID,
    val techniqueCardId: Long,
    val requiredQuantity: Int,
    val adStateId: Long,
    val adVersion: Long,
    val detectedAt: Instant
)

internal enum class WakeOutcome { NO_OP, ADVANCED, BLOCKED }

internal class MarketDeadlines(private val rules: MarketRules, private val notices: MarketNotifications,
                               private val clock: (() -> Instant)? = null) {
    private val handlers = ConcurrentHashMap<MarketType, Transition>()
    private val log = LoggerFactory.getLogger(javaClass)
    @Volatile internal var beforeAutomaticBlockRecord: ((Long) -> Unit)? = null

    fun register(type: MarketType, handler: Transition) {
        check(handlers.putIfAbsent(type, handler) == null)
    }

    private fun MarketTx.read(id: Long, at: Instant = now()) = query("""SELECT id,state_id,begin_at,end_at,decision_at,version,
        EXISTS(SELECT FROM ad_trade WHERE ad_id=ad.id) FROM ad WHERE id=? FOR UPDATE""",id) {
        Deadline(id, if (it.getBoolean(7)) MarketType.TRADE else MarketType.AUCTION,
            AdState.from(it.getLong(2)), Window(it.getTimestamp(3).toInstant(), it.getTimestamp(4).toInstant()),
            it.getTimestamp(5)?.toInstant(), it.getLong(6), at)
    }.singleOrNull()

    // Discover participants while graph membership is stable. Lock before reading effective time.
    private fun MarketTx.lockRoot(
        id: Long,
        actor: UUID? = null,
        selection: List<Long> = emptyList(),
        techSelection: List<TechniqueQty> = emptyList()
    ) {
        check(graph)
        val seller = query("SELECT user_id FROM ad WHERE id=?", id) { it.getObject(1, UUID::class.java) }.singleOrNull()
        val offerUsers = query(
            "SELECT user_id FROM trade_offer WHERE ad_id=? AND state_id IN (${OfferState.PENDING.id},${OfferState.VALIDATED.id})",
            id
        ) { it.getObject(1, UUID::class.java) }
        val leaderUsers = query(
            "SELECT user_id FROM bid JOIN ad_auction ON auction_id=ad_id AND amount=current_price WHERE ad_id=?",
            id
        ) { it.getObject(1, UUID::class.java) }
        val participants = (listOfNotNull(seller, actor) + offerUsers + leaderUsers).distinct()
        owners(participants)

        val cards = ids("""SELECT user_card_id FROM to_sell WHERE ad_id=?
            UNION SELECT user_card_id FROM to_form JOIN trade_offer ON trade_offer_id=id WHERE ad_id=?""", id, id) + selection

        val sellTechs = ids("SELECT technique_card_id FROM to_sell_technique WHERE ad_id=?", id)
        val offerTechs = query(
            """SELECT o.user_id, f.technique_card_id FROM trade_offer o
               JOIN to_form_technique f ON f.trade_offer_id=o.id
               WHERE o.ad_id=? AND o.state_id IN (${OfferState.PENDING.id},${OfferState.VALIDATED.id})""",
            id
        ) { it.getObject(1, UUID::class.java) to it.getLong(2) }

        val techPruneTargets = buildList {
            if (actor != null && techSelection.isNotEmpty()) add(actor to techSelection.mapTo(mutableSetOf()) { it.cardId })
            offerTechs.groupBy({ it.first }, { it.second }).forEach { (u, ms) -> add(u to ms.toSet()) }
        }
        references(cards, id, techPruneTargets)

        if (participants.isNotEmpty()) {
            query("SELECT user_id FROM user_data WHERE user_id IN (${participants.sortedBy(UUID::toString).joinToString { "'$it'" }}) ORDER BY user_id FOR UPDATE") {}
        }
        if (cards.isNotEmpty()) {
            ids("SELECT id FROM user_card WHERE id IN (${cards.distinct().sorted().joinToString()}) ORDER BY id FOR UPDATE")
        }

        val stockPairs = buildList {
            if (seller != null) {
                sellTechs.forEach { add(seller to it) }
                offerTechs.forEach { add(seller to it.second) }
                techSelection.forEach { add(seller to it.cardId) }
            }
            offerTechs.forEach { add(it) }
            if (actor != null) techSelection.forEach { add(actor to it.cardId) }
            for (buyer in (offerUsers + leaderUsers + listOfNotNull(actor)).distinct()) {
                if (buyer != seller) sellTechs.forEach { add(buyer to it) }
            }
        }
        lockTechniqueStocks(stockPairs)
    }

    // Check inside the command, after replay detection. A due transition commits independently.
    fun current(
        tx: MarketTx,
        id: Long,
        actor: UUID,
        selection: List<Long> = emptyList(),
        techSelection: List<TechniqueQty> = emptyList()
    ): Deadline = with(tx) {
        lockRoot(id, actor, selection, techSelection)
        val root = read(id) ?: throw MarketConflict("missing_ad")
        if (root.effectiveAt >= root.due) throw Due(id)
        root
    }

    internal class Due(val id: Long) : RuntimeException()

    fun <T> guarded(command: () -> T): T = try {
        command()
    } catch (late: Due) {
        val outcome = wakeOutcome(late.id)
        throw MarketConflict(if (outcome == WakeOutcome.BLOCKED) "settlement_blocked" else "phase_changed")
    }

    fun recordManualCapacityIncident(source: String, actor: UUID, ex: CapacityOverflowException) {
        marketWrite(clock = clock) {
            val at = now()
            val head = query("SELECT state_id, version FROM ad WHERE id=?", ex.adId) {
                it.getLong(1) to it.getLong(2)
            }.singleOrNull()
            val stateId = head?.first ?: 0L
            val version = head?.second ?: 0L
            ids(
                """INSERT INTO market_capacity_incident
                   (ad_id, offer_id, source, actor_user_id, recipient_user_id, technique_card_id,
                    required_quantity, ad_state_id, ad_version, detected_at)
                   VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING id""",
                ex.adId, ex.offerId, source, actor, ex.recipient, ex.techniqueCardId,
                ex.requiredQuantity, stateId, version, at
            ).single()
        }
        log.warn(
            "Manual market command rejected for capacity source={} ad={} offer={} actor={} recipient={} techniqueCardId={} qty={}",
            source, ex.adId, ex.offerId, actor, ex.recipient, ex.techniqueCardId, ex.requiredQuantity
        )
    }

    fun capacityIncidents(adId: Long? = null): List<CapacityIncident> = marketWrite(clock = clock) {
        val sql = if (adId == null) {
            """SELECT id, ad_id, offer_id, source, actor_user_id, recipient_user_id, technique_card_id,
                      required_quantity, ad_state_id, ad_version, detected_at
               FROM market_capacity_incident ORDER BY id"""
        } else {
            """SELECT id, ad_id, offer_id, source, actor_user_id, recipient_user_id, technique_card_id,
                      required_quantity, ad_state_id, ad_version, detected_at
               FROM market_capacity_incident WHERE ad_id=? ORDER BY id"""
        }
        val args = if (adId == null) emptyArray<Any?>() else arrayOf<Any?>(adId)
        query(sql, *args) {
            CapacityIncident(
                it.getLong(1), it.getLong(2), (it.getObject(3) as Number?)?.toLong(),
                it.getString(4), it.getObject(5, UUID::class.java), it.getObject(6, UUID::class.java),
                it.getLong(7), it.getInt(8), it.getLong(9), it.getLong(10),
                it.getTimestamp(11).toInstant()
            )
        }
    }

    private fun MarketTx.hasMatchingBlock(id: Long, root: Deadline): Boolean =
        ids(
            """SELECT ad_id FROM market_settlement_block
               WHERE ad_id=? AND ad_state_id=? AND ad_version=? AND due_at=?""",
            id, root.state.id, root.version, root.due
        ).isNotEmpty()

    private fun MarketTx.findCurrentAutomaticOverflow(root: Deadline): CapacityOverflowException? {
        if (root.effectiveAt < root.due) return null
        val id = root.id
        fun checkIncoming(incoming: List<Triple<UUID, Long, Int>>, offerId: Long?): CapacityOverflowException? {
            val aggregated = linkedMapOf<Pair<UUID, Long>, Long>()
            for ((recipient, model, qty) in incoming) {
                val k = recipient to model
                aggregated[k] = Math.addExact(aggregated.getOrDefault(k, 0L), qty.toLong())
            }
            for ((k, qty) in aggregated) {
                val (recipient, model) = k
                val row = query(
                    "SELECT quantity_obtained, quantity_held FROM inventory_technique WHERE user_id=? AND card_id=?",
                    recipient, model
                ) { it.getInt(1) to it.getInt(2) }.singleOrNull()
                val obtained = row?.first?.toLong() ?: 0L
                val held = row?.second?.toLong() ?: 0L
                if (obtained + qty > Int.MAX_VALUE.toLong() || held + qty > Int.MAX_VALUE.toLong()) {
                    return CapacityOverflowException(id, recipient, model, qty.toInt(), offerId)
                }
            }
            return null
        }

        return when (root.type) {
            MarketType.AUCTION -> {
                if (root.state != AdState.ACTIVE) return null
                val leader = query(
                    """SELECT b.user_id FROM ad_auction x
                       JOIN bid b ON b.auction_id=x.ad_id AND b.amount=x.current_price
                       WHERE x.ad_id=? AND x.current_price IS NOT NULL AND x.current_price>=x.reserve_price""",
                    id
                ) { it.getObject(1, UUID::class.java) }.singleOrNull() ?: return null
                val saleTechs = query(
                    "SELECT technique_card_id, quantity FROM to_sell_technique WHERE ad_id=? ORDER BY technique_card_id",
                    id
                ) { Triple(leader, it.getLong(1), it.getInt(2)) }
                checkIncoming(saleTechs, null)
            }
            MarketType.TRADE -> {
                if (root.state != AdState.ACTIVE && root.state != AdState.AWAITING_DECISION) return null
                val validatedOffers = query(
                    "SELECT id, user_id FROM trade_offer WHERE ad_id=? AND state_id=2 ORDER BY id",
                    id
                ) { it.getLong(1) to it.getObject(2, UUID::class.java) }
                if (validatedOffers.size != 1) return null
                val (offerId, buyer) = validatedOffers.single()
                val seller = query("SELECT user_id FROM ad WHERE id=?", id) {
                    it.getObject(1, UUID::class.java)
                }.singleOrNull() ?: return null
                val incoming = query(
                    "SELECT technique_card_id, quantity FROM to_sell_technique WHERE ad_id=? ORDER BY technique_card_id",
                    id
                ) { Triple(buyer, it.getLong(1), it.getInt(2)) } + query(
                    "SELECT technique_card_id, quantity FROM to_form_technique WHERE trade_offer_id=? ORDER BY technique_card_id",
                    offerId
                ) { Triple(seller, it.getLong(1), it.getInt(2)) }
                checkIncoming(incoming, offerId)
            }
        }
    }

    // Re-check under lock after rollback before recording so concurrent state/target/capacity changes never leave a stale block.
    private fun recordAutomaticSettlementBlock(ex: CapacityOverflowException): Boolean {
        beforeAutomaticBlockRecord?.invoke(ex.adId)
        val recorded = marketWrite(graph = true, clock = clock) {
            lockRoot(ex.adId)
            val root = read(ex.adId)
            val verified = root?.let { findCurrentAutomaticOverflow(it) }
            if (root == null || verified == null) {
                ids("DELETE FROM market_settlement_block WHERE ad_id=? RETURNING ad_id", ex.adId)
                return@marketWrite false
            }
            val at = now()
            ids(
                """INSERT INTO market_settlement_block
                   (ad_id, reason, recipient_user_id, technique_card_id, required_quantity,
                    offer_id, ad_state_id, ad_version, due_at, detected_at, last_attempt_at, attempt_count)
                   VALUES (?, 'recipient_capacity_exceeded', ?, ?, ?, ?, ?, ?, ?, ?, ?, 1)
                   ON CONFLICT (ad_id) DO UPDATE SET
                     reason = EXCLUDED.reason,
                     recipient_user_id = EXCLUDED.recipient_user_id,
                     technique_card_id = EXCLUDED.technique_card_id,
                     required_quantity = EXCLUDED.required_quantity,
                     offer_id = EXCLUDED.offer_id,
                     ad_state_id = EXCLUDED.ad_state_id,
                     ad_version = EXCLUDED.ad_version,
                     due_at = EXCLUDED.due_at,
                     last_attempt_at = EXCLUDED.last_attempt_at,
                     attempt_count = CASE
                       WHEN market_settlement_block.ad_state_id = EXCLUDED.ad_state_id
                        AND market_settlement_block.ad_version = EXCLUDED.ad_version
                        AND market_settlement_block.due_at = EXCLUDED.due_at
                       THEN market_settlement_block.attempt_count + 1
                       ELSE 1
                     END
                   RETURNING ad_id""",
                ex.adId, verified.recipient, verified.techniqueCardId, verified.requiredQuantity,
                verified.offerId, root.state.id, root.version, root.due, at, at
            ).single()
            true
        }
        if (recorded) {
            log.error(
                "Automatic market settlement blocked ad={} offer={} reason=recipient_capacity_exceeded recipient={} techniqueCardId={} qty={}",
                ex.adId, ex.offerId, ex.recipient, ex.techniqueCardId, ex.requiredQuantity
            )
        }
        return recorded
    }

    fun blockedAds(): List<SettlementBlock> = marketWrite(clock = clock) {
        query(
            """SELECT ad_id, reason, recipient_user_id, technique_card_id, required_quantity,
                      detected_at, last_attempt_at, attempt_count, offer_id, ad_state_id, ad_version, due_at
               FROM market_settlement_block ORDER BY detected_at, ad_id"""
        ) {
            SettlementBlock(
                it.getLong(1), it.getString(2), it.getObject(3, UUID::class.java),
                it.getLong(4), it.getInt(5),
                it.getTimestamp(6).toInstant(), it.getTimestamp(7).toInstant(), it.getInt(8),
                (it.getObject(9) as Number?)?.toLong(), it.getLong(10), it.getLong(11),
                it.getTimestamp(12).toInstant()
            )
        }
    }

    // Separate transaction from the late command. Up to three forward transitions per root.
    fun wakeOutcome(id: Long, forceRetry: Boolean = false): WakeOutcome = try {
        marketWrite(graph = true, clock = clock) {
            lockRoot(id)
            var current = read(id)
            if (current == null || current.due > current.effectiveAt) {
                if (current == null || !hasMatchingBlock(id, current)) {
                    ids("DELETE FROM market_settlement_block WHERE ad_id=? RETURNING ad_id", id)
                }
                return@marketWrite WakeOutcome.NO_OP
            }
            if (!forceRetry && hasMatchingBlock(id, current)) {
                return@marketWrite WakeOutcome.BLOCKED
            }
            if (forceRetry) {
                ids("DELETE FROM market_settlement_block WHERE ad_id=? RETURNING ad_id", id)
            }
            var changed = false
            while (true) {
                val root = current ?: break
                if (root.due > root.effectiveAt) break
                val handler = handlers[root.type] ?: break
                handler(root)
                current = read(id)
                check(current == null || (current.state.id > root.state.id && current.version > root.version))
                if (current != null) {
                    ids("DELETE FROM market_settlement_block WHERE ad_id=? RETURNING ad_id", id)
                }
                changed = true
            }
            if (changed) WakeOutcome.ADVANCED else WakeOutcome.NO_OP
        }
    } catch (overflow: CapacityOverflowException) {
        if (recordAutomaticSettlementBlock(overflow)) WakeOutcome.BLOCKED else WakeOutcome.NO_OP
    }

    fun wake(id: Long): Boolean = wakeOutcome(id, forceRetry = false) == WakeOutcome.ADVANCED

    // Idempotent recovery entry point once an operator/fixture has corrected recipient capacity.
    fun recoverBlocked(id: Long): Boolean = wakeOutcome(id, forceRetry = true) == WakeOutcome.ADVANCED

    // A read may span both an opening and a privacy transition. Always release
    // its transaction before waking or re-resolving public names.
    fun <T> fresh(id: Long, read: () -> T): T {
        repeat(4) {
            try {
                return read()
            } catch (e: MarketConflict) {
                when (e.code) {
                    "phase_changed" -> if (wakeOutcome(id) == WakeOutcome.BLOCKED) throw MarketConflict("settlement_blocked")
                    "version_changed" -> Unit
                    else -> throw e
                }
            }
        }
        throw MarketConflict("version_changed")
    }

    private data class Cursor(val horizon: Instant, val due: Instant, val id: Long)
    private val cursors = ConcurrentHashMap<AdState, Cursor>()

    private fun candidates(): List<Long> {
        val types = handlers.keys.toList()
        if (types.isEmpty()) return emptyList()
        val supported = types.joinToString(" OR ") { "EXISTS(SELECT FROM ${it.table} WHERE ad_id=ad.id)" }
        return marketWrite(clock = clock) {
            val at = now()
            val phases = mapOf(AdState.SCHEDULED to "begin_at", AdState.ACTIVE to "end_at",
                AdState.AWAITING_DECISION to "decision_at")
            phases.flatMap { (phase, column) ->
                val cursor = cursors[phase]
                val base = """SELECT $column,id FROM ad WHERE state_id=${phase.id} AND $column<=? AND ($supported)
                    AND NOT EXISTS(SELECT 1 FROM market_settlement_block blk
                        WHERE blk.ad_id=ad.id AND blk.ad_state_id=ad.state_id
                          AND blk.ad_version=ad.version AND blk.due_at=$column)"""
                val order = " ORDER BY $column,id LIMIT ?"
                fun page(after: Cursor?) = if (after == null)
                    query(base + order, at, rules.batch) { it.getTimestamp(1).toInstant() to it.getLong(2) }
                else query("$base AND ($column,id)>(?,?)$order", after.horizon, after.due, after.id, rules.batch) {
                    it.getTimestamp(1).toInstant() to it.getLong(2)
                }
                val tail = page(cursor)
                val restart = cursor != null && tail.isEmpty()
                val rows = if (restart) page(null) else tail
                val horizon = if (restart || cursor == null) at else cursor.horizon
                if (rows.size < rules.batch) cursors.remove(phase) else cursors[phase] = Cursor(horizon, rows.last().first, rows.last().second)
                rows.map { it.second }
            }
        }
    }

    suspend fun sweep() {
        try {
            notices.purge()
        } catch (e: Exception) {
            coroutineContext.ensureActive()
            log.error("Market purge failed ({})", e.javaClass.simpleName)
        }
        for (id in candidates()) {
            coroutineContext.ensureActive()
            try {
                wake(id)
            } catch (e: Exception) {
                log.error("Market transition failed ad={} ({})", id, e.javaClass.simpleName)
            }
        }
    }

    fun start(scope: CoroutineScope) = scope.launch(Dispatchers.IO) {
        while (isActive) {
            try {
                sweep()
            } catch (e: Exception) {
                log.error("Market sweep failed ({})", e.javaClass.simpleName)
            }
            delay(rules.interval)
        }
    }
}
