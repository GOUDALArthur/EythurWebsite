package com.example.inazuma.service

import kotlinx.serialization.json.*
import java.time.Instant
import java.util.UUID

internal fun MarketTx.tradeSeller(id: Long, actor: UUID, state: AdState): UUID {
    val seller = query("SELECT user_id FROM ad JOIN ad_trade ON ad_id=id WHERE id=?", id) {
        it.getObject(1, UUID::class.java)
    }.singleOrNull() ?: throw MarketConflict("missing_ad")
    if (state == AdState.AWAITING_DECISION && seller != actor &&
        ids("SELECT id FROM trade_offer WHERE ad_id=? AND user_id=? AND state_id=2", id, actor).isEmpty())
        throw MarketConflict("missing_ad")
    return seller
}

internal fun MarketTx.visibleTrade(id: Long, actor: UUID): Pair<Deadline, UUID> {
    val root = query("""SELECT version,state_id,begin_at,end_at,decision_at FROM ad
        JOIN ad_trade ON ad_id=id WHERE id=? FOR SHARE OF ad""", id) {
        Deadline(id, MarketType.TRADE, AdState.from(it.getLong(2)),
            Window(it.getTimestamp(3).toInstant(), it.getTimestamp(4).toInstant()),
            it.getTimestamp(5)?.toInstant(), it.getLong(1), now())
    }.singleOrNull() ?: throw MarketConflict("missing_ad")
    val seller = tradeSeller(id, actor, root.state)
    if (root.effectiveAt >= root.due) throw MarketConflict("phase_changed")
    return root to seller
}

