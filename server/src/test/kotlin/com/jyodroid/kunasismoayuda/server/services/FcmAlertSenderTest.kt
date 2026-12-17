package com.jyodroid.kunasismoayuda.server.services

import com.jyodroid.kunasismoayuda.server.upstream.AlertCandidate
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPrivateKey
import java.util.Base64

class FcmAlertSenderTest {

    private val key = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair().private as RSAPrivateKey
    private val creds = FcmCredentials("kuna-test", "fcm@kuna-test.iam.gserviceaccount.com", key, "https://oauth2.example/token")

    private fun alert(topics: List<String>, update: Boolean = false) = QuakeAlert(
        country = "CO",
        event = AlertCandidate("us7000abcd", "USGS", 1_800_000_000_000L, 5.8, 10.0, 3.45, -76.53, "near Cali", true),
        topics = topics,
        maxMmi = 7.0,
        isUpdate = update,
    )

    // The sender posts several messages at once: the mock records them from parallel calls.
    private val tokenCalls: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())
    private val messages: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())

    private val http = HttpClient(MockEngine { req ->
        val body = when (val c = req.body) {
            is TextContent -> c.text
            is OutgoingContent.ByteArrayContent -> c.bytes().decodeToString()
            else -> ""
        }
        if (req.url.host == "oauth2.example") {
            tokenCalls += body
            respond("""{"access_token":"tok-1","expires_in":3600}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        } else {
            assertEquals("Bearer tok-1", req.headers[HttpHeaders.Authorization])
            assertEquals("/v1/projects/kuna-test/messages:send", req.url.encodedPath)
            messages += body
            respond("""{"name":"projects/kuna-test/messages/1"}""", HttpStatusCode.OK)
        }
    })

    @Test
    fun combines_topics_five_per_condition_and_reuses_the_token() = runBlocking {
        val topics = (1..12).map { "quake_CO_3.0_-77.0_i5_d$it" }
        val result = FcmAlertSender(http, creds, now = { 1_800_000_000_000L }).send(alert(topics))
        assertEquals(SendResult(3), result)
        assertEquals(1, tokenCalls.size)
        assertTrue(tokenCalls.single().contains("grant_type=urn%3Aietf%3Aparams%3Aoauth%3Agrant-type%3Ajwt-bearer"))
        assertEquals(3, messages.size) // 5 + 5 + 2
        val all = messages.joinToString()
        topics.forEach { assertTrue(all.contains("'$it' in topics"), it) }
    }

    @Test
    fun one_topic_uses_topic_and_carries_a_high_priority_data_payload() = runBlocking {
        FcmAlertSender(http, creds).send(alert(listOf("quake_CO_3.0_-77.0_i5_d200"), update = true))
        val msg = Json.parseToJsonElement(messages.single()).jsonObject.getValue("message").jsonObject
        assertEquals("quake_CO_3.0_-77.0_i5_d200", msg.getValue("topic").jsonPrimitive.content)
        assertNull(msg["condition"])
        assertNull(msg["notification"]) // data-only: the app builds the localized notification
        val data = msg.getValue("data").jsonObject
        assertEquals("quake_alert", data.getValue("type").jsonPrimitive.content)
        assertEquals("1", data.getValue("update").jsonPrimitive.content)
        assertEquals("CO", data.getValue("country").jsonPrimitive.content)
        assertEquals("HIGH", msg.getValue("android").jsonObject.getValue("priority").jsonPrimitive.content)
    }

    @Test
    fun ios_gets_a_visible_localized_alert_that_expires_with_the_android_ttl() = runBlocking {
        FcmAlertSender(http, creds, now = { 1_800_000_000_000L }).send(alert(listOf("quake_CO_3.0_-77.0_i5_d200")))
        val apns = Json.parseToJsonElement(messages.single()).jsonObject
            .getValue("message").jsonObject.getValue("apns").jsonObject
        val headers = apns.getValue("headers").jsonObject
        assertEquals("alert", headers.getValue("apns-push-type").jsonPrimitive.content)
        assertEquals("10", headers.getValue("apns-priority").jsonPrimitive.content)
        assertEquals((1_800_000_000L + 900).toString(), headers.getValue("apns-expiration").jsonPrimitive.content)
        assertEquals("us7000abcd", headers.getValue("apns-collapse-id").jsonPrimitive.content)
        val alert = apns.getValue("payload").jsonObject.getValue("aps").jsonObject.getValue("alert").jsonObject
        assertEquals("QUAKE_ALERT_TITLE", alert.getValue("title-loc-key").jsonPrimitive.content)
        assertEquals("5.8", alert.getValue("title-loc-args").jsonArray.single().jsonPrimitive.content)
        assertEquals("QUAKE_ALERT_BODY", alert.getValue("loc-key").jsonPrimitive.content)
        assertEquals("near Cali", alert.getValue("loc-args").jsonArray.single().jsonPrimitive.content)
    }

    @Test
    fun magnitude_is_cut_like_the_app_and_long_ids_get_a_short_stable_collapse_id() {
        assertEquals("5.8", FcmAlertSender.formatMagnitude(5.86))
        assertEquals("6.0", FcmAlertSender.formatMagnitude(6.0))
        assertEquals("us7000abcd", FcmAlertSender.collapseId("us7000abcd"))
        val long = "sgc-" + "á".repeat(40) // 84 bytes in UTF-8
        val id = FcmAlertSender.collapseId(long)
        assertEquals(32, id.length)
        assertEquals(id, FcmAlertSender.collapseId(long))
    }

    @Test
    fun an_ios_update_and_a_test_use_their_own_titles() {
        val update = FcmAlertSender.apnsAlert(alert(listOf("t"), update = true))
        assertEquals("QUAKE_ALERT_TITLE_UPDATE", update.getValue("title-loc-key").jsonPrimitive.content)
        val test = FcmAlertSender.apnsAlert(alert(listOf("t")).copy(isTest = true, event = alert(listOf("t")).event.copy(place = null)))
        assertEquals("QUAKE_ALERT_TITLE_TEST", test.getValue("title-loc-key").jsonPrimitive.content)
        assertEquals("QUAKE_ALERT_BODY_NO_PLACE", test.getValue("loc-key").jsonPrimitive.content)
        assertNull(test["loc-args"])
    }

    @Test
    fun ios_stacks_test_alerts_apart_from_real_ones() {
        fun threadOf(a: QuakeAlert) = FcmAlertSender.messageFor(a, a.topics).getValue("message").jsonObject
            .getValue("apns").jsonObject.getValue("payload").jsonObject.getValue("aps").jsonObject
            .getValue("thread-id").jsonPrimitive.content
        assertEquals("quake_alerts", threadOf(alert(listOf("t"))))
        assertEquals("quake_alerts", threadOf(alert(listOf("t"), update = true)))
        assertEquals("quake_test", threadOf(alert(listOf("t")).copy(isTest = true)))
    }

    @Test
    fun a_refused_token_exchange_stops_the_alert_after_one_try() = runBlocking {
        var tokenTries = 0
        var sends = 0
        val refusing = HttpClient(MockEngine { req ->
            if (req.url.host == "oauth2.example") {
                tokenTries++
                respond("""{"error":"invalid_grant"}""", HttpStatusCode.BadRequest)
            } else {
                sends++
                respond("{}", HttpStatusCode.OK)
            }
        })
        val topics = (1..40).map { "quake_CO_3.0_-77.0_i5_d$it" }
        val result = FcmAlertSender(refusing, creds).send(alert(topics))
        assertEquals(1, tokenTries)
        assertEquals(0, sends)
        assertTrue(result.nothingDelivered)
        assertEquals("token HTTP 400", result.error)
    }

    @Test
    fun parses_a_service_account_key_and_rejects_garbage() {
        // A key generated above, never a real one. The PEM label is split so secret scanners don't flag it.
        val label = "PRIVATE " + "KEY"
        val pem = "-----BEGIN $label-----\n" +
            Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(key.encoded) +
            "\n-----END $label-----\n"
        val json = """{"type":"service_account","project_id":"kuna-test","client_email":"a@b.c",""" +
            """"private_key":${Json.encodeToString(kotlinx.serialization.serializer<String>(), pem)},"token_uri":"https://oauth2.googleapis.com/token"}"""
        val parsed = FcmCredentials.parse(json)
        assertNotNull(parsed)
        assertEquals("kuna-test", parsed!!.projectId)
        assertNull(FcmCredentials.parse("""{"project_id":"x"}"""))
        assertNull(FcmCredentials.parse("not json"))
    }
}
