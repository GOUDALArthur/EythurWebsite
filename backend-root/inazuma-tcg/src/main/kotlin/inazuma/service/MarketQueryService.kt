package com.example.inazuma.service

import kotlinx.serialization.json.*
import java.security.SecureRandom
import java.time.Duration
import java.time.Instant
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

internal enum class MarketTab { MARKET, MY_ADS, MY_OFFERS, FAVORITES }

internal enum class MarketSort { TIME_ASC, TIME_DESC, PRICE_ASC, PRICE_DESC, LOT_ASC, LOT_DESC }

internal enum class MarketOwnership { OWNED, MISSING }

internal enum class MarketFamily { PLAYER, TECHNIQUE }

internal data class MarketFilter(
    val type: MarketType? = null,
    val family: MarketFamily? = null,
    val minPrice: Long? = null,
    val maxPrice: Long? = null,
    val modelId: Long? = null,
    val techniqueCardId: Long? = null,
    val techniqueId: Long? = null,
    val techniqueTypeIds: Set<Long> = emptySet(),
    val teamIds: Set<Long> = emptySet(),
    val positionIds: Set<Long> = emptySet(),
    val elementIds: Set<Long> = emptySet(),
    val rarityIds: Set<Long> = emptySet(),
    val expansionIds: Set<Long> = emptySet(),
    val isFoil: Boolean = false,
    val isPrismatic: Boolean = false,
    val isFullArt: Boolean = false,
    val isUpgraded: Boolean = false,
    val isMaxed: Boolean = false,
    val ownership: MarketOwnership? = null
) {
    fun hasPlayerOnlyCriteria(): Boolean =
        modelId != null || teamIds.isNotEmpty() || positionIds.isNotEmpty() ||
            isFoil || isPrismatic || isFullArt || isUpgraded || isMaxed

    fun hasTechniqueOnlyCriteria(): Boolean =
        techniqueCardId != null || techniqueId != null || techniqueTypeIds.isNotEmpty()

    fun hasSharedCardCriteria(): Boolean =
        elementIds.isNotEmpty() || rarityIds.isNotEmpty() || expansionIds.isNotEmpty() || ownership != null

    fun validate() {
        if (minPrice != null && minPrice <= 0) throw MarketConflict("invalid_price")
        if (maxPrice != null && maxPrice <= 0) throw MarketConflict("invalid_price")
        if (minPrice != null && maxPrice != null && minPrice > maxPrice) throw MarketConflict("invalid_price")
        if (type == MarketType.TRADE && (minPrice != null || maxPrice != null)) throw MarketConflict("invalid_price")
        if (modelId != null && modelId <= 0) throw MarketConflict("invalid_request")
        if (techniqueCardId != null && techniqueCardId <= 0) throw MarketConflict("invalid_request")
        if (techniqueId != null && techniqueId <= 0) throw MarketConflict("invalid_request")
        val allIds = teamIds + positionIds + elementIds + rarityIds + expansionIds + techniqueTypeIds
        if (allIds.any { it <= 0 }) throw MarketConflict("invalid_request")
        if (family == MarketFamily.PLAYER && hasTechniqueOnlyCriteria()) throw MarketConflict("invalid_request")
        if (family == MarketFamily.TECHNIQUE && hasPlayerOnlyCriteria()) throw MarketConflict("invalid_request")
    }

    fun hasCardCriteria(): Boolean =
        family != null || hasPlayerOnlyCriteria() || hasTechniqueOnlyCriteria() || hasSharedCardCriteria()

    fun canonical(): String = buildString {
        append("t=").append(type?.name.orEmpty())
        append("|fam=").append(family?.name.orEmpty())
        append("|min=").append(minPrice?.toString().orEmpty())
        append("|max=").append(maxPrice?.toString().orEmpty())
        append("|m=").append(modelId?.toString().orEmpty())
        append("|tc=").append(techniqueCardId?.toString().orEmpty())
        append("|tq=").append(techniqueId?.toString().orEmpty())
        append("|tt=").append(techniqueTypeIds.sorted().joinToString(","))
        append("|tm=").append(teamIds.sorted().joinToString(","))
        append("|po=").append(positionIds.sorted().joinToString(","))
        append("|el=").append(elementIds.sorted().joinToString(","))
        append("|ra=").append(rarityIds.sorted().joinToString(","))
        append("|ex=").append(expansionIds.sorted().joinToString(","))
        append("|f=").append(if (isFoil) 1 else 0)
        append("|p=").append(if (isPrismatic) 1 else 0)
        append("|fa=").append(if (isFullArt) 1 else 0)
        append("|u=").append(if (isUpgraded) 1 else 0)
        append("|mx=").append(if (isMaxed) 1 else 0)
        append("|ow=").append(ownership?.name.orEmpty())
    }
}

internal data class SortKey(val group: Int, val value: java.math.BigDecimal, val id: Long)
internal data class MarketWindow(val ids: List<Long>, val continuation: SortKey?)

internal sealed interface SnapshotLookup {
    data class Found(val window: MarketWindow) : SnapshotLookup
    data object Forbidden : SnapshotLookup
    data object Mismatch : SnapshotLookup
    data object Expired : SnapshotLookup
}

internal class MarketSnapshotStore(
    val ttl: Duration = Duration.ofMinutes(5),
    val maxSnapshots: Int = 512,
    val maxIdsPerSnapshot: Int = 10_000
) {
    private data class Entry(
        val owner: UUID,
        val signature: String,
        val window: MarketWindow,
        val createdAt: Instant,
        val expiresAt: Instant
    )

    private val entries = ConcurrentHashMap<String, Entry>()
    private val random = SecureRandom()

    fun size(): Int = entries.size

    fun clear() = entries.clear()

    @Synchronized
    fun create(owner: UUID, signature: String, window: MarketWindow, now: Instant): String {
        evict(now)
        val raw = ByteArray(16)
        random.nextBytes(raw)
        val token = java.util.HexFormat.of().formatHex(raw)
        require(window.ids.size <= maxIdsPerSnapshot)
        entries[token] = Entry(owner, signature, window, now, now + ttl)
        if (entries.size > maxSnapshots) {
            val victims = entries.entries
                .sortedWith(compareBy<Map.Entry<String, Entry>> { it.value.expiresAt }.thenBy { it.value.createdAt })
                .take(entries.size - maxSnapshots)
            victims.forEach { entries.remove(it.key) }
        }
        return token
    }

    fun resolve(token: String, owner: UUID, signature: String, now: Instant): SnapshotLookup {
        val entry = entries[token] ?: return SnapshotLookup.Expired
        if (now >= entry.expiresAt) {
            entries.remove(token, entry)
            return SnapshotLookup.Expired
        }
        if (entry.owner != owner) return SnapshotLookup.Forbidden
        if (entry.signature != signature) return SnapshotLookup.Mismatch
        return SnapshotLookup.Found(entry.window)
    }

    fun evict(now: Instant) {
        entries.entries.removeIf { now >= it.value.expiresAt }
    }
}

