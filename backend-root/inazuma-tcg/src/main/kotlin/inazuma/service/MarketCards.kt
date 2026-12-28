package com.example.inazuma.service

import java.time.Instant
import java.util.UUID

internal enum class CardBlock { UNAVAILABLE, ENGAGED, COOLDOWN, INCOMPATIBLE }

private fun Collection<Long>.sqlList() = if (isEmpty()) "NULL" else joinToString()

// Under the graph lock, capture the parents before a cascade can remove the associations.
internal class CardReferences(
    private val roots: Set<Long>,
    private val offers: Set<Long>
) {
    val hasOffers: Boolean get() = offers.isNotEmpty()

    fun changed(tx: MarketTx, created: Long? = null) = with(tx) {
        if (offers.isNotEmpty()) ids("""UPDATE trade_offer SET version=version+1,
            updated_at=greatest(updated_at,?) WHERE id IN (${offers.sqlList()}) RETURNING id""", now())
        roots.forEach { if (it != created) revise(it) }
        if (created != null) events += Invalidation("ad", ad = created)
    }
}

internal fun MarketTx.references(cards: Collection<Long>, root: Long? = null): CardReferences {
    check(graph || evolution)
    val list = cards.sqlList()
    val offers = query("""SELECT DISTINCT o.ad_id,o.id FROM trade_offer o JOIN to_form f ON f.trade_offer_id=o.id
        WHERE f.user_card_id IN ($list)""") { it.getLong(1) to it.getLong(2) }
    val roots = (ids("SELECT ad_id FROM to_sell WHERE user_card_id IN ($list)") +
        offers.map { it.first } + listOfNotNull(root)).toSortedSet()
    if (roots.isNotEmpty()) {
        val parents = roots.sqlList()
        ids("SELECT id FROM ad WHERE id IN ($parents) ORDER BY id FOR UPDATE")
        for (table in listOf("ad_auction", "ad_trade"))
            ids("SELECT ad_id FROM $table WHERE ad_id IN ($parents) ORDER BY ad_id FOR UPDATE")
        ids("SELECT id FROM trade_offer WHERE ad_id IN ($parents) ORDER BY id FOR UPDATE")
    }
    return CardReferences(roots, offers.map { it.second }.toSet())
}

internal fun MarketTx.played(owner: UUID, cards: List<Long>) {
    require(cards.isNotEmpty() && cards.distinct().size == cards.size)
    owners(listOf(owner))
    val refs = references(cards)
    val list = cards.sqlList()
    if (ids("SELECT id FROM user_card WHERE user_id=? AND id IN ($list) ORDER BY id FOR UPDATE", owner).size != cards.size)
        throw MarketConflict("selection_changed")
    check(ids("UPDATE user_card SET matches_played=matches_played+1 WHERE id IN ($list) RETURNING id").size == cards.size)
    refs.changed(this)
    events += Invalidation("inventory", owner)
}

// Do not let a cascade erase evidence needed for the seller cooldown.
// Destructive non-market actions must wait for the worker and be resubmitted.
internal fun MarketTx.protectExpiry(cards: Collection<Long>, destroying: Boolean = false, except: Long? = null) {
    val states = if (destroying) "1,3" else "1"
    val due = ids("""SELECT a.id FROM ad a JOIN trade_offer o ON a.id=o.ad_id
        JOIN to_form f ON o.id=f.trade_offer_id WHERE f.user_card_id IN (${cards.sqlList()})
        AND o.state_id IN ($states) AND o.id IS DISTINCT FROM ? AND a.state_id=2 AND a.end_at<=?
        ORDER BY a.end_at,a.id LIMIT 1""", except, now()).firstOrNull() ?: return
    if (destroying) throw MarketConflict("selection_changed")
    throw MarketDeadlines.Due(due)
}

internal class MarketCards(private val rules: MarketRules) {
    private data class Lot(val owner: UUID, val cards: List<Long>, val offer: Long? = null, val locked: Boolean = true)

    private fun MarketTx.seller(ad: Long): Lot {
        val owner = query("SELECT user_id FROM ad WHERE id=?", ad) { it.getObject(1,UUID::class.java) }
            .singleOrNull() ?: throw MarketConflict("missing_ad")
        return Lot(owner, ids("SELECT user_card_id FROM to_sell WHERE ad_id=?", ad))
    }