internal class TradeDetail(private val rules: MarketRules, private val deadlines: MarketDeadlines,
                           private val usernames: (Set<UUID>) -> Map<UUID, String>,
                           private val clock: (() -> Instant)? = null) {
    private val cards = MarketCards(rules)

    private fun MarketTx.compatible(id: Long, actor: UUID): Boolean {
        if (ids("""SELECT 1 FROM to_sell JOIN user_card_owner USING(user_card_id)
            WHERE ad_id=? AND user_id=? LIMIT 1""", id, actor).isNotEmpty()) return false
        val overflow = ids(
            """SELECT 1 FROM to_sell_technique st
               LEFT JOIN inventory_technique it ON it.user_id=? AND it.card_id=st.technique_card_id
               WHERE st.ad_id=? AND (coalesce(it.quantity_obtained, 0)::bigint + st.quantity > 2147483647
                 OR coalesce(it.quantity_held, 0)::bigint + st.quantity > 2147483647)
               LIMIT 1""",
            actor, id
        ).isNotEmpty()
        return !overflow
    }

    fun check(
        id: Long,
        actor: UUID,
        selection: List<Long>,
        rawTechniques: List<Pair<Long, Long>> = emptyList()
    ) = deadlines.fresh(id) {
        marketWrite(clock = clock) {
            val (root, seller) = visibleTrade(id, actor)
            if (actor == seller || root.state != AdState.ACTIVE) throw MarketConflict("forbidden")
            val (lot, techLot) = rules.aggregateLot(selection, rawTechniques)
            val blocks = cards.unavailable(this, actor, lot, false, seller)
            val sellerTechIds = ids("SELECT technique_card_id FROM to_sell_technique WHERE ad_id=?", id).toSet()
            val techBlocks = cards.unavailableTechniques(this, actor, techLot, false, sellerTechIds, seller)
            buildJsonObject {
                put("version", root.version.toString())
                put("compatible", compatible(id, actor))
                put("previouslyRejected", repeated(id, actor, lot, techLot))
                putJsonObject("unavailable") { blocks.forEach { (key, value) -> put(key.toString(), value.name) } }
                if (techLot.isNotEmpty() || techBlocks.isNotEmpty()) {
                    putJsonObject("unavailableTechniques") { techBlocks.forEach { (key, value) -> put(key.toString(), value.name) } }
                }
            }
        }
    }

    private fun MarketTx.lots(id: Long, actor: UUID): Map<Long, List<JsonObject>> {
        val members = query("""SELECT 0::bigint,user_card_id FROM to_sell WHERE ad_id=?
            UNION ALL SELECT o.id,user_card_id FROM trade_offer o JOIN to_form ON trade_offer_id=o.id
            WHERE o.ad_id=? ORDER BY 1,2""", id, id) { it.getLong(1) to it.getLong(2) }
        if (members.isEmpty()) return emptyMap()
        val list = members.map { it.second }.distinct().joinToString()
        val techniques = query("""SELECT user_card_id,technique_id,mastery_level,mastery_progress
            FROM technique_learnt WHERE user_card_id IN ($list) ORDER BY technique_id""") { row ->
            row.getLong(1) to buildJsonObject {
                put("techniqueId", row.getString(2))
                put("masteryLevel", row.getInt(3))
                put("masteryProgress", row.getInt(4))
            }
        }.groupBy({ it.first }, { it.second })
        val data = query("""SELECT id,player_card_id,matches_played,is_foil,is_prismatic,is_full_art,
            is_upgraded,is_maxed,user_id=? FROM user_card WHERE id IN ($list)""", actor) { row ->
            val card = row.getLong(1)
            card to buildJsonObject {
                put("modelId", row.getString(2))
                put("matchesPlayed", row.getString(3))
                put("isFoil", row.getBoolean(4))
                put("isPrismatic", row.getBoolean(5))
                put("isFullArt", row.getBoolean(6))
                put("isUpgraded", row.getBoolean(7))
                put("isMaxed", row.getBoolean(8))
                put("techniques", JsonArray(techniques[card].orEmpty()))
                if (row.getBoolean(9)) put("userCardId", card.toString())
            }
        }.toMap()
        return members.groupBy({ it.first }, { data.getValue(it.second) })
    }

    // Never joins inventory_technique so rejected offers remain readable even after stock exhaustion.
    private fun MarketTx.techniqueLots(id: Long): Map<Long, List<JsonObject>> {
        val rows = query(
            """SELECT 0::bigint, st.technique_card_id, tc.technique_id, st.quantity
               FROM to_sell_technique st
               JOIN technique_card tc ON tc.id = st.technique_card_id
               WHERE st.ad_id=?
               UNION ALL
               SELECT o.id, ft.technique_card_id, tc.technique_id, ft.quantity
               FROM trade_offer o
               JOIN to_form_technique ft ON ft.trade_offer_id = o.id
               JOIN technique_card tc ON tc.id = ft.technique_card_id
               WHERE o.ad_id=?
               ORDER BY 1, 2""",
            id, id
        ) { row ->
            row.getLong(1) to buildJsonObject {
                put("techniqueCardId", row.getString(2))
                put("techniqueId", row.getString(3))
                put("quantity", row.getString(4))
            }
        }
        return rows.groupBy({ it.first }, { it.second })
    }

    fun read(id: Long, actor: UUID) = deadlines.fresh(id) {
        val (version, public) = marketWrite(clock = clock) {
            val (root, _) = visibleTrade(id, actor)
            root.version to query("""SELECT user_id FROM ad WHERE id=? AND NOT is_anonymous
                UNION SELECT user_id FROM trade_offer WHERE ad_id=? AND NOT is_anonymous""", id, id) {
                it.getObject(1, UUID::class.java)
            }.toSet()
        }
        val names = if (public.isEmpty()) emptyMap() else usernames(public)
        marketWrite(clock = clock) {
            val (root, seller) = visibleTrade(id, actor)
            if (root.version != version) throw MarketConflict("version_changed")
            val mine = actor == seller
            val anonymous = query("SELECT is_anonymous FROM ad WHERE id=?", id) { it.getBoolean(1) }.single()
            val favorites = query("SELECT count(*),bool_or(user_id=?) FROM favorite_ad WHERE ad_id=?", actor, id) {
                it.getString(1) to it.getBoolean(2)
            }.single()
            val wishes = query("""SELECT player_card_id,quantity,is_foil,is_prismatic,is_full_art,is_upgraded,is_maxed
                FROM trade_wish WHERE ad_id=? ORDER BY id""", id) {
                Wish(it.getLong(1), it.getLong(2), it.getBoolean(3), it.getBoolean(4), it.getBoolean(5),
                    it.getBoolean(6), it.getBoolean(7)).json()
            }
            val techWishes = query(
                "SELECT technique_card_id, quantity FROM trade_wish_technique WHERE ad_id=? ORDER BY technique_card_id",
                id
            ) { TechniqueWish(it.getLong(1), it.getLong(2)).json() }
            val lots = lots(id, actor)
            val techLots = techniqueLots(id)
            var participating = false
            val offers = query("""SELECT id,version,user_id,state_id,is_anonymous,created_at,updated_at
                FROM trade_offer WHERE ad_id=? ORDER BY CASE state_id WHEN 2 THEN 0 WHEN 3 THEN 1 ELSE 2 END,
                (user_id=?) DESC,updated_at DESC,id DESC""", id, actor) { row ->
                val o = TradeOffer(row.getLong(1), row.getLong(2), row.getObject(3, UUID::class.java), OfferState.from(row.getLong(4)))
                val own = actor == o.author
                if (own && o.state != OfferState.REJECTED) participating = true
                val edit = o.permits(TradeAction.EDIT, actor, seller, root.state)
                val offerTechs = techLots[o.id].orEmpty()
                buildJsonObject {
                    put("id", o.id.toString())
                    put("version", o.version.toString())
                    put("state", o.state.name)
                    put("createdAt", row.getTimestamp(6).toInstant().toString())
                    put("updatedAt", row.getTimestamp(7).toInstant().toString())
                    put("isMine", own)
                    if (own) put("myAnonymous", row.getBoolean(5))
                    if (!row.getBoolean(5)) names[o.author]?.let { put("username", it) }
                    put("canEdit", edit)
                    put("canWithdraw", o.permits(TradeAction.WITHDRAW, actor, seller, root.state))
                    put("canValidate", o.permits(TradeAction.VALIDATE, actor, seller, root.state))
                    put("canAccept", o.permits(TradeAction.ACCEPT, actor, seller, root.state))
                    put("canReject", o.permits(TradeAction.REJECT, actor, seller, root.state))
                    put("cards", JsonArray(lots[o.id].orEmpty().map { if (edit) it else JsonObject(it - "userCardId") }))
                    if (offerTechs.isNotEmpty()) put("techniques", JsonArray(offerTechs))
                }
            }
            val eligible = !mine && compatible(id, actor) && ids("SELECT 1 FROM user_data WHERE user_id=?", actor).isNotEmpty()
            val at = now()
            if (at >= root.due) throw MarketConflict("phase_changed")
            val sellerTechs = techLots[0L].orEmpty()
            buildJsonObject {
                put("id", id.toString())
                put("version", version.toString())
                put("state", root.state.name)
                put("serverTime", at.toString())
                put("beginAt", root.window.begin.toString())
                put("endAt", root.window.end.toString())
                root.decision?.let { put("decisionAt", it.toString()) }
                put("isMine", mine)
                put("isParticipating", participating)
                put("favoriteCount", favorites.first)
                put("isFavorite", favorites.second)
                if (!anonymous) names[seller]?.let { put("sellerName", it) }
                put("canOffer", root.state == AdState.ACTIVE && eligible && !participating)
                put("canCancel", mine)
                put("canEditWishes", mine && root.state != AdState.AWAITING_DECISION)
                if (mine) put("resaleCooldownHours", rules.cooldown.toHours())
                put("cards", JsonArray(lots[0L].orEmpty().map { JsonObject(it - "userCardId") }))
                if (sellerTechs.isNotEmpty()) put("techniques", JsonArray(sellerTechs))
                put("wishes", JsonArray(wishes))
                if (techWishes.isNotEmpty()) put("techniqueWishes", JsonArray(techWishes))
                put("offers", JsonArray(offers))
            }
        }
    }
}
