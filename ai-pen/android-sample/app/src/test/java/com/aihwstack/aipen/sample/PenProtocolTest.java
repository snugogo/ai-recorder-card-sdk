package com.aihwstack.aipen.sample;

import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class PenProtocolTest {

    @Test public void firmwareFrameMatchesKnownVector() {
        byte[] f = PenProtocol.frame(PenProtocol.FIRMWARE);
        assertArrayEquals(new byte[] { 0x5A, 0x03, 0x09, (byte) 0xC1, 0x46 }, f);
    }

    @Test public void firmwareVersionParsesThreeDigits() {
        assertEquals("1.2.6", PenProtocol.firmwareVersion("126"));
        assertEquals("1.2.0", PenProtocol.firmwareVersion("120"));
    }

    @Test public void unxorRecoversText() {
        byte[] obfuscated = new byte[] { (byte) ('A' ^ 0xFF), (byte) ('B' ^ 0xFF), (byte) ('C' ^ 0xFF) };
        assertEquals("ABC", PenProtocol.unxor(obfuscated));
    }

    @Test public void forbiddenCommandsAreRejected() {
        int[] bad = { 0x85, 0x86, 0x88, 0x89, 0x90, 0x92, 0x9a, 0xab };
        for (int c : bad) {
            assertTrue(PenProtocol.isForbidden(c));
            try {
                PenProtocol.frame(c);
                fail("should refuse 0x" + Integer.toHexString(c));
            } catch (IllegalArgumentException ok) {
                // expected
            }
        }
    }

    @Test public void isPenName() {
        assertTrue(PenProtocol.isPenName("AI PEN"));
        assertTrue(PenProtocol.isPenName("AI-RTCAPEN"));
    }

    @Test public void describeOmitsTransferValues() {
        TransferParams p = new TransferParams("alpha", "bravo", "charlie", 9, "delta", "echo");
        String d = p.describe();
        assertFalse(d.contains("alpha"));
        assertFalse(d.contains("bravo"));
        assertFalse(d.contains("charlie"));
        assertFalse(d.contains("delta"));
        assertFalse(d.contains("echo"));
        assertFalse(d.contains("9"));
        assertTrue(d.contains("ssid_set=true"));
        assertTrue(d.contains("ftp_port_set=true"));
    }
}
