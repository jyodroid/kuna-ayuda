package com.jyodroid.kunasismoayuda.server.ai

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/**
 * The billed / not-billed classification the spend cap relies on (`ResourceBoardService.entryFor` keeps a
 * reserved unit unless the failure is provably unbilled). A refactor that, say, catches IOException before
 * the timeout would silently reopen the "billed but not counted" hole — these pin each branch.
 */
class AnthropicClientTest {

    private val kinds = setOf("REQUEST", "OFFER")
    private val types = setOf("WATER", "OTHER")
    private val jsonHeaders = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())

    private fun client(
        requestTimeoutMillis: Long = 10_000,
        callTimeoutMillis: Long = AnthropicClient.REQUEST_TIMEOUT_MILLIS,
        handler: suspend () -> Pair<String, HttpStatusCode>,
    ): AnthropicClient {
        val engine = MockEngine { _ ->
            val (body, status) = handler()
            respond(body, status, jsonHeaders)
        }
        val http = HttpClient(engine) {
            install(ContentNegotiation) { json() }
            install(HttpTimeout) { this.requestTimeoutMillis = requestTimeoutMillis }
        }
        return AnthropicClient(http, apiKey = "test-key", requestTimeoutMillis = callTimeoutMillis)
    }

    private fun ok(body: String) = client { body to HttpStatusCode.OK }

    private val validPost = """{"kind":"REQUEST","resourceType":"WATER","region":"Cali","description":"agua",""" +
        """"contactPhone":"","contactName":"","collectionPoints":[],"riskFlags":[]}"""

    private fun message(stopReason: String, text: String = validPost) =
        """{"stop_reason":"$stopReason","content":[{"type":"thinking","thinking":"…"},""" +
            """{"type":"text","text":${kotlinx.serialization.json.JsonPrimitive(text)}}]}"""

    @Test
    fun a_normal_answer_is_parsed_after_thinking_blocks() = runBlocking {
        assertEquals("Cali", ok(message("end_turn")).classify("x", kinds, types).region)
    }

    @Test
    fun max_tokens_is_a_billed_truncation() {
        val e = assertThrows<AnthropicTruncatedException> { runBlocking { ok(message("max_tokens")).classify("x", kinds, types) } }
        assert(e is BilledAnthropicFailure)
    }

    @Test
    fun refusal_is_billed() {
        assertThrows<AnthropicRefusalException> { runBlocking { ok(message("refusal")).classify("x", kinds, types) } }
    }

    @Test
    fun garbage_body_missing_text_and_schema_mismatch_are_billed_malformed() {
        listOf(
            "not json",
            """{"stop_reason":"end_turn","content":[{"type":"thinking"}]}""",
            message("end_turn", """{"kind":"REQUEST"}"""),
            """{"stop_reason":{"odd":true},"content":"not-an-array"}""",
        ).forEach { body ->
            assertThrows<AnthropicMalformedResponseException>(body) { runBlocking { ok(body).classify("x", kinds, types) } }
        }
    }

    @Test
    fun a_non_2xx_is_unbilled_and_does_not_echo_the_raw_body() {
        val body = """{"type":"error","error":{"type":"authentication_error","message":"invalid x-api-key req_123"}}"""
        val e = assertThrows<AnthropicCallException> {
            runBlocking { client { body to HttpStatusCode.Unauthorized }.classify("x", kinds, types) }
        }
        assertEquals("Anthropic API 401 authentication_error", e.message)
        assertFalse((e as Any) is BilledAnthropicFailure)
    }

    @Test
    fun out_of_credits_is_the_billing_exception() {
        val body = """{"type":"error","error":{"type":"invalid_request_error","message":"Your credit balance is too low"}}"""
        assertThrows<AnthropicBillingException> {
            runBlocking { client { body to HttpStatusCode.BadRequest }.classify("x", kinds, types) }
        }
    }

    @Test
    fun the_per_call_timeout_overrides_the_shared_clients_and_maps_to_billed_timeout() {
        // The shared client allows 50 ms; the call's own 60 s budget must win, so a 200 ms answer succeeds…
        val slowButFine = client(requestTimeoutMillis = 50) { delay(200); message("end_turn") to HttpStatusCode.OK }
        assertEquals("Cali", runBlocking { slowButFine.classify("x", kinds, types) }.region)
    }

    @Test
    fun a_request_timeout_is_a_billed_timeout() {
        val e = assertThrows<AnthropicTimeoutException> {
            runBlocking {
                val c = client(callTimeoutMillis = 100) { delay(2_000); "" to HttpStatusCode.OK }
                c.classify("x", kinds, types)
            }
        }
        assert(e is BilledAnthropicFailure)
    }
}
