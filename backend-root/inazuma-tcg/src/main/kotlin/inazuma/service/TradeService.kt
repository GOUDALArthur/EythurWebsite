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

internal fun MarketTx.repeated(id: Long, actor: UUID, selection: List<Long>) =
    ids("""SELECT o.id FROM trade_offer o JOIN to_form f ON o.id=f.trade_offer_id
        WHERE o.ad_id=? AND o.user_id=? AND o.state_id=3 GROUP BY o.id
        HAVING array_agg(f.user_card_id ORDER BY f.user_card_id)=ARRAY[${selection.sorted().joinToString()}]::bigint[]
        LIMIT 1""", id, actor).isNotEmpty()

internal fun MarketRules.lotIds(cards: List<Long>): List<Long> {
    if (cards.size !in 1..lot || cards.any { it <= 0 } || cards.distinct().size != cards.size)
        throw MarketConflict("invalid_lot")
    return cards.sorted()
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

    private fun merge(lines: List<Wish>): List<Wish> {
        val totals = mutableMapOf<Wish,Long>()
        var remaining = rules.lot.toLong()
        for (line in lines) {
            if (line.quantity !in 1..remaining) throw MarketConflict("invalid_wish")
            remaining -= line.quantity
            val key = line.copy(quantity = 1)
            totals[key] = totals.getOrDefault(key, 0L) + line.quantity
        }
        return totals.map { (key,n) -> key.copy(quantity = n) }.sortedBy { it.json().toString() }
    }

    private fun MarketTx.replace(id: Long, lines: List<Wish>) {
        if (lines.isNotEmpty()) {
            val models = query("SELECT id,can_be_full_art FROM player_card WHERE id IN (${lines.joinToString { it.model.toString() }}) FOR SHARE") {
                it.getLong(1) to it.getBoolean(2)
            }.toMap()
            if (lines.any { it.model !in models || it.fullArt && models[it.model] != true })
                throw MarketConflict("invalid_wish")
        }
        ids("DELETE FROM trade_wish WHERE ad_id=? RETURNING id", id)
        for (w in lines) ids("""INSERT INTO trade_wish(ad_id,player_card_id,quantity,is_foil,is_prismatic,is_full_art,is_upgraded,is_maxed)
            VALUES(?,?,?,?,?,?,?,?) RETURNING id""",id,w.model,w.quantity,w.foil,w.prismatic,w.fullArt,w.upgraded,w.maxed).single()
    }

    fun publish(actor: UUID, key: UUID, lot: List<Long>, minutes: Long, beginAt: Instant? = null,
                anonymous: Boolean = false, wishes: List<Wish> = emptyList()): JsonObject {
        val selection = rules.lotIds(lot)
        val lines = merge(wishes)
        val normalized = buildJsonObject {
            putJsonArray("cards") { selection.forEach { add(it.toString()) } }
            put("durationMinutes", minutes)
            put("beginAt", beginAt?.toString())
            put("anonymous", anonymous)
            put("wishes", JsonArray(lines.map(Wish::json)))
        }
        return deadlines.guarded {
            commands.execute(actor,key,"trade.publish",normalized) {
                owners(listOf(actor))
                references(selection)
                if (ids("SELECT 1 FROM user_data WHERE user_id=? FOR UPDATE",actor).isEmpty())
                    throw MarketConflict("missing_profile")
                ids("SELECT id FROM user_card WHERE id IN (${selection.joinToString()}) ORDER BY id FOR UPDATE")
                val at = now()
                val window = rules.publicationWindow(at,beginAt,minutes)
                val phase = if (window.begin > at) AdState.SCHEDULED else AdState.ACTIVE
                val id = ids("""INSERT INTO ad(user_id,state_id,begin_at,end_at,is_anonymous)
                    VALUES(?,?,?,?,?) RETURNING id""",actor,phase.id,window.begin,window.end,anonymous).single()
                ids("INSERT INTO ad_trade VALUES(?) RETURNING ad_id",id).single()
                replace(id,lines)
                cards.publish(this,id,actor,selection)
            }
        }
    }

    fun mutate(actor: UUID, key: UUID, id: Long, version: Long, action: TradeAction,
               target: Target? = null, lot: List<Long> = emptyList(), anonymous: Boolean? = null,
               wishes: List<Wish> = emptyList()): JsonObject {
        val targeted = action !in setOf(TradeAction.CREATE, TradeAction.WISHES, TradeAction.CANCEL)
        val composing = action == TradeAction.CREATE || action == TradeAction.EDIT
        if (targeted != (target != null) || (!composing && (lot.isNotEmpty() || anonymous == true)) ||
            (action != TradeAction.WISHES && wishes.isNotEmpty())) throw MarketConflict("invalid_request")
        val selection = if (composing) rules.lotIds(lot) else emptyList()
        val lines = merge(wishes)
        val visibility: Boolean? = if (action == TradeAction.EDIT) anonymous else (anonymous ?: false)
        val normalized = buildJsonObject {
            put("id",id.toString())
            put("version",version.toString())
            target?.let { put("offer",it.id.toString()); put("offerVersion",it.version.toString()) }
            putJsonArray("cards") { selection.forEach { add(it.toString()) } }
            put("anonymous",visibility)
            put("wishes",JsonArray(lines.map(Wish::json)))
        }
        try {
            return deadlines.guarded {
                commands.execute(actor,key,"trade.$action",normalized) {
                    val root = deadlines.current(this,id,actor,selection)
                    if (root.type != MarketType.TRADE) throw MarketConflict("missing_ad")
                    val seller = tradeSeller(id,actor,root.state)
                    val offer = target?.let {
                        query("SELECT version,user_id,state_id,is_anonymous FROM trade_offer WHERE ad_id=? AND id=?",id,it.id) { row ->
                            TradeOffer(it.id,row.getLong(1),row.getObject(2,UUID::class.java),OfferState.from(row.getLong(3)),row.getBoolean(4))
                        }.singleOrNull() ?: throw MarketConflict("selection_changed")
                    }
                    val allowed = when (action) {
                        TradeAction.WISHES -> actor == seller && root.state != AdState.AWAITING_DECISION
                        TradeAction.CANCEL -> actor == seller
                        TradeAction.CREATE -> actor != seller && root.state == AdState.ACTIVE
                        else -> offer?.permits(action,actor,seller,root.state) == true
                    }
                    if (!allowed) throw MarketConflict("forbidden")
                    if (root.version != version || offer?.version != target?.version) throw MarketConflict("version_changed")
                    when (action) {
                        TradeAction.WISHES -> { replace(id,lines); revise(id) }
                        TradeAction.CANCEL -> finish(id,seller,null,cancelled = true)
                        TradeAction.CREATE, TradeAction.EDIT -> propose(root,seller,actor,offer,selection,visibility)
                        TradeAction.VALIDATE -> {
                            cards.validate(this,id,offer!!.id,offer.version)
                            events += Invalidation("validated",offer.author,id)
                            signals += MarketRealtimeSignal("alerts.changed", "PRIVATE", recipients = setOf(seller))
                            signals += MarketRealtimeSignal("alerts.changed", "PRIVATE", recipients = setOf(offer.author))
                            signals += MarketRealtimeSignal("toast", "PRIVATE", recipients = setOf(offer.author), adId = id, adType = MarketType.TRADE.name, version = root.version + 1, offerId = offer.id, toastKind = "offer_validated")
                        }
                        TradeAction.REJECT, TradeAction.WITHDRAW -> {
                            val withdraw = action == TradeAction.WITHDRAW
                            captureAd(id)
                            cards.releaseOffer(this,id,offer!!.id,withdraw)
                            signals += MarketRealtimeSignal("alerts.changed", "PRIVATE", recipients = setOf(seller))
                            signals += MarketRealtimeSignal("alerts.changed", "PRIVATE", recipients = setOf(offer.author))
                            if (!withdraw) {
                                events += Invalidation("rejected",offer.author,id)
                                signals += MarketRealtimeSignal("toast", "PRIVATE", recipients = setOf(offer.author), adId = id, adType = MarketType.TRADE.name, version = root.version + 1, offerId = offer.id, toastKind = "offer_rejected")
                            }
                            if (root.state == AdState.AWAITING_DECISION) {
                                if (validated(id).isEmpty()) {
                                    finish(id,seller,null,extraRecipients = setOf(offer.author))
                                } else {
                                    signals += MarketRealtimeSignal("ad.access_lost", "PRIVATE", recipients = setOf(offer.author), adId = id, adType = MarketType.TRADE.name)
                                }
                            }
                        }
                        TradeAction.ACCEPT -> finish(id,seller,offer!!)
                    }
                }
            }
        } catch (e: MarketConflict) {
            if (e.code == "phase_changed") marketWrite(clock = clock) { visibleTrade(id,actor) }
            throw e
        }
    }

    private fun MarketTx.propose(root: Deadline, seller: UUID, actor: UUID, offer: TradeOffer?,
                                 selection: List<Long>, anonymous: Boolean?) {
        val id = root.id
        if (ids("SELECT 1 FROM user_data WHERE user_id=?",actor).isEmpty()) throw MarketConflict("missing_profile")
        cards.checkProposal(this,id,actor,selection)
        if (repeated(id,actor,selection)) throw MarketConflict("previously_rejected")
        val at = root.effectiveAt
        val offerId = if (offer == null) {
            ids("""INSERT INTO trade_offer(ad_id,user_id,state_id,created_at,updated_at,is_anonymous)
                VALUES(?,?,1,?,?,?) RETURNING id""",id,actor,at,at,anonymous ?: false).single()
        } else {
            if (ids("SELECT user_card_id FROM to_form WHERE trade_offer_id=? ORDER BY user_card_id",offer.id) == selection)
                throw MarketConflict("unchanged")
            val nextAnonymous = anonymous ?: offer.anonymous
            ids("DELETE FROM to_form WHERE trade_offer_id=? RETURNING user_card_id",offer.id)
            ids("""UPDATE trade_offer SET version=version+1,updated_at=greatest(updated_at,?),is_anonymous=?
                WHERE id=? RETURNING id""",at,nextAnonymous,offer.id).single()
        }
        ids("INSERT INTO to_form SELECT ?,id FROM user_card WHERE id IN (${selection.joinToString()}) RETURNING user_card_id",offerId)
        val newVersion = revise(id)
        events += Invalidation("received",seller,id)
        signals += MarketRealtimeSignal("alerts.changed", "PRIVATE", recipients = setOf(seller))
        signals += MarketRealtimeSignal("alerts.changed", "PRIVATE", recipients = setOf(actor))
        signals += MarketRealtimeSignal("toast", "PRIVATE", recipients = setOf(seller), adId = id, adType = MarketType.TRADE.name, version = newVersion, offerId = offerId, toastKind = "offer_received")
    }

    private fun MarketTx.validated(id: Long) =
        query("SELECT id,version,user_id FROM trade_offer WHERE ad_id=? AND state_id=2 ORDER BY id",id) {
            TradeOffer(it.getLong(1),it.getLong(2),it.getObject(3,UUID::class.java),OfferState.VALIDATED)
        }

    private fun MarketTx.advance(root: Deadline) {
        val id = root.id
        if (root.state == AdState.SCHEDULED) {
            ids("UPDATE ad SET state_id=2 WHERE id=? RETURNING id",id).single()
            revise(id)
            return
        }
        val seller = query("SELECT user_id FROM ad WHERE id=?",id) { it.getObject(1,UUID::class.java) }.single()
        // Pending lots never held a lock. Reject in one statement before counting.
        if (root.state == AdState.ACTIVE) rejectPending(id)
        val live = validated(id)
        if (root.state == AdState.ACTIVE && live.size > 1) {
            ids("UPDATE ad SET state_id=3,decision_at=? WHERE id=? RETURNING id",root.window.decision(rules),id).single()
            val newVersion = revise(id)
            val authorized = (live.map { it.author } + seller).toSet()
            val excludedAuthors = query("SELECT DISTINCT user_id FROM trade_offer WHERE ad_id=?", id) { it.getObject(1, UUID::class.java) }
                .filter { it !in authorized }
            signals += MarketRealtimeSignal("ad.updated", "PRIVATE", recipients = authorized, adId = id, adType = MarketType.TRADE.name, version = newVersion, state = AdState.AWAITING_DECISION.name)
            signals += MarketRealtimeSignal("ad.access_lost", "PUBLIC", excludeRecipients = authorized, adId = id)
            for (user in authorized) {
                events += Invalidation("decision",user,id)
                signals += MarketRealtimeSignal("alerts.changed", "PRIVATE", recipients = setOf(user))
                signals += MarketRealtimeSignal("toast", "PRIVATE", recipients = setOf(user), adId = id, adType = MarketType.TRADE.name, version = newVersion, toastKind = "decision")
            }
            for (user in excludedAuthors) {
                signals += MarketRealtimeSignal("alerts.changed", "PRIVATE", recipients = setOf(user))
            }
        } else finish(id,seller,live.singleOrNull(),remaining = live)
    }

    private fun MarketTx.rejectPending(id: Long, except: Long? = null, cancelled: Boolean = false) {
        val topic = if (cancelled) "cancelled" else "rejected"
        val toastKind = if (cancelled) "cancelled" else "offer_rejected"
        query("""UPDATE trade_offer SET state_id=3,version=version+1,updated_at=greatest(updated_at,?)
            WHERE ad_id=? AND state_id=1 AND id IS DISTINCT FROM ? RETURNING user_id""",now(),id,except) {
            it.getObject(1,UUID::class.java)
        }.forEach {
            events += Invalidation(topic,it,id)
            signals += MarketRealtimeSignal("alerts.changed", "PRIVATE", recipients = setOf(it))
            signals += MarketRealtimeSignal("toast", "PRIVATE", recipients = setOf(it), adId = id, adType = MarketType.TRADE.name, toastKind = toastKind)
        }
    }

    private fun MarketTx.finish(id: Long, seller: UUID, winner: TradeOffer?, cancelled: Boolean = false,
                                remaining: List<TradeOffer>? = null, extraRecipients: Set<UUID> = emptySet()) {
        val snap = captureAd(id)
        val allOfferAuthors = query("SELECT DISTINCT user_id FROM trade_offer WHERE ad_id=?", id) { it.getObject(1, UUID::class.java) }.toSet()
        if (remaining == null) rejectPending(id,winner?.id,cancelled)
        val others = (remaining ?: validated(id)).filter { it.id != winner?.id }
        cards.releaseValidations(this,id,others.map { it.id })
        val topic = if (cancelled) "cancelled" else "rejected"
        val toastKind = if (cancelled) "cancelled" else "offer_rejected"
        for (other in others) {
            events += Invalidation(topic,other.author,id)
            signals += MarketRealtimeSignal("alerts.changed", "PRIVATE", recipients = setOf(other.author))
            signals += MarketRealtimeSignal("toast", "PRIVATE", recipients = setOf(other.author), adId = id, adType = MarketType.TRADE.name, toastKind = toastKind)
        }
        if (winner == null) cards.unsold(this,id,cancelled)
        else {
            val sale = ids("SELECT player_card_id FROM to_sell JOIN user_card ON id=user_card_id WHERE ad_id=? ORDER BY id",id)
            val payment = ids("SELECT player_card_id FROM to_form JOIN user_card ON id=user_card_id WHERE trade_offer_id=? ORDER BY id",winner.id)
            cards.transfer(this,id,winner.author,winner.id)
            val event = UUID.randomUUID()
            notices.record(this,event,seller,Outcome.TRADE_COMPLETED,payment,given=sale)
            notices.record(this,event,winner.author,Outcome.TRADE_COMPLETED,sale,given=payment)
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
        events.removeAll { it.ad == id && it.topic in setOf("decision","ad") }
        ids("DELETE FROM ad WHERE id=? RETURNING id",id).single()
    }
}
