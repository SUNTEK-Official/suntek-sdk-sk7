# SUNTEK SK7 Kiosk SDK (`com.suntek.kiosk.sdk`) API Reference

- **SDK Artifact**: `sdk/suntek-kiosk-sdk-v2.0.0.jar` (Java 8 bytecode, `major version 52`)
- **Supported Terminals**: SUNTEK SK7 Self-Service Kiosk (Rockchip RK3576, Android 11 - 14, API 26 - 34)
- **Firmware Service Baseline**: `smdtserver` `V3.1.1-release`
- **Technical Support**: [support@suntekai.com](mailto:support@suntekai.com)
- **Legacy Vendor Manual**: See [sk7-kiosk-api-reference.md](./sk7-kiosk-api-reference.md) for raw `SmdtManagerNew` (`v1.3`) mappings.

> [!IMPORTANT]
> Standard kiosk applications sign with their own Google Play or enterprise release key. Before releasing production `user` builds with SELinux `Enforcing`, verify with SUNTEK firmware support ([support@suntekai.com](mailto:support@suntekai.com)) that client access to `smdtserver` is permitted in `sepolicy`.

---

## Table of Contents

1. [Architecture, Threading & Caching Model](#1-architecture-threading--caching-model)
2. [`SuntekKioskDevice` API Reference](#2-suntekkioskdevice-api-reference)
3. [Peripheral Helpers Summary](#3-peripheral-helpers-summary)
4. [R8 / ProGuard & Android Manifest Setup](#4-r8--proguard--android-manifest-setup)
5. [Data Models, Enums & Callbacks](#5-data-models-enums--callbacks)

---

## 1. Architecture, Threading & Caching Model

`suntek-kiosk-sdk-v2.0.0.jar` wraps vendor Binder internals behind a strongly-typed Java 8 facade (`SuntekKioskDevice`) and zero-dependency standard Android peripheral helpers (`UsbBarcodeScanner`, `UsbEscPosPrinter`, `Ws2812bLedController`). Consumer R8/ProGuard rules are embedded inside `META-INF/proguard/suntek-kiosk-sdk.pro`.

```mermaid
flowchart LR
    App["Customer Kiosk App"] --> Facade["SuntekKioskDevice (IPC Cache + Validators)"]
    App --> Health["KioskHealthReport (diagnoseSystemHealth)"]
    App --> Scanner["UsbBarcodeScanner (Direct HID / KeyEvent)"]
    App --> Printer["UsbEscPosPrinter (Bulk 4096 B + Reconnect)"]
    App --> Led["Ws2812bLedController (AA 55 / UART Proxy)"]
    Facade --> Svc["Preinstalled Service (smdtserver)"]
    Led --> Facade
    Scanner --> Usb["Android UsbManager / Input"]
    Printer --> Usb
```

### Performance & Lifecycle Guarantees

1. **Zero-Allocation Static Cache (`0` IPC)**: `getStaticDeviceInfo()` returns cached hardware/firmware identity (SN, model, Android/MCU/NPU versions) in `< 20 us` after warm-up.
2. **Bounds Cache (`1` IPC on Set)**: `setBacklight(int)` and `setVolume(int)` cache panel/audio min/max bounds so every write performs 1 Binder IPC instead of 3.
3. **1,000 ms Single-Flight Telemetry Cache**: `getDeviceInfo()`, `getCpuUsage()`, and `getCpuTemperature()` coalesce concurrent telemetry queries inside a `1,000 ms` TTL window (`getDeviceInfo(true)` bypasses the cache), preventing Binder thread-pool contention when `info_getCpuUsage()` blocks in `smdtserver`.
4. **Leak-Free Async Callbacks**: `silentInstallApk` and `silentUninstallApp` clear `AtomicReference` holders immediately upon completion; `startUartReceive` supports deterministic teardown via `stopUartReceive(path)`, `closeUart(path)`, and `releaseListeners()`.

---

## 2. `SuntekKioskDevice` API Reference

Obtain the application-context-bound singleton:

```java
SuntekKioskDevice kiosk = SuntekKioskDevice.getInstance(context);
```

### 2.1 Service Health, Identity & Platform Diagnostics

#### `isServiceAvailable()`, `getApiVersion()`, `invalidateCache()`, `releaseListeners()`

- **`boolean isServiceAvailable()`** (`@since 2.0.0`): Thread-safe check with `2,000 ms` positive cache TTL and automatic `DeadObjectException` rebind reset.
- **`String getApiVersion()`** (`@since 2.0.0`): Returns board service version string (for example, `V3.1.1-release`).
- **`void invalidateCache()`** (`@since 2.0.0`): Clears cached static device info, 1-second telemetry cache, backlight/volume min/max bounds, and service availability TTL.
- **`void releaseListeners()`** (`@since 2.0.0`): Detaches all registered UART callbacks so caller Activities can be garbage-collected immediately. Call in `Activity.onDestroy()` when `isFinishing()`.

#### `getDeviceInfo()`, `getDeviceInfo(boolean forceRefresh)`, `getStaticDeviceInfo()`

- **`KioskResult<DeviceInfo> getStaticDeviceInfo()`** (`@since 2.0.0`): Returns cached immutable device identity without live RAM/storage/CPU polling (`0` Binder IPCs after first call).
- **`KioskResult<DeviceInfo> getDeviceInfo()` / `getDeviceInfo(boolean forceRefresh)`** (`@since 2.0.0`): Combines cached static fields with live `availMemory`, `availStorage`, `cpuTemperature`, and `cpuUsage`. Always invoke off the main thread.

| Field (`DeviceInfo`) | Type | Meaning |
| :--- | :--- | :--- |
| `productModel` / `boardType` | `String` | Customer-facing model (`SK7`) and raw mainboard SKU (`3576SE`). |
| `manufacturer` | `String` | Brand identifier (`SUNTEK Technology Co., Ltd.`). |
| `serialNumber` / `apiVersion` | `String` | Unique hardware serial number and service API string. |
| `androidVersion` / `firmwareVersion` / `kernelVersion` | `String` | OS release, build ID, and Linux kernel version. |
| `mcuVersion` / `npuVersion` / `webViewVersion` | `String` | Co-processor MCU, RKNPU runtime, and Chromium WebView versions. |
| `totalMemory` / `availMemory` / `totalStorage` / `availStorage` | `String` | Reported RAM and flash capacity/availability strings. |
| `cpuTemperature` / `cpuUsage` | `String` | Live thermal sensor and CPU load readings. |

#### `diagnoseSystemHealth()` & Platform Mitigations

- **`KioskHealthReport diagnoseSystemHealth()`** (`@since 2.0.0`): Collects service reachability, `ActivityManager` RAM state, `/proc/meminfo` CMA pool (`CmaFree`/`CmaTotal`), `/sys/fs/selinux/enforce`, Android security patch date, Bluetooth state, and watchdog state, producing an immutable `KioskHealthReport` with pure-English `advisories`.
- **`boolean isBluetoothEnabled()` / `KioskResult<Void> setBluetoothEnabled(boolean)`** (`@since 2.0.0`): Enables or disables Bluetooth; call `setBluetoothEnabled(false)` when Bluetooth peripherals are unused in unattended kiosk deployments.
- **`KioskResult<Void> cleanRecentTasks()`** (`@since 2.0.0`): Clears stale background tasks to reclaim RAM on 4 GB configurations.
- **`KioskResult<Void> reboot()` / `rebootByMcu()` / `shutdown()`** (`@since 2.0.0`): Performs OS reboot, MCU-assisted cold power cycle reboot, or OS power-off.

```java
// Execute off main thread during application startup
SuntekKioskDevice kiosk = SuntekKioskDevice.getInstance(context);
KioskResult<DeviceInfo> infoRes = kiosk.getDeviceInfo();
if (infoRes.isOk()) {
    DeviceInfo info = infoRes.getValue();
    Log.i("SK7Info", info.productModel + " SN=" + info.serialNumber);
} else {
    Log.w("SK7Info", "Query failed: " + infoRes.getError() + " (" + infoRes.getMessage() + ")");
}

KioskHealthReport health = kiosk.diagnoseSystemHealth();
Log.i("KioskHealth", health.toSummaryString());
if (!health.watchdogEnabled) {
    kiosk.setWatchdog(true, 60);
}
```

### 2.2 Display & Kiosk UI Lockdown

| Signature | Validation / Preconditions | Returns |
| :--- | :--- | :--- |
| `KioskResult<DisplayStatus> getDisplayStatus()` | Off main thread | `screenWidth`, `screenHeight`, `backlight`, `backlightMin..Max`, `rotation`, `densityDpi`, `statusBarVisible`, `navBarVisible`, `gestureBarVisible`, `hdmiOutConnected` |
| `KioskResult<Void> setBacklight(int level)` | Clamped to `[backlightMin..backlightMax]` | `OK` or `KioskError` |
| `KioskResult<Void> setBacklightEnabled(boolean enabled)` | None | `OK` or `KioskError` |
| `KioskResult<Void> setDisplayRotation(int degree)` | Rejects values outside `{0, 90, 180, 270}` | `INVALID_PARAM` or `OK` |
| `KioskResult<Void> setStatusBarVisible(boolean visible)` | None | `OK` or `KioskError` |
| `KioskResult<Void> setNavigationBarVisible(boolean visible)` | None | `OK` or `KioskError` |
| `KioskResult<Void> setGestureBarVisible(boolean visible)` | None | `OK` or `KioskError` |
| `boolean isStatusBarDropDownEnabled()` / `KioskResult<Void> setStatusBarDropDownEnabled(boolean)` | None | Drawer drag state |
| `KioskResult<Void> setKioskImmersive(boolean hideAllBars)` | Sets status + navigation + gesture bars | First failing result or `OK` |
| `KioskResult<Void> takeScreenshot(String filePath)` | Rejects relative paths, `..`, `\0`, shell metachars (`; \| & $ \` \r \n`) | `INVALID_PARAM` or `OK` |

### 2.3 Watchdog, RTC Schedule, Audio, Time & Storage

| Signature | Validation / Preconditions | Returns |
| :--- | :--- | :--- |
| `boolean isWatchdogEnabled()` / `int getWatchdogTimeoutSeconds()` | None | Watchdog state (`-1` if unavailable) |
| `KioskResult<Void> setWatchdog(boolean enable, int timeoutSeconds)` | When `enable == true`, enforces `15 <= timeoutSeconds <= 3600` (prevents 1s reboot loop) | `INVALID_PARAM` or `OK` |
| `KioskResult<Void> feedWatchdog()` | Watchdog enabled | `OK` or `KioskError` |
| `boolean isAutoPowerScheduleEnabled()` / `String getAutoPowerScheduleSummary()` | None | RTC state/summary |
| `KioskResult<Void> setAutoPowerSchedule(boolean enable, int[] repeatDays, int onHour, int onMin, int offHour, int offMin)` | Validates `0..23` h and `0..59` m when `enable == true` | `INVALID_PARAM` or `OK` |
| `int getVolume()` / `getVolumeMin()` / `getVolumeMax()` / `KioskResult<Void> setVolume(int vol)` | Clamped to cached `[volMin..volMax]` | Volume integer or `KioskResult` |
| `boolean isVolumeMuted()` / `KioskResult<Void> setVolumeMute(boolean mute)` | None | Mute state or `KioskResult` |
| `String getTimeZone()` / `KioskResult<Void> setTimeZone(String id)` | Non-empty ID `<= 64` chars | Timezone ID or `KioskResult` |
| `KioskResult<Void> setSystemTimeMillis(long epochMs)` | Requires `epochMs >= 1577836800000L` (2020-01-01) | `INVALID_PARAM` or `OK` |
| `boolean isNetworkTimeSyncEnabled()` / `KioskResult<Void> setNetworkTimeSyncEnabled(boolean)` | None | NTP sync state or `KioskResult` |
| `KioskResult<Void> unmountExternalStorage(String path, boolean force, boolean removeEnc)` | Validated safe absolute path | `INVALID_PARAM` or `OK` |

### 2.4 Application Policy, Network & Silent Installation

| Signature | Validation / Security Guard | Returns / Callback |
| :--- | :--- | :--- |
| `String getDefaultLauncher()` / `KioskResult<Void> setDefaultLauncher(String pkg)` | Strict Android package regex `^[a-zA-Z][a-zA-Z0-9_]*(\.[a-zA-Z][a-zA-Z0-9_]*)+$` | Package name or `KioskResult` |
| `String getBootApp()` / `KioskResult<Void> setBootApp(String pkg)` | Empty `""` clears boot app; otherwise strict package regex | Package name or `KioskResult` |
| `String getDaemonApp()` / `KioskResult<Void> setDaemonApp(String pkg, long sec, boolean en)` | Strict package regex when enabled; interval clamped `5..3600` s | Daemon info or `KioskResult` |
| `boolean isSoftKeyboardEnabled()` / `KioskResult<Void> setSoftKeyboardEnabled(boolean)` | None | IME state or `KioskResult` |
| `KioskResult<NetworkStatus> getNetworkStatus()` | Off main thread | Active type, Ethernet/Wi-Fi MAC/IP/gateway/DNS, priority |
| `KioskResult<Void> setEthernetEnabled(boolean)` / `setEthernetDhcp()` | None | `OK` or `KioskError` |
| `KioskResult<Void> setEthernetStaticIp(String ip, String mask, String gw, String dns1, String dns2)` | Strict IPv4 validation (`0..255` octets) on required fields and optional `dns2` | `INVALID_PARAM` or `OK` |
| `void silentInstallApk(String apkPath, Callbacks.InstallCallback cb)` | Safe absolute path, `.apk` suffix, `isFile() && canRead()`; one-shot ref clear (use an app-readable path such as `Context.getExternalFilesDir(...)` on SELinux Enforcing firmware) | Async `cb.onFinished(pkg, err, detail)` |
| `void silentUninstallApp(String pkg, Callbacks.UninstallCallback cb)` | Valid package regex + blocks core OS packages (`android`, `com.android.systemui`, `com.android.settings`, `android.app.smdt.server`); one-shot ref clear | Async `cb.onFinished(pkg, err, detail)` |
| `List<String> getAppWhitelist()` / `addAppWhitelist(String pkg)` / `removeAppWhitelist(String pkg)` | Strict package regex | Package list or `KioskResult` |

Example static Ethernet configuration (using RFC 5737 documentation subnet):

```java
KioskResult<Void> netRes = kiosk.setEthernetStaticIp(
        "192.0.2.10", "255.255.255.0", "192.0.2.1", "192.0.2.2", null);
```

### 2.5 Serial UART, USB Power, GPIO & Relay

| Signature | Validation / Notes |
| :--- | :--- |
| `String resolveUartPath(String logicalName)` / `List<String> listDetectedSerialNodes()` | Maps logical names (for example, `uart1` to `/dev/ttyS1`) and lists `/dev/ttyS*` / `ttyUSB*` / `ttyACM*`. |
| `KioskResult<Void> openUart(String devPath, int baudRate, int dataBits, int stopBits, int parity, int flowCtrl)` | Requires `/dev/tty*` path, standard baud (`1200..921600`), `dataBits 5..8`, `stopBits 1..2`. |
| `KioskResult<Void> sendUart(String devPath, String data, boolean hex)` | Requires `/dev/tty*` path and payload `<= 65,536` chars. |
| `KioskResult<Void> startUartReceive(String devPath, Callbacks.UartDataListener l)` / `void stopUartReceive(String devPath)` | Multiplexes 1 Binder registration per path, copies RX arrays defensively, detaches listener on `stopUartReceive` or `closeUart`. |
| `int getUsbPower(int portType, int portIndex)` / `KioskResult<Void> setUsbPower(int portType, int portIndex, boolean on)` | Queries/controls board USB VBUS rails. |
| `GpioDirection getGpioDirection(int idx)` / `GpioState getGpioState(int idx)` / `KioskResult<Void> setGpio(int idx, dir, state)` | Validates `idx` within `1..64`. |
| `RelayMode getRelayMode()` / `int getRelayEnabledRaw()` / `setRelayMode(mode, delayMs)` / `setRelayEnabled(boolean)` | Controls onboard relay output. |

Example UART RX subscription and silent APK installation:

```java
// 1. Open and subscribe to logical UART ("uart1")
String uartPath = kiosk.resolveUartPath("uart1");
KioskResult<Void> openRes = kiosk.openUart(uartPath, 115200, 8, 1, 0, 0);
if (openRes.isOk()) {
    kiosk.startUartReceive(uartPath, (data, length) -> {
        Log.i("SK7Uart", "RX " + length + " bytes");
    });
} else {
    Log.e("SK7Uart", "openUart failed: " + openRes.getError() + " (" + openRes.getMessage() + ")");
}

// 2. Silent APK install from app-readable path
kiosk.silentInstallApk(apkFile.getAbsolutePath(), (pkg, error, detail) -> {
    if (error.isOk()) {
        Log.i("SK7Apk", "Installed " + pkg);
    } else {
        Log.e("SK7Apk", "Install failed: " + error + " detail=" + detail);
    }
});
```

---

## 3. Peripheral Helpers Summary

See [peripheral-integration-guide.md](./peripheral-integration-guide.md) for complete wiring, `PendingIntent`, and code examples.

- **`UsbBarcodeScanner` (`implements Closeable`)**:
  - `findScanners(UsbManager)`, `isScannerDevice(UsbDevice)`, `hasHidKeyboardInterface(UsbDevice)`
  - `openDirectHid(UsbManager, UsbDevice)`: claims HID interrupt-IN interface (`0x81`) with `force = true`, decoding 8-byte boot-keyboard reports via `decodeHidReport(...)` in O(1) time. Returns `null` on success or an English error reason.
  - `switchToKeyEventMode()`, `onKeyEvent(KeyEvent)`: zero-permission Pre-IME/Post-IME fallback with live `onScanProgress(partial, count)` updates, `setTargetVendorId(int)`, and configurable `setIdleCommitTimeoutMs(30..2000)`.
  - State queries: `getMode()`, `isDirectHidConnected()`, `getConnectedDevice()`, `resetPending()`, `close()`.
- **`UsbEscPosPrinter` (`implements Closeable`)**:
  - `findPrinters(UsbManager)`, `isPrinterDevice(UsbDevice)`, `connect(UsbDevice)`, `isConnected()`, `getDevice()`, `close()`
  - `write(byte[], int timeoutMs)`, `writeWithReconnect(byte[], int timeoutMs)` (auto-recovers disconnect once when initial transfer fails), `readStatus(int maxBytes, int timeoutMs)`
  - `setWriteChunkConfig(int chunkBytes, long pacingMs)` (valid `64..16384` B, `0..500` ms; defaults `4096 B`, `0 ms`)
  - `buildInit()`, `buildFeedAndCut(int)`, `buildNativeQrCode(String, int)`, `buildTextTicket(String, boolean)`, `buildTestReceipt(String, String, String)`
- **`Ws2812bLedController`**:
  - Binary `AA 55` Modbus CRC-16 builders: `buildStaticColorFrame`, `buildSetBrightnessFrame`, `buildSetLedCountFrame`, `buildSetPowerFrame`, `buildQueryStatusFrame`, `buildGetInfoFrame`, `buildFrame`, `isValidReplyFrame`, `crc16Modbus`, `toHexString`.
  - SELinux `Enforcing`-safe transport: `sendFrameViaKioskService(SuntekKioskDevice, String devPath, byte[] frame)`.
  - Concurrent local port probing: `findCandidatePorts()`, `probeLedPort(int timeoutMs)`, `sendAndReceive(String port, byte[] frame, int timeoutMs)`, `invalidatePortConfigCache()`.

---

## 4. R8 / ProGuard & Android Manifest Setup

`sdk/suntek-kiosk-sdk-v2.0.0.jar` embeds `META-INF/proguard/suntek-kiosk-sdk.pro`, which is automatically picked up by AGP R8 when building release APKs:

```proguard
-keep class com.suntek.kiosk.sdk.** { *; }
-keep interface com.suntek.kiosk.sdk.** { *; }
-keep class android.app.smdt.** { *; }
-keep interface android.app.smdt.** { *; }
-dontwarn android.app.smdt.**
-dontwarn android.os.ServiceManager
-dontwarn android.os.SystemProperties
```

Declare optional USB Host / NFC / Audio permissions in `AndroidManifest.xml` as needed by your kiosk modules:

```xml
<uses-feature android:name="android.hardware.usb.host" android:required="false" />
<uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" />
<uses-permission android:name="android.permission.ACCESS_WIFI_STATE" />
<uses-permission android:name="android.permission.NFC" />
```

---

## 5. Data Models, Enums & Callbacks

### `SdkBuildInfo`

| Constant | Value | Meaning |
| :--- | :--- | :--- |
| `SDK_VERSION` | `"2.0.0"` | Compile-time SDK version string |
| `PRODUCT_SERIES` | `"SK7"` | Normalized customer-facing product series |
| `TARGET_ANDROID_SDK` | `34` | Target Android API level |
| `MIN_ANDROID_SDK` | `26` | Minimum supported Android API level |
| `SERVICE_NAME` | `"smdtserver"` | Android system service name |

### `KioskResult<T>` & `KioskError`

- **`KioskResult<T>` methods**: `boolean isOk()`, `KioskError getError()`, `int getRawCode()`, `T getValue()`, `String getMessage()`.
- **`KioskError` values**: `OK (0)`, `NOT_SUPPORTED (-1)`, `INVALID_PARAM (-2)`, `FILE_EXISTS (-3)`, `PERMISSION_DENIED (-4)`, `EXCEPTION (-5)`, `PROPERTY_EXISTS (-6)`, `METHOD_UNSUPPORTED (-7)`, `LITE_RESTRICTED (-8)`, `SERVICE_UNAVAILABLE (-100)`, `SYSTEM_APP_REQUIRED (-101)`, `UNKNOWN (-999)`. See [Error Codes & Troubleshooting](./error-codes-and-troubleshooting.md).

### `DisplayStatus`, `NetworkStatus` & `KioskHealthReport`

- **`DisplayStatus` fields**: `int screenWidth`, `int screenHeight`, `int backlight`, `int backlightMin`, `int backlightMax`, `boolean backlightEnabled`, `int rotation`, `int densityDpi`, `boolean statusBarVisible`, `boolean navBarVisible`, `boolean gestureBarVisible`, `boolean hdmiOutConnected`.
- **`NetworkStatus` fields**: `String currentType`, `boolean ethEnabled`, `String ethMac`, `String ethIp`, `String ethNetmask`, `String ethGateway`, `String ethDns`, `boolean wifiEnabled`, `String wifiMac`, `String wifiIp`, `String wifiNetmask`, `String wifiGateway`, `String wifiDns`, `String[] priority`.
- **`KioskHealthReport` fields**: `boolean serviceAvailable`, `String apiVersion`, `long availMemMb`, `long totalMemMb`, `boolean lowMemory`, `long cmaFreeKb`, `long cmaTotalKb`, `String selinuxMode`, `String securityPatch`, `boolean bluetoothEnabled`, `boolean watchdogEnabled`, `int watchdogTimeoutSec`, `List<String> advisories`, plus `String toSummaryString()`.

### Hardware Enums & `Callbacks`

- **`GpioDirection`**: `INPUT(0)`, `OUTPUT(1)`, `UNKNOWN(-1)`.
- **`GpioState`**: `LOW(0)`, `HIGH(1)`, `UNKNOWN(-1)`.
- **`RelayMode`**: `MANUAL(0)`, `AUTO_HIGH(1)`, `AUTO_LOW(2)`, `UNSUPPORTED(255)`.
- **`Callbacks.UartDataListener`**: `void onData(byte[] data, int length)` (dispatched on SDK background executor with defensively copied `data`).
- **`Callbacks.InstallCallback`**: `void onFinished(String packageName, KioskError error, String detail)`.
- **`Callbacks.UninstallCallback`**: `void onFinished(String packageName, KioskError error, String detail)`.
- **`UsbBarcodeScanner.ScanResult` fields**: `String code`, `long elapsedMs`, `String source`, `String trigger`, `Mode mode`, `int charCount`.
- **`UsbBarcodeScanner.Listener`**: `onScanComplete(ScanResult)`, `onScanProgress(String partial, int charCount)`, `onStateChanged(Mode mode, boolean connected, String detail)`, `onError(String reason)`.
