<div align="center">

<a href="https://github.com/Azyrn/Scanly">
  <img src="docs/images/star.svg" alt="A star helps others find Scanly. Enjoying the app? The Star button is at the top of this page." width="640">
</a>

# Scanly

**Scanner & PDF editor for Android — one app, every page.**

<table>
<tr>
<td width="50%" align="center"><img src="docs/images/ai-scan-newspaper.webp" alt="A page of prose about cats, set in a flowing cursive script on aged paper, beside the same page as clean typed text, every sentence in order" width="100%"><br><sub><b>Page in a cursive script → clean, editable text</b></sub></td>
<td width="50%" align="center"><img src="docs/images/ai-scan-arabic-book.webp" alt="Slightly tilted phone photo of an Arabic textbook page with pen underlines, beside the same page as clean, right-to-left Arabic text with its chapter heading" width="100%"><br><sub><b>Phone photo of an Arabic book → editable Arabic text</b></sub></td>
</tr>
</table>

<sub>AI Scan on real pages: the original photo on the left, AI Scan's text on the right, unedited.</sub>

<a href="https://play.google.com/store/apps/details?id=com.skeler.scanely">
  <img src="https://play.google.com/intl/en_us/badges/static/images/badges/en_badge_web_generic.png" alt="Get it on Google Play" height="80">
</a>

[![License](https://img.shields.io/badge/License-Apache_2.0-blue.svg)](LICENSE)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.4-7F52FF.svg?logo=kotlin&logoColor=white)](#tech-stack)
[![Jetpack Compose](https://img.shields.io/badge/Jetpack_Compose-Material_3-4285F4.svg?logo=jetpackcompose&logoColor=white)](#tech-stack)
[![Telegram](https://img.shields.io/badge/Telegram-ScanlyOCR-26A5E4.svg?logo=telegram&logoColor=white)](https://telegram.me/ScanlyOCR)

</div>

## What it does

Scan, read, edit and ask. The scanner, text recognition and PDF tools work **offline, with no account**.

| | |
|---|---|
| **Scan Document** | Auto-crop, enhance and export to PDF. |
| **Offline OCR** | Text recognition on the phone itself — 9 script packs, Arabic included. Nothing is uploaded. |
| **PDF tools** | 25 offline tools: merge, split, compress, convert to and from Word, PowerPoint, Excel and JPG, sign, watermark, protect and more. |
| **AI Scan** | Text, tables and labelled fields from photos, PDFs and Office files. |
| **Audio to Text** | Transcripts that show who said what, speaker by speaker. |
| **Barcodes & QR** | Product codes, QR codes and PDF417, with an action for each one: open a link, join Wi-Fi, save a contact. |

**AI features** start with free credits and need a sign-in. Everything else works without one.

## Privacy

- Offline OCR, the document scanner, barcodes and the PDF tools run entirely on your phone.
- A page or recording leaves the phone only when you use an AI feature, and only to process that request.
- Full details: [scanlyocr.com/privacy](https://scanlyocr.com/privacy).

## Tech stack

- **App:** Kotlin, Jetpack Compose (Material 3 Expressive), Hilt, Room, CameraX, WorkManager.
- **On-device OCR:** PaddleOCR PP-OCRv6 models on ONNX Runtime; ML Kit as a second engine.
- **Barcodes:** ML Kit and ZXing-C++ (choose either in Settings).
- **PDF engine:** PDFium for rendering and text, qpdf (built from source with the NDK) for page surgery and encryption, Bouncy Castle and PDFBox for digital signatures.
- **Backend:** accounts, credits and AI features talk to Scanly's hosted API. The server code is not part of this repository.

## Project layout

| Folder | What is in it |
|---|---|
| `app/` | The Android app. Native PDF code is in `app/src/main/cpp`. |
| `baselineprofile/` | Baseline Profile generator for faster startup. |
| `contracts/` | API response samples the app's unit tests read. |
| `scripts/` | The generator for the PDF tools icons. |

## Building the app

You need JDK 21, the Android SDK (compileSdk 37) with the NDK and CMake 3.31.6.

```bash
./gradlew assembleDebug        # debug APK
./gradlew testDebugUnitTest    # unit tests
```

A debug build works without any keys. Sign-in and AI features need your own Firebase project
(`app/google-services.json`) and access to the backend. Release builds also need a signing key in
`local.properties`. None of these are in the repository.

## License

Copyright 2026 Azyrn.

Licensed under the [Apache License 2.0](LICENSE). See [NOTICE](NOTICE) for the third-party components
and their licences. The Scanly name and logo are not covered by the licence and may not be used for
other apps.

Reusing the PDF tools? The licence lets you, as long as you keep the copyright header in each file, mark the
files you changed, and ship a copy of the licence and the credits in NOTICE: "PDF tools by Azyrn (skeler)".
