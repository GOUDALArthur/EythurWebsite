package com.example.inazuma.service

import com.example.inazuma.database.InazumaDatabaseFactory
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import org.postgresql.util.PSQLException
import org.slf4j.LoggerFactory
import java.sql.Connection
import java.sql.ResultSet
import java.sql.SQLException
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

class MarketConflict(val code: String) : RuntimeException(code)

internal data class Invalidation(val topic: String, val recipient: UUID? = null, val ad: Long? = null)

internal object MarketEvents {
    val listeners = CopyOnWriteArrayList<(Invalidation) -> Unit>()

    fun publish(events: Set<Invalidation>) {
        for (event in events) for (listener in listeners) {
            try {
                listener(event)
            } catch (_: Exception) {
                LoggerFactory.getLogger(javaClass).warn("Market invalidation failed after commit")
            }
        }
    }
}

internal class MarketTx(
    private val connection: Connection,
    val graph: Boolean,
    val evolution: Boolean,
    private val clock: (() -> Instant)?
) {
    companion object {
        internal val queryObserver = ThreadLocal<(String, Array<out Any?>) -> Unit>()
    }

    val events = linkedSetOf<Invalidation>()

    val closing = mutableSetOf<Long>()
    val settled = mutableMapOf<Long, UUID?>()
    private val lockedOwners = mutableSetOf<UUID>()

    fun verifyClosure() {
        check(closing.containsAll(settled.keys))
        for (ad in closing) {
            check(ids("SELECT id FROM ad WHERE id=?", ad).isEmpty())
            events += Invalidation("removed", ad = ad)
        }
    }

    fun revise(ad: Long, expected: Long? = null): Long {
        val version = ids("UPDATE ad SET version=version+1 WHERE id=? AND version=coalesce(?,version) RETURNING version",
            ad, expected).singleOrNull() ?: throw MarketConflict("selection_changed")
        events += Invalidation("ad", ad = ad)
        return version
    }

    fun <T> query(sql: String, vararg args: Any?, read: (ResultSet) -> T): List<T> =
        connection.prepareStatement(sql).use { statement ->
            args.forEachIndexed { index, value ->
                statement.setObject(index + 1, if (value is Instant) java.sql.Timestamp.from(value) else value)
            }
            queryObserver.get()?.invoke(sql, args)
            statement.executeQuery().use { rows -> buildList { while (rows.next()) add(read(rows)) } }
        }

    fun ids(sql: String, vararg args: Any?) = query(sql, *args) { it.getLong(1) }

    fun now(): Instant = clock?.invoke() ?: query("SELECT clock_timestamp()") { it.getTimestamp(1).toInstant() }.single()

    fun owners(users: Collection<UUID>) {
        if (lockedOwners.containsAll(users)) return
        check(lockedOwners.isEmpty()) { "Discover all owners before locking" }
        for (owner in users.distinct().sortedBy(UUID::toString)) {
            lockedOwners += owner
            query("SELECT pg_advisory_xact_lock(hashtextextended(?,0))", owner.toString()) {}
        }
    }
}

private fun SQLException.conflict(): String? {
    val detail = generateSequence<Throwable>(this) { it.cause }.filterIsInstance<PSQLException>()
        .firstOrNull()?.serverErrorMessage ?: return null
    return when (sqlState) {
        "23505" -> when (detail.constraint) {
            "user_card_owner_pkey" -> "previous_owner"
            "to_sell_user_card_id_key", "to_sell_pkey", "to_form_pkey" -> "card_engaged"
            "trade_offer_open" -> "offer_open"
            "bid_auction_id_amount_key" -> "price_changed"
            "market_command_pkey" -> "command_conflict"
            else -> null
        }
        "23503" -> if (detail.constraint in setOf("to_sell_user_card_id_fkey", "to_form_user_card_id_fkey",
            "to_form_trade_offer_id_fkey", "to_sell_ad_id_fkey", "trade_offer_ad_id_fkey",
            "bid_auction_id_fkey", "favorite_ad_ad_id_fkey")) "selection_changed" else null
        "23514" -> when (detail.constraint) {
            "user_data_available" -> "insufficient_gold"
            "ad_check", "ad_check1", "ad_check2", "ad_auction_check", "ad_auction_check1" -> "invalid_ad"
            else -> if (detail.message in setOf("Locked or published card", "Committed card")) "card_engaged" else null
        }
        else -> null
    }
}

// Only the outermost boundary owns retries and publication. Pass this receiver to collaborators.
internal fun <T> marketWrite(
    graph: Boolean = false,
    evolution: Boolean = false,
    clock: (() -> Instant)? = null,
    isolation: Int = Connection.TRANSACTION_READ_COMMITTED,
    action: MarketTx.() -> T
): T {
    val db = InazumaDatabaseFactory.db
    check(TransactionManager.managerFor(db)?.currentOrNull() == null)
    for (attempt in 1..3) {
        val committed = try {
            transaction(isolation, false, db) {
                repetitionAttempts = 1
                val jdbc = connection.connection as Connection
                jdbc.createStatement().use { it.execute("SET LOCAL lock_timeout='8s'") }
                val tx = MarketTx(jdbc, graph, evolution, clock)
                if (graph) tx.query("SELECT pg_advisory_xact_lock(20261225,2)") {}
                else if (evolution) tx.query("SELECT pg_advisory_xact_lock_shared(20261225,2)") {}
                val result = tx.action()
                tx.verifyClosure()
                result to tx.events
            }
        } catch (e: SQLException) {
            if (attempt < 3 && e.sqlState in setOf("40001", "40P01")) continue
            e.conflict()?.let { throw MarketConflict(it) }
            throw e
        }
        MarketEvents.publish(committed.second)
        return committed.first
    }
    error("Unreachable")
}
