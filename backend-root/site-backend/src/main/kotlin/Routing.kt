package com.example

import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.http.content.staticResources
import io.ktor.server.plugins.statuspages.*
import io.ktor.server.response.*
import io.ktor.server.routing.get
import io.ktor.server.routing.routing

fun Application.configureRouting() {
    install(StatusPages) {
        exception<com.example.inazuma.service.MarketConflict> { call, error ->
            call.respond(HttpStatusCode.Conflict, mapOf("code" to error.code, "error" to "Opération indisponible"))
        }
        exception<Throwable> { call, cause ->
            call.application.log.error("Unhandled request error", cause)
            call.respond(HttpStatusCode.InternalServerError, mapOf("error" to "Erreur interne"))
        }
    }

    routing {
        get("/") {
            call.respondText("Ok")
        }
        staticResources("/images", "images")
    }
}
