# Changelog

All notable changes to this repository are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [2.0.0] - 2026-12-12

### Added
- **Unified SK7 Kiosk SDK (`sdk/suntek-kiosk-sdk-v2.0.0.jar`)**: Introduced Java 8 package `com.suntek.kiosk.sdk` (`SuntekKioskDevice`, `DeviceInfo`, `DisplayStatus`, `NetworkStatus`, `KioskHealthReport`, `KioskError`, `KioskResult`, `Callbacks`) with embedded consumer ProGuard rules (`META-INF/proguard/suntek-kiosk-sdk.pro`), immutable-info/bounds IPC caching, 1,000 ms single-flight dynamic telemetry caching, fail-closed `SdkValidators`, leak-free callback reference clearing, and platform controls (`diagnoseSystemHealth`, `setBluetoothEnabled`, `rebootByMcu`, `cleanRecentTasks`, boot app, daemon app, status-bar drag lock, soft keyboard lock, timezone/time/NTP, and USB/SD unmount).
- **Standard Peripheral Utilities**:
  - Added `UsbBarcodeScanner` implementing dual-mode `DIRECT_USB_HID` (direct `UsbManager` interrupt-IN claim with O(1) HID report decoding) and `KEY_EVENT` Pre-IME / Activity streaming fallback.
  - Added `UsbEscPosPrinter` (`Closeable`) for Android `UsbManager` thermal receipt printer discovery, configurable 4096 B bulk transfer with `writeWithReconnect` auto-recovery, native `GS ( k` QR codes, and paper cutting.
  - Added `Ws2812bLedController` for serial WS2812B status LED strip control with Modbus CRC-16 framing, SELinux Enforcing-safe `sendFrameViaKioskService` transport, cached `stty` configuration, and concurrent port probing.
- **Commercial Documentation (`docs/`)**: Added `docs/api-reference.md`, `docs/peripheral-integration-guide.md`, `docs/integration-best-practices.md`, `docs/error-codes-and-troubleshooting.md`, and `docs/migration-v1-to-v2.md` covering full API/DTO/enum tables, integration patterns, error handling templates, troubleshooting matrices, and v1-to-v2 migration.
- **8-Module Reference Demo (`sample-android/`)**: Built an AGP `8.11.2` / Gradle `8.13` (`compileSdk 34`, `minSdk 26`, `targetSdk 34`, Java 11) Light-theme bilingual (EN / ZH) reference application featuring 14-group `AutoCheckPanel`, `PrinterPanel`, `ScannerNfcPanel`, `IoLedPanel`, `SerialUsbPanel`, `AudioCameraPanel`, `NetworkInstallPanel`, `SystemKioskPanel`, and real-time `SystemMonitorBar`.
- **Machine-Readable Compatibility Manifest**: Added `COMPATIBILITY.json` recording verified SK7 Android 14 runtime baselines.

### Changed
- Replaced the legacy `sample-android/` Gradle 5.6.4 project with the 8-module `com.suntek.kiosk.demo` reference project (the `v1.0.0` JAR and sample project remain archived under the `v1.0.0` release on branch `legacy/v1`).
- Updated `sdk/` on `main` to ship `suntek-kiosk-sdk-v2.0.0.jar` exclusively so builds never encounter duplicate class conflicts.
- Updated `README.md` with version selection, Release download links, SHA-256 verification commands, and support contact (`support@suntekai.com`).

## [1.0.0] - 2026-11-18

### Added
- Initial v1.0.0 SDK release for SUNTEK SK7 self-service kiosks.
- Included initial board SDK JAR, English API reference guide, and sample Android project.
