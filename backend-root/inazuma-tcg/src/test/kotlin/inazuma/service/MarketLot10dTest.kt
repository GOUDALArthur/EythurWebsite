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
 * Lot 10D · Recette finale locale :
 *  - d01TouchScrollZoomComparisonAndSettlement (§3.1–§3.4)
 *  - d02NonTrivialReturnWithActiveFilterAndCustomSort (§3.5)
 *  - d03ExclusionsAndRetentionAudit (C01-03 exclusions + auction_sale retention + user_card_owner interne)
 */
internal class MarketLot10dTest : MarketScenario() {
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

    private fun Connection.seedCatalog10d() {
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
                (3, 'Vent', '/images/inz-tcg/tokens/training-token.png')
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
                (4, 'Jude Sharp', 3)
            ON CONFLICT (id) DO NOTHING;
            INSERT INTO player_variant(id, nickname, description, player_id, position_id, second_position_id, energy, endurance, recovery, fight, combativeness, ardor) VALUES
                (2, 'Capitaine', 'Gardien de Raimon', 2, 4, 3, 90, 92, 88, 5, 5, 5),
                (3, 'Attaquant de Feu', 'Buteur de Raimon', 3, 1, 2, 94, 86, 84, 5, 4, 5),
                (4, 'Stratège', 'Meneur de jeu', 4, 2, 3, 89, 88, 91, 4, 5, 4)
            ON CONFLICT (id) DO NOTHING;
            INSERT INTO team(id, name, logo, is_real) VALUES
                (2, 'Raimon', '/images/inz-tcg/teams/raimon.png', true),
                (3, 'Royal Academy', '/images/inz-tcg/teams/royal-academy.png', true)
            ON CONFLICT (id) DO NOTHING;

            UPDATE technique_mastery SET step_one=4, step_two=100 WHERE id=1;
            UPDATE technique SET name='Main Céleste', description='Arrêt', power=92, element_id=2, type_id=2, mastery_id=1 WHERE id=1;
            INSERT INTO technique(id, name, description, power, element_id, type_id, mastery_id)
                VALUES (2, 'Main Magique', 'Arrêt long', 98, 2, 2, 1) ON CONFLICT (id) DO NOTHING;
            INSERT INTO player_technique(player_id, technique_id) VALUES (2, 1), (2, 2), (3, 1), (4, 1) ON CONFLICT DO NOTHING;
            UPDATE technique_card SET image_url='/images/inz-tcg/techniques/main_celeste.jpg' WHERE id=1;

            INSERT INTO player_card(id, title, image_url, is_available, can_be_full_art, rarity_id, expansion_id, player_id) VALUES
                (101, 'Gardien Legendaire', '/images/inz-tcg/cards/le_roi_des_gardiens_fullart.png?m=101', true, true,  5, 1, 2),
                (102, 'Tornade de Feu',     '/images/inz-tcg/cards/l_attaquant_de_feu_fullart.jpg?m=102',  true, true,  4, 2, 3),
                (103, 'Meneur de Genie',    '/images/inz-tcg/cards/le_capitaine_fullart.jpg?m=103',        true, false, 3, 3, 4),
                (104, 'Modele Cache 16e',   '/images/inz-tcg/cards/l_ouragan_fullart.jpg?m=104',           true, false, 1, 2, 2),
                (110, 'Offre Carte 16e',    '/images/inz-tcg/cards/le_capitaine_fullart.jpg?m=110',        true, false, 1, 3, 4)
            ON CONFLICT (id) DO NOTHING;

            INSERT INTO card_team(id_card, id_team, team_order) VALUES
                (101, 2, 1), (102, 2, 1), (103, 3, 1), (104, 2, 1), (110, 3, 1)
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
            UPDATE player_card SET is_available=false WHERE id NOT IN (101, 102, 103, 104, 110);
            DELETE FROM card_team WHERE id_card NOT IN (101, 102, 103, 104, 110);

            CREATE TABLE IF NOT EXISTS test_notice_audit_10d(
                audit_seq bigserial PRIMARY KEY,
                notice_id bigint NOT NULL,
                user_id uuid NOT NULL,
                type_id bigint NOT NULL
            );
            CREATE OR REPLACE FUNCTION test_record_notice_audit_10d() RETURNS trigger LANGUAGE plpgsql AS $$
            BEGIN
                INSERT INTO test_notice_audit_10d(notice_id, user_id, type_id) VALUES (NEW.id, NEW.user_id, NEW.type_id);
                RETURN NEW;
            END;
            $$;
            DROP TRIGGER IF EXISTS trg_test_notice_audit_10d ON market_notification;
            CREATE TRIGGER trg_test_notice_audit_10d AFTER INSERT ON market_notification
                FOR EACH ROW EXECUTE FUNCTION test_record_notice_audit_10d();
            DELETE FROM test_notice_audit_10d;
        """)
    }

    private fun Connection.str(query: String): String = createStatement().use { st ->
        st.executeQuery(query).use { rs ->
            assertTrue(rs.next(), query)
            rs.getString(1)
        }
    }

    private fun Connection.snapshot10d(): JsonObject = buildJsonObject {
        put("ad2Exists", str("SELECT EXISTS(SELECT 1 FROM ad WHERE id=2)") == "t")
        put("ad2OffersCount", str("SELECT count(*) FROM trade_offer WHERE ad_id=2").toInt())
        put("auctionSalesCount", str("SELECT count(*) FROM auction_sale").toInt())
        put("bOwns230to245", str("SELECT count(*) FROM user_card WHERE id BETWEEN 230 AND 245 AND user_id='$b'").toInt())
        put("dOwns230to245", str("SELECT count(*) FROM user_card WHERE id BETWEEN 230 AND 245 AND user_id='$d'").toInt())
        put("bOwns300to315", str("SELECT count(*) FROM user_card WHERE id BETWEEN 300 AND 315 AND user_id='$b'").toInt())
        put("dOwns300to315", str("SELECT count(*) FROM user_card WHERE id BETWEEN 300 AND 315 AND user_id='$d'").toInt())
        put("lockedInTraded32", str("SELECT count(*) FROM user_card WHERE (id BETWEEN 230 AND 245 OR id BETWEEN 300 AND 315) AND is_locked").toInt())
        put("cooldownOnTraded32", str("SELECT count(*) FROM user_card WHERE (id BETWEEN 230 AND 245 OR id BETWEEN 300 AND 315) AND sale_available_at IS NOT NULL").toInt())
        put("bGold", str("SELECT gold FROM user_data WHERE user_id='$b'").toLong())
        put("dGold", str("SELECT gold FROM user_data WHERE user_id='$d'").toLong())
        putJsonObject("witnessC") {
            put("gold", str("SELECT gold FROM user_data WHERE user_id='$c'").toLong())
            put("lockedGold", str("SELECT locked_gold FROM user_data WHERE user_id='$c'").toLong())
            put("ownsCard400", str("SELECT EXISTS(SELECT 1 FROM user_card WHERE id=400 AND user_id='$c' AND NOT is_locked)") == "t")
            put("notices", str("SELECT count(*) FROM market_notification WHERE user_id='$c'").toInt())
        }
    }

    private fun Connection.startFullServer(algorithm: Algorithm): FullKtorInstance {
        val dbUrl = metaData.url
        val broker = MarketRealtimeBroker(
            nodeId = "lot10d-${UUID.randomUUID()}",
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

        val connRef = this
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
                get("/test-control/db-snapshot") {
                    val snap = synchronized(connRef) { connRef.snapshot10d() }
                    call.respond(snap)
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
        stdinLines: List<String>,
        extraEnv: Map<String, String> = emptyMap()
    ): String {
        val nodeBin = System.getenv("MARKET_NODE_BIN") ?: "node"
        val builder = ProcessBuilder(nodeBin, scriptRel).directory(File(frontendDir))
        builder.environment()["MARKET_KTOR_PORT"] = port.toString()
        for ((k, v) in extraEnv) builder.environment()[k] = v
        val child = builder.redirectErrorStream(true).start()
        child.outputStream.bufferedWriter().use { w ->
            for (line in stdinLines) {
                w.write(line)
                w.newLine()
            }
        }
        val log = child.inputStream.bufferedReader().readText()
        println(log)
        assertEquals(0, child.waitFor(), log)
        return log
    }

    /**
     * Lot 10D · §3.1–§3.4 : Défilement tactile CDP réel, lecture 16v16 (envoi + acceptation,
     * bureau souris + 375px tactile), zoom persistant C4-07 (avant/après + changement de mode),
     * preuve exacte consultation / abandon / confirmation et règlement unique en base.
     */
    @Test fun d01TouchScrollZoomComparisonAndSettlement() = scenario {
        val frontend = System.getenv("MARKET_BROWSER_FRONTEND")
        org.junit.Assume.assumeTrue("Local Chrome 10D complement", frontend != null)

        seedCatalog10d()
        sql("""
            UPDATE user_data SET gold=50000, locked_gold=0, token=100, badge=0 WHERE user_id='$a';
            UPDATE user_data SET gold=50000, locked_gold=0, token=100, badge=0 WHERE user_id='$b';
            UPDATE user_data SET gold=7500,  locked_gold=0, token=100, badge=0 WHERE user_id='$c';
            UPDATE user_data SET gold=50000, locked_gold=0, token=100, badge=0 WHERE user_id='$d';

            -- A (offerer on Ad 1): 15 copies of model 102 (100..114) + 1 copy of model 110 "Offre Carte 16e" (115)
            INSERT INTO user_card(id, user_id, player_card_id, matches_played, is_favorite, is_locked, is_foil, is_prismatic, is_full_art, is_upgraded, is_maxed)
            SELECT i, '$a', CASE WHEN i = 115 THEN 110 ELSE 102 END, 1, false, false, (i = 100), false, false, (i = 100), (i = 115)
            FROM generate_series(100, 115) i;

            -- B (seller of Trade Ad 1 [210..225] and Trade Ad 2 [230..245]):
            -- Card 225 and Card 245 are model 104 ("Modele Cache 16e", rarity NULL -> 16th card!)
            INSERT INTO user_card(id, user_id, player_card_id, matches_played, is_favorite, is_locked, is_foil, is_prismatic, is_full_art, is_upgraded, is_maxed)
            SELECT i, '$b', CASE WHEN i = 225 THEN 104 WHEN i = 210 THEN 101 ELSE 102 END, 2, false, false, (i = 210), (i = 211), (i = 210), (i = 210), (i = 225)
            FROM generate_series(210, 225) i;

            INSERT INTO user_card(id, user_id, player_card_id, matches_played, is_favorite, is_locked, is_foil, is_prismatic, is_full_art, is_upgraded, is_maxed)
            SELECT i, '$b', CASE WHEN i = 245 THEN 104 WHEN i = 230 THEN 101 ELSE 102 END, 2, false, false, (i = 230), (i = 231), (i = 230), (i = 230), (i = 245)
            FROM generate_series(230, 245) i;

            INSERT INTO technique_learnt(user_card_id, technique_id, mastery_level, mastery_progress) VALUES
                (245, 1, 1, 2),
                (245, 2, 2, 64);

            -- C (neutral third-party witness): card 400 untouched
            INSERT INTO user_card(id, user_id, player_card_id, matches_played, is_favorite, is_locked)
            VALUES (400, '$c', 103, 4, false, false);

            -- D (offerer of 16-card VALIDATED offer on Ad 2): cards 300..315, card 315 = model 110 ("Offre Carte 16e", rarity NULL -> 16th card!)
            INSERT INTO user_card(id, user_id, player_card_id, matches_played, is_favorite, is_locked, is_foil, is_prismatic, is_full_art, is_upgraded, is_maxed)
            SELECT i, '$d', CASE WHEN i = 315 THEN 110 WHEN i = 300 THEN 101 ELSE 103 END, 1, false, false, (i = 300), (i = 301), (i = 300), (i = 302), (i = 315)
            FROM generate_series(300, 315) i;
        """)

        // Ad 1: 16-card Trade by B (cards 210..225) for Offer Submission 16v16
        trade.publish(b, key(), (210L..225L).toList(), 40)
        // Ad 2: 16-card Trade by B (cards 230..245) with D's 16-card VALIDATED offer (300..315)
        trade.publish(b, key(), (230L..245L).toList(), 45)
        trade.mutate(d, key(), 2, 1, CREATE, lot = (300L..315L).toList())
        val offerD = createStatement().use { st ->
            st.executeQuery("SELECT id, version FROM trade_offer WHERE ad_id=2 AND user_id='$d'").use {
                assertTrue(it.next())
                Target(it.getLong(1), it.getLong(2))
            }
        }
        trade.mutate(b, key(), 2, 2, VALIDATE, offerD)

        val alg = Algorithm.HMAC256(UUID.randomUUID().toString())
        val inst = startFullServer(alg)
        try {
            val collectAll = System.getenv("MARKET_10D_COLLECT_ALL") ?: "0"
            val log = runBrowserScript(
                frontend!!,
                "tests/lot10dComplement.browser.mjs",
                inst.port,
                listOf(
                    JWT.create().withSubject(a.toString()).sign(alg),
                    JWT.create().withSubject(b.toString()).sign(alg),
                    JWT.create().withSubject(c.toString()).sign(alg),
                    JWT.create().withSubject(d.toString()).sign(alg),
                    a.toString(), b.toString(), c.toString(), d.toString()
                ),
                mapOf("MARKET_10D_COLLECT_ALL" to collectAll)
            )
            assertTrue("10D_COMPLEMENT_OK" in log, log)
        } finally {
            inst.stop()
        }

        // Direct SQL verification after browser exits:
        // 1) Ad 1 has A's 16-card PENDING offer (cards 100..115 unlocked)
        verify("(SELECT count(*)=1 FROM trade_offer WHERE ad_id=1 AND user_id='$a' AND state_id=1)")
        verify("(SELECT count(*)=16 FROM to_form f JOIN trade_offer o ON o.id=f.trade_offer_id WHERE o.ad_id=1 AND o.user_id='$a')")
        verify("(SELECT count(*)=0 FROM user_card WHERE id BETWEEN 100 AND 115 AND is_locked)")
        // 2) Ad 2 settled cleanly between B and D, witness C untouched!
        verify("(SELECT count(*)=0 FROM ad WHERE id=2)")
        verify("(SELECT count(*)=16 FROM user_card WHERE id BETWEEN 230 AND 245 AND user_id='$d' AND NOT is_locked AND sale_available_at IS NOT NULL)")
        verify("(SELECT count(*)=16 FROM user_card WHERE id BETWEEN 300 AND 315 AND user_id='$b' AND NOT is_locked AND sale_available_at IS NOT NULL)")
        verify("(SELECT count(*)=16 FROM user_card_owner WHERE user_card_id BETWEEN 230 AND 245 AND user_id='$d')")
        verify("(SELECT count(*)=16 FROM user_card_owner WHERE user_card_id BETWEEN 300 AND 315 AND user_id='$b')")
        verify("(SELECT count(*)=0 FROM auction_sale)")
        // Passive audit confirms TRADE_COMPLETED (type_id=3) was recorded for BOTH B and D (0 for C);
        // online B already ACKed its live notice (0 remaining in market_notification), offline D retains 1 pending!
        verify("(SELECT count(*)=1 FROM test_notice_audit_10d WHERE user_id='$b' AND type_id=3)")
        verify("(SELECT count(*)=1 FROM test_notice_audit_10d WHERE user_id='$d' AND type_id=3)")
        verify("(SELECT count(*)=0 FROM test_notice_audit_10d WHERE user_id='$c')")
        verify("(SELECT count(*)=0 FROM market_notification WHERE user_id='$b')")
        verify("(SELECT count(*)=1 FROM market_notification WHERE user_id='$d' AND type_id=3)")
        verify("(SELECT gold=7500 AND locked_gold=0 FROM user_data WHERE user_id='$c')")
        verify("(SELECT user_id='$c' AND NOT is_locked AND matches_played=4 FROM user_card WHERE id=400)")
        verify("(SELECT count(*)=0 FROM market_notification WHERE user_id='$c')")
    }

    /**
     * Lot 10D · §3.5 : Retour page 3 avec filtre actif (Échanges + Foil) et tri non défaut (TIME_DESC),
     * après fermeture de fiche, abandon d’éditeur d’offre et sortie/retour dans la session.
     */
    @Test fun d02NonTrivialReturnWithActiveFilterAndCustomSort() = scenario {
        val frontend = System.getenv("MARKET_BROWSER_FRONTEND")
        org.junit.Assume.assumeTrue("Local Chrome 10D non-trivial return", frontend != null)

        seedCatalog10d()
        sql("""
            UPDATE user_data SET gold=50000, locked_gold=0, token=100, badge=0 WHERE user_id='$a';
            UPDATE user_data SET gold=50000, locked_gold=0, token=100, badge=0 WHERE user_id='$b';

            -- A owns 2 cards so offer editor works
            INSERT INTO user_card(id, user_id, player_card_id, is_locked, is_favorite) VALUES
                (100, '$a', 103, false, false),
                (101, '$a', 102, false, false);

            -- B owns 56 Foil cards (200..255) for matching Trades + 10 non-matching cards (260..269)
            INSERT INTO user_card(id, user_id, player_card_id, is_locked, is_favorite, is_foil)
            SELECT i, '$b', 101, false, false, true FROM generate_series(200, 255) i;

            INSERT INTO user_card(id, user_id, player_card_id, is_locked, is_favorite, is_foil)
            SELECT i, '$b', 102, false, false, false FROM generate_series(260, 269) i;
        """)

        // Publish 56 Foil Trades (matching type=TRADE + isFoil=true) with distinct durations 35..90m
        for (i in 0 until 56) {
            trade.publish(b, key(), listOf(200L + i), 35L + i)
        }
        // Publish 5 non-Foil Trades + 5 Auctions (excluded by active filters!)
        for (i in 0 until 5) {
            trade.publish(b, key(), listOf(260L + i), 31L + i)
            engine.publish(b, key(), Publication(listOf(265L + i), 100, 300, 31L + i))
        }
        verify("(SELECT count(*)=66 FROM ad)")

        val alg = Algorithm.HMAC256(UUID.randomUUID().toString())
        val inst = startFullServer(alg)
        try {
            val log = runBrowserScript(
                frontend!!,
                "tests/lot10dNonTrivialReturn.browser.mjs",
                inst.port,
                listOf(JWT.create().withSubject(a.toString()).sign(alg), a.toString())
            )
            assertTrue("10D_NONTRIVIAL_RETURN_OK" in log, log)
        } finally {
            inst.stop()
        }
    }

    /**
     * Lot 10D · C01-03 : Vérification HTTP & SQL des exclusions explicites du §1
     * (pas d'enchère par lot, pas de mise auto, pas de commission, pas d'historique personnel,
     * pas d'estimations ni graphiques de prix) + conservation de auction_sale pour futures statistiques
     * + distinction entre user_card_owner interne et historique affiché.
     */
    @Test fun d03ExclusionsAndRetentionAudit() = scenario {
        val alg = Algorithm.HMAC256(UUID.randomUUID().toString())
        val tokenA = JWT.create().withSubject(a.toString()).sign(alg)
        val tokenB = JWT.create().withSubject(b.toString()).sign(alg)

        // 1) Schema audit: no commission/auto-bid/price-estimate tables or columns
        verify("NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema='public' AND table_name='bid' AND column_name ~* '(max|auto|proxy)')")
        verify("NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema='public' AND table_name='ad_auction' AND column_name ~* '(commission|fee|tax)')")
        verify("NOT EXISTS (SELECT 1 FROM information_schema.tables WHERE table_schema='public' AND table_name ~* '(history|estimate|chart|commission|autobid)')")

        // 2) HTTP route audit via real embedded Ktor Netty server
        val srv = embeddedServer(Netty, host = "127.0.0.1", port = 0) {
            install(ContentNegotiation) { json() }
            install(Authentication) {
                jwt("auth-jwt") {
                    verifier(JWT.require(alg).acceptLeeway(0).build())
                    validate { JWTPrincipal(it.payload) }
                }
            }
            routing {
                authenticate("auth-jwt") {
                    auctionRoutes(engine, auctionDetail)
                    tradeRoutes(trade, tradeDetail)
                    marketQueryRoutes(query)
                    marketRealtimeRoutes(MarketRealtimeBroker("audit", clock), notices, clock)
                }
            }
        }.start(wait = false)
        val port = runBlocking { srv.resolvedConnectors().single().port }
        val http = HttpClient.newHttpClient()
        fun reqGet(path: String, token: String): HttpResponse<String> = http.send(
            HttpRequest.newBuilder(URI("http://127.0.0.1:$port$path"))
                .header("Authorization", "Bearer $token")
                .GET().build(),
            HttpResponse.BodyHandlers.ofString()
        )
        fun reqPost(path: String, token: String, body: String): HttpResponse<String> = http.send(
            HttpRequest.newBuilder(URI("http://127.0.0.1:$port$path"))
                .header("Authorization", "Bearer $token")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(),
            HttpResponse.BodyHandlers.ofString()
        )
        try {
            // 2a) Batch auction (>1 card) rejected!
            val op1 = Json.parseToJsonElement(
                reqPost("/api/inazuma/market/operations", tokenA, "{}").body()
            ).jsonObject["operationId"]!!.jsonPrimitive.content

            val batchRes = reqPost(
                "/api/inazuma/market/auctions",
                tokenA,
                """{"operationId":"$op1","cards":["10","11"],"startingPrice":"100","reservePrice":"100","durationMinutes":30}"""
            )
            assertEquals(400, batchRes.statusCode(), "Batch auction (>1 card) must be rejected: ${batchRes.body()}")
            assertTrue("invalid_lot" in batchRes.body(), "Batch auction error code must be invalid_lot: ${batchRes.body()}")

            // 2b) Auto-bid extra fields rejected with 400!
            engine.publish(a, key(), Publication(listOf(10), 100, 100, 30))
            val op2 = Json.parseToJsonElement(
                reqPost("/api/inazuma/market/operations", tokenB, "{}").body()
            ).jsonObject["operationId"]!!.jsonPrimitive.content

            val autoBidRes = reqPost(
                "/api/inazuma/market/auctions/1/bids",
                tokenB,
                """{"operationId":"$op2","version":"1","amount":"100","maxAmount":"200","autoBid":true,"anonymous":false}"""
            )
            assertEquals(400, autoBidRes.statusCode(), "Auto-bid parameters must be rejected: ${autoBidRes.body()}")

            // 2c) Non-existent personal history / price estimates / charts endpoints -> 404
            for (excludedPath in listOf(
                "/api/inazuma/market/history",
                "/api/inazuma/market/sales",
                "/api/inazuma/market/stats",
                "/api/inazuma/market/estimates",
                "/api/inazuma/market/charts",
                "/api/inazuma/market/prices"
            )) {
                val r = reqGet(excludedPath, tokenA)
                assertEquals(404, r.statusCode(), "Excluded endpoint $excludedPath must not exist")
            }

            // 2d) Real auction sale at 100 -> ZERO commission, ad deleted, auction_sale preserved WITHOUT ad/card/user IDs!
            val aGoldBefore = str("SELECT gold FROM user_data WHERE user_id='$a'").toLong()
            val bGoldBefore = str("SELECT gold FROM user_data WHERE user_id='$b'").toLong()
            bid(b, 1, 1, 100)
            time = start.plusSeconds(1801)
            runBlocking { deadlines.sweep() }

            val aGoldAfter = str("SELECT gold FROM user_data WHERE user_id='$a'").toLong()
            val bGoldAfter = str("SELECT gold FROM user_data WHERE user_id='$b'").toLong()
            assertEquals(100L, aGoldAfter - aGoldBefore, "Zero commission: seller receives exact winning bid 100")
            assertEquals(-100L, bGoldAfter - bGoldBefore, "Zero commission: buyer pays exact winning bid 100")
            verify("(SELECT count(*)=0 FROM ad WHERE id=1)")
            verify("(SELECT count(*)=1 FROM auction_sale WHERE price=100 AND player_card_id=5000000001)")
            verify("NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema='public' AND table_name='auction_sale' AND column_name IN ('ad_id','user_id','seller_id','buyer_id','user_card_id'))")

            // 2e) Physical deletion of the sold card preserves auction_sale indefinitely!
            sql("DELETE FROM technique_learnt WHERE user_card_id=10; DELETE FROM user_card WHERE id=10")
            verify("(SELECT count(*)=1 FROM auction_sale WHERE price=100 AND player_card_id=5000000001)")

            // 2f) Internal user_card_owner vs displayed history: publish card 21 (owned by B, previously owned by A) -> A sees ineligibleByHistory=true on list, canBid=false on detail, ZERO owner UUIDs leaked!
            sql("INSERT INTO user_card_owner(user_card_id, user_id, acquired_at) VALUES (21, '$a', '2026-12-01T00:00:00Z')")
            engine.publish(b, key(), Publication(listOf(21), 50, 100, 30, anonymous = true))
            val listText = reqGet("/api/inazuma/market/ads?tab=MARKET", tokenA).body()
            val listJson = Json.parseToJsonElement(listText).jsonObject
            val ad2Item = listJson["items"]!!.jsonArray.map { it.jsonObject }.single { it["id"]!!.jsonPrimitive.content == "2" }
            assertEquals(true, ad2Item["ineligibleByHistory"]?.jsonPrimitive?.boolean)
            val detailText = reqGet("/api/inazuma/market/auctions/2", tokenA).body()
            val detailJson = Json.parseToJsonElement(detailText).jsonObject
            assertEquals(false, detailJson["canBid"]?.jsonPrimitive?.boolean)
            assertFalse(b.toString() in listText || b.toString() in detailText, "No owner UUID leaked in list/detail JSON")
            assertFalse("owners" in listJson || "owners" in detailJson, "Internal user_card_owner history must not be exposed as a displayed history")
        } finally {
            srv.stop(0, 1500)
        }
    }
}
