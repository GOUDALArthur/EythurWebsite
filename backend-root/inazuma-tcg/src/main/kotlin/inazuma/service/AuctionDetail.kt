package com.example.inazuma.service

import kotlinx.serialization.json.*
import java.time.Instant
import java.util.UUID

internal data class Auction(
    val id: Long, val version: Long, val seller: UUID, val anonymous: Boolean,
    val state: AdState, val window: Window, val decision: Instant?,
    val starting: Long, val reserve: Long, val autoReject: Boolean, val leader: Leader?,
    val card: Long?, val model: Long?, val previousOwner: Boolean, val myAnonymous: Boolean?,
    val available: Long?,
    val techniqueCardId: Long? = null,
    val techniqueId: Long? = null,
    val capacityBlocked: Boolean = false
) {
    val reached get() = leader != null && leader.amount >= reserve
    val cancellable get() = state != AdState.AWAITING_DECISION && !reached

    fun authorize(actor: UUID) {
        if (state == AdState.AWAITING_DECISION && seller != actor && leader?.buyer != actor)
            throw MarketConflict("missing_ad")
    }

    fun eligible(actor: UUID) = !previousOwner && actor != seller && actor != leader?.buyer

    fun minimum(rules: MarketRules) = try {
        leader?.let { rules.nextPrice(it.amount) } ?: starting
    } catch (_: ArithmeticException) {
        null
    }
}

// Caller already holds the parent lock. No instance identifier leaves this module.
internal fun MarketTx.auction(id: Long, actor: UUID?): Auction = query("""
    SELECT a.version,a.user_id,a.is_anonymous,a.state_id,a.begin_at,a.end_at,a.decision_at,
           x.starting_price,x.reserve_price,x.auto_reject,b.user_id,b.amount,c.id,c.player_card_id,
           (c.id IS NOT NULL AND EXISTS(SELECT FROM user_card_owner WHERE user_card_id=c.id AND user_id=?)),
           (SELECT is_anonymous FROM bid WHERE auction_id=a.id AND user_id=? ORDER BY id LIMIT 1),
           (SELECT gold-locked_gold FROM user_data WHERE user_id=?),
           st.technique_card_id, tc.technique_id,
           (st.technique_card_id IS NOT NULL AND ?::uuid IS NOT NULL AND (
               coalesce((SELECT quantity_obtained FROM inventory_technique WHERE user_id=? AND card_id=st.technique_card_id), 0)::bigint
               + coalesce((SELECT sum(st2.quantity) FROM ad a2 JOIN ad_auction x2 ON x2.ad_id=a2.id
                   JOIN bid b2 ON b2.auction_id=x2.ad_id AND b2.amount=x2.current_price
                   JOIN to_sell_technique st2 ON st2.ad_id=a2.id
                   WHERE b2.user_id=? AND st2.technique_card_id=st.technique_card_id AND a2.id<>a.id), 0)
               + st.quantity > 2147483647
           ))
    FROM ad a
    JOIN ad_auction x ON x.ad_id=a.id
    LEFT JOIN to_sell s ON s.ad_id=a.id
    LEFT JOIN user_card c ON c.id=s.user_card_id AND c.user_id=a.user_id AND c.is_locked
    LEFT JOIN to_sell_technique st ON st.ad_id=a.id
    LEFT JOIN technique_card tc ON tc.id=st.technique_card_id
    LEFT JOIN bid b ON b.auction_id=a.id AND b.amount=x.current_price
    WHERE a.id=? AND (x.current_price IS NULL OR b.id IS NOT NULL)
      AND ((c.id IS NOT NULL AND st.technique_card_id IS NULL)
        OR (s.user_card_id IS NULL AND tc.id IS NOT NULL AND st.quantity=1))
""", actor, actor, actor, actor, actor, actor, id) {
    Auction(
        id = id,
        version = it.getLong(1),
        seller = it.getObject(2, UUID::class.java),
        anonymous = it.getBoolean(3),
        state = AdState.from(it.getLong(4)),
        window = Window(it.getTimestamp(5).toInstant(), it.getTimestamp(6).toInstant()),
        decision = it.getTimestamp(7)?.toInstant(),
        starting = it.getLong(8),
        reserve = it.getLong(9),
        autoReject = it.getBoolean(10),
        leader = it.getObject(11, UUID::class.java)?.let { buyer -> Leader(buyer, it.getLong(12)) },
        card = (it.getObject(13) as Number?)?.toLong(),
        model = (it.getObject(14) as Number?)?.toLong(),
        previousOwner = it.getBoolean(15),
        myAnonymous = it.getObject(16) as Boolean?,
        available = (it.getObject(17) as Number?)?.toLong(),
        techniqueCardId = (it.getObject(18) as Number?)?.toLong(),
        techniqueId = (it.getObject(19) as Number?)?.toLong(),
        capacityBlocked = it.getBoolean(20)
    )
}.singleOrNull() ?: throw MarketConflict("missing_ad")

internal fun MarketTx.visibleAuction(id: Long, actor: UUID): Auction {
    ids("SELECT id FROM ad WHERE id=? FOR SHARE", id)
    val auction = auction(id, actor)
    auction.authorize(actor)
    if (now() >= auction.due) throw MarketConflict("phase_changed")
    return auction
}

