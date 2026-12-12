# AI PEN (CW-P08) — open BLE and Wi-Fi/FTP protocol, and a plain-Java Android sample

This folder is the **stage-1 public package** for AI PEN (also called WIFI PEN; internal model CW-P08) inside [snugogo/ai-recorder-card-sdk](https://github.com/snugogo/ai-recorder-card-sdk). It is a second product beside the SNUGOGO CB08 card. CB08 stays at the repository root (`docs/`, `android-sample/`, `web-demo/`). The two products use different protocols. Do not mix their protocols, FAQs or samples, and do not rewrite the CB08 FAQ so that it also covers AI PEN.

AI PEN talks over Bluetooth LE and can open its own SoftAP so larger files can be transferred with passive FTP. The CB08 card does not use Wi-Fi. Nothing in this folder applies to CB08.

The package is the sample-edition protocol and a plain-Java Android sample that connects, lists recordings, downloads over Bluetooth, switches the pen's Wi-Fi on, reads the transfer parameters over BLE, and downloads with passive FTP. **The core Wi-Fi path is part of this public sample**; it is not held back for a paid sample order. This sample does not send `0xA3` or `0x14`.

The source in [android-sample/](android-sample/) matches a signed sample APK that was retested three times on a Xiaomi Mi 6 (Android 9) with complete Wi-Fi / FTP transfers of a 28,016,640-byte file (about 703–713 KB/s; the file was MP3, 16 kHz, mono, 32 kbit/s). That APK is not published in this repository's Releases. Bluetooth download with this sample on the same phone was about 31 KB/s, steady; a full 28,016,640-byte Bluetooth download has not been completed with this sample.

**Sample 0.1.2 (2026-12-12):** the file list keeps every entry across packets, replies are matched by command byte (a recording pen pushes `0xA8` level frames that older code read as battery or firmware), and an empty list is read as zero files. The Wi-Fi / FTP and Bluetooth download paths are unchanged from the retested APK. See [docs/tested.md](docs/tested.md).

Before switching Wi-Fi on, the sample writes `0x07` and waits 2500 ms. If the pen replies and is recording or paused, Wi-Fi is not started. If there is no reply, the sample still sends `0x87` to switch the SoftAP on. On Android 9 the system may show a “turn WLAN on or off” dialog; tap Allow once. The dialog does not show the SSID or password.

## Docs

- [Protocol (English)](docs/protocol-en.md) · [协议（中文）](docs/protocol-zh.md)
- [FAQ (English)](docs/faq.md) · [常见问题（中文）](docs/faq.zh.md)
- [Tested on a real unit](docs/tested.md) · [真机实测](docs/tested.zh.md)

## Android sample

See [android-sample/](android-sample/). Open it in Android Studio (AGP 8.2, compileSdk 34, minSdk 23). There are no third-party libraries in the app. There is no Gradle wrapper and no APK in this folder, matching the CB08 sample style. A short TypeScript excerpt of the frame helpers is in [examples/typescript/PenProtocol.ts](examples/typescript/PenProtocol.ts).

The sample:

- scans for `AI PEN` / `AI-RTCAPEN` / `CW-P08` (case-insensitive). The connected/list UI shows the official model **CW-P08**, not the raw advertised name.
- reads battery and firmware
- lists recordings
- downloads over Bluetooth (`GET_CANCEL` then `GET_START`; it does not send `0xA3`)
- switches Wi-Fi on, reads SoftAP and FTP parameters over BLE, and downloads with passive FTP

It will **not** send delete, wipe, format, reset, power-off, OTA or `0x14` commands. SSID, passwords and FTP parameters are read from the device at runtime, never hard-coded, and must not be logged.

On Android 6–11, allow Location and switch Location on, otherwise Bluetooth scanning finds nothing. Android 10 and later usually asks the user to confirm joining the pen's SoftAP. Android 9 may show a “turn WLAN on or off” dialog (Allow once).

## Security, as shipped

AI PEN and the CB08 card are in the same class: **there is no device-side authentication**. Once you know the GATT service UUIDs you can talk to the device. Binding in the official app, and any encryption on the phone or in an on-phone vault, is app policy only and can be bypassed by another app. Do not claim that CW-P08 is more secure than CB08. Do not describe device authentication or on-device recording encryption as shipping or as a feature that is coming soon. This is the product as shipped, not a temporary gap.

Wi-Fi transfer uses credentials read over BLE and recovered with a per-byte XOR (`0xFF`), not AES. FTP has no TLS. Recordings are transferred as stored on the device.

## What comes with an order

The stage structure matches the CB08 package. Prices and lead times will be written into a formal quote; do not reuse CB08 unit prices for AI PEN. Whether there is a license fee, royalty or per-device software fee for AI PEN will be stated in the formal quote; do not copy the CB08 “No license fee” wording onto this product.

| | This public package | Sample order | First order of 1,000+ units |
|---|---|---|---|
| Protocol | Sample edition (this folder) | Sample edition | Order edition (remote recording, live level, and the rest of the command set, documented then) |
| Code | Android sample: connect, list, Bluetooth download, Wi-Fi on, FTP | Plus the complete reference app source (Android only): queue, transcoding, fuller error handling | Plus order-edition source |
| Help | GitHub Issues and Discussions on this repository | Self-service docs and source | Dedicated engineering support (terms in the formal quote) |

The official store app (Play / iOS) and WeChat mini-program source are not provided at any stage.

## License

License texts are the repository's. This folder does not repeat them.

- **Code** (`android-sample/`, and the TypeScript excerpt under `examples/`): [MIT](../LICENSE), the same root license as the CB08 sample.
- **Documentation** (`docs/`): [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/), the same documentation license as the rest of this repository. Attribution: "AI HW Stack (PINGOOD TECHNOLOGY CO. LIMITED), https://aihwstack.com".
- **Names and logos**: "SNUGOGO" and "AI HW Stack" are not licensed by this repository.
