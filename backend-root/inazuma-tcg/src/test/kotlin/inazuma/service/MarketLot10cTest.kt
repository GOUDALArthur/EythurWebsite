package com.example.inazuma.service

import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import com.example.inazuma.controller.*
import com.example.inazuma.repository.*
import com.example.inazuma.service.TradeAction.*
import io.ktor.serialization.kotlinx.json.*
import io.ktor.server.application.*
import io.ktor.server.auth.*
import io.ktor.server.auth.jwt.*
import io.ktor.server.config.HoconApplicationConfig
import io.ktor.server.engine.*
import io.ktor.server.netty.*
import io.ktor.server.plugins.contentnegotiation.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import java.io.File
import java.sql.Connection
import java.time.Duration
import java.util.UUID
import kotlin.test.*

/**
 * Lot 10C · Consultation et ergonomie (C1, C2, C3, C4).
 *
 * Exécute le client Vue/Router/Pinia/api.ts/apiStream.ts réel (seule doublure Auth: supabase.ts)
 * face aux 18 routes Ktor réelles et à PostgreSQL 17.12 jetable avec relais LISTEN/NOTIFY.
 */
internal class MarketLot10cTest : MarketScenario() {
    private val names = mapOf(a to "Alpha", b to "Beta", c to "Gamma", d to "Delta")
    private val trade = TradeService(rules, deadlines, notices, commands, clock)
    private val tradeDetail = TradeDetail(rules, deadlines, { ids -> names.filterKeys { it in ids } }, clock)
    private val auctionDetail = AuctionDetail(rules, deadlines, { ids -> names.filterKeys { it in ids } }, clock)
    private val snapshotStore = MarketSnapshotStore(ttl = Duration.ofMinutes(5), maxSnapshots = 32, maxIdsPerSnapshot = 5000)
    private val query = MarketQueryService(rules, deadlines, commands, snapshotStore, clock)
    private val lineups = LineupService(16, clock)

    private data class FullKtorInstance(
        val server: ApplicationEngine,
        val port: Int,
        val broker: MarketRealtimeBroker,
        val relay: PostgresMarketRelay
    ) {
        fun stop() {
            runBlocking { relay.stop() }
            broker.closeAll()
            server.stop(0, 2000)
        }
    }

