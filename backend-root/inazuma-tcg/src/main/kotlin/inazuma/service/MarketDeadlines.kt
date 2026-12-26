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

internal class MarketDeadlines(private val rules: MarketRules, private val notices: MarketNotifications,
                               private val clock: (() -> Instant)? = null) {
    private val handlers = ConcurrentHashMap<MarketType, Transition>()
    private val log = LoggerFactory.getLogger(javaClass)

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
    private fun MarketTx.lockRoot(id: Long, actor: UUID? = null, selection: List<Long> = emptyList()) {
        check(graph)
        val users = query("""SELECT user_id FROM ad WHERE id=?
            UNION SELECT user_id FROM trade_offer WHERE ad_id=? AND state_id IN (${OfferState.PENDING.id},${OfferState.VALIDATED.id})
            UNION SELECT user_id FROM bid JOIN ad_auction ON auction_id=ad_id AND amount=current_price WHERE ad_id=?""",
            id,id,id) { it.getObject(1,UUID::class.java) }
        val participants = (users + listOfNotNull(actor)).distinct()
        owners(participants)
        val cards = ids("""SELECT user_card_id FROM to_sell WHERE ad_id=?
            UNION SELECT user_card_id FROM to_form JOIN trade_offer ON trade_offer_id=id WHERE ad_id=?""",id,id) + selection
        references(cards,id)
        if (participants.isNotEmpty()) query("SELECT user_id FROM user_data WHERE user_id IN (${participants.joinToString { "'$it'" }}) ORDER BY user_id FOR UPDATE") {}
        if (cards.isNotEmpty()) ids("SELECT id FROM user_card WHERE id IN (${cards.joinToString()}) ORDER BY id FOR UPDATE")
    }

    // Check inside the command, after replay detection. A due transition commits independently.
    fun current(tx: MarketTx, id: Long, actor: UUID, selection: List<Long> = emptyList()): Deadline = with(tx) {
        lockRoot(id, actor, selection)
        val root = read(id) ?: throw MarketConflict("missing_ad")
        if (root.effectiveAt >= root.due) throw Due(id)
        root
    }

    internal class Due(val id: Long) : RuntimeException()

    fun <T> guarded(command: () -> T): T = try {
        command()
    } catch (late: Due) {
        wake(late.id)
        throw MarketConflict("phase_changed")
    }

    // Separate transaction from the late command. Up to three forward transitions per root.
    fun wake(id: Long) = marketWrite(graph = true, clock = clock) {
        lockRoot(id)
        var current = read(id)
        var changed = false
        while (true) {
            val root = current ?: break
            if (root.due > root.effectiveAt) break
            val handler = handlers[root.type] ?: break
            handler(root)
            current = read(id)
            check(current == null || (current.state.id > root.state.id && current.version > root.version))
            changed = true
        }
        changed
    }

    // A read may span both an opening and a privacy transition. Always release
    // its transaction before waking or re-resolving public names.
    fun <T> fresh(id: Long, read: () -> T): T {
        repeat(4) {
            try {
                return read()
            } catch (e: MarketConflict) {
                when (e.code) {
                    "phase_changed" -> wake(id)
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
                val base = "SELECT $column,id FROM ad WHERE state_id=${phase.id} AND $column<=? AND ($supported)"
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
