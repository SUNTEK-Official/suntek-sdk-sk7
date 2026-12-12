# SUNTEK SK7 Peripheral Integration Guide

- **Target Hardware**: SUNTEK SK7 Self-Service Kiosk (RK3576, Android 14)
- **SDK Package**: `com.suntek.kiosk.sdk` (`sdk/suntek-kiosk-sdk-v2.0.0.jar`)
- **Technical Support**: [support@suntekai.com](mailto:support@suntekai.com)

---

## 1. USB HID Barcode / QR Scanner (`NT4600SS`, VID `0x060E`)

SK7 units ship with a Newtologic `NT4600SS` scanner (`VID=0x060E`, `PID=0x0960`) enumerated over USB as a Boot Keyboard HID interface (`Class 3 / SubClass 1 / Protocol 1`, single `8-byte` interrupt-IN endpoint `0x81`, `bInterval=4 ms`).

### Mode Comparison (Pure USB Mode)

| Metric | `Mode.DIRECT_USB_HID` | `Mode.KEY_EVENT` Fallback |
| :--- | :--- | :--- |
| **USB Permission Dialog** | Required once (`UsbManager.requestPermission`) | None (receives `Activity.dispatchKeyEvent`) |
| **Android Input Pipeline** | Bypassed (`claimInterface(..., true)` detaches `usbhid`) | Passes through `InputReader` / `InputDispatcher` |
| **Focus / IME / Other Apps** | Zero leaked characters into background inputs | Must forward from foreground Pre-IME/Activity key dispatch |
| **Decode Overhead** | O(1) lookup table | `KeyEvent` + `KeyCharacterMap` lookup |
| **Hardware Inter-Char Delay** | Governed by scanner firmware inter-character delay configuration | Same |

### Complete Java Example (Direct HID + Streaming Fallback)

```java
UsbManager usbManager = (UsbManager) getSystemService(Context.USB_SERVICE);
UsbBarcodeScanner scanner = new UsbBarcodeScanner(new UsbBarcodeScanner.Listener() {
    @Override
    public void onScanComplete(UsbBarcodeScanner.ScanResult result) {
        Log.i("SK7Scan", result.code + " (" + result.elapsedMs + " ms via " + result.mode + ")");
    }

    @Override
    public void onScanProgress(String partial, int charCount) {
        // Real-time streaming preview so users see characters arriving immediately
    }

    @Override
    public void onStateChanged(UsbBarcodeScanner.Mode mode, boolean connected, String detail) {
        Log.i("SK7Scan", "Mode=" + mode + " connected=" + connected + " detail=" + detail);
    }

    @Override
    public void onError(String reason) {
        Log.w("SK7Scan", "Scanner error: " + reason);
    }
});

// Auto-claim Direct USB HID if USB permission is already granted
for (UsbDevice dev : UsbBarcodeScanner.findScanners(usbManager)) {
    if (usbManager.hasPermission(dev)) {
        String err = scanner.openDirectHid(usbManager, dev);
        if (err == null) break;
    }
}
```

Always call `scanner.close()` in `Activity.onDestroy()`, forward keystrokes from your root container's `dispatchKeyEventPreIme(KeyEvent)` (to intercept HID keystrokes before Android's IME IPC stage), and keep `Activity.dispatchKeyEvent(KeyEvent)` as fallback:

```java
LinearLayout root = new LinearLayout(this) {
    @Override
    public boolean dispatchKeyEventPreIme(KeyEvent event) {
        return scanner.onKeyEvent(event) || super.dispatchKeyEventPreIme(event);
    }
};
// Ensure a focusable container holds window focus when no EditText is active,
// and restore focus inside Activity.onResume() and onWindowFocusChanged(true).
root.setFocusable(true);
root.setFocusableInTouchMode(true);
root.requestFocus();

@Override
public boolean dispatchKeyEvent(KeyEvent event) {
    return scanner.onKeyEvent(event) || super.dispatchKeyEvent(event);
}

@Override
protected void onDestroy() {
    scanner.close();
    super.onDestroy();
}
```

### Physical Buzzer & Hardware Transfer Speed Notes

In USB HID keyboard-emulation mode, `NT4600SS` exposes no USB OUT endpoint or vendor HID feature report. Therefore:

1. App-side software chimes (`AudioTrack` on `USAGE_MEDIA`) control only the kiosk terminal speaker, **not** the scanner module's internal buzzer.
2. To reduce inter-character delay (0 ms HID upload speed) or mute/adjust the scanner module's built-in buzzer in pure USB-HID mode, scan the manufacturer's printed configuration barcode sheet, or contact [support@suntekai.com](mailto:support@suntekai.com) for the SK7 scanner setup sheet.

