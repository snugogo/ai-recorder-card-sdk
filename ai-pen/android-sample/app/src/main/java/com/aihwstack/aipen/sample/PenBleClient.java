package com.aihwstack.aipen.sample;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Small BLE session for the sample edition: connect, notify, queued commands,
 * list, Bluetooth download, Wi-Fi on, and reading transfer parameters.
 * CCCD writes are serialized and waited for in onDescriptorWrite before ready.
 * BLE download is ported from official penDownload: HIGH, GET_CANCEL then
 * GET_START from Assembler.next, cancel-and-retry on a gap; 0xA3 is not sent.
 * It will not send delete / format / reset / power-off / OTA / 0x14 frames.
 */
public final class PenBleClient {

    public interface Listener {
        void log(String line);
        void onConnected(String name);
        void onDisconnected();
        void onFiles(List<PenProtocol.FileEntry> files);
        void onProgress(String label, int got, int total);
    }

    private static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    private static final long CMD_MS = 4000;

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Listener listener;
    private final LinkedBlockingQueue<byte[]> notifies = new LinkedBlockingQueue<>();
    private final AtomicBoolean busy = new AtomicBoolean();

    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic ctrlWrite;
    private BluetoothGattCharacteristic dataWrite;
    private volatile boolean ready;
    private final AtomicBoolean discoverStarted = new AtomicBoolean();
    private final Runnable discoverFallback = new Runnable() {
        @Override public void run() {
            BluetoothGatt g = gatt;
            if (g != null) startDiscover(g, "MTU wait timed out, discovering");
        }
    };
    private final List<BluetoothGattCharacteristic> pendingCccd = new ArrayList<BluetoothGattCharacteristic>();
    private int cccdRetries;
    private volatile String connectedName = "(device)";
    /** Set when 0x87-on is written; wifiOff no-ops unless this is set (or was just consumed). */
    private final AtomicBoolean wifiOnSent = new AtomicBoolean();
    private final Runnable cccdRetry = new Runnable() {
        @Override public void run() {
            BluetoothGatt g = gatt;
            if (g != null) writeNextCccd(g);
        }
    };

    public PenBleClient(Context context, Listener listener) {
        this.app = context.getApplicationContext();
        this.listener = listener;
    }

    @SuppressLint("MissingPermission")
    public void connect(final BluetoothDevice device) {
        close();
        log("connecting to " + safeName(device));
        gatt = device.connectGatt(app, false, cb, BluetoothDevice.TRANSPORT_LE);
    }

    @SuppressLint("MissingPermission")
    public void close() {
        ready = false;
        discoverStarted.set(false);
        main.removeCallbacks(discoverFallback);
        main.removeCallbacks(cccdRetry);
        pendingCccd.clear();
        cccdRetries = 0;
        BluetoothGatt g = gatt;
        gatt = null;
        ctrlWrite = null;
        dataWrite = null;
        notifies.clear();
        if (g != null) {
            try { g.disconnect(); } catch (Exception ignored) {}
            try { g.close(); } catch (Exception ignored) {}
        }
    }

    public boolean isReady() { return ready; }

    public int battery() throws Exception { return run(new Callable<Integer>() {
        public Integer call() throws Exception {
            PenProtocol.ControlMessage m = request(PenProtocol.frame(PenProtocol.BATTERY));
            return m.body.length > 0 ? (m.body[0] & 0xFF) : -1;
        }
    }); }

    public String firmware() throws Exception { return run(new Callable<String>() {
        public String call() throws Exception {
            PenProtocol.ControlMessage m = request(PenProtocol.frame(PenProtocol.FIRMWARE));
            return PenProtocol.firmwareVersion(PenProtocol.text(m.body));
        }
    }); }

