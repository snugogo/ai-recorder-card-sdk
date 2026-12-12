# AI PEN Bluetooth and Wi-Fi transfer protocol (sample edition)

Product: AI PEN (CW-P08)  
Document type: sample edition, for evaluation and as a starting point for your own app  
Date: 2026-11-30 (Asia/Shanghai)  
Based on device tests on 2026-10-18 and 2026-11-09 (firmware 1.2.0), a firmware probe on 2026-11-28 (version string `126`, i.e. 1.2.6), and retests of this sample APK (extract2) and the official app on a Xiaomi Mi 6 on 2026-11-29 and 2026-11-30. Rewritten in our own words against a vendor command draft. Where the draft and a real unit disagree, **the real unit wins**.

This is not a vendor original, and it does not cover CB08 or other products that use a different protocol. The CB08 developer materials and FAQ do not apply to this product.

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

**Match replies by command byte** (tested on firmware 1.2.6, 2026-12-12): while the pen is recording it pushes `0xA8` frames on `FFE2` about ten times a second (`5A 07 A8` + a 4-byte little-endian float32 input level + CRC16). They are not a reply to any command. When waiting for a reply, check the command byte (the third byte) and skip frames whose command does not match, including a late reply to an earlier command. Taking the first `5A` frame as the reply reads a level frame as the battery (for example 107%) or as a garbled firmware version.

---

## 3. Sample-edition read and status commands

Write these to `FFF1` and receive the reply on `FFF2` unless noted. A no-parameter read is one frame `5A 03 <CMD> <CRC16>`.

| Command | Role | Reply | Tested |
|---|---|---|---|
| `0x01` | Battery | One battery byte | Yes (71% on a unit on 2026-11-29) |
| `0x07` | Recording state | First byte: `0x00` idle, `0x01` recording, `0x02` paused. Shorter payload when idle | Write this command and wait 2500 ms before switching Wi-Fi on. If a reply arrives and the first byte is not 0 (recording or paused), do not start the SoftAP. If there is no reply, this sample still sends `0x87`-on. Yes |
| `0x09` | Firmware version | Three ASCII digits, e.g. `120` = 1.2.0, `126` = 1.2.6 | Yes. The 2026-11-28 / 11-29 probe and demo unit reported 1.2.6 |
| `0x14` | Device ID and on-device audio format | Draft: 16-byte device ID, then a format byte (`00` MP3, `01` WAV, `02` / `03` two Opus variants) and more | **This public sample does not send this command** (`isForbidden` includes `0x14`). Do not call it from an evaluation sample |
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

- First packet: `FF` + length (2 bytes, big-endian) + `0x13` + file count (2 bytes, big-endian) + entries
- Continuation packet: `FF` + length + `0x1d` + entries (continues where the previous packet stopped, **no CRC**)
- Last packet: `FF` + length + `0x2d` + entries + CRC16

Notes (checked with packet captures on firmware 1.2.6, 2026-12-11):

- The length in every packet is the length of the **whole reply** (`0x13` + count + all entries + CRC16), not of that packet.
- Only the **last packet** of the reply ends in the 2-byte CRC16. When the whole reply fits in one packet (`packet length - 3 >= length`), the first packet is also the last one and ends in the CRC16.
- An entry can be split across two packets. Join the packet bodies (after the header) in order, then parse the entries. Do not strip 2 bytes from every packet and do not parse each packet on its own: that drops two name bytes at each packet boundary, shifts the entries after it, and loses the newest recording at the end of the list.
- An empty list arrives as the whole reply `FF 00 04 13 00` + a 2-byte CRC16 (seen 2026-12-12). A length of 4 leaves no room for a 2-byte count, so the sixth byte is CRC, not count. Treat a length below 5 as zero files.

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

Do not assume every recording uses the same format, and do not assume a fixed file-name prefix. A tested 2026-11-09 sample was MP3: 16 kHz, mono, 32 kbit/s, with a 512-byte marker header at the start of the file. A 28,016,640-byte file transferred completely with this sample on 2026-11-29 and 2026-11-30 was also MP3 (frame header `fff3 48c4`: 16 kHz, mono, 32 kbit/s) and matched the listed size. The draft suggests deleting files already on the device after listing them; **do not do that in the sample edition**.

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

