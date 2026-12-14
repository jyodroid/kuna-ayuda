package com.jyodroid.kunasismoayuda.server.ai

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.timeout
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import com.jyodroid.kunasismoayuda.server.domain.models.CollectionPoint
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import java.io.IOException
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** A board post extracted from free text OR a screenshot by the model (schema-constrained). */
@Serializable
data class ClassifiedPost(
    val kind: String,          // REQUEST | OFFER
    val resourceType: String,  // WATER | FOOD | MEDICINE | SHELTER | HYGIENE | OTHER
    val region: String,
    val description: String,
    val contactPhone: String,
    val contactName: String,
    val collectionPoints: List<CollectionPoint> = emptyList(),
    // Moderator-facing caution flags (never auto-reject): ASKS_FOR_MONEY | UNVERIFIED_CLAIM | NO_SOURCE.
    val riskFlags: List<String> = emptyList(),
)

/** A base64-encoded image + its MIME type, for the vision (screenshot) classify path. */
data class ImageInput(val base64: String, val mediaType: String)

class AnthropicMissingKeyException : RuntimeException("ANTHROPIC_KUNA_API_KEY is not configured")

/**
 * A failure that happened AFTER Anthropic accepted (and therefore billed) the call — or, for a timeout,
 * one it most likely billed. The spend cap records these too, otherwise a post crafted to be refused or
 * truncated could be replayed forever without ever moving `ANTHROPIC_MONTHLY_LIMIT`.
 */
sealed interface BilledAnthropicFailure

class AnthropicRefusalException : RuntimeException("The model declined to classify this text"), BilledAnthropicFailure

/** The answer hit `max_tokens` — retrying the same text truncates again, so it's a 422, not a 5xx. */
class AnthropicTruncatedException : RuntimeException("Anthropic response truncated at max_tokens"), BilledAnthropicFailure

/** A 2xx whose body had no usable JSON (no text block / doesn't match the schema). */
class AnthropicMalformedResponseException(message: String) : RuntimeException(message), BilledAnthropicFailure

/** No answer within [AnthropicClient.REQUEST_TIMEOUT_MILLIS]; counted as billed to stay on the safe side. */
class AnthropicTimeoutException : RuntimeException("Anthropic call timed out"), BilledAnthropicFailure

/** Non-2xx from Anthropic or a transport failure — not billed. */
class AnthropicCallException(message: String) : RuntimeException(message)

/** The Anthropic account has no available credits (400 billing error) — not a bug, an operational gap. */
class AnthropicBillingException : RuntimeException("Anthropic account has no available credits")

/**
 * Minimal Anthropic Messages API client using the project's Ktor HTTP client (the server already
 * standardizes on Ktor + kotlinx.serialization for outbound calls, so we don't pull in a second
 * HTTP/JSON stack). Uses **structured outputs** (`output_config.format` json_schema) so the model
 * returns a JSON object matching [ClassifiedPost] exactly. Default model: claude-haiku-5-5 (cheapest
 * current model with structured outputs + vision; override with `ANTHROPIC_MODEL`).
 */