    public List<PenProtocol.FileEntry> listFiles() throws Exception { return run(new Callable<List<PenProtocol.FileEntry>>() {
        public List<PenProtocol.FileEntry> call() throws Exception {
            write(ctrlWrite, PenProtocol.frame(PenProtocol.FILE_LIST));
            List<PenProtocol.FileEntry> out = new ArrayList<>();
            ByteArrayOutputStream rows = new ByteArrayOutputStream();
            int expected = -1;
            int packets = 0;
            long until = System.currentTimeMillis() + 8000;
            while (System.currentTimeMillis() < until) {
                byte[] n = notifies.poll(500, TimeUnit.MILLISECONDS);
                if (n == null) {
                    if (expected >= 0 && out.size() >= expected) break;
                    continue;
                }
                Object p = PenProtocol.parse(n);
                if (p instanceof PenProtocol.ListFragment) {
                    PenProtocol.ListFragment f = (PenProtocol.ListFragment) p;
                    if (f.first) {
                        expected = f.count;
                        rows.reset();
                    }
                    // A row can be cut across two packets: join the bodies, then parse.
                    rows.write(f.body, 0, f.body.length);
                    packets++;
                    out = new ArrayList<>(PenProtocol.parseEntries(rows.toByteArray()));
                    if (f.last || (expected >= 0 && out.size() >= expected)) break;
                }
            }
            log("list: " + packets + " packets, " + out.size() + " of " + expected + " rows");
            final List<PenProtocol.FileEntry> copy = new ArrayList<>(out);
            main.post(new Runnable() { public void run() { listener.onFiles(copy); } });
            return out;
        }
    }); }

    public File downloadBle(final PenProtocol.FileEntry file, final File dest) throws Exception {
        return run(new Callable<File>() {
            public File call() throws Exception {
                // Official: only abort if REC_STATE replies and is not idle. No reply: continue.
                PenProtocol.ControlMessage st = askQuiet(PenProtocol.REC_STATE, 2500);
                if (st != null && st.body.length > 0 && (st.body[0] & 0xFF) != 0) {
                    throw new IOException("pen is not idle; do not download while recording");
                }
                requestHighPriority("download");
                long total = file.size;
                PenProtocol.Assembler asm = new PenProtocol.Assembler(total, 0);
                File parent = dest.getParentFile();
                if (parent != null && !parent.exists() && !parent.mkdirs()) throw new IOException("mkdir");
                if (dest.exists() && !dest.delete()) {
                    // overwrite via FileOutputStream anyway
                }
                FileOutputStream fos = null;
                boolean complete = false;
                int resumes = 0, gapRounds = 0, stuck = 0, lastGapAt = -1;
                try {
                    fos = new FileOutputStream(dest);
                    requestGet(file.name, asm);
                    long lastRx = System.currentTimeMillis();
                    long segT0 = lastRx;
                    long segGot = asm.got;
                    long lastUi = 0;
                    int announcedPackets = 0;
                    while (!asm.done()) {
                        byte[] n = notifies.poll(150, TimeUnit.MILLISECONDS);
                        long t = System.currentTimeMillis();
                        if (n != null) {
                            lastRx = t;
                            Object p = PenProtocol.parse(n);
                            if (p instanceof PenProtocol.ControlMessage) {
                                PenProtocol.ControlMessage m = (PenProtocol.ControlMessage) p;
                                if (m.cmd == PenProtocol.GET_FILE) {
                                    PenProtocol.GetReply r = PenProtocol.parseGetReply(m.body);
                                    if (!r.exists) throw new IOException("file not on device");
                                    if (announcedPackets == 0) {
                                        announcedPackets = r.packets;
                                        log("GET_FILE ok, packets=" + r.packets);
                                    }
                                }
                            } else if (p instanceof PenProtocol.DataPacket) {
                                byte[] buf = asm.feed((PenProtocol.DataPacket) p);
                                if (buf != null) fos.write(buf);
                            }
                        }
                        if (t - lastUi > 500) {
                            final int gotPk = asm.next;
                            final int totPk = announcedPackets > 0
                                    ? announcedPackets
                                    : (int) ((total + PenProtocol.DATA_PAYLOAD_BYTES - 1)
                                    / PenProtocol.DATA_PAYLOAD_BYTES);
                            main.post(new Runnable() {
                                public void run() { listener.onProgress("BLE", gotPk, totPk); }
                            });
                            lastUi = t;
                        }
                        if (asm.done()) break;
                        if (asm.gap) {
                            if (asm.next == lastGapAt) {
                                if (++stuck >= 5) throw new IOException("download stalled (same gap)");
                            } else {
                                stuck = 0;
                                lastGapAt = asm.next;
                            }
                            gapRounds++;
                            log("BLE gap at packet " + asm.next + ", cancel and ask again");
                            requestHighPriority("download");
                            requestGet(file.name, asm);
                            segT0 = System.currentTimeMillis();
                            segGot = asm.got;
                            lastRx = segT0;
                            continue;
                        }
                        long idle = (t - lastRx) / 1000;
                        boolean noStart = asm.got == segGot && t - segT0 > 10000;
                        if (idle > 6 || noStart) {
                            if (++resumes > 20) {
                                throw new IOException(asm.got == 0
                                        ? "download stalled (no data packets)"
                                        : "download stalled");
                            }
                            log("BLE resume #" + resumes + " at packet " + asm.next);
                            requestHighPriority("download");
                            requestGet(file.name, asm);
                            segT0 = System.currentTimeMillis();
                            segGot = asm.got;
                            lastRx = segT0;
                        }
                    }
                    fos.flush();
                    complete = true;
                    log("BLE downloaded " + asm.got + " bytes, gap rounds " + gapRounds
                            + ", resumes " + resumes);
                    return dest;
                } finally {
                    if (fos != null) try { fos.close(); } catch (IOException ignored) {}
                    if (!complete && dest != null && dest.exists()) {
                        try { dest.delete(); } catch (Exception ignored) {}
                    }
                }
            }
        });
    }

