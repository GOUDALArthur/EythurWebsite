package com.example

import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import com.typesafe.config.ConfigException
import com.typesafe.config.ConfigFactory
import io.ktor.server.config.HoconApplicationConfig
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.engine.*
import io.ktor.server.netty.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assume.assumeTrue
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.sql.DriverManager
import java.time.Instant
import java.util.Date
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.*

/**
 * Lot 11B · B1, B2 & B3 côté site-backend :
 * - Validation stricte de CorsConfig (liste explicite, refus des jokers *, refus des origines invalides,
 *   suppression de l'IP LAN codée en dur).
 * - Vérification de application.conf et application-local.conf.example (inclusion market.conf + profile.conf,
 *   échec immédiat sans repli distant lorsqu'une variable locale manque).
 * - Démarrage réel du serveur complet `ApplicationKt.module` (authModule + inazumaModule + CORS + JWT)
 *   sur PostgreSQL local jetable (2 bases locales distinctes : auth + inazuma), vérification CORS autorisée vs refusée,
 *   profil initial 2 000 golds, profil préexistant intact, séparation de comptes, flux SSE /events et reprise,
 *   et isolation de /api/discord (503 sans appel externe).
 */
class SiteBackendLocalBenchTest {

    @Test fun b3CorsConfigExplicitOriginsAndStrictValidation() {
        // Default keeps localhost:5173 and NEVER contains personal LAN IP 192.168.1.75
        val defaultOrigins = CorsConfig.parseOrigins(MapApplicationConfig())
        assertEquals(listOf(CorsOrigin("http", "localhost:5173")), defaultOrigins)
        assertTrue(defaultOrigins.none { it.hostPort.contains("192.168.1.75") })

        // Explicit CSV override with multiple local origins (localhost + 127.0.0.1 + optional LAN)
        val csvOrigins = CorsConfig.parseOrigins(
            MapApplicationConfig("http.cors.allowedOriginsCsv" to "http://localhost:5173, http://127.0.0.1:5511 , https://example.local")
        )
        assertEquals(
            listOf(
                CorsOrigin("http", "localhost:5173"),
                CorsOrigin("http", "127.0.0.1:5511"),
                CorsOrigin("https", "example.local")
            ),
            csvOrigins
        )

        // Strict rejections: wildcard, blank CSV, trailing slash/path, invalid scheme, credentials in origin
        for (invalid in listOf("*", "http://*", "http://*.localhost:5173", "", "   ", "http://localhost:5173/", "ftp://localhost:5173", "http://user:pass@localhost:5173")) {
            assertFailsWith<IllegalArgumentException>("Must reject invalid origin: '$invalid'") {
                CorsConfig.parseOrigins(MapApplicationConfig("http.cors.allowedOriginsCsv" to invalid))
            }
        }
    }

