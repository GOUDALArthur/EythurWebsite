package com.example.inazuma.repository

import com.example.inazuma.service.MarketTx
import org.jetbrains.exposed.sql.transactions.TransactionManager
import java.sql.Connection
import java.time.Instant
import java.util.UUID

data class InventoryQuantities(
    val obtained: Int, val held: Int, val bound: Int = 0, val consumed: Int = 0,
    val reserved: Int = 0, val delayed: Int = 0, val allocated: Int = 0
) {
    val learnable get() = held - reserved
    val tradable get() = learnable - bound
    val publishable get() = tradable - (delayed - allocated)
    fun complement(required: Long) = (required - consumed - bound).coerceAtLeast(0)

    init {
        check(bound >= 0 && consumed >= 0 && held.toLong() + consumed <= obtained)
        check(reserved >= 0 && reserved.toLong() + bound <= held)
        check(allocated in 0..delayed && delayed - allocated <= tradable)
    }
}

class InventoryTechniqueRepository {
    // Also called from existing Exposed catalogue transactions. Never open another connection.
    fun getAllForUser(user: UUID, at: Instant? = null): Map<Long, InventoryQuantities> {
        val jdbc = TransactionManager.current().connection.connection as Connection
        return jdbc.prepareStatement("SELECT * FROM technique_stock(?,coalesce(?,statement_timestamp()))").use { st ->
            st.setObject(1, user)
            st.setTimestamp(2, at?.let(java.sql.Timestamp::from))
            st.executeQuery().use { rows ->
                buildMap {
                    while (rows.next()) put(rows.getLong(1), InventoryQuantities(
                        rows.getInt(2), rows.getInt(3), rows.getInt(4), rows.getInt(5),
                        rows.getInt(6), rows.getInt(7), rows.getInt(8)))
                }
            }
        }
    }

    fun getNextAvailableAt(user: UUID, at: Instant? = null): Map<Long, Instant> {
        val jdbc = TransactionManager.current().connection.connection as Connection
        return jdbc.prepareStatement(
            """SELECT d.card_id, min(d.expires_at)
               FROM technique_delay d
               WHERE d.user_id=? AND d.expires_at > coalesce(?, statement_timestamp())
                 AND d.remaining > coalesce((SELECT sum(a.quantity) FROM technique_allocation a WHERE a.delay_id = d.id), 0)
               GROUP BY d.card_id"""
        ).use { st ->
            st.setObject(1, user)
            st.setTimestamp(2, at?.let(java.sql.Timestamp::from))
            st.executeQuery().use { rows ->
                buildMap { while (rows.next()) put(rows.getLong(1), rows.getTimestamp(2).toInstant()) }
            }
        }
    }

    internal fun credit(tx: MarketTx, user: UUID, model: Long, quantity: Int, obtainedAt: Instant? = null) {
        require(quantity > 0)
        // PostgreSQL raises on integer overflow. Initial insert already includes the credit.
        if (obtainedAt != null) {
            tx.ids("""INSERT INTO inventory_technique(user_id,card_id,quantity_obtained,quantity_held,obtained_at)
                VALUES(?,?,?,?,?) ON CONFLICT(user_id,card_id) DO UPDATE SET
                quantity_obtained=inventory_technique.quantity_obtained+excluded.quantity_obtained,
                quantity_held=inventory_technique.quantity_held+excluded.quantity_held RETURNING card_id""",
                user, model, quantity, quantity, obtainedAt).single()
        } else {
            tx.ids("""INSERT INTO inventory_technique(user_id,card_id,quantity_obtained,quantity_held)
                VALUES(?,?,?,?) ON CONFLICT(user_id,card_id) DO UPDATE SET
                quantity_obtained=inventory_technique.quantity_obtained+excluded.quantity_obtained,
                quantity_held=inventory_technique.quantity_held+excluded.quantity_held RETURNING card_id""",
                user, model, quantity, quantity).single()
        }
    }

    internal fun addDelay(tx: MarketTx, user: UUID, model: Long, quantity: Int, expiresAt: Instant) {
        require(quantity > 0)
        tx.ids("""INSERT INTO technique_delay(user_id,card_id,expires_at,remaining)
            VALUES(?,?,?,?) ON CONFLICT(user_id,card_id,expires_at) DO UPDATE SET
            remaining=technique_delay.remaining+excluded.remaining RETURNING id""",
            user, model, expiresAt, quantity).single()
    }
}
