<div align="center">
  <a href="https://www.suntekai.com">
    <picture>
      <source media="(prefers-color-scheme: dark)" srcset="https://raw.githubusercontent.com/SUNTEK-Official/.github/main/profile/assets/logo-dark.png">
      <source media="(prefers-color-scheme: light)" srcset="https://raw.githubusercontent.com/SUNTEK-Official/.github/main/profile/assets/logo-light.png">
      <img alt="SUNTEK Technology Co., Ltd." src="https://raw.githubusercontent.com/SUNTEK-Official/.github/main/profile/assets/logo-light.png" height="44">
    </picture>
  </a>

  <h1>SUNTEK SK7 Kiosk Android System &amp; Peripheral SDK</h1>

  <p>
    <strong>Official Hardware SDK &amp; Reference Kit (<code>v2.0.0</code>)</strong> &middot; <em>Enjoy Smarter Service</em><br>
    Unified Java 8 Android SDK (<code>sdk/suntek-kiosk-sdk-v2.0.0.jar</code> / <code>SuntekKioskDevice</code>) and 8-module customer reference Demo for <strong>SK7</strong> self-service kiosks by <strong>SUNTEK Technology Co., Ltd.</strong>
  </p>

  <p>
    <a href="./LICENSE"><img src="https://img.shields.io/badge/License-Commercial_SDK-172A88?style=for-the-badge" alt="License"></a>
    <a href="https://github.com/SUNTEK-Official/suntek-sdk-sk7/releases"><img src="https://img.shields.io/badge/SDK-v2.0.0-F39800?style=for-the-badge" alt="SDK v2.0.0"></a>
    <img src="https://img.shields.io/badge/Android-API_26%E2%80%9334_(Java_8)-2563EB?style=for-the-badge" alt="Platform">
    <a href="https://www.suntekai.com/products/suntek-self-service-kiosk-sk7/"><img src="https://img.shields.io/badge/Product-SK7-18339F?style=for-the-badge" alt="Official Website"></a>
    <a href="mailto:support@suntekai.com"><img src="https://img.shields.io/badge/Support-support%40suntekai.com-0B1437?style=for-the-badge" alt="Support"></a>
  </p>

  <p>
    <a href="#which-sdk-version-should-i-use">Version Selection</a> &nbsp;&bull;&nbsp;
    <a href="#hardware-showcase--compatibility">Hardware</a> &nbsp;&bull;&nbsp;
    <a href="#5-minute-quick-start">Quick Start</a> &nbsp;&bull;&nbsp;
    <a href="#sample-application-sample-android">Sample App</a> &nbsp;&bull;&nbsp;
    <a href="#releases--downloads">Downloads</a> &nbsp;&bull;&nbsp;
    <a href="#documentation-changelog--support">Docs</a> &nbsp;&bull;&nbsp;
    <a href="#troubleshooting--faq">FAQ</a>
  </p>
  <img src="./assets/banner-sk7.webp" alt="SUNTEK SK7 Kiosk Android System & Peripheral SDK" width="100%">
</div>

---

## Which SDK Version Should I Use?

Verify that the target SK7 unit exposes the kiosk system service (`smdtserver`) over ADB:

```bash
adb shell service list | grep -i smdt
# Expected: smdtserver: [android.app.smdt.ISmdtManagerNew]
```

