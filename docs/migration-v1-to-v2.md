# Migrating from SDK v1.x to v2.0.0 (SK7)

This guide helps existing **SUNTEK SK7** integrators migrate Android applications from the archived `v1.0.0` board SDK (`sdk/smdt.jar` on branch `legacy/v1`) to **`v2.0.0`** (`sdk/suntek-kiosk-sdk-v2.0.0.jar` on `main`).

---

## 1. Verify the Kiosk System Service on Target Hardware

Both `v1.0.0` and `v2.0.0` communicate with the preinstalled SK7 kiosk hardware service (`smdtserver`). Confirm service registration on your device over ADB:

```bash
adb shell service list | grep -i smdt
# Expected output on SK7:
# 216 smdtserver: [android.app.smdt.ISmdtManagerNew]
```

If you need an unmodified copy of the original `v1.0.0` `smdt.jar` or legacy `SmdtApiDemo` project, switch to the [`v1.0.0` Release](https://github.com/SUNTEK-Official/suntek-sdk-sk7/releases/tag/v1.0.0) on branch [`legacy/v1`](https://github.com/SUNTEK-Official/suntek-sdk-sk7/tree/legacy/v1).

---

## 2. Gradle Dependency Changes

| Item | Legacy `v1.0.0` (`legacy/v1`) | Unified `v2.0.0` (`main`) |
| :--- | :--- | :--- |
| **SDK Artifact** | `sdk/smdt.jar` (`163 KB`) | `sdk/suntek-kiosk-sdk-v2.0.0.jar` |
| **Primary Entry Point** | `android.app.smdt.SmdtManagerNew` | `com.suntek.kiosk.sdk.SuntekKioskDevice` |
| **Peripheral Helpers** | None (custom app code required) | `UsbBarcodeScanner`, `UsbEscPosPrinter`, `Ws2812bLedController` |
| **Error Handling** | Raw `int` codes (`0`, `-1`, etc.) or `null` | Immutable `KioskResult<T>` + pure-English `KioskError` |
| **Validation & Caching** | Direct uncached Binder calls | Fail-closed `SdkValidators` + static/bounds/1s telemetry caches |
| **R8 / ProGuard** | Manual rules required | Automatic keep rules bundled in `META-INF/proguard/suntek-kiosk-sdk.pro` |

Update `app/build.gradle`:

```groovy
dependencies {
    // Remove legacy libs/smdt.jar before adding v2.0.0 (never bundle both JARs together)
    implementation files('libs/suntek-kiosk-sdk-v2.0.0.jar')
}
```

> [!WARNING]
> Do **not** include both `smdt.jar` and `suntek-kiosk-sdk-v2.0.0.jar` in the same module. For gradual migration, `suntek-kiosk-sdk-v2.0.0.jar` already includes the underlying binder classes so existing references continue to compile while you migrate module by module.

---

## 3. API Mapping Cheat Sheet

### Initialization & Device Identity

| `v1.0.0` (`SmdtManagerNew`) | `v2.0.0` (`SuntekKioskDevice`) | Notes |
| :--- | :--- | :--- |
| `SmdtManagerNew.getInstance(ctx)` | `SuntekKioskDevice.getInstance(ctx)` | Passes `getApplicationContext()` internally |
| *(manual null check)* | `kiosk.isServiceAvailable()` | Thread-safe with `2,000 ms` positive cache TTL & dead-object reset |
| `info_getApiVersion()`, `info_getModel()`, `info_getSerialNumber()`, ... | `kiosk.getStaticDeviceInfo()` / `kiosk.getDeviceInfo()` | Cached static fields (`0` IPC after warm-up) + `1,000 ms` dynamic telemetry cache |
| `info_getCpuUsage()`, `info_getCpuTemperature()` | `kiosk.getCpuUsage()`, `kiosk.getCpuTemperature()` | Coalesced inside the `1,000 ms` single-flight cache |

### Display & Kiosk System Bars

| `v1.0.0` (`SmdtManagerNew`) | `v2.0.0` (`SuntekKioskDevice`) | Notes |
| :--- | :--- | :--- |
| Multiple `disp_get*()` IPC calls | `kiosk.getDisplayStatus()` | Single immutable `DisplayStatus` snapshot with min/max bounds |
| `disp_getLcdBackLightMaxMin` + `disp_setLcdBackLight(0, val, 0, false)` | `kiosk.setBacklight(level)` | Caches `[min..max]` bounds (`1` IPC per write) and clamps automatically |
| `disp_setLcdBackLightEnable(0, en)` | `kiosk.setBacklightEnabled(enabled)` | Returns `KioskResult<Void>` |
| `disp_setDisplayRotation(0, deg)` | `kiosk.setDisplayRotation(degree)` | Rejects values outside `{0, 90, 180, 270}` with `INVALID_PARAM` |
| `disp_setStatusBar` / `disp_setNavigationBar` / `disp_setGestureBar` | `setStatusBarVisible` / `setNavigationBarVisible` / `setGestureBarVisible` / `setKioskImmersive(hideAll)` | Unified `KioskResult<Void>` responses |
| `disp_getStatusBarDrag()` / `disp_setStatusBarDrag(en)` | `isStatusBarDropDownEnabled()` / `setStatusBarDropDownEnabled(en)` | Pull-down drawer control |
| `disp_getScreenShot(path)` | `kiosk.takeScreenshot(filePath)` | Validates safe absolute path before IPC |

### Watchdog, Audio, Network, Silent Apps & Peripherals

| `v1.0.0` (`SmdtManagerNew`) | `v2.0.0` (`SuntekKioskDevice` & Helpers) | Notes |
| :--- | :--- | :--- |
| `sys_setWatchDog(en, sec)` / `sys_setWatchDogFeed()` | `setWatchdog(en, 15..3600)` / `feedWatchdog()` | Enforces safe `>= 15 s` minimum when enabled |
| `sys_getVolumeMaxMin` + `sys_setVolume(v)` | `getVolume()` / `getVolumeMin()` / `getVolumeMax()` / `setVolume(v)` | Bounds cached after first query; `1` IPC per write |
| Multiple `net_get*()` calls | `kiosk.getNetworkStatus()` | Single `NetworkStatus` DTO |
| `net_setNetWorkModel(...)` | `setEthernetDhcp()` / `setEthernetStaticIp(ip, mask, gw, dns1, dns2)` | Strict IPv4 octet validation before IPC |
| `sys_doSilentInstallApp` / `sys_doSilentUninstallApp` | `silentInstallApk` / `silentUninstallApp` | Safe path check, protected OS package guard, one-shot `AtomicReference` clear |
| `dev_getUartPath` / `dev_openUart` / `dev_sendUart` / `dev_receiveUart` | `resolveUartPath` / `openUart` / `sendUart` / `startUartReceive` / `stopUartReceive` / `closeUart` | Validates `/dev/tty*` & baud rates; multiplexes 1 Binder registration per path |
| `custom_getRelayIoMode` / `custom_setRelayIoMode` / `custom_setRelayIoEnable` | `getRelayMode()` / `getRelayEnabledRaw()` / `setRelayMode` / `setRelayEnabled` | Returns `RelayMode` enum |
| *(manual Android USB/HID/serial code)* | `UsbBarcodeScanner`, `UsbEscPosPrinter`, `Ws2812bLedController` | Commercial peripheral helpers with `Closeable` lifecycle |

---

## 4. Lifecycle Cleanup Migration

In `v1.0.0`, registering `dev_receiveUart` directly against `SmdtManagerNew` could retain caller `Activity` references inside remote Binder stubs. In `v2.0.0`:

```java
@Override
protected void onDestroy() {
    super.onDestroy();
    scanner.close();
    printer.close();
    kiosk.stopUartReceive(uartPath);
    if (isFinishing()) {
        kiosk.releaseListeners();
    }
}
```
