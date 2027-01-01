package com.example.inazuma.service

import com.example.inazuma.repository.InventoryTechniqueRepository
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.util.UUID

internal enum class CardBlock { UNAVAILABLE, ENGAGED, COOLDOWN, INCOMPATIBLE }
internal enum class TechniqueBlock { INSUFFICIENT, INCOMPATIBLE, CAPACITY }

internal data class TechniqueQty(val cardId: Long, val quantity: Int) {
    init {
        require(cardId > 0 && quantity > 0)
    }

    fun json() = buildJsonObject {
        put("techniqueCardId", cardId.toString())
        put("quantity", quantity.toString())
    }
}

internal fun Collection<Long>.sqlList() = if (isEmpty()) "NULL" else joinToString()

internal fun MarketTx.lockTechniqueStocks(pairs: Collection<Pair<UUID, Long>>) {
    if (pairs.isEmpty()) return
    val byOwner = pairs.distinct()
        .groupBy({ it.first }, { it.second })
        .toSortedMap(compareBy { it.toString() })
    for ((owner, models) in byOwner) {
        val sorted = models.filter { it > 0 }.distinct().sorted()
        if (sorted.isEmpty()) continue
        ids(
            """SELECT card_id FROM inventory_technique WHERE user_id=?
               AND card_id IN (${sorted.joinToString()}) ORDER BY card_id FOR UPDATE""",
            owner
        )
    }
}

// Under the graph lock, capture the parents before a cascade can remove the associations.
internal class CardReferences(
    private val roots: Set<Long>,
    private val offers: Set<Long>
) {
    val hasOffers: Boolean get() = offers.isNotEmpty()

    fun changed(tx: MarketTx, created: Long? = null) = with(tx) {
        if (offers.isNotEmpty()) ids("""UPDATE trade_offer SET version=version+1,
            updated_at=greatest(updated_at,?) WHERE id IN (${offers.sqlList()}) RETURNING id""", now())
        roots.forEach { if (it != created && it !in closing) revise(it) }
        if (created != null) events += Invalidation("ad", ad = created)
    }
}

internal fun MarketTx.references(
    cards: Collection<Long>,
    root: Long? = null,
    techniqueTargets: Collection<Pair<UUID, Set<Long>>> = emptyList()
): CardReferences {
    check(graph || evolution)
    val list = cards.sqlList()
    val offers = if (cards.isEmpty()) emptyList() else query(
        """SELECT DISTINCT o.ad_id,o.id FROM trade_offer o JOIN to_form f ON f.trade_offer_id=o.id
           WHERE f.user_card_id IN ($list)"""
    ) { it.getLong(1) to it.getLong(2) }
    val techRoots = mutableSetOf<Long>()
    for ((owner, models) in techniqueTargets) {
        val valid = models.filter { it > 0 }.sorted()
        if (valid.isEmpty()) continue
        techRoots += ids(
            """SELECT DISTINCT o.ad_id FROM trade_offer o JOIN to_form_technique f ON f.trade_offer_id=o.id
               WHERE o.user_id=? AND o.state_id=${OfferState.PENDING.id}
                 AND f.technique_card_id IN (${valid.joinToString()})""",
            owner
        )
    }
    val sellRoots = if (cards.isEmpty()) emptyList() else ids("SELECT ad_id FROM to_sell WHERE user_card_id IN ($list)")
    val changedRoots = (sellRoots + offers.map { it.first } + listOfNotNull(root)).toSortedSet()
    val lockRoots = (changedRoots + techRoots).toSortedSet()
    if (lockRoots.isNotEmpty()) {
        val parents = lockRoots.sqlList()
        ids("SELECT id FROM ad WHERE id IN ($parents) ORDER BY id FOR UPDATE")
        for (table in listOf("ad_auction", "ad_trade"))
            ids("SELECT ad_id FROM $table WHERE ad_id IN ($parents) ORDER BY ad_id FOR UPDATE")
        ids("SELECT id FROM trade_offer WHERE ad_id IN ($parents) ORDER BY id FOR UPDATE")
    }
    return CardReferences(changedRoots, offers.map { it.second }.toSet())
}