private val Auction.due: Instant
    get() = when (state) {
        AdState.SCHEDULED -> window.begin
        AdState.ACTIVE -> window.end
        AdState.AWAITING_DECISION -> checkNotNull(decision)
    }

internal class AuctionDetail(
    private val rules: MarketRules,
    private val deadlines: MarketDeadlines,
    private val usernames: (Set<UUID>) -> Map<UUID, String>,
    private val clock: (() -> Instant)? = null
) {
    private data class Entry(val author: UUID, val anonymous: Boolean, val amount: String, val date: String)

    private fun MarketTx.card(auction: Auction): JsonObject? {
        val cardId = auction.card ?: return null
        return buildJsonObject {
            put("modelId", auction.model!!.toString())
            query("""SELECT matches_played,is_foil,is_prismatic,is_full_art,is_upgraded,is_maxed
                FROM user_card WHERE id=?""", cardId) {
                put("matchesPlayed", it.getString(1))
                put("isFoil", it.getBoolean(2))
                put("isPrismatic", it.getBoolean(3))
                put("isFullArt", it.getBoolean(4))
                put("isUpgraded", it.getBoolean(5))
                put("isMaxed", it.getBoolean(6))
            }.single()
            putJsonArray("techniques") {
                query("""SELECT technique_id,mastery_level,mastery_progress FROM technique_learnt
                    WHERE user_card_id=? ORDER BY technique_id""", cardId) {
                    addJsonObject {
                        put("techniqueId", it.getString(1))
                        put("masteryLevel", it.getInt(2))
                        put("masteryProgress", it.getInt(3))
                    }
                }
            }
        }
    }

    private fun technique(auction: Auction): JsonObject? {
        val tcId = auction.techniqueCardId ?: return null
        return buildJsonObject {
            put("techniqueCardId", tcId.toString())
            auction.techniqueId?.let { put("techniqueId", it.toString()) }
            put("quantity", "1")
        }
    }

    fun read(id: Long, actor: UUID): JsonObject = deadlines.fresh(id) {
        val (snapshot, history, instance) = marketWrite(clock = clock) {
            val auction = visibleAuction(id, actor)
            val entries = query("""SELECT user_id,is_anonymous,amount,created_at FROM bid
                WHERE auction_id=? ORDER BY created_at DESC,id DESC""", id) {
                Entry(it.getObject(1, UUID::class.java), it.getBoolean(2), it.getString(3), it.getTimestamp(4).toInstant().toString())
            }
            Triple(auction, entries, card(auction))
        }
        val techInstance = technique(snapshot)
        val public = buildSet {
            if (!snapshot.anonymous) add(snapshot.seller)
            history.filterNot { it.anonymous }.forEach { add(it.author) }
        }
        val names = if (public.isEmpty()) emptyMap() else usernames(public)
        // The auth lookup may have spanned a privacy transition or a transfer.
        marketWrite(clock = clock) {
            val ad = visibleAuction(id, actor)
            if (ad.version != snapshot.version) throw MarketConflict("version_changed")
            val favorites = query("SELECT count(*),bool_or(user_id=?) FROM favorite_ad WHERE ad_id=?", actor, id) {
                it.getString(1) to it.getBoolean(2)
            }.single()
            val at = now()
            if (at >= ad.due) throw MarketConflict("phase_changed")
            val minimum = ad.minimum(rules)
            val mine = actor == ad.seller
            buildJsonObject {
                put("id", id.toString())
                put("version", ad.version.toString())
                put("state", ad.state.name)
                put("serverTime", at.toString())
                put("beginAt", ad.window.begin.toString())
                put("endAt", ad.window.end.toString())
                ad.decision?.let { put("decisionAt", it.toString()) }
                if (instance != null) put("card", instance)
                if (techInstance != null) put("technique", techInstance)
                put("favoriteCount", favorites.first)
                put("isFavorite", favorites.second)
                put("isMine", mine)
                put("isLeading", actor == ad.leader?.buyer)
                ad.myAnonymous?.let { put("myAnonymous", it) }
                put("startingPrice", ad.starting.toString())
                put("currentPrice", ad.leader?.amount?.toString())
                put("minimum", minimum?.toString())
                put("step", rules.step.toString())
                put("reserveReached", ad.reached)
                put("canBid", ad.state == AdState.ACTIVE && ad.eligible(actor) && !ad.capacityBlocked &&
                    minimum != null && ad.available != null && ad.available >= minimum)
                put("canCancel", mine && ad.cancellable)
                put("canDecide", mine && ad.state == AdState.AWAITING_DECISION)
                if (mine) {
                    put("reservePrice", ad.reserve.toString())
                    put("autoReject", ad.autoReject)
                    put("resaleCooldownHours", rules.cooldown.toHours())
                }
                if (!ad.anonymous) names[ad.seller]?.let { put("sellerName", it) }
                putJsonArray("bids") {
                    history.forEach { entry ->
                        addJsonObject {
                            put("amount", entry.amount)
                            put("createdAt", entry.date)
                            put("isMine", entry.author == actor)
                            if (!entry.anonymous) names[entry.author]?.let { put("username", it) }
                        }
                    }
                }
            }
        }
    }
}
