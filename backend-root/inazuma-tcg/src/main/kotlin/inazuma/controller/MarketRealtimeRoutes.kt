package com.example.inazuma.controller

import com.example.inazuma.service.*
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.auth.*
import io.ktor.server.auth.jwt.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import io.ktor.utils.io.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import java.time.Instant

internal fun Route.marketRealtimeRoutes(
    broker: MarketRealtimeBroker,
    notices: MarketNotifications,
    clock: () -> Instant = { Instant.now() }
) {
    route("/api/inazuma/market") {
        get("notices") {
            call.marketResponse { actor ->
                notices.pendingPage(actor, limit = if (call.request.queryParameters["recap"] == "1") null else 100)
            }
        }

        post("notices/ack") {
            call.marketResponse { actor ->
                val body = call.body("ids")
                if ("operationId" in body) invalid()
                val arr = body["ids"] as? JsonArray ?: invalid()
                if (arr.isEmpty() || arr.size > 100) invalid()
                val ids = arr.mapTo(linkedSetOf()) { it.text().positive() }
                notices.acknowledge(actor, ids)
                buildJsonObject { put("ok", true) }
            }
        }

        get("events") {
            call.response.header(HttpHeaders.CacheControl, "private, no-store, no-cache, no-transform")
            call.response.header("X-Accel-Buffering", "no")

            // Never allow auth tokens in URL query parameters (prevents accidental logging/leakage).
            val params = call.request.queryParameters
            if (params.names().any { it.lowercase() in setOf("token", "jwt", "access_token", "auth", "authorization") }) {
                call.respond(HttpStatusCode.BadRequest, mapOf("code" to "invalid_request", "error" to "Jeton interdit en URL"))
                return@get
            }

            val actor = call.requireUserUuid() ?: return@get
            val expiresAt = call.principal<JWTPrincipal>()?.payload?.expiresAt?.toInstant()
            val now = clock()
            if (expiresAt != null && !now.isBefore(expiresAt)) {
                call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Session invalide ou expirée"))
                return@get
            }

            // Register BEFORE sending the initial connected frame so no committed event is missed
            // between subscription and the client's initial reconciliation read.
            val session = broker.register(actor, expiresAt)
            try {
                call.respondBytesWriter(
                    contentType = ContentType.Text.EventStream.withCharset(Charsets.UTF_8),
                    status = HttpStatusCode.OK
                ) {
                    val connected = buildJsonObject {
                        put("sessionId", session.sessionId)
                        put("serverTime", clock().toString())
                    }
                    val helloFrame = MarketRealtimeCodec.formatSseFrame("connected", null, connected.toString())
                    writeStringUtf8(helloFrame)
                    flush()

                    while (!session.closed.get()) {
                        val currentNow = clock()
                        if (session.isExpired(currentNow)) break

                        val remainingMs = expiresAt?.let {
                            (it.toEpochMilli() - currentNow.toEpochMilli()).coerceAtLeast(1L)
                        }
                        val waitMs = if (remainingMs != null) minOf(broker.keepaliveMs, remainingMs) else broker.keepaliveMs

                        val frame = withTimeoutOrNull(waitMs) {
                            session.queue.receiveCatching().getOrNull()
                        }

                        if (session.isExpired(clock())) break

                        if (frame != null) {
                            broker.clearOverflowFlag(session)
                            writeStringUtf8(frame)
                            flush()
                        } else if (session.queue.isClosedForReceive) {
                            break
                        } else {
                            // Lightweight SSE comment keepalive
                            writeStringUtf8(": keepalive\n\n")
                            flush()
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Client disconnected cleanly or mid-stream; cleanup happens in finally.
            } finally {
                broker.unregister(session)
            }
        }
    }
}