// Re-evaluate each affected PENDING offer individually against the final state after F drops.
// Physically deletes only impossible offers (with both families), never turns deletion into rejection.
internal fun MarketTx.prunePendingTechniques(
    inventory: InventoryTechniqueRepository,
    owner: UUID,
    models: Set<Long>,
    exceptOffer: Long? = null,
    createdAd: Long? = null,
    destroying: Boolean = false
) {
    val sortedModels = models.filter { it > 0 }.sorted()
    if (sortedModels.isEmpty()) return
    check(graph)
    val candidates = query(
        """SELECT DISTINCT o.id, o.ad_id, a.user_id
           FROM trade_offer o
           JOIN to_form_technique f ON f.trade_offer_id = o.id
           JOIN ad a ON a.id = o.ad_id
           WHERE o.user_id = ? AND o.state_id = ${OfferState.PENDING.id}
             AND o.id IS DISTINCT FROM ?
             AND f.technique_card_id IN (${sortedModels.joinToString()})
           ORDER BY o.ad_id, o.id""",
        owner, exceptOffer
    ) { Triple(it.getLong(1), it.getLong(2), it.getObject(3, UUID::class.java)) }
    if (candidates.isEmpty()) return

    val adIds = candidates.map { it.second }.distinct().sorted()
    val adList = adIds.joinToString()
    ids("SELECT id FROM ad WHERE id IN ($adList) ORDER BY id FOR UPDATE")
    ids("SELECT ad_id FROM ad_trade WHERE ad_id IN ($adList) ORDER BY ad_id FOR UPDATE")
    ids("SELECT id FROM trade_offer WHERE ad_id IN ($adList) ORDER BY id FOR UPDATE")

    val at = now()
    val finalStock = inventory.getAllForUser(owner, at)
    val candOfferIds = candidates.map { it.first }
    val candList = candOfferIds.joinToString()

    val techLinesByOffer = query(
        "SELECT trade_offer_id, technique_card_id, quantity FROM to_form_technique WHERE trade_offer_id IN ($candList)"
    ) { Triple(it.getLong(1), it.getLong(2), it.getInt(3)) }.groupBy({ it.first }, { it.second to it.third })

    val badPlayerOffers = ids(
        """SELECT DISTINCT f.trade_offer_id FROM to_form f
           JOIN user_card c ON c.id = f.user_card_id
           WHERE f.trade_offer_id IN ($candList) AND (c.user_id <> ? OR c.is_locked)""",
        owner
    ).toSet()

    val impossible = candidates.filter { (offerId, _, _) ->
        offerId in badPlayerOffers ||
            techLinesByOffer[offerId].orEmpty().any { (cardId, qty) ->
                qty > (finalStock[cardId]?.tradable ?: 0)
            }
    }
    if (impossible.isEmpty()) return

    val impossibleIds = impossible.map { it.first }
    val impList = impossibleIds.joinToString()
    val dueAd = ids(
        """SELECT a.id FROM ad a JOIN trade_offer o ON a.id = o.ad_id
           WHERE o.id IN ($impList) AND a.state_id = ${AdState.ACTIVE.id} AND a.end_at <= ?
           ORDER BY a.end_at, a.id LIMIT 1""",
        at
    ).firstOrNull()
    if (dueAd != null) {
        if (destroying) throw MarketConflict("selection_changed")
        throw MarketDeadlines.Due(dueAd)
    }

    ids("DELETE FROM trade_offer WHERE id IN ($impList) RETURNING id")
    val affectedAds = impossible.map { it.second }.distinct()
    val affectedSellers = impossible.map { it.third }.distinct()
    for (adId in affectedAds) {
        if (adId != createdAd && adId !in closing) revise(adId)
    }
    signals += MarketRealtimeSignal("alerts.changed", "PRIVATE", recipients = setOf(owner))
    for (seller in affectedSellers) {
        signals += MarketRealtimeSignal("alerts.changed", "PRIVATE", recipients = setOf(seller))
    }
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
    if (cards.isEmpty()) return
    val states = if (destroying) "1,3" else "1"
    val due = ids("""SELECT a.id FROM ad a JOIN trade_offer o ON a.id=o.ad_id
        JOIN to_form f ON o.id=f.trade_offer_id WHERE f.user_card_id IN (${cards.sqlList()})
        AND o.state_id IN ($states) AND o.id IS DISTINCT FROM ? AND a.state_id=2 AND a.end_at<=?
        ORDER BY a.end_at,a.id LIMIT 1""", except, now()).firstOrNull() ?: return
    if (destroying) throw MarketConflict("selection_changed")
    throw MarketDeadlines.Due(due)
}

internal class MarketCards(private val rules: MarketRules) {
    private val inventory = InventoryTechniqueRepository()