| Track | Branch & Release | SDK Package & Entry Point | Recommended For |
| :--- | :--- | :--- | :--- |
| **Current Unified SDK (`v2.0.0`)** | **`main` -> [`v2.0.0`](https://github.com/SUNTEK-Official/suntek-sdk-sk7/releases)** | `sdk/suntek-kiosk-sdk-v2.0.0.jar`<br>`com.suntek.kiosk.sdk.SuntekKioskDevice` | All new Android 11 - 14 kiosk apps, USB HID scanning, ESC/POS printing, WS2812B LED control, and typed error handling |
| **Archived Legacy SDK (`v1.0.0`)** | **[`legacy/v1`](https://github.com/SUNTEK-Official/suntek-sdk-sk7/tree/legacy/v1) -> [`v1.0.0` Release](https://github.com/SUNTEK-Official/suntek-sdk-sk7/releases/tag/v1.0.0)** | `sdk/smdt.jar`<br>`android.app.smdt.SmdtManagerNew` | Existing maintenance projects already built directly against `SmdtManagerNew` and the original `SmdtApiDemo` |

> [!NOTE]
> Upgrading from `v1.0.0` (`sdk/smdt.jar`)? Follow [docs/migration-v1-to-v2.md](./docs/migration-v1-to-v2.md). Never bundle both `smdt.jar` and `suntek-kiosk-sdk-v2.0.0.jar` in the same Android module.

---

## Hardware Showcase & Compatibility

<table>
  <tr>
    <td align="center" width="38%">
      <a href="https://www.suntekai.com/products/suntek-self-service-kiosk-sk7/">
        <img src="./assets/prod-sk7.webp" alt="SK7" height="150">
      </a>
      <br>
      <strong>SK7</strong><br>
      <sub>Modular Self-Service Kiosk</sub><br>
      <a href="https://www.suntekai.com/products/suntek-self-service-kiosk-sk7/">Official Product Page</a>
    </td>
    <td valign="top" width="62%">
      <ul>
        <li><strong>Unified Java 8 SDK</strong>: Strongly-typed <code>SuntekKioskDevice</code> facade with pure-English <code>KioskError</code> diagnostics</li>
        <li><strong>Unattended Kiosk Control</strong>: Hardware watchdog feeding, LCD backlight, immersive bar lock, and RTC power schedule</li>
        <li><strong>Integrated Peripheral Helpers</strong>: Commercial dual-mode USB HID barcode scanner (<code>UsbBarcodeScanner</code>), high-throughput USB ESC/POS receipt printer (<code>UsbEscPosPrinter</code>), and concurrent-probing serial WS2812B LED controller (<code>Ws2812bLedController</code>)</li>
        <li><strong>8-Module Reference Demo</strong>: Modern Gradle 8.13 / AGP 8.11.2 Light-theme bilingual (EN / ZH) sample project</li>
      </ul>
    </td>
  </tr>
</table>

| Product Model | Chipset / Board | OS Versions | Verified Baseline | Status |
| :--- | :--- | :--- | :--- | :---: |
| **SK7** | Rockchip RK3576 (arm64-v8a) | Android 11 - 14 | Android 14 / API `V3.1.1-release` | Supported |

> [!IMPORTANT]
> Customer applications use your own Google Play or enterprise release certificate for standard kiosk APIs. For production `user` builds with SELinux `Enforcing`, verify with your firmware release notes that third-party app access to the kiosk system service is enabled.

---

## Architecture & Key Capabilities

- **Single Zero-Stub JAR (`suntek-kiosk-sdk-v2.0.0.jar`)**: Pure Java 8 bytecode (`major version 52`) with embedded R8 / ProGuard rules (`META-INF/proguard/suntek-kiosk-sdk.pro`).
- **Kiosk System & Display Facade (`SuntekKioskDevice`)**: Device identity (cached static info + 4-IPC dynamic telemetry), display/backlight, status/navigation/gesture/pull-down/IME locks, boot/daemon app control, timezone/NTP, hardware watchdog, Ethernet/Wi-Fi status, silent APK install/uninstall (protected OS package guard), GPIO, UART, and relay with leak-free listener management.
- **Standard Peripheral Utilities**:
  - `UsbBarcodeScanner`: Commercial dual-mode USB HID scanner engine (`DIRECT_USB_HID` interrupt-IN claim bypassing `InputDispatcher` + `KEY_EVENT` streaming fallback, O(1) HID report decoder, and `Closeable` lifecycle).
  - `UsbEscPosPrinter`: `Closeable` Android `UsbManager` thermal receipt printer helper (`Class 7/1`, configurable 4096 B bulk streaming, native `GS ( k` QR codes, and paper cut).
  - `Ws2812bLedController`: Serial WS2812B status LED strip protocol builder with Modbus CRC-16 verification, cached `stty` setup, and concurrent port probing.

```mermaid
flowchart LR
    KioskApp["Your Kiosk App"] --> SDK["suntek-kiosk-sdk-v2.0.0.jar (com.suntek.kiosk.sdk)"]
    SDK --> SysSvc["Preinstalled Kiosk System Service"]
    SDK --> Printer["UsbEscPosPrinter (Android UsbManager)"]
    SDK --> Led["Ws2812bLedController (Serial UART)"]
    SysSvc --> Periph["Watchdog, Display, GPIO, Relay, UART & Network"]
```

---

## Repository Directory Layout

```text
suntek-sdk-sk7/
├── assets/
│   ├── banner-sk7.webp
│   └── prod-sk7.webp
├── sdk/
│   └── suntek-kiosk-sdk-v2.0.0.jar       # Java 8 SK7 Kiosk SDK with bundled ProGuard rules
├── sample-android/                       # Modern Android Studio / Gradle 8.13 reference Demo
│   ├── build.gradle
│   ├── settings.gradle
│   └── app/
│       ├── build.gradle                  # Links ../../sdk/suntek-kiosk-sdk-v2.0.0.jar
│       └── src/main/java/com/suntek/kiosk/demo/
├── docs/
│   ├── api-reference.md                     # Complete com.suntek.kiosk.sdk API, DTO & enum reference
│   ├── peripheral-integration-guide.md      # Scanner (Direct HID + Pre-IME), Printer, LED, GPIO & NFC
│   ├── integration-best-practices.md        # Threading, IPC coalescing, Android 12-14 USB, R8 & lifecycle
│   ├── error-codes-and-troubleshooting.md   # KioskError matrix, peripheral diagnostics & ADB log collection
│   ├── migration-v1-to-v2.md                # Upgrading from v1.0.0 (smdt.jar) to v2.0.0
│   └── sk7-kiosk-api-reference.md           # Legacy board service reference (v1.3)
├── COMPATIBILITY.json
├── CHANGELOG.md
├── LICENSE
├── THIRD_PARTY_NOTICES.md
└── README.md
```

---

## 5-Minute Quick Start

### Step 1: Add the SDK JAR

Copy `sdk/suntek-kiosk-sdk-v2.0.0.jar` into your module's `app/libs/` directory:

```groovy
dependencies {
    implementation files('libs/suntek-kiosk-sdk-v2.0.0.jar')
}
```

### Step 2: Query Device Info, Lock Kiosk Bars & Print a Receipt

```java
import android.content.Context;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import com.suntek.kiosk.sdk.DeviceInfo;
import com.suntek.kiosk.sdk.KioskResult;
import com.suntek.kiosk.sdk.SuntekKioskDevice;
import com.suntek.kiosk.sdk.UsbEscPosPrinter;
import java.util.List;

public class KioskController {
    public void init(Context context) {
        SuntekKioskDevice kiosk = SuntekKioskDevice.getInstance(context);
        if (!kiosk.isServiceAvailable()) {
            return;
        }

        KioskResult<DeviceInfo> info = kiosk.getDeviceInfo();
        if (info.isOk()) {
            String sn = info.getValue().serialNumber;
        }

        // Hide status, navigation, and gesture bars for unattended kiosk mode
        kiosk.setKioskImmersive(true);
        kiosk.setWatchdog(true, 60);

        // Discover and print to attached USB ESC/POS thermal printer
        UsbManager usbManager = (UsbManager) context.getSystemService(Context.USB_SERVICE);
        List<UsbDevice> printers = UsbEscPosPrinter.findPrinters(usbManager);
        if (!printers.isEmpty() && usbManager.hasPermission(printers.get(0))) {
            UsbEscPosPrinter printer = new UsbEscPosPrinter(usbManager);
            if (printer.connect(printers.get(0)) == null) {
                printer.write(UsbEscPosPrinter.buildTestReceipt(
                        "SUNTEK SK7", "Ready", "https://github.com/SUNTEK-Official/suntek-sdk-sk7"), 3000);
                printer.close();
            }
        }
    }
}
```

---

## Sample Application (`sample-android/`)

Open `sample-android/` in Android Studio or build both debug and R8-minified release APKs from the command line (`JDK 17+`):

```bash
cd sample-android
./gradlew assembleDebug assembleRelease
```

Install and run the automated 14-group self-check via ADB:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -W -n com.suntek.kiosk.demo/.MainActivity --es lang en --ez auto_run true
```

### Included Demo Modules (`com.suntek.kiosk.demo`)

1. **Auto Check (`AutoCheckPanel`)**: 14-group non-destructive diagnostic suite covering service binding, device identity, display/kiosk bars, reversible SDK write verification, watchdog/RTC, network, UART nodes, USB tree, thermal printer, HID scanner, NFC, GPIO/relay, audio, and Camera2.
2. **Printer (`PrinterPanel`)**: Standard Android USB Host (`UsbManager`) printer discovery, permission request, test receipt with native QR code (`GS ( k`), custom UTF-8 text, and feed/cut.
3. **Scan & NFC (`ScannerNfcPanel`)**: HID keyboard-wedge barcode/QR capture, input device enumeration, and `NfcAdapter` foreground dispatch UID/NDEF reader.
4. **IO & LED (`IoLedPanel`)**: Serial WS2812B LED strip color/brightness control, mainboard GPIO read/write, and relay status query.
5. **UART & USB (`SerialUsbPanel`)**: Logical UART path resolution, `/dev/ttyS*` & `/dev/ttyUSB*` enumeration, serial TX/RX listener, USB VID:PID tree, and USB port power status.
6. **Audio & Cam (`AudioCameraPanel`)**: SDK volume/mute control, 1 kHz test tone, 3-second mic record & playback, and optional Camera2 live preview.
7. **Net & APK (`NetworkInstallPanel`)**: Ethernet/Wi-Fi/Bluetooth inspection, install whitelist query, dynamic package broadcast receiver, and silent APK install.
8. **Kiosk & Sys (`SystemKioskPanel`)**: Device/display telemetry, coalesced LCD backlight slider, screenshot trigger, Status/Nav/Gesture bar lock toggles, watchdog feed, and confirmed reboot/shutdown.

A collapsible bottom **SystemMonitorBar** continuously displays CPU %, RAM usage, and CPU temperature.

---

## Troubleshooting & FAQ

<details>
<summary><b>How do I migrate from `smdt.jar` (`v1.0.0`) to `suntek-kiosk-sdk-v2.0.0.jar` (`v2.0.0`)?</b></summary>
<p>Replace `smdt.jar` with `sdk/suntek-kiosk-sdk-v2.0.0.jar` in your Gradle dependencies and switch callers to `com.suntek.kiosk.sdk.SuntekKioskDevice`. Legacy classes remain bundled inside the v2.0.0 JAR for gradual migration—do not keep both JARs in `libs/` simultaneously.</p>
</details>

<details>
<summary><b>Why do some optional methods return `METHOD_UNSUPPORTED` (-7) or `SYSTEM_APP_REQUIRED`?</b></summary>
<p>Board capabilities vary across hardware revisions, and privileged system-hardware switches require `android.uid.system`. `SuntekKioskDevice` maps all return codes into pure-English `KioskError` constants and `KioskResult` wrappers so third-party apps can degrade gracefully.</p>
</details>

<details>
<summary><b>How do I switch language inside the Demo app?</b></summary>
<p>Tap <strong>EN / ZH</strong> in the top-right header, or launch via ADB with <code>--es lang en</code> or <code>--es lang zh</code>.</p>
</details>

---

## Releases & Downloads

| Release | Status | Attached Artifacts | Target Track |
| :--- | :---: | :--- | :--- |
| **[`v2.0.0`](https://github.com/SUNTEK-Official/suntek-sdk-sk7/releases)** | Latest | `suntek-kiosk-sdk-v2.0.0.jar`, `SHA256SUMS.txt` | `main` branch (`SuntekKioskDevice` + peripheral helpers + 8-module Demo) |
| **[`v1.0.0`](https://github.com/SUNTEK-Official/suntek-sdk-sk7/releases/tag/v1.0.0)** | Archived | `smdt.jar`, `SHA256SUMS.txt` | `legacy/v1` branch (original `SmdtManagerNew` JAR + `SmdtApiDemo`) |

Verify artifact integrity with `SHA256SUMS.txt` before distributing:

```powershell
# Windows PowerShell
Get-FileHash .\suntek-kiosk-sdk-v2.0.0.jar -Algorithm SHA256
```

```bash
# macOS / Linux
shasum -a 256 -c SHA256SUMS.txt
```

---

## Documentation, Changelog & Support

- **Changelog**: [CHANGELOG.md](./CHANGELOG.md)
- **SDK API Reference**: [docs/api-reference.md](./docs/api-reference.md)
- **Peripheral Integration Guide**: [docs/peripheral-integration-guide.md](./docs/peripheral-integration-guide.md)
- **Integration Best Practices**: [docs/integration-best-practices.md](./docs/integration-best-practices.md)
- **Error Codes & Troubleshooting**: [docs/error-codes-and-troubleshooting.md](./docs/error-codes-and-troubleshooting.md)
- **Migrating from v1.x to v2.0.0**: [docs/migration-v1-to-v2.md](./docs/migration-v1-to-v2.md)
- **Legacy Board API Reference**: [docs/sk7-kiosk-api-reference.md](./docs/sk7-kiosk-api-reference.md)
- **Developer Documentation Portal**: [suntek-docs](https://github.com/SUNTEK-Official/suntek-docs)
- **Technical Support**: [support@suntekai.com](mailto:support@suntekai.com)
- **Security Disclosures**: See [SECURITY.md](https://github.com/SUNTEK-Official/.github/blob/main/SECURITY.md) or email [support@suntekai.com](mailto:support@suntekai.com)

---

<div align="center">
  <img src="https://raw.githubusercontent.com/SUNTEK-Official/.github/main/profile/assets/banner-about-factory.webp" alt="SUNTEK Smart Manufacturing Facility" width="100%">
  <br><br>
  <strong>SUNTEK Technology Co., Ltd.</strong> &mdash; <em>Smart Commercial Terminal Hardware Manufacturer Since 2010</em><br>
  <sub>80+ Export Countries &middot; 5,000,000+ Terminals Shipped &middot; 500+ ODM Projects &middot; ISO 9001 / ISO 14001 / ISO 27001 / CE / RoHS</sub><br>
  <sub><a href="https://www.suntekai.com">www.suntekai.com</a> &middot; Copyright &copy; 2026 SUNTEK Technology Co., Ltd. All rights reserved.</sub>
</div>