class AnthropicClient(
    private val http: HttpClient,
    private val apiKey: String?,
    private val model: String = DEFAULT_MODEL,
    /** This call's own request budget (overrides the shared client's 10 s); a parameter for tests. */
    private val requestTimeoutMillis: Long = REQUEST_TIMEOUT_MILLIS,
) {
    private val json = Json { ignoreUnknownKeys = true }

    /** True when an API key is present; the route uses this to return a clean 503 instead of failing. */
    val isConfigured: Boolean get() = !apiKey.isNullOrBlank()

    /** Classify a pasted post's TEXT. */
    suspend fun classify(text: String, kinds: Set<String>, types: Set<String>): ClassifiedPost =
        call(promptText = prompt(text), image = null, kinds = kinds, types = types)

    /** Classify a SCREENSHOT/photo of a post (vision) — reads the text in the image, then extracts. */
    suspend fun classifyImage(image: ImageInput, kinds: Set<String>, types: Set<String>): ClassifiedPost =
        call(promptText = imagePrompt(), image = image, kinds = kinds, types = types)

    private suspend fun call(promptText: String, image: ImageInput?, kinds: Set<String>, types: Set<String>): ClassifiedPost {
        if (apiKey.isNullOrBlank()) throw AnthropicMissingKeyException()

        val requestBody = buildRequest(promptText, image, kinds, types)
        val response: HttpResponse = try {
            http.post(MESSAGES_URL) {
                // The shared client's 10 s cap suits upstream feeds, not a model that thinks before
                // answering (long posts and screenshots) — give this call its own, longer budget.
                timeout { requestTimeoutMillis = this@AnthropicClient.requestTimeoutMillis }
                header("x-api-key", apiKey)
                header("anthropic-version", ANTHROPIC_VERSION)
                contentType(ContentType.Application.Json)
                setBody(requestBody)
            }
        } catch (e: HttpRequestTimeoutException) {
            throw AnthropicTimeoutException()
        } catch (e: IOException) {
            // Class name only: never echo transport internals to callers.
            throw AnthropicCallException("Anthropic API unreachable (${e::class.simpleName})")
        }
        if (!response.status.isSuccess()) {
            val body = response.bodyAsText()
            // Out of credits: Anthropic returns 400 invalid_request_error with a billing message. Our
            // request is well-formed, so treat this as an operational "AI unavailable", not a bad request —
            // and never echo Anthropic's raw billing text to callers.
            val lower = body.lowercase()
            if (response.status.value == 400 && ("credit balance" in lower || "plans & billing" in lower)) {
                throw AnthropicBillingException()
            }
            // Status + Anthropic's error TYPE only (e.g. "529 overloaded_error"): the raw body can carry
            // request ids / config details, and this message reaches logs.
            val errorType = runCatching {
                json.parseToJsonElement(body).jsonObject["error"]?.jsonObject?.get("type")?.jsonPrimitive?.content
            }.getOrNull()
            throw AnthropicCallException("Anthropic API ${response.status.value}${errorType?.let { " $it" } ?: ""}")
        }

        // From here on the call was billed: every failure is a BilledAnthropicFailure.
        val payload = try {
            response.body<JsonObject>()
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            throw AnthropicMalformedResponseException("Unreadable Anthropic response body")
        }
        // Any unexpected shape (a non-primitive stop_reason, content not an array…) is still a billed,
        // malformed answer — never an unmapped 500.
        val (stopReason, jsonText) = try {
            val stop = payload["stop_reason"]?.jsonPrimitive?.content
            val text = payload["content"]?.jsonArray
                ?.firstOrNull { it.jsonObject["type"]?.jsonPrimitive?.content == "text" }
                ?.jsonObject?.get("text")?.jsonPrimitive?.content
            stop to text
        } catch (e: IllegalArgumentException) {
            throw AnthropicMalformedResponseException("Unexpected Anthropic response shape")
        }
        if (stopReason == "refusal") throw AnthropicRefusalException()
        if (stopReason == "max_tokens") throw AnthropicTruncatedException()
        if (jsonText == null) throw AnthropicMalformedResponseException("No text block in Anthropic response")

        return try {
            json.decodeFromString<ClassifiedPost>(jsonText)
        } catch (e: SerializationException) {
            throw AnthropicMalformedResponseException("Anthropic JSON didn't match the schema")
        } catch (e: IllegalArgumentException) {
            throw AnthropicMalformedResponseException("Anthropic JSON didn't match the schema")
        }
    }

    private fun buildRequest(promptText: String, image: ImageInput?, kinds: Set<String>, types: Set<String>): JsonObject = buildJsonObject {
        put("model", model)
        // Haiku 5.5 thinks adaptively by default; the cap must cover that plus the JSON, which keeps
        // lists (orgs, places, phones) instead of over-summarizing.
        put("max_tokens", 4000)
        putJsonObject("output_config") {
            // Simple extraction: low effort keeps thinking (and spend) minimal.
            put("effort", "low")
            putJsonObject("format") {
                put("type", "json_schema")
                put("schema", schema(kinds, types))
            }
        }
        putJsonArray("messages") {
            addJsonObject {
                put("role", "user")
                // Content is always an array of blocks: a text instruction, plus the image when present.
                putJsonArray("content") {
                    addJsonObject {
                        put("type", "text")
                        put("text", promptText)
                    }
                    if (image != null) {
                        addJsonObject {
                            put("type", "image")
                            putJsonObject("source") {
                                put("type", "base64")
                                put("media_type", image.mediaType)
                                put("data", image.base64)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun schema(kinds: Set<String>, types: Set<String>): JsonObject = buildJsonObject {
        put("type", "object")
        put("additionalProperties", false)
        putJsonObject("properties") {
            putJsonObject("kind") {
                put("type", "string")
                putJsonArray("enum") { kinds.forEach { add(it) } }
            }
            putJsonObject("resourceType") {
                put("type", "string")
                putJsonArray("enum") { types.forEach { add(it) } }
            }
            putJsonObject("region") { put("type", "string") }
            putJsonObject("description") { put("type", "string") }
            putJsonObject("contactPhone") { put("type", "string") }
            putJsonObject("contactName") { put("type", "string") }
            putJsonObject("collectionPoints") {
                put("type", "array")
                putJsonObject("items") {
                    put("type", "object")
                    put("additionalProperties", false)
                    putJsonObject("properties") {
                        putJsonObject("name") { put("type", "string") }
                        putJsonObject("address") { put("type", "string") }
                        putJsonObject("hours") { put("type", "string") }
                    }
                    putJsonArray("required") { add("name"); add("address"); add("hours") }
                }
            }
            putJsonObject("riskFlags") {
                put("type", "array")
                putJsonObject("items") {
                    put("type", "string")
                    putJsonArray("enum") { RISK_FLAGS.forEach { add(it) } }
                }
            }
        }
        putJsonArray("required") {
            add("kind"); add("resourceType"); add("region")
            add("description"); add("contactPhone"); add("contactName"); add("collectionPoints"); add("riskFlags")
        }
    }

    private fun prompt(text: String): String = """
        You extract disaster-relief resource requests and offers from social-media posts
        (Instagram, Facebook, WhatsApp, X) about earthquakes. Classify the post below.

        $EXTRACTION_RULES

        Do not invent details. Only extract what is actually in the text.

        Post:
        ${text.trim()}
    """.trimIndent()

    /** Vision prompt: the user submitted a screenshot/photo instead of pasteable text (IG blocks copy). */
    private fun imagePrompt(): String = """
        The attached image is a SCREENSHOT or photo of a social-media post (Instagram, Facebook,
        WhatsApp, X), or a printed/handwritten aid notice, about an earthquake. Read ALL of the text
        visible in the image (perform OCR) and classify it. Use only the text you can actually read in
        the image — if part is unreadable, use what you can and do not guess.

        $EXTRACTION_RULES

        Do not invent details. Only extract what is actually visible in the image.
    """.trimIndent()

    companion object {
        const val MESSAGES_URL = "https://api.anthropic.com/v1/messages"
        const val ANTHROPIC_VERSION = "2023-06-01"
        const val DEFAULT_MODEL = "claude-haiku-5-5"
        // Under Heroku's 30 s router timeout (H12), so a slow answer reaches the caller as OUR JSON 503
        // rather than the router's HTML page. The shared client's 10 s is too short for a thinking model.
        const val REQUEST_TIMEOUT_MILLIS = 25_000L
        val RISK_FLAGS = listOf("ASKS_FOR_MONEY", "UNVERIFIED_CLAIM", "NO_SOURCE")

        /** Shared extraction rules for both the text and the image (vision) prompts. */
        val EXTRACTION_RULES = """
        - kind: REQUEST if the post asks for or solicits help/resources/donations for affected people —
          this INCLUDES "please donate/contribute/share", calls to support victims, and lists of
          channels/organizations to donate to. OFFER only when the POSTER THEMSELVES is providing or
          distributing a resource (e.g. "our shelter is open", "we are handing out food/water", "free
          medical care at X"). When unsure, prefer REQUEST.
        - resourceType: the closest single category. WATER, FOOD, MEDICINE, SHELTER, HYGIENE, or OTHER.
        - region: the main city/municipality/department mentioned, else "".
        - description: a faithful, neutral rewrite of the post in the SAME language, that PRESERVES
          every concrete, actionable detail — organization names, specific places/addresses, collection
          points, phone numbers, links/@handles, dates/hours, and ANY list of items or locations. Keep
          the whole list; never condense specifics into a generic phrase like "a list of organizations".
          Drop only greetings, hashtags spam, and emojis. It may be several sentences or a short list.
        - contactPhone: a SINGLE primary callable phone number, digits only (you may keep a leading "+"
          country code and spaces WITHIN one number). If the post lists SEVERAL numbers, put only the
          FIRST here — never merge two numbers into one string like "1111 2222" — and keep ALL of the
          numbers in `description`. Use "" when no number is present.
        - contactName: a person/organization name if present, else "".
        - collectionPoints: a list of the specific drop-off / collection / distribution points named in the
          post — the places where people bring or pick up the resources. Each item is
          {name, address, hours}: name = the place ("Parroquia San José", "Colegio Central"); address = its
          street/area if given, else ""; hours = opening hours if given, else "". Return [] when none.
          Do NOT invent points, and do NOT treat a general city/region as a collection point.
        - riskFlags: moderator caution flags that apply (a signal only, never a rejection). Use:
          ASKS_FOR_MONEY = asks people to send money / bank transfer / crypto / a personal account (a
          common disaster-scam pattern); UNVERIFIED_CLAIM = states a specific factual claim a moderator
          should verify (e.g. "shelter X is closed", a death toll, "the government is doing Y"); NO_SOURCE
          = no identifiable person, organization, or official source behind the post. Return [] if none.
        """.trimIndent()
    }
}
