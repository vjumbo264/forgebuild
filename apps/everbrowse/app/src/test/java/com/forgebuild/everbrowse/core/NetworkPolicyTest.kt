package com.forgebuild.everbrowse.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkPolicyTest {
    @Test fun startsOfflineBeforeAnyNetworkAppears() {
        val policy = NetworkPolicy(dropGraceMs = 3_000L)
        assertFalse(policy.isOnline(0L))
        assertEquals(NetworkPolicy.State.OFFLINE, policy.state(0L))
        assertNull(policy.nextCheckDelayMs(0L))
    }

    @Test fun slowUnvalidatedNetworkCountsAsOnline() {
        val policy = NetworkPolicy(dropGraceMs = 3_000L)
        assertEquals(true, policy.update("cell", usable = true, validated = false, nowMs = 1_000L))
        assertTrue(policy.isOnline(1_000L))
        assertEquals(NetworkPolicy.State.SLOW, policy.state(1_000L))
        // Still online long after grace window because the network itself is still present.
        assertTrue(policy.isOnline(60_000L))
        assertEquals(NetworkPolicy.State.SLOW, policy.state(60_000L))
        // Validation arriving later upgrades state without flapping online -> offline -> online.
        assertNull(policy.update("cell", usable = true, validated = true, nowMs = 65_000L))
        assertEquals(NetworkPolicy.State.ONLINE, policy.state(65_000L))
    }

    @Test fun briefDropDuringHandoverDoesNotFlipOffline() {
        val policy = NetworkPolicy(dropGraceMs = 3_000L)
        assertEquals(true, policy.update("wifi", usable = true, validated = true, nowMs = 0L))
        // Last network drops at t=10s: stays online during grace window.
        assertNull(policy.remove("wifi", nowMs = 10_000L))
        assertTrue(policy.isOnline(12_500L))
        assertEquals(NetworkPolicy.State.SLOW, policy.state(12_500L))
        assertEquals(500L, policy.nextCheckDelayMs(12_500L))
        // Mobile comes up before grace expires: no offline event emitted.
        assertNull(policy.update("cell", usable = true, validated = false, nowMs = 12_800L))
        assertNull(policy.nextCheckDelayMs(12_800L))
        assertTrue(policy.isOnline(20_000L))
    }

    @Test fun sustainedLossFlipsOfflineAfterGraceAndRecoversImmediately() {
        val policy = NetworkPolicy(dropGraceMs = 3_000L)
        assertEquals(true, policy.update("wifi", usable = true, validated = true, nowMs = 0L))
        assertNull(policy.remove("wifi", nowMs = 5_000L))
        assertNull(policy.poll(7_999L))
        assertEquals(false, policy.poll(8_000L))
        assertFalse(policy.isOnline(8_000L))
        assertEquals(NetworkPolicy.State.OFFLINE, policy.state(8_000L))
        // Subsequent polls do not repeat offline.
        assertNull(policy.poll(15_000L))
        // Recovery is immediate with zero delay.
        assertEquals(true, policy.update("wifi", usable = true, validated = false, nowMs = 20_000L))
        assertTrue(policy.isOnline(20_000L))
    }

    @Test fun losingOneOfTwoNetworksStaysOnline() {
        val policy = NetworkPolicy(dropGraceMs = 3_000L)
        assertEquals(true, policy.update("wifi", usable = true, validated = true, nowMs = 0L))
        assertNull(policy.update("cell", usable = true, validated = false, nowMs = 100L))
        assertNull(policy.remove("wifi", nowMs = 200L))
        assertTrue(policy.isOnline(50_000L))
        assertEquals(NetworkPolicy.State.SLOW, policy.state(50_000L))
    }

    @Test fun suspendedNetworkIsNotUsable() {
        val policy = NetworkPolicy(dropGraceMs = 3_000L)
        assertEquals(true, policy.update("cell", usable = true, validated = true, nowMs = 0L))
        assertNull(policy.update("cell", usable = false, validated = false, nowMs = 1_000L))
        assertTrue(policy.isOnline(3_999L))
        assertEquals(false, policy.poll(4_000L))
    }
}
