package com.example.inazuma.service

import com.example.inazuma.repository.InventoryTechniqueRepository
import com.example.inazuma.entity.TechniqueCard
import com.example.inazuma.repository.InventoryQuantities
import java.time.Instant
import java.util.UUID

class InventoryTechniqueService(private val inventory: InventoryTechniqueRepository) {
    fun getUserInventoryMap(user: UUID) = inventory.getAllForUser(user)
    fun getUserNextAvailableAtMap(user: UUID) = inventory.getNextAvailableAt(user)

    internal fun saveCards(tx: MarketTx, user: UUID, cards: List<TechniqueCard>) {
        cards.groupingBy { it.id.value }.eachCount().toSortedMap().forEach { (model, count) ->
            inventory.credit(tx, user, model, count)
        }
    }

    internal fun useCard(tx: MarketTx, user: UUID, model: Long): Boolean =
        useCardDetailed(tx, user, model).consumed

    internal data class UseResult(val consumed: Boolean, val freeReduced: Boolean)

    internal fun useCardDetailed(tx: MarketTx, user: UUID, model: Long): UseResult {
        val stock = TechniqueStock(tx, inventory, user, setOf(model))
        val current = stock.values[model] ?: return UseResult(false, false)
        if (current.learnable == 0) return UseResult(false, false)
        val freeReduced = current.bound == 0
        if (freeReduced) stock.takeFree(model, 1)
        tx.ids("""UPDATE inventory_technique SET quantity_held=quantity_held-1,
            quantity_consumed=quantity_consumed+1, quantity_bound=greatest(0,quantity_bound-1)
            WHERE user_id=? AND card_id=? RETURNING card_id""", user, model).single()
        if (freeReduced) {
            tx.prunePendingTechniques(inventory, user, setOf(model), destroying = true)
        }
        return UseResult(true, freeReduced)
    }
}

// One locked snapshot per operation. Caller already owns the graph and account locks.
internal class TechniqueStock(
    private val tx: MarketTx, private val inventory: InventoryTechniqueRepository,
    private val user: UUID, models: Set<Long>
) {
    val values: Map<Long, InventoryQuantities>
    val at: Instant
    private val reduced = mutableSetOf<Long>()

    init {
        require(models.isNotEmpty() && models.all { it > 0 })
        val sorted = models.sorted()
        tx.ids("""SELECT card_id FROM inventory_technique WHERE user_id=?
            AND card_id IN (${sorted.joinToString()}) ORDER BY card_id FOR UPDATE""", user)
        at = tx.now()
        purgeExpired(sorted)
        values = inventory.getAllForUser(user, at).filterKeys { it in models }
    }

    private fun purgeExpired(sortedModels: List<Long>) {
        val expired = tx.ids("""SELECT id FROM technique_delay WHERE user_id=?
            AND card_id IN (${sortedModels.joinToString()}) AND expires_at<=?
            ORDER BY id FOR UPDATE""", user, at)
        if (expired.isEmpty()) return
        val expList = expired.joinToString()
        tx.ids("DELETE FROM technique_allocation WHERE delay_id IN ($expList) RETURNING delay_id")
        tx.ids("DELETE FROM technique_delay WHERE id IN ($expList) RETURNING id")
    }

    // An offer allocation stays inside remaining. Other uses remove only unallocated units.
    internal fun takeFree(model: Long, count: Int, offer: Long? = null) {
        require(count in 1..values.getValue(model).tradable && reduced.add(model))
        var left = count
        val rows = tx.query("""SELECT d.id,d.remaining, d.remaining-coalesce(
            (SELECT sum(quantity) FROM technique_allocation WHERE delay_id=d.id),0)
            FROM technique_delay d WHERE user_id=? AND card_id=? AND expires_at>?
            ORDER BY expires_at DESC, id DESC FOR UPDATE""", user, model, at) {
            Triple(it.getLong(1), it.getInt(2), it.getInt(3))
        }
        for ((id, remaining, free) in rows) {
            val n = minOf(left, free)
            if (n == 0) continue
            when {
                offer != null -> tx.ids("""INSERT INTO technique_allocation VALUES(?,?,?,?)
                    RETURNING delay_id""", id, offer, model, n)
                n == remaining -> tx.ids("DELETE FROM technique_delay WHERE id=? RETURNING id", id)
                else -> tx.ids("UPDATE technique_delay SET remaining=remaining-? WHERE id=? RETURNING id", n, id)
            }.single()
            left -= n
            if (left == 0) break
        }
    }

    // Caller transitions/deletes the validated parent in this same transaction.
    // On release the delay remains unchanged. On departure remove its imputed part exactly once.
    internal fun releaseValidated(model: Long, offer: Long, depart: Boolean) {
        val quantity = tx.ids("""SELECT f.quantity FROM to_form_technique f
            JOIN trade_offer o ON o.id=f.trade_offer_id WHERE o.user_id=? AND o.id=?
            AND o.state_id=2 AND f.technique_card_id=?""", user, offer, model).single()
        require(quantity <= values.getValue(model).reserved && reduced.add(model))
        val allocations = tx.query("""DELETE FROM technique_allocation WHERE trade_offer_id=?
            AND technique_card_id=? RETURNING delay_id,quantity""", offer, model) {
            it.getLong(1) to it.getInt(2)
        }
        if (!depart) return
        for ((id, count) in allocations.sortedBy { it.first }) {
            if (tx.ids("DELETE FROM technique_delay WHERE id=? AND remaining=? RETURNING id", id, count).isEmpty()) {
                tx.ids("UPDATE technique_delay SET remaining=remaining-? WHERE id=? RETURNING id", count, id).single()
            }
        }
        tx.ids("""UPDATE inventory_technique SET quantity_held=quantity_held-?
            WHERE user_id=? AND card_id=? RETURNING card_id""", quantity, user, model).single()
    }

    fun adjust(model: Long, target: Int) {
        require(target >= 0)
        val delta = target - (values[model]?.held ?: 0)
        if (delta > 0) inventory.credit(tx, user, model, delta)
        if (delta < 0) {
            takeFree(model, -delta)
            tx.ids("UPDATE inventory_technique SET quantity_held=? WHERE user_id=? AND card_id=? RETURNING card_id",
                target, user, model).single()
            tx.prunePendingTechniques(inventory, user, setOf(model), destroying = true)
        }
    }

    // Internal only. No reward or attribution endpoint.
    fun bind(requirements: List<Pair<Long, Long>>, confirmed: Map<Long, Long>): Boolean {
        val totals = sortedMapOf<Long, Long>()
        for ((model, n) in requirements) {
            require(n > 0)
            totals[model] = Math.addExact(totals[model] ?: 0L, n)
        }
        val additions = totals.mapValues { (model, required) ->
            val current = values[model] ?: return false
            val n = current.complement(required)
            if (n > current.tradable || n > (confirmed[model] ?: 0L)) return false
            n.toInt()
        }
        val boundModels = mutableSetOf<Long>()
        for ((model, n) in additions) if (n > 0) {
            takeFree(model, n)
            tx.ids("""UPDATE inventory_technique SET quantity_bound=quantity_bound+?
                WHERE user_id=? AND card_id=? RETURNING card_id""", n, user, model).single()
            boundModels += model
        }
        if (boundModels.isNotEmpty()) {
            tx.prunePendingTechniques(inventory, user, boundModels, destroying = true)
        }
        return true
    }
}
