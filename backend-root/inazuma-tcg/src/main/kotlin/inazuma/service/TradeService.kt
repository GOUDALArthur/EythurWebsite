package com.example.inazuma.service

import kotlinx.serialization.json.*
import java.time.Instant
import java.util.UUID

internal data class Wish(val model: Long, val quantity: Long, val foil: Boolean = false,
                         val prismatic: Boolean = false, val fullArt: Boolean = false,
                         val upgraded: Boolean = false, val maxed: Boolean = false) {
    fun json() = buildJsonObject {
        put("modelId", model.toString())
        put("quantity", quantity.toString())
        put("isFoil", foil)
        put("isPrismatic", prismatic)
        put("isFullArt", fullArt)
        put("isUpgraded", upgraded)
        put("isMaxed", maxed)
    }
}

internal data class TechniqueWish(val cardId: Long, val quantity: Long) {
    fun json() = buildJsonObject {
        put("techniqueCardId", cardId.toString())
        put("quantity", quantity.toString())
    }
}

internal fun mergeWishes(lines: List<Wish>, limit: Int): List<Wish> {
    val totals = mutableMapOf<Wish, Long>()
    for (line in lines) {
        val key = line.copy(quantity = 1)
        val previous = totals.getOrDefault(key, 0L)
        if (line.quantity <= 0 || line.quantity > Long.MAX_VALUE - previous) throw MarketConflict("invalid_wish")
        totals[key] = previous + line.quantity
        if (totals.size > limit) throw MarketConflict("invalid_wish")
    }
    return totals.map { (key, n) -> key.copy(quantity = n) }.sortedBy { it.json().toString() }
}

internal fun mergeAllWishes(
    playerWishes: List<Wish>,
    techniqueWishes: List<TechniqueWish>,
    limit: Int
): Pair<List<Wish>, List<TechniqueWish>> {
    val players = mergeWishes(playerWishes, limit)
    val techTotals = sortedMapOf<Long, Long>()
    for (line in techniqueWishes) {
        if (line.cardId <= 0 || line.quantity <= 0) throw MarketConflict("invalid_wish")
        val previous = techTotals.getOrDefault(line.cardId, 0L)
        if (line.quantity > Long.MAX_VALUE - previous) throw MarketConflict("invalid_wish")
        techTotals[line.cardId] = previous + line.quantity
        if (players.size + techTotals.size > limit) throw MarketConflict("invalid_wish")
    }
    val techniques = techTotals.map { (cardId, qty) -> TechniqueWish(cardId, qty) }
    return players to techniques
}

internal enum class TradeAction { WISHES, CREATE, EDIT, WITHDRAW, VALIDATE, REJECT, ACCEPT, CANCEL }
internal data class Target(val id: Long, val version: Long)
internal data class TradeOffer(val id: Long, val version: Long, val author: UUID, val state: OfferState,
                               val anonymous: Boolean = false) {
    fun permits(action: TradeAction, actor: UUID, seller: UUID, phase: AdState): Boolean {
        val pending = phase == AdState.ACTIVE && state == OfferState.PENDING
        val live = pending || (phase != AdState.SCHEDULED && state == OfferState.VALIDATED)
        return when (action) {
            TradeAction.EDIT -> author == actor && pending
            TradeAction.WITHDRAW -> author == actor && live
            TradeAction.VALIDATE -> actor == seller && pending
            TradeAction.REJECT, TradeAction.ACCEPT -> actor == seller && live
            else -> false
        }
    }
}

// Compare sorted player instance IDs AND sorted aggregated (techniqueCardId, quantity) pairs
// without Cartesian joins, including when either family is empty.
internal fun MarketTx.repeated(
    id: Long,
    actor: UUID,
    selection: List<Long>,
    techniques: List<TechniqueQty> = emptyList()
): Boolean {
    val rejectedIds = ids(
        "SELECT id FROM trade_offer WHERE ad_id=? AND user_id=? AND state_id=3 ORDER BY id",
        id, actor
    )
    if (rejectedIds.isEmpty()) return false
    val list = rejectedIds.joinToString()
    val playersByOffer = query(
        "SELECT trade_offer_id, user_card_id FROM to_form WHERE trade_offer_id IN ($list) ORDER BY trade_offer_id, user_card_id"
    ) { it.getLong(1) to it.getLong(2) }.groupBy({ it.first }, { it.second })
    val techsByOffer = query(
        "SELECT trade_offer_id, technique_card_id, quantity FROM to_form_technique WHERE trade_offer_id IN ($list) ORDER BY trade_offer_id, technique_card_id"
    ) { Triple(it.getLong(1), it.getLong(2), it.getInt(3)) }.groupBy({ it.first }, { TechniqueQty(it.second, it.third) })

    val targetPlayers = selection.sorted()
    val targetTechs = techniques.sortedBy { it.cardId }
    return rejectedIds.any { oid ->
        playersByOffer[oid].orEmpty() == targetPlayers && techsByOffer[oid].orEmpty() == targetTechs
    }
}

