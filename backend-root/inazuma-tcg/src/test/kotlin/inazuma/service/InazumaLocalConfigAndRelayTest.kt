package com.example.inazuma.service

import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import com.example.inazuma.controller.auctionRoutes
import com.example.inazuma.controller.marketQueryRoutes
import com.example.inazuma.controller.marketRealtimeRoutes
import com.example.inazuma.database.InazumaDatabaseConfig
import com.example.inazuma.database.InazumaDatabaseFactory
import com.example.inazuma.inazumaModule
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.*
import io.ktor.server.application.*
import io.ktor.server.auth.*
import io.ktor.server.auth.jwt.*
import io.ktor.server.config.HoconApplicationConfig
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.engine.*
import io.ktor.server.netty.*
import io.ktor.server.plugins.contentnegotiation.*
import io.ktor.server.routing.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.sql.Connection
import java.time.Instant
import java.util.Date
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.*

/**
 * Lot 11B · B1 & B2 :
 * - Validation stricte de InazumaDatabaseConfig (relayUrl dédiée obligatoire, refus pooler transactionnel :6543,
 *   même base TCG exigée, garde-fou localOnly, aucun secret dans les résumés/erreurs).
 * - Vérification effective sur PostgreSQL local jetable : connexions physiques distinctes identifiées par
 *   application_name (pool vs relais LISTEN), coupure ciblée du seul backend PostgreSQL du relais via
 *   pg_terminate_backend, retour CONNECTED avec nouveau PID, resync + récupération du changement manqué,
 *   puis arrivée d'un nouvel événement réel sans doublon.
 */
internal class InazumaLocalConfigAndRelayTest : MarketScenario() {

    private fun baseConfig(overrides: Map<String, String?> = emptyMap()): MapApplicationConfig {
        val defaults = linkedMapOf<String, String?>(
            "database.localOnly" to "true",
            "database.inazuma.url" to "jdbc:postgresql://127.0.0.1:55432/inazuma_local?ApplicationName=app-11b",
            "database.inazuma.user" to "postgres",
            "database.inazuma.password" to "synthetic-secret-value-never-log",
            "database.inazuma.relayUrl" to "jdbc:postgresql://127.0.0.1:55432/inazuma_local?ApplicationName=relay-11b"
        )
        defaults.putAll(overrides)
        val cfg = MapApplicationConfig()
        for ((k, v) in defaults) {
            if (v != null) cfg.put(k, v)
        }
        return cfg
    }

    @Test fun localRelayRejectsAnotherClusterWithSameDatabaseName() {
        val error = assertFailsWith<IllegalArgumentException> {
            InazumaDatabaseConfig.from(baseConfig(mapOf(
                "database.inazuma.relayUrl" to "jdbc:postgresql://127.0.0.1:55433/inazuma_local"
            )))
        }
        assertTrue(error.message.orEmpty().contains("endpoint"))
    }

    @Test fun b2ConfigRequiresExplicitRelayUrlWithoutSilentFallback() {
        val missingRelay = assertFailsWith<IllegalStateException> {
            InazumaDatabaseConfig.from(baseConfig(mapOf("database.inazuma.relayUrl" to null)))
        }
        assertTrue(missingRelay.message.orEmpty().contains("relayUrl"), missingRelay.message)
        assertFalse(missingRelay.message.orEmpty().contains("synthetic-secret-value-never-log"))

        val blankRelay = assertFailsWith<IllegalStateException> {
            InazumaDatabaseConfig.from(baseConfig(mapOf("database.inazuma.relayUrl" to "   ")))
        }
        assertTrue(blankRelay.message.orEmpty().contains("relayUrl"), blankRelay.message)
    }

