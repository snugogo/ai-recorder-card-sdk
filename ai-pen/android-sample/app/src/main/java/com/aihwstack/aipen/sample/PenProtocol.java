package com.aihwstack.aipen.sample;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * AI PEN (CW-P08) sample-edition helpers: control frames, CRC16, password
 * de-obfuscation, and file-list parsing.
 *
 * This class does not talk to Bluetooth or Wi-Fi. It will refuse to build
 * frames for delete, wipe, format, reset, power-off, OTA and device-id (0x14)
 * commands. Assembler is ported from official pen.ts (in-order BLE packets).
 *
 * Behaviour matches units tested on 2026-10-18 and 2026-11-09 (firmware 1.2.0)
 * and a firmware probe plus official-app demo on 2026-11-28 / 11-29 (firmware 1.2.6).
 * There is no device-side authentication; do not add one here.
 * Credentials must be read from the device at runtime and must not be logged.
 */
public final class PenProtocol {

    private PenProtocol() {}

    public static final String SERVICE_CONTROL = uuid("fff0");
    public static final String CHAR_CONTROL_WRITE = uuid("fff1");
    public static final String CHAR_CONTROL_NOTIFY = uuid("fff2");
    public static final String SERVICE_DATA = uuid("ffe0");
    public static final String CHAR_DATA_WRITE = uuid("ffe1");
    public static final String CHAR_DATA_NOTIFY = uuid("ffe2");

    public static final int BATTERY = 0x01;
    public static final int FTP_HOST = 0x03;
    public static final int FTP_PORT = 0x04;
    public static final int FTP_USER = 0x05;
    public static final int FTP_PASS = 0x06;
    public static final int REC_STATE = 0x07;
    public static final int FIRMWARE = 0x09;
    public static final int WIFI_SSID = 0x0b;
    public static final int WIFI_PASS = 0x0c;
    public static final int FILE_LIST = 0x13;
    public static final int DEVICE_ID = 0x14;
    public static final int GET_FILE = 0x84;
    public static final int WIFI_POWER = 0x87;
    public static final int SET_CLOCK = 0x91;
    public static final int RESUME = 0xa3;

    public static final int GET_START = 0;
    public static final int GET_CANCEL = 1;
    public static final int WIFI_OFF = 0;
    public static final int WIFI_ON = 1;
    public static final int MARK_HEADER_BYTES = 512;
    public static final int DATA_PAYLOAD_BYTES = 480;

    /** Commands the sample must never send. */
    public static boolean isForbidden(int cmd) {
        return cmd == 0x14 // device id; sample never sends it
                || cmd == 0x85 // power off
                || cmd == 0x86 // reset
                || cmd == 0x88 // not in the sample edition
                || cmd == 0x89 // OTA start
                || cmd == 0x90 // OTA write
                || cmd == 0x92 // delete one file
                || cmd == 0x9a // wipe all recordings
                || cmd == 0xab; // format
    }

    public static boolean isPenName(String name) {
        if (name == null) return false;
        String s = name.toUpperCase(Locale.ROOT);
        return s.contains("AI PEN") || s.contains("AI-RTCAPEN") || s.contains("CW-P08");
    }

    /**
     * Label for UI and logs: the official product model, or "(device)".
     * Never returns the raw advertisement, a suffix, or an address.
     *
     * Official app (Capacitor {@code src/ble/device-label.ts} {@code productAlias},
     * 1109d): a factory pen whose advertised name is exactly "AI PEN"
     * (trim, case-insensitive) is shown as CW-P08. This edition only connects
     * to pens, so any {@link #isPenName} hit is shown as CW-P08.
     */
    public static String displayPenName(String raw) {
        if (!isPenName(raw)) return "(device)";
        return "CW-P08";
    }

    private static final int[] CRC_TBL = {
            0x0000, 0xCC01, 0xD801, 0x1400, 0xF001, 0x3C00, 0x2800, 0xE401,
            0xA001, 0x6C00, 0x7800, 0xB401, 0x5000, 0x9C01, 0x8801, 0x4400
    };

