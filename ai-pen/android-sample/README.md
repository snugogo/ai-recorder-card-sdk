# AI PEN Android sample (stage 1, sample 0.1.2)

Plain Java, no third-party libraries in the app, no AndroidX. Open this folder in Android Studio (AGP 8.2, compileSdk 34, minSdk 23) and run it on a phone. There is no Gradle wrapper and no APK here, the same layout as the CB08 sample at the repository root. Use Android Studio's wrapper, or a local JDK and Android SDK.

This is sample 0.1.2. Its download paths are the same as in the signed sample APK `ai-pen-sample-0.1.0-extract2.apk`, which was retested three times on a Xiaomi Mi 6 (Android 9) with complete Wi-Fi / FTP transfers of a 28,016,640-byte file. That APK is not in this repository and has not been attached to a GitHub Release.

## What it does

- Scan for `AI PEN` / `AI-RTCAPEN` / `CW-P08` (case-insensitive) and connect (services `FFF0` / `FFE0`). The connected UI shows the official model **CW-P08**, never the raw advertised suffix. Connect order: `requestMtu(508)`, then `discoverServices`, then CCCD writes for `FFF2` then `FFE2`, serialized through `onDescriptorWrite`.
- Read battery and firmware, and set the clock (`0x91`, seven BCD bytes only). This sample does not send `0x14`.
- List recordings.
- Download a selected file over Bluetooth: `requestConnectionPriority(HIGH)`, in-order Assembler, `GET_CANCEL` then `GET_START` (`0x84`). `0xA3` is not sent. A failed BLE download deletes the partial local file, not the file on the pen.
- Switch the pen's Wi-Fi on and read SoftAP / FTP parameters over BLE:
  - Write `0x07` (REC_STATE) and wait 2500 ms.
  - If the pen replies and is not idle (recording or paused), Wi-Fi is not started.
  - If there is no reply, this sample still sends `0x87`-on, waits up to 20 s, then reads parameters up to 3 times.
  - Missing parameters fail the transfer; the sample does not fill in a default password.
  - `0x87`-off is sent only if `0x87`-on was actually written.
- Join the SoftAP and `RETR` the file with passive FTP. On Android 10+ the system usually shows a network confirmation. On Android 9 (tested on a Xiaomi Mi 6) the system may show a "turn WLAN on or off" dialog named AI PEN Sample, with Deny once / Allow once; tap Allow once if it appears. That dialog does not show the SSID or password.
- Switch Wi-Fi off afterwards only if it was switched on, including on failure.

## Retested on Xiaomi Mi 6 (Android 9), firmware 1.2.6

Three complete Wi-Fi / FTP downloads of the same listed file, 28,016,640 bytes, MP3 (frame header `fff3 48c4`: 16 kHz, mono, 32 kbit/s), size matched the list. About 703–713 KB/s (about 38.4–38.9 s). Official app 1.1.33-pro on 2026-11-29 completed the same size in 39,777 ms, about 688 KB/s. FTP endpoint observed: `192.168.4.1:2121` (still read from the pen at runtime).

Bluetooth download on this sample on the same phone was about 31 KB/s, steady. A full 28,016,640-byte download over Bluetooth was not completed with this sample. Do not expect or claim a Bluetooth rate clearly faster than about 31 KB/s.

Times are Asia/Shanghai. Details are in [docs/tested.md](../docs/tested.md).

## What it does not do

- It will not send delete, wipe, format, reset, power-off, OTA or `0x14` commands (`PenProtocol.isForbidden` rejects them, and `PenProtocol.frame` throws).
- It does not hard-code the SoftAP SSID, the FTP host, port, username or passwords; those are read from the device at runtime.
- It does not write those values to the on-screen log. `TransferParams.describe()` reports only whether each field was present (`ssid_set=` and similar booleans). Wi-Fi / FTP failures are logged by exception type, so a socket error is not printed with the endpoint in it.
- It does not log the Bluetooth device address.
- It does not implement device authentication — the shipping product has none, same class as CB08.
- It is not the official store app, and it is not the complete stage-2 reference app (queue, transcoding, fuller error handling).

## Credentials and logs

`FtpPassiveClient` and `SoftApJoiner` take the password only as an argument to the join or FTP session. They do not log it.

## Tests

`PenProtocolTest` checks the known firmware-frame CRC vector `5A 03 09 C1 46`, XOR recovery, firmware-string formatting, that forbidden commands (including `0x14`) throw, that resume / `0xA3` is refused, Assembler in-order / trim / gap / drain, that `TransferParams.describe()` does not echo the values it was given, that a list split over several packets keeps every entry and its name, that a one-packet list drops only its CRC, that the empty-list reply `FF 00 04 13 00 …` gives zero files, and that an `0xA8` level frame is not taken as a reply.

Sample 0.1.2 (2026-12-12) changes three things against the retested 0.1.0 extract2 APK: list packets are joined before parsing, control replies are matched by command byte (`0xA8` level frames from a recording pen are skipped), and an empty list is read as zero files. Download paths are unchanged. See `docs/tested.md` (`04-Tested` in the developer pack).

On Android 6–11, allow Location and switch Location on, or BLE scanning finds nothing.
