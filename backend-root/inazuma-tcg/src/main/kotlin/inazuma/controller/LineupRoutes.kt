package com.example.inazuma.controller

import com.example.inazuma.service.*
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import java.util.UUID

private suspend inline fun <reified T : Any> ApplicationCall.lineupResponse(action: (UUID) -> T) {
    val owner = requireUserUuid() ?: return
    try {
        respond(action(owner))
    } catch (e: IllegalArgumentException) {
        respond(HttpStatusCode.BadRequest, mapOf("error" to (e.message ?: "Données invalides.")))
    } catch (_: NoSuchElementException) {
        respond(HttpStatusCode.NotFound, mapOf("error" to "Composition introuvable."))
    }
}

private fun ApplicationCall.teamId() = requireNotNull(parameters["id"]?.toLongOrNull())

fun Route.lineupRoutes(service: LineupService) {
    route("/api/inazuma/lineups") {
        get { call.lineupResponse { service.list(it) } }
        get("/inventory") { call.lineupResponse { service.inventory(it) } }
        get("/new") { call.lineupResponse { service.open(it, null) } }
        get("/{id}") { call.lineupResponse { service.open(it, call.teamId()) } }
        post { call.lineupResponse { service.save(it, null, call.receive<Draft>()) } }
        put("/{id}") { call.lineupResponse { service.save(it, call.teamId(), call.receive<Draft>()) } }
        post("/{id}/duplicate") { call.lineupResponse { service.duplicate(it, call.teamId()) } }
        put("/{id}/favorite") { call.lineupResponse {
            service.favorite(it, call.teamId(), call.receive<Boolean>())
        } }
        delete("/{id}") { call.lineupResponse { service.delete(it, call.teamId()) } }
    }
}