    internal data class Lot(
        val owner: UUID,
        val cards: List<Long>,
        val techniques: List<TechniqueQty> = emptyList(),
        val offer: Long? = null,
        val locked: Boolean = true
    ) {
        val totalUnits: Int get() = cards.size + techniques.sumOf { it.quantity }
    }

    internal fun MarketTx.seller(ad: Long): Lot {
        val owner = query("SELECT user_id FROM ad WHERE id=?", ad) { it.getObject(1, UUID::class.java) }
            .singleOrNull() ?: throw MarketConflict("missing_ad")
        val playerCards = ids("SELECT user_card_id FROM to_sell WHERE ad_id=? ORDER BY user_card_id", ad)
        val techs = query(
            "SELECT technique_card_id, quantity FROM to_sell_technique WHERE ad_id=? ORDER BY technique_card_id", ad
        ) { TechniqueQty(it.getLong(1), it.getInt(2)) }
        return Lot(owner, playerCards, techs)
    }

    internal fun MarketTx.proposal(ad: Long, offer: Long): Lot {
        val (owner, state) = query("SELECT user_id,state_id FROM trade_offer WHERE id=? AND ad_id=?", offer, ad) {
            it.getObject(1, UUID::class.java) to OfferState.from(it.getLong(2))
        }.singleOrNull() ?: throw MarketConflict("selection_changed")
        if (state !in setOf(OfferState.PENDING, OfferState.VALIDATED)) throw MarketConflict("selection_changed")
        val playerCards = ids("SELECT user_card_id FROM to_form WHERE trade_offer_id=? ORDER BY user_card_id", offer)
        val techs = query(
            "SELECT technique_card_id, quantity FROM to_form_technique WHERE trade_offer_id=? ORDER BY technique_card_id",
            offer
        ) { TechniqueQty(it.getLong(1), it.getInt(2)) }
        return Lot(owner, playerCards, techs, offer, state == OfferState.VALIDATED)
    }

    private fun checkSize(lot: Lot, auction: Boolean = false) {
        val max = if (auction) 1 else rules.lot
        if (lot.totalUnits !in 1..max || lot.cards.distinct().size != lot.cards.size ||
            lot.techniques.map { it.cardId }.distinct().size != lot.techniques.size)
            throw MarketConflict("invalid_lot")
        if (auction && lot.totalUnits != 1) throw MarketConflict("invalid_lot")
    }

    private fun checkOverlap(sale: Lot, other: Lot) {
        val saleModels = sale.techniques.mapTo(mutableSetOf()) { it.cardId }
        if (other.techniques.any { it.cardId in saleModels }) throw MarketConflict("invalid_lot")
    }

    // Verify recipient O and H capacity against Int.MAX_VALUE.
    // Engagement time -> MarketConflict("capacity_exceeded"); Settlement time -> CapacityOverflowException.
    fun checkReceptionCapacity(
        tx: MarketTx,
        ad: Long,
        incoming: List<Triple<UUID, Long, Int>>,
        atSettlement: Boolean,
        offerId: Long? = null
    ) = with(tx) {
        if (incoming.isEmpty()) return@with
        val aggregated = linkedMapOf<Pair<UUID, Long>, Long>()
        for ((recipient, model, qty) in incoming) {
            require(qty > 0)
            val key = recipient to model
            aggregated[key] = Math.addExact(aggregated.getOrDefault(key, 0L), qty.toLong())
        }
        for ((key, qty) in aggregated) {
            val (recipient, model) = key
            val row = query(
                "SELECT quantity_obtained, quantity_held FROM inventory_technique WHERE user_id=? AND card_id=?",
                recipient, model
            ) { it.getInt(1) to it.getInt(2) }.singleOrNull()
            val obtained = row?.first?.toLong() ?: 0L
            val held = row?.second?.toLong() ?: 0L
            val pendingOther = if (atSettlement) 0L else query(
                """SELECT coalesce(sum(st.quantity), 0)
                   FROM ad a
                   JOIN ad_auction x ON x.ad_id = a.id
                   JOIN bid b ON b.auction_id = x.ad_id AND b.amount = x.current_price
                   JOIN to_sell_technique st ON st.ad_id = a.id
                   WHERE b.user_id = ? AND st.technique_card_id = ? AND a.id IS DISTINCT FROM ?""",
                recipient, model, ad
            ) { it.getLong(1) }.single()
            if (obtained + pendingOther + qty > Int.MAX_VALUE.toLong() ||
                held + pendingOther + qty > Int.MAX_VALUE.toLong()) {
                if (atSettlement) throw CapacityOverflowException(ad, recipient, model, qty.toInt(), offerId)
                else throw MarketConflict("capacity_exceeded")
            }
        }
    }

