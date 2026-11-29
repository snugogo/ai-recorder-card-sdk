# AI PEN Bluetooth and Wi-Fi transfer protocol (sample edition)

Product: AI PEN (CW-P08)  
Document type: sample edition, for evaluation and as a starting point for your own app  
Date: 2026-11-29 (Asia/Shanghai)  
Based on device tests on 2026-10-18 and 2026-11-09 (firmware 1.2.0), a firmware probe on 2026-11-28 (version string `126`, i.e. 1.2.6), and an official-app session on 2026-11-29 (firmware 1.2.6: a 4 KB Bluetooth download, then SoftAP and passive FTP). Rewritten in our own words against a vendor command draft dated 2026-09-15. Where the draft and a real unit disagree, **the real unit wins**.

This is not a vendor original, and it does not cover GetSeed or CB08. Those products use different protocols. The CB08 developer materials and FAQ do not apply to this product. This protocol lives in the `ai-pen/` folder of snugogo/ai-recorder-card-sdk and is not the CB08 protocol at the repository root.

The sample edition covers scanning and connecting, status reads, the file list, Bluetooth download with resume, switching Wi-Fi on or off, reading transfer parameters over BLE, and a passive FTP download. It does not include delete, wipe, format, reset, power-off or firmware-update commands.

---

## 1. Advertising and connection

- Tested units advertise as `AI PEN`. The vendor draft uses the local name `AI-RTCAPEN`. Recognise both; do not match only the name in the draft.
- Control service UUID: `FFF0`. Characteristics: `FFF1` write, `FFF2` notify.
- Data service UUID: `FFE0`. Characteristics: `FFE1` write, `FFE2` notify. File data packets, and some recording-control replies, use the data service. Subscribe to both `FFF2` and `FFE2`.
- Tested units: MTU 508, 2M PHY.
- Advertising may include manufacturer data (MAC, battery and so on). Do not hard-code examples from the draft; use what the unit actually advertises.

**Security, as shipped — this is the product, not a temporary gap:**

AI PEN (CW-P08) and the CB08 card are in the same class: there is **no device-side authentication**. Bluetooth pairing is not required and there is no link-layer encryption. Once you know the service UUIDs above you can read and write GATT. After connect there is no mandatory authentication, and the device does not check which app is connected.

Binding in the official app, and any encryption that lives on the phone or in an on-phone vault, is app policy only. It is not device authentication and another app can bypass it. Do not describe those policies as device authentication or as on-device recording encryption, and do not claim that CW-P08 is more secure than CB08.

The vendor draft says the unit must receive a verification command within one second of connect or it will disconnect. That rule is not enforced on the firmware we tested (1.2.0 and 1.2.6). Do not rely on it, and do not describe device authentication as a feature that is coming soon.

---

## 2. Control frame format

| Field | Length | Notes |
|---|---|---|
| Header | 1 | Fixed `0x5A` |
| Length | 1 | Byte count of command + parameters + CRC |
| Command | 1 | See the commands below |
| Parameters | 0–240 | Depends on the command |
| CRC | 2 | CRC16, little-endian. Covers length through parameters (not the header) |

CRC16 uses the same nibble table as the vendor draft, initial value `0xFFFF` (CRC-16/MODBUS). Check value: the no-parameter "read firmware" frame is `5A 03 09 C1 46`.

Build frames with that length rule. When parsing, use the notification boundary: tested firmware sometimes declares a length that does not match the payload (for example some parameter replies while Wi-Fi is being switched off). Do not trust the length field alone.

Multi-byte integers in control-frame parameters are generally little-endian; **lengths, packet indexes, timestamps and file sizes in the file list and in Bluetooth file data packets are big-endian**. Do not mix the two.

---

## 3. Sample-edition read and status commands

Write these to `FFF1` and receive the reply on `FFF2` unless noted. A no-parameter read is one frame `5A 03 <CMD> <CRC16>`.