The vendor draft lists a resume command `0xA3` (a 3-byte big-endian starting packet number). **This public sample does not send `0xA3`.** Bluetooth download sends GET_CANCEL, then GET_START (both are `0x84` operations), assembles packets in order, and on a gap cancels and asks again. On a Xiaomi Mi 6 this sample ran at about 31 KB/s, steady. A full 28,016,640-byte Bluetooth download has not been completed with this sample. Do not design or claim a rate clearly faster than about 31 KB/s. On 2026-11-29 the official app completed a 4 KB, one-second Bluetooth download (a small file over BLE; not a speed result).

The sample edition should resume from the last byte received, and must not delete the file on the device after a successful transfer.

---

## 6. Wi-Fi on/off and FTP transfer (tested)

Large files go over the pen's own SoftAP and FTP, which is faster than Bluetooth. Figures below are measured results, not guarantees. On 2026-11-09 a file of about 9.4 MB took about 14.2 seconds (around 643 KB/s). On 2026-11-29 the official app 1.1.33-pro transferred 28,016,640 bytes in 39,777 ms (about 688 KB/s). On 2026-11-29 and 2026-11-30 the same file was transferred completely three times with this sample on a Xiaomi Mi 6, in about 38.4–38.9 s, about 703–713 KB/s; the file was MP3. The tested FTP endpoint was `192.168.4.1:2121` (still use the value you read). In practice, files under about 2 MB are often better over Bluetooth, because switching the SoftAP on and confirming the system network dialog takes time.

Recommended sequence (matches this extract2 sample and the official app 1.1.33-pro on a real unit):

1. Write `0x07` (recording state) and wait 2500 ms. If a reply arrives and the first byte is not 0 (recording or paused), do not send `0x87`-on and do not start the SoftAP. If there is no reply, this sample still sends `0x87`-on (do not stop on BLE just because `0x07` timed out).
2. Send `0x87 01` to switch Wi-Fi on, and wait up to 20 seconds. A tested unit replied `87 01 01` (success) after about 4.5 seconds.
3. Read `0x0b` / `0x0c` / `0x03` / `0x04` / `0x05` / `0x06` in that order, up to 3 attempts. Recover passwords with the per-byte XOR. Do not hard-code the SSID, address, port or any secret. If any required parameter is missing, fail the transfer; **do not fill in a default password**.
4. Join the SoftAP. The tested hotspot is **not hidden**; the system scan can see it. Android 10 and later usually shows a system confirmation when joining the network. On Android 9 (seen on a Xiaomi Mi 6) the system may show a “turn WLAN on or off” dialog from the app name (AI PEN Sample in this project), with Deny once / Allow once; the dialog does not show the SSID or password. Tap Allow once if it appears. It may not appear if the network was previously allowed.
5. Connect FTP with the host, port, username and password you just read. The tested server banner is `220 LwIP FTP Service`. Use **passive mode** (PASV, parse the data port from the 227 reply, then `RETR` the file name, binary transfer). The tested endpoint was `192.168.4.1:2121`; still use the value you read.
6. Send `0x87 00` to switch Wi-Fi off **only if `0x87`-on was actually written**, wait for `87 00 01`, then leave the SoftAP. On failure, still switch the SoftAP off if it was started. You may fall back to Bluetooth.
7. Do not send other Bluetooth commands during the Wi-Fi session.

**FTP itself has no TLS.** On tested units the file is transferred as stored, not as ciphertext (a 2026-11-09 sample was MP3; the 28,016,640-byte file completed on 2026-11-29 and 2026-11-30 was also MP3). Anyone who can join the SoftAP and recover the credentials over BLE can take the files. Do not log passwords, and do not describe the Wi-Fi path as an encrypted channel.

Do not use the other custom TCP protocol (frame header `0xfcfcfcfc`, used by a different model) on AI PEN. The tested fast path on this product is FTP.

The stage-1 public sample should include this path: switch Wi-Fi on, read parameters over BLE, and download with passive FTP. Do not hold the core Wi-Fi path back for the sample-order stage.

---

## 7. What the sample edition must not implement

Do not send any of the following in the public sample:

- `0x14` (this sample does not send it)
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
- Any re-encoding of the downloaded file is the app's job; the device gives you the original file as stored.
- For sample code, see `android-sample/` in this folder. The project includes frame helpers, BLE connect / list / Bluetooth download, and switching Wi-Fi on, reading parameters and a passive FTP download. Credentials are read from the device and are never hard-coded. This sample source (extract2) has been retested three times with a complete Wi-Fi / FTP transfer on a Xiaomi Mi 6. A matching APK is not in this repository and has not been attached to a Release.
