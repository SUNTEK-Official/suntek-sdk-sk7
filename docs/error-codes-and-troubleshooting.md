# Error Codes, Handling Patterns & Troubleshooting Guide (SK7)

- **SDK Package**: `com.suntek.kiosk.sdk` (`sdk/suntek-kiosk-sdk-v2.0.0.jar`)
- **Verified Target**: SUNTEK SK7 Self-Service Kiosk (RK3576, Android 14, `smdtserver` `V3.1.1-release`)
- **Technical Support**: [support@suntekai.com](mailto:support@suntekai.com)

---

## 1. Error Model & Handling Patterns

`SuntekKioskDevice` normalizes all system-service return codes and client-side validation checks into immutable `KioskResult<T>` values paired with the pure-English `KioskError` enum. Peripheral helpers (`UsbBarcodeScanner`, `UsbEscPosPrinter`, `Ws2812bLedController`) expose explicit return values or error callbacks.

### 1.1 Handling `KioskResult<T>`

```java
KioskResult<Void> res = kiosk.setEthernetStaticIp(
        "192.0.2.10", "255.255.255.0", "192.0.2.1", "192.0.2.2", null);

if (!res.isOk()) {
    switch (res.getError()) {
        case INVALID_PARAM:
            Log.w("SK7Net", "Rejected locally: " + res.getMessage());
            break;
        case SERVICE_UNAVAILABLE:
            Log.e("SK7Net", "smdtserver unavailable; verify service binding");
            break;
        case NOT_SUPPORTED:
        case METHOD_UNSUPPORTED:
            Log.i("SK7Net", "Hardware or firmware build does not expose this control");
            break;
        case SYSTEM_APP_REQUIRED:
        case PERMISSION_DENIED:
            Log.e("SK7Net", "Insufficient signature or OS privilege");
            break;
        default:
            Log.e("SK7Net", "Failed err=" + res.getError()
                    + " rawCode=" + res.getRawCode()
                    + " msg=" + res.getMessage());
            break;
    }
}
```

### 1.2 Service Rebind & Async Callback Guarantees

- **Automatic `DeadObjectException` Recovery**: When a remote Binder call throws `DeadObjectException`, `SuntekKioskDevice` clears the cached `manager` reference, resets `isServiceAvailable()` cache TTL, clears `uartRegistered`, and returns `KioskError.EXCEPTION` (`-5`) or safe default values. The next call attempts `SmdtManagerNew.getInstance(appContext)` automatically off the main thread.
- **One-Shot Callback Teardown**: `silentInstallApk` and `silentUninstallApp` wrap caller callbacks in an `AtomicReference` cleared immediately via `getAndSet(null)` upon completion or binder failure so finished `Activity` instances are never retained.

---

## 2. `KioskError` Return Code Matrix

| Code | Constant | Trigger Condition | Recommended Developer Action |
| :---: | :--- | :--- | :--- |
| `0` | `OK` | Operation succeeded cleanly. | Proceed normally. |
| `-1` | `NOT_SUPPORTED` | Hardware peripheral or feature not equipped on this SK7 SKU (for example, NFC or relay). | Hide or disable the optional module gracefully. |
| `-2` | `INVALID_PARAM` | Local fail-closed validator in `SdkValidators` or argument guard rejected the input (see validation rules below). | Inspect `res.getMessage()` and fix caller inputs before calling the SDK. |
| `-3` | `FILE_EXISTS` | Target output file already exists (for example, `takeScreenshot` destination). | Delete or timestamp the destination path before retrying. |
| `-4` | `PERMISSION_DENIED` | Caller lacks OS/Binder permission, or `silentUninstallApp` blocked a protected package (`android`, `com.android.systemui`, `com.android.settings`, `com.android.providers.settings`, `android.app.smdt.server`, `com.smdt.server`). | Verify runtime/OS permissions; never attempt to uninstall protected core packages. |
| `-5` | `EXCEPTION` | Remote `DeadObjectException` or unexpected IPC/I/O exception. | Run outside the UI thread and retry once service binding recovers. |
| `-6` | `PROPERTY_EXISTS` | Target system configuration property already exists. | Update or clear the existing configuration key first. |
| `-7` | `METHOD_UNSUPPORTED` | `smdtserver` build does not implement this optional transaction. | Degrade gracefully and log feature unavailability. |
| `-8` | `LITE_RESTRICTED` | Feature restricted by firmware profile. | Contact [support@suntekai.com](mailto:support@suntekai.com) for compatible firmware options. |
| `-100` | `SERVICE_UNAVAILABLE` | `smdtserver` could not be resolved (non-SUNTEK hardware or SELinux policy denial). | Gate hardware calls with `kiosk.isServiceAvailable()` and verify `sepolicy` on production `Enforcing` builds. |
| `-101` | `SYSTEM_APP_REQUIRED` | Privileged hardware toggle requires `android.uid.system` signature. | Request platform signing if required, or use standard Android APIs. |
| `-999` | `UNKNOWN` | Unmapped non-zero error code returned by the underlying system service. | Record `res.getRawCode()` and contact [support@suntekai.com](mailto:support@suntekai.com). |

