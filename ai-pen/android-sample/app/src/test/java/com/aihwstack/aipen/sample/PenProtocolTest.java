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
        int[] bad = { 0x14, 0x85, 0x86, 0x88, 0x89, 0x90, 0x92, 0x9a, 0xab };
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
        assertTrue(PenProtocol.isPenName("CW-P08"));
        assertFalse(PenProtocol.isPenName("CB08"));
        assertFalse(PenProtocol.isPenName(null));
    }

    @Test public void displayPenNameReturnsOfficialModel() {
        String extra = " zz";
        assertEquals("CW-P08", PenProtocol.displayPenName("AI PEN"));
        assertEquals("CW-P08", PenProtocol.displayPenName(" AI PEN "));
        assertEquals("CW-P08", PenProtocol.displayPenName("ai pen"));
        assertEquals("CW-P08", PenProtocol.displayPenName("AI PEN" + extra));
        assertEquals("CW-P08", PenProtocol.displayPenName("AI-RTCAPEN"));
        assertEquals("CW-P08", PenProtocol.displayPenName("AI-RTCAPEN" + extra));
        assertEquals("CW-P08", PenProtocol.displayPenName("CW-P08"));
        assertEquals("CW-P08", PenProtocol.displayPenName("cw-p08" + extra));
        assertFalse(PenProtocol.displayPenName("AI PEN" + extra).contains(extra));
        assertEquals("(device)", PenProtocol.displayPenName(null));
        assertEquals("(device)", PenProtocol.displayPenName(""));
        assertEquals("(device)", PenProtocol.displayPenName("CB08"));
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

    @Test public void forbiddenIncludesDeviceId() {
        assertTrue(PenProtocol.isForbidden(0x14));
        try {
            PenProtocol.frame(PenProtocol.DEVICE_ID);
            fail("should refuse 0x14");
        } catch (IllegalArgumentException ok) {
            // expected
        }
    }

    @Test public void resumeIsNotSent() {
        try {
            PenProtocol.resume(0);
            fail("should not build a 0xA3 frame");
        } catch (IllegalStateException ok) {
            // expected
        }
    }

    @Test public void assemblerFeedsInOrderAndTrims() {
        PenProtocol.Assembler a = new PenProtocol.Assembler(500, 0);
        assertEquals(0, a.next);
        byte[] d0 = new byte[480];
        d0[0] = 11;
        d0[479] = 22;
        byte[] out = a.feed(new PenProtocol.DataPacket(0, d0, true));
        assertEquals(480, out.length);
        assertEquals(11, out[0]);
        assertEquals(22, out[479]);
        assertEquals(1, a.next);
        assertEquals(480, a.got);
        assertFalse(a.done());
        byte[] d1 = new byte[480];
        d1[0] = 33;
        out = a.feed(new PenProtocol.DataPacket(1, d1, true));
        assertEquals(20, out.length);
        assertEquals(33, out[0]);
        assertTrue(a.done());
        assertEquals(500, a.got);
    }

    @Test public void assemblerFlagsGapAndIgnoresDrain() {
        PenProtocol.Assembler a = new PenProtocol.Assembler(960, 0);
        // ahead of next, not yet started: previous run draining, ignored
        assertEquals(null, a.feed(new PenProtocol.DataPacket(3, new byte[480], true)));
        assertFalse(a.gap);
        assertEquals(0, a.next);
        byte[] first = a.feed(new PenProtocol.DataPacket(0, new byte[480], true));
        assertEquals(480, first.length);
        assertFalse(a.gap);
        // missing packet 1, packet 2 arrives
        assertEquals(null, a.feed(new PenProtocol.DataPacket(2, new byte[480], true)));
        assertTrue(a.gap);
        assertEquals(1, a.next);
        a.restart();
        assertFalse(a.gap);
        byte[] mid = new byte[480];
        mid[0] = 7;
        byte[] out = a.feed(new PenProtocol.DataPacket(1, mid, true));
        assertEquals(480, out.length);
        assertEquals(7, out[0]);
        assertEquals(2, a.next);
        assertEquals(960, a.got);
        assertTrue(a.done());
    }

    private static byte[] listRow(String name, int size) {
        byte[] n = name.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        byte[] r = new byte[1 + n.length + 16];
        r[0] = (byte) n.length;
        System.arraycopy(n, 0, r, 1, n.length);
        int p = 1 + n.length;
        r[p + 5] = 1;
        r[p + 6] = (byte) (size >>> 24);
        r[p + 7] = (byte) (size >>> 16);
        r[p + 8] = (byte) (size >>> 8);
        r[p + 9] = (byte) size;
        r[p + 13] = 9;
        r[p + 14] = (byte) 0xFF;
        r[p + 15] = (byte) 0xFF;
        return r;
    }

    private static byte[] cat(byte[]... parts) {
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
        for (byte[] x : parts) o.write(x, 0, x.length);
        return o.toByteArray();
    }

    private static byte[] range(byte[] b, int from, int to) {
        return java.util.Arrays.copyOfRange(b, from, to);
    }

    /** Firmware 1.2.6 list shape: length = whole reply, CRC only at the end of the last packet. */
    @Test public void listRowsSurvivePacketBoundaries() {
        byte[] rows = cat(listRow("REC_20261018100000.mp3", 1000),
                listRow("REC_20261018110000.mp3", 2000),
                listRow("REC_20261018120000.mp3", 3000));
        int total = 1 + 2 + rows.length + 2;
        byte[] len = { (byte) 0xFF, (byte) (total >>> 8), (byte) total };
        int cut1 = 50, cut2 = 80; // the second row is split across packets 1 and 2
        PenProtocol.ListFragment a = (PenProtocol.ListFragment) PenProtocol.parse(
                cat(len, new byte[] { 0x13, 0, 3 }, range(rows, 0, cut1)));
        PenProtocol.ListFragment b = (PenProtocol.ListFragment) PenProtocol.parse(
                cat(len, new byte[] { 0x1D }, range(rows, cut1, cut2)));
        PenProtocol.ListFragment c = (PenProtocol.ListFragment) PenProtocol.parse(
                cat(len, new byte[] { 0x2D }, range(rows, cut2, rows.length), new byte[] { 0x12, 0x34 }));
        assertTrue(a.first);
        assertFalse(a.last);
        assertEquals(3, a.count);
        assertFalse(b.last);
        assertTrue(c.last);
        assertArrayEquals(rows, cat(a.body, b.body, c.body));
        java.util.List<PenProtocol.FileEntry> files = PenProtocol.parseEntries(cat(a.body, b.body, c.body));
        assertEquals(3, files.size());
        assertEquals("REC_20261018110000.mp3", files.get(1).name);
        assertEquals(2000, files.get(1).size);
        assertEquals("REC_20261018120000.mp3", files.get(2).name);
        assertEquals(3000, files.get(2).size);
    }

    @Test public void oneShotListDropsItsCrc() {
        byte[] row = listRow("REC_20261018170016.mp3", 4096);
        int total = 1 + 2 + row.length + 2;
        PenProtocol.ListFragment f = (PenProtocol.ListFragment) PenProtocol.parse(
                cat(new byte[] { (byte) 0xFF, 0, (byte) total, 0x13, 0, 1 }, row, new byte[] { 0x29, 0x45 }));
        assertTrue(f.first);
        assertTrue(f.last);
        assertArrayEquals(row, f.body);
        assertEquals(1, PenProtocol.parseEntries(f.body).size());
    }

    /** Captured 2026-12-12 (firmware 1.2.6): the whole empty-list reply. */
    @Test public void emptyListReplyHasNoRows() {
        PenProtocol.ListFragment f = (PenProtocol.ListFragment) PenProtocol.parse(
                new byte[] { (byte) 0xFF, 0x00, 0x04, 0x13, 0x00, (byte) 0xC0, (byte) 0x80 });
        assertTrue(f.first);
        assertTrue(f.last);
        assertEquals(0, f.count);
        assertEquals(0, f.body.length);
    }

    /** 0xA8 input-level frames arrive between replies while recording; they carry their own cmd. */
    @Test public void levelFrameIsNotAReply() {
        PenProtocol.ControlMessage m = (PenProtocol.ControlMessage) PenProtocol.parse(
                new byte[] { 0x5A, 0x07, (byte) 0xA8, 0x49, (byte) 0xBB, 0x7E, (byte) 0xC2, (byte) 0xA6, 0x3C });
        assertEquals(0xA8, m.cmd);
        assertTrue(m.cmd != PenProtocol.BATTERY && m.cmd != PenProtocol.FIRMWARE);
    }
}
