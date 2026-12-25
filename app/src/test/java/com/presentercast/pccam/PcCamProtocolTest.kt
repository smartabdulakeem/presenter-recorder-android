package com.presentercast.pccam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PcCamProtocolTest {

    @Test
    fun parsesHotspotAndLanHttpsUrlToNativeWssEndpoint() {
        val token = "3C7A1F2B9E0D4A8C6B5E1234567890AB"
        val res = PcCamProtocol.parsePairingUrl("https://10.202.138.235:64156/cam?token=$token")
        assertTrue(res.isSuccess)
        val ep = res.getOrThrow()
        assertEquals("10.202.138.235", ep.host)
        assertEquals(64156, ep.port)
        assertEquals(token, ep.token)
        assertTrue(ep.useTls)
        assertFalse(ep.isUsbLocalhost)
        assertEquals("wss://10.202.138.235:64156/ws-native?token=$token", ep.wsNativeUrl)
    }

    @Test
    fun parsesUsbLoopbackHttpUrlToNativeWsEndpoint() {
        val token = "aabbccddeeff00112233445566778899"
        val res = PcCamProtocol.parsePairingUrl("http://127.0.0.1:54321/cam?token=$token")
        assertTrue(res.isSuccess)
        val ep = res.getOrThrow()
        assertEquals("127.0.0.1", ep.host)
        assertEquals(54321, ep.port)
        assertEquals(token.uppercase(), ep.token)
        assertFalse(ep.useTls)
        assertTrue(ep.isUsbLocalhost)
        assertEquals("ws://127.0.0.1:54321/ws-native?token=${token.uppercase()}", ep.wsNativeUrl)
    }

    @Test
    fun rejectsPublicHostsAndPlaintextLanAndInvalidTokens() {
        val token = "0123456789ABCDEF0123456789ABCDEF"
        assertTrue(PcCamProtocol.parsePairingUrl("https://8.8.8.8:64156/cam?token=$token").isFailure)
        assertTrue(PcCamProtocol.parsePairingUrl("https://evil.example.com:443/cam?token=$token").isFailure)
        assertTrue(PcCamProtocol.parsePairingUrl("http://192.168.1.42:64156/cam?token=$token").isFailure)
        assertTrue(PcCamProtocol.parsePairingUrl("https://192.168.1.42:64156/cam?token=SHORT").isFailure)
        assertTrue(PcCamProtocol.parsePairingUrl("https://192.168.1.42:64156/cam").isFailure)
        assertTrue(PcCamProtocol.isPrivateLanOrLoopback("192.168.1.10"))
        assertTrue(PcCamProtocol.isPrivateLanOrLoopback("172.16.0.5"))
        assertTrue(PcCamProtocol.isPrivateLanOrLoopback("10.0.0.1"))
        assertFalse(PcCamProtocol.isPrivateLanOrLoopback("172.32.0.1"))
        assertFalse(PcCamProtocol.isPrivateLanOrLoopback("1.1.1.1"))
    }
}
