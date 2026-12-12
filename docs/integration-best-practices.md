# Integration Best Practices (SK7)

Production engineering guidelines for integrating `sdk/suntek-kiosk-sdk-v2.0.0.jar` (`com.suntek.kiosk.sdk`) on **SUNTEK SK7** kiosks running Android 11 - 14.

- **SDK Version**: `2.0.0` (`SdkBuildInfo.SDK_VERSION`)
- **Sample Reference**: `sample-android/` (`com.suntek.kiosk.demo`)
- **Technical Support**: [support@suntekai.com](mailto:support@suntekai.com)

---

## 1. Safe Startup & Non-Target Device Guard

Always probe service availability off the main UI thread before issuing system-level kiosk API calls so your APK degrades cleanly in emulators, CI runners, or non-SK7 test devices:

```java
executor.execute(() -> {
    SuntekKioskDevice kiosk = SuntekKioskDevice.getInstance(getApplicationContext());
    if (!kiosk.isServiceAvailable()) {
        // Gracefully disable hardware-only controls in UI
        return;
    }
    KioskResult<DeviceInfo> staticInfo = kiosk.getStaticDeviceInfo();
    // Safe to bind device info, display controls, watchdog, and UART
});
```

Pass `getApplicationContext()` to `SuntekKioskDevice.getInstance(...)` so the process-wide singleton never retains an `Activity` context.

---

## 2. Threading Rules & IPC Coalescing

`SuntekKioskDevice` performs cross-process Binder IPC to `smdtserver`, and peripheral helpers perform blocking USB/serial I/O. Follow these rules to keep cold startup fast and avoid UI ANRs:

