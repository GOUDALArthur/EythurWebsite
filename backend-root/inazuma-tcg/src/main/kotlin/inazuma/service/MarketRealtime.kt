package com.example.inazuma.service

import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.postgresql.PGConnection
import org.slf4j.LoggerFactory
import java.sql.Connection
import java.sql.DriverManager
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.random.Random

internal const val MARKET_NOTIFY_CHANNEL = "inazuma_market_events"
internal const val MAX_NOTIFY_PAYLOAD_BYTES = 7000
private const val DEDUP_CACHE_LIMIT = 4096

internal data class MarketRealtimeSignal(
    val kind: String,
    val scope: String, // "PUBLIC" | "PRIVATE"
    val recipients: Set<UUID> = emptySet(),
    val excludeRecipients: Set<UUID> = emptySet(),
    val adId: Long? = null,
    val adType: String? = null,
    val version: Long? = null,
    val state: String? = null,
    val offerId: Long? = null,
    val toastKind: String? = null,
    val noticeId: Long? = null
)

@Serializable
internal data class MarketWireItem(
    val seq: Int,
    val k: String,
    val s: String, // "P" public | "R" private
    val r: List<String> = emptyList(),
    val x: List<String> = emptyList(),
    val a: String? = null,
    val t: String? = null,
    val v: String? = null,
    val st: String? = null,
    val o: String? = null,
    val tk: String? = null,
    val n: String? = null
)

@Serializable
internal data class MarketWireBatch(
    val batchId: String,
    val origin: String,
    val emittedAt: String,
    val items: List<MarketWireItem>
)

@Serializable
internal data class ClientRealtimeEvent(
    val id: String,
    val type: String,
    val adId: String? = null,
    val adType: String? = null,
    val version: String? = null,
    val state: String? = null,
    val offerId: String? = null,
    val toastKind: String? = null,
    val noticeIds: List<String>? = null,
    val reason: String? = null,
    val serverTime: String
)

internal object MarketRealtimeCodec {
    val json = Json { encodeDefaults = false; ignoreUnknownKeys = true }

    fun toWirePayloads(
        origin: String,
        emittedAt: Instant,
        signals: List<MarketRealtimeSignal>,
        batchId: UUID = UUID.randomUUID()
    ): List<Pair<MarketWireBatch, String>> {
        if (signals.isEmpty()) return emptyList()
        val items = signals.mapIndexed { idx, sig ->
            MarketWireItem(
                seq = idx + 1,
                k = sig.kind,
                s = if (sig.scope == "PUBLIC") "P" else "R",
                r = sig.recipients.map(UUID::toString).sorted(),
                x = sig.excludeRecipients.map(UUID::toString).sorted(),
                a = sig.adId?.toString(),
                t = sig.adType,
                v = sig.version?.toString(),
                st = sig.state,
                o = sig.offerId?.toString(),
                tk = sig.toastKind,
                n = sig.noticeId?.toString()
            )
        }
        val ts = emittedAt.toString()
        val full = MarketWireBatch(batchId.toString(), origin, ts, items)
        val encoded = json.encodeToString(full)
        if (encoded.toByteArray(Charsets.UTF_8).size <= MAX_NOTIFY_PAYLOAD_BYTES) {
            return listOf(full to encoded)
        }

        // Split oversized bursts into bounded chunks so pg_notify never exceeds 8000 bytes.
        val chunks = mutableListOf<Pair<MarketWireBatch, String>>()
        val current = mutableListOf<MarketWireItem>()
        var part = 0

        fun flushChunk() {
            if (current.isEmpty()) return
            part++
            val b = MarketWireBatch("${batchId}:p$part", origin, ts, current.toList())
            chunks += b to json.encodeToString(b)
            current.clear()
        }

        for (item in items) {
            val single = MarketWireBatch("${batchId}:p${part + 1}", origin, ts, listOf(item))
            val singleBytes = json.encodeToString(single).toByteArray(Charsets.UTF_8).size
            if (singleBytes > MAX_NOTIFY_PAYLOAD_BYTES) {
                flushChunk()
                // Coalesce an abnormally large recipient list into a minimal resync notification.
                val resync = MarketWireItem(seq = item.seq, k = "resync", s = "P")
                part++
                val b = MarketWireBatch("${batchId}:p$part", origin, ts, listOf(resync))
                chunks += b to json.encodeToString(b)
                continue
            }
            val candidate = current + item
            val trial = MarketWireBatch("${batchId}:p${part + 1}", origin, ts, candidate)
            if (json.encodeToString(trial).toByteArray(Charsets.UTF_8).size > MAX_NOTIFY_PAYLOAD_BYTES) {
                flushChunk()
            }
            current += item
        }
        flushChunk()
        return chunks
    }

