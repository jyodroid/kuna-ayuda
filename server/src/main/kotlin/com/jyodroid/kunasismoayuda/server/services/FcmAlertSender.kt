package com.jyodroid.kunasismoayuda.server.services

import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import io.ktor.client.HttpClient
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.http.parameters
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import kotlinx.serialization.json.add
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.slf4j.LoggerFactory
import java.security.KeyFactory
import java.security.interfaces.RSAPrivateKey
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import java.util.Date

/**
 * The FCM credential: a Google service account with the "Firebase Cloud Messaging API" role, given as its
 * JSON key in `FCM_SERVICE_ACCOUNT` (the whole file content). **Secret**: Heroku env only, never logged.
 */
class FcmCredentials(
    val projectId: String,
    val clientEmail: String,
    val privateKey: RSAPrivateKey,
    val tokenUri: String,
) {
    companion object {
        private val logger = LoggerFactory.getLogger(FcmCredentials::class.java)

        fun fromEnv(getenv: (String) -> String? = System::getenv): FcmCredentials? =
            getenv("FCM_SERVICE_ACCOUNT")?.takeIf { it.isNotBlank() }?.let(::parse)

        /** Null (with an error log naming only the problem, never the content) if it isn't a usable key. */
        fun parse(json: String): FcmCredentials? = try {
            val o = Json.parseToJsonElement(json).jsonObject
            val pem = o.getValue("private_key").jsonPrimitive.content
            val der = Base64.getMimeDecoder().decode(
                pem.replace("-----BEGIN PRIVATE KEY-----", "").replace("-----END PRIVATE KEY-----", ""),
            )
            FcmCredentials(
                projectId = o.getValue("project_id").jsonPrimitive.content,
                clientEmail = o.getValue("client_email").jsonPrimitive.content,
                privateKey = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(der)) as RSAPrivateKey,
                tokenUri = o["token_uri"]?.jsonPrimitive?.content ?: "https://oauth2.googleapis.com/token",
            )
        } catch (e: Exception) {
            logger.error("[quake-alerts] FCM_SERVICE_ACCOUNT is not a valid service-account key (${e.javaClass.simpleName}).")
            null
        }
    }
}

/** Google refused the token exchange; carries only the HTTP status (the body may echo the assertion). */
class TokenExchangeException(val status: Int) : RuntimeException("FCM token exchange failed: HTTP $status")

/** The optional FCM credential (null = not configured), as one DI-friendly value. */
class FcmSetup(val credentials: FcmCredentials?)

/**
 * Delivers a [QuakeAlert] through **FCM HTTP v1** to its topics. A device subscribes to one topic only,
 * so topics are combined 5 per message with an FCM `condition` (`'a' in topics || 'b' in topics …`, the
 * documented maximum) and no device gets the same alert twice.
 *
 * Android gets a high-priority **data** message (the app builds the notification in the device's
 * language and drops it if the user turned alerts off). iOS gets a visible `apns` alert, localized on the
 * phone from text keys ([apnsAlert]); Android ignores that block.
 */
