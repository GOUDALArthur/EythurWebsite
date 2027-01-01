package com.example.inazuma.service

import com.example.inazuma.repository.UserRepository
import kotlinx.serialization.json.*
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

internal data class Publication(
    val cards: List<Long>, val startingPrice: Long, val reservePrice: Long,
    val durationMinutes: Long, val beginAt: Instant? = null,
    val anonymous: Boolean = false, val autoReject: Boolean = true,
    val techniques: List<Pair<Long, Long>> = emptyList()
) {
    fun normalized(canonicalCards: List<Long> = cards, canonicalTechs: List<TechniqueQty> = emptyList()) = buildJsonObject {
        putJsonArray("cards") { canonicalCards.forEach { add(it.toString()) } }
        if (canonicalTechs.isNotEmpty()) {
            putJsonArray("techniques") { canonicalTechs.forEach { add(it.json()) } }
        }
        put("startingPrice", startingPrice.toString())
        put("reservePrice", reservePrice.toString())
        put("durationMinutes", durationMinutes)
        put("beginAt", beginAt?.toString())
        put("anonymous", anonymous)
        put("autoReject", autoReject)
    }
}

internal fun MarketRules.publicationWindow(at: Instant, beginAt: Instant?, durationMinutes: Long): Window {
    val begin = beginAt ?: at
    if (begin < at || begin > at + startLimit ||
        (beginAt != null && begin != begin.truncatedTo(ChronoUnit.MINUTES)) ||
        durationMinutes !in 1..endLimit.toMinutes()) throw MarketConflict("invalid_schedule")
    val duration = Duration.ofMinutes(durationMinutes)
    val end = begin + duration
    if (duration < minimum || end > at + endLimit) throw MarketConflict("invalid_schedule")
    return Window(begin, end)
}

internal enum class AuctionAction { CANCEL, ACCEPT, REJECT }

