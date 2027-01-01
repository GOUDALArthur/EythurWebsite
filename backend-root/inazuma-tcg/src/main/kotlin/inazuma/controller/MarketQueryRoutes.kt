package com.example.inazuma.controller

import com.example.inazuma.service.*
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.routing.*

private fun Parameters.positiveOpt(name: String): Long? {
    val raw = get(name) ?: return null
    if (raw.isEmpty()) return null
    return raw.positive()
}

private fun Parameters.positiveList(name: String): Set<Long> {
    val values = getAll(name).orEmpty().flatMap { it.split(',') }.filter { it.isNotEmpty() }
    return values.mapTo(linkedSetOf()) { it.positive() }
}

private fun Parameters.boolFlag(name: String): Boolean {
    val raw = get(name) ?: return false
    return when (raw) {
        "true" -> true
        "false" -> false
        else -> invalid()
    }
}

private fun Parameters.parseTab(): MarketTab {
    val raw = get("tab") ?: MarketTab.MARKET.name
    return MarketTab.entries.firstOrNull { it.name == raw } ?: invalid()
}

private fun Parameters.parseSort(): MarketSort {
    val raw = get("sort") ?: MarketSort.TIME_ASC.name
    return MarketSort.entries.firstOrNull { it.name == raw } ?: invalid()
}

private fun Parameters.parseFilter(): MarketFilter {
    val type = get("type")?.takeIf { it.isNotEmpty() }?.let { raw ->
        MarketType.entries.firstOrNull { it.name == raw } ?: invalid()
    }
    val family = get("family")?.takeIf { it.isNotEmpty() }?.let { raw ->
        MarketFamily.entries.firstOrNull { it.name == raw } ?: invalid()
    }
    val ownership = get("ownership")?.takeIf { it.isNotEmpty() }?.let { raw ->
        MarketOwnership.entries.firstOrNull { it.name == raw } ?: invalid()
    }
    return MarketFilter(
        type = type,
        family = family,
        minPrice = positiveOpt("minPrice"),
        maxPrice = positiveOpt("maxPrice"),
        modelId = positiveOpt("modelId"),
        techniqueCardId = positiveOpt("techniqueCardId"),
        techniqueId = positiveOpt("techniqueId"),
        techniqueTypeIds = positiveList("techniqueTypeIds"),
        teamIds = positiveList("teamIds"),
        positionIds = positiveList("positionIds"),
        elementIds = positiveList("elementIds"),
        rarityIds = positiveList("rarityIds"),
        expansionIds = positiveList("expansionIds"),
        isFoil = boolFlag("isFoil"),
        isPrismatic = boolFlag("isPrismatic"),
        isFullArt = boolFlag("isFullArt"),
        isUpgraded = boolFlag("isUpgraded"),
        isMaxed = boolFlag("isMaxed"),
        ownership = ownership
    )
}

internal fun Route.marketQueryRoutes(query: MarketQueryService) {
    route("/api/inazuma/market") {
        get("balance") {
            call.marketResponse { actor -> query.balance(actor) }
        }
        get("inventory") { call.marketResponse { actor -> query.inventory(actor) } }
        get("catalog") {
            call.marketResponse { actor -> query.catalog(actor) }
        }
        get("alerts") {
            call.marketResponse { actor -> query.alerts(actor) }
        }
        get("ads") {
            call.marketResponse { actor ->
                val params = call.request.queryParameters
                val allowed = setOf(
                    "ids", "tab", "sort", "limit", "cursor", "anchor", "neighbors",
                    "type", "family", "minPrice", "maxPrice", "modelId",
                    "techniqueCardId", "techniqueId", "techniqueTypeIds",
                    "teamIds", "positionIds", "elementIds", "rarityIds", "expansionIds",
                    "isFoil", "isPrismatic", "isFullArt", "isUpgraded", "isMaxed", "ownership"
                )
                if (params.names().any { it !in allowed }) invalid()
                val tab = params.parseTab()
                val sort = params.parseSort()
                val limit = params["limit"]?.let { it.toIntOrNull() ?: invalid() } ?: 24
                val cursor = params["cursor"]?.takeIf { it.isNotEmpty() }
                val anchor = params.positiveOpt("anchor")
                val neighbors = params.positiveList("neighbors").toList()
                val filter = if (tab == MarketTab.MARKET) params.parseFilter() else MarketFilter()
                if (params.contains("ids")) query.recheck(actor, params.positiveList("ids").toList(), filter)
                else query.list(actor, tab, sort, filter, limit, cursor, anchor, neighbors)
            }
        }
        post("ads/{id}/favorite") {
            call.marketResponse { actor ->
                val body = call.body("favorite")
                val target = body.optionalFlag("favorite") ?: invalid()
                query.favorite(actor, body.key(), call.parameters["id"].positive(), target)
            }
        }
    }
}
