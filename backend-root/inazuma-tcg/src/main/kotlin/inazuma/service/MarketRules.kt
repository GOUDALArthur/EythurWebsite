package com.example.inazuma.service

import io.ktor.server.config.ApplicationConfig
import java.time.Duration

internal enum class AdState(val id: Long) {
    SCHEDULED(1), ACTIVE(2), AWAITING_DECISION(3);
    companion object { fun from(id: Long) = entries.single { it.id == id } }
}

internal enum class OfferState(val id: Long) {
    PENDING(1), VALIDATED(2), REJECTED(3), ACCEPTED(4);
    companion object { fun from(id: Long) = entries.single { it.id == id } }
}

internal class MarketRules(private val config: ApplicationConfig) {
    private fun positive(key: String) = config.property(key).getString().toLong().also { require(it > 0) { key } }
    val startLimit = Duration.ofHours(positive("start-hours"))
    val minimum = Duration.ofMinutes(positive("minimum-minutes"))
    val endLimit = Duration.ofHours(positive("end-hours"))
    val decision = Duration.ofHours(positive("decision-hours"))
    val extension = Duration.ofSeconds(positive("extension-seconds"))
    val cooldown = Duration.ofHours(positive("resale-hours"))
    val retention = Duration.ofDays(positive("notice-days"))
    val validity = Duration.ofMinutes(positive("command-minutes"))
    val step = positive("bid-step")
    val percent = positive("bid-percent")
    val lot = Math.toIntExact(positive("lot-limit"))
    val batch = Math.toIntExact(positive("batch"))
    val interval = positive("poll-ms")

    init {
        require(startLimit + minimum <= endLimit && percent <= 100)
        require(extension <= minimum)
        // Reject values that cannot be represented by the millisecond clock.
        listOf(endLimit, decision, cooldown, retention, validity).forEach { it.toMillis() }
    }

    fun nextPrice(price: Long): Long {
        require(price > 0)
        val increment = (price.toBigInteger() * percent.toBigInteger() + 99.toBigInteger()) / 100.toBigInteger()
        return Math.addExact(price, maxOf(step, increment.longValueExact()))
    }
}
