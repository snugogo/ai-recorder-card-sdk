package com.aihwstack.aipen.sample;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.ListView;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Sample UI: scan / connect, list, Bluetooth download, Wi-Fi on + FTP.
 * Credentials are never written to the log view.
 */
public class MainActivity extends Activity implements PenBleClient.Listener {

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final List<PenProtocol.FileEntry> files = new ArrayList<>();
    private final StringBuilder logBuf = new StringBuilder();

    private TextView status;
    private TextView logView;
    private ListView fileList;
    private ArrayAdapter<String> adapter;
    private PenBleClient client;
    private BluetoothLeScanner scanner;
    private PenProtocol.FileEntry selected;
    private int selectedIndex = -1;
    private boolean scanFoundPen;
    private final Runnable scanTimeout = this::onScanWindowEnded;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        status = findViewById(R.id.status);
        logView = findViewById(R.id.log);
        fileList = findViewById(R.id.files);
        adapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_single_choice, new ArrayList<String>());
        fileList.setAdapter(adapter);
        fileList.setChoiceMode(ListView.CHOICE_MODE_SINGLE);
        fileList.setOnItemClickListener((p, v, i, id) -> {
            if (i >= 0 && i < files.size()) {
                selectedIndex = i;
                selected = files.get(i);
                log("selected " + selected.name + " (" + selected.size + " bytes)");
            }
        });
        client = new PenBleClient(this, this);
        ((Button) findViewById(R.id.btnScan)).setOnClickListener(v -> startScanOrConnect());
        ((Button) findViewById(R.id.btnList)).setOnClickListener(v -> io.execute(() -> {
            try {
                client.setClockNow();
                int bat = client.battery();
                String fw = client.firmware();
                List<PenProtocol.FileEntry> got = client.listFiles();
                log("battery=" + bat + "% firmware=" + fw + " files=" + got.size());
            } catch (Exception e) { log("list: " + safeErr(e)); }
        }));
        ((Button) findViewById(R.id.btnBle)).setOnClickListener(v -> io.execute(this::bleDownload));
        ((Button) findViewById(R.id.btnWifi)).setOnClickListener(v -> io.execute(this::wifiDownload));
        requestPerms();
    }

    @Override protected void onDestroy() {
        stopScan();
        client.close();
        io.shutdownNow();
        super.onDestroy();
    }

    private void bleDownload() {
        PenProtocol.FileEntry f = selected;
        if (f == null) { log("select a file first"); return; }
        File dest = new File(getExternalFilesDir("downloads"), f.name);
        try {
            client.downloadBle(f, dest);
            log("BLE saved " + dest.getName() + " (" + dest.length() + " bytes)");
        } catch (Exception e) { log("BLE download: " + safeErr(e)); }
    }

    private void wifiDownload() {
        PenProtocol.FileEntry f = selected;
        if (f == null) { log("select a file first"); return; }
        TransferParams params = null;
        SoftApJoiner.Bound bound = null;
        try {
            params = client.wifiOnAndReadParams();
            if (params == null) {
                // not idle / 0x87 unconfirmed / FTP credentials missing already logged.
                // finally wifiOff runs only if 0x87-on was actually sent.
                return;
            }
            log("joining SoftAP read from the pen (system may ask you to confirm)");
            bound = SoftApJoiner.join(this, params.ssid, params.wifiPassword, 60_000,
                    params.ftpHost, params.ftpPort);
            log("SoftAP joined, network=" + (bound.network() != null));
            File dest = new File(getExternalFilesDir("downloads"), f.name);
            FtpPassiveClient.retr(params.ftp(), f.name, dest, 15_000, (got, total) ->
                    main.post(() -> onProgress("FTP", (int) Math.min(got, Integer.MAX_VALUE), (int) f.size)),
                    bound.socketFactory(), f.size);
            log("FTP saved " + dest.getName() + " (" + dest.length() + " bytes)");
        } catch (Exception e) {
            // Reason codes after redacting any host / user / password / IP the exception may carry.
            log("Wi-Fi / FTP failed (" + safeErr(e) + ")");
        } finally {
            if (bound != null) bound.close();
            // wifiOff no-ops unless 0x87-on was sent (covers an attempted SoftAP session too).
            client.wifiOff();
        }
    }

    @SuppressLint("MissingPermission")
    private void startScanOrConnect() {
        if (!requestPerms()) return;
        BluetoothAdapter ad = BluetoothAdapter.getDefaultAdapter();
        if (ad == null || !ad.isEnabled()) { log("enable Bluetooth"); return; }
        stopScan();
        scanner = ad.getBluetoothLeScanner();
        if (scanner == null) { log("no LE scanner"); return; }
        scanFoundPen = false;
        log("scanning for AI PEN…");
        try {
            scanner.startScan(scanCb);
        } catch (SecurityException e) {
            log("scan refused: " + e.getClass().getSimpleName() + " (need location permission)");
            return;
        } catch (Exception e) {
            log("scan failed: " + e.getClass().getSimpleName());
            return;
        }
        main.removeCallbacks(scanTimeout);
        main.postDelayed(scanTimeout, 12_000);
    }

    @SuppressLint("MissingPermission")
    private void stopScan() {
        main.removeCallbacks(scanTimeout);
        if (scanner != null) {
            try { scanner.stopScan(scanCb); } catch (Exception ignored) {}
        }
    }

    private void onScanWindowEnded() {
        stopScan();
        if (!scanFoundPen) {
            log("scan ended, no AI PEN found");
        }
    }

    private final ScanCallback scanCb = new ScanCallback() {
        @SuppressLint("MissingPermission")
        @Override public void onScanResult(int callbackType, ScanResult result) {
            BluetoothDevice d = result.getDevice();
            String name = d.getName();
            if (!PenProtocol.isPenName(name)) return;
            if (scanFoundPen) return;
            scanFoundPen = true;
            log("found " + PenProtocol.displayPenName(name));
            stopScan();
            client.connect(d);
        }

        @Override public void onScanFailed(int errorCode) {
            main.removeCallbacks(scanTimeout);
            log("scan failed, error " + errorCode);
        }
    };

    private boolean requestPerms() {
        List<String> need = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 31) {
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED)
                need.add(Manifest.permission.BLUETOOTH_SCAN);
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED)
                need.add(Manifest.permission.BLUETOOTH_CONNECT);
        } else if (Build.VERSION.SDK_INT >= 23) {
            if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED)
                need.add(Manifest.permission.ACCESS_FINE_LOCATION);
        }
        if (need.isEmpty()) return true;
        requestPermissions(need.toArray(new String[0]), 1);
        return false;
    }

    @Override public void log(final String line) {
        main.post(() -> {
            if (logBuf.length() > 8000) logBuf.delete(0, logBuf.length() - 4000);
            logBuf.append(line).append('\n');
            logView.setText(logBuf.toString());
            // keep the latest line visible
            if (logView.getLayout() != null) {
                int last = logView.getLayout().getLineTop(logView.getLineCount());
                int scroll = last - logView.getHeight();
                if (scroll > 0) logView.scrollTo(0, scroll);
            } else {
                logView.post(() -> {
                    if (logView.getLayout() == null) return;
                    int last = logView.getLayout().getLineTop(logView.getLineCount());
                    int scroll = last - logView.getHeight();
                    if (scroll > 0) logView.scrollTo(0, scroll);
                    else logView.scrollTo(0, 0);
                });
            }
        });
    }

    /** Class + message with SSID / host / user / password / IPv4 stripped. Prefer reason codes. */
    static String safeErr(Throwable e) {
        if (e == null) return "error";
        String cls = e.getClass().getSimpleName();
        String raw = e.getMessage();
        if (raw == null || raw.length() == 0) return cls;
        String m = redact(raw);
        if (m.length() > 160) m = m.substring(0, 160);
        return cls + ": " + m;
    }

    private static String redact(String s) {
        StringBuilder out = new StringBuilder(s.length());
        int i = 0;
        while (i < s.length()) {
            int ip = ipv4At(s, i);
            if (ip > i) {
                out.append("[ip]");
                i = ip;
                continue;
            }
            if (s.charAt(i) == '"') {
                int j = i + 1;
                while (j < s.length() && s.charAt(j) != '"') j++;
                if (j < s.length()) j++;
                out.append("\"...\"");
                i = j;
                continue;
            }
            out.append(s.charAt(i));
            i++;
        }
        String text = out.toString();
        text = hideLabeled(text, "ssid");
        text = hideLabeled(text, "password");
        text = hideLabeled(text, "passwd");
        text = hideLabeled(text, "pass");
        text = hideLabeled(text, "username");
        text = hideLabeled(text, "user");
        text = hideLabeled(text, "pwd");
        text = hideLabeled(text, "host");
        return text;
    }

    private static String hideLabeled(String s, String key) {
        String low = s.toLowerCase();
        String k = key.toLowerCase();
        int from = 0;
        StringBuilder out = new StringBuilder();
        while (from < s.length()) {
            int p = low.indexOf(k, from);
            if (p < 0) {
                out.append(s.substring(from));
                break;
            }
            out.append(s.substring(from, p));
            int i = p + k.length();
            while (i < s.length() && (s.charAt(i) == ' ' || s.charAt(i) == '\t')) i++;
            if (i < s.length() && (s.charAt(i) == '=' || s.charAt(i) == ':')) {
                i++;
                while (i < s.length() && (s.charAt(i) == ' ' || s.charAt(i) == '\t')) i++;
                while (i < s.length() && !isWs(s.charAt(i))) i++;
                out.append(s.substring(p, p + k.length()));
                out.append("=[redacted]");
                from = i;
            } else {
                out.append(s.substring(p, p + k.length()));
                from = p + k.length();
            }
        }
        return out.toString();
    }

    private static boolean isWs(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == ',';
    }

    /** Index after a dotted IPv4 (optional :port) starting at i, or i if none. */
    private static int ipv4At(String s, int i) {
        int p = i;
        int dots = 0;
        int digits = 0;
        while (p < s.length()) {
            char c = s.charAt(p);
            if (c >= '0' && c <= '9') {
                digits++;
                if (digits > 3) return i;
                p++;
            } else if (c == '.' && digits > 0) {
                dots++;
                if (dots > 3) return i;
                digits = 0;
                p++;
            } else {
                break;
            }
        }
        if (dots != 3 || digits == 0) return i;
        if (p < s.length() && s.charAt(p) == ':') {
            int q = p + 1;
            int n = 0;
            while (q < s.length() && s.charAt(q) >= '0' && s.charAt(q) <= '9') {
                q++;
                n++;
            }
            if (n > 0) p = q;
        }
        return p;
    }

    @Override public void onConnected(String name) {
        status.setText("Connected · " + PenProtocol.displayPenName(name));
        log("connected " + PenProtocol.displayPenName(name));
        io.execute(() -> {
            try {
                client.setClockNow();
                int bat = client.battery();
                String fw = client.firmware();
                log("battery=" + bat + "% firmware=" + fw);
                client.listFiles();
            } catch (Exception e) { log("info: " + safeErr(e)); }
        });
    }

    @Override public void onDisconnected() {
        status.setText("Disconnected");
        log("disconnected");
    }

    @Override public void onFiles(List<PenProtocol.FileEntry> list) {
        files.clear();
        files.addAll(list);
        adapter.clear();
        for (PenProtocol.FileEntry f : list) {
            adapter.add(f.name + "  " + f.size + " B  " + f.durationSec + "s");
        }
        adapter.notifyDataSetChanged();
        if (!list.isEmpty()) {
            selectedIndex = 0;
            selected = list.get(0);
            if (fileList != null) fileList.setItemChecked(0, true);
        }
    }

    @Override public void onProgress(String label, int got, int total) {
        status.setText(label + " " + got + (total > 0 ? "/" + total : ""));
    }
}