| Command | Role | Reply | Tested |
|---|---|---|---|
| `0x01` | Battery | One battery byte | Yes (71% on a unit on 2026-11-29) |
| `0x07` | Recording state | First byte: `0x00` idle, `0x01` recording, `0x02` paused. Shorter payload when idle | Confirm idle before switching Wi-Fi on. Yes |
| `0x09` | Firmware version | Three ASCII digits, e.g. `120` = 1.2.0, `126` = 1.2.6 | Yes. The 2026-11-28 / 11-29 probe and demo unit reported 1.2.6 |
| `0x14` | Device ID and on-device audio format | Draft: 16-byte device ID, then a format byte (`00` MP3, `01` WAV, `02` / `03` two Opus variants) and more | Present in existing implementations; parse what the unit actually returns |
| `0x0b` | SoftAP SSID | UTF-8 / ASCII text | Yes. Often a prefix plus a number; **do not hard-code**, use what you read |
| `0x0c` | SoftAP password | Recover text by XOR-ing each byte with `0xFF` | Yes. This is obfuscation, not AES. Do not put the password in source, docs or logs |
| `0x03` | FTP host | Text, e.g. the tested value `192.168.4.1` | Yes; still use the value you read |
| `0x04` | FTP port | Text. The 2026-11-09 sample used `2121`; older firmware used `21` | Do not hard-code 21 |
| `0x05` | FTP username | Text | Read at runtime; do not hard-code |
| `0x06` | FTP password | Same per-byte XOR as `0x0c` | Do not hard-code; do not log |

On tested firmware, `0x91` **sets the clock**: seven BCD bytes (century, year, month, day, hour, minute, second) in the device's local time. This is not authentication. The vendor draft labels `0x91` as a verification command and adds 14 extra bytes; on firmware 1.2.6 (2026-11-28) those extra 14 bytes were not checked. The sample edition should send only the seven-byte BCD clock. Do not invent an authentication payload.

