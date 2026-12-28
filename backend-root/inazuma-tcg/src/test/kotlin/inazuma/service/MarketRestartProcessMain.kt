package com.example.inazuma.service

import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import com.example.inazuma.controller.auctionRoutes
import com.example.inazuma.controller.marketQueryRoutes
import com.example.inazuma.controller.marketRealtimeRoutes
import com.example.inazuma.controller.tradeRoutes
import com.example.inazuma.database.InazumaDatabaseFactory
import com.example.inazuma.repository.UserRepository
import com.typesafe.config.ConfigFactory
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
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import java.time.Instant
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

/**
 * Lot 10B · B2 · Processus JVM Ktor/Netty autonome dédié à la preuve de redémarrage réel.
 *
 * Reproduit fidèlement le câblage de démarrage d'InazumaModule.kt (MarketRules depuis market.conf,
 * InazumaDatabaseFactory, MarketNotifications, MarketDeadlines, MarketCommands, AuctionService,
 * TradeService, MarketRealtimeBroker, PostgresMarketRelay.start(this), deadlines.start(this) et
 * hooks ApplicationStopping/ApplicationStopped) avec une horloge de test injectée et des profils
 * synthétiques locaux afin d'exercer le rattrapage autonome au démarrage dans un nouveau PID OS
 * sur la même base PostgreSQL jetable, sans aucune requête client.
 */
fun main() {
    val dbUrl = System.getenv("MARKET_RESTART_DB_URL") ?: error("MARKET_RESTART_DB_URL required")
    val dbUser = System.getenv("MARKET_RESTART_DB_USER") ?: "postgres"
    val dbPass = System.getenv("MARKET_RESTART_DB_PASS") ?: ""
    val initialClockIso = System.getenv("MARKET_RESTART_CLOCK_ISO") ?: error("MARKET_RESTART_CLOCK_ISO required")
    val jwtSecret = System.getenv("MARKET_RESTART_JWT_SECRET") ?: error("MARKET_RESTART_JWT_SECRET required")
    val allowClockStep = System.getenv("MARKET_RESTART_ALLOW_CLOCK_STEP") == "true"
    val roleLabel = System.getenv("MARKET_RESTART_ROLE") ?: "process"

    val currentClock = AtomicReference(Instant.parse(initialClockIso))
    val clock: () -> Instant = { currentClock.get() }
    val pid = ProcessHandle.current().pid()

    val rules = MarketRules(
        HoconApplicationConfig(
            ConfigFactory.parseResources("market.conf").getConfig("inazuma.market")
        )
    )
    val pool = InazumaDatabaseFactory.init(url = dbUrl, user = dbUser, pass = dbPass)

    val dbIdentity = pool.connection.use { conn ->
        conn.createStatement().use { st ->
            st.executeQuery(
                """SELECT current_database(), coalesce(inet_server_addr()::text, 'local'),
                   inet_server_port(), current_setting('cluster_name'), current_user, pg_postmaster_start_time()::text"""
            ).use { rs ->
                check(rs.next())
                "datname=${rs.getString(1)} addr=${rs.getString(2)} port=${rs.getInt(3)} cluster=${rs.getString(4)} user=${rs.getString(5)} postmaster=${rs.getString(6)}"
            }
        }
    }

    val names = mapOf(
        UUID(0, 1) to "Alpha",
        UUID(0, 2) to "Beta",
        UUID(0, 3) to "Gamma",
        UUID(0, 4) to "Delta",
        UUID(0, 5) to "Epsilon"
    )
    val userRepository = UserRepository()
    val notices = MarketNotifications(rules, clock)
    val deadlines = MarketDeadlines(rules, notices, clock)
    val commands = MarketCommands(rules, clock)
    val auctions = AuctionService(rules, userRepository, deadlines, notices, commands, clock)
    val trades = TradeService(rules, deadlines, notices, commands, clock)
    val auctionDetail = AuctionDetail(rules, deadlines, { ids -> names.filterKeys { it in ids } }, clock)
    val tradeDetail = TradeDetail(rules, deadlines, { ids -> names.filterKeys { it in ids } }, clock)
    val marketQuery = MarketQueryService(rules, deadlines, commands, clock = clock)
    val realtimeBroker = MarketRealtimeBroker(nodeId = "b2-$roleLabel-$pid", clock = clock)
    MarketRealtimeDispatch.defaultBroker = realtimeBroker
    val realtimeRelay = PostgresMarketRelay(dbUrl, dbUser, dbPass, realtimeBroker)
    val algorithm = Algorithm.HMAC256(jwtSecret)

    lateinit var engineRef: ApplicationEngine
    engineRef = embeddedServer(Netty, host = "127.0.0.1", port = 0) {
        install(ContentNegotiation) { json() }
        install(Authentication) {
            jwt("auth-jwt") {
                verifier(JWT.require(algorithm).acceptLeeway(0).build())
                validate { JWTPrincipal(it.payload) }
            }
        }
        realtimeRelay.start(this)
        // Exact same autonomous startup handler as InazumaModule.kt:128!
        val worker = deadlines.start(this)
        environment.monitor.subscribe(ApplicationStopping) {
            runBlocking {
                worker.cancelAndJoin()
                realtimeRelay.stop()
                realtimeBroker.closeAll()
                if (MarketRealtimeDispatch.defaultBroker === realtimeBroker) {
                    MarketRealtimeDispatch.defaultBroker = null
                }
            }
        }
        environment.monitor.subscribe(ApplicationStopped) {
            pool.close()
        }
        routing {
            authenticate("auth-jwt") {
                auctionRoutes(auctions, auctionDetail)
                tradeRoutes(trades, tradeDetail)
                marketQueryRoutes(marketQuery)
                marketRealtimeRoutes(realtimeBroker, notices, clock)
            }
            if (allowClockStep) {
                post("/internal/clock") {
                    val body = Json.parseToJsonElement(call.receiveText()).jsonObject
                    val next = Instant.parse(body["iso"]!!.jsonPrimitive.content)
                    currentClock.set(next)
                    call.respond(buildJsonObject { put("serverTime", currentClock.get().toString()) })
                }
            }
        }
    }

    Runtime.getRuntime().addShutdownHook(Thread {
        runCatching { engineRef.stop(200, 2000) }
    })

    engineRef.start(wait = false)
    val port = runBlocking { engineRef.resolvedConnectors().single().port }

    println("RESTART_PROC_ROLE=$roleLabel")
    println("RESTART_PROC_PID=$pid")
    println("RESTART_PROC_PORT=$port")
    println("RESTART_PROC_DB=$dbIdentity")
    println("RESTART_PROC_CLOCK=${clock()}")
    println("RESTART_PROC_POLL_MS=${rules.interval}")
    println("RESTART_PROC_STARTUP_HANDLER=MarketDeadlines.start(Application)->sweep()->wake(id) + PostgresMarketRelay.start(Application)")
    println("RESTART_PROC_READY=true")
    System.out.flush()

    // Keep process alive until terminated cleanly by coordinator
    while (true) {
        Thread.sleep(60_000L)
    }
}
