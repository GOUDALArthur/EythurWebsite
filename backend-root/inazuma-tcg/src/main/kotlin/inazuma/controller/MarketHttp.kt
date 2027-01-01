package com.example.inazuma.controller

import com.example.inazuma.service.*
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import java.util.UUID

internal fun invalid(): Nothing = throw MarketConflict("invalid_request")

internal fun String?.positive() = this?.takeIf { it.matches(Regex("[1-9][0-9]{0,18}")) }?.toLongOrNull() ?: invalid()

internal fun JsonElement.text() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content ?: invalid()

internal fun JsonObject.flag(name: String, default: Boolean = false): Boolean {
    val value = get(name) ?: return default
    return (value as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: invalid()
}

internal fun JsonObject.optionalFlag(name: String): Boolean? {
    if (name !in this) return null
    return (get(name) as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: invalid()
}

internal fun JsonObject.cardsOrEmpty(requireLot: Boolean = true): List<Long> {
    if ("cards" !in this) {
        if (requireLot && "techniques" !in this) invalid()
        return emptyList()
    }
    return (get("cards") as? JsonArray)?.map { it.text().positive() } ?: invalid()
}

internal fun JsonObject.techniquesOrEmpty(): List<Pair<Long, Long>> {
    if ("techniques" !in this) return emptyList()
    return (get("techniques") as? JsonArray)?.map {
        val obj = it as? JsonObject ?: invalid()
        if (obj.keys != setOf("techniqueCardId", "quantity")) invalid()
        obj["techniqueCardId"]?.text().positive() to obj["quantity"]?.text().positive()
    } ?: invalid()
}

internal fun JsonObject.techniqueWishesOrEmpty(): List<TechniqueWish> {
    if ("techniqueWishes" !in this) return emptyList()
    return (get("techniqueWishes") as? JsonArray)?.map {
        val obj = it as? JsonObject ?: invalid()
        if (obj.keys != setOf("techniqueCardId", "quantity")) invalid()
        TechniqueWish(obj["techniqueCardId"]?.text().positive(), obj["quantity"]?.text().positive())
    } ?: invalid()
}

internal suspend fun ApplicationCall.body(vararg fields: String): JsonObject {
    val parsed = try {
        Json.parseToJsonElement(receiveText()) as? JsonObject ?: invalid()
    } catch (_: IllegalArgumentException) {
        invalid()
    }
    if (parsed.keys.any { it != "operationId" && it !in fields }) invalid()
    return parsed
}

internal fun JsonObject.key(): UUID {
    val value = get("operationId")?.text() ?: invalid()
    return try {
        UUID.fromString(value).also { if (it.toString() != value) invalid() }
    } catch (_: IllegalArgumentException) {
        invalid()
    }
}

internal suspend fun ApplicationCall.marketResponse(action: suspend (UUID) -> JsonObject) {
    response.header(HttpHeaders.CacheControl, "private, no-store")
    val actor = requireUserUuid() ?: return
    try {
        respond(withContext(Dispatchers.IO) { action(actor) })
    } catch (e: MarketConflict) {
        val status = when (e.code) {
            "invalid_request", "invalid_command", "invalid_schedule", "invalid_price", "invalid_lot", "invalid_wish" -> HttpStatusCode.BadRequest
            "missing_ad" -> HttpStatusCode.NotFound
            "forbidden", "ineligible" -> HttpStatusCode.Forbidden
            else -> HttpStatusCode.Conflict
        }
        respond(status, mapOf("code" to e.code, "error" to "Opération indisponible"))
    }
}