    /**
     * Switch SoftAP on and read SSID / passwords / FTP parameters. Those values are not logged.
     *
     * Official 1.1.33-pro/156 penWifiOn (live APK JS, not the 2026-10-31 recorder.ts):
     * penAsk(REC_STATE, [], 2500). Reply and not idle → log, return null, do not send 0x87-on.
     * No reply → official aborts only if this app's penRecSeen cache is recording/paused
     * (from earlier 0x07 replies, unsolicited 0x80 notifies, or this app's own rec commands).
     * This sample has no such cache, so no reply → log and send 0x87-on, wait up to 20 s,
     * then read params 3x. Never send 0x87-on when a reply says not idle.
     */
    public TransferParams wifiOnAndReadParams() throws Exception {
        return run(new Callable<TransferParams>() {
            public TransferParams call() throws Exception {
                write(ctrlWrite, PenProtocol.frame(PenProtocol.REC_STATE));
                PenProtocol.ControlMessage st = pollControl(2500, PenProtocol.REC_STATE);
                if (st != null && st.body.length > 0 && (st.body[0] & 0xFF) != 0) {
                    log("pen is not idle, Wi-Fi not started");
                    return null;
                }
                if (st == null) {
                    log("REC_STATE no reply, switching Wi-Fi on");
                }
                wifiOnSent.set(true);
                write(ctrlWrite, PenProtocol.wifiPower(true));
                boolean on = false;
                boolean anyReply = false;
                int replyLen = -1;
                long until = System.currentTimeMillis() + 20000;
                while (System.currentTimeMillis() < until) {
                    PenProtocol.ControlMessage m = pollControl(500, PenProtocol.WIFI_POWER);
                    if (m != null && m.cmd == PenProtocol.WIFI_POWER) {
                        anyReply = true;
                        replyLen = m.body == null ? 0 : m.body.length;
                        if (replyLen >= 2 && (m.body[1] & 0xFF) == 1 && (m.body[0] & 0xFF) == 1) {
                            on = true;
                            break;
                        }
                        // Official: a reply with a non-success flag still continues to params.
                        break;
                    }
                }
                if (!anyReply) {
                    log("Wi-Fi on was not confirmed, Wi-Fi not started");
                    return null;
                }
                if (on) log("Wi-Fi on confirmed");
                else log("Wi-Fi on reply unexpected (len=" + replyLen + "), trying params");
                String ssid = PenProtocol.text(readBody(PenProtocol.WIFI_SSID));
                String wifiPass = PenProtocol.unxor(readBody(PenProtocol.WIFI_PASS));
                String host = PenProtocol.text(readBody(PenProtocol.FTP_HOST));
                String portText = PenProtocol.text(readBody(PenProtocol.FTP_PORT));
                String user = PenProtocol.text(readBody(PenProtocol.FTP_USER));
                String ftpPass = PenProtocol.unxor(readBody(PenProtocol.FTP_PASS));
                int port = 0;
                try { port = Integer.parseInt(portText.trim()); } catch (Exception ignored) {}
                TransferParams p = new TransferParams(ssid, wifiPass, host, port, user, ftpPass);
                log("Wi-Fi on: " + p.describe());
                if (!p.ready()) {
                    log("FTP credentials missing");
                    return null;
                }
                return p;
            }
        });
    }