internal class AuctionService(
    private val rules: MarketRules,
    users: UserRepository,
    private val deadlines: MarketDeadlines,
    private val notices: MarketNotifications,
    private val commands: MarketCommands,
    private val clock: (() -> Instant)? = null
) {
    private val cards = MarketCards(rules)
    private val gold = GoldService(users)

    init {
        deadlines.register(MarketType.AUCTION) { advance(it) }
    }

    fun issue() = marketWrite(clock = clock) {
        val at = now()
        buildJsonObject {
            put("operationId", commands.issue(at).toString())
            put("serverTime", at.toString())
            put("validMinutes", rules.validity.toMinutes())
            put("startLimitMinutes", rules.startLimit.toMinutes())
            put("minimumMinutes", rules.minimum.toMinutes())
            put("endLimitMinutes", rules.endLimit.toMinutes())
        }
    }

    fun publish(actor: UUID, key: UUID, request: Publication): JsonObject {
        val (canonicalCards, canonicalTechs) = if (request.techniques.isEmpty()) {
            // Preserve exact legacy fingerprint/validation path for player-only auction requests.
            request.cards to emptyList()
        } else {
            rules.aggregateLot(request.cards, request.techniques, maxUnits = 1)
        }
        return deadlines.guarded {
            commands.execute(actor, key, "auction.publish", request.normalized(canonicalCards, canonicalTechs)) {
                val (validCards, validTechs) = rules.aggregateLot(
                    request.cards, request.techniques, maxUnits = 1
                )
                if (request.startingPrice <= 0 || request.reservePrice < request.startingPrice)
                    throw MarketConflict("invalid_price")
                owners(listOf(actor))
                val techModels = validTechs.mapTo(mutableSetOf()) { it.cardId }
                references(validCards, techniqueTargets = if (techModels.isEmpty()) emptyList() else listOf(actor to techModels))
                if (ids("SELECT 1 FROM user_data WHERE user_id=? FOR UPDATE", actor).isEmpty())
                    throw MarketConflict("missing_profile")
                if (validCards.isNotEmpty()) {
                    val card = validCards.single()
                    if (ids("SELECT id FROM user_card WHERE id=? AND user_id=? FOR UPDATE", card, actor).isEmpty())
                        throw MarketConflict("unavailable")
                }
                if (validTechs.isNotEmpty()) {
                    val techCardId = validTechs.single().cardId
                    if (ids("SELECT id FROM technique_card WHERE id=? FOR SHARE", techCardId).isEmpty())
                        throw MarketConflict("invalid_lot")
                    lockTechniqueStocks(listOf(actor to techCardId))
                }
                val at = now()
                val window = rules.publicationWindow(at, request.beginAt, request.durationMinutes)
                val state = if (window.begin > at) AdState.SCHEDULED else AdState.ACTIVE
                val id = ids("""INSERT INTO ad(user_id,state_id,begin_at,end_at,is_anonymous)
                    VALUES(?,?,?,?,?) RETURNING id""", actor, state.id, window.begin, window.end, request.anonymous).single()
                ids("""INSERT INTO ad_auction(ad_id,starting_price,reserve_price,auto_reject)
                    VALUES(?,?,?,?) RETURNING ad_id""", id, request.startingPrice, request.reservePrice, request.autoReject).single()
                cards.publish(this, id, actor, validCards, validTechs)
            }
        }
    }

    private fun mutate(actor: UUID, key: UUID, id: Long, version: Long, operation: String,
                       fields: JsonObjectBuilder.() -> Unit = {}, action: MarketTx.(Deadline, Auction) -> Unit): JsonObject {
        val normalized = buildJsonObject {
            put("id", id.toString())
            put("version", version.toString())
            fields()
        }
        try {
            return deadlines.guarded {
                commands.execute(actor, key, "auction.$operation", normalized) {
                    val root = deadlines.current(this, id, actor)
                    val auction = auction(id, actor)
                    auction.authorize(actor)
                    if (root.version != version) throw MarketConflict("version_changed")
                    action(root, auction)
                }
            }
        } catch (overflow: CapacityOverflowException) {
            deadlines.recordManualCapacityIncident("MANUAL_AUCTION_ACCEPT", actor, overflow)
            throw MarketConflict("capacity_exceeded")
        } catch (e: MarketConflict) {
            // A late command may have made this root private or removed it.
            if (e.code == "phase_changed") marketWrite(clock = clock) { visibleAuction(id, actor) }
            throw e
        }
    }

    fun bid(actor: UUID, key: UUID, id: Long, version: Long, amount: Long, anonymous: Boolean) =
        mutate(actor, key, id, version, "bid", {
            put("amount", amount.toString())
            put("anonymous", anonymous)
        }) { root, auction ->
            val at = root.effectiveAt
            if (root.state != AdState.ACTIVE || !root.window.open(at)) throw MarketConflict("closed")
            if (!auction.eligible(actor)) throw MarketConflict("ineligible")
            if (auction.techniqueCardId != null) {
                cards.checkReceptionCapacity(this, id, listOf(Triple(actor, auction.techniqueCardId, 1)), atSettlement = false)
            }
            val minimum = auction.minimum(rules) ?: throw MarketConflict("price_limit")
            if (amount < minimum) throw MarketConflict("low_bid")
            val end = root.window.extended(at, rules).end
            with(gold) {
                changeLeader(id, auction.leader, Leader(actor, amount), auction.myAnonymous ?: anonymous, admittedAt = at)
            }
            if (end != root.window.end)
                ids("UPDATE ad SET end_at=? WHERE id=? RETURNING id", end, id).single()
            signals += MarketRealtimeSignal("alerts.changed", "PRIVATE", recipients = setOf(actor))
            auction.leader?.let {
                events += Invalidation("outbid", it.buyer, id)
                signals += MarketRealtimeSignal("alerts.changed", "PRIVATE", recipients = setOf(it.buyer))
                signals += MarketRealtimeSignal("toast", "PRIVATE", recipients = setOf(it.buyer), adId = id, adType = MarketType.AUCTION.name, version = root.version + 1, toastKind = "outbid")
            }
        }

    fun decide(actor: UUID, key: UUID, id: Long, version: Long, action: AuctionAction) =
        mutate(actor, key, id, version, action.name) { root, auction ->
            if (actor != auction.seller) throw MarketConflict("forbidden")
            if (action == AuctionAction.CANCEL) {
                if (!auction.cancellable) throw MarketConflict("cannot_cancel")
            } else if (root.state != AdState.AWAITING_DECISION) throw MarketConflict("closed")
            finish(auction, sell = action == AuctionAction.ACCEPT, cancelled = action == AuctionAction.CANCEL)
        }

    private fun MarketTx.advance(root: Deadline) {
        val id = root.id
        if (root.state == AdState.SCHEDULED) {
            ids("UPDATE ad SET state_id=? WHERE id=? RETURNING id", AdState.ACTIVE.id, id).single()
            revise(id, root.version)
            return
        }
        val auction = auction(id, null)
        if (root.state == AdState.ACTIVE && auction.leader != null && !auction.reached && !auction.autoReject) {
            ids("UPDATE ad SET state_id=?,decision_at=? WHERE id=? RETURNING id",
                AdState.AWAITING_DECISION.id, root.window.decision(rules), id).single()
            val newVersion = revise(id, root.version)
            val authorized = setOf(auction.seller, auction.leader.buyer)
            val losingBidders = query("SELECT DISTINCT user_id FROM bid WHERE auction_id=? AND user_id<>?", id, auction.leader.buyer) {
                it.getObject(1, UUID::class.java)
            }
            events += Invalidation("decision", auction.seller, id)
            events += Invalidation("decision", auction.leader.buyer, id)
            signals += MarketRealtimeSignal("ad.updated", "PRIVATE", recipients = authorized, adId = id, adType = MarketType.AUCTION.name, version = newVersion, state = AdState.AWAITING_DECISION.name)
            signals += MarketRealtimeSignal("ad.access_lost", "PUBLIC", excludeRecipients = authorized, adId = id)
            for (u in authorized) {
                signals += MarketRealtimeSignal("alerts.changed", "PRIVATE", recipients = setOf(u))
                signals += MarketRealtimeSignal("toast", "PRIVATE", recipients = setOf(u), adId = id, adType = MarketType.AUCTION.name, version = newVersion, toastKind = "decision")
            }
            for (u in losingBidders) {
                signals += MarketRealtimeSignal("alerts.changed", "PRIVATE", recipients = setOf(u))
            }
        } else finish(auction, sell = auction.reached)
    }

    private fun MarketTx.finish(auction: Auction, sell: Boolean, cancelled: Boolean = false) {
        val id = auction.id
        val leader = auction.leader
        val snap = captureAd(id)
        val distinctBidders = query("SELECT DISTINCT user_id FROM bid WHERE auction_id=?", id) { it.getObject(1, UUID::class.java) }
        if (leader != null) with(gold) { changeLeader(id, leader, null, sell = sell) }
        val noticeItems = if (auction.card != null) {
            listOf(NoticeItem.player(auction.model!!, 1))
        } else {
            listOf(NoticeItem.technique(auction.techniqueCardId!!, 1))
        }
        val at = now()
        val event = UUID.randomUUID()
        if (sell) {
            checkNotNull(leader)
            if (auction.card != null) {
                ids("""INSERT INTO auction_sale(player_card_id,price,is_foil,is_prismatic,is_full_art,is_upgraded,is_maxed,sold_at)
                    SELECT player_card_id,?,is_foil,is_prismatic,is_full_art,is_upgraded,is_maxed,?
                    FROM user_card WHERE id=? RETURNING id""", leader.amount, at, auction.card).single()
            } else {
                ids("""INSERT INTO auction_sale_technique(technique_card_id,quantity,price,sold_at)
                    VALUES(?,1,?,?) RETURNING id""", auction.techniqueCardId!!, leader.amount, at).single()
            }
            cards.transfer(this, id, leader.buyer, at = at)
            notices.recordTyped(this, event, leader.buyer, Outcome.AUCTION_WON, noticeItems, leader.amount)
            notices.recordTyped(this, event, auction.seller, Outcome.AUCTION_SOLD, noticeItems, leader.amount)
        } else {
            cards.unsold(this, id, cancelled, at = at)
            if (cancelled) {
                distinctBidders.forEach {
                    events += Invalidation("cancelled", it, id)
                    signals += MarketRealtimeSignal("toast", "PRIVATE", recipients = setOf(it), adId = id, adType = MarketType.AUCTION.name, toastKind = "cancelled")
                }
            } else {
                notices.recordTyped(this, event, auction.seller, Outcome.AUCTION_UNSOLD, noticeItems, role = "SELLER")
                leader?.let { notices.recordTyped(this, event, it.buyer, Outcome.AUCTION_UNSOLD, noticeItems, role = "BUYER") }
            }
        }
        val wasPrivate = snap != null && !snap.isPublic
        val alertUsers = if (wasPrivate) setOfNotNull(auction.seller, leader?.buyer) else (distinctBidders + auction.seller).toSet()
        for (u in alertUsers) {
            signals += MarketRealtimeSignal("alerts.changed", "PRIVATE", recipients = setOf(u))
        }
        if (wasPrivate) {
            signals += MarketRealtimeSignal("ad.removed", "PRIVATE", recipients = setOfNotNull(auction.seller, leader?.buyer), adId = id, adType = MarketType.AUCTION.name)
        } else {
            signals += MarketRealtimeSignal("ad.removed", "PUBLIC", adId = id, adType = MarketType.AUCTION.name)
        }
        // A late wake can enter and leave decision in the same commit.
        events.removeAll { it.ad == id && it.topic in setOf("decision", "ad") }
        ids("DELETE FROM ad WHERE id=? RETURNING id", id).single()
    }
}
