# Tested on a real AI PEN (CW-P08)

Date: 2026-11-29 (Asia/Shanghai)  
Unit: AI PEN (CW-P08), advertised name `AI PEN`. Phone: Xiaomi MI 6 (Android 9). Official app `com.aihwstack.airecorder.demo` 1.1.33-pro (versionCode 156), used only to show the protocol path. This is not the sample APK from this folder. That sample APK has not been built from `android-sample/` and has not been retested on this phone.

This page records behaviour we have seen on a real unit. It contains no passwords, keys or full logs.

## Firmware and connection

| Date | Firmware | Result |
|---|---|---|
| 2026-10-18 and 2026-11-09 | 1.2.0 (string `120`) | Open GATT once the service UUIDs are known; no pairing; no mandatory device authentication. The "verify within one second of connect" rule was not enforced. SoftAP / FTP passwords use a per-byte XOR, not AES. FTP has no TLS. On 2026-11-09 a file of about 9.4 MB took about 14.2 seconds over FTP (around 643 KB/s). Recordings were transferred as stored (that sample was MP3). |
| 2026-11-28 | 1.2.6 (string `126`) | The one-second rule was still not enforced. Draft command `0x12`, marked unsupported in the draft, produced no reply. The extra 14 bytes on `0x91` were not checked. `0x82` produced a reply, but the observed behaviour was deterministic and the algorithm is unpublished, so this is not device authentication. |
| 2026-11-29 | 1.2.6, the bench unit | The official app showed: connected · CW-P08, battery 71%, remaining storage "—", firmware 1.2.6. The list showed 12 recordings, then 13 after a refresh. |

## Demo on 2026-11-29 (CW-P08 only in the download flow)

A CB08 also appeared on the scan page because it was nearby. The demo connected only to the bench unit.

- After connect, the recordings list and the Device tab showed battery, firmware 1.2.6 and remaining storage as "—".
- After refresh, a new recording appeared: 2026-11-29 11:59, 1 second, 4 KB, with a Download action.
- Tapping Download showed progress ("Downloading"), then the row changed to "Play / on phone only". That was a completed Bluetooth download. A small file going over Bluetooth matches the existing rule of thumb that files under about 2 MB are often better over Bluetooth.

## Wi-Fi SoftAP and passive FTP (2026-11-29, official app)

Same phone (Xiaomi MI 6) and the same CW-P08 on firmware 1.2.6, later the same day, still official app 1.1.33-pro. This was not the sample APK in `android-sample/`.

- Recording shown in the app: 2026-11-29 16:06, duration 1:56:44, size shown as 26.7 MB.
- The phone joined the pen's SoftAP and downloaded that file with passive FTP. Joining Wi-Fi took about 14.9 s.
- FTP endpoint for this transfer: `192.168.4.1:2121`.
- Official-app log: 28,016,640 bytes in 39,777 ms (688 KB/s).
- UI progress during the transfer was about 500–738 KB/s.
- Wi-Fi was switched off after the transfer.

The SoftAP SSID and the Wi-Fi and FTP passwords from this run are not written here. Read them from the device at runtime. Do not hard-code or log them.

## Security (describe it as shipped)

CW-P08 and CB08 are in the same class: the device does not authenticate the app. Official-app binding, and phone-side or vault encryption, are app policy only and can be bypassed by another app. Do not claim that CW-P08 is more secure than CB08. Do not describe device authentication or on-device recording encryption as shipping or as a feature that is coming soon. The factory is not implementing device-side authentication. This is the product as shipped, not a temporary gap. The Wi-Fi path is open GATT plus XOR-obfuscated credentials, and FTP has no TLS.

## Sample APK in this folder

The 2026-11-29 Bluetooth download and the Wi-Fi / FTP transfer above were done with the official app, to show the device and the protocol path. The sample APK in `android-sample/` has **not** been built from this folder and has **not** been retested on the Xiaomi MI 6. Do not present these results as measurements or screenshots of that sample. The Wi-Fi-on, parameter-read and passive-FTP code in the sample follows the same protocol, reads SSID and FTP parameters from the device at runtime, and does not log them.
