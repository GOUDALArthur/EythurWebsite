package com.example.inazuma.service

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import java.time.Instant
import java.util.UUID

@Serializable
internal enum class Outcome(val id: Long) {
    AUCTION_WON(1), AUCTION_SOLD(2), TRADE_COMPLETED(3), AUCTION_UNSOLD(4)
}

@Serializable
internal data class Notice(val id: String, val type: Outcome, val createdAt: String, val payload: JsonObject)

internal data class NoticeItem(val family: String, val id: Long, val quantity: Int = 1) {
    init {
        require(family == "PLAYER" || family == "TECHNIQUE")
        require(id > 0 && quantity > 0)
    }

    fun json() = buildJsonObject {
        put("family", family)
        if (family == "PLAYER") put("modelId", id.toString())
        else put("techniqueCardId", id.toString())
        put("quantity", quantity.toString())
    }

    companion object {
        fun player(modelId: Long, quantity: Int = 1) = NoticeItem("PLAYER", modelId, quantity)
        fun technique(techniqueCardId: Long, quantity: Int = 1) = NoticeItem("TECHNIQUE", techniqueCardId, quantity)
    }
}

internal class MarketNotifications(private val rules: MarketRules, private val clock: (() -> Instant)? = null) {
    fun record(tx: MarketTx, event: UUID, recipient: UUID, type: Outcome, models: List<Long>,
               amount: Long? = null, given: List<Long> = emptyList(), role: String? = null) = with(tx) {
        require(models.size in 1..rules.lot && given.size <= rules.lot)
        require((models + given).all { it > 0 })
        require((type == Outcome.TRADE_COMPLETED) == given.isNotEmpty())
        require((type == Outcome.AUCTION_WON || type == Outcome.AUCTION_SOLD) == (amount != null))
        require(amount == null || amount > 0)
        val payload = buildJsonObject {
            putJsonArray("models") { models.forEach { add(it.toString()) } }
            if (amount != null) put("amount", amount.toString())
            if (given.isNotEmpty()) putJsonArray("given") { given.forEach { add(it.toString()) } }
            if (role != null) put("role", role)
        }
        insertNotice(event, recipient, type, payload)
    }

    fun recordTyped(tx: MarketTx, event: UUID, recipient: UUID, type: Outcome,
                    items: List<NoticeItem>, amount: Long? = null,
                    givenItems: List<NoticeItem> = emptyList(), role: String? = null) = with(tx) {
        val recvTotal = items.sumOf { it.quantity }
        val givenTotal = givenItems.sumOf { it.quantity }
        require(recvTotal in 1..rules.lot && givenTotal <= rules.lot)
        require((type == Outcome.TRADE_COMPLETED) == givenItems.isNotEmpty())
        require((type == Outcome.AUCTION_WON || type == Outcome.AUCTION_SOLD) == (amount != null))
        require(amount == null || amount > 0)
        val hasTechnique = (items + givenItems).any { it.family == "TECHNIQUE" }
        if (!hasTechnique) {
            val models = items.flatMap { item -> List(item.quantity) { item.id } }
            val given = givenItems.flatMap { item -> List(item.quantity) { item.id } }
            record(this, event, recipient, type, models, amount, given, role)
            return@with
        }
        val playerModels = items.filter { it.family == "PLAYER" }.flatMap { item -> List(item.quantity) { item.id } }
        val playerGiven = givenItems.filter { it.family == "PLAYER" }.flatMap { item -> List(item.quantity) { item.id } }
        val payload = buildJsonObject {
            put("payloadVersion", 2)
            putJsonArray("items") { items.forEach { add(it.json()) } }
            putJsonArray("models") { playerModels.forEach { add(it.toString()) } }
            if (amount != null) put("amount", amount.toString())
            if (givenItems.isNotEmpty()) {
                putJsonArray("givenItems") { givenItems.forEach { add(it.json()) } }
                if (playerGiven.isNotEmpty()) putJsonArray("given") { playerGiven.forEach { add(it.toString()) } }
            }
            if (role != null) put("role", role)
        }
        insertNotice(event, recipient, type, payload)
    }

