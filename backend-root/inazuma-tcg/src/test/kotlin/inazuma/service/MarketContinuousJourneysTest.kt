package com.example.inazuma.service

import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import com.example.inazuma.controller.*
import com.example.inazuma.repository.*
import io.ktor.http.*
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
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.sql.Connection
import java.time.Duration
import java.util.UUID
import kotlin.test.*

/**
 * Reprise 10A · Deux tests intégrés durables (V · Vente aux enchères et E · Échange).
 *
 * Chaque test part d'une base PostgreSQL 17 jetable indépendante sans aucune annonce cible
 * ni offre cible précréée, monte l'ensemble des 18 routes Ktor du module Inazuma TCG avec
 * relais PostgreSQL LISTEN/NOTIFY réel, et exécute trois sessions Chrome isolées (A vendeur,
 * B participant, C témoin neutre) à travers le vrai client Vue/Router/Pinia/api.ts/apiStream.ts
 * depuis /inazuma/home jusqu'aux collections finales (/inazuma/collection/me).
 */
internal class MarketContinuousJourneysTest : MarketScenario() {
    private val names = mapOf(a to "Alpha", b to "Beta", c to "Gamma")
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

    private fun Connection.seedCommonCatalog() {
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
                (5, 'Nathan Swift', 3)
            ON CONFLICT (id) DO NOTHING;
            INSERT INTO player_variant(id, nickname, description, player_id, position_id, second_position_id, energy, endurance, recovery, fight, combativeness, ardor) VALUES
                (2, 'Capitaine', 'Gardien de Raimon', 2, 4, 3, 90, 92, 88, 5, 5, 5),
                (3, 'Attaquant de Feu', 'Buteur de Raimon', 3, 1, 2, 94, 86, 84, 5, 4, 5),
                (4, 'Stratège', 'Meneur de jeu', 4, 2, 3, 89, 88, 91, 4, 5, 4),
                (5, 'Ouragan', 'Défenseur rapide', 5, 3, 2, 87, 90, 86, 4, 4, 4)
            ON CONFLICT (id) DO NOTHING;
            INSERT INTO team(id, name, logo, is_real) VALUES
                (2, 'Raimon', '/images/inz-tcg/teams/raimon.png', true),
                (3, 'Royal Academy', '/images/inz-tcg/teams/royal-academy.png', true)
            ON CONFLICT (id) DO NOTHING;

            UPDATE technique SET name='Main Céleste', description='Arrêt emblématique', power=92, element_id=2, type_id=2, mastery_id=1 WHERE id=1;
            INSERT INTO technique(id, name, description, power, element_id, type_id, mastery_id)
                VALUES (2, 'Main Magique', 'Arrêt avancé', 98, 2, 2, 1) ON CONFLICT (id) DO NOTHING;
            INSERT INTO technique(id, name, description, power, element_id, type_id, mastery_id)
                VALUES (3, 'Tornade de Feu', 'Tir de feu', 95, 1, 1, 1) ON CONFLICT (id) DO NOTHING;
            INSERT INTO player_technique(player_id, technique_id) VALUES
                (2, 1), (2, 2), (3, 3), (4, 1), (5, 1)
            ON CONFLICT DO NOTHING;
            UPDATE technique_card SET image_url='/images/inz-tcg/techniques/main_celeste.jpg' WHERE id=1;

            INSERT INTO player_card(id, title, image_url, is_available, can_be_full_art, rarity_id, expansion_id, player_id) VALUES
                (101, 'Gardien Legendaire', '/images/inz-tcg/cards/le_roi_des_gardiens_fullart.png', true, true, 5, 1, 2),
                (102, 'Tornade de Feu', '/images/inz-tcg/cards/l_attaquant_de_feu_fullart.jpg', true, true, 4, 2, 3),
                (103, 'Meneur de Genie', '/images/inz-tcg/cards/le_capitaine_fullart.jpg', true, false, 3, 3, 4),
                (104, 'Ouragan', '/images/inz-tcg/cards/l_ouragan_fullart.jpg', true, false, 2, 2, 5)
            ON CONFLICT (id) DO NOTHING;

            INSERT INTO card_team(id_card, id_team, team_order) VALUES
                (101, 2, 1),
                (102, 2, 1),
                (103, 3, 1),
                (104, 2, 1)
            ON CONFLICT DO NOTHING;

            -- Clean out seed cards/lineups from core.sql so A, B, C have 100% explicit, deterministic inventories
            DELETE FROM ad;
            DELETE FROM lineup_player;
            DELETE FROM lineup;
            DELETE FROM technique_learnt;
            UPDATE user_card SET is_locked=false;
            DELETE FROM user_card_owner;
            DELETE FROM user_card;
            DELETE FROM market_notification;
            DELETE FROM auction_sale;
            UPDATE player_card SET is_available=false WHERE id NOT IN (101, 102, 103, 104);
            DELETE FROM card_team WHERE id_card NOT IN (101, 102, 103, 104);

            -- Test-only passive audit table for created notices (avoids SQL read vs fast browser ACK race without altering production behavior)
            CREATE TABLE IF NOT EXISTS test_notice_audit(
                audit_seq bigserial PRIMARY KEY,
                notice_id bigint NOT NULL,
                user_id uuid NOT NULL,
                type_id bigint NOT NULL,
                created_at timestamptz NOT NULL,
                payload jsonb NOT NULL
            );
            CREATE OR REPLACE FUNCTION test_record_notice_audit() RETURNS trigger LANGUAGE plpgsql AS $$
            BEGIN
                INSERT INTO test_notice_audit(notice_id, user_id, type_id, created_at, payload)
                VALUES (NEW.id, NEW.user_id, NEW.type_id, NEW.created_at, NEW.payload);
                RETURN NEW;
            END;
            $$;
            DROP TRIGGER IF EXISTS trg_test_notice_audit ON market_notification;
            CREATE TRIGGER trg_test_notice_audit AFTER INSERT ON market_notification
                FOR EACH ROW EXECUTE FUNCTION test_record_notice_audit();
            DELETE FROM test_notice_audit;
        """)
    }

    private fun Connection.querySqlSnapshot(label: String): JsonObject = buildJsonObject {
        put("label", label)
        put("serverTime", time.toString())
        pool.connection.use { sqlConn ->
            fun rowsOf(sqlQuery: String): JsonArray = buildJsonArray {
                sqlConn.createStatement().use { st ->
                    st.executeQuery(sqlQuery).use { rs ->
                        val md = rs.metaData
                        val cols = md.columnCount
                        while (rs.next()) {
                            add(buildJsonObject {
                                for (i in 1..cols) {
                                    val name = md.getColumnLabel(i)
                                    val v = rs.getObject(i)
                                    when (v) {
                                        null -> put(name, JsonNull)
                                        is Boolean -> put(name, v)
                                        is Number -> put(name, v.toLong())
                                        else -> put(name, v.toString())
                                    }
                                }
                            })
                        }
                    }
                }
            }

            put("user_data", rowsOf("""
                SELECT CASE user_id WHEN '$a'::uuid THEN 'A' WHEN '$b'::uuid THEN 'B' WHEN '$c'::uuid THEN 'C' ELSE 'OTHER' END AS account,
                       gold, locked_gold, token, badge
                FROM user_data WHERE user_id IN ('$a','$b','$c') ORDER BY account
            """))
            put("user_card", rowsOf("""
                SELECT id,
                       CASE user_id WHEN '$a'::uuid THEN 'A' WHEN '$b'::uuid THEN 'B' WHEN '$c'::uuid THEN 'C' ELSE 'OTHER' END AS owner,
                       player_card_id, matches_played, is_favorite, is_locked, is_foil, is_prismatic, is_full_art, is_upgraded, is_maxed,
                       obtained_at, sale_available_at
                FROM user_card ORDER BY id
            """))
            put("user_card_owner", rowsOf("""
                SELECT user_card_id,
                       CASE user_id WHEN '$a'::uuid THEN 'A' WHEN '$b'::uuid THEN 'B' WHEN '$c'::uuid THEN 'C' ELSE 'OTHER' END AS owner,
                       acquired_at
                FROM user_card_owner ORDER BY user_card_id, acquired_at, owner
            """))
            put("technique_learnt", rowsOf("""
                SELECT user_card_id, technique_id, mastery_level, mastery_progress
                FROM technique_learnt ORDER BY user_card_id, technique_id
            """))
            put("lineup", rowsOf("""
                SELECT id,
                       CASE user_id WHEN '$a'::uuid THEN 'A' WHEN '$b'::uuid THEN 'B' WHEN '$c'::uuid THEN 'C' ELSE 'OTHER' END AS owner,
                       title, is_valid, modified_at
                FROM lineup ORDER BY id
            """))
            put("lineup_player", rowsOf("SELECT lineup_id, card_id, coordinates_id FROM lineup_player ORDER BY lineup_id, card_id"))
            put("ad", rowsOf("""
                SELECT id,
                       CASE user_id WHEN '$a'::uuid THEN 'A' WHEN '$b'::uuid THEN 'B' WHEN '$c'::uuid THEN 'C' ELSE 'OTHER' END AS seller,
                       state_id, begin_at, end_at, decision_at, is_anonymous, version
                FROM ad ORDER BY id
            """))
            put("ad_auction", rowsOf("SELECT ad_id, starting_price, reserve_price, current_price, auto_reject FROM ad_auction ORDER BY ad_id"))
            put("ad_trade", rowsOf("SELECT ad_id FROM ad_trade ORDER BY ad_id"))
            put("to_sell", rowsOf("SELECT ad_id, user_card_id FROM to_sell ORDER BY ad_id, user_card_id"))
            put("bid", rowsOf("""
                SELECT id, auction_id,
                       CASE user_id WHEN '$a'::uuid THEN 'A' WHEN '$b'::uuid THEN 'B' WHEN '$c'::uuid THEN 'C' ELSE 'OTHER' END AS bidder,
                       amount, created_at, is_anonymous
                FROM bid ORDER BY id
            """))
            put("trade_offer", rowsOf("""
                SELECT id, ad_id,
                       CASE user_id WHEN '$a'::uuid THEN 'A' WHEN '$b'::uuid THEN 'B' WHEN '$c'::uuid THEN 'C' ELSE 'OTHER' END AS author,
                       state_id, created_at, updated_at, is_anonymous, version
                FROM trade_offer ORDER BY id
            """))
            put("to_form", rowsOf("SELECT trade_offer_id, user_card_id FROM to_form ORDER BY trade_offer_id, user_card_id"))
            put("favorite_ad", rowsOf("""
                SELECT CASE user_id WHEN '$a'::uuid THEN 'A' WHEN '$b'::uuid THEN 'B' WHEN '$c'::uuid THEN 'C' ELSE 'OTHER' END AS account,
                       ad_id
                FROM favorite_ad ORDER BY ad_id, account
            """))
            put("auction_sale", rowsOf("""
                SELECT id, player_card_id, price, is_foil, is_prismatic, is_full_art, is_upgraded, is_maxed, sold_at
                FROM auction_sale ORDER BY id
            """))
            put("market_notification", rowsOf("""
                SELECT id,
                       CASE user_id WHEN '$a'::uuid THEN 'A' WHEN '$b'::uuid THEN 'B' WHEN '$c'::uuid THEN 'C' ELSE 'OTHER' END AS recipient,
                       type_id, created_at, payload::text AS payload
                FROM market_notification ORDER BY id
            """))
            put("test_notice_audit", rowsOf("""
                SELECT notice_id AS id,
                       CASE user_id WHEN '$a'::uuid THEN 'A' WHEN '$b'::uuid THEN 'B' WHEN '$c'::uuid THEN 'C' ELSE 'OTHER' END AS recipient,
                       type_id, created_at, payload::text AS payload
                FROM test_notice_audit ORDER BY audit_seq
            """))
        }
    }

    private fun Connection.startFullServer(algorithm: Algorithm): FullKtorInstance {
        val dbUrl = metaData.url
        val broker = MarketRealtimeBroker(
            nodeId = "lot10a-${UUID.randomUUID()}",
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
        val cardStuffService = CardStuffService(cardRarityRepository)
        val elementService = ElementService(elementRepository)
        val playerService = PlayerService(playerRepository)
        val playerCardService = PlayerCardService(playerCardRepository)
        val positionService = PositionService(positionRepository)
        val teamService = TeamService(teamRepository)
        val pricing = TechniqueLearningPricing(HoconApplicationConfig(
            com.typesafe.config.ConfigFactory.parseResources("technique-learning.conf").getConfig("inazuma.technique-learning")
        ))
        val techniqueService = TechniqueService(techniqueRepository, pricing)
        val techniqueCardService = TechniqueCardService(techniqueCardRepository, inventoryTechniqueService)
        val techniqueStuffService = TechniqueStuffService(techniqueTypeRepository, techniqueMasteryRepository)
        val profileRules = InazumaProfileRules(HoconApplicationConfig(
            com.typesafe.config.ConfigFactory.parseResources("profile.conf").getConfig("inazuma.profile")
        ))
        val userService = UserService(userRepository, profileRules)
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
                    cardStuffRoutes(cardStuffService = cardStuffService)
                    debugRoutes(debugService, isAdmin = { false })
                    elementRoutes(elementService = elementService)
                    inazumaUserRoutes(userService = userService)
                    playerRoutes(playerService = playerService)
                    playerCardRoutes(playerCardService = playerCardService)
                    positionRoutes(positionService = positionService)
                    teamRoutes(teamService = teamService)
                    techniqueRoutes(techniqueService = techniqueService)
                    techniqueCardRoutes(techniqueCardService = techniqueCardService)
                    techniqueStuffRoutes(techniqueStuffService = techniqueStuffService)
                    userCardRoutes(userCardService = userCardService, lineups = lineups)
                }
                // Test-only clock/sweep trigger (documented in 10A §2) and read-only SQL snapshot endpoint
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
                    val snap = querySqlSnapshot("post-clock-$offsetSec")
                    call.respond(buildJsonObject {
                        put("serverTime", time.toString())
                        put("swept", doSweep)
                        put("noticesSnapshot", snap["market_notification"]!!)
                        put("noticesAudit", snap["test_notice_audit"]!!)
                    })
                }
                get("/test-control/sql-snapshot") {
                    val label = call.request.queryParameters["label"] ?: "snapshot"
                    call.respond(querySqlSnapshot(label))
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
        algorithm: Algorithm
    ): String {
        val nodeBin = System.getenv("MARKET_NODE_BIN") ?: "node"
        val builder = ProcessBuilder(nodeBin, scriptRel).directory(File(frontendDir))
        builder.environment()["MARKET_KTOR_PORT"] = port.toString()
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

    private fun httpStatus(port: Int, algorithm: Algorithm, actor: UUID, path: String): Int {
        val client = HttpClient.newHttpClient()
        val req = HttpRequest.newBuilder(URI("http://127.0.0.1:$port/api/inazuma/market/$path"))
            .header("Authorization", "Bearer " + JWT.create().withSubject(actor.toString()).sign(algorithm))
            .GET().build()
        return client.send(req, HttpResponse.BodyHandlers.ofString()).statusCode()
    }

    /**
     * V · Vente aux enchères continue (Accueil -> Marché -> 5 onglets -> Publication UI A ->
     * Découverte et enchère directe anonyme B >= réserve -> Clôture échéance + 2e passage ->
     * Vérifications SQL + tiers C + Collections finales A et B).
     */
    @Test fun vContinuousAuctionJourney() = scenario {
        val frontend = System.getenv("MARKET_BROWSER_FRONTEND")
        org.junit.Assume.assumeTrue("Local Chrome 10A continuous Auction journey", frontend != null)

        seedCommonCatalog()
        // Independent synthetic dataset for V — ZERO pre-created ad or bid!
        sql("""
            UPDATE user_data SET gold=5000, locked_gold=0, token=100, badge=0 WHERE user_id='$a';
            UPDATE user_data SET gold=10000, locked_gold=0, token=100, badge=0 WHERE user_id='$b';
            UPDATE user_data SET gold=7500, locked_gold=0, token=100, badge=0 WHERE user_id='$c';

            -- A (Alpha): card 100 (model 101 Mark Evans, foil+fullArt+upgraded, favorite=true, matches=7, in valid lineup 5)
            --            card 101 (model 102 Axel Blaze, stays with A)
            INSERT INTO user_card(id, user_id, player_card_id, matches_played, is_favorite, is_locked, obtained_at, is_foil, is_prismatic, is_full_art, is_upgraded, is_maxed) VALUES
                (100, '$a', 101, 7, true,  false, '2026-12-20T10:00:00Z', true,  false, true,  true,  false),
                (101, '$a', 102, 2, false, false, '2026-12-20T10:05:00Z', false, true,  false, false, false),
                -- B (Beta): owns card 140 (model 102), owns ZERO copies of model 101 initially
                (140, '$b', 102, 3, false, false, '2026-12-21T12:00:00Z', true,  false, false, false, false),
                -- C (Gamma, neutral witness): owns card 30 (model 103, favorite=true, matches=4) in valid lineup 6
                (30,  '$c', 103, 4, true,  false, '2026-12-19T08:00:00Z', false, false, false, true,  false);

            INSERT INTO technique_learnt(user_card_id, technique_id, mastery_level, mastery_progress) VALUES
                (100, 1, 2, 3),
                (100, 2, 1, 4);

            INSERT INTO lineup(id, title, is_valid, user_id) VALUES
                (5, 'Equipe Alpha V', true, '$a'),
                (6, 'Equipe Gamma V', true, '$c');
            INSERT INTO lineup_player(lineup_id, card_id, coordinates_id) VALUES
                (5, 100, 1),
                (6, 30,  1);
        """)
        verify("NOT EXISTS(TABLE ad) AND NOT EXISTS(TABLE bid) AND NOT EXISTS(TABLE auction_sale)")

        val alg = Algorithm.HMAC256(UUID.randomUUID().toString())
        val inst = startFullServer(alg)
        try {
            val log = runBrowserScript(frontend!!, "tests/continuousAuction.browser.mjs", inst.port, alg)
            assertTrue("10A_V_CONTINUOUS_AUCTION_OK" in log, log)
            val adIdMatch = Regex("10A_V_PUBLISHED_AD_ID=(\\d+)").find(log)
            assertNotNull(adIdMatch, "Published ad ID must be logged from UI flow")
            val adId = adIdMatch.groupValues[1]

            // Independent final PostgreSQL assertions on the exact same exemplar (id=100)
            verify("NOT EXISTS(TABLE ad) AND NOT EXISTS(TABLE ad_auction) AND NOT EXISTS(TABLE to_sell) AND NOT EXISTS(TABLE bid) AND NOT EXISTS(TABLE favorite_ad)")
            verify("""(SELECT count(*)=1 FROM auction_sale)
                AND EXISTS(SELECT FROM auction_sale WHERE player_card_id=101 AND price=250
                    AND is_foil AND NOT is_prismatic AND is_full_art AND is_upgraded AND NOT is_maxed)""")
            verify("""(SELECT user_id='$b' AND NOT is_locked AND NOT is_favorite AND matches_played=7
                    AND obtained_at > '2026-12-25T17:30:00Z'::timestamptz
                    AND sale_available_at = '${start.plusSeconds(1800) + rules.cooldown}'::timestamptz
                    FROM user_card WHERE id=100)""")
            verify("(SELECT count(*)=2 FROM user_card_owner WHERE user_card_id=100 AND user_id IN ('$a','$b'))")
            verify("""(SELECT count(*)=2 FROM technique_learnt WHERE user_card_id=100
                    AND ((technique_id=1 AND mastery_level=2 AND mastery_progress=3)
                      OR (technique_id=2 AND mastery_level=1 AND mastery_progress=4)))""")
            verify("NOT EXISTS(SELECT FROM lineup_player WHERE lineup_id=5 AND card_id=100) AND (SELECT NOT is_valid AND modified_at IS NOT NULL FROM lineup WHERE id=5)")
            verify("(SELECT user_id='$a' AND NOT is_locked AND sale_available_at IS NULL FROM user_card WHERE id=101)")
            verify("(SELECT user_id='$b' AND NOT is_locked AND sale_available_at IS NULL FROM user_card WHERE id=140)")
            // Exact balances: A +250, B -250 & locked_gold=0, C unchanged
            verify("(SELECT gold=5250 AND locked_gold=0 FROM user_data WHERE user_id='$a')")
            verify("(SELECT gold=9750 AND locked_gold=0 FROM user_data WHERE user_id='$b')")
            verify("(SELECT gold=7500 AND locked_gold=0 FROM user_data WHERE user_id='$c')")
            // Witness C untouched & all notices acknowledged and deleted
            verify("(SELECT user_id='$c' AND NOT is_locked AND is_favorite AND matches_played=4 AND sale_available_at IS NULL FROM user_card WHERE id=30)")
            verify("EXISTS(SELECT FROM lineup_player WHERE lineup_id=6 AND card_id=30) AND (SELECT is_valid FROM lineup WHERE id=6)")
            verify("NOT EXISTS(TABLE market_notification)")
            verify("(SELECT count(*)=2 FROM test_notice_audit) AND NOT EXISTS(SELECT FROM test_notice_audit WHERE user_id='$c')")
            // Rights revoked after closure for all 3 accounts
            assertEquals(404, httpStatus(inst.port, alg, a, "auctions/$adId"))
            assertEquals(404, httpStatus(inst.port, alg, b, "auctions/$adId"))
            assertEquals(404, httpStatus(inst.port, alg, c, "auctions/$adId"))
        } finally {
            inst.stop()
        }
    }

    /**
     * E · Échange continu (Accueil -> Marché -> Publication UI lot de 2 cartes A anonyme ->
     * Découverte et proposition UI 2 cartes B identifié avec confirmation ->
     * Validation directe A sans confirmation (verrouillage) -> Acceptation explicite A avec confirmation ->
     * Vérifications SQL bidirectionnelles + tiers C + Collections finales A et B).
     */
    @Test fun eContinuousTradeJourney() = scenario {
        val frontend = System.getenv("MARKET_BROWSER_FRONTEND")
        org.junit.Assume.assumeTrue("Local Chrome 10A continuous Trade journey", frontend != null)

        seedCommonCatalog()
        // Independent synthetic dataset for E — ZERO pre-created ad or offer!
        sql("""
            UPDATE user_data SET gold=5000, locked_gold=0, token=100, badge=0 WHERE user_id='$a';
            UPDATE user_data SET gold=8000, locked_gold=0, token=100, badge=0 WHERE user_id='$b';
            UPDATE user_data SET gold=6500, locked_gold=0, token=100, badge=0 WHERE user_id='$c';

            -- A (Alpha): publishes 2-card lot [100, 101]; keeps card 102
            -- B (Beta): proposes 2-card lot [140 (in 24h resale cooldown!), 141]; keeps card 142
            -- C (Gamma): neutral witness with card 30 in valid lineup 7
            INSERT INTO user_card(id, user_id, player_card_id, matches_played, is_favorite, is_locked, obtained_at, sale_available_at, is_foil, is_prismatic, is_full_art, is_upgraded, is_maxed) VALUES
                (100, '$a', 101, 7, true,  false, '2026-12-20T10:00:00Z', NULL, true,  false, true,  true,  false),
                (101, '$a', 102, 3, false, false, '2026-12-20T10:05:00Z', NULL, false, true,  false, false, false),
                (102, '$a', 103, 1, false, false, '2026-12-20T10:10:00Z', NULL, false, false, false, false, false),
                (140, '$b', 103, 5, true,  false, '2026-12-21T12:00:00Z', '${start.plusSeconds(86400)}', true,  false, false, true,  true),
                (141, '$b', 104, 4, false, false, '2026-12-21T12:05:00Z', NULL, false, true,  false, false, false),
                (142, '$b', 102, 2, false, false, '2026-12-21T12:10:00Z', NULL, false, false, false, false, false),
                (30,  '$c', 101, 6, true,  false, '2026-12-19T08:00:00Z', NULL, false, false, false, true,  false);

            INSERT INTO technique_learnt(user_card_id, technique_id, mastery_level, mastery_progress) VALUES
                (100, 1, 2, 3),
                (100, 2, 1, 4),
                (101, 3, 1, 2),
                (140, 1, 3, 0);

            INSERT INTO lineup(id, title, is_valid, user_id) VALUES
                (5, 'Equipe Alpha E', true, '$a'),
                (6, 'Equipe Beta E',  true, '$b'),
                (7, 'Equipe Gamma E', true, '$c');
            INSERT INTO lineup_player(lineup_id, card_id, coordinates_id) VALUES
                (5, 100, 1),
                (6, 140, 1),
                (7, 30,  1);
        """)
        verify("NOT EXISTS(TABLE ad) AND NOT EXISTS(TABLE trade_offer) AND NOT EXISTS(TABLE auction_sale)")

        val alg = Algorithm.HMAC256(UUID.randomUUID().toString())
        val inst = startFullServer(alg)
        try {
            val log = runBrowserScript(frontend!!, "tests/continuousTrade.browser.mjs", inst.port, alg)
            assertTrue("10A_E_CONTINUOUS_TRADE_OK" in log, log)
            val adIdMatch = Regex("10A_E_PUBLISHED_AD_ID=(\\d+)").find(log)
            assertNotNull(adIdMatch, "Published trade ad ID must be logged from UI flow")
            val adId = adIdMatch.groupValues[1]

            // Independent final PostgreSQL assertions on BOTH directions [100,101]->B and [140,141]->A
            verify("NOT EXISTS(TABLE ad) AND NOT EXISTS(TABLE ad_trade) AND NOT EXISTS(TABLE to_sell) AND NOT EXISTS(TABLE trade_offer) AND NOT EXISTS(TABLE to_form) AND NOT EXISTS(TABLE trade_wish) AND NOT EXISTS(TABLE favorite_ad)")
            verify("(SELECT count(*)=0 FROM auction_sale)")
            // Balances 100% unchanged
            verify("(SELECT gold=5000 AND locked_gold=0 FROM user_data WHERE user_id='$a')")
            verify("(SELECT gold=8000 AND locked_gold=0 FROM user_data WHERE user_id='$b')")
            verify("(SELECT gold=6500 AND locked_gold=0 FROM user_data WHERE user_id='$c')")
            // Direction A -> B: cards 100, 101
            verify("""(SELECT user_id='$b' AND NOT is_locked AND NOT is_favorite AND matches_played=7
                    AND obtained_at >= '$start'::timestamptz
                    AND sale_available_at = '${time + rules.cooldown}'::timestamptz
                    FROM user_card WHERE id=100)""")
            verify("""(SELECT user_id='$b' AND NOT is_locked AND NOT is_favorite AND matches_played=3
                    AND obtained_at >= '$start'::timestamptz
                    AND sale_available_at = '${time + rules.cooldown}'::timestamptz
                    FROM user_card WHERE id=101)""")
            verify("(SELECT count(*)=2 FROM user_card_owner WHERE user_card_id=100 AND user_id IN ('$a','$b'))")
            verify("(SELECT count(*)=2 FROM user_card_owner WHERE user_card_id=101 AND user_id IN ('$a','$b'))")
            verify("(SELECT count(*)=2 FROM technique_learnt WHERE user_card_id=100)")
            verify("(SELECT count(*)=1 FROM technique_learnt WHERE user_card_id=101 AND technique_id=3 AND mastery_level=1 AND mastery_progress=2)")
            verify("NOT EXISTS(SELECT FROM lineup_player WHERE lineup_id=5 AND card_id=100) AND (SELECT NOT is_valid AND modified_at IS NOT NULL FROM lineup WHERE id=5)")
            // Direction B -> A: cards 140, 141 (including replacing 140's previous 24h cooldown with full 72h!)
            verify("""(SELECT user_id='$a' AND NOT is_locked AND NOT is_favorite AND matches_played=5
                    AND obtained_at >= '$start'::timestamptz
                    AND sale_available_at = '${time + rules.cooldown}'::timestamptz
                    FROM user_card WHERE id=140)""")
            verify("""(SELECT user_id='$a' AND NOT is_locked AND NOT is_favorite AND matches_played=4
                    AND obtained_at >= '$start'::timestamptz
                    AND sale_available_at = '${time + rules.cooldown}'::timestamptz
                    FROM user_card WHERE id=141)""")
            verify("(SELECT count(*)=2 FROM user_card_owner WHERE user_card_id=140 AND user_id IN ('$b','$a'))")
            verify("(SELECT count(*)=2 FROM user_card_owner WHERE user_card_id=141 AND user_id IN ('$b','$a'))")
            verify("(SELECT count(*)=1 FROM technique_learnt WHERE user_card_id=140 AND technique_id=1 AND mastery_level=3 AND mastery_progress=0)")
            verify("NOT EXISTS(SELECT FROM lineup_player WHERE lineup_id=6 AND card_id=140) AND (SELECT NOT is_valid AND modified_at IS NOT NULL FROM lineup WHERE id=6)")
            // Untouched cards for A, B, and neutral witness C
            verify("(SELECT user_id='$a' AND NOT is_locked AND sale_available_at IS NULL FROM user_card WHERE id=102)")
            verify("(SELECT user_id='$b' AND NOT is_locked AND sale_available_at IS NULL FROM user_card WHERE id=142)")
            verify("(SELECT user_id='$c' AND NOT is_locked AND is_favorite AND matches_played=6 AND sale_available_at IS NULL FROM user_card WHERE id=30)")
            verify("EXISTS(SELECT FROM lineup_player WHERE lineup_id=7 AND card_id=30) AND (SELECT is_valid FROM lineup WHERE id=7)")
            verify("NOT EXISTS(TABLE market_notification)")
            verify("(SELECT count(*)=2 FROM test_notice_audit) AND NOT EXISTS(SELECT FROM test_notice_audit WHERE user_id='$c')")
            // Rights revoked after closure for all 3 accounts
            assertEquals(404, httpStatus(inst.port, alg, a, "trades/$adId"))
            assertEquals(404, httpStatus(inst.port, alg, b, "trades/$adId"))
            assertEquals(404, httpStatus(inst.port, alg, c, "trades/$adId"))
        } finally {
            inst.stop()
        }
    }
}
