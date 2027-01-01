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

internal class CapacityOverflowException(
    val adId: Long,
    val recipient: UUID,
    val techniqueCardId: Long,
    val requiredQuantity: Int,
    val offerId: Long? = null
) : RuntimeException("capacity_exceeded")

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

internal data class AdVisibilitySnapshot(
    val adType: String,
    val isPublic: Boolean,
    val authorized: Set<UUID>
)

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
    val signals = mutableListOf<MarketRealtimeSignal>()
    private val adSnapshots = mutableMapOf<Long, AdVisibilitySnapshot>()

    val closing = mutableSetOf<Long>()
    val settled = mutableMapOf<Long, UUID?>()
    private val lockedOwners = mutableSetOf<UUID>()

    fun captureAd(ad: Long): AdVisibilitySnapshot? {
        adSnapshots[ad]?.let { return it }
        val head = query(
            """SELECT a.user_id, a.state_id, EXISTS(SELECT FROM ad_trade WHERE ad_id=a.id)
               FROM ad a WHERE a.id=?""",
            ad
        ) { Triple(it.getObject(1, UUID::class.java), AdState.from(it.getLong(2)), it.getBoolean(3)) }
            .singleOrNull() ?: return null
        val (seller, state, isTrade) = head
        val authorized = linkedSetOf(seller)
        if (state == AdState.AWAITING_DECISION) {
            if (isTrade) {
                query("SELECT user_id FROM trade_offer WHERE ad_id=? AND state_id=2", ad) {
                    authorized += it.getObject(1, UUID::class.java)
                }
            } else {
                query(
                    """SELECT b.user_id FROM ad_auction x JOIN bid b ON b.auction_id=x.ad_id AND b.amount=x.current_price
                       WHERE x.ad_id=?""",
                    ad
                ) { authorized += it.getObject(1, UUID::class.java) }
            }
        }
        val snap = AdVisibilitySnapshot(
            adType = if (isTrade) MarketType.TRADE.name else MarketType.AUCTION.name,
            isPublic = state != AdState.AWAITING_DECISION,
            authorized = authorized
        )
        adSnapshots[ad] = snap
        return snap
    }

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
        ids("DELETE FROM market_settlement_block WHERE ad_id=? RETURNING ad_id", ad)
        events += Invalidation("ad", ad = ad)
        return version
    }

    internal fun buildRealtimeBatches(origin: String): List<MarketWireBatch> {
        val out = mutableListOf<MarketRealtimeSignal>()
        val explicitAdUpdated = signals.filter { it.kind == "ad.updated" && it.adId != null }.map { it.adId!! }.toSet()
        val explicitAdRemoved = signals.filter { it.kind == "ad.removed" && it.adId != null }.map { it.adId!! }.toSet()
        val explicitNoticeUsers = signals.filter { it.kind == "notices.changed" }.flatMap { it.recipients }.toSet()
        val removedAds = events.filter { it.topic == "removed" && it.ad != null }.map { it.ad!! }.toSet()

        // Suppress stale decision/ad signals for ads that also closed in the same commit
        val terminalToastKeys = signals.filter { it.kind == "toast" && it.toastKind in setOf("offer_rejected", "cancelled") }
            .flatMap { sig -> sig.recipients.map { it to sig.adId } }.toSet()
        val noticeUsers = signals.filter { it.kind == "notices.changed" }.flatMap { it.recipients }.toSet() +
            events.filter { it.topic == "notices" && it.recipient != null }.map { it.recipient!! }

        val seenSimple = mutableSetOf<Pair<String, UUID>>()
        val seenToasts = mutableSetOf<Triple<UUID, Long?, String?>>()

        fun addSignal(sig: MarketRealtimeSignal) {
            if (sig.kind in setOf("balance.changed", "inventory.changed", "lineups.changed", "alerts.changed") &&
                sig.scope == "PRIVATE" && sig.recipients.size == 1
            ) {
                val key = sig.kind to sig.recipients.single()
                if (!seenSimple.add(key)) return
            }
            if (sig.kind == "toast") {
                val filtered = sig.recipients.filter { uid ->
                    if (sig.toastKind == "decision" && (sig.adId in removedAds || (uid to sig.adId) in terminalToastKeys || uid in noticeUsers)) {
                        false
                    } else {
                        seenToasts.add(Triple(uid, sig.adId, sig.toastKind))
                    }
                }.toSet()
                if (filtered.isEmpty()) return
                out += sig.copy(recipients = filtered)
                return
            }
            if (sig.kind == "ad.updated" && sig.adId != null && sig.adId in removedAds) return
            out += sig
        }

        for (sig in signals) addSignal(sig)

        // Bridge remaining ad updates (respecting visibility: private AWAITING_DECISION never goes public!)
        val adUpdateIds = events.filter { it.topic == "ad" && it.ad != null }.map { it.ad!! }.distinct()
        for (adId in adUpdateIds) {
            if (adId in removedAds || adId in explicitAdUpdated) continue
            val row = query(
                """SELECT a.state_id, a.version, a.user_id, EXISTS(SELECT FROM ad_trade WHERE ad_id=a.id)
                   FROM ad a WHERE a.id=?""",
                adId
            ) {
                arrayOf(AdState.from(it.getLong(1)), it.getLong(2), it.getObject(3, UUID::class.java), it.getBoolean(4))
            }.singleOrNull() ?: continue
            val state = row[0] as AdState
            val ver = row[1] as Long
            val seller = row[2] as UUID
            val isTrade = row[3] as Boolean
            val adType = if (isTrade) MarketType.TRADE.name else MarketType.AUCTION.name
            if (state == AdState.AWAITING_DECISION) {
                val auth = linkedSetOf(seller)
                if (isTrade) {
                    query("SELECT user_id FROM trade_offer WHERE ad_id=? AND state_id=2", adId) {
                        auth += it.getObject(1, UUID::class.java)
                    }
                } else {
                    query(
                        """SELECT b.user_id FROM ad_auction x JOIN bid b ON b.auction_id=x.ad_id AND b.amount=x.current_price
                           WHERE x.ad_id=?""",
                        adId
                    ) { auth += it.getObject(1, UUID::class.java) }
                }
                addSignal(MarketRealtimeSignal("ad.updated", "PRIVATE", recipients = auth, adId = adId, adType = adType, version = ver, state = state.name))
            } else {
                addSignal(MarketRealtimeSignal("ad.updated", "PUBLIC", adId = adId, adType = adType, version = ver, state = state.name))
            }
        }

        // Bridge remaining ad removals (private ads NEVER emit public frames!)
        for (adId in events.filter { it.topic == "removed" && it.ad != null }.map { it.ad!! }.distinct()) {
            if (adId in explicitAdRemoved) continue
            val snap = adSnapshots[adId]
            if (snap != null && !snap.isPublic) {
                addSignal(MarketRealtimeSignal("ad.removed", "PRIVATE", recipients = snap.authorized, adId = adId, adType = snap.adType))
            } else {
                addSignal(MarketRealtimeSignal("ad.removed", "PUBLIC", adId = adId, adType = snap?.adType))
            }
        }

        // Bridge resource invalidations from all existing services (Booster, Debug, Lineup, UserCard, Gold, MarketCards)
        for (ev in events) {
            val uid = ev.recipient ?: continue
            when (ev.topic) {
                "balance" -> addSignal(MarketRealtimeSignal("balance.changed", "PRIVATE", recipients = setOf(uid)))
                "inventory" -> addSignal(MarketRealtimeSignal("inventory.changed", "PRIVATE", recipients = setOf(uid)))
                "lineups" -> addSignal(MarketRealtimeSignal("lineups.changed", "PRIVATE", recipients = setOf(uid)))
                "notices" -> {
                    if (uid !in explicitNoticeUsers) {
                        addSignal(MarketRealtimeSignal("notices.changed", "PRIVATE", recipients = setOf(uid)))
                    }
                    addSignal(MarketRealtimeSignal("alerts.changed", "PRIVATE", recipients = setOf(uid)))
                }
            }
        }

        if (out.isEmpty()) return emptyList()
        val wirePairs = MarketRealtimeCodec.toWirePayloads(origin, now(), out)
        for ((_, encoded) in wirePairs) {
            query("SELECT pg_notify(?, ?)", MARKET_NOTIFY_CHANNEL, encoded) {}
        }
        return wirePairs.map { it.first }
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
        val origin = MarketRealtimeDispatch.currentBroker()?.nodeId ?: "local"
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
                val batches = tx.buildRealtimeBatches(origin)
                Triple(result, tx.events, batches)
            }
        } catch (e: SQLException) {
            if (attempt < 3 && e.sqlState in setOf("40001", "40P01")) continue
            e.conflict()?.let { throw MarketConflict(it) }
            throw e
        }
        MarketEvents.publish(committed.second)
        MarketRealtimeDispatch.emitLocally(committed.third)
        return committed.first
    }
    error("Unreachable")
}