internal fun MarketRules.lotIds(cards: List<Long>): List<Long> {
    if (cards.size !in 1..lot || cards.any { it <= 0 } || cards.distinct().size != cards.size)
        throw MarketConflict("invalid_lot")
    return cards.sorted()
}

internal fun MarketRules.aggregateLot(
    cards: List<Long>,
    techniques: List<Pair<Long, Long>>,
    maxUnits: Int = lot
): Pair<List<Long>, List<TechniqueQty>> {
    if (cards.any { it <= 0 } || cards.distinct().size != cards.size) throw MarketConflict("invalid_lot")
    val aggregated = sortedMapOf<Long, Long>()
    var techSum = 0L
    for ((cardId, qty) in techniques) {
        if (cardId <= 0 || qty <= 0) throw MarketConflict("invalid_lot")
        val prev = aggregated.getOrDefault(cardId, 0L)
        if (qty > maxUnits.toLong() - prev || qty > maxUnits.toLong() - techSum)
            throw MarketConflict("invalid_lot")
        aggregated[cardId] = prev + qty
        techSum += qty
    }
    val total = cards.size.toLong() + techSum
    if (total !in 1L..maxUnits.toLong()) throw MarketConflict("invalid_lot")
    if (maxUnits == 1 && total != 1L) throw MarketConflict("invalid_lot")
    return cards.sorted() to aggregated.map { (id, q) -> TechniqueQty(id, q.toInt()) }
}