    private fun MarketTx.proposal(ad: Long, offer: Long): Lot {
        val (owner, state) = query("SELECT user_id,state_id FROM trade_offer WHERE id=? AND ad_id=?", offer, ad) {
            it.getObject(1,UUID::class.java) to OfferState.from(it.getLong(2))
        }.singleOrNull() ?: throw MarketConflict("selection_changed")
        if (state !in setOf(OfferState.PENDING, OfferState.VALIDATED)) throw MarketConflict("selection_changed")
        return Lot(owner, ids("SELECT user_card_id FROM to_form WHERE trade_offer_id=?", offer),
            offer, state == OfferState.VALIDATED)
    }

    private fun checkSize(cards: List<Long>) {
        if (cards.size !in 1..rules.lot || cards.distinct().size != cards.size) throw MarketConflict("invalid_lot")
    }

    // One batch read for the selector. No history or other owner's identity in the result.
    fun unavailable(tx: MarketTx, owner: UUID, cards: List<Long>, publication: Boolean, recipient: UUID? = null) =
        with(tx) {
            val result = cards.associateWith { CardBlock.UNAVAILABLE }.toMutableMap()
            query("""SELECT id,is_locked,sale_available_at>?,
                EXISTS(SELECT FROM user_card_owner WHERE user_card_id=c.id AND user_id=?)
                FROM user_card c WHERE user_id=? AND id IN (${cards.sqlList()})""", now(), recipient, owner) {
                val id = it.getLong(1)
                when {
                    it.getBoolean(2) -> result[id] = CardBlock.ENGAGED
                    publication && it.getBoolean(3) -> result[id] = CardBlock.COOLDOWN
                    it.getBoolean(4) -> result[id] = CardBlock.INCOMPATIBLE
                    else -> result.remove(id)
                }
            }
            result.toMap()
        }

    private fun MarketTx.verify(lot: Lot, ad: Long, recipient: UUID?, publication: Boolean = false) {
        val list = lot.cards.sqlList()
        val sellers = ids("SELECT ad_id FROM to_sell WHERE user_card_id IN ($list)")
        val commitments = ids("""SELECT o.id FROM trade_offer o JOIN to_form f ON f.trade_offer_id=o.id
            WHERE f.user_card_id IN ($list) AND o.state_id=${OfferState.VALIDATED.id}""")
        val expected = if (lot.locked) lot.cards.size else 0
        if (sellers.size + commitments.size != expected ||
            sellers.any { lot.offer != null || it != ad } || commitments.any { it != lot.offer })
            throw MarketConflict("card_engaged")
        if (ids("""SELECT id FROM user_card c WHERE id IN ($list) AND user_id=? AND is_locked=?
            AND (NOT ? OR sale_available_at IS NULL OR sale_available_at<=?)
            AND NOT EXISTS(SELECT FROM user_card_owner WHERE user_card_id=c.id AND user_id=?)""",
                lot.owner, lot.locked, publication, now(), recipient).size != lot.cards.size)
            throw MarketConflict("unavailable")
    }

    private fun MarketTx.prepare(ad: Long, lots: List<Lot>, extra: UUID? = null): CardReferences {
        check(graph)
        lots.forEach { checkSize(it.cards) }
        val cards = lots.flatMap { it.cards }
        if (cards.distinct().size != cards.size) throw MarketConflict("invalid_lot")
        owners(lots.map { it.owner } + listOfNotNull(extra))
        val refs = references(cards, ad)
        ids("SELECT id FROM user_card WHERE id IN (${cards.sqlList()}) ORDER BY id FOR UPDATE")
        return refs
    }

