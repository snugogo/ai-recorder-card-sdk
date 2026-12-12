# Tested on a real AI PEN (CW-P08)

Date: 2026-11-30 (Asia/Shanghai)  
Phone: Xiaomi Mi 6 (Android 9). The unit advertised as `AI PEN`. Tested firmware: 1.2.6 (version string `126`).

This page records behaviour we have seen on a real unit. It contains no passwords, SSIDs, keys or full logs. Times below are Beijing time (Asia/Shanghai).

## Firmware and connection (earlier tests)

| Date | Firmware | Result |
|---|---|---|
| 2026-10-18 and 2026-11-09 | 1.2.0 (string `120`) | Open GATT once the service UUIDs are known; no pairing; no mandatory device authentication. The "verify within one second of connect" rule was not enforced. SoftAP / FTP passwords use a per-byte XOR, not AES. FTP has no TLS. On 2026-11-09 a file of about 9.4 MB took about 14.2 seconds over FTP (around 643 KB/s). That sample was transferred as stored (MP3). |
| 2026-11-28 | 1.2.6 (string `126`) | The one-second rule was still not enforced. Draft command `0x12`, marked unsupported in the draft, produced no reply. The extra 14 bytes on `0x91` were not checked. `0x82` produced a reply, but the observed behaviour was deterministic and the algorithm is unpublished, so this is not device authentication. |
| 2026-11-29 | 1.2.6 | Official app 1.1.33-pro (`com.aihwstack.airecorder.demo`, versionCode 156) showed: connected, battery 71%, remaining storage "—", firmware 1.2.6. Later the same day the official app completed a Wi-Fi SoftAP + FTP transfer of a 28,016,640-byte recording in 39,777 ms, about 688 KB/s; FTP was `192.168.4.1:2121`. The official app also completed a 4 KB, one-second Bluetooth download (a small file over BLE; not a Bluetooth speed result). |

## 2026-12-12: sample 0.1.2 (list and reply fixes)

The source in this folder is now sample 0.1.2 (versionName 0.1.2 / versionCode 3). A matching APK is not in this repository and has not been attached to a GitHub Release. Compared with the 0.1.0 extract2 APK retested below, it changes three things. The Wi-Fi / FTP and Bluetooth download paths are unchanged.

- File list: the bodies of all list packets are joined before the entries are parsed, and only the last packet loses its CRC16. Checked against a 4-packet list captured from firmware 1.2.6 on 2026-12-11: 16 of 16 entries, names intact.
- Replies are matched by command byte. On 2026-12-12 a pen on firmware 1.2.6 was pushing `0xA8` input-level frames on `FFE2` about ten times a second (it does this while recording). The 0.1.0 code read them as the battery (107%) and as a garbled firmware version. A build with this fix read battery 95% and firmware 1.2.6 from the same pen.
- An empty list (`FF 00 04 13 00` + CRC16, seen on the same pen on 2026-12-12) is read as zero files.

Retested with 0.1.2 on 2026-12-12 on a Xiaomi Mi 6 (Android 9) with another CW-P08 on firmware 1.2.6: battery 78% and firmware 1.2.6 were read correctly, also while the pen was recording; list `1 packets, 3 of 3 rows` (4 of 4 after one more recording); Bluetooth download of a 40,960-byte file (86 packets, no gaps); Wi-Fi / FTP downloads of a 40,960-byte and a 2,097,152-byte file, both complete. While the pen is recording it answers the list request with an empty list (`0 of 0 rows`); stop recording, then refresh. Starting a new SoftAP session right after the previous one ended was refused once (`ftp banner refused`); wait a few seconds between sessions. Later the same day, with 10 recordings on the pen, the list arrived in two packets (`2 packets, 10 of 10 rows`) with every name intact, and the last entry (in the second packet, 20,480 bytes) downloaded over Bluetooth with no gaps. Once, after a Wi-Fi / FTP download, the sample stopped responding to its buttons; closing and reopening the app fixed it.

## Retests of this sample APK on the Xiaomi Mi 6 (extract2)

Matching package (not in this repository, not in Releases): `ai-pen-sample-0.1.0-extract2.apk` (41,522 bytes).  
SHA-256: `56e825b4292bbdfd0b794d4a58cbade71855cbc8d1f32181f6d991bddb20867d`  
applicationId: `com.aihwstack.aipen.sample`, versionName 0.1.0 / versionCode 1, `android.useAndroidX=false`.  
Signing certificate: recorder-sample, certificate SHA-256  
`81:5B:11:12:3D:8E:92:64:53:17:3F:16:92:06:65:F5:10:93:57:A1:BD:EF:56:C9:44:A6:AD:49:0F:3A:0B:FE`  
(DN: CN=AI HW Stack Recorder Sample, O=AI HW Stack, C=CN).

The same listed file of 28,016,640 bytes was downloaded completely three times over Wi-Fi / FTP. Each copy started with an MP3 frame header (`fff3 48c4`: MPEG-2 Layer III, 32 kbit/s, 16 kHz, mono) and matched the listed size. Each run wrote `0x07`, got no reply in 2.5 s, then sent `0x87`-on and read parameters before the transfer. Credentials were read from the pen only and were not logged.

| Date and time (Beijing time) | Result |
|---|---|
| Installed 2026-11-29 23:45:54; `0x07` at 23:48:09 with no reply; `0x87`-on at 23:48:12; destination mtime 23:49:09 | About 38.4 s, about 713 KB/s. No system WLAN dialog. |
| Destination mtime 2026-11-30 10:01:50 | About 38.6 s, about 709 KB/s. A system dialog appeared and was not tapped immediately; the join was allowed shortly afterwards. |
| Destination mtime 2026-11-30 10:25:08 | About 38.9 s, about 703 KB/s. Allow once was tapped on the MIUI “turn WLAN on or off” dialog (signed AI PEN Sample). The dialog did not show an SSID, password or PIN. |

After each transfer the SoftAP was switched off and the phone returned to its previous network. The tested FTP endpoint was `192.168.4.1:2121` (do not hard-code it; use the value read from the pen).

Bluetooth: this sample ran at about 31 KB/s, steady, on the same Xiaomi Mi 6, consistent with the official app's comment of about 31 KB/s. A full 28,016,640-byte Bluetooth download has not been completed with this sample. Do not design or claim a rate clearly faster than about 31 KB/s.

This folder matches the retested extract2 source. A matching APK is not in this repository and has not been attached to a GitHub Release.

## Security (describe it as shipped)

CW-P08 and CB08 are in the same class: there is no device-side authentication. Official-app binding and phone-side or vault encryption are app policy only, not device authentication. Do not claim that CW-P08 is more secure than CB08, and do not describe device authentication as a feature that is coming soon. This is the product, not a temporary gap. Wi-Fi transfer remains open GATT plus XOR-obfuscated credentials, and FTP has no TLS.
