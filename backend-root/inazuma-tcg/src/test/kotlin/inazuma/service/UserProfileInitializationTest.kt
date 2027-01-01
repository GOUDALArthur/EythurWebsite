package com.example.inazuma.service

import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import com.example.inazuma.controller.*
import com.example.inazuma.database.InazumaDatabaseFactory
import com.example.inazuma.dto.UserProfileInitializationDTO
import com.example.inazuma.repository.*
import com.typesafe.config.ConfigFactory
import com.zaxxer.hikari.HikariDataSource
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.*
import io.ktor.server.application.*
import io.ktor.server.auth.*
import io.ktor.server.auth.jwt.*
import io.ktor.server.config.*
import io.ktor.server.engine.*
import io.ktor.server.netty.*
import io.ktor.server.plugins.contentnegotiation.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.sql.Connection
import java.time.Duration
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.jetbrains.exposed.sql.transactions.TransactionManager
import kotlin.test.*

/**
 * Complément local lot 11A · C02-02 :
 * Création idempotente de `public.user_data` et attribution unique du crédit initial configuré (2 000 golds).
 * Couvre les exigences §4.1 à §4.6 sur banc PostgreSQL 17 local jetable et Chrome réel.
 */
internal class UserProfileInitializationTest : MarketScenario() {
    private val snapshotStore = MarketSnapshotStore(
        ttl = Duration.ofMinutes(5),
        maxSnapshots = 16,
        maxIdsPerSnapshot = 5000
    )
    private val query = MarketQueryService(rules, deadlines, commands, snapshotStore, clock)
    private val trade = TradeService(rules, deadlines, notices, commands, clock)
    private val tradeDetail = TradeDetail(rules, deadlines, { ids -> ids.associateWith { "User-${it.leastSignificantBits}" } }, clock)
    private val auctionDetail = AuctionDetail(rules, deadlines, { ids -> ids.associateWith { "User-${it.leastSignificantBits}" } }, clock)

    private fun loadProductionProfileRules(): InazumaProfileRules = InazumaProfileRules(
        HoconApplicationConfig(ConfigFactory.parseResources("profile.conf").getConfig("inazuma.profile"))
    )

    private fun rulesWith(initialGoldRaw: String): InazumaProfileRules =
        InazumaProfileRules(MapApplicationConfig("initial-gold" to initialGoldRaw))

    private data class DbProfileRow(
        val userId: UUID,
        val gold: Long,
        val lockedGold: Long,
        val token: Long,
        val badge: Long,
        val createdAt: OffsetDateTime
    )

    private fun Connection.readProfileRow(uid: UUID): DbProfileRow? =
        prepareStatement("SELECT user_id, gold, locked_gold, token, badge, created_at FROM public.user_data WHERE user_id = ?").use { st ->
            st.setObject(1, uid)
            st.executeQuery().use { rs ->
                if (!rs.next()) null
                else DbProfileRow(
                    userId = rs.getObject(1, UUID::class.java),
                    gold = rs.getLong(2),
                    lockedGold = rs.getLong(3),
                    token = rs.getLong(4),
                    badge = rs.getLong(5),
                    createdAt = rs.getObject(6, OffsetDateTime::class.java)
                )
            }
        }

    private fun Connection.countProfileRows(uid: UUID): Long =
        prepareStatement("SELECT count(*) FROM public.user_data WHERE user_id = ?").use { st ->
            st.setObject(1, uid)
            st.executeQuery().use { rs -> rs.next(); rs.getLong(1) }
        }

    private fun Connection.assertNoMarketSideEffects(expectedActivity: Long) {
        assertEquals(expectedActivity, count("SELECT count(*) FROM public.market_activity"), "market_activity")
        assertEquals(0L, count("SELECT count(*) FROM public.ad"), "ad")
        assertEquals(0L, count("SELECT count(*) FROM public.auction_sale"), "auction_sale")
        assertEquals(0L, count("SELECT count(*) FROM public.market_notification"), "market_notification")
        assertEquals(0L, count("SELECT count(*) FROM public.market_command"), "market_command")
    }

    private fun writeProofJson(name: String, payload: JsonObject) {
        val dir = System.getenv("MARKET_PROFILE_OUT_DIR")?.takeIf { it.isNotBlank() } ?: return
        val out = File(dir).apply { mkdirs() }
        val pretty = Json { prettyPrint = true }
        File(out, "$name.json").writeText(pretty.encodeToString(JsonObject.serializer(), payload))
    }

    private fun Connection.count(sqlText: String): Long =
        createStatement().use { st -> st.executeQuery(sqlText).use { rs -> rs.next(); rs.getLong(1) } }

    private fun jwt(alg: Algorithm, sub: UUID): String =
        JWT.create()
            .withAudience("authenticated")
            .withSubject(sub.toString())
            .withExpiresAt(java.util.Date.from(java.time.Instant.now().plusSeconds(3600)))
            .sign(alg)

    private fun withProfileServer(
        profileRules: InazumaProfileRules = loadProductionProfileRules(),
        block: (Int, Algorithm, HttpClient, UserService) -> Unit
    ) {
        val alg = Algorithm.HMAC256(UUID.randomUUID().toString())
        val userService = UserService(UserRepository(), profileRules)
        val server = embeddedServer(Netty, host = "127.0.0.1", port = 0) {
            install(ContentNegotiation) { json() }
            install(Authentication) {
                jwt("auth-jwt") {
                    verifier(JWT.require(alg).withAudience("authenticated").acceptLeeway(3).build())
                    validate { cred ->
                        val s = cred.payload.subject ?: return@validate null
                        val u = runCatching { UUID.fromString(s) }.getOrNull() ?: return@validate null
                        if (cred.payload.expiresAt != null && u.toString().equals(s, ignoreCase = true)) JWTPrincipal(cred.payload) else null
                    }
                }
            }
            routing {
                authenticate("auth-jwt") {
                    inazumaUserRoutes(userService)
                    marketQueryRoutes(query)
                }
            }
        }.start(wait = false)
        try {
            val port = runBlocking { server.resolvedConnectors().single().port }
            block(port, alg, HttpClient.newHttpClient(), userService)
        } finally {
            server.stop(0, 2000)
        }
    }