    private fun Connection.seedCatalog10c() {
        sql("""
            CREATE TABLE IF NOT EXISTS element(id bigint PRIMARY KEY, label text NOT NULL, image_url text NOT NULL);
            CREATE TABLE IF NOT EXISTS technique_type(id bigint PRIMARY KEY, label text NOT NULL, image_url text NOT NULL);
            CREATE TABLE IF NOT EXISTS booster_cooldown(id int PRIMARY KEY, cooldown int NOT NULL);
            CREATE TABLE IF NOT EXISTS booster_group(
                id int PRIMARY KEY, label text NOT NULL,
                is_displayed boolean NOT NULL, is_on_the_bill boolean NOT NULL, is_on_home boolean NOT NULL
            );

            INSERT INTO element(id, label, image_url) VALUES
                (1, 'Feu', '/images/inz-tcg/tokens/training-token.png'),
                (2, 'Montagne', '/images/inz-tcg/tokens/training-token.png'),
                (3, 'Vent', '/images/inz-tcg/tokens/training-token.png'),
                (4, 'Bois', '/images/inz-tcg/tokens/training-token.png')
            ON CONFLICT (id) DO NOTHING;

            INSERT INTO technique_type(id, label, image_url) VALUES
                (1, 'Tir', '/images/inz-tcg/tokens/training-token.png'),
                (2, 'Arrêt', '/images/inz-tcg/tokens/training-token.png')
            ON CONFLICT (id) DO NOTHING;

            INSERT INTO booster_cooldown(id, cooldown) VALUES (1, 0) ON CONFLICT (id) DO NOTHING;
            INSERT INTO booster_group(id, label, is_displayed, is_on_the_bill, is_on_home)
                VALUES (1, 'Raimon', true, true, true) ON CONFLICT (id) DO NOTHING;
            UPDATE booster_family SET image_url='/images/inz-tcg/boosters/booster_raimon.png' WHERE id=1;

            UPDATE card_rarity SET color_class='rarity-common' WHERE id=1;
            UPDATE card_rarity SET color_class='rarity-uncommon' WHERE id=2;
            UPDATE card_rarity SET color_class='rarity-rare' WHERE id=3;
            UPDATE card_rarity SET color_class='rarity-epic' WHERE id=4;
            UPDATE card_rarity SET color_class='rarity-legendary' WHERE id=5;

            INSERT INTO expansion(id, name) VALUES (2, 'Chrono'), (3, 'Galaxy') ON CONFLICT (id) DO NOTHING;
            INSERT INTO "position"(id, label, pitch_zone_id) VALUES (2, 'MIL', 1), (3, 'DEF', 1), (4, 'GAR', 1) ON CONFLICT (id) DO NOTHING;
            INSERT INTO player(id, name, element_id) VALUES
                (2, 'Mark Evans', 2),
                (3, 'Axel Blaze', 1),
                (4, 'Jude Sharp', 3),
                (5, 'Nathan Swift', 3),
                (6, 'Shawn Froste', 3)
            ON CONFLICT (id) DO NOTHING;
            INSERT INTO player_variant(id, nickname, description, player_id, position_id, second_position_id, energy, endurance, recovery, fight, combativeness, ardor) VALUES
                (2, 'Capitaine', 'Gardien de Raimon', 2, 4, 3, 90, 92, 88, 5, 5, 5),
                (3, 'Attaquant de Feu', 'Buteur de Raimon', 3, 1, 2, 94, 86, 84, 5, 4, 5),
                (4, 'Stratège', 'Meneur de jeu', 4, 2, 3, 89, 88, 91, 4, 5, 4),
                (5, 'Ouragan', 'Défenseur rapide', 5, 3, 2, 87, 90, 86, 4, 4, 4),
                (6, 'Blizzard', 'Attaquant glacial', 6, 1, 3, 91, 87, 89, 4, 5, 4)
            ON CONFLICT (id) DO NOTHING;
            INSERT INTO team(id, name, logo, is_real) VALUES
                (2, 'Raimon', '/images/inz-tcg/teams/raimon.png', true),
                (3, 'Royal Academy', '/images/inz-tcg/teams/royal-academy.png', true),
                (4, 'Alpin', '/images/inz-tcg/teams/raimon.png', true)
            ON CONFLICT (id) DO NOTHING;

            -- Mastery 1: short step_one=4, very long step_two=100 (already from core.sql; make explicit!)
            UPDATE technique_mastery SET step_one=4, step_two=100 WHERE id=1;
            UPDATE technique SET name='Main Céleste', description='Arrêt emblématique', power=92, element_id=2, type_id=2, mastery_id=1 WHERE id=1;
            INSERT INTO technique(id, name, description, power, element_id, type_id, mastery_id)
                VALUES (2, 'Main Magique Suprême', 'Arrêt avancé très long', 98, 2, 2, 1) ON CONFLICT (id) DO NOTHING;
            INSERT INTO technique(id, name, description, power, element_id, type_id, mastery_id)
                VALUES (3, 'Tornade de Feu', 'Tir de feu', 95, 1, 1, 1) ON CONFLICT (id) DO NOTHING;
            INSERT INTO player_technique(player_id, technique_id) VALUES
                (2, 1), (2, 2), (3, 3), (4, 1), (5, 1), (6, 3)
            ON CONFLICT DO NOTHING;
            UPDATE technique_card SET image_url='/images/inz-tcg/techniques/main_celeste.jpg' WHERE id=1;

            -- Distinct query-tagged local image URLs per model so browser network trace proves lazy loading accurately
            INSERT INTO player_card(id, title, image_url, is_available, can_be_full_art, rarity_id, expansion_id, player_id) VALUES
                (101, 'Gardien Legendaire', '/images/inz-tcg/cards/le_roi_des_gardiens_fullart.png?m=101', true, true,  5, 1, 2),
                (102, 'Tornade de Feu',     '/images/inz-tcg/cards/l_attaquant_de_feu_fullart.jpg?m=102',  true, true,  4, 2, 3),
                (103, 'Meneur de Genie',    '/images/inz-tcg/cards/le_capitaine_fullart.jpg?m=103',        true, false, 3, 3, 4),
                (104, 'Modele Cache 16e',   '/images/inz-tcg/cards/l_ouragan_fullart.jpg?m=104',           true,  false, 1, 2, 2),
                (105, 'Souhait Uniquement', '/images/inz-tcg/cards/l_ouragan_fullart.jpg?m=105',           true,  false, 2, 1, 5),
                (106, 'Modele Sans Resultat','/images/inz-tcg/cards/le_capitaine_fullart.jpg?m=106',       true,  false, 2, 3, 6),
                (107, 'Visuel Page Deux',   '/images/inz-tcg/cards/l_attaquant_de_feu_fullart.jpg?m=107',  true,  true,  3, 2, 5),
                (108, 'Visuel Page Trois',  '/images/inz-tcg/cards/le_roi_des_gardiens_fullart.png?m=108', true,  true,  3, 3, 6),
                (109, 'Visuel Bas Page Un', '/images/inz-tcg/cards/l_ouragan_fullart.jpg?m=109',           true,  false, 2, 1, 4),
                (110, 'Modele Indisponible','/images/inz-tcg/cards/l_ouragan_fullart.jpg?m=110',           false, false, NULL, 2, 2)
            ON CONFLICT (id) DO NOTHING;

            INSERT INTO card_team(id_card, id_team, team_order) VALUES
                (101, 2, 1), (101, 3, 2),
                (102, 2, 1),
                (103, 3, 1),
                (104, 2, 1),
                (105, 2, 1),
                (106, 4, 1),
                (107, 2, 1),
                (108, 4, 1),
                (109, 3, 1),
                (110, 2, 1)
            ON CONFLICT DO NOTHING;

            DELETE FROM ad;
            DELETE FROM lineup_player;
            DELETE FROM lineup;
            DELETE FROM technique_learnt;
            UPDATE user_card SET is_locked=false;
            DELETE FROM user_card_owner;
            DELETE FROM user_card;
            DELETE FROM market_notification;
            DELETE FROM auction_sale;
            UPDATE player_card SET is_available=false WHERE id NOT IN (101, 102, 103, 104, 105, 106, 107, 108, 109);
            DELETE FROM card_team WHERE id_card NOT IN (101, 102, 103, 104, 105, 106, 107, 108, 109, 110);
        """)
    }