internal class MarketQueryService(
    private val rules: MarketRules,
    private val deadlines: MarketDeadlines,
    private val commands: MarketCommands,
    val snapshots: MarketSnapshotStore = MarketSnapshotStore(),
    private val clock: (() -> Instant)? = null
) {
    private data class AdHead(
        val seller: UUID,
        val state: AdState,
        val window: Window,
        val decision: Instant?,
        val isTrade: Boolean
    ) {
        val due: Instant
            get() = when (state) {
                AdState.SCHEDULED -> window.begin
                AdState.ACTIVE -> window.end
                AdState.AWAITING_DECISION -> checkNotNull(decision)
            }
    }

    private data class DecodedCursor(val token: String, val offset: Int)

    private fun encodeCursor(token: String, offset: Int): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString("$token:$offset".toByteArray(Charsets.UTF_8))

    private fun decodeCursor(cursor: String): DecodedCursor {
        val raw = try {
            String(Base64.getUrlDecoder().decode(cursor), Charsets.UTF_8)
        } catch (_: IllegalArgumentException) {
            throw MarketConflict("invalid_request")
        }
        val parts = raw.split(':')
        if (parts.size != 2 || !parts[0].matches(Regex("[0-9a-f]{32}"))) throw MarketConflict("invalid_request")
        val offset = parts[1].toIntOrNull()?.takeIf { it >= 0 } ?: throw MarketConflict("invalid_request")
        return DecodedCursor(parts[0], offset)
    }

    private fun MarketTx.canAccessDecision(adId: Long, actor: UUID, isTrade: Boolean): Boolean =
        if (isTrade) {
            ids("SELECT id FROM trade_offer WHERE ad_id=? AND user_id=? AND state_id=2 LIMIT 1", adId, actor).isNotEmpty()
        } else {
            ids("""SELECT b.id FROM ad_auction x JOIN bid b ON b.auction_id=x.ad_id AND b.amount=x.current_price
                WHERE x.ad_id=? AND b.user_id=? LIMIT 1""", adId, actor).isNotEmpty()
        }

    fun balance(actor: UUID): JsonObject = marketWrite(clock = clock) {
        val at = now()
        val row = query("SELECT gold, locked_gold, gold - locked_gold FROM user_data WHERE user_id=?", actor) {
            Triple(it.getString(1), it.getString(2), it.getString(3))
        }.singleOrNull() ?: throw MarketConflict("missing_profile")
        buildJsonObject {
            put("gold", row.first)
            put("lockedGold", row.second)
            put("availableGold", row.third)
            put("serverTime", at.toString())
        }
    }

    fun inventory(actor: UUID): JsonObject = marketWrite(clock = clock) {
        val at = now()
        val cards = query("""SELECT id,player_card_id,is_locked,sale_available_at,is_favorite,
            is_foil,is_prismatic,is_full_art,is_upgraded,is_maxed,
            row_number() over(partition by player_card_id order by id)
            FROM user_card WHERE user_id=? ORDER BY player_card_id,id""", actor) { row ->
            buildJsonObject {
                put("cardId", row.getString(1))
                put("modelId", row.getString(2))
                put("locked", row.getBoolean(3))
                put("availableAt", row.getTimestamp(4)?.toInstant()?.toString())
                put("isFavorite", row.getBoolean(5))
                put("isFoil", row.getBoolean(6))
                put("isPrismatic", row.getBoolean(7))
                put("isFullArt", row.getBoolean(8))
                put("isUpgraded", row.getBoolean(9))
                put("isMaxed", row.getBoolean(10))
                put("instanceNumber", row.getInt(11))
            }
        }
        val nextAvailable = query(
            """SELECT d.card_id, min(d.expires_at)
               FROM technique_delay d
               WHERE d.user_id=? AND d.expires_at>?
                 AND d.remaining > coalesce((SELECT sum(a.quantity) FROM technique_allocation a WHERE a.delay_id=d.id), 0)
               GROUP BY d.card_id""",
            actor, at
        ) { it.getLong(1) to it.getTimestamp(2).toInstant().toString() }.toMap()
        val techniques = query(
            """SELECT s.model, tc.technique_id, tc.rarity_id, tc.image_url, tc.is_available,
                      s.obtained, s.held, s.bound, s.consumed, s.reserved, s.delayed, s.allocated
               FROM technique_stock(?, ?) s
               JOIN technique_card tc ON tc.id = s.model
               ORDER BY s.model""",
            actor, at
        ) { row ->
            val modelId = row.getLong(1)
            val held = row.getInt(7)
            val bound = row.getInt(8)
            val reserved = row.getInt(10)
            val delayed = row.getInt(11)
            val allocated = row.getInt(12)
            val learnable = held - reserved
            val tradable = learnable - bound
            val publishable = tradable - (delayed - allocated)
            buildJsonObject {
                put("techniqueCardId", modelId.toString())
                put("techniqueId", row.getLong(2).toString())
                put("rarityId", (row.getObject(3) as Number?)?.toLong()?.toString())
                put("imageUrl", row.getString(4))
                put("isAvailable", row.getBoolean(5))
                put("quantityObtained", row.getInt(6))
                put("quantityHeld", held)
                put("quantityBound", bound)
                put("quantityConsumed", row.getInt(9))
                put("quantityReserved", reserved)
                put("quantityLearnable", learnable)
                put("quantityTradable", tradable)
                put("quantityPublishable", publishable)
                put("nextAvailableAt", nextAvailable[modelId])
            }
        }
        buildJsonObject {
            put("lot", rules.lot)
            put("serverTime", at.toString())
            put("cards", JsonArray(cards))
            put("techniques", JsonArray(techniques))
        }
    }

    fun catalog(actor: UUID): JsonObject = marketWrite(clock = clock) {
        val teamsByCard = query("SELECT id_card, id_team, team_order FROM card_team ORDER BY id_card, team_order NULLS LAST, id_team") {
            Triple(it.getLong(1), it.getLong(2), it.getObject(3)?.let { o -> (o as Number).toInt() })
        }.groupBy({ it.first }, { it.second to it.third })

        val techsByCard = query("SELECT card_id, technique_id FROM playercard_technique ORDER BY card_id, technique_id") {
            it.getLong(1) to it.getLong(2)
        }.groupBy({ it.first }, { it.second })

        val models = query("""SELECT id, title, strike, attack, defense, speed, physical, agility,
            image_url, is_available, can_be_full_art, player_id, rarity_id, expansion_id
            FROM player_card ORDER BY id""") { row ->
            val id = row.getLong(1)
            val strike = row.getInt(3)
            val attack = row.getInt(4)
            val defense = row.getInt(5)
            val speed = row.getInt(6)
            val physical = row.getInt(7)
            val agility = row.getInt(8)
            val rarityObj = row.getObject(13)
            buildJsonObject {
                put("id", id.toString())
                put("title", row.getString(2))
                put("general", (strike + attack + defense + speed + physical + agility) / 6)
                put("strike", strike)
                put("attack", attack)
                put("defense", defense)
                put("speed", speed)
                put("physical", physical)
                put("agility", agility)
                put("imageUrl", row.getString(9))
                put("isAvailable", row.getBoolean(10))
                put("canBeFullArt", row.getBoolean(11))
                put("playerId", row.getLong(12).toString())
                put("rarityId", rarityObj?.let { (it as Number).toLong().toString() })
                put("expansionId", row.getLong(14).toString())
                putJsonArray("teams") {
                    teamsByCard[id].orEmpty().forEach { (teamId, order) ->
                        addJsonObject {
                            put("teamId", teamId.toString())
                            put("teamOrder", order)
                        }
                    }
                }
                putJsonArray("techniquesIds") {
                    techsByCard[id].orEmpty().forEach { add(it.toString()) }
                }
            }
        }

        val techniqueModels = query(
            """SELECT tc.id, tc.technique_id, t.name, tc.image_url, tc.is_available,
                      tc.rarity_id, tc.expansion_id, t.element_id, t.type_id, t.power, t.mastery_id
               FROM technique_card tc
               JOIN technique t ON t.id = tc.technique_id
               ORDER BY tc.id"""
        ) { row ->
            buildJsonObject {
                put("id", row.getLong(1).toString())
                put("techniqueId", row.getLong(2).toString())
                put("name", row.getString(3))
                put("imageUrl", row.getString(4))
                put("isAvailable", row.getBoolean(5))
                put("rarityId", (row.getObject(6) as Number?)?.toLong()?.toString())
                put("expansionId", (row.getObject(7) as Number?)?.toLong()?.toString())
                put("elementId", (row.getObject(8) as Number?)?.toLong()?.toString())
                put("typeId", (row.getObject(9) as Number?)?.toLong()?.toString())
                put("power", (row.getObject(10) as Number?)?.toInt())
                put("masteryId", (row.getObject(11) as Number?)?.toLong()?.toString())
            }
        }

        val expansions = query("SELECT id, name FROM expansion ORDER BY name, id") {
            buildJsonObject {
                put("id", it.getLong(1).toString())
                put("name", it.getString(2))
            }
        }

        val owned = ids("SELECT DISTINCT player_card_id FROM user_card WHERE user_id=? ORDER BY player_card_id", actor)
        val ownedTechs = ids("SELECT card_id FROM inventory_technique WHERE user_id=? AND quantity_held>0 ORDER BY card_id", actor)
        val discoveredTechs = ids("SELECT card_id FROM inventory_technique WHERE user_id=? AND quantity_obtained>0 ORDER BY card_id", actor)
        buildJsonObject {
            put("models", JsonArray(models))
            put("techniqueModels", JsonArray(techniqueModels))
            put("expansions", JsonArray(expansions))
            putJsonArray("ownedModelIds") { owned.forEach { add(it.toString()) } }
            putJsonArray("ownedTechniqueCardIds") { ownedTechs.forEach { add(it.toString()) } }
            putJsonArray("discoveredTechniqueCardIds") { discoveredTechs.forEach { add(it.toString()) } }
        }
    }

    fun favorite(actor: UUID, key: UUID, adId: Long, target: Boolean): JsonObject {
        val normalized = buildJsonObject {
            put("adId", adId.toString())
            put("favorite", target)
        }
        repeat(3) {
            try {
                return deadlines.guarded {
                    commands.execute(actor, key, "market.favorite", normalized) {
                        val head = query("""SELECT a.user_id, a.state_id, a.begin_at, a.end_at, a.decision_at,
                            EXISTS(SELECT FROM ad_trade WHERE ad_id=a.id)
                            FROM ad a WHERE a.id=? FOR SHARE OF a""", adId) {
                            AdHead(it.getObject(1, UUID::class.java), AdState.from(it.getLong(2)),
                                Window(it.getTimestamp(3).toInstant(), it.getTimestamp(4).toInstant()),
                                it.getTimestamp(5)?.toInstant(), it.getBoolean(6))
                        }.singleOrNull() ?: throw MarketConflict("missing_ad")
                        val at = now()
                        if (at >= head.due) throw MarketDeadlines.Due(adId)
                        if (head.seller == actor) throw MarketConflict("forbidden")
                        if (head.state == AdState.AWAITING_DECISION && !canAccessDecision(adId, actor, head.isTrade)) {
                            throw MarketConflict("missing_ad")
                        }
                        if (target) {
                            ids("INSERT INTO favorite_ad(user_id, ad_id) VALUES(?, ?) ON CONFLICT DO NOTHING RETURNING ad_id", actor, adId)
                        } else {
                            ids("DELETE FROM favorite_ad WHERE user_id=? AND ad_id=? RETURNING ad_id", actor, adId)
                        }
                    }
                }
            } catch (e: MarketConflict) {
                if (e.code != "phase_changed") throw e
            }
        }
        throw MarketConflict("phase_changed")
    }

    private fun liveCteSql(decisionSecs: Long): String = """
        WITH live AS (
          SELECT
            a.id,
            a.user_id,
            a.version,
            a.begin_at,
            a.end_at,
            CASE
              WHEN a.state_id = 3 THEN 3
              WHEN a.state_id = 2 AND a.end_at > ? THEN 2
              WHEN a.state_id = 1 AND a.begin_at > ? THEN 1
              WHEN a.state_id = 1 AND a.begin_at <= ? AND a.end_at > ? THEN 2
              WHEN a.state_id = 2 AND a.end_at <= ?
                   AND ? < a.end_at + LEAST(INTERVAL '$decisionSecs seconds', a.end_at - a.begin_at)
                   AND (
                     (x.ad_id IS NOT NULL AND x.current_price IS NOT NULL AND x.current_price < x.reserve_price AND NOT x.auto_reject)
                     OR (t.ad_id IS NOT NULL AND (SELECT count(*) FROM trade_offer to2 WHERE to2.ad_id = a.id AND to2.state_id = 2) >= 2)
                   ) THEN 3
              ELSE 0
            END AS eff_state,
            CASE
              WHEN a.state_id = 3 THEN a.decision_at
              WHEN a.state_id = 2 AND a.end_at <= ? THEN a.end_at + LEAST(INTERVAL '$decisionSecs seconds', a.end_at - a.begin_at)
              ELSE NULL
            END AS eff_decision_at,
            (x.ad_id IS NOT NULL) AS is_auction,
            COALESCE(x.current_price, x.starting_price) AS display_price,
            x.current_price,
            (SELECT b.user_id FROM bid b WHERE b.auction_id = x.ad_id AND b.amount = x.current_price) AS leader_id
          FROM ad a
          LEFT JOIN ad_auction x ON x.ad_id = a.id
          LEFT JOIN ad_trade t ON t.ad_id = a.id
          WHERE (a.state_id = 3 AND a.decision_at > ?)
             OR (a.state_id = 2 AND a.end_at > ?)
             OR (a.state_id = 1 AND a.end_at > ?)
             OR (a.state_id = 2 AND a.end_at <= ? AND ? < a.end_at + LEAST(INTERVAL '$decisionSecs seconds', a.end_at - a.begin_at))
        )
    """.trimIndent()

    private fun liveCteArgs(at: Instant): List<Any?> = List(12) { at }

    private fun accessibleClause(alias: String = "live"): String = """
        ($alias.eff_state IN (1, 2) OR (
          $alias.eff_state = 3 AND (
            $alias.user_id = ?
            OR ($alias.is_auction AND $alias.leader_id = ?)
            OR (NOT $alias.is_auction AND EXISTS(SELECT 1 FROM trade_offer o_acc WHERE o_acc.ad_id = $alias.id AND o_acc.user_id = ? AND o_acc.state_id = 2))
          )
        ))
    """.trimIndent()

    fun alerts(actor: UUID): JsonObject = marketWrite(clock = clock) {
        val at = now()
        val cte = liveCteSql(rules.decision.seconds)
        val baseArgs = liveCteArgs(at)

        val sellerIds = ids(
            """$cte
            SELECT live.id FROM live
            WHERE live.eff_state > 0 AND live.user_id = ?
              AND (
                live.eff_state = 3
                OR (live.eff_state = 2 AND NOT live.is_auction
                    AND EXISTS(SELECT 1 FROM trade_offer o WHERE o.ad_id = live.id AND o.state_id = 1))
              )
            ORDER BY live.id""",
            *(baseArgs + listOf(actor)).toTypedArray()
        )

        val eventsByAd = linkedMapOf<Long, MutableList<String>>()

        // Auction participant events (outbid in ACTIVE, decision in AWAITING_DECISION)
        query(
            """$cte
            SELECT live.id, live.eff_state, live.leader_id = ?,
                   (SELECT max(b.amount) FROM bid b WHERE b.auction_id = live.id AND b.user_id = ?)
            FROM live
            WHERE live.eff_state IN (2, 3) AND live.is_auction AND live.user_id <> ?
              AND ${accessibleClause("live")}
              AND EXISTS(SELECT 1 FROM bid b WHERE b.auction_id = live.id AND b.user_id = ?)
            ORDER BY live.id""",
            *(baseArgs + listOf(actor, actor, actor, actor, actor, actor, actor)).toTypedArray()
        ) { row ->
            val adId = row.getLong(1)
            val effState = row.getInt(2)
            val isLeader = row.getBoolean(3)
            val myMax = row.getObject(4)?.let { (it as Number).toLong() }
            if (effState == 2 && !isLeader && myMax != null) {
                eventsByAd.getOrPut(adId) { mutableListOf() }.add("ad:$adId:outbid:$myMax")
            } else if (effState == 3 && isLeader) {
                eventsByAd.getOrPut(adId) { mutableListOf() }.add("ad:$adId:decision")
            }
            Unit
        }

        // Trade participant events (VALIDATED/REJECTED offers + decision for validated authors)
        query(
            """$cte
            SELECT live.id, live.eff_state, o.id, o.state_id
            FROM live
            JOIN trade_offer o ON o.ad_id = live.id AND o.user_id = ?
            WHERE live.eff_state IN (2, 3) AND NOT live.is_auction AND live.user_id <> ?
              AND ${accessibleClause("live")}
              AND o.state_id IN (2, 3)
            ORDER BY live.id, o.id""",
            *(baseArgs + listOf(actor, actor, actor, actor, actor)).toTypedArray()
        ) { row ->
            val adId = row.getLong(1)
            val effState = row.getInt(2)
            val offerId = row.getLong(3)
            val offerState = OfferState.from(row.getLong(4))
            val list = eventsByAd.getOrPut(adId) { mutableListOf() }
            list.add("ad:$adId:offer:$offerId:${offerState.name}")
            if (effState == 3 && offerState == OfferState.VALIDATED) {
                val decKey = "ad:$adId:decision"
                if (decKey !in list) list.add(decKey)
            }
        }

        val hasPendingNotices = ids(
            "SELECT id FROM market_notification WHERE user_id=? AND created_at>? LIMIT 1",
            actor, at - rules.retention
        ).isNotEmpty()

        buildJsonObject {
            put("serverTime", at.toString())
            putJsonArray("sellerAdIds") { sellerIds.forEach { add(it.toString()) } }
            putJsonArray("participantEvents") {
                eventsByAd.forEach { (adId, keys) ->
                    addJsonObject {
                        put("adId", adId.toString())
                        putJsonArray("keys") { keys.forEach { add(it) } }
                    }
                }
            }
            put("hasPendingNotices", hasPendingNotices)
        }
    }

    private fun MarketTx.queryOrderedIds(
        actor: UUID,
        tab: MarketTab,
        sort: MarketSort,
        filter: MarketFilter,
        at: Instant,
        after: SortKey? = null,
        restrict: List<Long>? = null
    ): MarketWindow {
        val cte = liveCteSql(rules.decision.seconds)
        val args = mutableListOf<Any?>()
        args.addAll(liveCteArgs(at))

        val where = mutableListOf<String>()
        when (tab) {
            MarketTab.MARKET -> {
                where.add("live.eff_state IN (1, 2)")
            }
            MarketTab.MY_ADS -> {
                where.add("live.eff_state > 0")
                where.add("live.user_id = ?")
                args.add(actor)
            }
            MarketTab.MY_OFFERS -> {
                where.add("live.eff_state > 0")
                where.add("live.user_id <> ?")
                args.add(actor)
                where.add(accessibleClause("live"))
                args.addAll(listOf(actor, actor, actor))
                where.add("""(
                    (live.is_auction AND EXISTS(SELECT 1 FROM bid b WHERE b.auction_id = live.id AND b.user_id = ?))
                    OR (NOT live.is_auction AND EXISTS(SELECT 1 FROM trade_offer o WHERE o.ad_id = live.id AND o.user_id = ?))
                )""")
                args.addAll(listOf(actor, actor))
            }
            MarketTab.FAVORITES -> {
                where.add("live.eff_state > 0")
                where.add("live.user_id <> ?")
                args.add(actor)
                where.add(accessibleClause("live"))
                args.addAll(listOf(actor, actor, actor))
                where.add("EXISTS(SELECT 1 FROM favorite_ad f WHERE f.user_id = ? AND f.ad_id = live.id)")
                args.add(actor)
            }
        }

        if (tab == MarketTab.MARKET) {
            when (filter.type) {
                MarketType.AUCTION -> where += "live.is_auction"
                MarketType.TRADE -> where += "NOT live.is_auction"
                null -> Unit
            }
            if (filter.minPrice != null) {
                where += "live.is_auction AND live.display_price >= ?"
                args += filter.minPrice
            }
            if (filter.maxPrice != null) {
                where += "live.is_auction AND live.display_price <= ?"
                args += filter.maxPrice
            }
            if (filter.hasCardCriteria()) {
                val playerOnly = filter.hasPlayerOnlyCriteria()
                val techOnly = filter.hasTechniqueOnlyCriteria()
                if (playerOnly && techOnly) {
                    where += "FALSE"
                } else {
                    fun buildPlayerMatch(): Pair<String, List<Any?>> {
                        val cardWhere = mutableListOf("s.ad_id = live.id")
                        val pArgs = mutableListOf<Any?>()
                        if (filter.modelId != null) {
                            cardWhere += "uc.player_card_id = ?"
                            pArgs += filter.modelId
                        }
                        if (filter.teamIds.isNotEmpty()) {
                            cardWhere += "EXISTS(SELECT 1 FROM card_team ct WHERE ct.id_card = pc.id AND ct.id_team IN (${filter.teamIds.sorted().joinToString()}))"
                        }
                        if (filter.positionIds.isNotEmpty()) {
                            val pos = filter.positionIds.sorted().joinToString()
                            cardWhere += "(pv.position_id IN ($pos) OR pv.second_position_id IN ($pos))"
                        }
                        if (filter.elementIds.isNotEmpty()) {
                            cardWhere += "p.element_id IN (${filter.elementIds.sorted().joinToString()})"
                        }
                        if (filter.rarityIds.isNotEmpty()) {
                            cardWhere += "pc.rarity_id IN (${filter.rarityIds.sorted().joinToString()})"
                        }
                        if (filter.expansionIds.isNotEmpty()) {
                            cardWhere += "pc.expansion_id IN (${filter.expansionIds.sorted().joinToString()})"
                        }
                        if (filter.isFoil) cardWhere += "uc.is_foil"
                        if (filter.isPrismatic) cardWhere += "uc.is_prismatic"
                        if (filter.isFullArt) cardWhere += "uc.is_full_art"
                        if (filter.isUpgraded) cardWhere += "(uc.is_upgraded OR uc.is_maxed)"
                        if (filter.isMaxed) cardWhere += "uc.is_maxed"
                        when (filter.ownership) {
                            MarketOwnership.OWNED -> {
                                cardWhere += "EXISTS(SELECT 1 FROM user_card own WHERE own.user_id = ? AND own.player_card_id = uc.player_card_id)"
                                pArgs += actor
                            }
                            MarketOwnership.MISSING -> {
                                cardWhere += "NOT EXISTS(SELECT 1 FROM user_card own WHERE own.user_id = ? AND own.player_card_id = uc.player_card_id)"
                                pArgs += actor
                            }
                            null -> Unit
                        }
                        val sql = """EXISTS(
                            SELECT 1 FROM to_sell s
                            JOIN user_card uc ON uc.id = s.user_card_id
                            JOIN player_card pc ON pc.id = uc.player_card_id
                            JOIN player_variant pv ON pv.id = pc.player_id
                            JOIN player p ON p.id = pv.player_id
                            WHERE ${cardWhere.joinToString(" AND ")}
                        )"""
                        return sql to pArgs
                    }

                    fun buildTechMatch(): Pair<String, List<Any?>> {
                        val techWhere = mutableListOf("st.ad_id = live.id")
                        val tArgs = mutableListOf<Any?>()
                        if (filter.techniqueCardId != null) {
                            techWhere += "st.technique_card_id = ?"
                            tArgs += filter.techniqueCardId
                        }
                        if (filter.techniqueId != null) {
                            techWhere += "tc.technique_id = ?"
                            tArgs += filter.techniqueId
                        }
                        if (filter.techniqueTypeIds.isNotEmpty()) {
                            techWhere += "t.type_id IN (${filter.techniqueTypeIds.sorted().joinToString()})"
                        }
                        if (filter.elementIds.isNotEmpty()) {
                            techWhere += "t.element_id IN (${filter.elementIds.sorted().joinToString()})"
                        }
                        if (filter.rarityIds.isNotEmpty()) {
                            techWhere += "tc.rarity_id IN (${filter.rarityIds.sorted().joinToString()})"
                        }
                        if (filter.expansionIds.isNotEmpty()) {
                            techWhere += "tc.expansion_id IN (${filter.expansionIds.sorted().joinToString()})"
                        }
                        when (filter.ownership) {
                            MarketOwnership.OWNED -> {
                                techWhere += "EXISTS(SELECT 1 FROM inventory_technique own WHERE own.user_id = ? AND own.card_id = st.technique_card_id AND own.quantity_held > 0)"
                                tArgs += actor
                            }
                            MarketOwnership.MISSING -> {
                                techWhere += "NOT EXISTS(SELECT 1 FROM inventory_technique own WHERE own.user_id = ? AND own.card_id = st.technique_card_id AND own.quantity_held > 0)"
                                tArgs += actor
                            }
                            null -> Unit
                        }
                        val sql = """EXISTS(
                            SELECT 1 FROM to_sell_technique st
                            JOIN technique_card tc ON tc.id = st.technique_card_id
                            JOIN technique t ON t.id = tc.technique_id
                            WHERE ${techWhere.joinToString(" AND ")}
                        )"""
                        return sql to tArgs
                    }

                    when {
                        filter.family == MarketFamily.PLAYER || playerOnly -> {
                            val (sql, pArgs) = buildPlayerMatch()
                            where += sql
                            args.addAll(pArgs)
                        }
                        filter.family == MarketFamily.TECHNIQUE || techOnly -> {
                            val (sql, tArgs) = buildTechMatch()
                            where += sql
                            args.addAll(tArgs)
                        }
                        else -> {
                            val (pSql, pArgs) = buildPlayerMatch()
                            val (tSql, tArgs) = buildTechMatch()
                            where += "($pSql OR $tSql)"
                            args.addAll(pArgs)
                            args.addAll(tArgs)
                        }
                    }
                }
            }
        }

        val predicate = where.joinToString(" AND ")
        if (restrict != null) {
            val sql = "$cte SELECT live.id FROM live WHERE live.id IN (${restrict.joinToString()}) AND $predicate"
            return MarketWindow(ids(sql, *args.toTypedArray()), null)
        }
        // Normalize descending components only. The scheduled/null group always sorts last.
        val (group, value) = when (sort) {
            MarketSort.TIME_ASC, MarketSort.TIME_DESC ->
                "CASE WHEN live.eff_state = 1 THEN 1 ELSE 0 END" to
                    "extract(epoch from CASE live.eff_state WHEN 1 THEN live.begin_at WHEN 2 THEN live.end_at ELSE live.eff_decision_at END)"
            MarketSort.PRICE_ASC, MarketSort.PRICE_DESC ->
                "(live.display_price IS NULL)::int" to "coalesce(live.display_price,0)"
            MarketSort.LOT_ASC, MarketSort.LOT_DESC ->
                "0" to "((SELECT count(*) FROM to_sell sc WHERE sc.ad_id = live.id) + (SELECT coalesce(sum(st.quantity), 0) FROM to_sell_technique st WHERE st.ad_id = live.id))"
        }
        val sign = if (sort.name.endsWith("_DESC")) "-" else ""
        val boundary = if (after == null) "" else {
            args.addAll(listOf(after.group, after.value, after.id))
            "WHERE (grp, val, tie) > (?, ?, ?)"
        }
        val cap = snapshots.maxIdsPerSnapshot
        val sql = """$cte SELECT * FROM (
            SELECT live.id, $group AS grp, $sign($value) AS val, ${sign}live.id AS tie
            FROM live WHERE $predicate
        ) ranked $boundary ORDER BY grp, val, tie LIMIT ${cap + 1}"""
        val rows = query(sql, *args.toTypedArray()) {
            it.getLong(1) to SortKey(it.getInt(2), it.getBigDecimal(3), it.getLong(4))
        }
        return MarketWindow(rows.take(cap).map { it.first }, if (rows.size > cap) rows[cap - 1].second else null)
    }

    private fun MarketTx.hydrateSummaries(
        actor: UUID,
        tab: MarketTab?,
        candidateIds: List<Long>,
        at: Instant
    ): Map<Long, JsonObject> {
        if (candidateIds.isEmpty()) return emptyMap()
        val idList = candidateIds.joinToString()
        val cte = liveCteSql(rules.decision.seconds)
        val args = mutableListOf<Any?>()
        args.addAll(liveCteArgs(at))

        val tabGuard = when (tab) {
            null -> accessibleClause()
            MarketTab.MARKET -> "live.eff_state IN (1, 2)"
            MarketTab.MY_ADS -> "live.eff_state > 0 AND live.user_id = ?"
            MarketTab.MY_OFFERS -> """live.eff_state > 0 AND live.user_id <> ? AND ${accessibleClause("live")}
                AND ((live.is_auction AND EXISTS(SELECT 1 FROM bid b WHERE b.auction_id = live.id AND b.user_id = ?))
                  OR (NOT live.is_auction AND EXISTS(SELECT 1 FROM trade_offer o WHERE o.ad_id = live.id AND o.user_id = ?)))"""
            MarketTab.FAVORITES -> "live.eff_state > 0 AND live.user_id <> ? AND ${accessibleClause("live")} AND EXISTS(SELECT 1 FROM favorite_ad f WHERE f.user_id = ? AND f.ad_id = live.id)"
        }

        val headerArgs = mutableListOf<Any?>()
        headerArgs.addAll(args)
        headerArgs.addAll(listOf(
            actor, // is_mine
            actor, // is_favorite
            actor, // ineligible_by_history
            actor, // is_leader
            actor  // my_max_bid
        ))
        when (tab) {
            null -> headerArgs.addAll(listOf(actor, actor, actor))
            MarketTab.MARKET -> Unit
            MarketTab.MY_ADS -> headerArgs.add(actor)
            MarketTab.MY_OFFERS -> headerArgs.addAll(listOf(actor, actor, actor, actor, actor, actor))
            MarketTab.FAVORITES -> headerArgs.addAll(listOf(actor, actor, actor, actor, actor))
        }

        data class Row(
            val id: Long,
            val version: Long,
            val isAuction: Boolean,
            val effState: AdState,
            val beginAt: Instant,
            val endAt: Instant,
            val decisionAt: Instant?,
            val isMine: Boolean,
            val isFavorite: Boolean,
            val ineligibleByHistory: Boolean,
            val displayPrice: String?,
            val cardCount: Int,
            val sellerPendingOffers: Boolean,
            val isLeader: Boolean,
            val myMaxBid: Long?
        )

        val headers = query(
            """$cte
            SELECT
              live.id,
              live.version,
              live.is_auction,
              live.eff_state,
              live.begin_at,
              live.end_at,
              live.eff_decision_at,
              (live.user_id = ?) AS is_mine,
              EXISTS(SELECT 1 FROM favorite_ad f WHERE f.user_id = ? AND f.ad_id = live.id) AS is_fav,
              EXISTS(SELECT 1 FROM to_sell s JOIN user_card_owner o ON o.user_card_id = s.user_card_id WHERE s.ad_id = live.id AND o.user_id = ?) AS prev_owner,
              live.display_price,
              ((SELECT count(*) FROM to_sell s WHERE s.ad_id = live.id)
               + (SELECT coalesce(sum(st.quantity), 0) FROM to_sell_technique st WHERE st.ad_id = live.id)) AS card_count,
              (NOT live.is_auction AND EXISTS(SELECT 1 FROM trade_offer o WHERE o.ad_id = live.id AND o.state_id = 1)) AS has_pending,
              (live.leader_id = ?) AS is_leader,
              (SELECT max(b.amount) FROM bid b WHERE b.auction_id = live.id AND b.user_id = ?) AS my_max_bid
            FROM live
            WHERE live.id IN ($idList) AND $tabGuard""",
            *headerArgs.toTypedArray()
        ) { row ->
            val isMine = row.getBoolean(8)
            val prevOwner = row.getBoolean(10)
            Row(
                id = row.getLong(1),
                version = row.getLong(2),
                isAuction = row.getBoolean(3),
                effState = AdState.from(row.getLong(4)),
                beginAt = row.getTimestamp(5).toInstant(),
                endAt = row.getTimestamp(6).toInstant(),
                decisionAt = row.getTimestamp(7)?.toInstant(),
                isMine = isMine,
                isFavorite = !isMine && row.getBoolean(9),
                ineligibleByHistory = !isMine && prevOwner,
                displayPrice = row.getString(11),
                cardCount = row.getInt(12),
                sellerPendingOffers = row.getBoolean(13),
                isLeader = row.getBoolean(14),
                myMaxBid = row.getObject(15)?.let { (it as Number).toLong() }
            )
        }

        if (headers.isEmpty()) return emptyMap()
        val liveIds = headers.map { it.id }.joinToString()

        // Top 3 preview cards per ad across BOTH families ordered by rarity.rank DESC NULLS LAST, fullArt, foil, prismatic, family, modelId, tieId
        val previewsByAd = query(
            """SELECT ad_id, family, model_id, technique_id, quantity, is_foil, is_prismatic, is_full_art, is_upgraded, is_maxed
            FROM (
              SELECT
                ad_id, family, model_id, technique_id, quantity,
                is_foil, is_prismatic, is_full_art, is_upgraded, is_maxed,
                ROW_NUMBER() OVER (
                  PARTITION BY ad_id
                  ORDER BY rank DESC NULLS LAST, is_full_art DESC, is_foil DESC, is_prismatic DESC, family ASC, model_id ASC, tie_id ASC
                ) AS rn
              FROM (
                SELECT
                  s.ad_id,
                  'PLAYER'::text AS family,
                  uc.player_card_id AS model_id,
                  NULL::bigint AS technique_id,
                  1::integer AS quantity,
                  r.rank,
                  uc.is_foil,
                  uc.is_prismatic,
                  uc.is_full_art,
                  uc.is_upgraded,
                  uc.is_maxed,
                  uc.id AS tie_id
                FROM to_sell s
                JOIN user_card uc ON uc.id = s.user_card_id
                JOIN player_card pc ON pc.id = uc.player_card_id
                LEFT JOIN card_rarity r ON r.id = pc.rarity_id
                WHERE s.ad_id IN ($liveIds)
                UNION ALL
                SELECT
                  st.ad_id,
                  'TECHNIQUE'::text AS family,
                  st.technique_card_id AS model_id,
                  tc.technique_id AS technique_id,
                  st.quantity AS quantity,
                  r.rank,
                  false AS is_foil,
                  false AS is_prismatic,
                  false AS is_full_art,
                  false AS is_upgraded,
                  false AS is_maxed,
                  st.technique_card_id AS tie_id
                FROM to_sell_technique st
                JOIN technique_card tc ON tc.id = st.technique_card_id
                LEFT JOIN card_rarity r ON r.id = tc.rarity_id
                WHERE st.ad_id IN ($liveIds)
              ) combined
            ) ranked
            WHERE rn <= 3
            ORDER BY ad_id, rn"""
        ) { row ->
            val family = row.getString(2)
            row.getLong(1) to if (family == "PLAYER") {
                buildJsonObject {
                    put("modelId", row.getLong(3).toString())
                    put("isFoil", row.getBoolean(6))
                    put("isPrismatic", row.getBoolean(7))
                    put("isFullArt", row.getBoolean(8))
                    put("isUpgraded", row.getBoolean(9))
                    put("isMaxed", row.getBoolean(10))
                }
            } else {
                buildJsonObject {
                    put("family", "TECHNIQUE")
                    put("techniqueCardId", row.getLong(3).toString())
                    put("techniqueId", row.getLong(4).toString())
                    put("quantity", row.getInt(5).toString())
                }
            }
        }.groupBy({ it.first }, { it.second })

        // Trade wishes in one batch query for all trade ads on the page (both families)
        val tradeIds = headers.filter { !it.isAuction }.map { it.id }
        val wishesByAd = if (tradeIds.isEmpty()) emptyMap() else query(
            """SELECT ad_id, player_card_id, quantity, is_foil, is_prismatic, is_full_art, is_upgraded, is_maxed
            FROM trade_wish WHERE ad_id IN (${tradeIds.joinToString()}) ORDER BY ad_id, id"""
        ) { row ->
            row.getLong(1) to Wish(
                row.getLong(2), row.getLong(3), row.getBoolean(4), row.getBoolean(5),
                row.getBoolean(6), row.getBoolean(7), row.getBoolean(8)
            ).json()
        }.groupBy({ it.first }, { it.second })

        val techWishesByAd = if (tradeIds.isEmpty()) emptyMap() else query(
            """SELECT ad_id, technique_card_id, quantity
            FROM trade_wish_technique WHERE ad_id IN (${tradeIds.joinToString()}) ORDER BY ad_id, technique_card_id"""
        ) { row ->
            row.getLong(1) to TechniqueWish(row.getLong(2), row.getLong(3)).json()
        }.groupBy({ it.first }, { it.second })

        // Participant trade offer states for non-mine trades on the page
        val foreignTradeIds = headers.filter { !it.isAuction && !it.isMine }.map { it.id }
        val tradeOffersByAd = if (foreignTradeIds.isEmpty()) emptyMap() else query(
            """SELECT ad_id, id, state_id FROM trade_offer
            WHERE ad_id IN (${foreignTradeIds.joinToString()}) AND user_id = ? AND state_id IN (2, 3)
            ORDER BY ad_id, id""",
            actor
        ) { row ->
            row.getLong(1) to (row.getLong(2) to OfferState.from(row.getLong(3)))
        }.groupBy({ it.first }, { it.second })

        return headers.associate { h ->
            val sellerAction = h.isMine && (
                h.effState == AdState.AWAITING_DECISION ||
                    (h.effState == AdState.ACTIVE && h.sellerPendingOffers)
                )
            val alertKeys = mutableListOf<String>()
            if (!h.isMine) {
                if (h.isAuction) {
                    if (h.effState == AdState.ACTIVE && !h.isLeader && h.myMaxBid != null) {
                        alertKeys.add("ad:${h.id}:outbid:${h.myMaxBid}")
                    } else if (h.effState == AdState.AWAITING_DECISION && h.isLeader) {
                        alertKeys.add("ad:${h.id}:decision")
                    }
                } else {
                    val myOffers = tradeOffersByAd[h.id].orEmpty()
                    for ((offerId, offerState) in myOffers) {
                        alertKeys.add("ad:${h.id}:offer:$offerId:${offerState.name}")
                    }
                    if (h.effState == AdState.AWAITING_DECISION && myOffers.any { it.second == OfferState.VALIDATED }) {
                        alertKeys.add("ad:${h.id}:decision")
                    }
                }
            }
            val wishes = if (h.isAuction) emptyList() else wishesByAd[h.id].orEmpty()
            val techWishes = if (h.isAuction) emptyList() else techWishesByAd[h.id].orEmpty()
            h.id to buildJsonObject {
                put("id", h.id.toString())
                put("version", h.version.toString())
                put("type", if (h.isAuction) MarketType.AUCTION.name else MarketType.TRADE.name)
                put("state", h.effState.name)
                put("beginAt", h.beginAt.toString())
                put("endAt", h.endAt.toString())
                h.decisionAt?.let { put("decisionAt", it.toString()) }
                put("isMine", h.isMine)
                put("isFavorite", h.isFavorite)
                put("canFavorite", !h.isMine)
                put("ineligibleByHistory", h.ineligibleByHistory)
                if (h.isAuction) put("displayPrice", h.displayPrice)
                put("hasWishes", wishes.isNotEmpty() || techWishes.isNotEmpty())
                if (wishes.isNotEmpty()) put("wishes", JsonArray(wishes))
                if (techWishes.isNotEmpty()) put("techniqueWishes", JsonArray(techWishes))
                put("cardCount", h.cardCount)
                put("previewCards", JsonArray(previewsByAd[h.id].orEmpty()))
                put("sellerActionRequired", sellerAction)
                putJsonArray("participantAlertKeys") { alertKeys.forEach { add(it) } }
            }
        }
    }

    fun recheck(actor: UUID, ids: List<Long>, filter: MarketFilter): JsonObject {
        if (ids.size !in 1..60) throw MarketConflict("invalid_request")
        filter.validate()
        return marketWrite(clock = clock, isolation = java.sql.Connection.TRANSACTION_REPEATABLE_READ) {
            val at = now()
            val accessible = hydrateSummaries(actor, null, ids, at)
            buildJsonObject {
                put("serverTime", at.toString())
                put("items", JsonArray(accessible.values.toList()))
                put("members", buildJsonObject {
                    for (tab in MarketTab.entries) {
                        val applied = if (tab == MarketTab.MARKET) filter else MarketFilter()
                        val matches = queryOrderedIds(actor, tab, MarketSort.TIME_ASC, applied, at, restrict = ids)
                        put(tab.name, JsonArray(matches.ids.filter { it in accessible }.map { JsonPrimitive(it.toString()) }))
                    }
                })
            }
        }
    }

    fun list(
        actor: UUID,
        tab: MarketTab,
        sort: MarketSort = MarketSort.TIME_ASC,
        filter: MarketFilter = MarketFilter(),
        limit: Int = 24,
        cursor: String? = null,
        anchor: Long? = null,
        neighbors: List<Long> = emptyList()
    ): JsonObject {
        if (limit !in 1..60) throw MarketConflict("invalid_request")
        val effectiveFilter = if (tab == MarketTab.MARKET) {
            filter.validate()
            filter
        } else {
            MarketFilter()
        }
        val signature = "${tab.name}|${sort.name}|${effectiveFilter.canonical()}"

        return marketWrite(clock = clock) {
            val at = now()
            val decoded = cursor?.let(::decodeCursor)
            val lookup = decoded?.let { snapshots.resolve(it.token, actor, signature, at) }
            val reconstructed = lookup == SnapshotLookup.Expired
            var window = when (lookup) {
                is SnapshotLookup.Found -> lookup.window
                SnapshotLookup.Forbidden -> throw MarketConflict("forbidden")
                SnapshotLookup.Mismatch -> throw MarketConflict("invalid_request")
                else -> queryOrderedIds(actor, tab, sort, effectiveFilter, at)
            }
            var token = if (lookup is SnapshotLookup.Found) decoded.token else snapshots.create(actor, signature, window, at)
            var offset = decoded?.offset?.coerceAtMost(window.ids.size) ?: 0
            if (reconstructed) {
                val candidates = listOfNotNull(anchor) + neighbors
                val available = if (candidates.isEmpty()) emptyList() else
                    queryOrderedIds(actor, tab, sort, effectiveFilter, at, restrict = candidates).ids
                val target = candidates.firstOrNull { it in available }
                offset = 0
                if (target != null) {
                    while (target !in window.ids && window.continuation != null) {
                        window = queryOrderedIds(actor, tab, sort, effectiveFilter, at, window.continuation)
                    }
                    offset = window.ids.indexOf(target) + 1
                    token = snapshots.create(actor, signature, window, at)
                }
            }

            // Advance across invalidated/deleted chunks so a dead page never blocks following pages.
            val collected = mutableListOf<JsonObject>()
            val seen = mutableSetOf<Long>()
            var pos = offset
            val chunkSize = maxOf(limit, 24)
            while (collected.size < limit) {
                if (pos == window.ids.size) {
                    val key = window.continuation ?: break
                    window = queryOrderedIds(actor, tab, sort, effectiveFilter, at, key)
                    token = snapshots.create(actor, signature, window, at)
                    pos = 0
                    if (window.ids.isEmpty()) break
                }
                val ids = window.ids
                val end = minOf(pos + chunkSize, ids.size)
                val slice = ids.subList(pos, end)
                val hydrated = hydrateSummaries(actor, tab, slice, at)
                var consumed = 0
                for (id in slice) {
                    consumed++
                    val item = hydrated[id] ?: continue
                    if (seen.add(id)) {
                        collected.add(item)
                        if (collected.size == limit) break
                    }
                }
                pos += consumed
            }

            val nextCursor = if (pos < window.ids.size || window.continuation != null) encodeCursor(token, pos) else null

            buildJsonObject {
                put("serverTime", at.toString())
                put("tab", tab.name)
                put("sort", sort.name)
                put("items", JsonArray(collected))
                put("nextCursor", nextCursor)
                put("reconstructed", reconstructed)
            }
        }
    }
}