### Local Fail-Closed `INVALID_PARAM` Rules (`SdkValidators`)

1. **`takeScreenshot` / `unmountExternalStorage`**: Path must be non-empty, `<= 512` chars, start with `/`, contain no `..` path segments, and exclude `\0`, `;`, `|`, `&`, `$`, `` ` ``, `\r`, `\n`.
2. **`silentInstallApk`**: Passes safe path rules, ends with `.apk` (case-insensitive), and passes `file.isFile() && file.canRead()` from the caller process.
3. **Package names (`setDefaultLauncher`, `setBootApp`, `setDaemonApp`, `silentUninstallApp`, whitelist APIs)**: Must match `^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+$` (`<= 255` chars; empty string `""` allowed in `setBootApp` to clear boot launch).
4. **`setWatchdog(true, timeoutSeconds)`**: Enforces `15 <= timeoutSeconds <= 3600` seconds to prevent accidental short-timer reboot loops.
5. **`setDisplayRotation(degree)`**: Accepts only `{0, 90, 180, 270}`.
6. **`setSystemTimeMillis(epochMillis)`**: Requires timestamp `>= 1577836800000L` (`2020-01-01T00:00:00Z`).
7. **`setAutoPowerSchedule(true, ...)`**: Enforces `0..23` hours and `0..59` minutes.
8. **Serial UART (`openUart`, `closeUart`, `sendUart`, `startUartReceive`)**: Path must start with `/dev/tty`, baud rate must be in `{1200, 2400, 4800, 9600, 19200, 38400, 57600, 115200, 230400, 460800, 921600}`, `dataBits 5..8`, `stopBits 1..2`, `parity 0..2`, `flowCtrl 0..2`, and payload `<= 65,536` chars.
9. **`setEthernetStaticIp`**: Requires strict `0..255` dotted IPv4 octets on `ip`, `netmask`, `gateway`, `dns1` (and optional `dns2`).

---

## 3. Peripheral Helper Error Analysis

### 3.1 `UsbBarcodeScanner` (`DIRECT_USB_HID` & `KEY_EVENT`)

| Method / Callback | Error Output / Behavior | Cause | Resolution |
| :--- | :--- | :--- | :--- |
| `openDirectHid(um, dev)` | `"Scanner instance is closed"` | Called after `close()`. | Instantiate a new `UsbBarcodeScanner` tied to the active lifecycle. |
| `openDirectHid(um, dev)` | `"USB permission has not been granted"` | `usbManager.hasPermission(dev)` is `false`. | Request permission via explicit `PendingIntent` (`FLAG_MUTABLE` on API 31+) and retry in the broadcast receiver. |
| `openDirectHid(um, dev)` | `"USB HID interrupt-IN endpoint not found"` | Selected device has no Class `3` interrupt-IN endpoint. | Filter candidates using `UsbBarcodeScanner.findScanners(usbManager)`. |
| `openDirectHid(um, dev)` | `"UsbManager.openDevice returned null"` or `"Failed to claim USB HID interface"` | Kernel/USB handle busy or transient disconnect. | Keep using `Mode.KEY_EVENT` fallback and retry on `ACTION_USB_DEVICE_ATTACHED`. |
| `Listener.onError("USB scanner detached")` | Fires `onError` + `onStateChanged(DIRECT_USB_HID, false, "USB disconnected")`; switches internal mode back to `KEY_EVENT`. | USB disconnect detected after 6 consecutive fast transfer errors (`isUsbDevicePresent == false`). | Refresh UI mode indicator; auto-reopen in `ACTION_USB_DEVICE_ATTACHED` if desired. |
| `onKeyEvent` returns `false` | Keystrokes ignored during `DIRECT_USB_HID`. | By design, `DIRECT_USB_HID` reads raw HID reports on EP `0x81` and ignores Android key events. | Call `switchToKeyEventMode()` first if software `KeyEvent` input must be processed. |

### 3.2 `UsbEscPosPrinter`

| Method | Return / Value | Cause | Resolution |
| :--- | :--- | :--- | :--- |
| `connect(dev)` | Non-null error string (same checks as above, requiring Printer Class `7/1` bulk-OUT endpoint) | Missing permission, wrong USB device, or claimed interface failure. | Verify device via `findPrinters(usbManager)` and check `usbManager.hasPermission(dev)`. |
| `write(data, timeoutMs)` | `-1` | Printer not connected or connection closed. | Call `connect(dev)` first, or use `writeWithReconnect(data, timeoutMs)`. |
| `write(data, timeoutMs)` | `0 < n < data.length` | Transfer failed or device detached after partial chunks were already sent. | Inspect cable/power state before reprinting to avoid duplicate partial receipts. |
| `writeWithReconnect(data, timeoutMs)` | `<= 0` | Initial write failed **and** single rediscovery/reconnect attempt either found no permitted printer or failed again. | Prompt user to check paper/cable/power and grant USB permission if the device re-enumerated cleanly. |

### 3.3 `Ws2812bLedController`

| Method | Symptom / Return | Cause | Resolution |
| :--- | :--- | :--- | :--- |
| `sendAndReceive(...)` | Returns `new byte[0]` (`reply.length == 0`) | Invalid `/dev/tty*` path, missing RW permission (`Enforcing` SELinux or wrong node permissions), or controller unplugged/moved. | Call `invalidatePortConfigCache()` and re-run `probeLedPort()`, or switch to `sendFrameViaKioskService(...)`. |
| `isValidReplyFrame(reply)` | `false` | Partial read timeout, wrong baud (`115200 8N1`), or bus noise. | Increase `timeoutMs` (e.g., `250 ms`), verify `115200 8N1`, and confirm ground wiring. |
| `sendFrameViaKioskService(...)` | `KioskResult` error | `smdtserver` unavailable or UART open/write rejected. | Verify `device.isServiceAvailable()` and `kiosk.resolveUartPath("uart1")`. |

---

## 4. Common Troubleshooting Matrix

| Symptom | Root Cause | Resolution |
| :--- | :--- | :--- |
| **USB permission dialog never appears on Android 12–14** | `PendingIntent` missing `FLAG_MUTABLE`, missing `setPackage()`, or receiver registered without `RECEIVER_NOT_EXPORTED` on Android 13+. | Use `PendingIntent.FLAG_UPDATE_CURRENT \| PendingIntent.FLAG_MUTABLE`, call `intent.setPackage(getPackageName())`, and pass `Context.RECEIVER_NOT_EXPORTED`. |
| **Barcode `KEY_EVENT` input is slow or triggers soft IME** | Key events intercepted in `Activity.dispatchKeyEvent()` after `ImeInputStage` Binder IPC, or non-`EditText` focus lost after dialog dismissal. | Intercept in root container's `dispatchKeyEventPreIme(KeyEvent)`, keep container focusable, and restore focus in `onResume()` / `onWindowFocusChanged(true)`. See [Peripheral Integration Guide](./peripheral-integration-guide.md). |
| **Uppercase characters broken or Shift leaks to IME** | Old SDK builds passed `KEYCODE_SHIFT_*` straight to IME while consuming regular keys. | Upgrade to SDK `v2.0.0`, which consumes `KEYCODE_SHIFT_LEFT`/`RIGHT` in Pre-IME while preserving `META_SHIFT_ON`. |
| **`silentInstallApk` returns `INVALID_PARAM` (`-2`) on production firmware** | `isSafeApkPath` checks `file.canRead()` in the app process, which fails under SELinux `Enforcing` for `/data/local/tmp/*.apk`. | Stage the APK inside an app-readable path such as `getExternalFilesDir(null)` or app cache (`chmod` readable by service if required). |
| **UART RX stops delivering data after closing and reopening an `Activity`** | Calling only `releaseListeners()` clears active slots; closing port with legacy `releaseListeners()` cleanup or omitting `stopUartReceive`. | Upgrade to `v2.0.0` (retains reusable listener slots across `releaseListeners()` and clears registration in `closeUart()`), and always unregister in `onDestroy()`. |
| **ESC/POS printer throws no error but prints nothing after USB replug** | Cached `UsbDeviceConnection` points to an invalidated device handle. | Call `printer.writeWithReconnect(bytes, 3000)` and listen for `ACTION_USB_DEVICE_DETACHED` to close stale connections cleanly. |
| **LED strip stops responding after USB-UART adapter replug** | App caches old `/dev/ttyUSB0` path and `CONFIGURED_PORTS` `stty` state while kernel re-enumerated `/dev/ttyUSB1`. | On empty reply, clear app's cached port path and call `Ws2812bLedController.invalidatePortConfigCache()` before re-probing. |
| **`setWatchdog(true, 5)` returns `INVALID_PARAM` (`-2`)** | Timeout below minimum safe threshold (`15 s`). | Pass `15..3600` seconds and call `feedWatchdog()` at `< 50%` of timeout. |
| **Activity retained in memory after finish or rotation** | `UsbBarcodeScanner`, `UsbEscPosPrinter`, `Handler`, or `UartDataListener` not closed. | Close peripherals (`close()`), remove `Handler` callbacks, call `stopUartReceive(path)`, and call `kiosk.releaseListeners()` when `isFinishing()`. |
| **`smdtserver` calls return `SERVICE_UNAVAILABLE` (`-100`)** | Running on a non-SK7 Android device/emulator, or SELinux `Enforcing` blocks client package access. | Guard startup with `kiosk.isServiceAvailable()` and verify `sepolicy` allowlist with SUNTEK support. |

---

## 5. Diagnostic Log Collection Commands

Before contacting [support@suntekai.com](mailto:support@suntekai.com), collect a complete diagnostic bundle over ADB:

```bash
# 1. Verify kiosk system service, SELinux mode, and OS build
adb shell "service list | grep -i smdt; getenforce; getprop ro.build.display.id; getprop ro.build.version.security_patch" > sk7_env.txt

# 2. Inspect attached USB devices and active input method focus state
adb shell "dumpsys usb; echo '---IME---'; dumpsys input_method | grep -E 'mCurMethodId|mInputShown|mServedView'" > sk7_usb_ime.txt

# 3. Check available RAM and CMA pool
adb shell "cat /proc/meminfo | grep -E 'MemTotal|MemAvailable|CmaTotal|CmaFree'" > sk7_mem.txt

# 4. Capture application and service logs during reproduction
adb logcat -c
# Reproduce the issue now, then press Ctrl+C after capturing:
adb logcat -v time | grep -iE "SK7|Suntek|smdt|Usb|Barcode|Printer|AndroidRuntime" > sk7_logcat.txt
```