| API / Operation Group | Call on UI Thread? | Recommended Pattern |
| :--- | :---: | :--- |
| `getDeviceInfo()`, `getDisplayStatus()`, `getNetworkStatus()`, `diagnoseSystemHealth()` | **No** | Run on a background `ExecutorService`; use `getStaticDeviceInfo()` (`0` IPC after warm-up) for static headers |
| `getCpuUsage()`, `getCpuTemperature()` | **No** | Poll at `>= 1,000 ms` intervals from a single background worker (backed by SDK's 1,000 ms single-flight cache) |
| SeekBar / Slider `setBacklight(...)`, `setVolume(...)` | **Coalesce first** | Store target progress in an `AtomicInteger` (`pendingValue.set(val)`) and drain latest value on a single worker thread instead of queuing dozens of intermediate Binder calls |
| `UsbBarcodeScanner.openDirectHid(...)`, `UsbEscPosPrinter.writeWithReconnect(...)` | **No** | Run USB enumeration, claim, and bulk writes on a dedicated single-thread worker |
| `Ws2812bLedController.probeLedPort(...)`, `sendAndReceive(...)`, `sendFrameViaKioskService(...)` | **No** | Serial probing and frame I/O wait up to `timeoutMs`; run off main thread |
| `UsbBarcodeScanner.onKeyEvent(KeyEvent)` (`Mode.KEY_EVENT`) | **Yes (Pre-IME)** | Forward synchronously from root view's `dispatchKeyEventPreIme(KeyEvent)` and handle `Listener` callbacks directly if already on `Looper.getMainLooper()` |
| `SuntekKioskDevice.releaseListeners()`, `UsbBarcodeScanner.close()`, `UsbEscPosPrinter.close()` | **Yes** | Safe in `Activity.onDestroy()` |

---

## 3. Lifecycle & Memory-Leak Prevention Checklist

1. **Barcode Scanner (`UsbBarcodeScanner`)**:
   - Call `usbScanner.resetPending()` when switching away from the scan screen (`KEY_EVENT` mode) so partial buffers are cleared.
   - Always call `usbScanner.close()` in `Activity.onDestroy()` to shut down the USB reader thread, release the claimed HID interface, and stop the idle commit scheduler.
2. **Receipt Printer (`UsbEscPosPrinter`)**:
   - Register `UsbManager.ACTION_USB_DEVICE_DETACHED` and call `printer.close()` when the active printer disconnects.
   - Call `printer.close()` in `Activity.onDestroy()` (or use `try-with-resources` for short single-ticket jobs).
3. **Serial UART (`SuntekKioskDevice`)**:
   - Pair `startUartReceive(devPath, listener)` with `stopUartReceive(devPath)` and `closeUart(devPath)` when tearing down serial consumers.
   - In `Activity.onDestroy()`, guard `kiosk.releaseListeners()` with `if (isFinishing())` when sharing a singleton across multiple activities; `releaseListeners()` clears registered `UartDataListener` references while preserving internal registration slots so subsequent screens in the same process can re-attach cleanly.
4. **Handlers & Worker Executors**:
   - Guard all background UI callbacks with a `volatile boolean destroyed` flag and call `mainHandler.removeCallbacksAndMessages(null)` and `executor.shutdownNow()` in `onDestroy()`.

---

## 4. Android 12–14 USB Host & Broadcast Rules

Your application targets Android 11 - 14 (`targetSdk 34`). Follow platform security requirements for dynamic receivers and USB permission dialogs:

```java
// 1. Explicit mutable PendingIntent for UsbManager.requestPermission (API 31+)
Intent permIntent = new Intent(ACTION_USB_PERMISSION);
permIntent.setPackage(getPackageName());
int flags = Build.VERSION.SDK_INT >= 31
        ? PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE
        : PendingIntent.FLAG_UPDATE_CURRENT;
PendingIntent pi = PendingIntent.getBroadcast(context, 0, permIntent, flags);
usbManager.requestPermission(usbDevice, pi);

// 2. Register internal permission receiver as NOT_EXPORTED on Android 13+ (API 33+)
IntentFilter permFilter = new IntentFilter(ACTION_USB_PERMISSION);
if (Build.VERSION.SDK_INT >= 33) {
    context.registerReceiver(permReceiver, permFilter, Context.RECEIVER_NOT_EXPORTED);
} else {
    context.registerReceiver(permReceiver, permFilter);
}

// 3. Register system broadcasts (USB attach/detach, PACKAGE_ADDED/REPLACED) as EXPORTED on API 33+
IntentFilter usbFilter = new IntentFilter(UsbManager.ACTION_USB_DEVICE_DETACHED);
if (Build.VERSION.SDK_INT >= 33) {
    context.registerReceiver(detachReceiver, usbFilter, Context.RECEIVER_EXPORTED);
} else {
    context.registerReceiver(detachReceiver, usbFilter);
}
```

---

## 5. R8 / ProGuard Release Builds

`sdk/suntek-kiosk-sdk-v2.0.0.jar` packages `META-INF/proguard/suntek-kiosk-sdk.pro`. Standard Android Gradle Plugin builds with `minifyEnabled true` preserve all required SDK symbols and AIDL classes automatically without requiring manual rules in your app's `proguard-rules.pro`.

Always test release builds (`./gradlew assembleRelease`) on a real SK7 unit before shipping to verify AIDL/Binder reflection paths remain intact.

---

## 6. Production Kiosk Operational Notes

- **Watchdog Safety**: Enable hardware watchdog protection on unattended kiosks (`kiosk.setWatchdog(true, 60)`) and feed at less than half the configured interval (for example, every `20`–`25` seconds via `kiosk.feedWatchdog()`). Never set timeouts `< 15 s` (`SdkValidators` rejects values outside `15..3600`).
- **Pre-IME Focus Retention for KeyEvent Scanning**: If `Mode.KEY_EVENT` is used without an `EditText` (to prevent the on-screen soft keyboard from popping up), mark your focus container `setFocusable(true)` and `setFocusableInTouchMode(true)`, intercept in `dispatchKeyEventPreIme(KeyEvent)`, and re-request focus in `onResume()` and `onWindowFocusChanged(true)` after dialogs close.
- **Startup Platform Check**: Run `kiosk.diagnoseSystemHealth()` once off the main thread during kiosk initialization to log SELinux mode, `smdtserver` connectivity, available memory/CMA, watchdog status, and Bluetooth state. Call `kiosk.setBluetoothEnabled(false)` when Bluetooth peripherals are unused, and use `kiosk.cleanRecentTasks()` periodically on unattended 4 GB deployments if background tasks accumulate.
- **Silent APK Installation Path**: `silentInstallApk(apkPath, callback)` verifies `file.isFile() && file.canRead()` from your app process before forwarding to `smdtserver`. Stage OTA APK files inside an app-accessible path such as `Context.getExternalFilesDir(null)`.
- **Uninstalling Apps**: `silentUninstallApp(pkg, callback)` blocks uninstalling core Android and kiosk service packages (`android`, `com.android.systemui`, `com.android.settings`, `android.app.smdt.server`, `com.smdt.server`).