Storage: the vendor draft lists storage-query commands. On firmware 1.2.0 (2026-10-18), `0xAC` (and the draft's `0x74` total-parameter query and `0x11` transfer-mode query) produced no reply. On firmware 1.2.6 (2026-11-28), draft command `0x12`, marked unsupported in the draft, also produced no reply. On 2026-11-29 the official app showed remaining storage as "—" on a connected 1.2.6 unit. Do not treat "read remaining storage" as a verified sample-edition feature.

---

## 4. File list (`0x13`)

Send `0x13` on the control channel. The list arrives as notifications in a different frame layout:

- First packet: `FF` + length (2 bytes, big-endian) + `0x13` + file count (2 bytes, big-endian) + entries + CRC16
- Continuation packets start with `0x1d`; the last packet starts with `0x2d` (also with `FF` and a length)

Each entry:

| Field | Length | Notes |
|---|---|---|
| Name length | 1 | |
| Name | variable | ASCII |
| Format | 1 | `00` MP3, `01` WAV, `02` Opus v1, `03` Opus v2 |
| Reserved | 1 | |
| Timestamp | 4 | Big-endian Unix time |
| File size | 4 | Big-endian, bytes |
| Duration | 4 | Big-endian, seconds |
| Entry CRC field | 2 | The draft marks this as unused |

Tested recordings are MP3: 16 kHz, mono, 32 kbit/s, with a 512-byte marker header at the start of the file. The device generates the file name; do not assume a fixed prefix. The draft suggests deleting files already on the device after listing them; **do not do that in the sample edition**.

---

## 5. Bluetooth download and resume

Request command `0x84` (control channel), parameters:

- File name (ASCII)
- Starting packet number (3 bytes, big-endian)
- Operation: `0` start, `1` cancel; the draft also lists pause / resume — follow the real unit

The draft's reply includes an extra error-code byte. Tested firmware does not send that byte. The tested shape is: exists flag (`1` means the file is present) + name + packet count (3 bytes, big-endian) + operation result. Parse the unit, do not copy the extra draft field.

Data packets are notified on `FFE2`:

`FF FF FF` + packet index (3 bytes, big-endian) + data + CRC16 (covers every byte before the CRC, stored little-endian)

The draft quotes 240- or 320-byte payloads depending on the codec. Tested firmware at MTU 508 commonly uses a **480**-byte data payload (about 488 bytes for the whole packet). Take the data from the notification length; do not hard-code 240 or 320.

Resume is `0xA3` with a 3-byte big-endian starting packet number. The draft says this command has no separate reply; the device continues from that packet. An earlier Bluetooth download ran at about 31 KB/s; the 2026-11-09 sample did not re-measure Bluetooth. On 2026-11-29, firmware 1.2.6, the official app downloaded a 4 KB, one-second recording from the CW-P08 on the bench; the list row changed from "Download" to "Play / on phone only".

The sample edition should resume from the last byte received, and must not delete the file on the device after a successful transfer.

---

## 6. Wi-Fi on/off and FTP transfer (tested)

Large files go over the pen's own SoftAP and FTP, which is faster than Bluetooth. On 2026-11-09 a file of about 9.4 MB took about 14.2 seconds (around 643 KB/s; this varies — not a guaranteed figure). On 2026-11-29, firmware 1.2.6, official app 1.1.33-pro on a Xiaomi MI 6 used SoftAP and passive FTP for a recording dated 2026-11-29 16:06, duration 1:56:44, shown in the app as 26.7 MB. The official-app log recorded 28,016,640 bytes in 39,777 ms (688 KB/s). The FTP endpoint for that transfer was `192.168.4.1:2121`. Joining Wi-Fi took about 14.9 s. UI progress during the transfer was about 500–738 KB/s. Wi-Fi was switched off after the transfer. That run was the official app, not the sample in `android-sample/`. That sample APK has not been built and retested on the MI 6. The SSID and passwords from that run are not published; read them from the device. In the current app, files under about 2 MB are often better over Bluetooth, because switching the SoftAP on and confirming the system network dialog takes time.

Recommended sequence (matches the tested implementation):

1. Send `0x07` and confirm the device is idle (do not switch the SoftAP on while it is recording).
2. Send `0x87 01` to switch Wi-Fi on. A tested unit replied `87 01 01` (success) after about 4.5 seconds.
3. Read `0x0b` / `0x0c` / `0x03` / `0x04` / `0x05` / `0x06` in that order. Recover passwords with the per-byte XOR. Do not hard-code the SSID, address, port or any secret.
4. Join the SoftAP. The tested hotspot is **not hidden**; the system scan can see it. Android 10 and later usually shows a user confirmation.
5. Connect FTP with the host, port, username and password you just read. The tested server banner is `220 LwIP FTP Service`. Use **passive mode** (PASV, parse the data port from the 227 reply, then `RETR` the file name, binary transfer).
6. After the download, send `0x87 00` to switch Wi-Fi off, wait for `87 00 01`, then leave the SoftAP. On failure, still switch the SoftAP off, and you may fall back to Bluetooth.
7. Do not send other Bluetooth commands during the Wi-Fi session.

**FTP itself has no TLS.** On tested units the file is transferred as stored (MP3), not as ciphertext. Anyone who can join the SoftAP and recover the credentials over BLE can take the files. Do not log passwords, and do not describe the Wi-Fi path as an encrypted channel.

Do not use the other custom TCP protocol (frame header `0xfcfcfcfc`, used by a different model) on AI PEN. The tested fast path on this product is FTP.

The stage-1 public sample should include this path: switch Wi-Fi on, read parameters over BLE, and download with passive FTP. Do not hold the core Wi-Fi path back for the sample-order stage.

---

## 7. What the sample edition must not implement

Do not send any of the following in the public sample:

- `0x92` delete one file
- `0x9A` wipe all recordings
- `0xAB` format storage
- `0x86` reset
- `0x85` power off
- `0x89`, `0x90` and other upgrade / OTA commands

Entries marked `*` in the vendor draft are labelled there as not supported by the device. That includes encryption and verification-related entries, and `0x82` (the draft specifies a 32-byte parameter but does not publish an algorithm; on 2026-11-28, firmware 1.2.6, the command produced a reply, but the observed behaviour was deterministic). **None of this is device authentication, and none of it is a shipped capability of this product.** The sample must not send these commands, and you must not advertise upcoming device authentication or on-device file encryption on the basis of the draft.

Remote start / pause / stop, live level, indicators, microphone gain and similar controls belong in a later order-edition protocol. The sample edition does not need them.

---

## 8. Implementation notes

- Read SoftAP and FTP parameters from the device every time. The port and SSID can change with firmware. Credentials must not appear in logs, screenshots or demo copy.
- Set the clock in the device's local time zone.
- Any re-encoding of the downloaded MP3 is the app's job; the device gives you the original file with its marker header.
- For sample code, see `android-sample/` in this product folder of snugogo/ai-recorder-card-sdk. The project includes frame helpers, BLE connect / list / Bluetooth download, and switching Wi-Fi on, reading parameters and a passive FTP download. The SSID, passwords and FTP parameters are read from the device at runtime, are never hard-coded, and are not logged. The sample APK has not been built from this folder and retested on the Xiaomi MI 6 used for the 2026-11-29 official-app results. Treat the protocol and a real device as the source of truth for that hardware.
