package com.jyodroid.kunasismoayuda.server.upstream

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class UsgsIdsTest {
    @Test
    fun usgs_ids_parse_to_a_set() {
        assertEquals(setOf("us7000abcd", "pt26123000"), parseIds(",us7000abcd,pt26123000,"))
        assertEquals(emptySet<String>(), parseIds(null))
        assertEquals(emptySet<String>(), parseIds(",,"))
    }
}
