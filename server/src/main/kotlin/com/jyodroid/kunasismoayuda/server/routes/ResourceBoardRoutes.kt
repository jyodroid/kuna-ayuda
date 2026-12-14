package com.jyodroid.kunasismoayuda.server.routes

import com.jyodroid.kunasismoayuda.server.ai.AnthropicBillingException
import com.jyodroid.kunasismoayuda.server.ai.AnthropicCallException
import com.jyodroid.kunasismoayuda.server.ai.AnthropicMalformedResponseException
import com.jyodroid.kunasismoayuda.server.ai.AnthropicTimeoutException
import com.jyodroid.kunasismoayuda.server.ai.AnthropicTruncatedException
import com.jyodroid.kunasismoayuda.server.ai.AnthropicMissingKeyException
import com.jyodroid.kunasismoayuda.server.ai.AnthropicRefusalException
import com.jyodroid.kunasismoayuda.server.config.BoardRateLimit
import com.jyodroid.kunasismoayuda.server.error.ErrorCode
import com.jyodroid.kunasismoayuda.server.error.appError
import com.jyodroid.kunasismoayuda.server.services.UsageLimitReachedException
import com.jyodroid.kunasismoayuda.server.routes.dto.ClassifyRequest
import com.jyodroid.kunasismoayuda.server.routes.dto.ConfirmClassifyRequest
import com.jyodroid.kunasismoayuda.server.routes.dto.ConfirmRefRequest
import com.jyodroid.kunasismoayuda.server.routes.dto.ResolveRequest
import com.jyodroid.kunasismoayuda.server.routes.dto.ResourcePostRequest
import com.jyodroid.kunasismoayuda.server.services.AuditService
import com.jyodroid.kunasismoayuda.server.services.ClassifyExpiredException
import com.jyodroid.kunasismoayuda.server.services.ResolveOutcome
import com.jyodroid.kunasismoayuda.server.services.ResourceBoardService
import com.jyodroid.kunasismoayuda.server.services.UnclassifiableTextException
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.PartData
import io.ktor.http.content.forEachPart
import io.ktor.server.auth.authenticate
import io.ktor.server.plugins.ratelimit.rateLimit
import io.ktor.server.request.receive
import io.ktor.server.request.receiveMultipart
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.RoutingContext
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import io.ktor.utils.io.readRemaining
import kotlinx.io.readByteArray

/**
 * Peer mutual-aid board. Reading and posting are public (that's the point — anyone can ask or
 * offer). Guardrails: server-side validation + a rate limit on posting; administrators can close
 * abusive entries. `POST /classify` turns a pasted social-media post into a **PENDING** entry
 * (Claude-classified) that an admin reviews before it goes live — see the admin routes below.
 */