---

## 2. USB ESC/POS Thermal Receipt Printer (`Class 7 / 1`)

SK7 integrates a standard USB Printer Class (`7/1`) receipt printer (`0x0483:0x5743`).

### Android 12 - 14 Explicit `PendingIntent` Requirement

When requesting `UsbManager` permission on Android 12+ (`API 31+`), use `FLAG_MUTABLE` with an explicit package intent, and register the permission receiver with `RECEIVER_NOT_EXPORTED` on Android 13+ (`API 33+`):

```java
Intent permIntent = new Intent(ACTION_USB_PERMISSION);
permIntent.setPackage(getPackageName());
int flags = Build.VERSION.SDK_INT >= 31
        ? PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE
        : PendingIntent.FLAG_UPDATE_CURRENT;
PendingIntent pi = PendingIntent.getBroadcast(context, 0, permIntent, flags);
usbManager.requestPermission(printerDevice, pi);
```

### Printing with Auto-Reconnect (`try-with-resources`)

```java
List<UsbDevice> printers = UsbEscPosPrinter.findPrinters(usbManager);
if (!printers.isEmpty() && usbManager.hasPermission(printers.get(0))) {
    try (UsbEscPosPrinter printer = new UsbEscPosPrinter(usbManager)) {
        String err = printer.connect(printers.get(0));
        if (err != null) {
            Log.e("SK7Print", "Connect failed: " + err);
            return;
        }
        byte[] receipt = UsbEscPosPrinter.buildTestReceipt(
                "SUNTEK SK7 KIOSK", "SN: SK7-DEMO", "https://github.com/SUNTEK-Official/suntek-sdk-sk7");
        int written = printer.writeWithReconnect(receipt, 3000);
        if (written <= 0) {
            Log.e("SK7Print", "Print transfer failed: code=" + written);
        }
    }
}
```

---

## 3. WS2812B Serial Status LED Strip (`STC8G1K08A`, `115200 8N1`)

### Binary Protocol Frame Format

| Offset | Field | Value | Notes |
| :--- | :--- | :--- | :--- |
| `0..1` | Header | `0xAA 0x55` | Fixed sync prefix |
| `2` | `VER` | `0x01` | Protocol version |
| `3` | `CMD` | `0x01..0x09` | `0x01` static RGB, `0x03` brightness, `0x07` power, `0x09` info |
| `4` | `LEN` | `0..16` | Payload byte length |
| `5..5+LEN-1` | `PAYLOAD` | Raw bytes | For static RGB: `[R, G, B, Brightness]` |
| Tail 2 B | `CRC16` | Modbus CRC-16 (LE) | Poly `0xA001`, init `0xFFFF` over `VER + CMD + LEN + PAYLOAD` |

### Choosing Direct Serial vs. SELinux-Safe Kiosk Service Proxy

- **Recommended on Production SELinux `Enforcing` Firmware**: Route commands through `smdtserver` (`sendFrameViaKioskService`) so third-party apps never require raw `/dev/ttyS*` or `stty` file permissions:

```java
byte[] greenFrame = Ws2812bLedController.buildStaticColorFrame(0, 255, 0, 200);
String uartPath = kiosk.resolveUartPath("uart1");
KioskResult<Void> res = Ws2812bLedController.sendFrameViaKioskService(kiosk, uartPath, greenFrame);
```

- **Optional Direct TTY Mode (`Permissive` / Custom Policy Builds)**: Use `Ws2812bLedController.probeLedPort(150)` (concurrent probe across `/dev/ttyUSB*` and `/dev/ttyS*`) followed by `Ws2812bLedController.sendAndReceive(port, frame, 250)`. If `sendAndReceive` returns `0` bytes after a USB-UART replug, clear your cached port path and call `Ws2812bLedController.invalidatePortConfigCache()` before re-probing.

---

## 4. GPIO, Relay & NFC

- **GPIO (`1..64`)**: `kiosk.setGpio(1, GpioDirection.OUTPUT, GpioState.HIGH)` / `kiosk.getGpioState(1)`.
- **Relay**: `kiosk.getRelayMode()` / `kiosk.setRelayEnabled(true)` (hardware-SKU dependent).
- **NFC Reader**: When equipped on the hardware SKU, use `NfcAdapter.enableForegroundDispatch(...)` in `onResume()` / `disableForegroundDispatch(...)` in `onPause()` with `PendingIntent.FLAG_MUTABLE` on Android 12+.
