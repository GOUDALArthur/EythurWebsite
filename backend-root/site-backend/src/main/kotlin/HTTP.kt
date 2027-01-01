package com.example

import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.config.ApplicationConfig
import io.ktor.server.plugins.cors.routing.*
import java.net.URI

data class CorsOrigin(
    val scheme: String,
    val hostPort: String
) {
    fun asOriginHeader(): String = "$scheme://$hostPort"
}

object CorsConfig {
    private val defaultOrigins = listOf("http://localhost:5173")

    fun parseOrigins(config: ApplicationConfig): List<CorsOrigin> {
        val csvProp = config.propertyOrNull("http.cors.allowedOriginsCsv")
        val rawOrigins: List<String> = if (csvProp != null) {
            val csv = csvProp.getString()
            if (csv.isBlank()) {
                throw IllegalArgumentException("http.cors.allowedOriginsCsv (CORS_ALLOWED_ORIGINS) ne doit pas être vide.")
            }
            csv.split(',').map { it.trim() }
        } else {
            config.propertyOrNull("http.cors.allowedOrigins")?.getList()?.map { it.trim() } ?: defaultOrigins
        }

        if (rawOrigins.isEmpty()) {
            throw IllegalArgumentException("Au moins une origine CORS explicite doit être configurée.")
        }

        return rawOrigins.map(::parseSingleOrigin).distinct()
    }

    internal fun parseSingleOrigin(raw: String): CorsOrigin {
        val trimmed = raw.trim()
        require(trimmed.isNotEmpty()) { "Une origine CORS vide n'est pas autorisée." }
        require(!trimmed.contains('*')) { "Les jokers (*) sont interdits dans la configuration CORS." }

        val uri = try {
            URI(trimmed)
        } catch (_: Exception) {
            throw IllegalArgumentException("Origine CORS invalide : '$trimmed'.")
        }

        val scheme = uri.scheme?.lowercase()
            ?.takeIf { it == "http" || it == "https" }
            ?: throw IllegalArgumentException("Schéma CORS non autorisé pour '$trimmed' (seuls http et https sont acceptés).")
        val host = uri.host?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("Hôte manquant dans l'origine CORS '$trimmed'.")
        require(uri.rawUserInfo == null) { "Identifiants interdits dans l'origine CORS '$trimmed'." }
        require(uri.rawPath.isNullOrEmpty()) { "Chemin interdit dans l'origine CORS '$trimmed' (ne pas mettre de '/' final)." }
        require(uri.rawQuery == null && uri.rawFragment == null) {
            "Paramètres de requête ou fragment interdits dans l'origine CORS '$trimmed'."
        }

        val hostPort = if (uri.port != -1) "$host:${uri.port}" else host
        return CorsOrigin(scheme = scheme, hostPort = hostPort)
    }
}

fun Application.configureHTTP() {
    val allowedOrigins = CorsConfig.parseOrigins(environment.config)
    log.info("CORS configured for {} explicit origin(s)", allowedOrigins.size)
    install(CORS) {
        for (origin in allowedOrigins) {
            allowHost(origin.hostPort, schemes = listOf(origin.scheme))
        }
        allowMethod(HttpMethod.Options)
        allowMethod(HttpMethod.Get)
        allowMethod(HttpMethod.Post)
        allowMethod(HttpMethod.Put)
        allowMethod(HttpMethod.Delete)
        allowHeader(HttpHeaders.Authorization)
        allowHeader(HttpHeaders.ContentType)
        allowHeader("Last-Event-ID")
        allowCredentials = true
    }
}