fun Route.resourceBoardRoutes(service: ResourceBoardService, audit: AuditService) = route("/api/board") {
    get {
        val kind = call.request.queryParameters["kind"]?.uppercase()
        val region = call.request.queryParameters["region"]
        val type = call.request.queryParameters["type"]?.uppercase()
        val country = call.request.queryParameters["country"] ?: "CO"
        call.respond(service.list(kind, region, type, country))
    }

    rateLimit(BoardRateLimit) {
        post {
            val request = call.receive<ResourcePostRequest>()
            validate(request)
            call.respond(HttpStatusCode.Created, service.create(request))
        }

        // Step 1 — preview: classify the paste and show it BACK to the poster to review. Nothing is
        // persisted; the poster confirms below before it reaches a moderator.
        post("/classify") {
            val req = call.receive<ClassifyRequest>()
            val text = req.text.trim()
            validateClassifyText(text, service.classifyEnabled)
            val preview = classifyGuarded { service.classifyPreview(text, req.country, req.kind) }
            call.respond(preview)
        }

        // Step 2 — confirm: the poster approved the preview; queue a PENDING entry for moderation. The
        // classify work is served from cache (see the preview above), so this makes no new paid call.
        post("/classify/confirm") {
            val req = call.receive<ClassifyRequest>()
            val text = req.text.trim()
            validateClassifyText(text, service.classifyEnabled)
            val created = classifyGuarded { service.classifyAndQueue(text, req.country, req.kind) }
            call.respond(HttpStatusCode.Created, created)
        }

        // Image intake — classify a SCREENSHOT/photo via vision (Instagram blocks copying text). Returns
        // a preview with a `cacheRef`; the poster confirms via /classify/confirm-ref (no image re-upload).
        post("/classify/image") {
            if (!service.classifyEnabled) {
                throw appError(
                    ErrorCode.UPSTREAM_UNAVAILABLE,
                    "AI classification is not configured (set ANTHROPIC_KUNA_API_KEY)",
                    HttpStatusCode.ServiceUnavailable,
                )
            }
            val (bytes, mime) = readImagePart()
            val country = call.request.queryParameters["country"] ?: "CO"
            val kind = call.request.queryParameters["kind"]
            val preview = classifyGuarded { service.classifyImagePreview(bytes, mime, country, kind) }
            call.respond(preview)
        }

        // Image intake step 2 — confirm the previewed classify by its cacheRef (served from cache).
        post("/classify/confirm-ref") {
            val req = call.receive<ConfirmRefRequest>()
            if (req.cacheRef.isBlank()) {
                throw appError(ErrorCode.VALIDATION, "cacheRef is required", HttpStatusCode.BadRequest)
            }
            val created = classifyGuarded { service.confirmFromCache(req.cacheRef, req.country, req.kind) }
            call.respond(HttpStatusCode.Created, created)
        }

        // Step 2 (edited) — the poster corrected the preview's core fields and confirms. The moderation
        // signals + collection points come from the cache (see confirmEdited); no new paid call.
        post("/classify/confirm-edit") {
            val req = call.receive<ConfirmClassifyRequest>()
            validateConfirmEdit(req)
            val created = classifyGuarded { service.confirmEdited(req) }
            call.respond(HttpStatusCode.Created, created)
        }

        // Device-gated resolve (#4): the creating device closes its own post by presenting the
        // owner_secret it received at creation. No auth — the secret IS the identity.
        post("/{id}/resolve") {
            val id = call.parameters["id"]?.toIntOrNull()
                ?: throw appError(ErrorCode.VALIDATION, "Post id must be an integer", HttpStatusCode.BadRequest)
            val secret = call.receive<ResolveRequest>().secret
            if (secret.isBlank()) {
                throw appError(ErrorCode.VALIDATION, "secret is required", HttpStatusCode.BadRequest)
            }
            when (service.resolveByOwner(id, secret)) {
                ResolveOutcome.RESOLVED -> call.respond(HttpStatusCode.NoContent)
                ResolveOutcome.NOT_FOUND -> throw appError(ErrorCode.NOT_FOUND, "Post $id not found", HttpStatusCode.NotFound)
                ResolveOutcome.FORBIDDEN -> throw appError(ErrorCode.FORBIDDEN, "Not the owner of this post", HttpStatusCode.Forbidden)
            }
        }
    }

    authenticate {
        // Admin moderation queue for classified (PENDING) posts.
        get("/pending") {
            requireAdmin()
            call.respond(service.listPending(call.request.queryParameters["country"]))
        }

        // Published (ACTIVE) posts — lets a moderator find and delete an abusive live post (DELETE below).
        get("/active") {
            requireAdmin()
            call.respond(service.listActivePosts(call.request.queryParameters["country"]))
        }

        post("/{id}/approve") {
            requireAdmin()
            val id = call.parameters["id"]?.toIntOrNull()
                ?: throw appError(ErrorCode.VALIDATION, "Post id must be an integer", HttpStatusCode.BadRequest)
            val before = service.find(id)
            service.approve(id)
            before?.let { audit.boardApproved(actor(), it) }
            call.respond(HttpStatusCode.NoContent)
        }

        delete("/{id}") {
            requireAdmin()
            val id = call.parameters["id"]?.toIntOrNull()
                ?: throw appError(ErrorCode.VALIDATION, "Post id must be an integer", HttpStatusCode.BadRequest)
            val before = service.find(id)
            service.close(id)
            before?.let { audit.boardRejected(actor(), it) }
            call.respond(HttpStatusCode.NoContent)
        }
    }
}

/** Shared input checks for both classify steps (preview + confirm). */
private fun validateClassifyText(text: String, classifyEnabled: Boolean) {
    if (text.isBlank()) {
        throw appError(ErrorCode.VALIDATION, "text is required", HttpStatusCode.BadRequest)
    }
    if (text.length > 2000) {
        throw appError(ErrorCode.VALIDATION, "text is too long (max 2000)", HttpStatusCode.BadRequest)
    }
    if (!classifyEnabled) {
        throw appError(
            ErrorCode.UPSTREAM_UNAVAILABLE,
            "AI classification is not configured (set ANTHROPIC_KUNA_API_KEY)",
            HttpStatusCode.ServiceUnavailable,
        )
    }
}

/** Reads a single image part from a multipart request (allowlisted type, ≤3 MB). Returns (bytes, mime). */
private suspend fun RoutingContext.readImagePart(): Pair<ByteArray, String> {
    var bytes: ByteArray? = null
    var contentType: String? = null
    call.receiveMultipart().forEachPart { part ->
        if (part is PartData.FileItem && bytes == null) {
            contentType = part.contentType?.let { "${it.contentType}/${it.contentSubtype}" }
            bytes = part.provider().readRemaining().readByteArray()
        }
        part.dispose()
    }
    val data = bytes ?: throw appError(ErrorCode.VALIDATION, "No image file provided", HttpStatusCode.BadRequest)
    val type = contentType?.lowercase()
    if (type == null || type !in ALLOWED_IMAGE_TYPES) {
        throw appError(ErrorCode.VALIDATION, "Unsupported image type (use JPEG/PNG/WebP)", HttpStatusCode.BadRequest)
    }
    if (data.size > MAX_IMAGE_BYTES) {
        throw appError(ErrorCode.VALIDATION, "Image too large (max 3 MB)", HttpStatusCode.PayloadTooLarge)
    }
    return data to type
}

