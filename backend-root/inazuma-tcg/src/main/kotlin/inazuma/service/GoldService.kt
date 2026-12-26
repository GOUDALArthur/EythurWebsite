package com.example.inazuma.service

import com.example.inazuma.entity.UserData
import com.example.inazuma.repository.UserRepository
import java.time.Instant
import java.util.UUID

internal val UserData.availableGold get() = Math.subtractExact(gold, lockedGold)

internal fun MarketTx.spend(account: UserData, amount: Long) {
    require(amount >= 0)
    if (account.availableGold < amount) throw MarketConflict("insufficient_gold")
    account.gold -= amount
    events += Invalidation("balance", account.id.value)
}

// Serialized by the seller's owner and account locks. SUM(bigint) is numeric in PostgreSQL.
private fun MarketTx.capacity(owner: UUID, balance: Long, replacing: Long? = null, bid: Long = 0) {
    val pending = query("""SELECT coalesce(sum(current_price),0) FROM ad_auction
        JOIN ad ON id=ad_id WHERE user_id=? AND ad_id IS DISTINCT FROM ?""", owner, replacing) {
        it.getBigDecimal(1).toBigIntegerExact()
    }.single()
    if (pending + balance.toBigInteger() + bid.toBigInteger() > Long.MAX_VALUE.toBigInteger())
        throw MarketConflict("unavailable")
}

internal fun MarketTx.adjust(account: UserData, quantity: Long, absolute: Boolean, gold: Boolean) {
    val current = if (gold) account.gold else account.token
    if (gold && !absolute && quantity > 0 && current > Long.MAX_VALUE - quantity)
        throw MarketConflict("unavailable")
    val target = if (absolute) quantity else Math.addExact(current, quantity)
    if (target < 0) throw MarketConflict("insufficient_balance")
    if (!gold) account.token = target
    else if (target < current) spend(account, current - target)
    else {
        if (target > current) capacity(account.id.value, target)
        account.gold = target
    }
    events += Invalidation("balance", account.id.value)
}

internal data class Leader(val buyer: UUID, val amount: Long)

// Caller holds the graph and owner locks. Only the persisted maximum can fund a release.
internal class GoldService(private val users: UserRepository) {
    fun MarketTx.changeLeader(ad: Long, expected: Leader?, next: Leader?, anonymous: Boolean = false, sell: Boolean = false,
                              admittedAt: Instant? = null) {
        check(graph)
        require(next != null || expected != null)
        val vendorId = query("SELECT user_id FROM ad WHERE id=?",ad) { it.getObject(1,UUID::class.java) }
            .singleOrNull() ?: throw MarketConflict("missing_ad")
        owners(listOfNotNull(vendorId,expected?.buyer,next?.buyer))
        references(ids("SELECT user_card_id FROM to_sell WHERE ad_id=?",ad),ad)
        require(!sell || next == null)
        val seller = query("SELECT user_id FROM ad WHERE id=? FOR UPDATE", ad) {
            it.getObject(1, UUID::class.java)
        }.singleOrNull() ?: throw MarketConflict("missing_ad")
        check(seller == vendorId)
        val price = query("SELECT current_price FROM ad_auction WHERE ad_id=? FOR UPDATE", ad) {
            it.getObject(1) as Long?
        }.single()
        val actual = query("SELECT user_id,amount FROM bid WHERE auction_id=? ORDER BY amount DESC LIMIT 1", ad) {
            Leader(it.getObject(1, UUID::class.java), it.getLong(2))
        }.singleOrNull()
        if (actual != expected || price != actual?.amount) throw MarketConflict("price_changed")
        require(actual?.buyer != seller)
        if (next != null) require(next.buyer != seller && next.buyer != actual?.buyer && next.amount > (price ?: 0))
        val accounts = listOfNotNull(actual?.buyer, next?.buyer, seller)
            .distinct().sortedBy(UUID::toString).associateWith {
                users.findByIdForUpdate(it) ?: throw MarketConflict("missing_profile")
            }
        if (next != null) {
            val buyer = accounts.getValue(next.buyer)
            if (buyer.availableGold < next.amount) throw MarketConflict("insufficient_gold")
            capacity(seller, accounts.getValue(seller).gold, ad, next.amount)
            buyer.lockedGold += next.amount
            ids("INSERT INTO bid(auction_id,user_id,amount,created_at,is_anonymous) VALUES(?,?,?,?,?) RETURNING id",
                ad, next.buyer, next.amount, admittedAt ?: now(), anonymous).single()
        }
        if (actual != null) {
            val buyer = accounts.getValue(actual.buyer)
            check(buyer.lockedGold >= actual.amount)
            buyer.lockedGold -= actual.amount
            if (sell) {
                spend(buyer, actual.amount)
                val vendor = accounts.getValue(seller)
                vendor.gold = Math.addExact(vendor.gold, actual.amount)
            }
        }
        accounts.forEach { (id, account) ->
            account.flush()
            if (id != seller || sell) events += Invalidation("balance", id)
        }
        ids("UPDATE ad_auction SET current_price=? WHERE ad_id=? RETURNING ad_id", next?.amount, ad).single()
        if (next == null) settled[ad] = actual?.buyer?.takeIf { sell }
        else revise(ad)
    }
}
