package com.example.auth.security

import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.auth.*
import io.ktor.server.auth.jwt.*
import io.ktor.server.response.*
import java.util.UUID

fun Application.configureSecurity() {
    val jwtSecret = environment.config.propertyOrNull("jwt.secret")?.getString()?.trim().orEmpty()
    if (jwtSecret.isEmpty()) {
        throw IllegalStateException("Configuration incomplète : jwt.secret (AUTH_JWT_SECRET / LOCAL_JWT_SECRET) est obligatoire.")
    }

    authentication {
        jwt("auth-jwt") {
            verifier(
                JWT.require(Algorithm.HMAC256(jwtSecret))
                    .withAudience("authenticated")
                    .acceptLeeway(3)
                    .build()
            )

            validate { credential ->
                val subject = credential.payload.subject ?: return@validate null
                val userUuid = try {
                    UUID.fromString(subject)
                } catch (_: IllegalArgumentException) {
                    return@validate null
                }

                if (credential.payload.expiresAt != null && userUuid.toString().equals(subject, ignoreCase = true)) {
                    JWTPrincipal(credential.payload)
                } else null
            }

            challenge { _, _ ->
                call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Session invalide ou expirée"))
            }
        }
    }
}