    @Test fun b2ConfigRejectsTransactionPoolerAndMismatchedDatabaseAndRemoteInLocalOnly() {
        // 1. Supabase transaction pooler (:6543) rejected
        val poolerErr = assertFailsWith<IllegalArgumentException> {
            InazumaDatabaseConfig.from(baseConfig(mapOf(
                "database.localOnly" to "false",
                "database.inazuma.url" to "jdbc:postgresql://aws-1-eu-west-3.pooler.supabase.com:6543/postgres?prepareThreshold=0",
                "database.inazuma.relayUrl" to "jdbc:postgresql://aws-1-eu-west-3.pooler.supabase.com:6543/postgres?prepareThreshold=0"
            )))
        }
        assertTrue(poolerErr.message.orEmpty().contains("pooler transactionnel"), poolerErr.message)
        assertFalse(poolerErr.message.orEmpty().contains("aws-1-eu-west-3"), "Must never leak full URL/host")

        // 2. Local :6543 with prepareThreshold=0 rejected as transaction pooler signature
        assertFailsWith<IllegalArgumentException> {
            InazumaDatabaseConfig.from(baseConfig(mapOf(
                "database.inazuma.url" to "jdbc:postgresql://127.0.0.1:6543/inazuma_local?prepareThreshold=0",
                "database.inazuma.relayUrl" to "jdbc:postgresql://127.0.0.1:6543/inazuma_local?prepareThreshold=0"
            )))
        }

        // 3. Session pooler (:5432) allowed when localOnly=false and same DB
        val sessionOk = InazumaDatabaseConfig.from(baseConfig(mapOf(
            "database.localOnly" to "false",
            "database.inazuma.url" to "jdbc:postgresql://aws-1-eu-west-3.pooler.supabase.com:6543/postgres?prepareThreshold=0",
            "database.inazuma.relayUrl" to "jdbc:postgresql://aws-1-eu-west-3.pooler.supabase.com:5432/postgres"
        )))
        assertEquals("postgres", sessionOk.appEndpoint.database)
        assertEquals("postgres", sessionOk.relayEndpoint.database)
        assertEquals(6543, sessionOk.appEndpoint.port)
        assertEquals(5432, sessionOk.relayEndpoint.port)
        assertFalse(sessionOk.safeSummary().contains("synthetic-secret-value-never-log"))
        assertFalse(sessionOk.safeSummary().contains("aws-1-eu-west-3"))

        // 4. Different database names between app and relay rejected
        val diffDb = assertFailsWith<IllegalArgumentException> {
            InazumaDatabaseConfig.from(baseConfig(mapOf(
                "database.inazuma.url" to "jdbc:postgresql://127.0.0.1:55432/inazuma_db_a",
                "database.inazuma.relayUrl" to "jdbc:postgresql://127.0.0.1:55432/inazuma_db_b"
            )))
        }
        assertTrue(diffDb.message.orEmpty().contains("même base"), diffDb.message)

        // 5. localOnly=true rejects remote host on appUrl OR relayUrl
        assertFailsWith<IllegalArgumentException> {
            InazumaDatabaseConfig.from(baseConfig(mapOf(
                "database.localOnly" to "true",
                "database.inazuma.url" to "jdbc:postgresql://db.example.invalid:5432/postgres",
                "database.inazuma.relayUrl" to "jdbc:postgresql://127.0.0.1:55432/postgres"
            )))
        }
        assertFailsWith<IllegalArgumentException> {
            InazumaDatabaseConfig.from(baseConfig(mapOf(
                "database.localOnly" to "true",
                "database.inazuma.url" to "jdbc:postgresql://127.0.0.1:55432/postgres",
                "database.inazuma.relayUrl" to "jdbc:postgresql://db.example.invalid:5432/postgres"
            )))
        }

        // 6. Incomplete user ("postgres." when DB_INAZUMA_ID missing) rejected
        assertFailsWith<IllegalStateException> {
            InazumaDatabaseConfig.from(baseConfig(mapOf("database.inazuma.user" to "postgres.")))
        }
    }

