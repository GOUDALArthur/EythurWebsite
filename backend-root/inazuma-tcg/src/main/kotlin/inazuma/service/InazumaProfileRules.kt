package com.example.inazuma.service

import io.ktor.server.config.ApplicationConfig

class InazumaProfileRules(config: ApplicationConfig) {
    val initialGold: Long = parseInitialGold(config)

    companion object {
        private const val KEY = "initial-gold"
        private val NON_NEGATIVE_INT = Regex("^[0-9]+$")

        private fun parseInitialGold(config: ApplicationConfig): Long {
            val raw = config.propertyOrNull(KEY)?.getString()?.trim()
                ?: throw IllegalArgumentException("Missing required configuration key: inazuma.profile.$KEY")
            if (raw.isEmpty() || !NON_NEGATIVE_INT.matches(raw)) {
                throw IllegalArgumentException(
                    "Invalid configuration value for inazuma.profile.$KEY: expected non-negative integer"
                )
            }
            return raw.toLongOrNull()
                ?: throw IllegalArgumentException(
                    "Out-of-range configuration value for inazuma.profile.$KEY: exceeds Long.MAX_VALUE"
                )
        }
    }
}
