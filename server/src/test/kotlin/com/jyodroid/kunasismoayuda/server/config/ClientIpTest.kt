package com.jyodroid.kunasismoayuda.server.config

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ClientIpTest {

    @Test
    fun takes_the_hop_heroku_appended_not_the_client_supplied_one() {
        // The client forged "1.1.1.1"; Heroku's router appended the real address.
        assertEquals("203.0.113.9", forwardedClientIp(listOf("1.1.1.1, 203.0.113.9"), hops = 1))
    }

    @Test
    fun joins_every_header_line_so_a_second_line_cannot_hide_the_real_hop() {
        // Ktor's own plugin reads only the FIRST line; a client sending two lines must not pick the key.
        assertEquals("203.0.113.9", forwardedClientIp(listOf("6.6.6.6", "7.7.7.7, 203.0.113.9"), hops = 1))
    }

    @Test
    fun a_cdn_in_front_means_two_trusted_hops() {
        assertEquals("203.0.113.9", forwardedClientIp(listOf("1.1.1.1, 203.0.113.9, 198.51.100.7"), hops = 2))
    }

    @Test
    fun zero_hops_means_no_proxy_so_the_header_is_ignored() {
        assertNull(forwardedClientIp(listOf("1.1.1.1, 203.0.113.9"), hops = 0))
    }

    @Test
    fun proxy_hops_setting_parses_strictly() {
        assertEquals(1, parseProxyHops(null))
        assertEquals(1, parseProxyHops(" "))
        assertEquals(0, parseProxyHops("0"))
        assertEquals(2, parseProxyHops(" 2 "))
        assertEquals(1, parseProxyHops("-1"))
        assertEquals(1, parseProxyHops("two"))
    }

    @Test
    fun no_header_or_too_few_hops_falls_back_to_the_socket_peer() {
        assertNull(forwardedClientIp(emptyList(), hops = 1))
        assertNull(forwardedClientIp(listOf(" , "), hops = 1))
        assertNull(forwardedClientIp(listOf("203.0.113.9"), hops = 2))
    }
}
