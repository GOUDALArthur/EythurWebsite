package com.example.inazuma.database

import io.ktor.server.config.ApplicationConfig
import java.net.URI

data class JdbcEndpoint(
    val host: String,
    val port: Int,
    val database: String,
    val queryParams: Map<String, String>
) {
    val isLoopback: Boolean
        get() = isLoopbackHost(host)

    fun safeLabel(): String {
        val hostDisplay = if (isLoopback) host else "<remote-host>"
        return "$hostDisplay:$port/$database"
    }
}

data class InazumaDatabaseSettings(
    val appUrl: String,
    val appUser: String,
    val appPassword: String,
    val appApplicationName: String,
    val relayUrl: String,
    val relayUser: String,
    val relayPassword: String,
    val relayApplicationName: String,
    val localOnly: Boolean,
    val appEndpoint: JdbcEndpoint,
    val relayEndpoint: JdbcEndpoint
) {
    fun safeSummary(): String =
        "localOnly=$localOnly, app=${appEndpoint.safeLabel()}(appName=$appApplicationName), " +
            "relay=${relayEndpoint.safeLabel()}(appName=$relayApplicationName)"
}

object InazumaDatabaseConfig {
    const val DEFAULT_APP_NAME = "inazuma-tcg-pool"
    const val DEFAULT_RELAY_APP_NAME = "inazuma-market-relay"

    fun from(config: ApplicationConfig): InazumaDatabaseSettings {
        val localOnly = parseBooleanFlag(
            raw = config.propertyOrNull("database.localOnly")?.getString(),
            propertyName = "database.localOnly"
        )

        val appUrl = requireNonBlankProperty(config, "database.inazuma.url", "DB_INAZUMA_URL")
        val appUser = requireValidUser(config, "database.inazuma.user", "DB_INAZUMA_USER / DB_INAZUMA_ID")
        val appPassword = requireDefinedProperty(config, "database.inazuma.password", "DB_INAZUMA_PWD")

        val relayUrl = config.propertyOrNull("database.inazuma.relayUrl")?.getString()?.trim()
        if (relayUrl.isNullOrEmpty()) {
            throw IllegalStateException(
                "Configuration incomplète : database.inazuma.relayUrl (DB_INAZUMA_RELAY_URL / LOCAL_DB_INAZUMA_RELAY_URL) " +
                    "est obligatoire pour la connexion persistante LISTEN du relais marché ; aucun repli automatique sur database.inazuma.url."
            )
        }

        val relayUserRaw = config.propertyOrNull("database.inazuma.relayUser")?.getString()?.trim()
        val relayUser = if (relayUserRaw.isNullOrEmpty()) {
            appUser
        } else {
            validateUserValue(relayUserRaw, "database.inazuma.relayUser")
        }

        val relayPassword = config.propertyOrNull("database.inazuma.relayPassword")?.getString() ?: appPassword

        val appEndpoint = parseJdbcPostgresUrl(appUrl, "database.inazuma.url")
        val relayEndpoint = parseJdbcPostgresUrl(relayUrl, "database.inazuma.relayUrl")

        if (isTransactionPooler(relayEndpoint)) {
            throw IllegalArgumentException(
                "database.inazuma.relayUrl ne peut pas cibler un pooler transactionnel (:6543) : " +
                    "la connexion persistante LISTEN nécessite une session PostgreSQL dédiée (mode session ou connexion directe)."
            )
        }

        if (appEndpoint.database != relayEndpoint.database) {
            throw IllegalArgumentException(
                "database.inazuma.url et database.inazuma.relayUrl doivent cibler la même base PostgreSQL TCG."
            )
        }

        if (localOnly) {
            require(appEndpoint.host == relayEndpoint.host && appEndpoint.port == relayEndpoint.port) {
                "Local pool and relay must share the same PostgreSQL endpoint."
            }
            require(appEndpoint.isLoopback) {
                "Mode local isolé actif (database.localOnly=true) : database.inazuma.url doit cibler une adresse locale (127.0.0.1, localhost ou ::1)."
            }
            require(relayEndpoint.isLoopback) {
                "Mode local isolé actif (database.localOnly=true) : database.inazuma.relayUrl doit cibler une adresse locale (127.0.0.1, localhost ou ::1)."
            }
        }

        val appAppName = appEndpoint.queryParams["applicationname"]
            ?: config.propertyOrNull("database.inazuma.applicationName")?.getString()?.trim()?.takeIf { it.isNotEmpty() }
            ?: DEFAULT_APP_NAME
        val relayAppName = relayEndpoint.queryParams["applicationname"]
            ?: config.propertyOrNull("database.inazuma.relayApplicationName")?.getString()?.trim()?.takeIf { it.isNotEmpty() }
            ?: DEFAULT_RELAY_APP_NAME

        return InazumaDatabaseSettings(
            appUrl = appUrl,
            appUser = appUser,
            appPassword = appPassword,
            appApplicationName = appAppName,
            relayUrl = relayUrl,
            relayUser = relayUser,
            relayPassword = relayPassword,
            relayApplicationName = relayAppName,
            localOnly = localOnly,
            appEndpoint = appEndpoint,
            relayEndpoint = relayEndpoint
        )
    }