    @Test fun b2DedicatedRelayApplicationNameTargetedBackendKillRecoveryAndNoDuplicate() = scenario {
        val dbBaseUrl = metaData.url
        val appNamePool = "inazuma-pool-11b"
        val appNameRelay = "inazuma-relay-11b"
        val appUrl = "$dbBaseUrl?options=-c%20role=service_role&ApplicationName=$appNamePool"
        val relayUrl = "$dbBaseUrl?ApplicationName=$appNameRelay"

        val cfg = MapApplicationConfig(
            "database.localOnly" to "true",
            "database.inazuma.url" to appUrl,
            "database.inazuma.user" to "postgres",
            "database.inazuma.password" to "",
            "database.inazuma.relayUrl" to relayUrl,
            "inazuma.lineup.zone-limit" to "6"
        )
        val settings = InazumaDatabaseConfig.from(cfg)
        assertEquals(appNamePool, settings.appApplicationName)
        assertEquals(appNameRelay, settings.relayApplicationName)
        assertTrue(settings.appEndpoint.isLoopback && settings.relayEndpoint.isLoopback)

        // Start a real Ktor server using inazumaModule() directly with the separated URLs!
        val alg = Algorithm.HMAC256("synthetic-b2-secret-" + UUID.randomUUID())
        val baseHocon = com.typesafe.config.ConfigFactory.parseString(
            """
            include required(classpath("technique-learning.conf"))
            include required(classpath("market.conf"))
            include required(classpath("profile.conf"))
            inazuma.lineup.zone-limit = 6
            database {
                localOnly = true
                inazuma {
                    url = "$appUrl"
                    user = "postgres"
                    password = ""
                    relayUrl = "$relayUrl"
                }
            }
            """.trimIndent()
        ).resolve()

        val env = applicationEngineEnvironment {
            config = HoconApplicationConfig(baseHocon)
            connector {
                host = "127.0.0.1"
                port = 0
            }
            module {
                install(ContentNegotiation) { json() }
                install(Authentication) {
                    jwt("auth-jwt") {
                        verifier(JWT.require(alg).withAudience("authenticated").acceptLeeway(3).build())
                        validate { cred ->
                            val s = cred.payload.subject ?: return@validate null
                            val u = runCatching { UUID.fromString(s) }.getOrNull() ?: return@validate null
                            if (cred.payload.expiresAt != null && u.toString().equals(s, ignoreCase = true)) {
                                JWTPrincipal(cred.payload)
                            } else null
                        }
                    }
                }
                inazumaModule(
                    usernames = { ids -> ids.associateWith { "Synth-${it.leastSignificantBits}" } },
                    isAdmin = { false }
                )
            }
        }

        val server = embeddedServer(Netty, env).start(wait = false)
        val client = HttpClient.newHttpClient()
        try {
            val port = runBlocking { server.resolvedConnectors().single().port }

            fun queryActivityPids(appName: String): List<Int> {
                val pids = mutableListOf<Int>()
                prepareStatement(
                    "SELECT pid FROM pg_stat_activity WHERE datname = current_database() AND application_name = ? ORDER BY pid"
                ).use { st ->
                    st.setString(1, appName)
                    st.executeQuery().use { rs -> while (rs.next()) pids += rs.getInt(1) }
                }
                return pids
            }

            // Wait for relay LISTEN connection to appear in pg_stat_activity under its dedicated application_name!
            val waitRelayUntil = System.currentTimeMillis() + 5000
            var relayPids = emptyList<Int>()
            while (System.currentTimeMillis() < waitRelayUntil) {
                relayPids = queryActivityPids(appNameRelay)
                if (relayPids.isNotEmpty()) break
                Thread.sleep(50)
            }
            assertEquals(1, relayPids.size, "Expected exactly 1 dedicated relay PG session ($appNameRelay)")
            val initialRelayPid = relayPids.single()

            val poolPids = queryActivityPids(appNamePool)
            assertTrue(poolPids.isNotEmpty(), "Expected Hikari pool sessions under $appNamePool")
            assertTrue(initialRelayPid !in poolPids, "Relay PID ($initialRelayPid) must be physically distinct from pool PIDs ($poolPids)")

            // Verify LISTEN channel is actually registered on the relay connection
            val channels = mutableListOf<String>()
            createStatement().use { st ->
                st.executeQuery("SELECT pg_listening_channels()").use { rs ->
                    while (rs.next()) channels += rs.getString(1)
                }
            }
            // Note: pg_listening_channels() is per-session; observe actual LISTEN/NOTIFY end-to-end via SSE!
            fun jwt(sub: UUID): String = JWT.create()
                .withAudience("authenticated")
                .withSubject(sub.toString())
                .withExpiresAt(Date.from(Instant.now().plusSeconds(3600)))
                .sign(alg)

            val tokB = jwt(b)
            val sseReceived = CopyOnWriteArrayList<Pair<String, JsonObject>>()
            val connectedLatch = CountDownLatch(1)
            val sseReq = HttpRequest.newBuilder(URI("http://127.0.0.1:$port/api/inazuma/market/events"))
                .header("Authorization", "Bearer $tokB")
                .header("Accept", "text/event-stream")
                .GET().build()
            val sseResp = client.send(sseReq, HttpResponse.BodyHandlers.ofInputStream())
            assertEquals(200, sseResp.statusCode())
            val sseStream = sseResp.body()
            val sseThread = Thread {
                try {
                    BufferedReader(InputStreamReader(sseStream, Charsets.UTF_8)).use { br ->
                        var evName = "message"
                        val data = StringBuilder()
                        while (true) {
                            val line = br.readLine() ?: break
                            if (line.isEmpty()) {
                                if (data.isNotEmpty()) {
                                    val obj = Json.parseToJsonElement(data.toString()).jsonObject
                                    sseReceived += evName to obj
                                    if (evName == "connected") connectedLatch.countDown()
                                    data.setLength(0)
                                }
                                evName = "message"
                            } else if (line.startsWith("event:")) {
                                evName = line.substringAfter("event:").trim()
                            } else if (line.startsWith("data:")) {
                                if (data.isNotEmpty()) data.append('\n')
                                data.append(line.substringAfter("data:").trimStart())
                            }
                        }
                    }
                } catch (_: Exception) {
                }
            }.apply { isDaemon = true; start() }

            fun awaitSse(fromIdx: Int = 0, timeoutMs: Long = 8000, pred: (JsonObject) -> Boolean): JsonObject {
                val deadline = System.currentTimeMillis() + timeoutMs
                while (System.currentTimeMillis() < deadline) {
                    val snap = sseReceived.toList()
                    for (i in fromIdx until snap.size) {
                        if (snap[i].first == "market" && pred(snap[i].second)) return snap[i].second
                    }
                    Thread.sleep(25)
                }
                fail("Timed out waiting for SSE event fromIdx=$fromIdx. Received=$sseReceived")
            }

            try {
                assertTrue(connectedLatch.await(5, TimeUnit.SECONDS), "SSE connected frame expected")

                // 1. Real PG NOTIFY sent from an external SQL connection (bypasses in-memory broker!)
                //    Proves PostgresMarketRelay's dedicated LISTEN connection actually receives real PG events!
                val externalBatch1 = UUID.randomUUID()
                val (_, payload1) = MarketRealtimeCodec.toWirePayloads(
                    origin = "external-pg-11b",
                    emittedAt = Instant.now(),
                    signals = listOf(
                        MarketRealtimeSignal(
                            kind = "ad.updated",
                            scope = "PUBLIC",
                            adId = 901L,
                            adType = "AUCTION",
                            version = 1L,
                            state = "ACTIVE"
                        )
                    ),
                    batchId = externalBatch1
                ).single()
                prepareStatement("SELECT pg_notify('inazuma_market_events', ?)").use { st ->
                    st.setString(1, payload1)
                    st.executeQuery().close()
                }
                val ev1 = awaitSse { it["adId"]?.jsonPrimitive?.content == "901" }
                assertEquals("$externalBatch1:1", ev1["id"]?.jsonPrimitive?.content)

                // 2. Kill ONLY the dedicated relay PG backend via pg_terminate_backend(initialRelayPid)!
                //    Pool PIDs remain untouched!
                val poolPidsBeforeKill = queryActivityPids(appNamePool)
                val idxBeforeKill = sseReceived.size
                prepareStatement("SELECT pg_terminate_backend(?)").use { st ->
                    st.setInt(1, initialRelayPid)
                    st.executeQuery().use { rs -> assertTrue(rs.next() && rs.getBoolean(1)) }
                }

                // Immediately insert a real ad change into SQL (missed while relay is disconnected/reconnecting)
                // We use a real HTTP publish from account A (which writes to DB & notifies) OR direct SQL + verify API read
                val tokA = jwt(a)
                val opResp = client.send(
                    HttpRequest.newBuilder(URI("http://127.0.0.1:$port/api/inazuma/market/operations"))
                        .header("Authorization", "Bearer $tokA")
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString("{}"))
                        .build(),
                    HttpResponse.BodyHandlers.ofString()
                )
                assertEquals(200, opResp.statusCode(), opResp.body())
                val opId = Json.parseToJsonElement(opResp.body()).jsonObject["operationId"]!!.jsonPrimitive.content
                val pubResp = client.send(
                    HttpRequest.newBuilder(URI("http://127.0.0.1:$port/api/inazuma/market/auctions"))
                        .header("Authorization", "Bearer $tokA")
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(
                            """{"operationId":"$opId","cards":["10"],"startingPrice":"10","reservePrice":"20","durationMinutes":30,"anonymous":false,"autoReject":true}"""
                        ))
                        .build(),
                    HttpResponse.BodyHandlers.ofString()
                )
                assertEquals(200, pubResp.statusCode(), pubResp.body())
                val publishedAdId = createStatement().use { st ->
                    st.executeQuery("SELECT id FROM ad ORDER BY id DESC LIMIT 1").use { rs ->
                        assertTrue(rs.next(), "Published auction row must exist in ad")
                        rs.getLong(1).toString()
                    }
                }

                // Wait for relay_reconnected resync frame on SSE!
                val resyncEv = awaitSse(fromIdx = idxBeforeKill, timeoutMs = 15_000) {
                    it["type"]?.jsonPrimitive?.content == "resync" &&
                        it["reason"]?.jsonPrimitive?.content == "relay_reconnected"
                }
                assertEquals("relay_reconnected", resyncEv["reason"]?.jsonPrimitive?.content)

                // Verify the relay reconnected on a BRAND NEW PostgreSQL backend PID while pool stayed alive!
                val newRelayPids = queryActivityPids(appNameRelay)
                assertEquals(1, newRelayPids.size, "Relay must hold 1 connected PG session after recovery")
                val recoveredRelayPid = newRelayPids.single()
                assertNotEquals(initialRelayPid, recoveredRelayPid, "Recovered relay must have a new PG backend PID")
                val poolPidsAfterKill = queryActivityPids(appNamePool)
                assertTrue(poolPidsAfterKill.any { it in poolPidsBeforeKill }, "Pool connections must remain alive when only relay is killed")

                // Client reconciles after resync by reading the published auction
                val readMissed = client.send(
                    HttpRequest.newBuilder(URI("http://127.0.0.1:$port/api/inazuma/market/auctions/$publishedAdId"))
                        .header("Authorization", "Bearer $tokB").GET().build(),
                    HttpResponse.BodyHandlers.ofString()
                )
                assertEquals(200, readMissed.statusCode(), readMissed.body())

                // 3. Emit a NEW real external PG NOTIFY after recovery -> arrives ONCE with zero visible duplicate!
                val idxBeforeAfter = sseReceived.size
                val externalBatch2 = UUID.randomUUID()
                val (_, payload2) = MarketRealtimeCodec.toWirePayloads(
                    origin = "external-pg-11b",
                    emittedAt = Instant.now(),
                    signals = listOf(
                        MarketRealtimeSignal(
                            kind = "ad.updated",
                            scope = "PUBLIC",
                            adId = 902L,
                            adType = "AUCTION",
                            version = 2L,
                            state = "ACTIVE"
                        )
                    ),
                    batchId = externalBatch2
                ).single()
                prepareStatement("SELECT pg_notify('inazuma_market_events', ?)").use { st ->
                    st.setString(1, payload2)
                    st.executeQuery().close()
                }
                val ev2 = awaitSse(fromIdx = idxBeforeAfter) { it["adId"]?.jsonPrimitive?.content == "902" }
                assertEquals("$externalBatch2:1", ev2["id"]?.jsonPrimitive?.content)
                Thread.sleep(300)
                val count902 = sseReceived.count { it.first == "market" && it.second["adId"]?.jsonPrimitive?.content == "902" }
                assertEquals(1, count902, "Event 902 must be delivered exactly once without duplicate")

                // Write structured proof if MARKET_11B_OUT_DIR is set
                System.getenv("MARKET_11B_OUT_DIR")?.takeIf { it.isNotBlank() }?.let { dir ->
                    val out = File(dir).apply { mkdirs() }
                    val proof = buildJsonObject {
                        put("test", "b2DedicatedRelayApplicationNameTargetedBackendKillRecoveryAndNoDuplicate")
                        put("appApplicationName", appNamePool)
                        put("relayApplicationName", appNameRelay)
                        put("initialRelayPid", initialRelayPid)
                        put("recoveredRelayPid", recoveredRelayPid)
                        putJsonArray("poolPidsBeforeKill") { poolPidsBeforeKill.forEach { add(it) } }
                        putJsonArray("poolPidsAfterKill") { poolPidsAfterKill.forEach { add(it) } }
                        put("externalNotifyBeforeKillReceived", ev1["id"]!!.jsonPrimitive.content)
                        put("missedAdIdRecoveredViaApi", publishedAdId)
                        put("resyncReason", resyncEv["reason"]!!.jsonPrimitive.content)
                        put("externalNotifyAfterRecoveryReceived", ev2["id"]!!.jsonPrimitive.content)
                        put("externalNotifyAfterRecoveryCount", count902)
                    }
                    File(out, "b2-relay-proof.json").writeText(Json { prettyPrint = true }.encodeToString(JsonObject.serializer(), proof))
                }
            } finally {
                runCatching { sseStream.close() }
                sseThread.interrupt()
                sseThread.join(2000)
            }
        } finally {
            server.stop(0, 2000)
        }
    }
}