    private fun Connection.startFullServer(algorithm: Algorithm): FullKtorInstance {
        val dbUrl = metaData.url
        val broker = MarketRealtimeBroker(
            nodeId = "lot10c-${UUID.randomUUID()}",
            clock = clock,
            queueCapacity = 64,
            keepaliveMs = 5_000L
        )
        val relay = PostgresMarketRelay(dbUrl, "postgres", "", broker, pollMs = 50, livenessMs = 5_000L)

        val boosterRepository = BoosterRepository()
        val cardRarityRepository = CardRarityRepository()
        val elementRepository = ElementRepository()
        val inventoryTechniqueRepository = InventoryTechniqueRepository()
        val playerRepository = PlayerRepository()
        val playerCardRepository = PlayerCardRepository()
        val positionRepository = PositionRepository()
        val teamRepository = TeamRepository()
        val techniqueRepository = TechniqueRepository()
        val techniqueCardRepository = TechniqueCardRepository()
        val techniqueLearningRepository = TechniqueLearningRepository()
        val techniqueMasteryRepository = TechniqueMasteryRepository()
        val techniqueTypeRepository = TechniqueTypeRepository()
        val userRepository = UserRepository()
        val userCardRepository = UserCardRepository()

        val inventoryTechniqueService = InventoryTechniqueService(inventoryTechniqueRepository)
        val boosterService = BoosterService(boosterRepository, playerCardRepository, techniqueCardRepository, userCardRepository, inventoryTechniqueService, userRepository)
        val pricing = TechniqueLearningPricing(HoconApplicationConfig(
            com.typesafe.config.ConfigFactory.parseResources("technique-learning.conf").getConfig("inazuma.technique-learning")
        ))
        val profileRules = InazumaProfileRules(HoconApplicationConfig(
            com.typesafe.config.ConfigFactory.parseResources("profile.conf").getConfig("inazuma.profile")
        ))
        val userCardService = UserCardService(
            userCardRepository, inventoryTechniqueService, techniqueCardRepository, techniqueLearningRepository,
            userRepository, pricing
        )
        val debugService = DebugService(
            playerCardRepository, techniqueCardRepository, userCardRepository,
            inventoryTechniqueRepository, techniqueLearningRepository, userRepository, userCardService
        )

        val server = embeddedServer(Netty, host = "127.0.0.1", port = 0) {
            intercept(ApplicationCallPipeline.Plugins) {
                withContext(MarketRealtimeDispatch.scopedBroker.asContextElement(broker)) {
                    proceed()
                }
            }
            install(ContentNegotiation) { json() }
            install(Authentication) {
                jwt("auth-jwt") {
                    verifier(JWT.require(algorithm).acceptLeeway(0).build())
                    validate { JWTPrincipal(it.payload) }
                }
            }
            relay.start(this)
            routing {
                authenticate("auth-jwt") {
                    auctionRoutes(engine, auctionDetail)
                    tradeRoutes(trade, tradeDetail)
                    marketQueryRoutes(query)
                    marketRealtimeRoutes(broker, notices, clock)
                    lineupRoutes(lineups)
                    boosterRoutes(boosterService = boosterService)
                    cardStuffRoutes(cardStuffService = CardStuffService(cardRarityRepository))
                    debugRoutes(debugService, isAdmin = { false })
                    elementRoutes(elementService = ElementService(elementRepository))
                    inazumaUserRoutes(userService = UserService(userRepository, profileRules))
                    playerRoutes(playerService = PlayerService(playerRepository))
                    playerCardRoutes(playerCardService = PlayerCardService(playerCardRepository))
                    positionRoutes(positionService = PositionService(positionRepository))
                    teamRoutes(teamService = TeamService(teamRepository))
                    techniqueRoutes(techniqueService = TechniqueService(techniqueRepository, pricing))
                    techniqueCardRoutes(techniqueCardService = TechniqueCardService(techniqueCardRepository, inventoryTechniqueService))
                    techniqueStuffRoutes(techniqueStuffService = TechniqueStuffService(techniqueTypeRepository, techniqueMasteryRepository))
                    userCardRoutes(userCardService = userCardService, lineups = lineups)
                }
                post("/test-control/clock") {
                    val body = Json.parseToJsonElement(call.receiveText()).jsonObject
                    val offsetSec = body["offsetSeconds"]!!.jsonPrimitive.long
                    val doSweep = body["sweep"]?.jsonPrimitive?.booleanOrNull ?: false
                    time = start.plusSeconds(offsetSec)
                    if (doSweep) {
                        MarketRealtimeDispatch.withBroker(broker) {
                            runBlocking { deadlines.sweep() }
                        }
                    }
                    call.respond(buildJsonObject {
                        put("serverTime", time.toString())
                        put("swept", doSweep)
                    })
                }
                post("/test-control/mutation") {
                    val body = Json.parseToJsonElement(call.receiveText()).jsonObject
                    val kind = body["kind"]!!.jsonPrimitive.content
                    MarketRealtimeDispatch.withBroker(broker) {
                        when (kind) {
                            "bid" -> {
                                val actor = when (body["actor"]?.jsonPrimitive?.content) {
                                    "C" -> c
                                    "D" -> d
                                    else -> b
                                }
                                val adId = body["adId"]!!.jsonPrimitive.long
                                val version = body["version"]!!.jsonPrimitive.long
                                val amount = body["amount"]!!.jsonPrimitive.long
                                engine.bid(actor, key(), adId, version, amount, anonymous = false)
                            }
                            "publish_auction" -> {
                                val cardId = body["cardId"]!!.jsonPrimitive.long
                                val price = body["price"]!!.jsonPrimitive.long
                                val durationMin = body["durationMinutes"]?.jsonPrimitive?.long ?: 35L
                                engine.publish(b, key(), Publication(listOf(cardId), price, price + 500, durationMin))
                            }
                            "cancel_auction" -> {
                                val adId = body["adId"]!!.jsonPrimitive.long
                                val version = body["version"]!!.jsonPrimitive.long
                                engine.decide(b, key(), adId, version, AuctionAction.CANCEL)
                            }
                            "cancel_trade" -> {
                                val adId = body["adId"]!!.jsonPrimitive.long
                                val version = body["version"]!!.jsonPrimitive.long
                                trade.mutate(b, key(), adId, version, TradeAction.CANCEL)
                            }
                            "validate_offer" -> {
                                val adId = body["adId"]!!.jsonPrimitive.long
                                val adVersion = body["adVersion"]!!.jsonPrimitive.long
                                val offerId = body["offerId"]!!.jsonPrimitive.long
                                val offerVersion = body["offerVersion"]!!.jsonPrimitive.long
                                trade.mutate(b, key(), adId, adVersion, TradeAction.VALIDATE, Target(offerId, offerVersion))
                            }
                            "create_offer" -> {
                                val actor = if (body["actor"]?.jsonPrimitive?.content == "D") d else c
                                val adId = body["adId"]!!.jsonPrimitive.long
                                val adVersion = body["adVersion"]!!.jsonPrimitive.long
                                val cardId = body["cardId"]!!.jsonPrimitive.long
                                trade.mutate(actor, key(), adId, adVersion, TradeAction.CREATE, lot = listOf(cardId))
                            }
                            else -> error("Unknown mutation kind=$kind")
                        }
                    }
                    call.respond(buildJsonObject { put("ok", true) })
                }
            }
        }.start(wait = false)

        val port = runBlocking { server.resolvedConnectors().single().port }
        val waitUntil = System.currentTimeMillis() + 5000
        while (relay.state.get() != RelayState.CONNECTED && System.currentTimeMillis() < waitUntil) {
            Thread.sleep(20)
        }
        assertEquals(RelayState.CONNECTED, relay.state.get(), "PostgresMarketRelay must connect")
        return FullKtorInstance(server, port, broker, relay)
    }

