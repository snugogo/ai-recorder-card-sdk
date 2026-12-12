package com.aihwstack.aipen.sample;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.wifi.WifiConfiguration;
import android.net.wifi.WifiManager;
import android.net.wifi.WifiNetworkSpecifier;
import android.os.Build;

import java.io.IOException;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import javax.net.SocketFactory;

/*
 * SoftAP join extracted from the MIT-licensed airec-pen plugin
 * (AirecPenPlugin.java: joinQ, joinLegacy, leave). Capacitor PluginCall /
 * @PluginMethod and transcode / Opus paths were stripped. Sockets use
 * Network.getSocketFactory(); this class does not call bindProcessToNetwork.
 *
 * Copyright (c) 2026 PINGOOD TECHNOLOGY CO. LIMITED / AIHWStack
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 *
 * Field notes from the plugin (2026-10-18, MI 6 / fw 1.2.0): the hotspot has
 * no internet, so MIUI hops back to the home Wi-Fi when it can; sockets are
 * therefore bound to the hotspot Network rather than relying on the default
 * route. SSID, password, host and banner are never written to the log.
 */
public final class SoftApJoiner {

    public interface Bound {
        Network network();
        SocketFactory socketFactory();
        void close();
    }

    private SoftApJoiner() {}

    public static Bound join(Context ctx, String ssid, String password, long timeoutMs,
            String ftpHost, int ftpPort) throws IOException {
        if (ssid == null || ssid.length() == 0 || password == null) {
            throw new IOException("SoftAP parameters missing");
        }
        if (ftpHost == null || ftpHost.trim().isEmpty() || ftpPort <= 0) {
            throw new IOException("FTP credentials missing");
        }
        Session session = new Session(ctx);
        try {
            int waitMs = (int) Math.min(Math.max(timeoutMs, 1), Integer.MAX_VALUE);
            Network n = Build.VERSION.SDK_INT >= 29
                    ? session.joinQ(ssid, password, waitMs)
                    : session.joinLegacy(ssid, password, ftpHost, waitMs);
            if (n == null) {
                session.leave();
                throw new IOException("timeout waiting for SoftAP");
            }
            try {
                FtpPassiveClient.probe(n.getSocketFactory(), ftpHost, ftpPort, 4000);
            } catch (IOException e) {
                session.leave();
                throw e;
            }
            return session.bind(n);
        } catch (InterruptedException e) {
            session.leave();
            Thread.currentThread().interrupt();
            throw new IOException("timeout waiting for SoftAP");
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            session.leave();
            throw new IOException(reasonOf(e));
        }
    }

    private static String reasonOf(Exception e) {
        if (e instanceof SocketTimeoutException) return "timeout waiting for SoftAP";
        if (e instanceof ConnectException) return "ftp connect refused";
        return "timeout waiting for SoftAP";
    }

    /** Session state mirrors the plugin (netCb, added/used/prev net ids). */
    private static final class Session {
        private final Context app;
        private ConnectivityManager.NetworkCallback netCb;
        private int addedNetId = -1, usedNetId = -1, prevNetId = -1;

        Session(Context ctx) {
            this.app = ctx.getApplicationContext();
        }

        Bound bind(final Network network) {
            return new Bound() {
                public Network network() { return network; }
                public SocketFactory socketFactory() { return network.getSocketFactory(); }
                public void close() { leave(); }
            };
        }

        @android.annotation.TargetApi(29)
        Network joinQ(String ssid, String pass, int timeoutMs) throws InterruptedException, IOException {
            ConnectivityManager cm = (ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) throw new IOException("timeout waiting for SoftAP");
            WifiNetworkSpecifier.Builder b = new WifiNetworkSpecifier.Builder().setSsid(ssid);
            if (pass != null && !pass.isEmpty()) b.setWpa2Passphrase(pass);
            NetworkRequest req = new NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .setNetworkSpecifier(b.build())
                    .build();
            final CountDownLatch done = new CountDownLatch(1);
            final Network[] got = new Network[1];
            netCb = new ConnectivityManager.NetworkCallback() {
                @Override public void onAvailable(Network network) { got[0] = network; done.countDown(); }
                @Override public void onUnavailable() { done.countDown(); }
            };
            cm.requestNetwork(req, netCb);
            // the system shows a "connect to device" dialog; the user needs time to answer it
            done.await(Math.max(timeoutMs, 60000), TimeUnit.MILLISECONDS);
            return got[0];
        }