private const val MAX_IMAGE_BYTES = 3 * 1024 * 1024 // 3 MB
private val ALLOWED_IMAGE_TYPES = setOf("image/jpeg", "image/png", "image/webp")

private val classifyLog = org.slf4j.LoggerFactory.getLogger("com.jyodroid.kunasismoayuda.server.routes.Classify")

/** Runs a classify call and maps the service/AI failures to clean HTTP errors (shared by all steps). */
private suspend fun <T> classifyGuarded(block: suspend () -> T): T = try {
    block()
} catch (e: UnclassifiableTextException) {
    throw appError(
        ErrorCode.VALIDATION,
        "We couldn't read a post there. Paste the post's TEXT (its words), or upload a clearer screenshot of it — not just a link.",
        HttpStatusCode.UnprocessableEntity,
    )
} catch (e: ClassifyExpiredException) {
    throw appError(
        ErrorCode.VALIDATION,
        "That analysis expired. Please analyze the post again before sending it.",
        HttpStatusCode.UnprocessableEntity,
    )
} catch (e: UsageLimitReachedException) {
    throw appError(
        ErrorCode.RATE_LIMITED,
        "Monthly AI classification limit reached. Please try again next month.",
        HttpStatusCode.TooManyRequests,
    )
} catch (e: AnthropicMissingKeyException) {
    throw appError(ErrorCode.UPSTREAM_UNAVAILABLE, e.message ?: "AI unavailable", HttpStatusCode.ServiceUnavailable)
} catch (e: AnthropicBillingException) {
    // Expected operational gap (account out of credits) — clean 503, no leaked billing text, and a
    // one-line WARN in the log rather than an alarming ERROR stack.
    throw appError(
        ErrorCode.UPSTREAM_UNAVAILABLE,
        "AI classification is temporarily unavailable. Please try again later.",
        HttpStatusCode.ServiceUnavailable,
        expected = true,
    )
} catch (e: AnthropicRefusalException) {
    throw appError(ErrorCode.VALIDATION, "Could not classify this text", HttpStatusCode.UnprocessableEntity)
} catch (e: AnthropicTruncatedException) {
    // Retrying the same text truncates again, so it's the input, not an outage.
    throw appError(
        ErrorCode.VALIDATION,
        "That post is too long to analyze. Paste a shorter part of it (the request or offer itself).",
        HttpStatusCode.UnprocessableEntity,
    )
} catch (e: AnthropicTimeoutException) {
    throw appError(
        ErrorCode.UPSTREAM_UNAVAILABLE,
        "The analysis took too long. Please try again in a moment.",
        HttpStatusCode.ServiceUnavailable,
        expected = true,
    )
} catch (e: AnthropicMalformedResponseException) {
    throw appError(ErrorCode.UPSTREAM_UNAVAILABLE, "AI classification returned an unreadable answer", HttpStatusCode.BadGateway)
} catch (e: AnthropicCallException) {
    // Fixed text for the caller; e.message (status + error type only) stays in the server log.
    classifyLog.warn("Anthropic call failed: ${e.message}")
    throw appError(
        ErrorCode.UPSTREAM_UNAVAILABLE,
        "AI classification is temporarily unavailable. Please try again later.",
        HttpStatusCode.BadGateway,
    )
}

/** Validates an edited-preview confirm (poster-corrected content) before it's queued for moderation. */
private fun validateConfirmEdit(req: ConfirmClassifyRequest) {
    fun bad(message: String): Nothing =
        throw appError(ErrorCode.VALIDATION, message, HttpStatusCode.BadRequest)

    if (req.cacheRef.isBlank()) bad("cacheRef is required")
    if (req.kind.uppercase() !in ResourceBoardService.KINDS) bad("kind must be REQUEST or OFFER")
    if (req.resourceType.uppercase() !in ResourceBoardService.TYPES) bad("Unknown resourceType")
    if (req.region.isBlank()) bad("region is required")
    if (req.description.length > 500) bad("description is too long (max 500)")
    if ((req.contactPhone?.trim()?.length ?: 0) > 40) bad("contactPhone is too long")
}

private fun validate(request: ResourcePostRequest) {
    fun bad(message: String): Nothing =
        throw appError(ErrorCode.VALIDATION, message, HttpStatusCode.BadRequest)

    if (request.kind.uppercase() !in ResourceBoardService.KINDS) bad("kind must be REQUEST or OFFER")
    if (request.resourceType.uppercase() !in ResourceBoardService.TYPES) bad("Unknown resourceType")
    if (request.region.isBlank()) bad("region is required")
    if (request.description.length > 500) bad("description is too long (max 500)")
    // Contact is optional (opt-in, #3). Validate only what was provided.
    val phone = request.contactPhone?.trim().orEmpty()
    if (phone.length > 40) bad("contactPhone is too long")
    val email = request.contactEmail?.trim().orEmpty()
    if (email.isNotEmpty() && (email.length > 160 || !email.contains('@') || !email.contains('.'))) {
        bad("contactEmail is invalid")
    }
}