    private fun runBrowserScript(
        frontendDir: String,
        scriptRel: String,
        port: Int,
        algorithm: Algorithm,
        extraEnv: Map<String, String> = emptyMap()
    ): String {
        val nodeBin = System.getenv("MARKET_NODE_BIN") ?: "node"
        val builder = ProcessBuilder(nodeBin, scriptRel).directory(File(frontendDir))
        builder.environment()["MARKET_KTOR_PORT"] = port.toString()
        for ((k, v) in extraEnv) builder.environment()[k] = v
        val child = builder.redirectErrorStream(true).start()
        child.outputStream.bufferedWriter().use {
            it.write(JWT.create().withSubject(a.toString()).sign(algorithm))
            it.newLine()
            it.write(JWT.create().withSubject(b.toString()).sign(algorithm))
            it.newLine()
            it.write(JWT.create().withSubject(c.toString()).sign(algorithm))
            it.newLine()
            it.write(a.toString())
            it.newLine()
            it.write(b.toString())
            it.newLine()
            it.write(c.toString())
        }
        val log = child.inputStream.bufferedReader().readText()
        println(log)
        assertEquals(0, child.waitFor(), log)
        return log
    }

    /**
     * C1 & C2 · Marché mixte sur 3 pages réelles (62 annonces), filtres/tris serveur,
     * chargement différé des visuels, retour stable après détail / éditeur / sortie,
     * modifications concurrentes spontanées + actualisation, disparition vs décision privée, diodes hors écran.
     */
    @Test fun c1AndC2SearchSortThreePagesAndStableReturn() = scenario {
        val frontend = System.getenv("MARKET_BROWSER_FRONTEND")
        org.junit.Assume.assumeTrue("Local Chrome 10C C1/C2", frontend != null)

        seedCatalog10c()
        sql("""
            UPDATE user_data SET gold=50000, locked_gold=0, token=100, badge=0 WHERE user_id='$a';
            UPDATE user_data SET gold=50000, locked_gold=0, token=100, badge=0 WHERE user_id='$b';
            UPDATE user_data SET gold=50000, locked_gold=0, token=100, badge=0 WHERE user_id='$c';
            UPDATE user_data SET gold=50000, locked_gold=0, token=100, badge=0 WHERE user_id='$d';

            -- A owns models 101, 102 (NOT 103, 104, 105, 106, 107, 108, 109) for ownership OWNED vs MISSING checks
            INSERT INTO user_card(id, user_id, player_card_id, is_locked, is_favorite, is_foil, is_prismatic, is_full_art, is_upgraded, is_maxed)
            SELECT i, '$a', CASE WHEN i <= 115 THEN 101 ELSE 102 END, false, false, false, false, false, false, false
            FROM generate_series(100, 125) i;

            -- B owns cards 200..360 for publishing 55+ mixed ads + extra cards for live insertion & offers
            INSERT INTO user_card(id, user_id, player_card_id, is_locked, is_favorite, is_foil, is_prismatic, is_full_art, is_upgraded, is_maxed)
            SELECT i, '$b', 101, false, false, false, false, false, false, false
            FROM generate_series(200, 360) i;

            -- C owns cards 400..430 for bids / offers / witness
            INSERT INTO user_card(id, user_id, player_card_id, is_locked, is_favorite, is_foil, is_prismatic, is_full_art, is_upgraded, is_maxed)
            SELECT i, '$c', 103, false, false, false, false, false, false, false
            FROM generate_series(400, 430) i;

            -- Configure special models for lazy-loading & filter assertions:
            -- Card 200 (early page 1): model 101 (Foil + FullArt)
            UPDATE user_card SET player_card_id=101, is_foil=true, is_full_art=true, is_upgraded=true WHERE id=200;
            -- Card 201 (early page 1, ineligible for A by history!): model 102
            UPDATE user_card SET player_card_id=102, is_prismatic=true WHERE id=201;
            INSERT INTO user_card_owner(user_card_id, user_id, acquired_at) VALUES (201, '$a', '2026-12-01T10:00:00Z');

            -- Cards 202..203: False positive trap (Mark Evans 101 Foil + Axel Blaze 102 Prismatic) + wish for model 105
            UPDATE user_card SET player_card_id=101, is_foil=true, is_prismatic=false WHERE id=202;
            UPDATE user_card SET player_card_id=102, is_foil=false, is_prismatic=true WHERE id=203;

            -- Cards 204..219: 16-card trade lot where card 219 is hidden 16th card (model 104, rarity NULL, foil+prismatic+maxed)
            UPDATE user_card SET player_card_id=101, is_full_art=true, is_foil=true WHERE id=204;
            UPDATE user_card SET player_card_id=101, is_foil=true WHERE id=205;
            UPDATE user_card SET player_card_id=102, is_prismatic=true WHERE id=206;
            UPDATE user_card SET player_card_id=101 WHERE id BETWEEN 207 AND 218;
            UPDATE user_card SET player_card_id=104, is_foil=true, is_prismatic=true, is_upgraded=true, is_maxed=true WHERE id=219;

            -- Card 240 (bottom of page 1, slot #23): distinct visual model 109
            UPDATE user_card SET player_card_id=109 WHERE id=240;
            -- Cards 260..280 (page 2): distinct visual model 107
            UPDATE user_card SET player_card_id=107 WHERE id BETWEEN 260 AND 280;
            -- Cards 290..315 (page 3): distinct visual model 108
            UPDATE user_card SET player_card_id=108 WHERE id BETWEEN 290 AND 315;
            -- Card 350 (extra card for B's live insertion during C2): model 103
            UPDATE user_card SET player_card_id=103 WHERE id=350;
        """)

        // Build 62 mixed ads with controlled end_at so default TIME_ASC puts them deterministically on pages 1, 2, 3:
        // Page 1 (1..24):
        //   Ad 1: Auction by B, card 200, starting=100, reserve=500, end=+30m, C bids 150 (with bid!)
        engine.publish(b, key(), Publication(listOf(200), 100, 500, 30, autoReject = false))
        bid(c, 1, 1, 150)
        //   Ad 2: Auction by B, card 201 (INELIGIBLE for A!), starting=200, reserve=500, end=+31m (no bid)
        engine.publish(b, key(), Publication(listOf(201), 200, 500, 31))
        //   Ad 3: Trade by B, cards [202, 203] (Mark Evans Foil + Axel Blaze Prismatic + wish 105!), end=+32m
        trade.publish(b, key(), listOf(202, 203), 32, wishes = listOf(Wish(105, 2)))
        //   Ad 4: 16-card Trade by B, cards 204..219 (card 219 = model 104 hidden 16th!), end=+33m
        trade.publish(b, key(), (204L..219L).toList(), 33, wishes = listOf(Wish(101, 1), Wish(102, 2, foil = true)))
        //   Ad 5: Personal Auction by A (isMine!), card 100, starting=200 (tie with Ad 2!), end=+34m
        engine.publish(a, key(), Publication(listOf(100), 200, 600, 34))
        //   Ad 6: Auction by B, card 220, starting=100, reserve=500, autoReject=false, end=+35m -> A leads at 120 (used for live price update AND private decision!)
        engine.publish(b, key(), Publication(listOf(220), 100, 500, 35, autoReject = false))
        bid(a, 6, 1, 120)
        //   Ad 7: Auction by B, card 221, starting=180, reserve=500, end=+36m (will be cancelled live by B during C2!)
        engine.publish(b, key(), Publication(listOf(221), 180, 500, 36))
        //   Ad 8: Trade of 1 card by B, card 222, end=+36m (EXACT TIME TIE with Ad 7!)
        trade.publish(b, key(), listOf(222), 36)
        //   Ads 9..22: 14 mixed active ads on page 1 (some with ties at +40m, +45m, prices 200/300)
        for (idx in 9..22) {
            val cardId = 214L + idx // 223..236
            val dur = if (idx <= 12) 40L else 45L + (idx - 13)
            if (idx % 3 == 0) {
                trade.publish(b, key(), listOf(cardId), dur)
            } else {
                val p = if (idx % 2 == 0) 200L else 300L
                engine.publish(b, key(), Publication(listOf(cardId), p, p + 400, dur))
            }
        }
        //   Ad 23: Auction by B with distinct bottom-of-page-1 model 109, card 240, end=+60m
        engine.publish(b, key(), Publication(listOf(240), 260, 600, 60))
        //   Ad 24: Personal Trade by A, card 101, end=+61m
        trade.publish(a, key(), listOf(101), 61)

        // Page 2 (25..48): 24 ads using page-2 cards (260..280 model 107 + extras), end=+70m..+93m
        for (i in 0 until 24) {
            val cardId = if (i <= 20) 260L + i else 237L + (i - 21) // 260..280, 237, 238, 239
            val dur = 70L + i
            if (i % 4 == 0) {
                trade.publish(b, key(), listOf(cardId), dur)
            } else {
                engine.publish(b, key(), Publication(listOf(cardId), 350L + i * 10, 1000L, dur))
            }
        }

        // Page 3 (49..62): 14 ads using page-3 cards (290..315 model 108) + scheduled ads at end!
        //   Ads 49..51: active auctions/trades by B (model 108)
        engine.publish(b, key(), Publication(listOf(290), 400, 900, 100))
        trade.publish(b, key(), listOf(291), 101)
        engine.publish(b, key(), Publication(listOf(292), 420, 900, 102))
        //   Ad 52: Trade by B (card 293, model 108) -> TARGET on Page 3 for C2 open/close, offer-editor abandon, and disappear test!
        trade.publish(b, key(), listOf(293), 103)
        //   Ad 53: Trade by B (card 294, model 108) -> neighbor of Ad 52, will be cancelled by B while A has it open!
        trade.publish(b, key(), listOf(294), 104)
        //   Ad 54: Auction by B (card 295, model 108), A bid 110 then C outbid 130 -> OFF-SCREEN PARTICIPANT DIODE on Page 3!
        engine.publish(b, key(), Publication(listOf(295), 100, 500, 105))
        bid(a, 54, 1, 110)
        bid(c, 54, 2, 130)
        //   Ad 55: Personal Trade by A (card 102), C submits PENDING offer -> OFF-SCREEN SELLER DIODE on Page 3!
        trade.publish(a, key(), listOf(102), 106)
        trade.mutate(c, key(), 55, 1, CREATE, lot = listOf(400))
        //   Ads 56..59: 4 more active ads on page 3 (model 108)
        for (i in 0 until 4) {
            engine.publish(b, key(), Publication(listOf(296L + i), 450L + i * 10, 950L, 107L + i))
        }
        //   Ads 60..62: 3 SCHEDULED ads (begin=+1800s, end=+3600s) -> appear at end of TIME_ASC on page 3!
        engine.publish(b, key(), Publication(listOf(300), 120, 500, 30, beginAt = start.plusSeconds(1800)))
        trade.publish(b, key(), listOf(301), 30, beginAt = start.plusSeconds(1800))
        engine.publish(a, key(), Publication(listOf(103), 150, 500, 30, beginAt = start.plusSeconds(1800)))

        // Give A some favorites (Ad 1, Ad 4, Ad 52) so FAVORITES tab has multiple sortable items
        query.favorite(a, key(), 1, true)
        query.favorite(a, key(), 4, true)
        query.favorite(a, key(), 52, true)

        verify("(SELECT count(*)=62 FROM ad)")

        val alg = Algorithm.HMAC256(UUID.randomUUID().toString())
        val inst = startFullServer(alg)
        try {
            val collectAll = System.getenv("MARKET_10C_COLLECT_ALL") ?: "0"
            val log = runBrowserScript(
                frontend!!,
                "tests/lot10cC1C2.browser.mjs",
                inst.port,
                alg,
                mapOf("MARKET_10C_COLLECT_ALL" to collectAll)
            )
            assertTrue("10C_C1_C2_OK" in log, log)
        } finally {
            inst.stop()
        }
    }

