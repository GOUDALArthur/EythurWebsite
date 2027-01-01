package com.example.inazuma.controller

import com.example.inazuma.service.*
import io.ktor.server.application.*
import io.ktor.server.routing.*
import kotlinx.serialization.json.*
import java.time.Instant
import java.time.format.DateTimeParseException

private fun JsonObject.wishes() = (get("wishes") as? JsonArray)?.map {
    val w = it as? JsonObject ?: invalid()
    if (w.keys.any { key -> key !in setOf("modelId","quantity","isFoil","isPrismatic","isFullArt","isUpgraded","isMaxed") })
        invalid()
    Wish(w["modelId"]?.text().positive(),w["quantity"]?.text().positive(),w.flag("isFoil"),w.flag("isPrismatic"),
        w.flag("isFullArt"),w.flag("isUpgraded"),w.flag("isMaxed"))
} ?: invalid()

internal fun Route.tradeRoutes(service: TradeService, detail: TradeDetail) {
    route("/api/inazuma/market/trades") {
        post {
            call.marketResponse { actor ->
                val body = call.body("cards","techniques","durationMinutes","beginAt","anonymous","wishes","techniqueWishes")
                val start = try {
                    body["beginAt"]?.text()?.let(Instant::parse)
                } catch (_: DateTimeParseException) { invalid() }
                val minutes = (body["durationMinutes"] as? JsonPrimitive)?.takeUnless { it.isString }?.content.positive()
                service.publish(
                    actor, body.key(), body.cardsOrEmpty(requireLot = true), minutes, start, body.flag("anonymous"),
                    if ("wishes" in body) body.wishes() else emptyList(),
                    body.techniquesOrEmpty(),
                    body.techniqueWishesOrEmpty()
                )
            }
        }
        route("{id}") {
            get { call.marketResponse { detail.read(call.parameters["id"].positive(), it) } }
            post("selection") {
                call.marketResponse {
                    val body = call.body("cards", "techniques")
                    if ("operationId" in body) invalid()
                    detail.check(
                        call.parameters["id"].positive(), it,
                        body.cardsOrEmpty(requireLot = true),
                        body.techniquesOrEmpty()
                    )
                }
            }
            for (action in TradeAction.entries) {
                val path = when (action) {
                    TradeAction.WISHES, TradeAction.CANCEL -> action.name.lowercase()
                    TradeAction.CREATE -> "offers"
                    else -> "offers/{offer}/${action.name.lowercase()}"
                }
                post(path) {
                    call.marketResponse { actor ->
                        val offer = if ("{offer}" in path) call.parameters["offer"].positive() else null
                        val selection = action == TradeAction.CREATE || action == TradeAction.EDIT
                        val fields = buildList {
                            if (offer != null) add("offerVersion")
                            if (selection) addAll(listOf("cards", "techniques", "anonymous"))
                            if (action == TradeAction.WISHES) addAll(listOf("wishes", "techniqueWishes"))
                        }
                        val body = call.body("version", *fields.toTypedArray())
                        if (action == TradeAction.WISHES && "wishes" !in body && "techniqueWishes" !in body) invalid()
                        val anonymous = when (action) {
                            TradeAction.EDIT -> body.optionalFlag("anonymous")
                            TradeAction.CREATE -> body.flag("anonymous")
                            else -> false
                        }
                        service.mutate(
                            actor, body.key(), call.parameters["id"].positive(), body["version"]?.text().positive(),
                            action, offer?.let { Target(it, body["offerVersion"]?.text().positive()) },
                            if (selection) body.cardsOrEmpty(requireLot = true) else emptyList(),
                            anonymous,
                            if (action == TradeAction.WISHES && "wishes" in body) body.wishes() else emptyList(),
                            if (selection) body.techniquesOrEmpty() else emptyList(),
                            if (action == TradeAction.WISHES) body.techniqueWishesOrEmpty() else emptyList()
                        )
                    }
                }
            }
        }
    }
}