    private fun sendHttp(
        client: HttpClient,
        port: Int,
        method: String,
        path: String,
        token: String? = null,
        body: String? = null
    ): HttpResponse<String> {
        val builder = HttpRequest.newBuilder(URI("http://127.0.0.1:$port$path"))
        token?.let { builder.header("Authorization", "Bearer $it") }
        when (method) {
            "GET" -> builder.GET()
            "POST" -> {
                builder.header("Content-Type", "application/json")
                builder.POST(HttpRequest.BodyPublishers.ofString(body ?: ""))
            }
            else -> error("Unsupported method $method")
        }
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString())
    }

    // §4.1 — Profil manquant, GET historiques préservés (404 / 409), 1re entrée authentifiée, POST 200, 1 ligne SQL, lectures cohérentes
    @Test fun p01MissingProfileLegacyGetsAndFirstInit() = MarketPostgresTest().database {
        InazumaDatabaseFactory.init(metaData.url + "?options=-c%20role=service_role", "postgres", "").use {
            pool = it
            val rulesLoaded = loadProductionProfileRules()
            assertEquals(2000L, rulesLoaded.initialGold, "profile.conf must configure initial-gold = 2000")

            // Verify site-backend/application.conf actually includes profile.conf
            val siteAppConf = File("../site-backend/src/main/resources/application.conf").takeIf { f -> f.isFile }
                ?: File("site-backend/src/main/resources/application.conf")
            assertTrue(siteAppConf.isFile, "site-backend application.conf must exist")
            val appConfText = siteAppConf.readText()
            assertTrue(
                appConfText.contains("include required(classpath(\"profile.conf\"))"),
                "site-backend/application.conf must load profile.conf via include required(classpath(...))"
            )

            val freshUser = UUID.fromString("11111111-1111-4111-8111-000000000001")
            assertEquals(0L, countProfileRows(freshUser))
            // Virgin database: market_activity MUST be 0 before AND after initialization!
            assertNoMarketSideEffects(0L)

            withProfileServer(rulesLoaded) { port, alg, client, _ ->
                val tok = jwt(alg, freshUser)

                // 1. Legacy GETs must NOT create any profile
                val getDataBefore = sendHttp(client, port, "GET", "/api/inazuma/users/$freshUser/data", tok)
                assertEquals(404, getDataBefore.statusCode(), getDataBefore.body())
                assertEquals(0L, countProfileRows(freshUser))

                val getBalBefore = sendHttp(client, port, "GET", "/api/inazuma/market/balance", tok)
                assertEquals(409, getBalBefore.statusCode(), getBalBefore.body())
                assertEquals("missing_profile", Json.parseToJsonElement(getBalBefore.body()).jsonObject["code"]?.jsonPrimitive?.content)
                assertEquals(0L, countProfileRows(freshUser))

                // 2. First authenticated POST /initialize
                val initRes = sendHttp(client, port, "POST", "/api/inazuma/users/me/initialize", tok, "{}")
                assertEquals(200, initRes.statusCode(), initRes.body())
                assertTrue(initRes.headers().firstValue("Cache-Control").orElse("").contains("no-store"))
                val initJson = Json.parseToJsonElement(initRes.body()).jsonObject
                assertEquals(freshUser.toString(), initJson["userId"]!!.jsonPrimitive.content)
                assertEquals(true, initJson["created"]!!.jsonPrimitive.boolean)
                assertEquals(2000L, initJson["gold"]!!.jsonPrimitive.long)
                assertEquals(0L, initJson["lockedGold"]!!.jsonPrimitive.long)
                assertEquals(2000L, initJson["availableGold"]!!.jsonPrimitive.long)
                assertEquals(0L, initJson["token"]!!.jsonPrimitive.long)
                assertEquals(0L, initJson["badge"]!!.jsonPrimitive.long)
                val createdAtStr = initJson["createdAt"]!!.jsonPrimitive.content
                assertTrue(createdAtStr.isNotBlank())

                // 3. Exact SQL row & zero market side effects (including market_activity == 0!)
                assertEquals(1L, countProfileRows(freshUser))
                val row = assertNotNull(readProfileRow(freshUser))
                assertEquals(2000L, row.gold)
                assertEquals(0L, row.lockedGold)
                assertEquals(0L, row.token)
                assertEquals(0L, row.badge)
                assertEquals(OffsetDateTime.parse(createdAtStr).toInstant(), row.createdAt.toInstant())
                assertNoMarketSideEffects(0L)

                // 4. Subsequent GETs are coherent
                val getDataAfter = sendHttp(client, port, "GET", "/api/inazuma/users/$freshUser/data", tok)
                assertEquals(200, getDataAfter.statusCode(), getDataAfter.body())
                val dataJson = Json.parseToJsonElement(getDataAfter.body()).jsonObject
                assertEquals(2000L, dataJson["gold"]!!.jsonPrimitive.long)
                assertEquals(0L, dataJson["lockedGold"]!!.jsonPrimitive.long)
                assertEquals(2000L, dataJson["availableGold"]!!.jsonPrimitive.long)
                assertEquals(0L, dataJson["token"]!!.jsonPrimitive.long)
                assertEquals(0L, dataJson["badge"]!!.jsonPrimitive.long)

                val getBalAfter = sendHttp(client, port, "GET", "/api/inazuma/market/balance", tok)
                assertEquals(200, getBalAfter.statusCode(), getBalAfter.body())
                val balJson = Json.parseToJsonElement(getBalAfter.body()).jsonObject
                assertEquals("2000", balJson["gold"]!!.jsonPrimitive.content)
                assertEquals("0", balJson["lockedGold"]!!.jsonPrimitive.content)
                assertEquals("2000", balJson["availableGold"]!!.jsonPrimitive.content)

                writeProofJson("p01", buildJsonObject {
                    put("test", "p01MissingProfileLegacyGetsAndFirstInit")
                    put("expectedInitialGold", 2000L)
                    put("measuredInitialGoldConfig", rulesLoaded.initialGold)
                    put("legacyGetUserDataStatus", getDataBefore.statusCode())
                    put("legacyGetMarketBalanceStatus", getBalBefore.statusCode())
                    put("legacyGetMarketBalanceCode", Json.parseToJsonElement(getBalBefore.body()).jsonObject["code"]!!.jsonPrimitive.content)
                    put("postInitStatus", initRes.statusCode())
                    put("postInitCacheControl", initRes.headers().firstValue("Cache-Control").orElse(""))
                    put("postInitCreated", initJson["created"]!!.jsonPrimitive.boolean)
                    put("sqlRowCount", countProfileRows(freshUser))
                    put("sqlRow", buildJsonObject {
                        put("gold", row.gold)
                        put("lockedGold", row.lockedGold)
                        put("availableGold", row.gold - row.lockedGold)
                        put("token", row.token)
                        put("badge", row.badge)
                        put("createdAt", row.createdAt.toInstant().toString())
                    })
                    put("postInitGetUserDataStatus", getDataAfter.statusCode())
                    put("postInitGetMarketBalanceStatus", getBalAfter.statusCode())
                    put("marketActivityAfter", count("SELECT count(*) FROM public.market_activity"))
                    put("limit", "Banc PostgreSQL 17.12 local jetable + JWT HS256 synthétique ; validation Supabase Auth réelle réservée au lot 11B.")
                })
            }
        }
    }

    // §4.2 — Deux ouvertures concurrentes sur connexions indépendantes (chevauchement observé via pg_blocking_pids / pg_stat_activity),
    // perte réseau réelle après validation serveur puis reprise, et rejeu après débit SQL synthétique
    @Test fun p02ConcurrentDoubleInitLostResponseAndPostSpendReplay() = scenario {
        val rulesLoaded = loadProductionProfileRules()
        val userService = UserService(UserRepository(), rulesLoaded)

        // Verify Hikari global isolation remains untouched (REPEATABLE_READ)
        assertEquals("TRANSACTION_REPEATABLE_READ", pool.transactionIsolation)

        // Part A: Synchronized deterministic overlap on two independent JDBC connections,
        // proven by bounded observation of tx2 waiting on tx1 in pg_stat_activity / pg_blocking_pids
        val raceUser = UUID.fromString("11111111-1111-4111-8111-000000000002")
        val insertedLatch = CountDownLatch(1)
        val allowCommitLatch = CountDownLatch(1)
        val tx1PidRef = AtomicInteger(-1)
        val poolExec = Executors.newFixedThreadPool(3)
        try {
            val f1 = poolExec.submit(Callable<UserProfileInitializationDTO> {
                userService.initializeProfileInternal(raceUser) { created ->
                    assertTrue(created, "First worker must win the insert")
                    val tx1Jdbc = TransactionManager.current().connection.connection as Connection
                    val pid = tx1Jdbc.createStatement().use { st ->
                        st.executeQuery("SELECT pg_backend_pid()").use { rs -> rs.next(); rs.getInt(1) }
                    }
                    tx1PidRef.set(pid)
                    insertedLatch.countDown()
                    assertTrue(allowCommitLatch.await(10, TimeUnit.SECONDS))
                }
            })
            assertTrue(insertedLatch.await(10, TimeUnit.SECONDS), "Worker 1 did not reach insert point")
            val tx1Pid = tx1PidRef.get()
            assertTrue(tx1Pid > 0, "Worker 1 backend PID must be positive")

            val f2 = poolExec.submit(Callable<UserProfileInitializationDTO> {
                // Worker 2 starts while Worker 1 holds the uncommitted unique key lock on user_data(user_id)
                userService.initializeProfile(raceUser)
            })

            // Bounded observation of Worker 2 genuinely waiting on Worker 1's transaction lock in PostgreSQL
            var observedTx2Pid = -1
            var observedWaitType: String? = null
            var observedWaitEvent: String? = null
            var observedState: String? = null
            var pollCount = 0
            val waitStartNs = System.nanoTime()
            val deadlineNs = waitStartNs + TimeUnit.SECONDS.toNanos(5)
            while (System.nanoTime() < deadlineNs) {
                pollCount++
                prepareStatement(
                    """SELECT pid, state, wait_event_type, wait_event
                       FROM pg_stat_activity
                       WHERE datname = current_database()
                         AND pid <> pg_backend_pid()
                         AND array_position(pg_blocking_pids(pid), ?) IS NOT NULL"""
                ).use { st ->
                    st.setInt(1, tx1Pid)
                    st.executeQuery().use { rs ->
                        if (rs.next()) {
                            observedTx2Pid = rs.getInt(1)
                            observedState = rs.getString(2)
                            observedWaitType = rs.getString(3)
                            observedWaitEvent = rs.getString(4)
                        }
                    }
                }
                if (observedTx2Pid > 0) break
                TimeUnit.MILLISECONDS.sleep(15)
            }
            val observedWaitMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - waitStartNs)
            try {
                assertTrue(
                    observedTx2Pid > 0 && observedTx2Pid != tx1Pid,
                    "Expected Worker 2 to be observed blocked by Worker 1 (tx1Pid=$tx1Pid) in pg_stat_activity within 5s (polls=$pollCount)"
                )
                assertEquals("Lock", observedWaitType, "Expected Lock wait_event_type for blocked Worker 2")
            } finally {
                allowCommitLatch.countDown()
            }

            val r1 = f1.get(15, TimeUnit.SECONDS)
            val r2 = f2.get(15, TimeUnit.SECONDS)

            assertTrue(r1.created)
            assertFalse(r2.created)
            assertEquals(2000L, r1.gold)
            assertEquals(2000L, r2.gold)
            assertEquals(2000L, r1.availableGold)
            assertEquals(2000L, r2.availableGold)
            assertEquals(0L, r1.lockedGold)
            assertEquals(0L, r2.lockedGold)
            assertEquals(r1.createdAt, r2.createdAt)
            assertEquals(1L, countProfileRows(raceUser))
            val dbRow = assertNotNull(readProfileRow(raceUser))
            assertEquals(2000L, dbRow.gold)

            // Part B: Concurrent HTTP double-open on a second absent UUID
            val httpRaceUser = UUID.fromString("11111111-1111-4111-8111-000000000003")
            val lostResponseUser = UUID.fromString("11111111-1111-4111-8111-000000000004")
            withProfileServer(rulesLoaded) { port, alg, client, _ ->
                val tok = jwt(alg, httpRaceUser)
                val barrier = CyclicBarrier(2)
                val hf1 = poolExec.submit(Callable<HttpResponse<String>> {
                    barrier.await(10, TimeUnit.SECONDS)
                    sendHttp(client, port, "POST", "/api/inazuma/users/me/initialize", tok, "{}")
                })
                val hf2 = poolExec.submit(Callable<HttpResponse<String>> {
                    barrier.await(10, TimeUnit.SECONDS)
                    sendHttp(client, port, "POST", "/api/inazuma/users/me/initialize", tok, "{}")
                })
                val hr1 = hf1.get(15, TimeUnit.SECONDS)
                val hr2 = hf2.get(15, TimeUnit.SECONDS)
                assertEquals(200, hr1.statusCode(), hr1.body())
                assertEquals(200, hr2.statusCode(), hr2.body())
                val j1 = Json.parseToJsonElement(hr1.body()).jsonObject
                val j2 = Json.parseToJsonElement(hr2.body()).jsonObject
                assertEquals(1, listOf(j1["created"]!!.jsonPrimitive.boolean, j2["created"]!!.jsonPrimitive.boolean).count { it })
                assertEquals(2000L, j1["gold"]!!.jsonPrimitive.long)
                assertEquals(2000L, j2["gold"]!!.jsonPrimitive.long)
                assertEquals(j1["createdAt"], j2["createdAt"])
                assertEquals(1L, countProfileRows(httpRaceUser))

                // Part C: True lost response AFTER confirmed server commit via interrupting TCP relay
                val tokLost = jwt(alg, lostResponseUser)
                val serverResponseRaw = AtomicReference<String>("")
                val bytesSentToClient = AtomicInteger(-1)
                val proxyDone = CountDownLatch(1)
                val proxyServer = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
                val proxyPort = proxyServer.localPort
                val proxyFuture = poolExec.submit {
                    try {
                        proxyServer.accept().use { clientSock ->
                            clientSock.soTimeout = 5000
                            Socket("127.0.0.1", port).use { upstream ->
                                upstream.soTimeout = 5000
                                // Read full HTTP request (headers + Content-Length body) from client
                                val reqBuf = ByteArrayOutputStream()
                                val cIn = clientSock.getInputStream()
                                var headerEnd = -1
                                val chunk = ByteArray(1024)
                                while (headerEnd < 0) {
                                    val n = cIn.read(chunk)
                                    if (n <= 0) break
                                    reqBuf.write(chunk, 0, n)
                                    val bytes = reqBuf.toByteArray()
                                    val text = String(bytes, Charsets.ISO_8859_1)
                                    val idx = text.indexOf("\r\n\r\n")
                                    if (idx >= 0) headerEnd = idx + 4
                                }
                                val headerStr = String(reqBuf.toByteArray(), 0, headerEnd, Charsets.ISO_8859_1)
                                val clMatch = Regex("(?i)Content-Length:\\s*(\\d+)").find(headerStr)
                                val contentLength = clMatch?.groupValues?.get(1)?.toInt() ?: 0
                                while (reqBuf.size() < headerEnd + contentLength) {
                                    val n = cIn.read(chunk)
                                    if (n <= 0) break
                                    reqBuf.write(chunk, 0, n)
                                }
                                // Forward request with Connection: close so Ktor closes cleanly after full response
                                val modifiedReq = String(reqBuf.toByteArray(), Charsets.ISO_8859_1)
                                    .replace(Regex("(?i)Connection:[^\r\n]*\r\n"), "")
                                    .replaceFirst("\r\n\r\n", "\r\nConnection: close\r\n\r\n")
                                upstream.getOutputStream().write(modifiedReq.toByteArray(Charsets.ISO_8859_1))
                                upstream.getOutputStream().flush()

                                // Read complete HTTP response from Ktor (confirming server 200 OK & DB commit)
                                val respBuf = ByteArrayOutputStream()
                                val uIn = upstream.getInputStream()
                                while (true) {
                                    val n = uIn.read(chunk)
                                    if (n <= 0) break
                                    respBuf.write(chunk, 0, n)
                                }
                                serverResponseRaw.set(respBuf.toString(Charsets.UTF_8))

                                // Interrupt delivery to client BEFORE sending a single response byte
                                bytesSentToClient.set(0)
                                runCatching { clientSock.setSoLinger(true, 0) }
                                clientSock.close()
                            }
                        }
                    } finally {
                        proxyDone.countDown()
                    }
                }

                // Client sends POST through drop-proxy -> must fail with IOException (response never delivered)
                val singleUseClient = HttpClient.newBuilder()
                    .version(HttpClient.Version.HTTP_1_1)
                    .connectTimeout(Duration.ofSeconds(5))
                    .build()
                val droppedReq = HttpRequest.newBuilder(URI("http://127.0.0.1:$proxyPort/api/inazuma/users/me/initialize"))
                    .header("Authorization", "Bearer $tokLost")
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString("{}"))
                    .build()
                val clientEx = assertFailsWith<IOException>("Client must fail when server response is lost in transit") {
                    singleUseClient.send(droppedReq, HttpResponse.BodyHandlers.ofString())
                }
                assertTrue(proxyDone.await(10, TimeUnit.SECONDS), "Drop proxy did not finish")
                proxyFuture.get(5, TimeUnit.SECONDS)
                proxyServer.close()

                // Verify server genuinely returned 200 OK with created=true and committed to PostgreSQL
                val rawResp = serverResponseRaw.get()
                assertTrue(rawResp.startsWith("HTTP/1.1 200"), "Server must have succeeded before drop, got: $rawResp")
                val serverBodyStr = rawResp.substringAfter("\r\n\r\n")
                val serverBodyJson = Json.parseToJsonElement(serverBodyStr).jsonObject
                assertTrue(serverBodyJson["created"]!!.jsonPrimitive.boolean)
                assertEquals(2000L, serverBodyJson["gold"]!!.jsonPrimitive.long)
                assertEquals(0, bytesSentToClient.get(), "Zero response bytes may reach client on simulated drop")

                val rowAfterDroppedResponse = assertNotNull(readProfileRow(lostResponseUser))
                assertEquals(1L, countProfileRows(lostResponseUser))
                assertEquals(2000L, rowAfterDroppedResponse.gold)

                // Client retries POST /initialize -> succeeds with created=false, no double credit, same createdAt
                val lostReplay = sendHttp(client, port, "POST", "/api/inazuma/users/me/initialize", tokLost, "")
                assertEquals(200, lostReplay.statusCode(), lostReplay.body())
                val lostJson = Json.parseToJsonElement(lostReplay.body()).jsonObject
                assertFalse(lostJson["created"]!!.jsonPrimitive.boolean)
                assertEquals(2000L, lostJson["gold"]!!.jsonPrimitive.long)
                assertEquals(2000L, lostJson["availableGold"]!!.jsonPrimitive.long)
                assertEquals(
                    rowAfterDroppedResponse.createdAt.toInstant(),
                    OffsetDateTime.parse(lostJson["createdAt"]!!.jsonPrimitive.content).toInstant()
                )
                assertEquals(1L, countProfileRows(lostResponseUser))
                assertEquals(rowAfterDroppedResponse, readProfileRow(lostResponseUser))

                // Part D: Synthetic SQL debit (-600 golds -> 1400 remaining) then replay POST
                sql("UPDATE public.user_data SET gold = gold - 600 WHERE user_id = '$httpRaceUser'")
                val rowBeforeReplay = assertNotNull(readProfileRow(httpRaceUser))
                assertEquals(1400L, rowBeforeReplay.gold)

                val postSpendReplay = sendHttp(client, port, "POST", "/api/inazuma/users/me/initialize", tok, "{}")
                assertEquals(200, postSpendReplay.statusCode(), postSpendReplay.body())
                val psJson = Json.parseToJsonElement(postSpendReplay.body()).jsonObject
                assertFalse(psJson["created"]!!.jsonPrimitive.boolean)
                assertEquals(1400L, psJson["gold"]!!.jsonPrimitive.long)
                assertEquals(1400L, psJson["availableGold"]!!.jsonPrimitive.long)
                assertEquals(0L, psJson["lockedGold"]!!.jsonPrimitive.long)
                assertEquals(rowBeforeReplay.createdAt.toInstant(), OffsetDateTime.parse(psJson["createdAt"]!!.jsonPrimitive.content).toInstant())
                assertEquals(rowBeforeReplay, readProfileRow(httpRaceUser))

                writeProofJson("p02", buildJsonObject {
                    put("test", "p02ConcurrentDoubleInitLostResponseAndPostSpendReplay")
                    put("hikariGlobalIsolation", pool.transactionIsolation)
                    put("initLocalIsolation", "TRANSACTION_READ_COMMITTED")
                    put("partA_observedLockOverlap", buildJsonObject {
                        put("tx1Pid", tx1Pid)
                        put("tx2Pid", observedTx2Pid)
                        put("observedState", observedState ?: "")
                        put("observedWaitEventType", observedWaitType ?: "")
                        put("observedWaitEvent", observedWaitEvent ?: "")
                        put("pollCount", pollCount)
                        put("observedWaitMs", observedWaitMs)
                        put("worker1Created", r1.created)
                        put("worker2Created", r2.created)
                        put("worker1Gold", r1.gold)
                        put("worker2Gold", r2.gold)
                        put("sqlRowCount", countProfileRows(raceUser))
                        put("sameCreatedAt", r1.createdAt == r2.createdAt)
                    })
                    put("partB_httpConcurrentDoubleOpen", buildJsonObject {
                        put("status1", hr1.statusCode())
                        put("status2", hr2.statusCode())
                        put("createdTrueCount", listOf(j1["created"]!!.jsonPrimitive.boolean, j2["created"]!!.jsonPrimitive.boolean).count { it })
                        put("gold1", j1["gold"]!!.jsonPrimitive.long)
                        put("gold2", j2["gold"]!!.jsonPrimitive.long)
                        put("sqlRowCount", countProfileRows(httpRaceUser))
                    })
                    put("partC_lostResponseAfterServerCommit", buildJsonObject {
                        put("serverStatusBeforeDrop", 200)
                        put("serverCreatedBeforeDrop", serverBodyJson["created"]!!.jsonPrimitive.boolean)
                        put("serverGoldBeforeDrop", serverBodyJson["gold"]!!.jsonPrimitive.long)
                        put("bytesDeliveredToClientOnFirstAttempt", bytesSentToClient.get())
                        put("clientExceptionType", clientEx::class.simpleName ?: "IOException")
                        put("sqlRowCountAfterDrop", 1L)
                        put("replayHttpStatus", lostReplay.statusCode())
                        put("replayCreated", lostJson["created"]!!.jsonPrimitive.boolean)
                        put("replayGold", lostJson["gold"]!!.jsonPrimitive.long)
                        put("createdAtUnchanged", rowAfterDroppedResponse == readProfileRow(lostResponseUser))
                    })
                    put("partD_postSyntheticSqlDebitReplay", buildJsonObject {
                        put("debitKind", "UPDATE SQL synthétique direct sur public.user_data (gold = gold - 600)")
                        put("goldBeforeDebit", 2000L)
                        put("debitDelta", -600L)
                        put("expectedGoldAfterDebit", 1400L)
                        put("measuredGoldBeforeReplay", rowBeforeReplay.gold)
                        put("replayHttpStatus", postSpendReplay.statusCode())
                        put("replayCreated", psJson["created"]!!.jsonPrimitive.boolean)
                        put("measuredGoldAfterReplay", psJson["gold"]!!.jsonPrimitive.long)
                        put("measuredAvailableGoldAfterReplay", psJson["availableGold"]!!.jsonPrimitive.long)
                        put("rowUnchangedAfterReplay", rowBeforeReplay == readProfileRow(httpRaceUser))
                    })
                    put("limit", "Débit Part D simulé par UPDATE SQL direct (-600) ; coupure réseau Part C reproduite sur relais TCP local 127.0.0.1.")
                })
            }
        } finally {
            poolExec.shutdownNow()
        }
        assertNoMarketSideEffects(count("SELECT count(*) FROM public.market_activity"))
    }

    // §4.3 — Profils préexistants (0, positif < 2000, positif avec golds immobilisés) et compte tiers strictement inchangés
    @Test fun p03ExistingProfilesPreservedAndThirdPartyUntouched() = scenario {
        val zeroUser = UUID.fromString("11111111-1111-4111-8111-000000000010")
        val lowUser = UUID.fromString("11111111-1111-4111-8111-000000000011")
        val lockedUser = UUID.fromString("11111111-1111-4111-8111-000000000012")
        val thirdParty = UUID.fromString("11111111-1111-4111-8111-000000000013")

        sql("""
            INSERT INTO public.user_data(user_id, gold, locked_gold, token, badge, created_at) VALUES
                ('$zeroUser', 0, 0, 7, 2, '2026-01-10T10:00:00Z'),
                ('$lowUser', 500, 0, 3, 1, '2026-02-15T12:30:00Z'),
                ('$lockedUser', 3500, 1200, 10, 4, '2026-03-20T15:45:00Z'),
                ('$thirdParty', 9999, 400, 5, 9, '2026-04-01T08:15:00Z');
        """)

        val before = mapOf(
            zeroUser to assertNotNull(readProfileRow(zeroUser)),
            lowUser to assertNotNull(readProfileRow(lowUser)),
            lockedUser to assertNotNull(readProfileRow(lockedUser)),
            thirdParty to assertNotNull(readProfileRow(thirdParty))
        )

        withProfileServer { port, alg, client, _ ->
            for (u in listOf(zeroUser, lowUser, lockedUser)) {
                val res = sendHttp(client, port, "POST", "/api/inazuma/users/me/initialize", jwt(alg, u), "{}")
                assertEquals(200, res.statusCode(), res.body())
                val j = Json.parseToJsonElement(res.body()).jsonObject
                val exp = before.getValue(u)
                assertFalse(j["created"]!!.jsonPrimitive.boolean)
                assertEquals(exp.gold, j["gold"]!!.jsonPrimitive.long)
                assertEquals(exp.lockedGold, j["lockedGold"]!!.jsonPrimitive.long)
                assertEquals(exp.gold - exp.lockedGold, j["availableGold"]!!.jsonPrimitive.long)
                assertEquals(exp.token, j["token"]!!.jsonPrimitive.long)
                assertEquals(exp.badge, j["badge"]!!.jsonPrimitive.long)
                assertEquals(exp.createdAt.toInstant(), OffsetDateTime.parse(j["createdAt"]!!.jsonPrimitive.content).toInstant())
            }
        }

        // Compare ALL fields before/after including untouched third party
        val after = before.keys.associateWith { assertNotNull(readProfileRow(it)) }
        for ((u, exp) in before) {
            assertEquals(exp, after.getValue(u), "Profile $u must remain strictly unchanged")
        }
        fun rowJson(r: DbProfileRow) = buildJsonObject {
            put("gold", r.gold)
            put("lockedGold", r.lockedGold)
            put("availableGold", r.gold - r.lockedGold)
            put("token", r.token)
            put("badge", r.badge)
            put("createdAt", r.createdAt.toInstant().toString())
        }
        writeProofJson("p03", buildJsonObject {
            put("test", "p03ExistingProfilesPreservedAndThirdPartyUntouched")
            put("profiles", buildJsonObject {
                put("zeroUser", buildJsonObject {
                    put("expected", rowJson(before.getValue(zeroUser)))
                    put("measuredAfter", rowJson(after.getValue(zeroUser)))
                    put("unchanged", before.getValue(zeroUser) == after.getValue(zeroUser))
                })
                put("lowUser", buildJsonObject {
                    put("expected", rowJson(before.getValue(lowUser)))
                    put("measuredAfter", rowJson(after.getValue(lowUser)))
                    put("unchanged", before.getValue(lowUser) == after.getValue(lowUser))
                })
                put("lockedUser", buildJsonObject {
                    put("expected", rowJson(before.getValue(lockedUser)))
                    put("measuredAfter", rowJson(after.getValue(lockedUser)))
                    put("unchanged", before.getValue(lockedUser) == after.getValue(lockedUser))
                })
                put("thirdPartyUntouched", buildJsonObject {
                    put("expected", rowJson(before.getValue(thirdParty)))
                    put("measuredAfter", rowJson(after.getValue(thirdParty)))
                    put("unchanged", before.getValue(thirdParty) == after.getValue(thirdParty))
                })
            })
            put("limit", "Soldes synthétiques (0 ; 500 ; 3 500 dont 1 200 immobilisés ; tiers 9 999 dont 400 immobilisés) ; verrou synthétique remis à 0 après assertions pour le teardown balances() du harnais.")
        })
        // Reset synthetic locked_gold before MarketScenario teardown balances() check
        sql("UPDATE public.user_data SET locked_gold = 0 WHERE user_id IN ('$lockedUser', '$thirdParty')")
    }

    // §4.4 — Redémarrage isolé avec une autre valeur de configuration + rejet clair des configurations invalides
    @Test fun p04IsolatedRestartWithDifferentConfigAndInvalidConfigs() = scenario {
        // Invalid configurations must be rejected clearly at startup
        assertFailsWith<IllegalArgumentException> { InazumaProfileRules(MapApplicationConfig()) }
        assertFailsWith<IllegalArgumentException> { rulesWith("") }
        assertFailsWith<IllegalArgumentException> { rulesWith("   ") }
        assertFailsWith<IllegalArgumentException> { rulesWith("-1") }
        assertFailsWith<IllegalArgumentException> { rulesWith("-2000") }
        assertFailsWith<IllegalArgumentException> { rulesWith("2000.5") }
        assertFailsWith<IllegalArgumentException> { rulesWith("abc") }
        assertFailsWith<IllegalArgumentException> { rulesWith("9223372036854775808") } // Long.MAX_VALUE + 1
        assertFailsWith<IllegalArgumentException> { InazumaProfileRules(MapApplicationConfig().config("inazuma.profile")) }

        // Edge valid value: 0 is non-negative and allowed
        assertEquals(0L, rulesWith("0").initialGold)
        assertEquals(Long.MAX_VALUE, rulesWith(Long.MAX_VALUE.toString()).initialGold)

        val userOld = UUID.fromString("11111111-1111-4111-8111-000000000020")
        val userNew = UUID.fromString("11111111-1111-4111-8111-000000000021")

        // Server 1 with initial-gold = 2000
        withProfileServer(rulesWith("2000")) { port, alg, client, _ ->
            val res = sendHttp(client, port, "POST", "/api/inazuma/users/me/initialize", jwt(alg, userOld), "{}")
            assertEquals(200, res.statusCode())
            val j = Json.parseToJsonElement(res.body()).jsonObject
            assertTrue(j["created"]!!.jsonPrimitive.boolean)
            assertEquals(2000L, j["gold"]!!.jsonPrimitive.long)
        }
        val oldSnapshot = assertNotNull(readProfileRow(userOld))

        // Isolated Server 2 restarted against same DB with initial-gold = 3500
        withProfileServer(rulesWith("3500")) { port, alg, client, _ ->
            val resNew = sendHttp(client, port, "POST", "/api/inazuma/users/me/initialize", jwt(alg, userNew), "{}")
            assertEquals(200, resNew.statusCode())
            val jNew = Json.parseToJsonElement(resNew.body()).jsonObject
            assertTrue(jNew["created"]!!.jsonPrimitive.boolean)
            assertEquals(3500L, jNew["gold"]!!.jsonPrimitive.long)
            assertEquals(3500L, jNew["availableGold"]!!.jsonPrimitive.long)

            // Existing userOld keeps 2000 and original createdAt
            val resOld = sendHttp(client, port, "POST", "/api/inazuma/users/me/initialize", jwt(alg, userOld), "{}")
            assertEquals(200, resOld.statusCode())
            val jOld = Json.parseToJsonElement(resOld.body()).jsonObject
            assertFalse(jOld["created"]!!.jsonPrimitive.boolean)
            assertEquals(2000L, jOld["gold"]!!.jsonPrimitive.long)
            val oldAfter = assertNotNull(readProfileRow(userOld))
            assertEquals(oldSnapshot, oldAfter)

            writeProofJson("p04", buildJsonObject {
                put("test", "p04IsolatedRestartWithDifferentConfigAndInvalidConfigs")
                put("rejectedInvalidConfigCount", 9)
                put("validBoundaryZeroAccepted", 0L)
                put("validBoundaryMaxLongAccepted", Long.MAX_VALUE)
                put("server1InitialGold", 2000L)
                put("server2RestartInitialGold", 3500L)
                put("measuredNewUserGold", jNew["gold"]!!.jsonPrimitive.long)
                put("measuredExistingUserGoldAfterRestart", jOld["gold"]!!.jsonPrimitive.long)
                put("existingUserUnchanged", oldSnapshot == oldAfter)
                put("limit", "Redémarrage isolé simulé par second serveur Ktor embarqué sur la même base PostgreSQL jetable.")
            })
        }
    }

    // §4.5 — Sécurité (session absente/invalide, tentative de cibler un autre UUID ou fournir un montant) + échec transactionnel & reprise
    @Test fun p05SecurityValidationAndTransactionalFailureRecovery() = scenario {
        val actor = UUID.fromString("11111111-1111-4111-8111-000000000030")
        val victim = UUID.fromString("11111111-1111-4111-8111-000000000031")
        val wrongAlg = Algorithm.HMAC256("wrong-secret-key")

        withProfileServer { port, alg, client, userService ->
            // 1. Missing token -> 401
            assertEquals(401, sendHttp(client, port, "POST", "/api/inazuma/users/me/initialize", null, "{}").statusCode())

            // 2. Invalid signature token -> 401
            assertEquals(401, sendHttp(client, port, "POST", "/api/inazuma/users/me/initialize", jwt(wrongAlg, actor), "{}").statusCode())

            val validTok = jwt(alg, actor)

            // 3. Body trying to specify target userId and/or amount -> 400, zero writes
            val rTarget = sendHttp(client, port, "POST", "/api/inazuma/users/me/initialize", validTok, """{"userId":"$victim","gold":999999}""")
            assertEquals(400, rTarget.statusCode(), rTarget.body())
            assertEquals("invalid_request", Json.parseToJsonElement(rTarget.body()).jsonObject["code"]?.jsonPrimitive?.content)

            val rAmount = sendHttp(client, port, "POST", "/api/inazuma/users/me/initialize", validTok, """{"gold":50000}""")
            assertEquals(400, rAmount.statusCode(), rAmount.body())

            val rQuery = sendHttp(client, port, "POST", "/api/inazuma/users/me/initialize?userId=$victim&gold=50000", validTok, "{}")
            assertEquals(400, rQuery.statusCode(), rQuery.body())

            val rInvalidJson = sendHttp(client, port, "POST", "/api/inazuma/users/me/initialize", validTok, "not-json")
            assertEquals(400, rInvalidJson.statusCode(), rInvalidJson.body())

            assertEquals(0L, countProfileRows(actor))
            assertEquals(0L, countProfileRows(victim))

            // 4. Transactional failure injected after INSERT before COMMIT -> full rollback, then clean recovery
            assertFailsWith<RuntimeException> {
                userService.initializeProfileInternal(actor) { created ->
                    assertTrue(created)
                    throw RuntimeException("Simulated mid-transaction failure before commit")
                }
            }
            assertEquals(0L, countProfileRows(actor), "Failed transaction must roll back cleanly")

            // Recovery after failure succeeds once with exact initial credit
            val recovered = sendHttp(client, port, "POST", "/api/inazuma/users/me/initialize", validTok, "{}")
            assertEquals(200, recovered.statusCode(), recovered.body())
            val recJson = Json.parseToJsonElement(recovered.body()).jsonObject
            assertTrue(recJson["created"]!!.jsonPrimitive.boolean)
            assertEquals(2000L, recJson["gold"]!!.jsonPrimitive.long)
            assertEquals(1L, countProfileRows(actor))
            assertEquals(0L, countProfileRows(victim))

            writeProofJson("p05", buildJsonObject {
                put("test", "p05SecurityValidationAndTransactionalFailureRecovery")
                put("missingAuthStatus", 401)
                put("invalidJwtStatus", 401)
                put("rejectedBodyTargetAndAmountStatus", rTarget.statusCode())
                put("rejectedBodyAmountOnlyStatus", rAmount.statusCode())
                put("rejectedQueryParamsStatus", rQuery.statusCode())
                put("rejectedMalformedJsonStatus", rInvalidJson.statusCode())
                put("rowsAfterInjectedTxFailure", 0L)
                put("recoveryHttpStatus", recovered.statusCode())
                put("recoveryCreated", recJson["created"]!!.jsonPrimitive.boolean)
                put("recoveryGold", recJson["gold"]!!.jsonPrimitive.long)
                put("actorRowsAfterRecovery", countProfileRows(actor))
                put("victimRowsAfterRecovery", countProfileRows(victim))
                put("limit", "Échec transactionnel injecté après INSERT avant COMMIT via hook interne initializeProfileInternal.")
            })
        }
        assertNoMarketSideEffects(count("SELECT count(*) FROM public.market_activity"))
    }

    // §4.6 — Navigateur Chrome réel -> Ktor réel -> PostgreSQL jetable
    @Test fun p06BrowserDirectRoutesLateAuthReloadReconnectErrorAndSwitch() = scenario {
        val frontend = System.getenv("MARKET_BROWSER_FRONTEND")
        org.junit.Assume.assumeTrue("Local Chrome 11A profile init proof", frontend != null)

        val userMarket = UUID.fromString("22222222-2222-4222-8222-000000000001")
        val userBoosters = UUID.fromString("22222222-2222-4222-8222-000000000002")
        val userCollection = UUID.fromString("22222222-2222-4222-8222-000000000003")
        val userLate = UUID.fromString("22222222-2222-4222-8222-000000000004")
        val userRetry = UUID.fromString("22222222-2222-4222-8222-000000000005")
        val userSwitchA = UUID.fromString("22222222-2222-4222-8222-000000000006")
        val userSwitchB = UUID.fromString("22222222-2222-4222-8222-000000000007")
        val userFailRead = UUID.fromString("22222222-2222-4222-8222-000000000008")

        // Pre-seed ONLY userSwitchB with custom existing balance (777) + minimal catalog tables for Boosters/Collection/Market
        sql("""
            CREATE TABLE IF NOT EXISTS element(id bigint PRIMARY KEY, label text NOT NULL, image_url text NOT NULL);
            CREATE TABLE IF NOT EXISTS technique_type(id bigint PRIMARY KEY, label text NOT NULL, image_url text NOT NULL);
            CREATE TABLE IF NOT EXISTS booster_cooldown(id int PRIMARY KEY, cooldown int NOT NULL);
            CREATE TABLE IF NOT EXISTS booster_group(
                id int PRIMARY KEY, label text NOT NULL,
                is_displayed boolean NOT NULL, is_on_the_bill boolean NOT NULL, is_on_home boolean NOT NULL
            );
            INSERT INTO element(id, label, image_url) VALUES (1, 'Feu', '/images/inz-tcg/tokens/training-token.png') ON CONFLICT (id) DO NOTHING;
            INSERT INTO technique_type(id, label, image_url) VALUES (1, 'Tir', '/images/inz-tcg/tokens/training-token.png') ON CONFLICT (id) DO NOTHING;
            INSERT INTO booster_cooldown(id, cooldown) VALUES (1, 0) ON CONFLICT (id) DO NOTHING;
            INSERT INTO booster_group(id, label, is_displayed, is_on_the_bill, is_on_home)
                VALUES (1, 'Raimon', true, true, true) ON CONFLICT (id) DO NOTHING;
            UPDATE booster_family SET image_url='/images/inz-tcg/boosters/booster_raimon.png' WHERE id=1;
            INSERT INTO public.user_data(user_id, gold, locked_gold, token, badge, created_at)
            VALUES ('$userSwitchB', 777, 0, 2, 1, '2026-05-01T09:00:00Z');
            INSERT INTO public.expansion(id, name) VALUES (2, 'Chrono') ON CONFLICT DO NOTHING;
        """)

        val alg = Algorithm.HMAC256(UUID.randomUUID().toString())
        val profileRules = loadProductionProfileRules()
        val userRepository = UserRepository()
        val userService = UserService(userRepository, profileRules)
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
        val userCardRepository = UserCardRepository()
        val inventoryTechniqueService = InventoryTechniqueService(inventoryTechniqueRepository)
        val boosterService = BoosterService(
            boosterRepository, playerCardRepository, techniqueCardRepository, userCardRepository,
            inventoryTechniqueService, userRepository
        )
        val pricing = TechniqueLearningPricing(
            HoconApplicationConfig(ConfigFactory.parseResources("technique-learning.conf").getConfig("inazuma.technique-learning"))
        )
        val userCardService = UserCardService(
            userCardRepository, inventoryTechniqueService, techniqueCardRepository,
            techniqueLearningRepository, userRepository, pricing
        )
        val lineups = LineupService(6)
        val broker = MarketRealtimeBroker(nodeId = "profile11a-${UUID.randomUUID()}", clock = clock)
        val relay = PostgresMarketRelay(metaData.url, "postgres", "", broker)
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
                    verifier(JWT.require(alg).withAudience("authenticated").acceptLeeway(3).build())
                    validate { cred ->
                        val s = cred.payload.subject ?: return@validate null
                        val u = runCatching { UUID.fromString(s) }.getOrNull() ?: return@validate null
                        if (cred.payload.expiresAt != null && u.toString().equals(s, ignoreCase = true)) JWTPrincipal(cred.payload) else null
                    }
                }
            }
            relay.start(this)
            routing {
                authenticate("auth-jwt") {
                    inazumaUserRoutes(userService)
                    marketQueryRoutes(query)
                    marketRealtimeRoutes(broker, notices, clock)
                    auctionRoutes(engine, auctionDetail)
                    tradeRoutes(trade, tradeDetail)
                    lineupRoutes(lineups)
                    boosterRoutes(boosterService)
                    cardStuffRoutes(CardStuffService(cardRarityRepository))
                    elementRoutes(ElementService(elementRepository))
                    playerRoutes(PlayerService(playerRepository))
                    playerCardRoutes(PlayerCardService(playerCardRepository))
                    positionRoutes(PositionService(positionRepository))
                    teamRoutes(TeamService(teamRepository))
                    techniqueRoutes(TechniqueService(techniqueRepository, pricing))
                    techniqueCardRoutes(TechniqueCardService(techniqueCardRepository, inventoryTechniqueService))
                    techniqueStuffRoutes(TechniqueStuffService(techniqueTypeRepository, techniqueMasteryRepository))
                    userCardRoutes(userCardService, lineups)
                }
                get("/test-control/profile-snapshot") {
                    val uidStr = call.request.queryParameters["userId"]
                    val snap = synchronized(connRef) {
                        if (uidStr != null) {
                            val uid = UUID.fromString(uidStr)
                            val row = connRef.readProfileRow(uid)
                            buildJsonObject {
                                put("count", connRef.countProfileRows(uid))
                                if (row != null) {
                                    put("gold", row.gold)
                                    put("lockedGold", row.lockedGold)
                                    put("token", row.token)
                                    put("badge", row.badge)
                                    put("createdAt", row.createdAt.toInstant().toString())
                                }
                            }
                        } else {
                            buildJsonObject {
                                put("marketActivity", connRef.count("SELECT count(*) FROM public.market_activity"))
                                put("ads", connRef.count("SELECT count(*) FROM public.ad"))
                            }
                        }
                    }
                    call.respond(snap)
                }
            }
        }.start(wait = false)

        try {
            val port = runBlocking { server.resolvedConnectors().single().port }
            val nodeBin = System.getenv("MARKET_NODE_BIN") ?: "node"
            val builder = ProcessBuilder(nodeBin, "tests/profileInit.browser.mjs")
                .directory(File(frontend!!))
                .redirectErrorStream(true)
            builder.environment()["MARKET_KTOR_PORT"] = port.toString()
            System.getenv("PLAYWRIGHT_CORE_PATH")?.let { builder.environment()["PLAYWRIGHT_CORE_PATH"] = it }
            System.getenv("MARKET_PROFILE_OUT_DIR")?.let { builder.environment()["MARKET_PROFILE_OUT_DIR"] = it }

            val users = listOf(userMarket, userBoosters, userCollection, userLate, userRetry, userSwitchA, userSwitchB, userFailRead)
            val payload = users.joinToString("\n") { u -> "${jwt(alg, u)}|$u" } + "\n"

            val proc = builder.start()
            proc.outputStream.bufferedWriter().use { it.write(payload) }
            val output = proc.inputStream.bufferedReader().readText()
            val finished = proc.waitFor(180, TimeUnit.SECONDS)
            if (!finished) {
                proc.destroyForcibly()
                fail("profileInit.browser.mjs timed out:\n$output")
            }
            assertEquals(0, proc.exitValue(), "profileInit.browser.mjs failed:\n$output")

            // Final SQL verification across ALL 8 browser users
            for (u in listOf(userMarket, userBoosters, userCollection, userLate, userRetry, userSwitchA, userFailRead)) {
                assertEquals(1L, countProfileRows(u), "Expected 1 profile row for $u")
                val row = assertNotNull(readProfileRow(u))
                assertEquals(2000L, row.gold, "Expected 2000 gold for $u")
                assertEquals(0L, row.lockedGold)
                assertEquals(0L, row.token)
                assertEquals(0L, row.badge)
            }
            val rowB = assertNotNull(readProfileRow(userSwitchB))
            assertEquals(777L, rowB.gold, "Existing userSwitchB gold must remain 777")
            assertEquals(2L, rowB.token)
            assertEquals(1L, rowB.badge)
            assertNoMarketSideEffects(count("SELECT count(*) FROM public.market_activity"))
        } finally {
            runBlocking { relay.stop() }
            broker.closeAll()
            server.stop(0, 2000)
        }
    }
}