    @Test fun b1LocalConfigTemplateFailsFastWithoutRemoteFallbackAndLoadsRequiredConfigs() {
        val exampleFile = File("application-local.conf.example").takeIf { it.isFile }
            ?: File("site-backend/application-local.conf.example")
        assertTrue(exampleFile.isFile, "application-local.conf.example must exist")
        val rawTemplate = exampleFile.readText()
        assertFalse(rawTemplate.contains("supabase.com"), "Local template must never reference supabase.com")
        assertFalse(rawTemplate.contains("192.168.1.75"), "Local template must never contain personal LAN IP")
        assertTrue(rawTemplate.contains("localOnly = true"), "Local template must enforce localOnly = true")

        // When ANY mandatory LOCAL_* variable is missing, HOCON resolution fails immediately (zero remote fallback!)
        val parseErr = assertFailsWith<ConfigException.UnresolvedSubstitution> {
            ConfigFactory.parseFile(exampleFile).resolve()
        }
        assertTrue(parseErr.message.orEmpty().contains("LOCAL_"), parseErr.message)

        // When all LOCAL_* variables are provided via an isolated fallback map, market.conf & profile.conf load cleanly!
        val syntheticVars = ConfigFactory.parseMap(mapOf(
            "LOCAL_DB_AUTH_URL" to "jdbc:postgresql://127.0.0.1:54321/auth_local",
            "LOCAL_DB_AUTH_USER" to "postgres",
            "LOCAL_DB_AUTH_PWD" to "synthetic",
            "LOCAL_DB_INAZUMA_URL" to "jdbc:postgresql://127.0.0.1:54321/inazuma_local",
            "LOCAL_DB_INAZUMA_USER" to "postgres",
            "LOCAL_DB_INAZUMA_PWD" to "synthetic",
            "LOCAL_DB_INAZUMA_RELAY_URL" to "jdbc:postgresql://127.0.0.1:54321/inazuma_local?ApplicationName=relay",
            "LOCAL_JWT_SECRET" to "local-synthetic-jwt-secret"
        ))
        val resolved = ConfigFactory.parseFile(exampleFile).withFallback(syntheticVars).resolve()
        assertEquals(2000L, resolved.getLong("inazuma.profile.initial-gold"))
        assertEquals(1000L, resolved.getLong("inazuma.market.poll-ms"))
        assertEquals(6, resolved.getInt("inazuma.lineup.zone-limit"))
        assertEquals(true, resolved.getBoolean("database.localOnly"))
    }

