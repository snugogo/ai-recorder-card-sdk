# AI PEN Android sample (stage 1)

Plain Java, no third-party libraries in the app, no AndroidX. Open this folder in Android Studio (AGP 8.2, compileSdk 34, minSdk 23) and run it on a phone. There is no Gradle wrapper and no APK here, the same layout as the CB08 sample at the repository root. Use Android Studio's wrapper, or a local JDK and Android SDK.

This sample APK has **not** been built from this folder and has **not** been retested on the Xiaomi MI 6. The 2026-11-29 Bluetooth and Wi-Fi results in [../docs/tested.md](../docs/tested.md) are from the official app, not from this project.

## What it does

- Scan for `AI PEN` / `AI-RTCAPEN` and connect (services `FFF0` / `FFE0`)
- Read battery and firmware, set the clock (`0x91`, seven BCD bytes only)
- List recordings
- Download a selected file over Bluetooth, with resume (`0x84` / `0xA3`)
- Switch the pen's Wi-Fi on, read SoftAP and FTP parameters over BLE, join the SoftAP (Android 10+ shows a system confirmation), and `RETR` the file with passive FTP
- Switch Wi-Fi off afterwards, including on failure

## What it does not do

- It will not send delete, wipe, format, reset, power-off or OTA commands (`PenProtocol.isForbidden` rejects them, and `PenProtocol.frame` throws)
- It does not hard-code the SoftAP SSID, the FTP host, port, username or passwords; those are read from the device at runtime
- It does not write those values to the on-screen log. `TransferParams.describe()` reports only whether each field was present. Wi-Fi / FTP failures are logged by exception type, so a socket error is not printed with the endpoint in it
- It does not log the Bluetooth device address
- It does not implement device authentication — the shipping product has none, same class as CB08
- It is not the official store app, and it is not the complete stage-2 reference app (queue, transcoding, fuller error handling)

## Credentials and logs

`FtpPassiveClient` and `SoftApJoiner` take the password only as an argument to the join or FTP session. They do not log it.

## Tests

`PenProtocolTest` checks the known firmware-frame CRC vector `5A 03 09 C1 46`, XOR recovery, firmware-string formatting, that forbidden commands throw, and that `TransferParams.describe()` does not echo the values it was given.

On Android 6–11, allow Location and switch Location on, or BLE scanning finds nothing.
