package com.aihwstack.aipen.sample;

/** SoftAP + FTP parameters read from the pen over BLE. Do not log any of these values. */
public final class TransferParams {
    public final String ssid;
    public final String wifiPassword;
    public final String ftpHost;
    public final int ftpPort;
    public final String ftpUser;
    public final String ftpPassword;

    public TransferParams(String ssid, String wifiPassword, String ftpHost, int ftpPort,
                          String ftpUser, String ftpPassword) {
        this.ssid = ssid;
        this.wifiPassword = wifiPassword;
        this.ftpHost = ftpHost;
        this.ftpPort = ftpPort;
        this.ftpUser = ftpUser;
        this.ftpPassword = ftpPassword;
    }

    public boolean ready() {
        return notBlank(ssid) && notBlank(wifiPassword) && notBlank(ftpHost)
                && !ftpHost.equals("0.0.0.0") && ftpPort > 0 && notBlank(ftpUser)
                && ftpPassword != null && !ftpPassword.isEmpty();
    }

    public FtpPassiveClient.Credentials ftp() {
        return new FtpPassiveClient.Credentials(ftpHost, ftpPort, ftpUser, ftpPassword);
    }

    /**
     * Safe for logs: whether each field was present.
     * Never the SSID, host, port, username or passwords.
     */
    public String describe() {
        return "ssid_set=" + notBlank(ssid)
                + " ftp_host_set=" + notBlank(ftpHost)
                + " ftp_port_set=" + (ftpPort > 0)
                + " user_set=" + notBlank(ftpUser)
                + " wifi_pass_set=" + notBlank(wifiPassword)
                + " ftp_pass_set=" + (ftpPassword != null && !ftpPassword.isEmpty());
    }

    private static boolean notBlank(String s) { return s != null && !s.trim().isEmpty(); }
}
