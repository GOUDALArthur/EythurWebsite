package com.example.inazuma.service

import io.ktor.server.config.ApplicationConfig
import java.math.BigDecimal
import java.math.RoundingMode

class TechniqueLearningPricing(config: ApplicationConfig) {
    private val baseCost = config.property("base-cost").getString().toInt()
    private val costsByMasteryId = mapOf(
        1L to baseCost,
        2L to calculateCost(config, "uncommon-coefficient"),
        3L to calculateCost(config, "rare-coefficient"),
        4L to calculateCost(config, "epic-coefficient"),
        5L to calculateCost(config, "legendary-coefficient")
    )

    init {
        require(baseCost > 0) { "The technique learning base cost must be positive" }
    }

    fun getTokenCost(masteryId: Long): Int = costsByMasteryId.getValue(masteryId)

    private fun calculateCost(config: ApplicationConfig, coefficientKey: String): Int {
        val coefficient = config.property(coefficientKey).getString().toBigDecimal()
        require(coefficient.signum() > 0) { "$coefficientKey must be positive" }
        return BigDecimal.valueOf(baseCost.toLong()).multiply(coefficient)
            .setScale(0, RoundingMode.CEILING)
            .intValueExact()
    }
}
