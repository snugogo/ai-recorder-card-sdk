# Contributing to the AI PEN (CW-P08) folder

This folder is the public, sample-edition protocol and Android sample for **AI PEN (CW-P08)** inside [snugogo/ai-recorder-card-sdk](https://github.com/snugogo/ai-recorder-card-sdk). The SNUGOGO CB08 card is a different product and lives at the repository root. Please do not open pull requests that mix the two protocols, FAQs or samples, or that rewrite the CB08 FAQ so that it also covers AI PEN.

## Welcome

- Fixes and clarifications to the sample-edition protocol and the FAQ
- Bug fixes in the Android sample for scan, connect, list, Bluetooth download, Wi-Fi on, reading transfer parameters, or passive FTP
- Tests for `PenProtocol` (CRC, frames, XOR, list parsing)

## Please do not send

- Helpers or UI for delete, wipe, format, reset, power-off or OTA, or sample calls for `0x14` / `0xA3`
- Hard-coded SoftAP SSIDs, FTP parameters or passwords, or patches that log them
- Device MAC addresses in docs, logs or sample output
- Vendor PDFs, example keys, or unpublished chip names
- Official store-app or mini-program source
- Claims that the pen authenticates the app, or that recordings are encrypted on the device
- Changes that describe device authentication or on-device recording encryption as shipping or coming soon

The code in `android-sample/` is MIT, under the repository root [LICENSE](../LICENSE). The docs in `docs/` are CC BY 4.0, the same as the rest of this repository.