    /** CRC-16/MODBUS (init 0xFFFF), nibble table as used by the device. */
    public static int crc16(byte[] b, int off, int len) {
        int c = 0xFFFF;
        for (int i = off; i < off + len; i++) {
            int d = b[i] & 0xFF;
            c = CRC_TBL[(d ^ c) & 0x0F] ^ (c >>> 4);
            c = CRC_TBL[((d >>> 4) ^ c) & 0x0F] ^ (c >>> 4);
        }
        return c & 0xFFFF;
    }

    /**
     * Build a control frame: 5A LEN CMD params CRC(LE).
     * LEN = 1 (cmd) + params + 2 (crc). CRC covers LEN through params.
     */
    public static byte[] frame(int cmd, byte[] params) {
        if (isForbidden(cmd)) {
            throw new IllegalArgumentException(
                    String.format("sample edition must not send command 0x%02X", cmd));
        }
        if (params == null) params = new byte[0];
        byte[] f = new byte[params.length + 5];
        f[0] = 0x5A;
        f[1] = (byte) (params.length + 3);
        f[2] = (byte) cmd;
        System.arraycopy(params, 0, f, 3, params.length);
        int c = crc16(f, 1, params.length + 2);
        f[f.length - 2] = (byte) (c & 0xFF);
        f[f.length - 1] = (byte) (c >>> 8);
        return f;
    }

    public static byte[] frame(int cmd) {
        return frame(cmd, new byte[0]);
    }

    public static byte[] wifiPower(boolean on) {
        return frame(WIFI_POWER, new byte[] { (byte) (on ? WIFI_ON : WIFI_OFF) });
    }

    /** Seven-byte BCD clock: century, year, month, day, hour, minute, second. */
    public static byte[] setClock(int year, int month, int day, int hour, int minute, int second) {
        return frame(SET_CLOCK, new byte[] {
                bcd(year / 100), bcd(year % 100), bcd(month), bcd(day),
                bcd(hour), bcd(minute), bcd(second)
        });
    }

    public static byte[] getFile(String name, int startPacket, int op) {
        byte[] n = ascii(name);
        byte[] p = new byte[n.length + 4];
        System.arraycopy(n, 0, p, 0, n.length);
        be24(p, n.length, startPacket);
        p[n.length + 3] = (byte) op;
        return frame(GET_FILE, p);
    }

    /** Official penDownload does not use 0xA3; the sample will not send it. */
    public static byte[] resume(int startPacket) {
        throw new IllegalStateException("sample does not send 0xA3");
    }

    public static String text(byte[] b) {
        if (b == null) return "";
        int n = b.length;
        while (n > 0 && (b[n - 1] == 0 || b[n - 1] == ' ')) n--;
        int s = 0;
        while (s < n && (b[s] == 0 || b[s] == ' ')) s++;
        return new String(b, s, n - s, StandardCharsets.US_ASCII);
    }

    /** SoftAP password (0x0c) and FTP password (0x06): XOR each byte with 0xFF. Not AES. */
    public static String unxor(byte[] b) {
        if (b == null) return "";
        byte[] o = new byte[b.length];
        for (int i = 0; i < b.length; i++) o[i] = (byte) (b[i] ^ 0xFF);
        return text(o);
    }

    /** Firmware payload "120" -> "1.2.0". */
    public static String firmwareVersion(String raw) {
        if (raw != null && raw.matches("\\d{3}")) {
            return raw.charAt(0) + "." + raw.charAt(1) + "." + raw.charAt(2);
        }
        return raw == null ? "" : raw;
    }

    public static final class ControlMessage {
        public final int cmd;
        public final byte[] body;
        public final boolean crcOk;
        public ControlMessage(int cmd, byte[] body, boolean crcOk) {
            this.cmd = cmd;
            this.body = body;
            this.crcOk = crcOk;
        }
    }

    public static final class DataPacket {
        public final int index;
        public final byte[] data;
        public final boolean crcOk;
        public DataPacket(int index, byte[] data, boolean crcOk) {
            this.index = index;
            this.data = data;
            this.crcOk = crcOk;
        }
    }