    /**
     * C3 & C4 · Lisibilité des aperçus et détails, priorité TechniqueLearntDisplay (courte 4 + longue 100),
     * lot de 16 cartes, 3 grilles d’offres, comparaison 16v16 bureau vs 375px, publication/offres,
     * clavier réel par Tab, survol 250ms/>300ms, tactile émulé réel 375px et diagnostic accueil/MainHeader.
     */
    @Test fun c3AndC4ReadabilityTooltipsKeyboardTouchAndHome() = scenario {
        val frontend = System.getenv("MARKET_BROWSER_FRONTEND")
        org.junit.Assume.assumeTrue("Local Chrome 10C C3/C4", frontend != null)

        seedCatalog10c()
        sql("""
            UPDATE user_data SET gold=50000, locked_gold=0, token=100, badge=0 WHERE user_id='$a';
            UPDATE user_data SET gold=50000, locked_gold=0, token=100, badge=0 WHERE user_id='$b';
            UPDATE user_data SET gold=50000, locked_gold=0, token=100, badge=0 WHERE user_id='$c';
            UPDATE user_data SET gold=50000, locked_gold=0, token=100, badge=0 WHERE user_id='$d';

            -- A (Alpha):
            --   100 (model 101): personal auction Ad 5 (will have active seller diode or bid!)
            --   101 (model 101): available for personal copies tooltip & publish
            --   102 (model 101): LOCKED copy for publish lock icon 🔒
            --   103 (model 101): COOLDOWN copy for publish clock icon 🕒 + native tooltip
            --   104 (model 102): available for offer on Trade Ad 4 (PENDING offer)
            --   105 (model 103): available for editing offer
            INSERT INTO user_card(id, user_id, player_card_id, matches_played, is_favorite, is_locked, sale_available_at, is_foil, is_prismatic, is_full_art, is_upgraded, is_maxed) VALUES
                (100, '$a', 101, 5, true,  false, NULL, true,  false, true,  true,  false),
                (101, '$a', 101, 2, false, false, NULL, false, true,  false, true,  false),
                (102, '$a', 101, 1, false, true,  NULL, false, false, false, false, false),
                (103, '$a', 101, 0, false, false, '${start.plusSeconds(7200)}', false, false, false, false, false),
                (104, '$a', 102, 3, false, false, NULL, true,  false, false, false, false),
                (105, '$a', 103, 1, false, false, NULL, false, false, false, false, false),
                (106, '$a', 102, 4, false, false, NULL, false, true,  false, true,  true);

            -- Techniques on A's card 101 (for Collection PlayerCardDetail non-regression check!)
            INSERT INTO technique_learnt(user_card_id, technique_id, mastery_level, mastery_progress) VALUES
                (101, 1, 1, 2),
                (101, 2, 2, 64);

            -- B (Beta):
            --   200 (model 101): Auction Ad 1 (blue) WITH short (1/2 of 4) AND very long (2/64 of 100) TechniqueLearntDisplay!
            --   201 (model 102): Auction Ad 2 (gray ineligible for A via user_card_owner!)
            --   202..204: Trade Ad 3 (purple 3-card fan)
            --   210..225: Trade Ad 4 (purple 16-card lot -> +13; card 210 has short+long techniques, card 225 = model 104 hidden 16th!)
            --   230 (model 103): Trade Ad 6 (purple 1-card)
            INSERT INTO user_card(id, user_id, player_card_id, matches_played, is_favorite, is_locked, is_foil, is_prismatic, is_full_art, is_upgraded, is_maxed) VALUES
                (200, '$b', 101, 9, false, false, true,  false, true,  true,  false),
                (201, '$b', 102, 3, false, false, false, true,  false, false, false),
                (202, '$b', 101, 1, false, false, true,  false, true,  false, false),
                (203, '$b', 102, 1, false, false, false, true,  false, false, false),
                (204, '$b', 103, 1, false, false, false, false, false, true,  false),
                (230, '$b', 103, 2, false, false, false, false, false, false, false);

            INSERT INTO user_card_owner(user_card_id, user_id, acquired_at) VALUES (201, '$a', '2026-12-01T10:00:00Z');

            INSERT INTO user_card(id, user_id, player_card_id, matches_played, is_favorite, is_locked, obtained_at, is_foil, is_prismatic, is_full_art, is_upgraded, is_maxed)
            SELECT i, '$b', CASE WHEN i = 225 THEN 104 WHEN i = 210 THEN 101 WHEN i = 211 THEN 101 ELSE 102 END,
                   2, false, false,
                   CASE WHEN i = 225 THEN '2026-12-01T00:00:00Z'::timestamptz ELSE '2026-12-20T00:00:00Z'::timestamptz END,
                   (i = 210 OR i = 211), (i = 212), (i = 210), (i = 210), (i = 225)
            FROM generate_series(210, 225) i;

            -- Short (level 1, progress 2 / step_one=4) AND very long (level 2, progress 64 / step_two=100) on BOTH Auction card 200 AND Trade card 210!
            INSERT INTO technique_learnt(user_card_id, technique_id, mastery_level, mastery_progress) VALUES
                (200, 1, 1, 2),
                (200, 2, 2, 64),
                (210, 1, 1, 2),
                (210, 2, 2, 64);

            -- C (Gamma): 16 cards (300..315) for VALIDATED 16-card offer (+13) on Trade Ad 4, + card 317 for PENDING offer on A's personal Trade Ad 5!
            INSERT INTO user_card(id, user_id, player_card_id, matches_played, is_favorite, is_locked, is_foil, is_prismatic, is_full_art, is_upgraded, is_maxed)
            SELECT i, '$c', CASE WHEN i = 300 THEN 101 WHEN i % 2 = 0 THEN 102 ELSE 103 END,
                   1, false, false, (i = 300), (i = 301), (i = 300), (i = 302), (i = 300)
            FROM generate_series(300, 320) i;

            -- D (Delta): card 400 for REJECTED offer on Trade Ad 4, card 401 for live stacked-toast offer on Trade Ad 5
            INSERT INTO user_card(id, user_id, player_card_id, matches_played, is_favorite, is_locked, is_foil, is_prismatic, is_full_art, is_upgraded, is_maxed)
            VALUES
                (400, '$d', 103, 1, false, false, false, false, false, false, false),
                (401, '$d', 102, 1, false, false, false, false, false, false, false);
        """)

        // Ad 1: Blue Auction by B (card 200 with short+long TechniqueLearntDisplay), starting=100, reserve=500, autoReject=false
        // A bids 150 -> A leads initially (yellow price!)
        engine.publish(b, key(), Publication(listOf(200), 100, 500, 30, autoReject = false))
        bid(a, 1, 1, 150)

        // Ad 2: Gray Ineligible Auction by B (card 201, A was previous owner!)
        engine.publish(b, key(), Publication(listOf(201), 120, 400, 35))

        // Ad 3: Purple 3-card Trade by B (cards 202..204)
        trade.publish(b, key(), listOf(202, 203, 204), 40)

        // Ad 4: Purple 16-card Trade by B (cards 210..225, card 210 top card w/ short+long tech, card 225 = model 104 16th!)
        // Wishes: model 101 qty 1 (no badge!), model 102 qty 2 foil (shows x2!)
        trade.publish(b, key(), (210L..225L).toList(), 45, wishes = listOf(Wish(101, 1), Wish(102, 2, foil = true)))
        // On Ad 4, create ALL 3 offer sections:
        //  1) C submits 16-card offer (300..315) -> B VALIDATES it (shows +13 in VALIDATED section!)
        trade.mutate(c, key(), 4, 1, CREATE, lot = (300L..315L).toList())
        fun latestOffer(adId: Long, u: UUID) = createStatement().use { st ->
            st.executeQuery("SELECT id, version FROM trade_offer WHERE ad_id=$adId AND user_id='$u' ORDER BY id DESC LIMIT 1")
                .use { assertTrue(it.next()); Target(it.getLong(1), it.getLong(2)) }
        }
        fun adVer(adId: Long) = createStatement().use { st ->
            st.executeQuery("SELECT version FROM ad WHERE id=$adId").use { assertTrue(it.next()); it.getLong(1) }
        }
        trade.mutate(b, key(), 4, adVer(4), VALIDATE, latestOffer(4, c))
        //  2) D submits offer [400] -> B REJECTS it (REJECTED section starts collapsed for A & B!), then A submits [104] (PENDING section -> personal offer auto-expands PENDING for A!)
        trade.mutate(d, key(), 4, adVer(4), CREATE, lot = listOf(400))
        trade.mutate(b, key(), 4, adVer(4), REJECT, latestOffer(4, d))
        trade.mutate(a, key(), 4, adVer(4), CREATE, lot = listOf(104))

        // Ad 5: Yellow Personal Trade by A (card 100) with PENDING offer from C (card 317) -> ACTIVE SELLER DIODE on yellow card!
        trade.publish(a, key(), listOf(100), 30)
        trade.mutate(c, key(), 5, 1, CREATE, lot = listOf(317))

        // Ad 6: Purple 1-card Trade by B (card 230)
        trade.publish(b, key(), listOf(230), 50)

        // Seed 1 pending offline notice for A so /inazuma/home diode is ON and Market entry opens RecapDialog!
        sql("""
            INSERT INTO market_notification(event_id, user_id, type_id, created_at, payload)
            VALUES ('${UUID.randomUUID()}', '$a', 1, '${start.minusSeconds(120)}', '{"models":["101"],"amount":"250"}'::jsonb)
        """)

        val alg = Algorithm.HMAC256(UUID.randomUUID().toString())
        val inst = startFullServer(alg)
        try {
            val collectAll = System.getenv("MARKET_10C_COLLECT_ALL") ?: "0"
            val log = runBrowserScript(
                frontend!!,
                "tests/lot10cC3C4.browser.mjs",
                inst.port,
                alg,
                mapOf("MARKET_10C_COLLECT_ALL" to collectAll)
            )
            assertTrue("10C_C3_C4_OK" in log, log)
        } finally {
            inst.stop()
        }
    }
}