    private fun MarketTx.clearOthers(lot: Lot) {
        protectExpiry(lot.cards, except = lot.offer)
        // Capture affected sellers & offer authors BEFORE silent deletion of concurrent PENDING offers.
        val affected = query(
            """SELECT DISTINCT o.user_id, a.user_id FROM trade_offer o
               JOIN to_form f ON o.id=f.trade_offer_id
               JOIN ad a ON a.id=o.ad_id
               WHERE o.state_id=${OfferState.PENDING.id} AND o.id IS DISTINCT FROM ?
               AND f.user_card_id IN (${lot.cards.sqlList()})""",
            lot.offer
        ) { it.getObject(1, UUID::class.java) to it.getObject(2, UUID::class.java) }
        ids("""DELETE FROM trade_offer o USING to_form f WHERE o.id=f.trade_offer_id
            AND o.state_id=${OfferState.PENDING.id} AND o.id IS DISTINCT FROM ?
            AND f.user_card_id IN (${lot.cards.sqlList()}) RETURNING o.id""", lot.offer)
        for ((offerAuthor, adSeller) in affected) {
            signals += MarketRealtimeSignal("alerts.changed", "PRIVATE", recipients = setOf(offerAuthor))
            signals += MarketRealtimeSignal("alerts.changed", "PRIVATE", recipients = setOf(adSeller))
        }
    }

    fun publish(tx: MarketTx, ad: Long, owner: UUID, cards: List<Long>) = with(tx) {
        val current = seller(ad)
        if (current.owner != owner || current.cards.isNotEmpty()) throw MarketConflict("selection_changed")
        if (cards.size != 1 && ids("SELECT ad_id FROM ad_trade WHERE ad_id=?", ad).isEmpty())
            throw MarketConflict("invalid_lot")
        val lot = Lot(owner, cards, locked = false)
        val refs = prepare(ad, listOf(lot))
        verify(lot, ad, null, publication = true)
        clearOthers(lot)
        val list = cards.sqlList()
        ids("INSERT INTO to_sell SELECT ?,id FROM user_card WHERE id IN ($list) RETURNING user_card_id", ad)
        ids("UPDATE user_card SET is_locked=true WHERE id IN ($list) RETURNING id")
        refs.changed(this, created = ad)
        events += Invalidation("inventory", owner)
    }

    fun checkProposal(tx: MarketTx, ad: Long, owner: UUID, cards: List<Long>) = with(tx) {
        val sale = seller(ad)
        verify(sale, ad, owner)
        verify(Lot(owner, cards, locked = false), ad, sale.owner)
    }

    fun validate(tx: MarketTx, ad: Long, offer: Long, expected: Long) = with(tx) {
        val sale = seller(ad)
        val lot = proposal(ad, offer)
        if (lot.locked || sale.owner == lot.owner) throw MarketConflict("selection_changed")
        val refs = prepare(ad, listOf(sale, lot))
        verify(sale, ad, lot.owner)
        verify(lot, ad, sale.owner)
        if (ids("UPDATE trade_offer SET state_id=? WHERE id=? AND version=? RETURNING id",
                OfferState.VALIDATED.id, offer, expected).isEmpty()) throw MarketConflict("selection_changed")
        clearOthers(lot)
        ids("UPDATE user_card SET is_locked=true WHERE id IN (${lot.cards.sqlList()}) RETURNING id")
        refs.changed(this)
        events += Invalidation("inventory", lot.owner)
    }

    fun releaseOffer(tx: MarketTx, ad: Long, offer: Long, withdraw: Boolean) = with(tx) {
        val lot = proposal(ad, offer)
        val refs = prepare(ad, listOf(lot))
        if (lot.locked) {
            verify(lot, ad, null)
            ids("UPDATE user_card SET is_locked=false WHERE id IN (${lot.cards.sqlList()}) RETURNING id")
            events += Invalidation("inventory", lot.owner)
        }
        if (withdraw) ids("DELETE FROM trade_offer WHERE id=? RETURNING id", offer).single()
        else ids("UPDATE trade_offer SET state_id=? WHERE id=? RETURNING id", OfferState.REJECTED.id, offer).single()
        // A pending withdrawal/refusal changes no card and no other proposal.
        if (lot.locked) refs.changed(this)
        else CardReferences(setOf(ad),setOf(offer)).changed(this)
    }