    private fun MarketTx.insertNotice(event: UUID, recipient: UUID, type: Outcome, payload: JsonObject) {
        val added = ids("""INSERT INTO market_notification(event_id,user_id,type_id,created_at,payload)
            VALUES(?,?,?,?,?::jsonb) ON CONFLICT(event_id,user_id) DO NOTHING RETURNING id""",
            event, recipient, type.id, now(), payload.toString())
        if (added.isNotEmpty()) {
            events += Invalidation("notices", recipient)
            signals += MarketRealtimeSignal("notices.changed", "PRIVATE", recipients = setOf(recipient), noticeId = added.single())
            signals += MarketRealtimeSignal("alerts.changed", "PRIVATE", recipients = setOf(recipient))
        }
    }

    fun pending(actor: UUID) = marketWrite(clock = clock) {
        query("""SELECT id,type_id,created_at,payload FROM market_notification
            WHERE user_id=? AND created_at>? ORDER BY created_at,id""", actor, now() - rules.retention) { row ->
            Notice(row.getString(1), Outcome.entries.single { it.id == row.getLong(2) },
                row.getTimestamp(3).toInstant().toString(), Json.parseToJsonElement(row.getString(4)).jsonObject)
        }
    }

    fun pendingPage(actor: UUID, limit: Int? = 100): JsonObject = marketWrite(clock = clock) {
        val at = now()
        val rows = query("""SELECT id,type_id,created_at,payload FROM market_notification
            WHERE user_id=? AND created_at>? ORDER BY created_at ASC,id ASC LIMIT ?""",
            actor, at - rules.retention, limit?.plus(1)) { row ->
            val type = Outcome.entries.single { it.id == row.getLong(2) }
            val payload = Json.parseToJsonElement(row.getString(4)).jsonObject
            buildJsonObject {
                put("id", row.getString(1))
                put("type", type.name)
                put("createdAt", row.getTimestamp(3).toInstant().toString())
                put("payload", payload)
            }
        }
        val hasMore = limit != null && rows.size > limit
        buildJsonObject {
            put("serverTime", at.toString())
            put("notices", JsonArray(if (limit == null) rows else rows.take(limit)))
            put("hasMore", hasMore)
        }
    }

    fun acknowledge(actor: UUID, presented: Set<Long>) = marketWrite(clock = clock) {
        if (presented.isNotEmpty() && ids("""DELETE FROM market_notification
            WHERE user_id=? AND created_at>? AND id IN (${presented.joinToString()}) RETURNING id""", actor, now() - rules.retention).isNotEmpty()) {
            events += Invalidation("notices",actor)
            signals += MarketRealtimeSignal("notices.changed", "PRIVATE", recipients = setOf(actor))
            signals += MarketRealtimeSignal("alerts.changed", "PRIVATE", recipients = setOf(actor))
        }
    }

    fun purge() = marketWrite(clock = clock) {
        val at = now()
        val expiredUsers = query("""DELETE FROM market_notification WHERE id IN (SELECT id FROM market_notification
            WHERE created_at<=? ORDER BY created_at LIMIT ? FOR UPDATE SKIP LOCKED) RETURNING user_id""",
            at - rules.retention, rules.batch) { it.getObject(1, UUID::class.java) }.distinct()
        for (uid in expiredUsers) {
            signals += MarketRealtimeSignal("notices.changed", "PRIVATE", recipients = setOf(uid))
            signals += MarketRealtimeSignal("alerts.changed", "PRIVATE", recipients = setOf(uid))
        }
        ids("""DELETE FROM market_command WHERE (user_id,operation_id) IN (SELECT user_id,operation_id
            FROM market_command WHERE expires_at<=? ORDER BY expires_at LIMIT ? FOR UPDATE SKIP LOCKED)
            RETURNING 1""", at, rules.batch)
        Unit
    }
}
