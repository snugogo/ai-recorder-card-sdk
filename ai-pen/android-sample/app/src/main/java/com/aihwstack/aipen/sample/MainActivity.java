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
    private ArrayAdapter<String> adapter;
    private PenBleClient client;
    private BluetoothLeScanner scanner;
    private PenProtocol.FileEntry selected;
    private int selectedIndex = -1;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        status = findViewById(R.id.status);
        logView = findViewById(R.id.log);
        ListView list = findViewById(R.id.files);
        adapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_single_choice, new ArrayList<String>());
        list.setAdapter(adapter);
        list.setChoiceMode(ListView.CHOICE_MODE_SINGLE);
        list.setOnItemClickListener((p, v, i, id) -> {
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
            } catch (Exception e) { log("list: " + e.getMessage()); }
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
        } catch (Exception e) { log("BLE download: " + e.getMessage()); }
    }

    private void wifiDownload() {
        PenProtocol.FileEntry f = selected;
        if (f == null) { log("select a file first"); return; }
        TransferParams params = null;
        SoftApJoiner.Bound bound = null;
        try {
            params = client.wifiOnAndReadParams();
            log("joining SoftAP read from the pen (system may ask you to confirm)");
            bound = SoftApJoiner.join(this, params.ssid, params.wifiPassword, 60_000);
            File dest = new File(getExternalFilesDir("downloads"), f.name);
            FtpPassiveClient.retr(params.ftp(), f.name, dest, 15_000, (got, total) ->
                    main.post(() -> onProgress("FTP", (int) Math.min(got, Integer.MAX_VALUE), (int) f.size)));
            log("FTP saved " + dest.getName() + " (" + dest.length() + " bytes)");
        } catch (Exception e) {
            // Class name only: socket errors often embed the FTP host and port.
            log("Wi-Fi / FTP failed (" + e.getClass().getSimpleName() + ")");
        } finally {
            if (bound != null) bound.close();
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
        log("scanning for AI PEN…");
        scanner.startScan(scanCb);
        main.postDelayed(this::stopScan, 12_000);
    }

    @SuppressLint("MissingPermission")
    private void stopScan() {
        if (scanner != null) {
            try { scanner.stopScan(scanCb); } catch (Exception ignored) {}
        }
    }

    private final ScanCallback scanCb = new ScanCallback() {
        @SuppressLint("MissingPermission")
        @Override public void onScanResult(int callbackType, ScanResult result) {
            BluetoothDevice d = result.getDevice();
            String name = d.getName();
            if (!PenProtocol.isPenName(name)) return;
            log("found " + name);
            stopScan();
            client.connect(d);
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
        });
    }

    @Override public void onConnected(String name) {
        status.setText("Connected · " + name);
        log("connected " + name);
        io.execute(() -> {
            try {
                client.setClockNow();
                int bat = client.battery();
                String fw = client.firmware();
                log("battery=" + bat + "% firmware=" + fw);
                client.listFiles();
            } catch (Exception e) { log("info: " + e.getMessage()); }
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
        }
    }

    @Override public void onProgress(String label, int got, int total) {
        status.setText(label + " " + got + (total > 0 ? "/" + total : ""));
    }
}
