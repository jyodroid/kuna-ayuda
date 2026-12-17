package com.jyodroid.kunasismoayuda.server.error

import io.ktor.http.HttpStatusCode
import io.ktor.server.plugins.BadRequestException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ErrorsTest {

    @Test
    fun an_unexpected_exception_never_shows_its_message_to_the_caller() {
        val ex = IllegalStateException("relation \"admin_users\" does not exist at /app/db").toAppException()
        assertEquals(HttpStatusCode.InternalServerError, ex.status)
        assertEquals(GENERIC_MESSAGE, ex.message)
    }

    @Test
    fun a_malformed_body_is_a_400_without_the_parser_text() {
        val ex = BadRequestException("Failed to convert request body: Unexpected JSON token at offset 3").toAppException()
        assertEquals(HttpStatusCode.BadRequest, ex.status)
        assertEquals("Malformed request", ex.message)
    }

    @Test
    fun an_app_exception_keeps_its_own_message() {
        val ex = appError(ErrorCode.VALIDATION, "region is required", HttpStatusCode.BadRequest).toAppException()
        assertEquals("region is required", ex.message)
    }
}
