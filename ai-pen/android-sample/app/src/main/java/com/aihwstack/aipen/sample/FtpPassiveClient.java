package com.aihwstack.aipen.sample;

import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.NoRouteToHostException;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.net.SocketFactory;

/*
 * Passive FTP RETR extracted from the MIT-licensed airec-pen plugin
 * (AirecPenPlugin.java: Ctl, probe, retr). Capacitor PluginCall /
 * notifyListeners / @PluginMethod were stripped. Sockets are created with
 * Network.getSocketFactory() only. Every transfer ends with QUIT and closes
 * sockets in finally. Credentials, host, banner and PASV addresses are never
 * written to the log; failures use redacted reason codes.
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
 * Field notes from the plugin (2026-10-18, MI 6 / fw 1.2.0): the FTP server
 * serves ONE session at a time and refuses every new connection while a stuck
 * one is open.
 */
public final class FtpPassiveClient {

    public interface Progress {
        void onProgress(long got, long announced);
    }

    public static final class Credentials {
        public final String host;
        public final int port;
        public final String user;
        public final String password;

        public Credentials(String host, int port, String user, String password) {
            this.host = host;
            this.port = port;
            this.user = user;
            this.password = password;
        }
    }

    private static final Pattern PASV = Pattern.compile(
            "(\\d+),(\\d+),(\\d+),(\\d+),(\\d+),(\\d+)");

    private FtpPassiveClient() {}

    /** Open a control connection long enough to read the banner, then QUIT. Banner text is discarded. */
    public static void probe(SocketFactory sf, String host, int port, int ms) throws IOException {
        if (sf == null) throw new IOException("ftp connect refused");
        if (isBlank(host) || port <= 0) throw new IOException("FTP credentials missing");
        Socket s = sf.createSocket();
        try {
            connect(s, host, port, ms, "ftp banner");
            s.setSoTimeout(ms);
            Ctl c = new Ctl(s);
            String banner = c.reply();
            if (Ctl.code(banner) != 220) throw new IOException("ftp banner");
            try { c.cmd("QUIT"); } catch (Exception ignored) {}
        } finally {
            try { s.close(); } catch (Exception ignored) {}
        }
    }

    public static long retr(Credentials cred, String remoteName, File dest, int timeoutMs,
            Progress progress, SocketFactory sf, long size) throws IOException {
        if (cred == null || isBlank(cred.host) || cred.port <= 0
                || isBlank(cred.user) || cred.password == null) {
            throw new IOException("FTP credentials missing");
        }
        if (sf == null) throw new IOException("ftp connect refused");
        if (remoteName == null || dest == null) throw new IOException("ftp retr");
        int connectMs = timeoutMs > 0 ? timeoutMs : 8000;
        int ioMs = Math.max(connectMs, 15000);
        Socket cs = sf.createSocket();
        Socket ds = null;
        Ctl c = null;
        long got = 0;
        try {
            connect(cs, cred.host, cred.port, connectMs, "ftp connect");
            cs.setSoTimeout(ioMs);
            c = new Ctl(cs);
            String l = c.reply();
            if (Ctl.code(l) != 220) throw new IOException("ftp banner");
            l = c.cmd("USER " + cred.user);
            if (Ctl.code(l) == 331) l = c.cmd("PASS " + cred.password);
            if (Ctl.code(l) != 230) throw new IOException("ftp login");
            l = c.cmd("TYPE I");
            if (Ctl.code(l) != 200) throw new IOException("ftp login");
            l = c.cmd("PASV");
            Matcher m = PASV.matcher(l);
            if (Ctl.code(l) != 227 || !m.find()) throw new IOException("ftp pasv");
            String dh = m.group(1) + "." + m.group(2) + "." + m.group(3) + "." + m.group(4);
            int dp = Integer.parseInt(m.group(5)) * 256 + Integer.parseInt(m.group(6));
            ds = sf.createSocket();
            connect(ds, dh, dp, connectMs, "ftp connect");
            ds.setSoTimeout(ioMs);
            l = c.cmd("RETR " + remoteName);
            int code = Ctl.code(l);
            if (code != 150 && code != 125) throw new IOException("ftp retr");
            File parent = dest.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs()) {
                throw new IOException("ftp retr");
            }
            long lastEv = 0;
            try (InputStream in = ds.getInputStream();
                 OutputStream os = new BufferedOutputStream(new FileOutputStream(dest), 256 * 1024)) {
                byte[] b = new byte[64 * 1024];
                int n;
                while ((n = in.read(b)) > 0) {
                    os.write(b, 0, n);
                    got += n;
                    long t = System.currentTimeMillis();
                    if (progress != null && t - lastEv > 250) {
                        lastEv = t;
                        progress.onProgress(got, size);
                    }
                }
            }
            try { ds.close(); } catch (Exception ignored) {}
            ds = null;
            try {
                l = c.reply();
                if (Ctl.code(l) != 226) {
                    /* plugin logged the reply; the sample does not */
                }
            } catch (IOException ignored) {}
            if (size >= 0 && got != size) throw new IOException("ftp retr");
            if (progress != null) progress.onProgress(got, size);
            return got;
        } finally {
            if (ds != null) try { ds.close(); } catch (Exception ignored) {}
            if (c != null) try { cs.setSoTimeout(2000); c.cmd("QUIT"); } catch (Exception ignored) {}
            try { cs.close(); } catch (Exception ignored) {}
        }
    }

    private static void connect(Socket s, String host, int port, int timeoutMs, String what) throws IOException {
        try {
            s.connect(new InetSocketAddress(host, port), timeoutMs);
        } catch (SocketTimeoutException e) {
            throw new IOException(what + " timeout");
        } catch (ConnectException e) {
            throw new IOException(what + " refused");
        } catch (NoRouteToHostException e) {
            throw new IOException(what + " refused");
        } catch (IOException e) {
            throw new IOException(what + " refused");
        }
    }

    /** Control-channel reader/writer from the plugin. Reply text is never logged. */
    static final class Ctl {
        final Socket s;
        final BufferedReader r;
        final OutputStream w;

        Ctl(Socket s) throws IOException {
            this.s = s;
            r = new BufferedReader(new InputStreamReader(s.getInputStream(), "ISO-8859-1"));
            w = s.getOutputStream();
        }

        String reply() throws IOException {
            String line = r.readLine();
            if (line == null) throw new IOException("ftp connection closed");
            if (line.length() > 3 && line.charAt(3) == '-') {
                String code = line.substring(0, 3);
                String l;
                do {
                    l = r.readLine();
                    if (l == null) throw new IOException("ftp connection closed");
                } while (!(l.startsWith(code) && l.length() > 3 && l.charAt(3) == ' '));
                return l;
            }
            return line;
        }

        String cmd(String c) throws IOException {
            w.write((c + "\r\n").getBytes("ISO-8859-1"));
            w.flush();
            return reply();
        }

        static int code(String l) {
            try { return Integer.parseInt(l.substring(0, 3)); } catch (Exception e) { return -1; }
        }
    }

    private static boolean isBlank(String s) { return s == null || s.trim().isEmpty(); }
}