    fun decodeBatch(raw: String): MarketWireBatch? = try {
        json.decodeFromString<MarketWireBatch>(raw)
    } catch (_: Exception) {
        null
    }

    fun formatSseFrame(eventName: String, id: String?, dataJson: String): String = buildString {
        if (!id.isNullOrBlank()) {
            append("id: ").append(id.replace('\n', ' ').replace('\r', ' ')).append('\n')
        }
        append("event: ").append(eventName).append('\n')
        for (line in dataJson.split('\n')) {
            append("data: ").append(line.trimEnd('\r')).append('\n')
        }
        append('\n')
    }
}

internal class MarketSseSession(
    val sessionId: String,
    val userId: UUID,
    val expiresAt: Instant?,
    queueCapacity: Int
) {
    val queue = Channel<String>(capacity = queueCapacity)
    val overflowed = AtomicBoolean(false)
    val closed = AtomicBoolean(false)
    val sentFrames = AtomicLong(0)
    val droppedFrames = AtomicLong(0)

    fun isExpired(now: Instant): Boolean = expiresAt != null && !now.isBefore(expiresAt)

    fun close() {
        if (closed.compareAndSet(false, true)) {
            queue.close()
        }
    }
}

internal class MarketRealtimeBroker(
    val nodeId: String = UUID.randomUUID().toString(),
    private val clock: () -> Instant = { Instant.now() },
    val queueCapacity: Int = 64,
    val keepaliveMs: Long = 15_000L
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val sessionsByUser = ConcurrentHashMap<UUID, CopyOnWriteArrayList<MarketSseSession>>()
    private val seenBatches = LinkedHashMap<String, Boolean>(256, 0.75f, false)
    private val seenLock = Any()
    private val closed = AtomicBoolean(false)

    val dispatchedCount = AtomicLong(0)
    val echoDedupCount = AtomicLong(0)
    val resyncEmitCount = AtomicLong(0)
    val slowClientCoalesceCount = AtomicLong(0)

    fun activeSessionCount(): Int = sessionsByUser.values.sumOf { it.size }
    fun activeSessionCountFor(userId: UUID): Int = sessionsByUser[userId]?.size ?: 0

    fun register(userId: UUID, expiresAt: Instant? = null): MarketSseSession {
        check(!closed.get()) { "Broker is closed" }
        val session = MarketSseSession(UUID.randomUUID().toString(), userId, expiresAt, queueCapacity)
        sessionsByUser.computeIfAbsent(userId) { CopyOnWriteArrayList() }.add(session)
        return session
    }

    fun unregister(session: MarketSseSession) {
        session.close()
        sessionsByUser.compute(session.userId) { _, list ->
            if (list == null) null
            else {
                list.remove(session)
                if (list.isEmpty()) null else list
            }
        }
    }

    fun closeAll() {
        closed.set(true)
        val all = sessionsByUser.values.flatten()
        sessionsByUser.clear()
        all.forEach { it.close() }
    }

    private fun markBatchSeen(batchId: String): Boolean = synchronized(seenLock) {
        if (seenBatches.containsKey(batchId)) return false
        seenBatches[batchId] = true
        while (seenBatches.size > DEDUP_CACHE_LIMIT) {
            val firstKey = seenBatches.keys.firstOrNull() ?: break
            seenBatches.remove(firstKey)
        }
        true
    }

    fun publishLocal(batch: MarketWireBatch) {
        if (closed.get()) return
        if (!markBatchSeen(batch.batchId)) {
            echoDedupCount.incrementAndGet()
            return
        }
        fanout(batch)
    }

    fun publishFromRelay(rawPayload: String) {
        if (closed.get()) return
        val batch = MarketRealtimeCodec.decodeBatch(rawPayload) ?: return
        if (!markBatchSeen(batch.batchId)) {
            echoDedupCount.incrementAndGet()
            return
        }
        fanout(batch)
    }

    fun broadcastResync(reason: String) {
        if (closed.get()) return
        val now = clock()
        val ev = ClientRealtimeEvent(
            id = "resync:${UUID.randomUUID()}",
            type = "resync",
            reason = reason,
            serverTime = now.toString()
        )
        val frame = MarketRealtimeCodec.formatSseFrame("market", ev.id, MarketRealtimeCodec.json.encodeToString(ev))
        resyncEmitCount.incrementAndGet()
        for ((_, sessions) in sessionsByUser) {
            for (session in sessions) {
                enqueue(session, frame, now)
            }
        }
    }

    private fun fanout(batch: MarketWireBatch) {
        val now = clock()
        val serverTime = now.toString()

        // Group notice IDs per recipient within the same batch to avoid noisy duplicate notice frames.
        val noticeIdsByUser = mutableMapOf<UUID, MutableList<String>>()
        for (item in batch.items) {
            if (item.k == "notices.changed" && item.n != null) {
                for (rawUid in item.r) {
                    val uid = runCatching { UUID.fromString(rawUid) }.getOrNull() ?: continue
                    noticeIdsByUser.getOrPut(uid) { mutableListOf() }.add(item.n)
                }
            }
        }
        val noticeDispatchedUsers = mutableSetOf<UUID>()

        for (item in batch.items) {
            val eventId = "${batch.batchId}:${item.seq}"
            if (item.s == "P") {
                val excluded = item.x.mapNotNull { runCatching { UUID.fromString(it) }.getOrNull() }.toSet()
                val clientEvent = ClientRealtimeEvent(
                    id = eventId,
                    type = item.k,
                    adId = item.a,
                    adType = item.t,
                    version = item.v,
                    state = item.st,
                    offerId = item.o,
                    serverTime = serverTime
                )
                val frame = MarketRealtimeCodec.formatSseFrame(
                    "market",
                    eventId,
                    MarketRealtimeCodec.json.encodeToString(clientEvent)
                )
                for ((uid, sessions) in sessionsByUser) {
                    if (uid in excluded) continue
                    for (session in sessions) {
                        enqueue(session, frame, now)
                    }
                }
            } else {
                val recipients = item.r.mapNotNull { runCatching { UUID.fromString(it) }.getOrNull() }
                for (uid in recipients) {
                    val sessions = sessionsByUser[uid] ?: continue
                    if (sessions.isEmpty()) continue
                    if (item.k == "notices.changed") {
                        if (!noticeDispatchedUsers.add(uid)) continue
                        val ids = noticeIdsByUser[uid]?.distinct()?.takeIf { it.isNotEmpty() }
                        val clientEvent = ClientRealtimeEvent(
                            id = eventId,
                            type = "notices.changed",
                            noticeIds = ids,
                            serverTime = serverTime
                        )
                        val frame = MarketRealtimeCodec.formatSseFrame(
                            "market",
                            eventId,
                            MarketRealtimeCodec.json.encodeToString(clientEvent)
                        )
                        for (session in sessions) enqueue(session, frame, now)
                    } else {
                        val clientEvent = ClientRealtimeEvent(
                            id = eventId,
                            type = item.k,
                            adId = item.a,
                            adType = item.t,
                            version = item.v,
                            state = item.st,
                            offerId = item.o,
                            toastKind = item.tk,
                            serverTime = serverTime
                        )
                        val frame = MarketRealtimeCodec.formatSseFrame(
                            "market",
                            eventId,
                            MarketRealtimeCodec.json.encodeToString(clientEvent)
                        )
                        for (session in sessions) enqueue(session, frame, now)
                    }
                }
            }
        }
    }

    private fun enqueue(session: MarketSseSession, frame: String, now: Instant) {
        if (session.closed.get()) return
        if (session.isExpired(now)) {
            unregister(session)
            return
        }
        val res = session.queue.trySend(frame)
        if (res.isSuccess) {
            session.sentFrames.incrementAndGet()
            dispatchedCount.incrementAndGet()
        } else if (!session.closed.get()) {
            // Bounded backpressure: slow reader never blocks producers or holds SQL connections.
            session.droppedFrames.incrementAndGet()
            if (session.overflowed.compareAndSet(false, true)) {
                slowClientCoalesceCount.incrementAndGet()
                // Drain stale buffered frames and push a single lightweight resync marker.
                while (session.queue.tryReceive().isSuccess) { /* discard stale frames */ }
                val resync = ClientRealtimeEvent(
                    id = "resync:${UUID.randomUUID()}",
                    type = "resync",
                    reason = "buffer_overflow",
                    serverTime = now.toString()
                )
                val resyncFrame = MarketRealtimeCodec.formatSseFrame(
                    "market",
                    resync.id,
                    MarketRealtimeCodec.json.encodeToString(resync)
                )
                session.queue.trySend(resyncFrame)
            }
        }
    }

    fun clearOverflowFlag(session: MarketSseSession) {
        session.overflowed.set(false)
    }
}