    /**
     * Send 0x87-off only if 0x87-on was actually written (or a SoftAP session was
     * attempted after that). Matches official: no wifiOff when REC_STATE replied not idle
     * and 0x87-on was never sent.
     */
    public void wifiOff() {
        if (!wifiOnSent.getAndSet(false)) return;
        try {
            run(new Callable<Void>() {
                public Void call() throws Exception {
                    write(ctrlWrite, PenProtocol.wifiPower(false));
                    pollControl(3000, PenProtocol.WIFI_POWER);
                    return null;
                }
            });
        } catch (Exception e) {
            log("Wi-Fi off: " + e.getClass().getSimpleName());
        }
    }

    public void setClockNow() {
        try {
            final Calendar c = Calendar.getInstance();
            run(new Callable<Void>() {
                public Void call() throws Exception {
                    write(ctrlWrite, PenProtocol.setClock(
                            c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH),
                            c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), c.get(Calendar.SECOND)));
                    pollControl(2000, PenProtocol.SET_CLOCK);
                    return null;
                }
            });
        } catch (Exception e) {
            log("set clock: " + e.getMessage());
        }
    }

    private <T> T run(Callable<T> work) throws Exception {
        if (!busy.compareAndSet(false, true)) throw new IOException("busy");
        try {
            if (!ready) throw new IOException("not connected");
            notifies.clear();
            return work.call();
        } finally {
            busy.set(false);
        }
    }

    private PenProtocol.ControlMessage request(byte[] frame) throws Exception {
        write(ctrlWrite, frame);
        PenProtocol.ControlMessage m = pollControl(CMD_MS, frame[2] & 0xFF);
        if (m == null) throw new IOException("no reply for 0x" + Integer.toHexString(frame[2] & 0xFF));
        return m;
    }

    private PenProtocol.ControlMessage pollControl(long ms) throws InterruptedException {
        return pollControl(ms, -1);
    }

    /**
     * Wait for a control reply. With {@code cmd >= 0}, replies to other commands
     * (a late answer to an earlier command, or the 0xA8 input-level frames firmware 1.2.6
     * pushes about ten times a second while recording) are skipped, otherwise they would be
     * read as this command's answer (seen 2026-12-12: battery 107 %, garbled firmware).
     */
    private PenProtocol.ControlMessage pollControl(long ms, int cmd) throws InterruptedException {
        long until = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < until) {
            byte[] n = notifies.poll(Math.max(50, until - System.currentTimeMillis()), TimeUnit.MILLISECONDS);
            if (n == null) continue;
            Object p = PenProtocol.parse(n);
            if (!(p instanceof PenProtocol.ControlMessage)) continue;
            PenProtocol.ControlMessage m = (PenProtocol.ControlMessage) p;
            if (cmd < 0 || m.cmd == cmd) return m;
        }
        return null;
    }

    /** Like official penAsk: write a command and wait, returning null on timeout (does not throw). */
    private PenProtocol.ControlMessage askQuiet(int cmd, long ms) throws Exception {
        write(ctrlWrite, PenProtocol.frame(cmd));
        return pollControl(ms, cmd);
    }

    /** Official penWifiOn reads each parameter up to three times. Empty or timeout → empty body. */
    private byte[] readBody(int cmd) throws Exception {
        for (int i = 0; i < 3; i++) {
            try {
                PenProtocol.ControlMessage m = request(PenProtocol.frame(cmd));
                if (m != null && m.body != null && m.body.length > 0) return m.body;
            } catch (IOException ignored) {}
            try { Thread.sleep(500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
        }
        return new byte[0];
    }

    /**
     * Cancel whatever the pen still has going, then ask from assembler.next.
     * Filename is not logged.
     */
    private void requestGet(String name, PenProtocol.Assembler asm) throws Exception {
        write(ctrlWrite, PenProtocol.getFile(name, 0, PenProtocol.GET_CANCEL));
        pollControl(1000, PenProtocol.GET_FILE);
        notifies.clear();
        asm.restart();
        write(ctrlWrite, PenProtocol.getFile(name, asm.next, PenProtocol.GET_START));
        log("GET_FILE from packet " + asm.next);
    }

    @SuppressLint("MissingPermission")
    private void requestHighPriority(String why) {
        BluetoothGatt g = gatt;
        if (g == null || Build.VERSION.SDK_INT < 21) return;
        try {
            boolean ok = g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH);
            log("connection priority HIGH requested (" + why + (ok ? ")" : ", not accepted)"));
        } catch (Exception e) {
            log("connection priority HIGH ignored");
        }
    }

    @SuppressLint("MissingPermission")
    private void write(BluetoothGattCharacteristic ch, byte[] value) throws IOException {
        if (gatt == null || ch == null) throw new IOException("not ready");
        if (PenProtocol.isForbidden(value.length > 2 ? (value[2] & 0xFF) : -1)) {
            throw new IOException("sample will not send this command");
        }
        ch.setValue(value);
        if (!gatt.writeCharacteristic(ch)) throw new IOException("write failed");
    }

    private final BluetoothGattCallback cb = new BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        @Override public void onConnectionStateChange(BluetoothGatt g, int status, int newState) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                discoverStarted.set(false);
                log("GATT connected");
                requestHighPriority("connect");
                boolean mtuRequested = false;
                if (Build.VERSION.SDK_INT >= 21) {
                    mtuRequested = g.requestMtu(508);
                }
                if (mtuRequested) {
                    log("requesting MTU 508");
                    main.removeCallbacks(discoverFallback);
                    main.postDelayed(discoverFallback, 2000);
                } else {
                    startDiscover(g, "requestMtu skipped or failed, discovering");
                }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                ready = false;
                discoverStarted.set(false);
                main.removeCallbacks(discoverFallback);
                main.removeCallbacks(cccdRetry);
                pendingCccd.clear();
                cccdRetries = 0;
                main.post(new Runnable() { public void run() { listener.onDisconnected(); } });
            }
        }

        @SuppressLint("MissingPermission")
        @Override public void onMtuChanged(BluetoothGatt g, int mtu, int status) {
            main.removeCallbacks(discoverFallback);
            log("MTU " + mtu + " status=" + status);
            if (status == BluetoothGatt.GATT_SUCCESS) {
                startDiscover(g, "MTU ok, discovering");
            } else {
                startDiscover(g, "MTU status " + status + ", discovering");
            }
        }

        @SuppressLint("MissingPermission")
        @Override public void onServicesDiscovered(BluetoothGatt g, int status) {
            BluetoothGattService ctrl = g.getService(UUID.fromString(PenProtocol.SERVICE_CONTROL));
            BluetoothGattService data = g.getService(UUID.fromString(PenProtocol.SERVICE_DATA));
            if (ctrl == null || data == null) {
                log("missing FFF0/FFE0");
                return;
            }
            ctrlWrite = ctrl.getCharacteristic(UUID.fromString(PenProtocol.CHAR_CONTROL_WRITE));
            dataWrite = data.getCharacteristic(UUID.fromString(PenProtocol.CHAR_DATA_WRITE));
            BluetoothGattCharacteristic cN = ctrl.getCharacteristic(UUID.fromString(PenProtocol.CHAR_CONTROL_NOTIFY));
            BluetoothGattCharacteristic dN = data.getCharacteristic(UUID.fromString(PenProtocol.CHAR_DATA_NOTIFY));
            connectedName = safeName(g.getDevice());
            beginNotify(g, cN, dN);
        }

        @Override public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int status) {
            String which = "CCCD";
            if (d != null && d.getCharacteristic() != null) {
                String u = d.getCharacteristic().getUuid().toString();
                if (u.contains("fff2")) which = "FFF2";
                else if (u.contains("ffe2")) which = "FFE2";
            }
            if (status == BluetoothGatt.GATT_SUCCESS) log(which + " notify CCCD ok");
            else log(which + " notify CCCD status=" + status);
            writeNextCccd(g);
        }

        @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic ch) {
            byte[] v = ch.getValue();
            if (v != null) notifies.offer(v);
        }
    };

    @SuppressLint("MissingPermission")
    private void startDiscover(BluetoothGatt g, String reason) {
        if (g == null) return;
        if (!discoverStarted.compareAndSet(false, true)) {
            log("discover already started, skip (" + reason + ")");
            return;
        }
        main.removeCallbacks(discoverFallback);
        log(reason);
        if (!g.discoverServices()) {
            discoverStarted.set(false);
            log("discoverServices returned false");
        }
    }

    @SuppressLint("MissingPermission")
    private void beginNotify(BluetoothGatt g, BluetoothGattCharacteristic ctrlNotify,
            BluetoothGattCharacteristic dataNotify) {
        pendingCccd.clear();
        cccdRetries = 0;
        if (ctrlNotify != null) pendingCccd.add(ctrlNotify);
        if (dataNotify != null) pendingCccd.add(dataNotify);
        if (pendingCccd.isEmpty()) {
            log("notify characteristics missing");
            markReady();
            return;
        }
        writeNextCccd(g);
    }

    @SuppressLint("MissingPermission")
    private void writeNextCccd(BluetoothGatt g) {
        if (g == null) return;
        if (pendingCccd.isEmpty()) {
            markReady();
            return;
        }
        BluetoothGattCharacteristic ch = pendingCccd.remove(0);
        g.setCharacteristicNotification(ch, true);
        BluetoothGattDescriptor d = ch.getDescriptor(CCCD);
        if (d == null) {
            log("notify CCCD missing, continuing");
            writeNextCccd(g);
            return;
        }
        d.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
        if (!g.writeDescriptor(d)) {
            if (cccdRetries < 2) {
                cccdRetries++;
                pendingCccd.add(0, ch);
                main.removeCallbacks(cccdRetry);
                main.postDelayed(cccdRetry, 200);
            } else {
                log("writeDescriptor failed, skipping");
                cccdRetries = 0;
                writeNextCccd(g);
            }
            return;
        }
        cccdRetries = 0;
    }

    private void markReady() {
        if (ready) return;
        ready = true;
        log("notifies enabled, ready");
        final String name = connectedName;
        main.post(new Runnable() { public void run() { listener.onConnected(name); } });
    }

    private void log(final String s) {
        main.post(new Runnable() { public void run() { listener.log(s); } });
    }

    @SuppressLint("MissingPermission")
    /** Official model label for logs only: never the raw name, suffix, or address. */
    private static String safeName(BluetoothDevice d) {
        try {
            return PenProtocol.displayPenName(d.getName());
        } catch (Exception e) {
            return "(device)";
        }
    }
}