class FcmAlertSender(
    private val http: HttpClient,
    private val credentials: FcmCredentials,
    private val now: () -> Long = System::currentTimeMillis,
    private val parallelism: Int = 8,
) : QuakeAlertSender {
    private val logger = LoggerFactory.getLogger(FcmAlertSender::class.java)
    private val tokenMutex = Mutex()
    private var token: String? = null
    private var tokenExpiresAt = 0L

    companion object {
        const val MAX_TOPICS_PER_CONDITION = 5
        private const val SCOPE = "https://www.googleapis.com/auth/firebase.messaging"

        /** A message older than this is no longer worth delivering (it's an "after the quake" alert). */
        const val TTL = "900s"
        private const val TTL_SECONDS = 900L

        /**
         * One decimal, cut (not rounded) like the app's `formatMagnitude`, so the same quake never reads
         * M5.8 on Android and M5.9 on iOS.
         */
        internal fun formatMagnitude(mag: Double): String {
            val tenths = (mag * 10).toLong()
            val frac = (if (tenths < 0) -tenths else tenths) % 10
            return "${tenths / 10}.$frac"
        }

        /**
         * APNs allows 64 **bytes** of collapse id. Event ids are ASCII today; a longer or non-ASCII one is
         * replaced by a hash (stable, so an UPDATE still replaces its first alert).
         */
        internal fun collapseId(id: String): String =
            if (id.toByteArray(Charsets.UTF_8).size <= 64) {
                id
            } else {
                java.security.MessageDigest.getInstance("SHA-256").digest(id.toByteArray(Charsets.UTF_8))
                    .joinToString("") { "%02x".format(it) }.take(32)
            }

        internal fun condition(topics: List<String>): String =
            topics.joinToString(" || ") { "'$it' in topics" }

        /** The FCM `data` map (all values strings). Keys mirror the app's `QuakeAlertMessage.parse`. */
        internal fun dataFor(alert: QuakeAlert): Map<String, String> {
            val e = alert.event
            return buildMap {
                put("type", "quake_alert")
                put("id", e.id)
                e.magnitude?.let { put("mag", it.toString()) }
                e.depthKm?.let { put("depth", it.toString()) }
                put("lat", e.latitude.toString())
                put("lon", e.longitude.toString())
                put("time", e.timeMillis.toString())
                e.place?.let { put("place", it.take(200)) }
                put("src", e.source)
                put("country", alert.country)
                put("update", if (alert.isUpdate) "1" else "0")
                if (alert.isTest) put("test", "1")
            }
        }

        /**
         * iOS shows a push without running the app, so its text can't be built on the phone like Android's:
         * the server sends localization **keys** (the app's `Localizable.xcstrings`) plus the magnitude and
         * the feed's place, and iOS fills them in in the phone's language.
         */
        internal fun apnsAlert(alert: QuakeAlert): JsonObject = buildJsonObject {
            val mag = alert.event.magnitude?.let(::formatMagnitude) ?: "?"
            put(
                "title-loc-key",
                when {
                    alert.isTest -> "QUAKE_ALERT_TITLE_TEST"
                    alert.isUpdate -> "QUAKE_ALERT_TITLE_UPDATE"
                    else -> "QUAKE_ALERT_TITLE"
                },
            )
            putJsonArray("title-loc-args") { add(mag) }
            val place = alert.event.place?.takeIf { it.isNotBlank() }?.take(200)
            if (place != null) {
                put("loc-key", "QUAKE_ALERT_BODY")
                putJsonArray("loc-args") { add(place) }
            } else {
                put("loc-key", "QUAKE_ALERT_BODY_NO_PLACE")
            }
        }

        /**
         * The iOS notification group: real alerts and tests stack apart, so a "PRUEBA" never sits among
         * real quakes. Mirrors the app's `ui/alerts QuakeAlertTray` group names (Android uses them too).
         */
        internal fun threadId(alert: QuakeAlert): String = if (alert.isTest) "quake_test" else "quake_alerts"

        internal fun messageFor(
            alert: QuakeAlert,
            topics: List<String>,
            nowMillis: Long = System.currentTimeMillis(),
        ): JsonObject = buildJsonObject {
            putJsonObject("message") {
                if (topics.size == 1) put("topic", topics.single()) else put("condition", condition(topics))
                putJsonObject("data") { dataFor(alert).forEach { (k, v) -> put(k, v) } }
                putJsonObject("android") {
                    put("priority", "HIGH")
                    put("ttl", TTL)
                    // A queued first alert is replaced by its UPDATE instead of both arriving.
                    put("collapse_key", collapseId(alert.event.id))
                }
                // iOS: a visible alert (a silent push is throttled and may never run), the same 15-minute
                // life, and the same collapse (an UPDATE replaces the first alert on the lock screen).
                // Android ignores this block: there the data message above builds the notification.
                putJsonObject("apns") {
                    putJsonObject("headers") {
                        put("apns-priority", "10")
                        put("apns-push-type", "alert")
                        put("apns-expiration", (nowMillis / 1000 + TTL_SECONDS).toString())
                        put("apns-collapse-id", collapseId(alert.event.id))
                    }
                    putJsonObject("payload") {
                        putJsonObject("aps") {
                            put("alert", apnsAlert(alert))
                            put("sound", "default")
                            put("thread-id", threadId(alert))
                            // Breaks through Focus (needs the Time Sensitive capability; without it, "active").
                            put("interruption-level", "time-sensitive")
                        }
                    }
                }
            }
        }
    }

    override suspend fun send(alert: QuakeAlert): SendResult {
        val chunks = alert.topics.chunked(MAX_TOPICS_PER_CONDITION)
        // One token for the whole alert. If Google won't give one, no message can succeed: stop now
        // instead of retrying the exchange once per message (up to ~200, holding up the poll).
        val bearer = try {
            accessToken()
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            val why = (e as? TokenExchangeException)?.let { "HTTP ${it.status}" } ?: e.javaClass.simpleName
            logger.error(
                "[quake-alerts] NOT sent ${alert.country} M${alert.event.magnitude} (${alert.event.id}): " +
                    "FCM token exchange failed ($why).",
            )
            return SendResult(chunks.size, failed = chunks.size, error = "token $why")
        }
        val gate = Semaphore(parallelism)
        val results = coroutineScope {
            chunks.map { chunk -> async { gate.withPermit { sendOne(alert, chunk, bearer) } } }.map { it.await() }
        }
        val failed = results.count { it != null }
        val lastError = results.lastOrNull { it != null }
        val level = if (failed == 0) "sent" else "sent with $failed/${chunks.size} failed messages"
        logger.info(
            "[quake-alerts] ${if (alert.isUpdate) "UPDATE" else "ALERT"} ${alert.country} M${alert.event.magnitude} " +
                "(${alert.event.id}) $level — ${alert.topics.size} topics in ${chunks.size} messages.",
        )
        return SendResult(chunks.size, failed, error = lastError.takeIf { failed > 0 })
    }

    /** null when FCM accepted the message, else why not (status or exception class). */
    private suspend fun sendOne(alert: QuakeAlert, topics: List<String>, bearer: String): String? = try {
        val response = http.post("https://fcm.googleapis.com/v1/projects/${credentials.projectId}/messages:send") {
            bearerAuth(bearer)
            contentType(ContentType.Application.Json)
            setBody(messageFor(alert, topics, now()).toString())
        }
        if (!response.status.isSuccess()) {
            // Status only: the error body can echo the message (topics) and isn't needed to diagnose.
            logger.warn("[quake-alerts] FCM send failed: HTTP ${response.status.value}.")
            if (response.status.value == 401) tokenMutex.withLock { token = null }
        }
        if (response.status.isSuccess()) null else "HTTP ${response.status.value}"
    } catch (e: Exception) {
        if (e is kotlinx.coroutines.CancellationException) throw e
        logger.warn("[quake-alerts] FCM send failed: ${e.javaClass.simpleName}.")
        e.javaClass.simpleName
    }

    /** An OAuth2 access token from a self-signed service-account JWT, cached until a minute before expiry. */
    private suspend fun accessToken(): String = tokenMutex.withLock {
        token?.takeIf { now() < tokenExpiresAt - 60_000 }?.let { return it }
        val issuedAt = now()
        val assertion = JWT.create()
            .withIssuer(credentials.clientEmail)
            .withAudience(credentials.tokenUri)
            .withClaim("scope", SCOPE)
            .withIssuedAt(Date(issuedAt))
            .withExpiresAt(Date(issuedAt + 3_600_000))
            .sign(Algorithm.RSA256(null, credentials.privateKey))
        val response = http.submitForm(
            url = credentials.tokenUri,
            formParameters = parameters {
                append("grant_type", "urn:ietf:params:oauth:grant-type:jwt-bearer")
                append("assertion", assertion)
            },
        )
        if (!response.status.isSuccess()) throw TokenExchangeException(response.status.value)
        val body = Json.parseToJsonElement(response.bodyAsText()).jsonObject
        val fresh = body.getValue("access_token").jsonPrimitive.content
        val expiresIn = body["expires_in"]?.jsonPrimitive?.long ?: 3600L
        token = fresh
        tokenExpiresAt = issuedAt + expiresIn * 1000
        fresh
    }
}
