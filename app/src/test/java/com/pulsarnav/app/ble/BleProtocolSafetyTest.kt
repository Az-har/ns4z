package com.pulsarnav.app.ble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BleProtocolSafetyTest {

    @Test
    fun normalizeBleName_stripsTrailingNullBytesAndWhitespace() {
        assertEquals("PULSAR1854", BleProtocolSafety.normalizeBleName(" PULSAR1854\u0000\u0000 "))
        assertEquals("", BleProtocolSafety.normalizeBleName(null))
    }

    @Test
    fun fitsSingleAttWrite_blocksOversizedOrDefaultMtuLongWrites() {
        // Default ATT MTU = 23 -> max single-PDU payload = 20 bytes
        assertEquals(20, BleProtocolSafety.maxSingleWritePayload(23))
        assertFalse(BleProtocolSafety.fitsSingleAttWrite(packetSize = 48, negotiatedMtu = 23))
        assertFalse(BleProtocolSafety.fitsSingleAttWrite(packetSize = 89, negotiatedMtu = 23))
        assertFalse(BleProtocolSafety.fitsSingleAttWrite(packetSize = 111, negotiatedMtu = 23))

        // Intermediate MTU = 100 -> fits 89B 0210 (97B max) but blocks 111B 0610
        assertTrue(BleProtocolSafety.fitsSingleAttWrite(packetSize = 89, negotiatedMtu = 100))
        assertFalse(BleProtocolSafety.fitsSingleAttWrite(packetSize = 111, negotiatedMtu = 100))

        // Standard NS400Z TFT (PULSAR1854) negotiated MTU = 247 -> fits all OTC packets in a single ATT Write Request
        assertTrue(BleProtocolSafety.fitsSingleAttWrite(packetSize = 48, negotiatedMtu = 247))
        assertTrue(BleProtocolSafety.fitsSingleAttWrite(packetSize = 89, negotiatedMtu = 247))
        assertTrue(BleProtocolSafety.fitsSingleAttWrite(packetSize = 111, negotiatedMtu = 247))
    }

    @Test
    fun canPollControlCharacteristic_blocksReadAtDefaultMtuToPreventReadBlob() {
        assertFalse(BleProtocolSafety.canPollControlCharacteristic(negotiatedMtu = 23))
        assertTrue(BleProtocolSafety.canPollControlCharacteristic(negotiatedMtu = 247))
    }

    @Test
    fun canActivateLink_blocksTftWithoutSufficientMtuOrSettledBond() {
        // Requires BOND_STATE_BONDED (12): BOND_NONE (10) and BOND_BONDING (11) must both be rejected
        assertFalse(BleProtocolSafety.canActivateLink(negotiatedMtu = 247, bondState = 10))
        assertFalse(BleProtocolSafety.canActivateLink(negotiatedMtu = 23, bondState = BleProtocolSafety.BOND_STATE_BONDED))
        assertFalse(BleProtocolSafety.canActivateLink(negotiatedMtu = 60, bondState = BleProtocolSafety.BOND_STATE_BONDED))
        assertFalse(
            BleProtocolSafety.canActivateLink(
                negotiatedMtu = 247,
                bondState = BleProtocolSafety.BOND_STATE_BONDING
            )
        )
        assertFalse(
            BleProtocolSafety.canActivateLink(
                negotiatedMtu = 247,
                bondState = BleProtocolSafety.BOND_STATE_BONDED,
                bondFailedForSession = true
            )
        )
        assertTrue(BleProtocolSafety.canActivateLink(negotiatedMtu = 247, bondState = BleProtocolSafety.BOND_STATE_BONDED))
    }

    @Test
    fun supportsMediaInfoWrites_requiresMtu114OrHigher() {
        assertFalse(BleProtocolSafety.supportsMediaInfoWrites(92))
        assertFalse(BleProtocolSafety.supportsMediaInfoWrites(113))
        assertTrue(BleProtocolSafety.supportsMediaInfoWrites(114))
        assertTrue(BleProtocolSafety.supportsMediaInfoWrites(247))
    }

    @Test
    fun supportsFavRecentAndPlaylistWrites_enforceSinglePduMtuThresholds() {
        assertFalse(BleProtocolSafety.supportsFavRecentWrites(153))
        assertTrue(BleProtocolSafety.supportsFavRecentWrites(154))
        assertFalse(BleProtocolSafety.supportsPlaylistWrites(179))
        assertTrue(BleProtocolSafety.supportsPlaylistWrites(180))
        assertTrue(BleProtocolSafety.supportsPlaylistWrites(247))
    }
}
