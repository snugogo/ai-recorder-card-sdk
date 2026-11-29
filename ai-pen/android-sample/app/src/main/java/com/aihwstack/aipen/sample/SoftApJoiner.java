package com.aihwstack.aipen.sample;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.wifi.WifiConfiguration;
import android.net.wifi.WifiManager;
import android.net.wifi.WifiNetworkSpecifier;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Joins the pen's SoftAP. The Wi-Fi password is never written to the log.
 * On Android 10+ the system shows a confirmation dialog; the user must accept it.
 */
public final class SoftApJoiner {

    public interface Bound {
        Network network();
        void close();
    }

    private SoftApJoiner() {}

    public static Bound join(Context ctx, String ssid, String password, long timeoutMs) throws IOException {
        if (ssid == null || ssid.length() == 0 || password == null) {
            throw new IOException("SoftAP parameters missing");
        }
        if (Build.VERSION.SDK_INT >= 29) return joinQ(ctx, ssid, password, timeoutMs);
        return joinLegacy(ctx, ssid, password);
    }

    @android.annotation.TargetApi(29)
    private static Bound joinQ(Context ctx, String ssid, String password, long timeoutMs) throws IOException {
        final ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
        WifiNetworkSpecifier spec = new WifiNetworkSpecifier.Builder()
                .setSsid(ssid)
                .setWpa2Passphrase(password)
                .build();
        NetworkRequest req = new NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .setNetworkSpecifier(spec)
                .build();
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicReference<Network> net = new AtomicReference<>();
        final AtomicReference<IOException> err = new AtomicReference<>();
        ConnectivityManager.NetworkCallback cb = new ConnectivityManager.NetworkCallback() {
            @Override public void onAvailable(Network network) {
                net.set(network);
                try { cm.bindProcessToNetwork(network); } catch (Exception ignored) {}
                latch.countDown();
            }
            @Override public void onUnavailable() {
                err.set(new IOException("SoftAP join was not confirmed (user cancelled or timed out)"));
                latch.countDown();
            }
        };
        cm.requestNetwork(req, cb, new Handler(Looper.getMainLooper()));
        try {
            if (!latch.await(timeoutMs, TimeUnit.MILLISECONDS)) {
                cm.unregisterNetworkCallback(cb);
                throw new IOException("timed out waiting for SoftAP");
            }
        } catch (InterruptedException e) {
            cm.unregisterNetworkCallback(cb);
            throw new IOException("interrupted");
        }
        if (err.get() != null) {
            try { cm.unregisterNetworkCallback(cb); } catch (Exception ignored) {}
            throw err.get();
        }
        final ConnectivityManager.NetworkCallback hold = cb;
        return new Bound() {
            public Network network() { return net.get(); }
            public void close() {
                try { cm.bindProcessToNetwork(null); } catch (Exception ignored) {}
                try { cm.unregisterNetworkCallback(hold); } catch (Exception ignored) {}
            }
        };
    }

    @SuppressWarnings("deprecation")
    private static Bound joinLegacy(Context ctx, String ssid, String password) throws IOException {
        WifiManager wm = (WifiManager) ctx.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        if (wm == null) throw new IOException("no WifiManager");
        WifiConfiguration conf = new WifiConfiguration();
        conf.SSID = "\"" + ssid + "\"";
        conf.preSharedKey = "\"" + password + "\"";
        int id = wm.addNetwork(conf);
        if (id < 0) throw new IOException("addNetwork failed");
        wm.disconnect();
        if (!wm.enableNetwork(id, true)) throw new IOException("enableNetwork failed");
        wm.reconnect();
        final int netId = id;
        return new Bound() {
            public Network network() { return null; }
            public void close() {
                try { wm.removeNetwork(netId); } catch (Exception ignored) {}
            }
        };
    }
}