        @SuppressWarnings("deprecation")
        Network joinLegacy(String ssid, String pass, String host, int timeoutMs)
                throws InterruptedException, IOException {
            WifiManager wm = (WifiManager) app.getSystemService(Context.WIFI_SERVICE);
            ConnectivityManager cm = (ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (wm == null || cm == null) throw new IOException("timeout waiting for SoftAP");
            if (!wm.isWifiEnabled()) {
                try { wm.setWifiEnabled(true); } catch (Exception ignored) {}
            }
            String q = "\"" + ssid + "\"";
            try {
                prevNetId = wm.getConnectionInfo() != null ? wm.getConnectionInfo().getNetworkId() : -1;
            } catch (Exception e) {
                prevNetId = -1;
            }
            int id = -1;
            try {
                List<WifiConfiguration> list = wm.getConfiguredNetworks();
                if (list != null) {
                    for (WifiConfiguration c : list) {
                        if (q.equals(c.SSID)) { id = c.networkId; break; }
                    }
                }
            } catch (SecurityException ignored) { /* not allowed to list: add our own */ }
            if (id < 0) {
                WifiConfiguration c = new WifiConfiguration();
                c.SSID = q;
                if (pass != null && !pass.isEmpty()) c.preSharedKey = "\"" + pass + "\"";
                else c.allowedKeyManagement.set(WifiConfiguration.KeyMgmt.NONE);
                id = wm.addNetwork(c);
                addedNetId = id;
            }
            if (id < 0) return null;
            usedNetId = id;
            if (prevNetId == id) prevNetId = -1;
            wm.disconnect();
            wm.enableNetwork(id, true);
            wm.reconnect();
            int dot = host.lastIndexOf('.');
            if (dot <= 0) throw new IOException("FTP credentials missing");
            String prefix = host.substring(0, dot + 1);
            long end = System.currentTimeMillis() + timeoutMs;
            while (System.currentTimeMillis() < end) {
                Network[] nets = cm.getAllNetworks();
                if (nets != null) {
                    for (Network n : nets) {
                        NetworkCapabilities nc = cm.getNetworkCapabilities(n);
                        LinkProperties lp = cm.getLinkProperties(n);
                        if (nc == null || lp == null || !nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) continue;
                        for (LinkAddress la : lp.getLinkAddresses()) {
                            InetAddress a = la.getAddress();
                            if (a != null && a.getHostAddress() != null && a.getHostAddress().startsWith(prefix)) {
                                return n;
                            }
                        }
                    }
                }
                Thread.sleep(400);
            }
            return null;
        }

        @SuppressWarnings("deprecation")
        synchronized void leave() {
            try {
                if (netCb != null) {
                    ConnectivityManager cm = (ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
                    if (cm != null) cm.unregisterNetworkCallback(netCb);
                }
            } catch (Exception ignored) {}
            netCb = null;
            if (Build.VERSION.SDK_INT < 29 && usedNetId >= 0) {
                try {
                    WifiManager wm = (WifiManager) app.getSystemService(Context.WIFI_SERVICE);
                    if (wm != null) {
                        if (addedNetId >= 0) wm.removeNetwork(addedNetId);
                        else wm.disableNetwork(usedNetId);
                        if (prevNetId >= 0) wm.enableNetwork(prevNetId, true);
                        // re-enable everything else enableNetwork(id, true) switched off
                        try {
                            List<WifiConfiguration> list = wm.getConfiguredNetworks();
                            if (list != null) {
                                for (WifiConfiguration c : list) {
                                    if (c.networkId != usedNetId) wm.enableNetwork(c.networkId, false);
                                }
                            }
                        } catch (SecurityException ignored) {}
                        wm.reconnect();
                    }
                } catch (Exception ignored) {}
            }
            addedNetId = -1;
            usedNetId = -1;
            prevNetId = -1;
        }
    }
}