    // Terminal batch under the same graph, owner and root locks as releaseOffer.
    // Reject the whole transition if even one commitment cannot be justified.
    fun releaseValidations(tx: MarketTx, ad: Long, offers: List<Long>) = with(tx) {
        if (offers.isEmpty()) return@with
        val list = offers.sqlList()
        val rows = query("""SELECT o.id,o.user_id,f.user_card_id FROM trade_offer o
            JOIN to_form f ON f.trade_offer_id=o.id
            WHERE o.ad_id=? AND o.id IN ($list) AND o.state_id=2""",ad) {
            Triple(it.getLong(1),it.getObject(2,UUID::class.java),it.getLong(3))
        }.groupBy { it.first }
        val lots = offers.map { id ->
            val members = rows[id] ?: throw MarketConflict("selection_changed")
            Lot(members.first().second,members.map { it.third },id)
        }
        val refs = prepare(ad,lots)
        val released = ids("""UPDATE user_card c SET is_locked=false
            FROM trade_offer o JOIN to_form f ON f.trade_offer_id=o.id
            WHERE o.id IN ($list) AND c.id=f.user_card_id AND c.user_id=o.user_id AND c.is_locked
            AND NOT EXISTS(SELECT FROM to_sell WHERE user_card_id=c.id)
            AND NOT EXISTS(SELECT FROM to_form x JOIN trade_offer y ON x.trade_offer_id=y.id
                WHERE x.user_card_id=c.id AND y.state_id=2 AND y.id<>o.id) RETURNING c.id""")
        if (released.size != lots.sumOf { it.cards.size }) throw MarketConflict("card_engaged")
        check(ids("UPDATE trade_offer SET state_id=3 WHERE id IN ($list) RETURNING id").size == offers.size)
        refs.changed(this)
        lots.forEach { events += Invalidation("inventory",it.owner) }
    }

    private fun MarketTx.requireReleased(ad: Long, selected: Long? = null) {
        if (ids("SELECT id FROM trade_offer WHERE ad_id=? AND state_id=? AND id IS DISTINCT FROM ?",
                ad, OfferState.VALIDATED.id, selected).isNotEmpty()) throw MarketConflict("offer_engaged")
    }

    fun unsold(tx: MarketTx, ad: Long, cancelled: Boolean) = with(tx) {
        val lot = seller(ad)
        prepare(ad, listOf(lot))
        verify(lot, ad, null)
        requireReleased(ad)
        check(settled[ad] == null)
        check(ids("SELECT ad_id FROM ad_auction WHERE ad_id=? AND current_price IS NOT NULL",ad).isEmpty())
        val delay = cancelled || ids("""SELECT id FROM ad WHERE id=? AND
            (state_id=${AdState.AWAITING_DECISION.id} OR EXISTS(SELECT FROM ad_auction WHERE ad_id=ad.id)
            OR EXISTS(SELECT FROM trade_offer WHERE ad_id=ad.id))""", ad).isNotEmpty()
        update(lot, null, now(), delay)
        closing += ad
    }

    fun transfer(tx: MarketTx, ad: Long, buyer: UUID, offer: Long? = null) = with(tx) {
        val sale = seller(ad)
        val other = offer?.let { proposal(ad, it) }
        if (buyer == sale.owner || (other != null && other.owner != buyer) ||
            (other == null && (sale.cards.size != 1 || ids("SELECT ad_id FROM ad_auction WHERE ad_id=?", ad).isEmpty())))
            throw MarketConflict("selection_changed")
        if (other == null) check(settled[ad] == buyer)
        requireReleased(ad,offer)
        val refs = prepare(ad, listOfNotNull(sale, other), buyer)
        verify(sale, ad, buyer)
        if (other != null) verify(other, ad, sale.owner)
        val at = now()
        clearOthers(sale)
        if (other != null) clearOthers(other)
        update(sale, buyer, at, true)
        if (other != null) update(other, sale.owner, at, true)
        refs.changed(this)
        closing += ad
    }

    private fun MarketTx.update(lot: Lot, recipient: UUID?, at: Instant, delay: Boolean) {
        val changes = if (recipient == null) "" else ",user_id=?,obtained_at=?,is_favorite=false"
        val args = mutableListOf<Any?>(delay, at + rules.cooldown)
        if (recipient != null) args.addAll(listOf(recipient, at))
        check(ids("""UPDATE user_card SET is_locked=false,
            sale_available_at=CASE WHEN ? THEN ? ELSE sale_available_at END $changes
            WHERE id IN (${lot.cards.sqlList()}) RETURNING id""", *args.toTypedArray()).size == lot.cards.size)
        for (user in listOfNotNull(lot.owner, recipient)) events += Invalidation("inventory", user)
        if (recipient != null) events += Invalidation("lineups", lot.owner)
    }
}