    public static final class ListFragment {
        public final boolean first;
        public final boolean last;
        public final int count;
        public final byte[] body;
        public ListFragment(boolean first, boolean last, int count, byte[] body) {
            this.first = first;
            this.last = last;
            this.count = count;
            this.body = body;
        }
    }

    public static final class FileEntry {
        public final String name;
        public final int format;
        public final long timeEpochSec;
        public final long size;
        public final long durationSec;
        public FileEntry(String name, int format, long timeEpochSec, long size, long durationSec) {
            this.name = name;
            this.format = format;
            this.timeEpochSec = timeEpochSec;
            this.size = size;
            this.durationSec = durationSec;
        }
    }

    /**
     * Parse one BLE notification. A data packet starts with FF FF FF; a list
     * packet starts with FF then a 16-bit length; a control frame starts with 5A.
     * The declared control length is ignored: use the notification boundary.
     */
    public static Object parse(byte[] b) {
        if (b == null || b.length < 5) return null;
        if (b.length >= 8 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xFF && (b[2] & 0xFF) == 0xFF) {
            boolean ok = crc16(b, 0, b.length - 2) == ((b[b.length - 2] & 0xFF) | ((b[b.length - 1] & 0xFF) << 8));
            byte[] data = new byte[b.length - 8];
            System.arraycopy(b, 6, data, 0, data.length);
            return new DataPacket(rd24(b, 3), data, ok);
        }
        if ((b[0] & 0xFF) == 0xFF && b.length >= 6) {
            int t = b[3] & 0xFF;
            // Bytes 1-2 are the length of the whole reply (type + count + rows + CRC) and repeat
            // in every packet. Only the reply's last packet ends in the 2-byte CRC; earlier packets
            // stop mid-row and must be kept whole (firmware 1.2.6, checked 2026-12-11).
            int total = ((b[1] & 0xFF) << 8) | (b[2] & 0xFF);
            if (t == FILE_LIST) {
                boolean whole = total > 0 && b.length - 3 >= total;
                // An empty list is FF 00 04 13 00 + CRC: LL = 4 leaves no room for a 2-byte
                // count, so byte 5 is CRC, not count (firmware 1.2.6, seen 2026-12-12).
                int count = whole && total < 5 ? 0 : ((b[4] & 0xFF) << 8) | (b[5] & 0xFF);
                byte[] body = slice(b, 6, whole ? b.length - 2 : b.length);
                return new ListFragment(true, whole, count, body);
            }
            if (t == 0x1D) return new ListFragment(false, false, -1, slice(b, 4, b.length));
            if (t == 0x2D) return new ListFragment(false, true, -1, slice(b, 4, b.length - 2));
            return null;
        }
        if ((b[0] & 0xFF) == 0x5A) {
            boolean ok = crc16(b, 1, b.length - 3) == ((b[b.length - 2] & 0xFF) | ((b[b.length - 1] & 0xFF) << 8));
            return new ControlMessage(b[2] & 0xFF, slice(b, 3, b.length - 2), ok);
        }
        return null;
    }

    public static List<FileEntry> parseEntries(byte[] b) {
        if (b == null) return Collections.emptyList();
        List<FileEntry> out = new ArrayList<FileEntry>();
        int o = 0;
        while (o < b.length) {
            int n = b[o] & 0xFF;
            if (n == 0 || o + 1 + n + 16 > b.length) break;
            String name = new String(b, o + 1, n, StandardCharsets.US_ASCII).replace("\0", "");
            int p = o + 1 + n;
            out.add(new FileEntry(
                    name,
                    b[p] & 0xFF,
                    rd32(b, p + 2),
                    rd32(b, p + 6),
                    rd32(b, p + 10)));
            o = p + 16;
        }
        return out;
    }

