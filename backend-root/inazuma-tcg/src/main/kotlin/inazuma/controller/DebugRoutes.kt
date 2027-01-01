package com.example.inazuma.controller

import com.example.inazuma.dto.DebugCollectionDTO
import com.example.inazuma.service.DebugCollections
import com.example.inazuma.dto.DebugAccessDTO
import com.example.inazuma.dto.DebugCurrencyDTO
import com.example.inazuma.dto.DebugMasteryDTO
import com.example.inazuma.dto.DebugQuantityDTO
import com.example.inazuma.service.DebugActionException
import com.example.inazuma.service.DebugService
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import java.util.UUID

fun Route.debugRoutes(service: DebugService, isAdmin: (UUID) -> Boolean) {
    route("/api/inazuma/debug") {
        get("/access") {
            val userUuid = call.requireUserUuid() ?: return@get
            call.response.header(HttpHeaders.CacheControl, "no-store")
            call.respond(DebugAccessDTO(isAdmin(userUuid)))
        }

        get {
            call.withDebugAccess(isAdmin) { call.respond(service.getState(it)) }
        }
        get("/collections") {
            call.withDebugAccess(isAdmin) { call.respond(DebugCollections.list()) }
        }
        post("/collections") {
            call.withDebugAccess(isAdmin) {
                call.respond(HttpStatusCode.Created, DebugCollections.save(null, call.receive<DebugCollectionDTO>()))
            }
        }
        put("/collections/{id}") {
            call.withDebugAccess(isAdmin) {
                call.respond(DebugCollections.save(call.debugId("id"), call.receive<DebugCollectionDTO>()))
            }
        }
        get("/players/{cardId}/techniques") {
            call.withDebugAccess(isAdmin) { call.respond(service.getTechniques(it, call.debugId("cardId"))) }
        }
        post("/currencies/{currency}") {
            call.withDebugAccess(isAdmin) {
                service.changeCurrency(it, call.parameters["currency"].orEmpty(), call.receive<DebugCurrencyDTO>().quantity)
                call.respond(HttpStatusCode.OK, mapOf("success" to true))
            }
        }
        put("/currencies/{currency}") {
            call.withDebugAccess(isAdmin) {
                val quantity = call.receive<DebugCurrencyDTO>().quantity
                service.changeCurrency(it, call.parameters["currency"].orEmpty(), quantity, absolute = true)
                call.respond(HttpStatusCode.OK, mapOf("success" to true))
            }
        }
        post("/player-cards/{cardId}") {
            call.withDebugAccess(isAdmin) {
                service.addPlayers(it, call.debugId("cardId"), call.receive<DebugQuantityDTO>().quantity)
                call.respond(HttpStatusCode.OK, mapOf("success" to true))
            }
        }
        delete("/players/{cardId}") {
            call.withDebugAccess(isAdmin) {
                service.removePlayer(it, call.debugId("cardId"))
                call.respond(HttpStatusCode.OK, mapOf("success" to true))
            }
        }
        post("/technique-cards/{cardId}") {
            call.withDebugAccess(isAdmin) {
                service.changeManuscripts(it, call.debugId("cardId"), call.receive<DebugQuantityDTO>().quantity)
                call.respond(HttpStatusCode.OK, mapOf("success" to true))
            }
        }
        put("/technique-cards/{cardId}") {
            call.withDebugAccess(isAdmin) {
                service.changeManuscripts(it, call.debugId("cardId"), call.receive<DebugQuantityDTO>().quantity, absolute = true)
                call.respond(HttpStatusCode.OK, mapOf("success" to true))
            }
        }
        put("/players/{cardId}/techniques/{techniqueId}") {
            call.withDebugAccess(isAdmin) {
                service.setMastery(it, call.debugId("cardId"), call.debugId("techniqueId"), call.receive<DebugMasteryDTO>())
                call.respond(HttpStatusCode.OK, mapOf("success" to true))
            }
        }
    }
}

private suspend fun ApplicationCall.withDebugAccess(isAdmin: (UUID) -> Boolean, action: suspend (UUID) -> Unit) {
    val userUuid = requireUserUuid() ?: return
    response.header(HttpHeaders.CacheControl, "no-store")
    if (!isAdmin(userUuid)) {
        respond(HttpStatusCode.Forbidden, mapOf("error" to "Accès administrateur requis"))
        return
    }
    try {
        action(userUuid)
    } catch (error: BadRequestException) {
        respond(HttpStatusCode.BadRequest, mapOf("error" to "Paramètres de debug invalides"))
    } catch (error: DebugActionException) {
        respond(HttpStatusCode.Conflict, mapOf("error" to error.message))
    }
}

private fun ApplicationCall.debugId(name: String): Long =
    parameters[name]?.toLongOrNull()?.takeIf { it > 0 } ?: throw BadRequestException("Identifiant invalide")