    @Test fun b1B2B3FullSiteBackendStartupCorsRelayProfileAndIsolationOnDisposablePostgres() {
        val pgPort = System.getenv("INAZUMA_TEST_PG_PORT")?.toIntOrNull()
        assumeTrue("Requires disposable local PostgreSQL (INAZUMA_TEST_PG_PORT)", pgPort != null)

        val adminUrl = "jdbc:postgresql://127.0.0.1:$pgPort/postgres"
        val suffix = UUID.randomUUID().toString().replace("-", "").take(12)
        val authDb = "auth_site_11b_$suffix"
        val tcgDb = "tcg_site_11b_$suffix"

        val migrationSql = File("../inazuma-tcg/migrations/20261225154404_market.sql").readText()
        val teamSql = File("../inazuma-tcg/migrations/20261221_teambuilder.sql").readText()
        val fusionSql = File("../inazuma-tcg/migrations/20261223112526_fusion.sql").readText()
        val fixtureSql = File("../inazuma-tcg/src/test/resources/market-fixture.sql").readText()

        DriverManager.getConnection(adminUrl, "postgres", "").use { admin ->
            admin.createStatement().use { st ->
                st.executeQuery("SELECT current_setting('cluster_name')='inazuma_market_disposable' AND inet_server_addr()='127.0.0.1'").use { rs ->
                    assertTrue(rs.next() && rs.getBoolean(1), "Must target disposable local cluster only")
                }
                st.execute("CREATE DATABASE $authDb")
                st.execute("CREATE DATABASE $tcgDb")
            }
            try {
                // Prepare minimal Auth schema (profile, role, profile_role)
                val userA = UUID.fromString("33333333-3333-4333-8333-000000000001")
                val userExisting = UUID.fromString("33333333-3333-4333-8333-000000000002")
                DriverManager.getConnection("jdbc:postgresql://127.0.0.1:$pgPort/$authDb", "postgres", "").use { authConn ->
                    authConn.createStatement().use { st ->
                        st.execute("""
                            CREATE TABLE role (id bigserial PRIMARY KEY, name varchar(255) UNIQUE NOT NULL);
                            CREATE TABLE profile (id uuid PRIMARY KEY, email varchar(255), username varchar(255));
                            CREATE TABLE profile_role (profile_id uuid REFERENCES profile(id), role_id bigint REFERENCES role(id), PRIMARY KEY (profile_id, role_id));
                            INSERT INTO role(id, name) VALUES (1, 'USER');
                            INSERT INTO profile(id, email, username) VALUES
                                ('$userA', 'alpha@local.invalid', 'AlphaLocal'),
                                ('$userExisting', 'beta@local.invalid', 'BetaLocal');
                            INSERT INTO profile_role(profile_id, role_id) VALUES ('$userA', 1), ('$userExisting', 1);
                        """.trimIndent())
                    }
                }

                // Prepare Inazuma TCG + Market schema on separate local DB
                DriverManager.getConnection("jdbc:postgresql://127.0.0.1:$pgPort/$tcgDb", "postgres", "").use { tcgConn ->
                    tcgConn.createStatement().use { st ->
                        st.execute(fixtureSql)
                        st.execute("INSERT INTO card_rarity(id,label,rank) SELECT i,'R'||i,i FROM generate_series(1,5) i")
                        st.execute(teamSql)
                        st.execute(fusionSql)
                        st.execute(migrationSql)
                        st.execute(File("../inazuma-tcg/src/test/resources/technique-11b.sql").readText())
                        st.execute(File("../inazuma-tcg/migrations/20261229120000_technique_stock.sql").readText())
                        st.execute(File("../inazuma-tcg/migrations/20261230120000_market_techniques_12c.sql").readText())
                        st.execute(File("../inazuma-tcg/migrations/20261230150000_market_settlement_scope_12c.sql").readText())
                        // Seed ONLY userExisting with 777 gold; leave userA absent to test first entry 2000 gold!
                        st.execute("INSERT INTO public.user_data(user_id, gold, locked_gold, token, badge) VALUES ('$userExisting', 777, 0, 3, 1)")
                    }
                }

                val allowedOrigin = "http://127.0.0.1:5511"
                val deniedOrigin = "http://127.0.0.1:5512"
                val jwtSecret = "site-backend-11b-synthetic-" + UUID.randomUUID()
                val alg = Algorithm.HMAC256(jwtSecret)

                val hocon = ConfigFactory.parseString("""
                    include required(classpath("technique-learning.conf"))
                    include required(classpath("market.conf"))
                    include required(classpath("profile.conf"))
                    inazuma.lineup.zone-limit = 6
                    http.cors.allowedOriginsCsv = "$allowedOrigin"
                    database {
                        localOnly = true
                        auth {
                            url = "jdbc:postgresql://127.0.0.1:$pgPort/$authDb?ApplicationName=site-auth-11b"
                            user = "postgres"
                            password = ""
                        }
                        inazuma {
                            url = "jdbc:postgresql://127.0.0.1:$pgPort/$tcgDb?ApplicationName=site-inazuma-pool-11b"
                            user = "postgres"
                            password = ""
                            relayUrl = "jdbc:postgresql://127.0.0.1:$pgPort/$tcgDb?ApplicationName=site-inazuma-relay-11b"
                        }
                    }
                    jwt.secret = "$jwtSecret"
                    discord.botToken = ""
                """.trimIndent()).resolve()

                val env = applicationEngineEnvironment {
                    config = HoconApplicationConfig(hocon)
                    connector {
                        host = "127.0.0.1"
                        port = 0
                    }
                    module {
                        module()
                    }
                }

                val server = embeddedServer(Netty, env).start(wait = false)
                val client = HttpClient.newHttpClient()
                try {
                    val port = runBlocking { server.resolvedConnectors().single().port }
                    fun jwt(sub: UUID) = JWT.create()
                        .withAudience("authenticated")
                        .withSubject(sub.toString())
                        .withExpiresAt(Date.from(Instant.now().plusSeconds(3600)))
                        .sign(alg)

                    val tokA = jwt(userA)
                    val tokB = jwt(userExisting)

                    // 1. Health & Discord external isolation (503 without outbound network call)
                    val health = client.send(HttpRequest.newBuilder(URI("http://127.0.0.1:$port/")).GET().build(), HttpResponse.BodyHandlers.ofString())
                    assertEquals(200, health.statusCode())
                    assertEquals("Ok", health.body())

                    val discord = client.send(HttpRequest.newBuilder(URI("http://127.0.0.1:$port/api/discord/user/123456")).GET().build(), HttpResponse.BodyHandlers.ofString())
                    assertEquals(503, discord.statusCode(), discord.body())

                    // 2. Auth module /api/users/me works against local auth DB
                    val meResp = client.send(
                        HttpRequest.newBuilder(URI("http://127.0.0.1:$port/api/users/me"))
                            .header("Authorization", "Bearer $tokA")
                            .header("Origin", allowedOrigin)
                            .GET().build(),
                        HttpResponse.BodyHandlers.ofString()
                    )
                    assertEquals(200, meResp.statusCode(), meResp.body())
                    assertEquals(allowedOrigin, meResp.headers().firstValue("Access-Control-Allow-Origin").orElse(""))
                    assertEquals("true", meResp.headers().firstValue("Access-Control-Allow-Credentials").orElse(""))
                    assertEquals("AlphaLocal", Json.parseToJsonElement(meResp.body()).jsonObject["username"]?.jsonPrimitive?.content)

                    // 3. CORS Preflight OPTIONS: allowed origin vs denied origin
                    val preflightAllowed = client.send(
                        HttpRequest.newBuilder(URI("http://127.0.0.1:$port/api/inazuma/users/me/initialize"))
                            .header("Origin", allowedOrigin)
                            .header("Access-Control-Request-Method", "POST")
                            .header("Access-Control-Request-Headers", "Authorization, Content-Type, Last-Event-ID")
                            .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
                            .build(),
                        HttpResponse.BodyHandlers.ofString()
                    )
                    assertTrue(preflightAllowed.statusCode() in listOf(200, 204), "status=${preflightAllowed.statusCode()}")
                    assertEquals(allowedOrigin, preflightAllowed.headers().firstValue("Access-Control-Allow-Origin").orElse(""))
                    val allowHeaders = preflightAllowed.headers().firstValue("Access-Control-Allow-Headers").orElse("").lowercase()
                    assertTrue("authorization" in allowHeaders && "content-type" in allowHeaders && "last-event-id" in allowHeaders, allowHeaders)

                    val preflightDenied = client.send(
                        HttpRequest.newBuilder(URI("http://127.0.0.1:$port/api/inazuma/users/me/initialize"))
                            .header("Origin", deniedOrigin)
                            .header("Access-Control-Request-Method", "POST")
                            .header("Access-Control-Request-Headers", "Authorization, Content-Type")
                            .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
                            .build(),
                        HttpResponse.BodyHandlers.ofString()
                    )
                    assertEquals(403, preflightDenied.statusCode(), "Denied origin preflight must return 403")
                    assertTrue(preflightDenied.headers().firstValue("Access-Control-Allow-Origin").isEmpty)

                    // Denied origin actual GET also rejected (403, no ACAO)
                    val getDenied = client.send(
                        HttpRequest.newBuilder(URI("http://127.0.0.1:$port/api/inazuma/market/balance"))
                            .header("Origin", deniedOrigin)
                            .header("Authorization", "Bearer $tokB")
                            .GET().build(),
                        HttpResponse.BodyHandlers.ofString()
                    )
                    assertEquals(403, getDenied.statusCode())
                    assertTrue(getDenied.headers().firstValue("Access-Control-Allow-Origin").isEmpty)

                    // 4. Profile protection on full server: first entry 2000 golds, existing 777 untouched, cross-account read forbidden (403)
                    val initA = client.send(
                        HttpRequest.newBuilder(URI("http://127.0.0.1:$port/api/inazuma/users/me/initialize"))
                            .header("Origin", allowedOrigin)
                            .header("Authorization", "Bearer $tokA")
                            .header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString("{}"))
                            .build(),
                        HttpResponse.BodyHandlers.ofString()
                    )
                    assertEquals(200, initA.statusCode(), initA.body())
                    assertEquals(allowedOrigin, initA.headers().firstValue("Access-Control-Allow-Origin").orElse(""))
                    val initAJson = Json.parseToJsonElement(initA.body()).jsonObject
                    assertEquals(true, initAJson["created"]!!.jsonPrimitive.boolean)
                    assertEquals(2000L, initAJson["gold"]!!.jsonPrimitive.long)

                    val initB = client.send(
                        HttpRequest.newBuilder(URI("http://127.0.0.1:$port/api/inazuma/users/me/initialize"))
                            .header("Origin", allowedOrigin)
                            .header("Authorization", "Bearer $tokB")
                            .header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString("{}"))
                            .build(),
                        HttpResponse.BodyHandlers.ofString()
                    )
                    assertEquals(200, initB.statusCode(), initB.body())
                    val initBJson = Json.parseToJsonElement(initB.body()).jsonObject
                    assertEquals(false, initBJson["created"]!!.jsonPrimitive.boolean)
                    assertEquals(777L, initBJson["gold"]!!.jsonPrimitive.long)

                    // Account separation: userA cannot read userExisting's data (403 even from allowed origin!)
                    val crossRead = client.send(
                        HttpRequest.newBuilder(URI("http://127.0.0.1:$port/api/inazuma/users/$userExisting/data"))
                            .header("Origin", allowedOrigin)
                            .header("Authorization", "Bearer $tokA")
                            .GET().build(),
                        HttpResponse.BodyHandlers.ofString()
                    )
                    assertEquals(403, crossRead.statusCode(), crossRead.body())

                    // 5. SSE /api/inazuma/market/events open + Last-Event-ID resume from allowed origin + distinct PG sessions
                    val sseResp = client.send(
                        HttpRequest.newBuilder(URI("http://127.0.0.1:$port/api/inazuma/market/events"))
                            .header("Origin", allowedOrigin)
                            .header("Authorization", "Bearer $tokA")
                            .header("Last-Event-ID", "resume-probe-1")
                            .header("Accept", "text/event-stream")
                            .GET().build(),
                        HttpResponse.BodyHandlers.ofInputStream()
                    )
                    assertEquals(200, sseResp.statusCode())
                    assertEquals(allowedOrigin, sseResp.headers().firstValue("Access-Control-Allow-Origin").orElse(""))
                    val sseBody = sseResp.body()
                    val firstFrames = CopyOnWriteArrayList<String>()
                    val connected = CountDownLatch(1)
                    val reader = Thread {
                        try {
                            BufferedReader(InputStreamReader(sseBody, Charsets.UTF_8)).use { br ->
                                while (true) {
                                    val line = br.readLine() ?: break
                                    firstFrames += line
                                    if (line.startsWith("event: connected")) connected.countDown()
                                }
                            }
                        } catch (_: Exception) {
                        }
                    }.apply { isDaemon = true; start() }
                    try {
                        assertTrue(connected.await(5, TimeUnit.SECONDS), "SSE connected event expected: $firstFrames")
                    } finally {
                        runCatching { sseBody.close() }
                        reader.interrupt()
                        reader.join(2000)
                    }

                    // Verify distinct application_name sessions in pg_stat_activity (auth-pool, inazuma-pool, inazuma-relay)
                    admin.createStatement().use { st ->
                        val observed = linkedMapOf<String, Int>()
                        st.executeQuery("""
                            SELECT application_name, count(*)
                            FROM pg_stat_activity
                            WHERE datname IN ('$authDb', '$tcgDb') AND application_name LIKE 'site-%-11b'
                            GROUP BY application_name
                        """.trimIndent()).use { rs ->
                            while (rs.next()) observed[rs.getString(1)] = rs.getInt(2)
                        }
                        assertTrue((observed["site-auth-11b"] ?: 0) >= 1, "Auth pool missing: $observed")
                        assertTrue((observed["site-inazuma-pool-11b"] ?: 0) >= 1, "Inazuma pool missing: $observed")
                        assertEquals(1, observed["site-inazuma-relay-11b"], "Inazuma relay session must be exactly 1: $observed")
                    }
                } finally {
                    server.stop(0, 2000)
                }
            } finally {
                admin.createStatement().use { st ->
                    st.execute("DROP DATABASE IF EXISTS $authDb WITH (FORCE)")
                    st.execute("DROP DATABASE IF EXISTS $tcgDb WITH (FORCE)")
                }
            }
        }
    }
}