    /**
     * Tested 0x84 reply: exists flag, name, packet count (3-byte BE), operation.
     * The vendor draft adds an error-code byte that the tested firmware does not send.
     */
    public static final class GetReply {
        public final boolean exists;
        public final int packets;
        public final int op;
        public GetReply(boolean exists, int packets, int op) {
            this.exists = exists;
            this.packets = packets;
            this.op = op;
        }
    }

    public static GetReply parseGetReply(byte[] body) {
        if (body == null || body.length < 5) return new GetReply(false, 0, 0xFF);
        return new GetReply(body[0] == 1, rd24(body, body.length - 4), body[body.length - 1] & 0xFF);
    }

    /**
     * Puts download packets in order (ported from official pen.ts Assembler).
     * Bytes come out only in sequence from {@code next}; anything else is held
     * back as a gap so the caller can cancel and ask again from {@code next}.
     * Packets ahead of {@code next} that arrive before the first expected one
     * are a previous run still draining and are ignored.
     */
    public static final class Assembler {
        public int next;
        public long got;
        public boolean gap;
        private final long total;
        private final int pkt;
        private int skip;
        private boolean seenStart;

        public Assembler(long total, long have) {
            this(total, have, DATA_PAYLOAD_BYTES);
        }

        public Assembler(long total, long have, int pkt) {
            this.total = Math.max(0, total);
            this.pkt = pkt > 0 ? pkt : DATA_PAYLOAD_BYTES;
            this.got = Math.min(Math.max(0, have), this.total);
            this.next = (int) (this.got / this.pkt);
            this.skip = (int) (this.got - (long) this.next * this.pkt);
        }

        /** Call after every (re)request. */
        public void restart() {
            seenStart = false;
            gap = false;
        }

        public boolean done() { return got >= total; }

        public byte[] feed(DataPacket packet) {
            if (packet == null) return null;
            return feed(new DataPacket[] { packet });
        }

        public byte[] feed(DataPacket[] pk) {
            if (pk == null || pk.length == 0) return null;
            java.io.ByteArrayOutputStream parts = new java.io.ByteArrayOutputStream();
            int n = 0;
            for (DataPacket p : pk) {
                if (p == null) continue;
                if (p.index == next && p.crcOk) {
                    seenStart = true;
                    byte[] raw = p.data != null ? p.data : new byte[0];
                    int from = skip;
                    int remain = (int) Math.max(0, total - got - n);
                    int take = 0;
                    if (from < raw.length) take = Math.max(0, Math.min(raw.length - from, remain));
                    if (take > 0) {
                        parts.write(raw, from, take);
                        n += take;
                    }
                    skip = 0;
                    next++;
                    continue;
                }
                if (seenStart && (p.index > next || (p.index == next && !p.crcOk))) gap = true;
            }
            if (n == 0) return null;
            got += n;
            return parts.toByteArray();
        }
    }

    private static String uuid(String shortId) {
        return "0000" + shortId + "-0000-1000-8000-00805f9b34fb";
    }

    private static byte bcd(int n) {
        n = Math.abs(n) % 100;
        return (byte) (((n / 10) << 4) | (n % 10));
    }

    private static byte[] ascii(String s) {
        return s.getBytes(StandardCharsets.US_ASCII);
    }

    private static void be24(byte[] d, int o, int v) {
        d[o] = (byte) ((v >>> 16) & 0xFF);
        d[o + 1] = (byte) ((v >>> 8) & 0xFF);
        d[o + 2] = (byte) (v & 0xFF);
    }

    private static int rd24(byte[] b, int o) {
        return ((b[o] & 0xFF) << 16) | ((b[o + 1] & 0xFF) << 8) | (b[o + 2] & 0xFF);
    }

    private static long rd32(byte[] b, int o) {
        return ((b[o] & 0xFFL) << 24) | ((b[o + 1] & 0xFFL) << 16)
                | ((b[o + 2] & 0xFFL) << 8) | (b[o + 3] & 0xFFL);
    }

    private static byte[] slice(byte[] b, int from, int to) {
        if (to < from) to = from;
        byte[] o = new byte[to - from];
        System.arraycopy(b, from, o, 0, o.length);
        return o;
    }
}