internal enum class RelayState { STOPPED, CONNECTING, CONNECTED, RECONNECTING }

/**
 * Dedicated PostgreSQL LISTEN session outside the 3-connection Hikari business pool.
 * Reconnects with bounded backoff + jitter on disconnect/restart and emits a resync signal on recovery.
 */
internal class PostgresMarketRelay(
    private val url: String,
    private val user: String,
    private val password: String,
    private val broker: MarketRealtimeBroker,
    private val pollMs: Int = 250,
    private val livenessMs: Long = 10_000L,
    private val beforeReconnect: () -> Unit = {},
    private val applicationName: String? = null
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val activeConnection = AtomicReference<Connection?>(null)
    val state = AtomicReference(RelayState.STOPPED)
    val reconnectCount = AtomicLong(0)
    val receivedNotifyCount = AtomicLong(0)
    val connectedOnce = AtomicBoolean(false)

    private var job: Job? = null

    fun start(scope: CoroutineScope): Job {
        state.set(RelayState.CONNECTING)
        val launched = scope.launch(Dispatchers.IO) {
            var backoffMs = 200L
            var hasConnectedBefore = false
            while (isActive) {
                var conn: Connection? = null
                try {
                    state.set(if (hasConnectedBefore) RelayState.RECONNECTING else RelayState.CONNECTING)
                    if (hasConnectedBefore) beforeReconnect()
                    val props = java.util.Properties().apply {
                        setProperty("user", user)
                        setProperty("password", password)
                        if (!applicationName.isNullOrBlank() && !url.contains("ApplicationName=", ignoreCase = true)) {
                            setProperty("ApplicationName", applicationName)
                        }
                    }
                    conn = DriverManager.getConnection(url, props)
                    conn.autoCommit = true
                    conn.createStatement().use { st ->
                        st.execute("LISTEN $MARKET_NOTIFY_CHANNEL")
                    }
                    activeConnection.set(conn)
                    state.set(RelayState.CONNECTED)
                    connectedOnce.set(true)
                    backoffMs = 200L
                    if (hasConnectedBefore) {
                        reconnectCount.incrementAndGet()
                        broker.broadcastResync("relay_reconnected")
                    }
                    hasConnectedBefore = true

                    val pgConn = conn.unwrap(PGConnection::class.java)
                    var lastCheck = System.currentTimeMillis()
                    while (isActive) {
                        val notifications = pgConn.getNotifications(pollMs)
                        if (notifications != null) {
                            for (n in notifications) {
                                if (n.name == MARKET_NOTIFY_CHANNEL && !n.parameter.isNullOrBlank()) {
                                    receivedNotifyCount.incrementAndGet()
                                    broker.publishFromRelay(n.parameter)
                                }
                            }
                        }
                        val nowMs = System.currentTimeMillis()
                        if (nowMs - lastCheck >= livenessMs) {
                            conn.createStatement().use { st -> st.executeQuery("SELECT 1").close() }
                            lastCheck = nowMs
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (isActive) {
                        log.warn("Market PG LISTEN relay interrupted ({}): reconnecting in {}ms", e.javaClass.simpleName, backoffMs)
                        state.set(RelayState.RECONNECTING)
                        val jitter = Random.nextLong(0, (backoffMs / 3).coerceAtLeast(25L))
                        delay(backoffMs + jitter)
                        backoffMs = (backoffMs * 2).coerceAtMost(5_000L)
                    }
                } finally {
                    activeConnection.compareAndSet(conn, null)
                    runCatching { conn?.close() }
                }
            }
            state.set(RelayState.STOPPED)
        }
        job = launched
        return launched
    }

    /** Forces a drop of the dedicated LISTEN connection (for testing Y03 relay recovery). */
    fun forceDropConnection() {
        val conn = activeConnection.getAndSet(null)
        runCatching { conn?.close() }
    }

    suspend fun stop() {
        job?.cancel()
        val conn = activeConnection.getAndSet(null)
        runCatching { conn?.close() }
        runCatching { job?.join() }
        state.set(RelayState.STOPPED)
    }
}

/**
 * Coordinates local post-commit delivery to the active broker (supports thread-scoped override
 * so dual-instance tests in one JVM keep each Ktor instance completely isolated in memory).
 */
internal object MarketRealtimeDispatch {
    @Volatile
    var defaultBroker: MarketRealtimeBroker? = null

    internal val scopedBroker = ThreadLocal<MarketRealtimeBroker?>()

    fun currentBroker(): MarketRealtimeBroker? = scopedBroker.get() ?: defaultBroker

    fun <T> withBroker(broker: MarketRealtimeBroker?, block: () -> T): T {
        val prev = scopedBroker.get()
        scopedBroker.set(broker)
        return try {
            block()
        } finally {
            if (prev == null) scopedBroker.remove() else scopedBroker.set(prev)
        }
    }

    fun emitLocally(batches: List<MarketWireBatch>) {
        val broker = currentBroker() ?: return
        for (batch in batches) {
            broker.publishLocal(batch)
        }
    }
}
