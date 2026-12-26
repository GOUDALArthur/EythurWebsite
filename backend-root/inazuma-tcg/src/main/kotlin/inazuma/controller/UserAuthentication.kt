package com.example.inazuma.controller

import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.auth.*
import io.ktor.server.auth.jwt.*
import io.ktor.server.response.*
import java.util.UUID

internal suspend fun ApplicationCall.requireUserUuid(requestedUserId: String? = null): UUID? {
    val subject = principal<JWTPrincipal>()?.payload?.subject
    val userUuid = try {
        subject?.let(UUID::fromString)
    } catch (_: IllegalArgumentException) {
        null
    }

    if (userUuid == null) {
        respond(HttpStatusCode.Unauthorized, mapOf("error" to "Session invalide ou expirée"))
        return null
    }

    if (requestedUserId != null && !userUuid.toString().equals(requestedUserId, ignoreCase = true)) {
        respond(HttpStatusCode.Forbidden, mapOf("error" to "Accès refusé aux données de cet utilisateur"))
        return null
    }

    return userUuid
}
