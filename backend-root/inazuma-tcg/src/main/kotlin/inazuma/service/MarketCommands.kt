package com.example.inazuma.service

import kotlinx.serialization.json.*
import java.security.MessageDigest
import java.time.Instant
import java.util.UUID

internal class MarketCommands(private val rules: MarketRules, private val clock: (() -> Instant)? = null) {
    // UUIDv8 carries its absolute expiry. A longer configured TTL cannot revive a purged key.
    fun issue(at: Instant): UUID {
        val random = UUID.randomUUID()
        return UUID(((at + rules.validity).toEpochMilli() shl 16) or 0x8000L or (random.mostSignificantBits and 4095), random.leastSignificantBits)
    }

    private fun canonical(value: JsonElement): JsonElement = when (value) {
        is JsonObject -> JsonObject(value.toSortedMap().mapValues { canonical(it.value) })
        is JsonArray -> JsonArray(value.map(::canonical))
        else -> value
    }

    // Only the private acknowledgement survives. Re-read details through an authorized projection.
    fun execute(actor: UUID, key: UUID, operation: String, normalized: JsonObject,
                action: MarketTx.() -> Unit): JsonObject {
        require(operation.isNotBlank())
        if (key.version() != 8 || key.variant() != 2) throw MarketConflict("invalid_command")
        val expiry = Instant.ofEpochMilli(key.mostSignificantBits ushr 16)
        val bytes = JsonArray(listOf(JsonPrimitive(actor.toString()), JsonPrimitive(operation), canonical(normalized))).toString()
        val hash = java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray()))
        return marketWrite(graph = true, clock = clock) {
            val previous = query("""SELECT request_hash,result,expires_at FROM market_command
                WHERE user_id=? AND operation_id=? FOR UPDATE""", actor, key) {
                Triple(it.getString(1), it.getString(2), it.getTimestamp(3).toInstant())
            }.singleOrNull()
            val at = now()
            if (expiry > at + rules.validity || at >= expiry) throw MarketConflict("expired_command")
            val ack = buildJsonObject { put("ok", true) }
            if (previous != null) {
                if (previous.first != hash) throw MarketConflict("command_conflict")
                if (at >= previous.third) throw MarketConflict("expired_command")
                check(Json.parseToJsonElement(previous.second) == ack)
            } else {
                action()
                if (now() >= expiry) throw MarketConflict("expired_command")
                ids("""INSERT INTO market_command(user_id,operation_id,request_hash,result,expires_at)
                    VALUES(?,?,?,?::jsonb,?) RETURNING 1""",actor,key,hash,ack.toString(),expiry).single()
            }
            ack
        }
    }
}