internal class TradeService(
    private val rules: MarketRules,
    private val deadlines: MarketDeadlines,
    private val notices: MarketNotifications,
    private val commands: MarketCommands,
    private val clock: (() -> Instant)? = null
) {
    private val cards = MarketCards(rules)

    init {
        deadlines.register(MarketType.TRADE) { advance(it) }
    }

    private fun MarketTx.replace(id: Long, lines: List<Wish>, techLines: List<TechniqueWish> = emptyList()) {
        if (lines.isNotEmpty()) {
            val models = query("SELECT id,can_be_full_art FROM player_card WHERE id IN (${lines.joinToString { it.model.toString() }}) FOR SHARE") {
                it.getLong(1) to it.getBoolean(2)
            }.toMap()
            if (lines.any { it.model !in models || it.fullArt && models[it.model] != true })
                throw MarketConflict("invalid_wish")
        }
        if (techLines.isNotEmpty()) {
            val found = ids(
                "SELECT id FROM technique_card WHERE id IN (${techLines.joinToString { it.cardId.toString() }}) FOR SHARE"
            ).toSet()
            if (techLines.any { it.cardId !in found }) throw MarketConflict("invalid_wish")
        }
        ids("DELETE FROM trade_wish WHERE ad_id=? RETURNING id", id)
        for (w in lines) ids("""INSERT INTO trade_wish(ad_id,player_card_id,quantity,is_foil,is_prismatic,is_full_art,is_upgraded,is_maxed)
            VALUES(?,?,?,?,?,?,?,?) RETURNING id""", id, w.model, w.quantity, w.foil, w.prismatic, w.fullArt, w.upgraded, w.maxed).single()
        ids("DELETE FROM trade_wish_technique WHERE ad_id=? RETURNING technique_card_id", id)
        for (tw in techLines) ids("""INSERT INTO trade_wish_technique(ad_id,technique_card_id,quantity)
            VALUES(?,?,?) RETURNING technique_card_id""", id, tw.cardId, tw.quantity).single()
    }

    fun publish(
        actor: UUID, key: UUID, lot: List<Long>, minutes: Long, beginAt: Instant? = null,
        anonymous: Boolean = false, wishes: List<Wish> = emptyList(),
        techniques: List<Pair<Long, Long>> = emptyList(),
        techniqueWishes: List<TechniqueWish> = emptyList()
    ): JsonObject {
        val (selection, techSelection) = rules.aggregateLot(lot, techniques)
        val (lines, techLines) = mergeAllWishes(wishes, techniqueWishes, rules.lot)
        val normalized = buildJsonObject {
            putJsonArray("cards") { selection.forEach { add(it.toString()) } }
            if (techSelection.isNotEmpty()) {
                putJsonArray("techniques") { techSelection.forEach { add(it.json()) } }
            }
            put("durationMinutes", minutes)
            put("beginAt", beginAt?.toString())
            put("anonymous", anonymous)
            put("wishes", JsonArray(lines.map(Wish::json)))
            if (techLines.isNotEmpty()) {
                put("techniqueWishes", JsonArray(techLines.map(TechniqueWish::json)))
            }
        }
        return deadlines.guarded {
            commands.execute(actor, key, "trade.publish", normalized) {
                owners(listOf(actor))
                val techModels = techSelection.mapTo(mutableSetOf()) { it.cardId }
                references(selection, techniqueTargets = if (techModels.isEmpty()) emptyList() else listOf(actor to techModels))
                if (ids("SELECT 1 FROM user_data WHERE user_id=? FOR UPDATE", actor).isEmpty())
                    throw MarketConflict("missing_profile")
                if (selection.isNotEmpty()) {
                    ids("SELECT id FROM user_card WHERE id IN (${selection.joinToString()}) ORDER BY id FOR UPDATE")
                }
                if (techSelection.isNotEmpty()) {
                    val found = ids(
                        "SELECT id FROM technique_card WHERE id IN (${techModels.sorted().joinToString()}) FOR SHARE"
                    ).toSet()
                    if (techModels.any { it !in found }) throw MarketConflict("invalid_lot")
                    lockTechniqueStocks(techModels.map { actor to it })
                }
                val at = now()
                val window = rules.publicationWindow(at, beginAt, minutes)
                val phase = if (window.begin > at) AdState.SCHEDULED else AdState.ACTIVE
                val id = ids("""INSERT INTO ad(user_id,state_id,begin_at,end_at,is_anonymous)
                    VALUES(?,?,?,?,?) RETURNING id""", actor, phase.id, window.begin, window.end, anonymous).single()
                ids("INSERT INTO ad_trade VALUES(?) RETURNING ad_id", id).single()
                replace(id, lines, techLines)
                cards.publish(this, id, actor, selection, techSelection)
            }
        }
    }

    fun mutate(
        actor: UUID, key: UUID, id: Long, version: Long, action: TradeAction,
        target: Target? = null, lot: List<Long> = emptyList(), anonymous: Boolean? = null,
        wishes: List<Wish> = emptyList(),
        techniques: List<Pair<Long, Long>> = emptyList(),
        techniqueWishes: List<TechniqueWish> = emptyList()
    ): JsonObject {
        val targeted = action !in setOf(TradeAction.CREATE, TradeAction.WISHES, TradeAction.CANCEL)
        val composing = action == TradeAction.CREATE || action == TradeAction.EDIT
        if (targeted != (target != null) || (!composing && (lot.isNotEmpty() || techniques.isNotEmpty() || anonymous == true)) ||
            (action != TradeAction.WISHES && (wishes.isNotEmpty() || techniqueWishes.isNotEmpty())))
            throw MarketConflict("invalid_request")
        val (selection, techSelection) = if (composing) rules.aggregateLot(lot, techniques) else (emptyList<Long>() to emptyList())
        val (lines, techLines) = mergeAllWishes(wishes, techniqueWishes, rules.lot)
        val visibility: Boolean? = if (action == TradeAction.EDIT) anonymous else (anonymous ?: false)
        val normalized = buildJsonObject {
            put("id", id.toString())
            put("version", version.toString())
            target?.let { put("offer", it.id.toString()); put("offerVersion", it.version.toString()) }
            putJsonArray("cards") { selection.forEach { add(it.toString()) } }
            if (techSelection.isNotEmpty()) {
                putJsonArray("techniques") { techSelection.forEach { add(it.json()) } }
            }
            put("anonymous", visibility)
            put("wishes", JsonArray(lines.map(Wish::json)))
            if (techLines.isNotEmpty()) {
                put("techniqueWishes", JsonArray(techLines.map(TechniqueWish::json)))
            }
        }
        try {
            return deadlines.guarded {
                commands.execute(actor, key, "trade.$action", normalized) {
                    val root = deadlines.current(this, id, actor, selection, techSelection)
                    if (root.type != MarketType.TRADE) throw MarketConflict("missing_ad")
                    val seller = tradeSeller(id, actor, root.state)
                    val offer = target?.let {
                        query("SELECT version,user_id,state_id,is_anonymous FROM trade_offer WHERE ad_id=? AND id=?", id, it.id) { row ->
                            TradeOffer(it.id, row.getLong(1), row.getObject(2, UUID::class.java), OfferState.from(row.getLong(3)), row.getBoolean(4))
                        }.singleOrNull() ?: throw MarketConflict("selection_changed")
                    }
                    val allowed = when (action) {
                        TradeAction.WISHES -> actor == seller && root.state != AdState.AWAITING_DECISION
                        TradeAction.CANCEL -> actor == seller
                        TradeAction.CREATE -> actor != seller && root.state == AdState.ACTIVE
                        else -> offer?.permits(action, actor, seller, root.state) == true
                    }
                    if (!allowed) throw MarketConflict("forbidden")
                    if (root.version != version || offer?.version != target?.version) throw MarketConflict("version_changed")
                    when (action) {
                        TradeAction.WISHES -> { replace(id, lines, techLines); revise(id) }
                        TradeAction.CANCEL -> finish(id, seller, null, cancelled = true)
                        TradeAction.CREATE, TradeAction.EDIT -> propose(root, seller, actor, offer, selection, techSelection, visibility)
                        TradeAction.VALIDATE -> {
                            cards.validate(this, id, offer!!.id, offer.version)
                            events += Invalidation("validated", offer.author, id)
                            signals += MarketRealtimeSignal("alerts.changed", "PRIVATE", recipients = setOf(seller))
                            signals += MarketRealtimeSignal("alerts.changed", "PRIVATE", recipients = setOf(offer.author))
                            signals += MarketRealtimeSignal("toast", "PRIVATE", recipients = setOf(offer.author), adId = id, adType = MarketType.TRADE.name, version = root.version + 1, offerId = offer.id, toastKind = "offer_validated")
                        }
                        TradeAction.REJECT, TradeAction.WITHDRAW -> {
                            val withdraw = action == TradeAction.WITHDRAW
                            captureAd(id)
                            cards.releaseOffer(this, id, offer!!.id, withdraw)
                            signals += MarketRealtimeSignal("alerts.changed", "PRIVATE", recipients = setOf(seller))
                            signals += MarketRealtimeSignal("alerts.changed", "PRIVATE", recipients = setOf(offer.author))
                            if (!withdraw) {
                                events += Invalidation("rejected", offer.author, id)
                                signals += MarketRealtimeSignal("toast", "PRIVATE", recipients = setOf(offer.author), adId = id, adType = MarketType.TRADE.name, version = root.version + 1, offerId = offer.id, toastKind = "offer_rejected")
                            }
                            if (root.state == AdState.AWAITING_DECISION) {
                                if (validated(id).isEmpty()) {
                                    finish(id, seller, null, extraRecipients = setOf(offer.author))
                                } else {
                                    signals += MarketRealtimeSignal("ad.access_lost", "PRIVATE", recipients = setOf(offer.author), adId = id, adType = MarketType.TRADE.name)
                                }
                            }
                        }
                        TradeAction.ACCEPT -> finish(id, seller, offer!!)
                    }
                }
            }
        } catch (overflow: CapacityOverflowException) {
            deadlines.recordManualCapacityIncident("MANUAL_TRADE_ACCEPT", actor, overflow)
            throw MarketConflict("capacity_exceeded")
        } catch (e: MarketConflict) {
            if (e.code == "phase_changed") marketWrite(clock = clock) { visibleTrade(id, actor) }
            throw e
        }
    }

    private fun MarketTx.propose(
        root: Deadline, seller: UUID, actor: UUID, offer: TradeOffer?,
        selection: List<Long>, techSelection: List<TechniqueQty>, anonymous: Boolean?
    ) {
        val id = root.id
        if (ids("SELECT 1 FROM user_data WHERE user_id=?", actor).isEmpty()) throw MarketConflict("missing_profile")
        if (techSelection.isNotEmpty()) {
            val techModels = techSelection.map { it.cardId }.distinct().sorted()
            val found = ids("SELECT id FROM technique_card WHERE id IN (${techModels.joinToString()}) FOR SHARE").toSet()
            if (techModels.any { it !in found }) throw MarketConflict("invalid_lot")
        }
        cards.checkProposal(this, id, actor, selection, techSelection)
        if (repeated(id, actor, selection, techSelection)) throw MarketConflict("previously_rejected")
        val at = root.effectiveAt
        val offerId = if (offer == null) {
            ids("""INSERT INTO trade_offer(ad_id,user_id,state_id,created_at,updated_at,is_anonymous)
                VALUES(?,?,1,?,?,?) RETURNING id""", id, actor, at, at, anonymous ?: false).single()
        } else {
            val existingPlayers = ids("SELECT user_card_id FROM to_form WHERE trade_offer_id=? ORDER BY user_card_id", offer.id)
            val existingTechs = query(
                "SELECT technique_card_id, quantity FROM to_form_technique WHERE trade_offer_id=? ORDER BY technique_card_id",
                offer.id
            ) { TechniqueQty(it.getLong(1), it.getInt(2)) }
            if (existingPlayers == selection && existingTechs == techSelection) throw MarketConflict("unchanged")
            val nextAnonymous = anonymous ?: offer.anonymous
            ids("DELETE FROM to_form WHERE trade_offer_id=? RETURNING user_card_id", offer.id)
            ids("DELETE FROM to_form_technique WHERE trade_offer_id=? RETURNING technique_card_id", offer.id)
            ids("""UPDATE trade_offer SET version=version+1,updated_at=greatest(updated_at,?),is_anonymous=?
                WHERE id=? RETURNING id""", at, nextAnonymous, offer.id).single()
        }
        if (selection.isNotEmpty()) {
            ids("INSERT INTO to_form SELECT ?,id FROM user_card WHERE id IN (${selection.joinToString()}) RETURNING user_card_id", offerId)
        }
        for ((model, qty) in techSelection) {
            ids("INSERT INTO to_form_technique(trade_offer_id,technique_card_id,quantity) VALUES(?,?,?) RETURNING technique_card_id",
                offerId, model, qty).single()
        }
        val newVersion = revise(id)
        events += Invalidation("received", seller, id)
        signals += MarketRealtimeSignal("alerts.changed", "PRIVATE", recipients = setOf(seller))
        signals += MarketRealtimeSignal("alerts.changed", "PRIVATE", recipients = setOf(actor))
        signals += MarketRealtimeSignal("toast", "PRIVATE", recipients = setOf(seller), adId = id, adType = MarketType.TRADE.name, version = newVersion, offerId = offerId, toastKind = "offer_received")
    }

    private fun MarketTx.validated(id: Long) =
        query("SELECT id,version,user_id FROM trade_offer WHERE ad_id=? AND state_id=2 ORDER BY id", id) {
            TradeOffer(it.getLong(1), it.getLong(2), it.getObject(3, UUID::class.java), OfferState.VALIDATED)
        }

    private fun MarketTx.advance(root: Deadline) {
        val id = root.id
        if (root.state == AdState.SCHEDULED) {
            ids("UPDATE ad SET state_id=2 WHERE id=? RETURNING id", id).single()
            revise(id)
            return
        }
        val seller = query("SELECT user_id FROM ad WHERE id=?", id) { it.getObject(1, UUID::class.java) }.single()
        // Pending lots never held a lock. Reject in one statement before counting.
        if (root.state == AdState.ACTIVE) rejectPending(id)
        val live = validated(id)
        if (root.state == AdState.ACTIVE && live.size > 1) {
            ids("UPDATE ad SET state_id=3,decision_at=? WHERE id=? RETURNING id", root.window.decision(rules), id).single()
            val newVersion = revise(id)
            val authorized = (live.map { it.author } + seller).toSet()
            val excludedAuthors = query("SELECT DISTINCT user_id FROM trade_offer WHERE ad_id=?", id) { it.getObject(1, UUID::class.java) }
                .filter { it !in authorized }
            signals += MarketRealtimeSignal("ad.updated", "PRIVATE", recipients = authorized, adId = id, adType = MarketType.TRADE.name, version = newVersion, state = AdState.AWAITING_DECISION.name)
            signals += MarketRealtimeSignal("ad.access_lost", "PUBLIC", excludeRecipients = authorized, adId = id)
            for (user in authorized) {
                events += Invalidation("decision", user, id)
                signals += MarketRealtimeSignal("alerts.changed", "PRIVATE", recipients = setOf(user))
                signals += MarketRealtimeSignal("toast", "PRIVATE", recipients = setOf(user), adId = id, adType = MarketType.TRADE.name, version = newVersion, toastKind = "decision")
            }
            for (user in excludedAuthors) {
                signals += MarketRealtimeSignal("alerts.changed", "PRIVATE", recipients = setOf(user))
            }
        } else finish(id, seller, live.singleOrNull(), remaining = live)
    }

    private fun MarketTx.rejectPending(id: Long, except: Long? = null, cancelled: Boolean = false) {
        val topic = if (cancelled) "cancelled" else "rejected"
        val toastKind = if (cancelled) "cancelled" else "offer_rejected"
        query("""UPDATE trade_offer SET state_id=3,version=version+1,updated_at=greatest(updated_at,?)
            WHERE ad_id=? AND state_id=1 AND id IS DISTINCT FROM ? RETURNING user_id""", now(), id, except) {
            it.getObject(1, UUID::class.java)
        }.forEach {
            events += Invalidation(topic, it, id)
            signals += MarketRealtimeSignal("alerts.changed", "PRIVATE", recipients = setOf(it))
            signals += MarketRealtimeSignal("toast", "PRIVATE", recipients = setOf(it), adId = id, adType = MarketType.TRADE.name, toastKind = toastKind)
        }
    }

    private fun MarketTx.finish(id: Long, seller: UUID, winner: TradeOffer?, cancelled: Boolean = false,
                                remaining: List<TradeOffer>? = null, extraRecipients: Set<UUID> = emptySet()) {
        val snap = captureAd(id)
        val allOfferAuthors = query("SELECT DISTINCT user_id FROM trade_offer WHERE ad_id=?", id) { it.getObject(1, UUID::class.java) }.toSet()
        if (remaining == null) rejectPending(id, winner?.id, cancelled)
        val others = (remaining ?: validated(id)).filter { it.id != winner?.id }
        cards.releaseValidations(this, id, others.map { it.id })
        val topic = if (cancelled) "cancelled" else "rejected"
        val toastKind = if (cancelled) "cancelled" else "offer_rejected"
        for (other in others) {
            events += Invalidation(topic, other.author, id)
            signals += MarketRealtimeSignal("alerts.changed", "PRIVATE", recipients = setOf(other.author))
            signals += MarketRealtimeSignal("toast", "PRIVATE", recipients = setOf(other.author), adId = id, adType = MarketType.TRADE.name, toastKind = toastKind)
        }
        val at = now()
        if (winner == null) cards.unsold(this, id, cancelled, at = at)
        else {
            val salePlayers = ids("SELECT player_card_id FROM to_sell JOIN user_card ON id=user_card_id WHERE ad_id=? ORDER BY id", id)
                .map { NoticeItem.player(it, 1) }
            val saleTechs = query("SELECT technique_card_id, quantity FROM to_sell_technique WHERE ad_id=? ORDER BY technique_card_id", id) {
                NoticeItem.technique(it.getLong(1), it.getInt(2))
            }
            val paymentPlayers = ids("SELECT player_card_id FROM to_form JOIN user_card ON id=user_card_id WHERE trade_offer_id=? ORDER BY id", winner.id)
                .map { NoticeItem.player(it, 1) }
            val paymentTechs = query("SELECT technique_card_id, quantity FROM to_form_technique WHERE trade_offer_id=? ORDER BY technique_card_id", winner.id) {
                NoticeItem.technique(it.getLong(1), it.getInt(2))
            }
            val saleItems = salePlayers + saleTechs
            val paymentItems = paymentPlayers + paymentTechs
            cards.transfer(this, id, winner.author, winner.id, at = at)
            val event = UUID.randomUUID()
            notices.recordTyped(this, event, seller, Outcome.TRADE_COMPLETED, paymentItems, givenItems = saleItems)
            notices.recordTyped(this, event, winner.author, Outcome.TRADE_COMPLETED, saleItems, givenItems = paymentItems)
        }
        val wasPrivate = snap != null && !snap.isPublic
        val privateRecipients = (snap?.authorized.orEmpty() + extraRecipients + seller + listOfNotNull(winner?.author) + others.map { it.author }).toSet()
        val alertUsers = if (wasPrivate) privateRecipients else (allOfferAuthors + seller + extraRecipients)
        for (u in alertUsers) {
            signals += MarketRealtimeSignal("alerts.changed", "PRIVATE", recipients = setOf(u))
        }
        if (wasPrivate) {
            signals += MarketRealtimeSignal("ad.removed", "PRIVATE", recipients = privateRecipients, adId = id, adType = MarketType.TRADE.name)
        } else {
            signals += MarketRealtimeSignal("ad.removed", "PUBLIC", adId = id, adType = MarketType.TRADE.name)
        }
        events.removeAll { it.ad == id && it.topic in setOf("decision", "ad") }
        ids("DELETE FROM ad WHERE id=? RETURNING id", id).single()
    }
}