    // One batch read for the selector. No history or other owner's identity in the result.
    fun unavailable(tx: MarketTx, owner: UUID, cards: List<Long>, publication: Boolean, recipient: UUID? = null) =
        with(tx) {
            if (cards.isEmpty()) return@with emptyMap()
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

    fun unavailableTechniques(
        tx: MarketTx,
        owner: UUID,
        techniques: List<TechniqueQty>,
        publication: Boolean,
        sellerTechIds: Set<Long> = emptySet(),
        recipient: UUID? = null
    ): Map<Long, TechniqueBlock> = with(tx) {
        if (techniques.isEmpty()) return@with emptyMap()
        val at = now()
        val stock = inventory.getAllForUser(owner, at)
        val recipientObtained = if (recipient == null) emptyMap() else query(
            """SELECT card_id, quantity_obtained, quantity_held FROM inventory_technique
               WHERE user_id=? AND card_id IN (${techniques.map { it.cardId }.sorted().joinToString()})""",
            recipient
        ) { it.getLong(1) to (it.getInt(2) to it.getInt(3)) }.toMap()
        val result = linkedMapOf<Long, TechniqueBlock>()
        for ((model, qty) in techniques) {
            if (model in sellerTechIds) {
                result[model] = TechniqueBlock.INCOMPATIBLE
                continue
            }
            val current = stock[model]
            val available = if (publication) current?.publishable ?: 0 else current?.tradable ?: 0
            if (qty > available) {
                result[model] = TechniqueBlock.INSUFFICIENT
                continue
            }
            if (recipient != null) {
                val (o, h) = recipientObtained[model] ?: (0 to 0)
                if (o.toLong() + qty > Int.MAX_VALUE.toLong() || h.toLong() + qty > Int.MAX_VALUE.toLong()) {
                    result[model] = TechniqueBlock.CAPACITY
                }
            }
        }
        result
    }

    private fun MarketTx.verify(lot: Lot, ad: Long, recipient: UUID?, publication: Boolean = false) {
        if (lot.cards.isNotEmpty()) {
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
        if (lot.techniques.isNotEmpty()) {
            val models = lot.techniques.mapTo(mutableSetOf()) { it.cardId }
            val stock = TechniqueStock(this, inventory, lot.owner, models)
            for ((model, qty) in lot.techniques) {
                val current = stock.values[model] ?: throw MarketConflict("unavailable")
                if (lot.locked) {
                    if (current.reserved < qty || current.held - current.bound < current.reserved)
                        throw MarketConflict("card_engaged")
                    val persisted = if (lot.offer == null) {
                        ids("SELECT quantity FROM to_sell_technique WHERE ad_id=? AND technique_card_id=?", ad, model)
                    } else {
                        ids("SELECT quantity FROM to_form_technique WHERE trade_offer_id=? AND technique_card_id=?", lot.offer, model)
                    }.singleOrNull()
                    if (persisted != qty.toLong()) throw MarketConflict("card_engaged")
                } else {
                    val available = if (publication) current.publishable else current.tradable
                    if (qty > available) throw MarketConflict("unavailable")
                }
            }
        }
    }

    private fun MarketTx.prepare(
        ad: Long,
        lots: List<Lot>,
        extra: UUID? = null,
        auction: Boolean = false,
        extraStockPairs: Collection<Pair<UUID, Long>> = emptyList(),
        pruneTargets: Collection<Pair<UUID, Set<Long>>> = emptyList()
    ): CardReferences {
        check(graph)
        lots.forEach { checkSize(it, auction) }
        val cards = lots.flatMap { it.cards }
        if (cards.distinct().size != cards.size) throw MarketConflict("invalid_lot")
        owners(lots.map { it.owner } + listOfNotNull(extra))
        val refs = references(cards, ad, pruneTargets)
        if (cards.isNotEmpty()) {
            ids("SELECT id FROM user_card WHERE id IN (${cards.sqlList()}) ORDER BY id FOR UPDATE")
        }
        val stockPairs = lots.flatMap { lot -> lot.techniques.map { lot.owner to it.cardId } } + extraStockPairs
        lockTechniqueStocks(stockPairs)
        return refs
    }

    private fun MarketTx.clearOthers(lot: Lot) {
        if (lot.cards.isEmpty()) return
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

    fun publish(tx: MarketTx, ad: Long, owner: UUID, cards: List<Long>, techniques: List<TechniqueQty> = emptyList()) = with(tx) {
        val current = seller(ad)
        if (current.owner != owner || current.cards.isNotEmpty() || current.techniques.isNotEmpty())
            throw MarketConflict("selection_changed")
        val isAuction = ids("SELECT ad_id FROM ad_trade WHERE ad_id=?", ad).isEmpty()
        val lot = Lot(owner, cards, techniques, locked = false)
        val techModels = techniques.mapTo(mutableSetOf()) { it.cardId }
        val refs = prepare(
            ad, listOf(lot), auction = isAuction,
            pruneTargets = if (techModels.isEmpty()) emptyList() else listOf(owner to techModels)
        )
        verify(lot, ad, null, publication = true)
        clearOthers(lot)
        if (cards.isNotEmpty()) {
            val list = cards.sqlList()
            ids("INSERT INTO to_sell SELECT ?,id FROM user_card WHERE id IN ($list) RETURNING user_card_id", ad)
            ids("UPDATE user_card SET is_locked=true WHERE id IN ($list) RETURNING id")
        }
        for ((model, qty) in techniques) {
            ids("INSERT INTO to_sell_technique(ad_id,technique_card_id,quantity) VALUES(?,?,?) RETURNING technique_card_id",
                ad, model, qty).single()
        }
        if (techModels.isNotEmpty()) {
            prunePendingTechniques(inventory, owner, techModels, createdAd = ad, destroying = false)
        }
        refs.changed(this, created = ad)
        events += Invalidation("inventory", owner)
    }

    fun checkProposal(tx: MarketTx, ad: Long, owner: UUID, cards: List<Long>, techniques: List<TechniqueQty> = emptyList()) = with(tx) {
        val sale = seller(ad)
        val proposed = Lot(owner, cards, techniques, locked = false)
        checkSize(proposed)
        checkOverlap(sale, proposed)
        verify(sale, ad, owner)
        verify(proposed, ad, sale.owner)
        val incoming = sale.techniques.map { Triple(owner, it.cardId, it.quantity) } +
            techniques.map { Triple(sale.owner, it.cardId, it.quantity) }
        checkReceptionCapacity(this, ad, incoming, atSettlement = false)
    }

    fun validate(tx: MarketTx, ad: Long, offer: Long, expected: Long) = with(tx) {
        val sale = seller(ad)
        val lot = proposal(ad, offer)
        if (lot.locked || sale.owner == lot.owner) throw MarketConflict("selection_changed")
        checkOverlap(sale, lot)
        val techModels = lot.techniques.mapTo(mutableSetOf()) { it.cardId }
        val incomingPairs = sale.techniques.map { lot.owner to it.cardId } +
            lot.techniques.map { sale.owner to it.cardId }
        val refs = prepare(
            ad, listOf(sale, lot),
            extraStockPairs = incomingPairs,
            pruneTargets = if (techModels.isEmpty()) emptyList() else listOf(lot.owner to techModels)
        )
        verify(sale, ad, lot.owner)
        verify(lot, ad, sale.owner)
        val incoming = sale.techniques.map { Triple(lot.owner, it.cardId, it.quantity) } +
            lot.techniques.map { Triple(sale.owner, it.cardId, it.quantity) }
        checkReceptionCapacity(this, ad, incoming, atSettlement = false)
        // Take technique delay allocations BEFORE flipping state_id=2 so tradable reflects pre-validation capacity.
        if (lot.techniques.isNotEmpty()) {
            val stock = TechniqueStock(this, inventory, lot.owner, techModels)
            for ((model, qty) in lot.techniques) {
                stock.takeFree(model, qty, offer = offer)
            }
        }
        if (ids("UPDATE trade_offer SET state_id=? WHERE id=? AND version=? RETURNING id",
                OfferState.VALIDATED.id, offer, expected).isEmpty()) throw MarketConflict("selection_changed")
        clearOthers(lot)
        if (lot.cards.isNotEmpty()) {
            ids("UPDATE user_card SET is_locked=true WHERE id IN (${lot.cards.sqlList()}) RETURNING id")
        }
        if (lot.techniques.isNotEmpty()) {
            prunePendingTechniques(inventory, lot.owner, techModels, exceptOffer = offer, destroying = false)
        }
        refs.changed(this)
        events += Invalidation("inventory", lot.owner)
    }

    fun releaseOffer(tx: MarketTx, ad: Long, offer: Long, withdraw: Boolean) = with(tx) {
        val lot = proposal(ad, offer)
        val refs = prepare(ad, listOf(lot))
        if (lot.locked) {
            verify(lot, ad, null)
            if (lot.cards.isNotEmpty()) {
                ids("UPDATE user_card SET is_locked=false WHERE id IN (${lot.cards.sqlList()}) RETURNING id")
            }
            if (lot.techniques.isNotEmpty()) {
                val stock = TechniqueStock(this, inventory, lot.owner, lot.techniques.mapTo(mutableSetOf()) { it.cardId })
                for ((model, _) in lot.techniques) {
                    stock.releaseValidated(model, offer, depart = false)
                }
            }
            events += Invalidation("inventory", lot.owner)
        }
        if (withdraw) ids("DELETE FROM trade_offer WHERE id=? RETURNING id", offer).single()
        else ids("UPDATE trade_offer SET state_id=? WHERE id=? RETURNING id", OfferState.REJECTED.id, offer).single()
        // A pending withdrawal/refusal changes no card and no other proposal.
        if (lot.locked) refs.changed(this)
        else CardReferences(setOf(ad), setOf(offer)).changed(this)
    }

    // Terminal batch under the same graph, owner and root locks as releaseOffer.
    // Validate ALL commitments of both families under lock BEFORE any release, then release atomically.
    fun releaseValidations(tx: MarketTx, ad: Long, offers: List<Long>) = with(tx) {
        if (offers.isEmpty()) return@with
        val distinctOffers = offers.distinct().sorted()
        if (distinctOffers.size != offers.size) throw MarketConflict("selection_changed")
        val list = distinctOffers.sqlList()
        val headers = query(
            "SELECT id, user_id FROM trade_offer WHERE ad_id=? AND id IN ($list) AND state_id=2 ORDER BY id",
            ad
        ) { it.getLong(1) to it.getObject(2, UUID::class.java) }.toMap()
        if (headers.size != distinctOffers.size) throw MarketConflict("selection_changed")

        val playerRows = query(
            "SELECT trade_offer_id, user_card_id FROM to_form WHERE trade_offer_id IN ($list) ORDER BY trade_offer_id, user_card_id"
        ) { it.getLong(1) to it.getLong(2) }.groupBy({ it.first }, { it.second })

        val techRows = query(
            "SELECT trade_offer_id, technique_card_id, quantity FROM to_form_technique WHERE trade_offer_id IN ($list) ORDER BY trade_offer_id, technique_card_id"
        ) { Triple(it.getLong(1), it.getLong(2), it.getInt(3)) }.groupBy({ it.first }, { TechniqueQty(it.second, it.third) })

        val lots = distinctOffers.map { id ->
            val owner = headers[id] ?: throw MarketConflict("selection_changed")
            Lot(owner, playerRows[id].orEmpty(), techRows[id].orEmpty(), id, locked = true)
        }
        val refs = prepare(ad, lots)

        // Phase 1: Re-verify ALL offers and commitments under locks BEFORE mutating any family.
        val lockedHeaders = query(
            "SELECT id, user_id FROM trade_offer WHERE ad_id=? AND id IN ($list) AND state_id=2 ORDER BY id FOR UPDATE",
            ad
        ) { it.getLong(1) to it.getObject(2, UUID::class.java) }.toMap()
        if (lockedHeaders != headers) throw MarketConflict("selection_changed")

        val techTotalsByPair = linkedMapOf<Pair<UUID, Long>, Int>()
        val techStocksByOwner = linkedMapOf<UUID, TechniqueStock>()
        for (lot in lots) {
            try {
                verify(lot, ad, null)
            } catch (e: MarketConflict) {
                if (e.code == "unavailable") throw MarketConflict("card_engaged")
                throw e
            }
            if (lot.techniques.isNotEmpty()) {
                val offerId = lot.offer!!
                val qtyByModel = lot.techniques.associate { it.cardId to it.quantity }
                val allocRows = query(
                    """SELECT d.user_id, d.card_id, a.quantity
                       FROM technique_allocation a
                       JOIN technique_delay d ON d.id = a.delay_id
                       WHERE a.trade_offer_id=?""",
                    offerId
                ) { Triple(it.getObject(1, UUID::class.java), it.getLong(2), it.getInt(3)) }
                val allocSums = linkedMapOf<Long, Int>()
                for ((allocOwner, cardId, qty) in allocRows) {
                    if (allocOwner != lot.owner || qty <= 0 || cardId !in qtyByModel) {
                        throw MarketConflict("card_engaged")
                    }
                    allocSums[cardId] = Math.addExact(allocSums.getOrDefault(cardId, 0), qty)
                }
                for ((cardId, allocTotal) in allocSums) {
                    if (allocTotal > qtyByModel.getValue(cardId)) throw MarketConflict("card_engaged")
                }
                for ((model, qty) in lot.techniques) {
                    val key = lot.owner to model
                    techTotalsByPair[key] = Math.addExact(techTotalsByPair.getOrDefault(key, 0), qty)
                }
            }
        }
        // Aggregate reservation verification per (owner, technique_card_id) across the batch.
        for ((owner, pairs) in techTotalsByPair.entries.groupBy({ it.key.first }, { it.key.second to it.value })) {
            val stock = TechniqueStock(this, inventory, owner, pairs.mapTo(mutableSetOf()) { it.first })
            techStocksByOwner[owner] = stock
            for ((model, totalQty) in pairs) {
                val current = stock.values[model] ?: throw MarketConflict("unavailable")
                if (current.reserved < totalQty || current.held - current.bound < current.reserved) {
                    throw MarketConflict("card_engaged")
                }
            }
        }

        // Phase 2: Atomic release of both families after all commitments are verified.
        val totalPlayerCards = lots.sumOf { it.cards.size }
        if (totalPlayerCards > 0) {
            val released = ids("""UPDATE user_card c SET is_locked=false
                FROM trade_offer o JOIN to_form f ON f.trade_offer_id=o.id
                WHERE o.id IN ($list) AND c.id=f.user_card_id AND c.user_id=o.user_id AND c.is_locked
                AND NOT EXISTS(SELECT FROM to_sell WHERE user_card_id=c.id)
                AND NOT EXISTS(SELECT FROM to_form x JOIN trade_offer y ON x.trade_offer_id=y.id
                    WHERE x.user_card_id=c.id AND y.state_id=2 AND y.id<>o.id) RETURNING c.id""")
            if (released.size != totalPlayerCards) throw MarketConflict("card_engaged")
        }
        for (lot in lots) {
            if (lot.techniques.isNotEmpty()) {
                val stock = techStocksByOwner.getValue(lot.owner)
                for ((model, _) in lot.techniques) {
                    stock.releaseValidated(model, lot.offer!!, depart = false)
                }
            }
        }
        check(ids("UPDATE trade_offer SET state_id=3 WHERE id IN ($list) AND state_id=2 RETURNING id").size == distinctOffers.size)
        refs.changed(this)
        lots.map { it.owner }.distinct().forEach { events += Invalidation("inventory", it) }
    }

    private fun MarketTx.requireReleased(ad: Long, selected: Long? = null) {
        if (ids("SELECT id FROM trade_offer WHERE ad_id=? AND state_id=? AND id IS DISTINCT FROM ?",
                ad, OfferState.VALIDATED.id, selected).isNotEmpty()) throw MarketConflict("offer_engaged")
    }

    fun unsold(tx: MarketTx, ad: Long, cancelled: Boolean, at: Instant = tx.now()) = with(tx) {
        val lot = seller(ad)
        val isAuction = ids("SELECT ad_id FROM ad_auction WHERE ad_id=?", ad).isNotEmpty()
        prepare(ad, listOf(lot), auction = isAuction)
        verify(lot, ad, null)
        requireReleased(ad)
        check(settled[ad] == null)
        check(ids("SELECT ad_id FROM ad_auction WHERE ad_id=? AND current_price IS NOT NULL", ad).isEmpty())
        val delay = cancelled || ids("""SELECT id FROM ad WHERE id=? AND
            (state_id=${AdState.AWAITING_DECISION.id} OR EXISTS(SELECT FROM ad_auction WHERE ad_id=ad.id)
            OR EXISTS(SELECT FROM trade_offer WHERE ad_id=ad.id))""", ad).isNotEmpty()
        if (lot.cards.isNotEmpty()) updatePlayers(lot, null, at, delay)
        if (lot.techniques.isNotEmpty()) {
            if (delay) {
                for ((model, qty) in lot.techniques) {
                    inventory.addDelay(this, lot.owner, model, qty, at + rules.cooldown)
                }
            }
            events += Invalidation("inventory", lot.owner)
        }
        closing += ad
    }

    fun transfer(tx: MarketTx, ad: Long, buyer: UUID, offer: Long? = null, at: Instant = tx.now()) = with(tx) {
        val sale = seller(ad)
        val other = offer?.let { proposal(ad, it) }
        val isAuction = other == null
        if (buyer == sale.owner || (other != null && other.owner != buyer) ||
            (isAuction && (sale.totalUnits != 1 || ids("SELECT ad_id FROM ad_auction WHERE ad_id=?", ad).isEmpty())))
            throw MarketConflict("selection_changed")
        if (isAuction) check(settled[ad] == buyer)
        if (other != null) checkOverlap(sale, other)
        requireReleased(ad, offer)

        val incomingPairs = sale.techniques.map { buyer to it.cardId } +
            other?.techniques.orEmpty().map { sale.owner to it.cardId }
        val pruneTargets = if (other != null && !other.locked && other.techniques.isNotEmpty()) {
            listOf(other.owner to other.techniques.mapTo(mutableSetOf()) { it.cardId })
        } else emptyList()

        val refs = prepare(
            ad, listOfNotNull(sale, other), buyer,
            auction = isAuction,
            extraStockPairs = incomingPairs,
            pruneTargets = pruneTargets
        )
        verify(sale, ad, buyer)
        if (other != null) verify(other, ad, sale.owner)

        // Check reception capacity on BOTH sides BEFORE ANY write (atomic rollback on late overflow).
        val incoming = sale.techniques.map { Triple(buyer, it.cardId, it.quantity) } +
            other?.techniques.orEmpty().map { Triple(sale.owner, it.cardId, it.quantity) }
        checkReceptionCapacity(this, ad, incoming, atSettlement = true, offerId = offer)

        clearOthers(sale)
        if (other != null) clearOthers(other)

        // Player card transfers
        if (sale.cards.isNotEmpty()) updatePlayers(sale, buyer, at, true)
        if (other != null && other.cards.isNotEmpty()) updatePlayers(other, sale.owner, at, true)

        // Technique card transfers (seller -> buyer)
        if (sale.techniques.isNotEmpty()) {
            val sellerStock = TechniqueStock(this, inventory, sale.owner, sale.techniques.mapTo(mutableSetOf()) { it.cardId })
            for ((model, qty) in sale.techniques) {
                val cur = sellerStock.values.getValue(model)
                check(cur.reserved >= qty && cur.held - cur.bound >= cur.reserved)
                ids("""UPDATE inventory_technique SET quantity_held=quantity_held-?
                    WHERE user_id=? AND card_id=? RETURNING card_id""", qty, sale.owner, model).single()
            }
            for ((model, qty) in sale.techniques) {
                inventory.credit(this, buyer, model, qty, obtainedAt = at)
                inventory.addDelay(this, buyer, model, qty, at + rules.cooldown)
            }
            events += Invalidation("inventory", sale.owner)
            events += Invalidation("inventory", buyer)
        }

        // Technique card transfers (offer author -> seller)
        if (other != null && other.techniques.isNotEmpty()) {
            val offerModels = other.techniques.mapTo(mutableSetOf()) { it.cardId }
            val offerStock = TechniqueStock(this, inventory, other.owner, offerModels)
            if (other.locked) {
                for ((model, _) in other.techniques) {
                    offerStock.releaseValidated(model, other.offer!!, depart = true)
                }
            } else {
                for ((model, qty) in other.techniques) {
                    offerStock.takeFree(model, qty, offer = null)
                    ids("""UPDATE inventory_technique SET quantity_held=quantity_held-?
                        WHERE user_id=? AND card_id=? RETURNING card_id""", qty, other.owner, model).single()
                }
            }
            for ((model, qty) in other.techniques) {
                inventory.credit(this, sale.owner, model, qty, obtainedAt = at)
                inventory.addDelay(this, sale.owner, model, qty, at + rules.cooldown)
            }
            if (!other.locked) {
                prunePendingTechniques(inventory, other.owner, offerModels, exceptOffer = other.offer, destroying = false)
            }
            events += Invalidation("inventory", other.owner)
            events += Invalidation("inventory", sale.owner)
        }

        refs.changed(this)
        closing += ad
    }

    private fun MarketTx.updatePlayers(lot: Lot, recipient: UUID?, at: Instant, delay: Boolean) {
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