    internal fun parseJdbcPostgresUrl(url: String, propertyName: String): JdbcEndpoint {
        val trimmed = url.trim()
        if (!trimmed.startsWith("jdbc:postgresql://")) {
            throw IllegalArgumentException("$propertyName doit commencer par jdbc:postgresql://")
        }
        val uri = try {
            URI(trimmed.removePrefix("jdbc:"))
        } catch (_: Exception) {
            throw IllegalArgumentException("$propertyName contient une URL JDBC PostgreSQL invalide.")
        }
        val host = uri.host?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw IllegalArgumentException("$propertyName ne contient pas d'hôte valide.")
        val port = if (uri.port == -1) 5432 else uri.port
        if (port !in 1..65535) {
            throw IllegalArgumentException("$propertyName contient un port invalide.")
        }
        val database = uri.path?.removePrefix("/")?.trim()?.takeIf { it.isNotEmpty() && !it.contains('/') }
            ?: throw IllegalArgumentException("$propertyName doit spécifier un nom de base PostgreSQL.")
        val queryParams = parseQueryParams(uri.rawQuery)
        return JdbcEndpoint(host = host, port = port, database = database, queryParams = queryParams)
    }

    internal fun isTransactionPooler(endpoint: JdbcEndpoint): Boolean {
        val hostLower = endpoint.host.lowercase()
        val poolMode = endpoint.queryParams["poolmode"]?.lowercase()
        if (poolMode == "transaction") return true
        val prepareThresholdZero = endpoint.queryParams["preparethreshold"] == "0"
        val isSupabasePooler = hostLower.endsWith(".pooler.supabase.com") || hostLower.contains("pooler")
        if (endpoint.port == 6543 && (isSupabasePooler || prepareThresholdZero)) return true
        return false
    }

    private fun parseQueryParams(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrBlank()) return emptyMap()
        val result = linkedMapOf<String, String>()
        for (pair in rawQuery.split('&')) {
            if (pair.isBlank()) continue
            val idx = pair.indexOf('=')
            val key = (if (idx >= 0) pair.substring(0, idx) else pair).trim().lowercase()
            val value = if (idx >= 0) pair.substring(idx + 1).trim() else ""
            if (key.isNotEmpty()) {
                result[key] = value
            }
        }
        return result
    }

    private fun parseBooleanFlag(raw: String?, propertyName: String): Boolean {
        if (raw == null || raw.isBlank()) return false
        return when (raw.trim().lowercase()) {
            "true" -> true
            "false" -> false
            else -> throw IllegalArgumentException("$propertyName doit valoir true ou false.")
        }
    }

    private fun requireNonBlankProperty(config: ApplicationConfig, path: String, envHint: String): String {
        val value = config.propertyOrNull(path)?.getString()?.trim()
        if (value.isNullOrEmpty()) {
            throw IllegalStateException("Configuration incomplète : $path ($envHint) est obligatoire.")
        }
        return value
    }

    private fun requireDefinedProperty(config: ApplicationConfig, path: String, envHint: String): String {
        val prop = config.propertyOrNull(path)
            ?: throw IllegalStateException("Configuration incomplète : $path ($envHint) est obligatoire.")
        return prop.getString()
    }

    private fun requireValidUser(config: ApplicationConfig, path: String, envHint: String): String {
        val value = requireNonBlankProperty(config, path, envHint)
        return validateUserValue(value, path)
    }

    private fun validateUserValue(value: String, path: String): String {
        if (value == "postgres." || value.endsWith('.')) {
            throw IllegalStateException("Configuration incomplète : $path est incomplet (identifiant manquant).")
        }
        return value
    }
}

internal fun isLoopbackHost(host: String): Boolean {
    val normalized = host.trim().lowercase().removePrefix("[").removeSuffix("]")
    return normalized == "127.0.0.1" || normalized == "localhost" || normalized == "::1"
}
