package com.example.auth.security

import com.auth0.jwk.JwkProviderBuilder
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.auth.*
import io.ktor.server.auth.jwt.*
import io.ktor.server.response.*
import java.net.URI
import java.util.concurrent.TimeUnit

fun Application.configureSecurity() {

    val jwksUri = environment.config.property("jwt.jwksUri").getString()

    // L'issuer ("l'émetteur" du token) est l'URL de base sans la fin
    val issuer = jwksUri.removeSuffix("/.well-known/jwks.json")

    // Le "Provider" va télécharger et mettre en cache les clés de Supabase
    val jwkProvider = JwkProviderBuilder(URI(jwksUri).toURL())
        .cached(10, 24, TimeUnit.HOURS)
        .rateLimited(10, 1, TimeUnit.MINUTES)
        .build()

    // Installation du plugin Ktor d'authentification
    install(Authentication) {
        jwt("auth-jwt") {
            verifier(jwkProvider, issuer) {
                acceptLeeway(3)
            }

            // Vérification du contenu du token
            validate { credential ->
                // "authenticated" est le statut dans Supabase
                if (credential.payload.audience.contains("authenticated")) {
                    JWTPrincipal(credential.payload)
                } else null
            }

            challenge { _, _ ->
                call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Accès refusé. Token invalide, expiré ou manquant."))
            }
        }
    }
}