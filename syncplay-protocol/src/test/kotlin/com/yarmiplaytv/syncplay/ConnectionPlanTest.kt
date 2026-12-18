package com.yarmiplaytv.syncplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectionPlanTest {
    @Test
    fun `known LAN addresses start immediately and the public name waits`() {
        val plan = planConnection(
            host = "myname.duckdns.org",
            port = 8999,
            useTls = true,
            lanAddresses = listOf("192.168.1.20:8999", "10.0.0.9:8999"),
            localAddresses = emptySet(),
        )
        assertEquals(DialPlan("myname.duckdns.org", 8999, SyncplayClient.LAN_HEAD_START_MS, atHome = false), plan.first())
        assertEquals(
            listOf(
                DialPlan("192.168.1.20", 8999, 0, atHome = true),
                DialPlan("10.0.0.9", 8999, 0, atHome = true),
            ),
            plan.drop(1),
        )
        assertTrue(plan.drop(1).all { it.delayMs == 0L })
    }

    @Test
    fun `loopback is added when a LAN address is on this machine`() {
        val plan = planConnection(
            host = "myname.duckdns.org",
            port = 8999,
            useTls = true,
            lanAddresses = listOf("192.168.1.20:8999"),
            localAddresses = setOf("192.168.1.20"),
        )
        assertEquals(DialPlan("127.0.0.1", 8999, 0, atHome = true), plan[1])
        assertEquals(DialPlan("192.168.1.20", 8999, 0, atHome = true), plan[2])
        assertTrue(plan.first().delayMs == SyncplayClient.LAN_HEAD_START_MS)
    }

    @Test
    fun `loopback is not added for someone else's LAN address`() {
        val plan = planConnection(
            host = "myname.duckdns.org",
            port = 8999,
            useTls = true,
            lanAddresses = listOf("192.168.1.20:8999"),
            localAddresses = setOf("10.1.1.5"),
        )
        assertFalse(plan.any { it.dial == "127.0.0.1" })
    }

    @Test
    fun `a typed address with no saved LAN routes starts at once`() {
        val plan = planConnection("myname.duckdns.org", 8999, useTls = true, lanAddresses = emptyList(), localAddresses = emptySet())
        assertEquals(listOf(DialPlan("myname.duckdns.org", 8999, 0, atHome = false)), plan)
    }

    @Test
    fun `a typed IP is not delayed behind its own LAN list`() {
        val plan = planConnection(
            host = "192.168.1.20",
            port = 8999,
            useTls = true,
            lanAddresses = listOf("192.168.1.20:8999", "10.0.0.4:8999"),
            localAddresses = setOf("192.168.1.20"),
        )
        assertEquals(0L, plan.first().delayMs)
        assertEquals("192.168.1.20", plan.first().dial)
        assertTrue(plan.any { it.dial == "127.0.0.1" && it.delayMs == 0L })
        assertFalse(plan.drop(1).any { it.dial == "192.168.1.20" })
    }

    @Test
    fun `plain text does not try LAN or loopback`() {
        val plan = planConnection(
            host = "myname.duckdns.org",
            port = 8999,
            useTls = false,
            lanAddresses = listOf("192.168.1.20:8999"),
            localAddresses = setOf("192.168.1.20"),
        )
        assertEquals(listOf(DialPlan("myname.duckdns.org", 8999, 0, atHome = false)), plan)
    }
}
