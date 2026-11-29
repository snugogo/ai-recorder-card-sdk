# AI PEN (CW-P08) developer FAQ

Date: 2026-11-29 (Asia/Shanghai)  
This FAQ applies only to AI PEN / WIFI PEN (internal model CW-P08), in the `ai-pen/` folder of [snugogo/ai-recorder-card-sdk](https://github.com/snugogo/ai-recorder-card-sdk). The [CB08 card FAQ](../../docs/faq.md) at the repository root does not apply here. Do not mix the two products, and do not change the CB08 FAQ so that it also covers AI PEN.

## Does the device authenticate my app after I connect?

**No.** On the shipping firmware we have tested (1.2.6, version string `126`), AI PEN and the CB08 card are in the same class: the device does **not** authenticate which app is connected. Once you know the GATT service UUIDs you can send and receive commands. There is no Bluetooth pairing requirement and no mandatory device authentication.

Binding in the official app, and any encryption that lives on the phone or in an on-phone vault, is **app policy only**. It is not device authentication. Another app can bypass those policies. Do not describe official-app binding or phone-side / vault encryption as device authentication or as on-device recording encryption.

This is the product as shipped, not a temporary gap while the factory adds device authentication. The factory is not implementing device-side authentication. Do not claim that CW-P08 is more secure than CB08, and do not describe device authentication as a feature that is coming soon. On both products, any app that can connect over Bluetooth can retrieve recordings with the protocol.

## Is the Wi-Fi transfer encrypted?

**No.** The tested path is:

- switch the pen's SoftAP on over BLE and read the transfer parameters over BLE;
- the SoftAP password and the FTP password are recovered with a per-byte XOR with `0xFF`, not AES;
- FTP itself has no TLS;
- recordings are transferred as stored on the device (the 2026-11-09 sample was MP3).

Anyone who can join the SoftAP and recover the credentials over BLE can take the files. Your implementation must read credentials from the device at runtime. **Do not hard-code them, and do not write them to logs or show them in a demo.** Do not describe the Wi-Fi path as an encrypted channel.

## What does the public sample do?

It scans and connects to an AI PEN, reads battery and firmware version, lists recordings, downloads over Bluetooth (with resume), switches Wi-Fi on, reads the transfer parameters over BLE, and downloads with passive FTP. That Wi-Fi path is part of this stage-1 public package; it is not held back for the sample-order stage.

The public sample does **not** include delete, wipe, format, reset, power-off or OTA helpers, and it does not include the source of the official store app or the mini-program.

## What comes with a sample order or a volume order?

The stage structure matches CB08. Prices and lead times will be written into a formal quote; do not reuse CB08 unit prices for AI PEN.

- After payment for a sample order: the complete Android reference app source (download queue, transcoding, fuller error handling, a complete project), on top of the public materials. There is no one-to-one engineering support.
- After payment for a first order of 1,000 units or more: the order-edition protocol, the order-edition reference implementation, and engineering support (terms go in the formal quote).

The official store app (Play / iOS) and WeChat mini-program source are not provided at any stage. Whether there is a license fee, royalty or per-device software fee will be stated in the formal quote, not before.

## Can I read remaining storage? Which firmware is this?

On firmware 1.2.6 the app shows remaining storage as "—". Storage-query commands from the vendor draft have not been verified on current firmware; do not treat them as a shipped capability. The firmware command returns three ASCII digits, for example `126` for 1.2.6.

## Do I need an account, an API key or a partner agreement to talk to the pen?

No. The device does not require pairing or mandatory authentication. You can build an app from the protocol and sample in this repository. Buying a sample, receiving the reference app source, or getting engineering support is a commercial arrangement; it does not unlock the device.

## Do recordings go through your servers?

The pen talks to your app over Bluetooth or over its own SoftAP / FTP. Where the audio goes next — the phone, your server, or a transcription API — is your app's choice. Cloud features in the official store app are a different product from this developer package.

## Does it work on iPhone?

The protocol is the same. The public sample in this repository is Android for now. The official iOS app can be used to try the hardware; its source is not provided.

## How fast are Bluetooth and Wi-Fi downloads?

Treat these as measured results, not guaranteed figures. An earlier Bluetooth download was about 31 KB/s. On 2026-11-09 a file of about 9.4 MB took about 14.2 seconds over FTP (around 643 KB/s). On 2026-11-29, firmware 1.2.6, official app 1.1.33-pro on a Xiaomi MI 6 used SoftAP and passive FTP for a recording dated 2026-11-29 16:06, duration 1:56:44, shown in the app as 26.7 MB. The official-app log recorded 28,016,640 bytes in 39,777 ms (688 KB/s) from FTP endpoint `192.168.4.1:2121`. Joining Wi-Fi took about 14.9 s. UI progress during the transfer was about 500–738 KB/s. Wi-Fi was switched off afterwards. That run was the official app. The sample APK in this folder has not been built and retested on that phone. Details: [tested.md](tested.md). In practice, files under about 2 MB are often better over Bluetooth, because switching the SoftAP on and confirming the system network dialog takes time.

## Can I update the firmware over Bluetooth?

The public sample and the sample-order package do not include OTA or firmware-update commands. Do not send upgrade, delete, format, wipe, reset or power-off commands during evaluation.
