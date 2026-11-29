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
 * It will not send delete / format / reset / power-off / OTA frames.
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
            int expected = -1;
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
                    if (f.first) expected = f.count;
                    out.addAll(PenProtocol.parseEntries(f.body));
                    if (f.last || (expected >= 0 && out.size() >= expected)) break;
                }
            }
            final List<PenProtocol.FileEntry> copy = new ArrayList<>(out);
            main.post(new Runnable() { public void run() { listener.onFiles(copy); } });
            return out;
        }
    }); }

    public File downloadBle(final PenProtocol.FileEntry file, final File dest) throws Exception {
        return run(new Callable<File>() {
            public File call() throws Exception {
                write(ctrlWrite, PenProtocol.getFile(file.name, 0, PenProtocol.GET_START));
                PenProtocol.GetReply reply = null;
                long until = System.currentTimeMillis() + 4000;
                while (System.currentTimeMillis() < until) {
                    byte[] n = notifies.poll(400, TimeUnit.MILLISECONDS);
                    if (n == null) continue;
                    Object p = PenProtocol.parse(n);
                    if (p instanceof PenProtocol.ControlMessage) {
                        PenProtocol.ControlMessage m = (PenProtocol.ControlMessage) p;
                        if (m.cmd == PenProtocol.GET_FILE) {
                            reply = PenProtocol.parseGetReply(m.body);
                            break;
                        }
                    }
                }
                if (reply == null || !reply.exists) throw new IOException("file not on device");
                int packets = reply.packets;
                File parent = dest.getParentFile();
                if (parent != null && !parent.exists() && !parent.mkdirs()) throw new IOException("mkdir");
                FileOutputStream fos = new FileOutputStream(dest);
                try {
                    int next = 0;
                    long waitUntil = System.currentTimeMillis() + 8000;
                    while (next < packets) {
                        byte[] n = notifies.poll(1000, TimeUnit.MILLISECONDS);
                        if (n == null) {
                            if (System.currentTimeMillis() > waitUntil) throw new IOException("download stalled");
                            write(ctrlWrite, PenProtocol.resume(next));
                            continue;
                        }
                        Object p = PenProtocol.parse(n);
                        if (!(p instanceof PenProtocol.DataPacket)) continue;
                        PenProtocol.DataPacket d = (PenProtocol.DataPacket) p;
                        if (!d.crcOk) continue;
                        if (d.index != next) {
                            write(ctrlWrite, PenProtocol.resume(next));
                            continue;
                        }
                        fos.write(d.data);
                        next++;
                        waitUntil = System.currentTimeMillis() + 8000;
                        final int got = next, tot = packets;
                        main.post(new Runnable() { public void run() { listener.onProgress("BLE", got, tot); } });
                    }
                } finally {
                    fos.close();
                }
                return dest;
            }
        });
    }

    /** Switch SoftAP on and read SSID / passwords / FTP parameters. Those values are not logged. */
    public TransferParams wifiOnAndReadParams() throws Exception {
        return run(new Callable<TransferParams>() {
            public TransferParams call() throws Exception {
                PenProtocol.ControlMessage st = request(PenProtocol.frame(PenProtocol.REC_STATE));
                if (st.body.length > 0 && (st.body[0] & 0xFF) != 0) {
                    throw new IOException("pen is not idle; do not switch Wi-Fi on while recording");
                }
                write(ctrlWrite, PenProtocol.wifiPower(true));
                boolean on = false;
                long until = System.currentTimeMillis() + 8000;
                while (System.currentTimeMillis() < until) {
                    PenProtocol.ControlMessage m = pollControl(500);
                    if (m != null && m.cmd == PenProtocol.WIFI_POWER && m.body.length >= 2
                            && (m.body[0] & 0xFF) == 1 && (m.body[1] & 0xFF) == 1) {
                        on = true;
                        break;
                    }
                }
                if (!on) throw new IOException("Wi-Fi on was not confirmed");
                String ssid = PenProtocol.text(request(PenProtocol.frame(PenProtocol.WIFI_SSID)).body);
                String wifiPass = PenProtocol.unxor(request(PenProtocol.frame(PenProtocol.WIFI_PASS)).body);
                String host = PenProtocol.text(request(PenProtocol.frame(PenProtocol.FTP_HOST)).body);
                String portText = PenProtocol.text(request(PenProtocol.frame(PenProtocol.FTP_PORT)).body);
                String user = PenProtocol.text(request(PenProtocol.frame(PenProtocol.FTP_USER)).body);
                String ftpPass = PenProtocol.unxor(request(PenProtocol.frame(PenProtocol.FTP_PASS)).body);
                int port = 0;
                try { port = Integer.parseInt(portText.trim()); } catch (Exception ignored) {}
                TransferParams p = new TransferParams(ssid, wifiPass, host, port, user, ftpPass);
                log("Wi-Fi on: " + p.describe());
                if (!p.ready()) throw new IOException("transfer parameters incomplete");
                return p;
            }
        });
    }

    public void wifiOff() {
        try {
            run(new Callable<Void>() {
                public Void call() throws Exception {
                    write(ctrlWrite, PenProtocol.wifiPower(false));
                    pollControl(3000);
                    return null;
                }
            });
        } catch (Exception e) {
            log("Wi-Fi off: " + e.getMessage());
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
                    pollControl(2000);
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
        PenProtocol.ControlMessage m = pollControl(CMD_MS);
        if (m == null) throw new IOException("no reply for 0x" + Integer.toHexString(frame[2] & 0xFF));
        return m;
    }

    private PenProtocol.ControlMessage pollControl(long ms) throws InterruptedException {
        long until = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < until) {
            byte[] n = notifies.poll(Math.max(50, until - System.currentTimeMillis()), TimeUnit.MILLISECONDS);
            if (n == null) continue;
            Object p = PenProtocol.parse(n);
            if (p instanceof PenProtocol.ControlMessage) return (PenProtocol.ControlMessage) p;
        }
        return null;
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
                log("GATT connected, discovering");
                if (Build.VERSION.SDK_INT >= 21) g.requestMtu(508);
                g.discoverServices();
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                ready = false;
                main.post(new Runnable() { public void run() { listener.onDisconnected(); } });
            }
        }

        @SuppressLint("MissingPermission")
        @Override public void onMtuChanged(BluetoothGatt g, int mtu, int status) {
            log("MTU " + mtu);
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
            enableNotify(g, cN);
            enableNotify(g, dN);
            ready = true;
            final String name = safeName(g.getDevice());
            main.post(new Runnable() { public void run() { listener.onConnected(name); } });
        }

        @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic ch) {
            byte[] v = ch.getValue();
            if (v != null) notifies.offer(v);
        }
    };

    @SuppressLint("MissingPermission")
    private void enableNotify(BluetoothGatt g, BluetoothGattCharacteristic ch) {
        if (ch == null) return;
        g.setCharacteristicNotification(ch, true);
        BluetoothGattDescriptor d = ch.getDescriptor(CCCD);
        if (d != null) {
            d.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
            g.writeDescriptor(d);
            try { Thread.sleep(200); } catch (InterruptedException ignored) {}
        }
    }

    private void log(final String s) {
        main.post(new Runnable() { public void run() { listener.log(s); } });
    }

    @SuppressLint("MissingPermission")
    private static String safeName(BluetoothDevice d) {
        try {
            String n = d.getName();
            return (n == null || n.length() == 0) ? "(unnamed)" : n;
        } catch (Exception e) {
            return "(device)";
        }
    }
}
