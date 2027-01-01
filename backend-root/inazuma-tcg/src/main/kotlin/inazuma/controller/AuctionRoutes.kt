package com.example.inazuma.controller

import com.example.inazuma.service.*
import io.ktor.server.application.*
import io.ktor.server.routing.*
import kotlinx.serialization.json.*
import java.time.Instant
import java.time.format.DateTimeParseException

private fun JsonObject.publication(): Publication {
    val start = try {
        get("beginAt")?.text()?.let(Instant::parse)
    } catch (_: DateTimeParseException) {
        invalid()
    }
    val duration = get("durationMinutes") as? JsonPrimitive ?: invalid()
    if (duration.isString) invalid()
    return Publication(
        cardsOrEmpty(requireLot = true),
        get("startingPrice")?.text().positive(), get("reservePrice")?.text().positive(),
        duration.content.positive(), start, flag("anonymous"), flag("autoReject", true),
        techniquesOrEmpty()
    )
}

internal fun Route.auctionRoutes(service: AuctionService, detail: AuctionDetail) {
    route("/api/inazuma/market") {
        post("operations") {
            call.marketResponse {
                if (call.body().isNotEmpty()) invalid()
                service.issue()
            }
        }
        post("auctions") {
            call.marketResponse { actor ->
                val body = call.body("cards", "techniques", "startingPrice", "reservePrice", "durationMinutes", "beginAt", "anonymous", "autoReject")
                service.publish(actor, body.key(), body.publication())
            }
        }
        route("auctions/{id}") {
            get {
                call.marketResponse { actor -> detail.read(call.parameters["id"].positive(), actor) }
            }
            post("bids") {
                call.marketResponse { actor ->
                    val body = call.body("version", "amount", "anonymous")
                    service.bid(actor, body.key(), call.parameters["id"].positive(),
                        body["version"]?.text().positive(), body["amount"]?.text().positive(), body.flag("anonymous"))
                }
            }
            for (action in AuctionAction.entries) post(action.name.lowercase()) {
                call.marketResponse { actor ->
                    val body = call.body("version")
                    service.decide(actor, body.key(), call.parameters["id"].positive(), body["version"]?.text().positive(), action)
                }
            }
        }
    }
}
