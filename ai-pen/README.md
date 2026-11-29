# AI PEN (CW-P08) — open BLE and Wi-Fi/FTP protocol, and a plain-Java Android sample

This folder is the **stage-1 public package** for AI PEN (also called WIFI PEN; internal model CW-P08) inside [snugogo/ai-recorder-card-sdk](https://github.com/snugogo/ai-recorder-card-sdk). It is a second product beside the SNUGOGO CB08 card. CB08 stays at the repository root (`docs/`, `android-sample/`, `web-demo/`). The two products use different protocols. Do not mix their protocols, FAQs or samples, and do not rewrite the CB08 FAQ so that it also covers AI PEN.

AI PEN talks over Bluetooth LE and can open its own SoftAP so larger files can be transferred with passive FTP. The CB08 card does not use Wi-Fi. Nothing in this folder applies to CB08.

The package is the sample-edition protocol and a plain-Java Android sample that connects, lists recordings, downloads over Bluetooth (with resume), switches the pen's Wi-Fi on, reads the transfer parameters over BLE, and downloads with passive FTP. **The core Wi-Fi path is part of this public sample**; it is not held back for a paid sample order.

The sample APK has **not** been built from this folder and has **not** been retested on a Xiaomi MI 6. Figures in [docs/tested.md](docs/tested.md) from 2026-11-29 were taken with the official app, not with this sample.

## Docs

- [Protocol (English)](docs/protocol-en.md) · [协议（中文）](docs/protocol-zh.md)
- [FAQ (English)](docs/faq.md) · [常见问题（中文）](docs/faq.zh.md)
- [Tested on a real unit](docs/tested.md) · [真机实测](docs/tested.zh.md)

## Android sample

See [android-sample/](android-sample/). Open it in Android Studio (AGP 8.2, compileSdk 34, minSdk 23). There are no third-party libraries in the app. There is no Gradle wrapper and no APK in this folder, matching the CB08 sample style. A short TypeScript excerpt of the frame helpers is in [examples/typescript/PenProtocol.ts](examples/typescript/PenProtocol.ts).

The sample:

- scans for `AI PEN` / `AI-RTCAPEN`
- reads battery and firmware
- lists recordings
- downloads over Bluetooth, with resume
- switches Wi-Fi on, reads SoftAP and FTP parameters over BLE, and downloads with passive FTP

It will **not** send delete, wipe, format, reset, power-off or OTA commands. SSID, passwords and FTP parameters are read from the device at runtime, never hard-coded, and must not be logged.

On Android 6–11, allow Location and switch Location on, otherwise Bluetooth scanning finds nothing. Android 10 and later usually asks the user to confirm joining the pen's SoftAP.

## Security, as shipped

AI PEN and the CB08 card are in the same class: **there is no device-side authentication**. Once you know the GATT service UUIDs you can talk to the device. Binding in the official app, and any encryption on the phone or in an on-phone vault, is app policy only and can be bypassed by another app. Do not claim that CW-P08 is more secure than CB08. Do not describe device authentication or on-device recording encryption as shipping or as a feature that is coming soon. The factory is not implementing device-side authentication. This is the product as shipped, not a temporary gap.

Wi-Fi transfer uses credentials read over BLE and recovered with a per-byte XOR (`0xFF`), not AES. FTP has no TLS. Recordings are transferred as stored on the device.

## What comes with an order

The stage structure matches the CB08 package. Prices and lead times will be written into a formal quote; do not reuse CB08 unit prices for AI PEN.

| | This public package | Sample order | First order of 1,000+ units |
|---|---|---|---|
| Protocol | Sample edition (this folder) | Sample edition | Order edition (remote recording, live level, and the rest of the command set, documented then) |
| Code | Android sample: connect, list, Bluetooth download, Wi-Fi on, FTP | Plus the complete reference app source (Android only): queue, transcoding, fuller error handling | Plus order-edition source |
| Help | GitHub Issues and Discussions on this repository | Self-service docs and source | Dedicated engineering support (terms in the formal quote) |

The official store app (Play / iOS) and WeChat mini-program source are not provided at any stage. Whether there is a license fee, royalty or per-device software fee will be stated in the formal quote.

## License

License texts are the repository's. This folder does not repeat them.

- **Code** (`android-sample/`, and the TypeScript excerpt under `examples/`): [MIT](../LICENSE), the same root license as the CB08 sample.
- **Documentation** (`docs/`): [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/), the same documentation license as the rest of this repository. Attribution: "AI HW Stack (PINGOOD TECHNOLOGY CO. LIMITED), https://aihwstack.com".
- **Names and logos**: "SNUGOGO" and "AI HW Stack" are not licensed by this repository.
