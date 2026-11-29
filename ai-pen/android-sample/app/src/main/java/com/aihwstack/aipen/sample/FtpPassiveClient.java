package com.aihwstack.aipen.sample;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Minimal FTP RETR in passive mode. Credentials are supplied by the caller
 * (read over BLE). This class never logs the username or password.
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

    public static void retr(Credentials cred, String remoteName, File dest, int timeoutMs, Progress progress)
            throws IOException {
        if (cred == null || isBlank(cred.host) || isBlank(cred.user) || cred.password == null) {
            throw new IOException("FTP credentials missing; they must be read from the device over BLE");
        }
        Socket ctrl = new Socket();
        try {
            ctrl.connect(new InetSocketAddress(cred.host, cred.port), timeoutMs);
            ctrl.setSoTimeout(timeoutMs);
            BufferedReader in = new BufferedReader(new InputStreamReader(ctrl.getInputStream(), StandardCharsets.US_ASCII));
            OutputStream out = ctrl.getOutputStream();
            expect(in, 220);
            write(out, "USER " + cred.user);
            expect(in, 331);
            write(out, "PASS " + cred.password);
            expect(in, 230);
            write(out, "TYPE I");
            expect(in, 200);
            write(out, "PASV");
            String pasv = expect(in, 227);
            Matcher m = PASV.matcher(pasv);
            if (!m.find()) throw new IOException("PASV reply had no host/port");
            String dataHost = m.group(1) + "." + m.group(2) + "." + m.group(3) + "." + m.group(4);
            int dataPort = Integer.parseInt(m.group(5)) * 256 + Integer.parseInt(m.group(6));
            Socket data = new Socket();
            try {
                data.connect(new InetSocketAddress(dataHost, dataPort), timeoutMs);
                data.setSoTimeout(timeoutMs);
                write(out, "RETR " + remoteName);
                expect(in, 150, 125);
                long got = 0;
                File parent = dest.getParentFile();
                if (parent != null && !parent.exists() && !parent.mkdirs()) {
                    throw new IOException("cannot create " + parent);
                }
                try (InputStream raw = data.getInputStream(); FileOutputStream fos = new FileOutputStream(dest)) {
                    byte[] buf = new byte[16 * 1024];
                    int n;
                    while ((n = raw.read(buf)) >= 0) {
                        if (n == 0) continue;
                        fos.write(buf, 0, n);
                        got += n;
                        if (progress != null) progress.onProgress(got, -1);
                    }
                }
                expect(in, 226);
            } finally {
                try { data.close(); } catch (IOException ignored) {}
            }
            write(out, "QUIT");
        } finally {
            try { ctrl.close(); } catch (IOException ignored) {}
        }
    }

    private static void write(OutputStream out, String line) throws IOException {
        out.write((line + "\r\n").getBytes(StandardCharsets.US_ASCII));
        out.flush();
    }

    private static String expect(BufferedReader in, int... codes) throws IOException {
        String last = null;
        while (true) {
            String line = in.readLine();
            if (line == null) throw new IOException("FTP control closed");
            last = line;
            if (line.length() >= 4 && line.charAt(3) == '-') continue;
            int c = 0;
            try { c = Integer.parseInt(line.substring(0, 3)); } catch (Exception e) {
                throw new IOException("bad FTP reply");
            }
            for (int want : codes) if (c == want) return last;
            throw new IOException("FTP reply " + c);
        }
    }

    private static boolean isBlank(String s) { return s == null || s.trim().isEmpty(); }
}
