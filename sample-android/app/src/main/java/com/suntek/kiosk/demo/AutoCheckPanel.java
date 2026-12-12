package com.suntek.kiosk.demo;

import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.content.Context;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.media.AudioManager;
import android.media.audiofx.AcousticEchoCanceler;
import android.media.audiofx.NoiseSuppressor;
import android.net.wifi.WifiManager;
import android.nfc.NfcAdapter;
import android.util.Log;
import android.view.InputDevice;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.suntek.kiosk.sdk.DeviceInfo;
import com.suntek.kiosk.sdk.DisplayStatus;
import com.suntek.kiosk.sdk.GpioDirection;
import com.suntek.kiosk.sdk.GpioState;
import com.suntek.kiosk.sdk.KioskHealthReport;
import com.suntek.kiosk.sdk.KioskResult;
import com.suntek.kiosk.sdk.NetworkStatus;
import com.suntek.kiosk.sdk.RelayMode;
import com.suntek.kiosk.sdk.SdkBuildInfo;
import com.suntek.kiosk.sdk.SuntekKioskDevice;
import com.suntek.kiosk.sdk.UsbEscPosPrinter;
import com.suntek.kiosk.sdk.Ws2812bLedController;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Module 1: One-tap automated self-check suite (14 groups covering SUNTEK SK7 Kiosk SDK + peripherals).
 */
final class AutoCheckPanel {
    private static final String TAG = "SK7_SDK_DEMO";
    private static final int MAX_LOG_LINES = 350;

    private final Activity activity;
    private final LinearLayout rootView;
    private final ScrollView scrollView;
    private final TextView reportView;
    private final TextView passChip;
    private final TextView failChip;
    private final TextView skipChip;
    private final ArrayDeque<String> logLines = new ArrayDeque<>();
    private final AtomicBoolean busy = new AtomicBoolean(false);
    private final AtomicBoolean destroyed = new AtomicBoolean(false);
    private final Runnable onFinishedCallback;

    AutoCheckPanel(Activity activity, Runnable onFinishedCallback) {
        this.activity = activity;
        this.onFinishedCallback = onFinishedCallback;

        rootView = new LinearLayout(activity);
        rootView.setOrientation(LinearLayout.VERTICAL);

        LinearLayout introCard = UiKit.makeCard(activity);
        introCard.addView(UiKit.makeSectionHeader(
                activity,
                DemoI18n.t("自动化实机自检套件 (14组)", "Automated Self-Check Suite (14 Groups)"),
                DemoI18n.t(
                        "按顺序非破坏性地验证 SK7 核心 SDK 能力（服务绑定、设备信息、屏幕/Kiosk、网络、看门狗、GPIO、串口）及整机外设（USB 打印机、扫码枪、NFC、音频、摄像头），并在测试后还原状态。",
                        "Sequentially runs non-destructive checks for core SK7 SDK APIs (service binding, device info, display/kiosk, network, watchdog, GPIO, UART) and peripherals (USB printer, scanner, NFC, audio, camera) with automatic cleanup.")));

        LinearLayout row1 = UiKit.makeRow(activity);
        Button btnRunAll = UiKit.makeButton(activity,
                DemoI18n.t("一键自检 (14组)", "Run All (14)"), UiKit.ACCENT_BLUE, 1.1f);
        Button btnPeriphOnly = UiKit.makeButton(activity,
                DemoI18n.t("仅测外设", "Peripherals"), UiKit.ACCENT_TEAL, 0.9f);
        Button btnHealth = UiKit.makeButton(activity,
                DemoI18n.t("固件健康体检", "Health Audit"), UiKit.ACCENT_GREEN, 0.9f);
        row1.addView(btnRunAll);
        row1.addView(btnPeriphOnly);
        row1.addView(btnHealth);
        introCard.addView(row1);

        LinearLayout row2 = UiKit.makeRow(activity);
        passChip = UiKit.makeStatusChip(activity, DemoI18n.t("通过: 0", "PASS: 0"),
                UiKit.CHIP_GREEN_BG, UiKit.CHIP_GREEN_FG);
        failChip = UiKit.makeStatusChip(activity, DemoI18n.t("失败: 0", "FAIL: 0"),
                UiKit.CHIP_NEUTRAL_BG, UiKit.CHIP_NEUTRAL_FG);
        skipChip = UiKit.makeStatusChip(activity, DemoI18n.t("跳过: 0", "SKIP: 0"),
                UiKit.CHIP_NEUTRAL_BG, UiKit.CHIP_NEUTRAL_FG);

        int chipGap = UiKit.dp(activity, 6);
        for (TextView chip : new TextView[]{passChip, failChip, skipChip}) {
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.rightMargin = chipGap;
            chip.setLayoutParams(clp);
        }

        View spacer = new View(activity);
        spacer.setLayoutParams(new LinearLayout.LayoutParams(0, 0, 1f));
        Button btnClear = UiKit.makeButton(activity, DemoI18n.t("清空日志", "Clear Log"), UiKit.BTN_NEUTRAL, 0f);

        row2.addView(passChip);
        row2.addView(failChip);
        row2.addView(skipChip);
        row2.addView(spacer);
        row2.addView(btnClear);
        introCard.addView(row2);
        rootView.addView(introCard);

        scrollView = new ScrollView(activity);
        scrollView.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.0f));
        reportView = UiKit.createMonospaceLogView(activity, scrollView);
        rootView.addView(scrollView);

        btnRunAll.setOnClickListener(v -> triggerSuite(true));
        btnPeriphOnly.setOnClickListener(v -> triggerSuite(false));
        btnHealth.setOnClickListener(v -> triggerHealthAudit());
        btnClear.setOnClickListener(v -> clearReport());

        appendLog(DemoI18n.t(
                "就绪：点击「一键全项自检」验证 SK7 SDK v" + SdkBuildInfo.SDK_VERSION + " 与外设连通性。",
                "Ready: tap 'Run All Checks' to verify SK7 SDK v" + SdkBuildInfo.SDK_VERSION + " and attached peripherals."));
    }

    View getView() {
        return rootView;
    }

    void onDestroy() {
        destroyed.set(true);
    }

    void triggerSuite(final boolean includeSdkCore) {
        if (destroyed.get()) {
            return;
        }
        if (!busy.compareAndSet(false, true)) {
            appendLog(DemoI18n.t("自检已在运行中，请稍候...", "Self-check already running, please wait..."));
            return;
        }
        clearReport();
        Thread t = new Thread(() -> {
            try {
                runSuite(includeSdkCore);
            } catch (Throwable th) {
                appendLog(DemoI18n.t("[失败] 自检发生未捕获异常: ", "[FAIL] Uncaught self-check error: ")
                        + Log.getStackTraceString(th));
            } finally {
                if (!destroyed.get()) {
                    appendLog(DemoI18n.t("=== 全部自检完成 ===", "=== All Checks Finished ==="));
                    if (onFinishedCallback != null) {
                        activity.runOnUiThread(onFinishedCallback);
                    }
                }
                busy.set(false);
            }
        }, "Sk7AutoCheckWorker");
        t.setDaemon(true);
        t.start();
    }

    void triggerHealthAudit() {
        if (destroyed.get()) {
            return;
        }
        if (!busy.compareAndSet(false, true)) {
            appendLog(DemoI18n.t("自检已在运行中，请稍候...", "Self-check already running, please wait..."));
            return;
        }
        clearReport();
        Thread t = new Thread(() -> {
            try {
                KioskHealthReport report = SuntekKioskDevice.getInstance(activity).diagnoseSystemHealth();
                appendLog(DemoI18n.t("=== SK7 固件与系统健康体检 ===", "=== SK7 Platform Health Audit ==="));
                for (String line : report.toSummaryString().split("\n")) {
                    appendLog(line);
                }
                int[] counts = new int[] {
                        report.serviceAvailable ? 1 : 0,
                        report.serviceAvailable ? 0 : 1,
                        report.advisories.size()
                };
                updateChips(counts[0], counts[1], counts[2]);
            } catch (Throwable th) {
                appendLog(DemoI18n.t("[失败] 健康体检异常: ", "[FAIL] Health audit error: ")
                        + Log.getStackTraceString(th));
            } finally {
                if (!destroyed.get()) {
                    appendLog(DemoI18n.t("=== 健康体检完成 ===", "=== Health Audit Finished ==="));
                }
                busy.set(false);
            }
        }, "Sk7HealthAudit");
        t.setDaemon(true);
        t.start();
    }

    private void runSuite(boolean includeSdkCore) {
        int[] counts = new int[3]; // [pass, fail, skip]
        SuntekKioskDevice dev = SuntekKioskDevice.getInstance(activity);

        appendLog(String.format(Locale.US,
                DemoI18n.t("SUNTEK SK7 自检 | SDK v%s | 含核心接口=%s",
                        "SUNTEK SK7 Self-Check | SDK v%s | includeCore=%s"),
                SdkBuildInfo.SDK_VERSION, includeSdkCore));

        if (includeSdkCore) {
            // 1. Service binding
            boolean avail = dev.isServiceAvailable();
            String apiVer = dev.getApiVersion();
            record(counts, avail, DemoI18n.t("1. 服务绑定", "1. Service Binding"),
                    DemoI18n.t("可用=", "available=") + avail + DemoI18n.t("，接口版本=", ", apiVersion=") + apiVer);

            // 2. Device identity
            KioskResult<DeviceInfo> infoRes = dev.getDeviceInfo();
            if (infoRes.isOk()) {
                DeviceInfo d = infoRes.getValue();
                record(counts, true, DemoI18n.t("2. 设备信息", "2. Device Info"),
                        DemoI18n.t("型号=", "model=") + d.productModel
                                + DemoI18n.t(" (主板=", " (board=") + d.boardType
                                + DemoI18n.t(")，序列号=", "), SN=") + d.serialNumber
                                + ", Android=" + d.androidVersion + ", MCU=" + d.mcuVersion
                                + DemoI18n.t("，内存=", ", RAM=") + d.availMemory + "/" + d.totalMemory);
            } else {
                record(counts, false, DemoI18n.t("2. 设备信息", "2. Device Info"), infoRes.toString());
            }

            // 3. Display & Kiosk bars
            KioskResult<DisplayStatus> dispRes = dev.getDisplayStatus();
            if (dispRes.isOk()) {
                DisplayStatus ds = dispRes.getValue();
                record(counts, true, DemoI18n.t("3. 屏幕与 Kiosk 系统栏", "3. Display & Kiosk Bars"),
                        ds.screenWidth + "x" + ds.screenHeight + " dpi=" + ds.densityDpi
                                + DemoI18n.t(" 旋转=", " rot=") + ds.rotation
                                + DemoI18n.t(" 背光=", " backlight=") + ds.backlight
                                + " [" + ds.backlightMin + ".." + ds.backlightMax + "]"
                                + DemoI18n.t(" 状态栏=", " statusBar=") + ds.statusBarVisible
                                + DemoI18n.t(" 导航栏=", " navBar=") + ds.navBarVisible);
            } else {
                record(counts, false, DemoI18n.t("3. 屏幕与 Kiosk 系统栏", "3. Display & Kiosk Bars"), dispRes.toString());
            }

            // 4. Reversible debug level write/readback
            int origLevel = dev.getApiDebugLevel();
            if (origLevel >= 0) {
                int targetLevel = (origLevel == 1) ? 2 : 1;
                KioskResult<Void> setRes = dev.setApiDebugLevel(targetLevel);
                int readBack = dev.getApiDebugLevel();
                dev.setApiDebugLevel(origLevel);
                boolean ok = setRes.isOk() && readBack == targetLevel;
                record(counts, ok, DemoI18n.t("4. 可逆写回测试", "4. Reversible SDK Write"),
                        DemoI18n.t("原值=", "orig=") + origLevel
                                + DemoI18n.t("，写入=", ", set=") + targetLevel
                                + DemoI18n.t("，回读=", ", readBack=") + readBack
                                + DemoI18n.t("，已恢复=", ", restored=") + origLevel);
            } else {
                record(counts, false, DemoI18n.t("4. 可逆写回测试", "4. Reversible SDK Write"),
                        DemoI18n.t("读取调试级别失败: ", "Failed to read debug level: ") + origLevel);
            }

            // 5. Watchdog & RTC schedule
            boolean wdt = dev.isWatchdogEnabled();
            int wdtTimeout = dev.getWatchdogTimeoutSeconds();
            boolean rtcEn = dev.isAutoPowerScheduleEnabled();
            record(counts, true, DemoI18n.t("5. 看门狗与定时开关机", "5. Watchdog & RTC Power"),
                    DemoI18n.t("看门狗=", "watchdog=") + wdt + " (" + wdtTimeout + "s)"
                            + DemoI18n.t("，定时开关机启用=", ", rtcScheduleEnabled=") + rtcEn);

            // 6. Network & Bluetooth
            KioskResult<NetworkStatus> netRes = dev.getNetworkStatus();
            WifiManager wm = (WifiManager) activity.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            BluetoothManager bm = (BluetoothManager) activity.getSystemService(Context.BLUETOOTH_SERVICE);
            BluetoothAdapter bt = bm != null ? bm.getAdapter() : null;
            if (netRes.isOk()) {
                NetworkStatus ns = netRes.getValue();
                record(counts, true, DemoI18n.t("6. 网络与蓝牙", "6. Network & Bluetooth"),
                        DemoI18n.t("当前=", "active=") + ns.currentType + ", ethMac=" + ns.ethMac
                                + ", wifiIp=" + ns.wifiIp + ", wifiSys=" + (wm != null && wm.isWifiEnabled())
                                + DemoI18n.t("，蓝牙存在=", ", btPresent=") + (bt != null));
            } else {
                record(counts, false, DemoI18n.t("6. 网络与蓝牙", "6. Network & Bluetooth"), netRes.toString());
            }
        }

        if (destroyed.get()) return;

        // 7. Serial UART resolution & nodes
        String uart1 = dev.resolveUartPath("uart1");
        List<String> serialNodes = dev.listDetectedSerialNodes();
        record(counts, !serialNodes.isEmpty(), DemoI18n.t("7. 串口与 TTY 节点", "7. Serial UART & TTY Nodes"),
                "uart1->" + uart1 + DemoI18n.t("，节点=", ", nodes=") + serialNodes);

        // 8. USB tree enumeration
        UsbManager usbMgr = (UsbManager) activity.getSystemService(Context.USB_SERVICE);
        Map<String, UsbDevice> usbMap = usbMgr != null ? usbMgr.getDeviceList() : null;
        int usbCount = usbMap != null ? usbMap.size() : 0;
        StringBuilder usbSummary = new StringBuilder();
        if (usbMap != null) {
            for (UsbDevice u : usbMap.values()) {
                if (usbSummary.length() > 0) usbSummary.append(", ");
                usbSummary.append(String.format(Locale.US, "%04x:%04x(%s)",
                        u.getVendorId(), u.getProductId(),
                        u.getProductName() != null ? u.getProductName().trim() : "USB"));
            }
        }
        record(counts, usbCount > 0, DemoI18n.t("8. USB 外设树", "8. USB Peripheral Tree"),
                DemoI18n.t("数量=", "count=") + usbCount + " [" + usbSummary + "]");

        // 9. USB Thermal Printer discovery
        List<UsbDevice> printers = UsbEscPosPrinter.findPrinters(usbMgr);
        if (!printers.isEmpty()) {
            UsbDevice p = printers.get(0);
            record(counts, true, DemoI18n.t("9. USB 小票打印机", "9. USB ESC/POS Printer"),
                    String.format(Locale.US, DemoI18n.t("已识别 %04x:%04x (%s)，已授权=%s",
                            "detected %04x:%04x (%s), hasPermission=%s"),
                            p.getVendorId(), p.getProductId(), p.getProductName(), usbMgr.hasPermission(p)));
        } else {
            recordSkip(counts, DemoI18n.t("9. USB 小票打印机", "9. USB ESC/POS Printer"),
                    DemoI18n.t("未接入 USB 打印机设备 (Class 7/1)", "No USB Printer Class (7/1) device connected"));
        }

        // 10. HID Scanner & Input devices
        int[] inputIds = InputDevice.getDeviceIds();
        int kbdLike = 0;
        for (int id : inputIds) {
            InputDevice idv = InputDevice.getDevice(id);
            if (idv != null && (idv.getSources() & InputDevice.SOURCE_KEYBOARD) == InputDevice.SOURCE_KEYBOARD) {
                kbdLike++;
            }
        }
        record(counts, inputIds.length > 0, DemoI18n.t("10. HID 扫码枪与输入设备", "10. HID Scanner / Input"),
                DemoI18n.t("输入设备数=", "inputDevices=") + inputIds.length
                        + DemoI18n.t("，键盘类输入源=", ", keyboardSources=") + kbdLike);

        // 11. NFC Hardware
        NfcAdapter nfc = NfcAdapter.getDefaultAdapter(activity);
        if (nfc != null) {
            record(counts, true, DemoI18n.t("11. NFC 读卡器", "11. NFC Adapter"),
                    DemoI18n.t("存在，已开启=", "present, enabled=") + nfc.isEnabled());
        } else {
            recordSkip(counts, DemoI18n.t("11. NFC 读卡器", "11. NFC Adapter"),
                    DemoI18n.t("当前硬件批次未配备 NFC 读卡器", "No NFC adapter on this hardware batch"));
        }

        // 12. GPIO, Relay & LED port candidates
        GpioDirection dir1 = dev.getGpioDirection(1);
        GpioState val1 = dev.getGpioState(1);
        RelayMode relayMode = dev.getRelayMode();
        List<String> ledCandidates = Ws2812bLedController.findCandidatePorts();
        record(counts, dir1 != GpioDirection.UNKNOWN, DemoI18n.t("12. GPIO / 继电器 / 灯带端口", "12. GPIO, Relay & LED Ports"),
                "GPIO1=" + dir1 + "/" + val1
                        + DemoI18n.t("，继电器模式=", ", relayMode=") + relayMode
                        + DemoI18n.t("，灯带候选口=", ", ledPorts=") + ledCandidates);

        // 13. Audio & SDK Volume
        int vol = dev.getVolume();
        int volMax = dev.getVolumeMax();
        AudioManager am = (AudioManager) activity.getSystemService(Context.AUDIO_SERVICE);
        record(counts, vol >= 0 && am != null, DemoI18n.t("13. 音频与音量", "13. Audio & Volume"),
                DemoI18n.t("SDK 音量=", "sdkVol=") + vol + "/" + volMax
                        + ", AEC=" + AcousticEchoCanceler.isAvailable()
                        + ", NS=" + NoiseSuppressor.isAvailable());

        // 14. Camera2 Enumeration
        try {
            CameraManager cm = (CameraManager) activity.getSystemService(Context.CAMERA_SERVICE);
            String[] camIds = cm != null ? cm.getCameraIdList() : new String[0];
            if (camIds.length > 0) {
                StringBuilder cs = new StringBuilder();
                for (String cid : camIds) {
                    Integer facing = cm.getCameraCharacteristics(cid).get(CameraCharacteristics.LENS_FACING);
                    if (cs.length() > 0) cs.append(", ");
                    cs.append("id=").append(cid).append("(").append(UiKit.cameraFacingLabel(facing)).append(")");
                }
                record(counts, true, DemoI18n.t("14. 摄像头枚举", "14. Camera2 Enumeration"), cs.toString());
            } else {
                recordSkip(counts, DemoI18n.t("14. 摄像头枚举", "14. Camera2 Enumeration"),
                        DemoI18n.t("当前未接入摄像头", "No camera connected"));
            }
        } catch (Throwable t) {
            record(counts, false, DemoI18n.t("14. 摄像头枚举", "14. Camera2 Enumeration"), t.getMessage());
        }

        if (destroyed.get()) return;
        appendLog(String.format(Locale.US,
                DemoI18n.t("汇总：通过=%d 失败=%d 跳过=%d", "SUMMARY: PASS=%d FAIL=%d SKIP=%d"),
                counts[0], counts[1], counts[2]));
    }

    private void record(int[] counts, boolean ok, String name, String detail) {
        if (ok) {
            counts[0]++;
            appendLog(DemoI18n.t("[通过] ", "[PASS] ") + name + " -> " + detail);
        } else {
            counts[1]++;
            appendLog(DemoI18n.t("[失败] ", "[FAIL] ") + name + " -> " + detail);
        }
        updateChips(counts[0], counts[1], counts[2]);
    }

    private void recordSkip(int[] counts, String name, String detail) {
        counts[2]++;
        appendLog(DemoI18n.t("[跳过] ", "[SKIP] ") + name + " -> " + detail);
        updateChips(counts[0], counts[1], counts[2]);
    }

    private void updateChips(final int p, final int f, final int s) {
        if (destroyed.get()) return;
        activity.runOnUiThread(() -> {
            if (destroyed.get()) return;
            UiKit.updateStatusChip(passChip, DemoI18n.t("通过: ", "PASS: ") + p,
                    UiKit.CHIP_GREEN_BG, UiKit.CHIP_GREEN_FG);
            UiKit.updateStatusChip(failChip, DemoI18n.t("失败: ", "FAIL: ") + f,
                    f > 0 ? UiKit.CHIP_RED_BG : UiKit.CHIP_NEUTRAL_BG,
                    f > 0 ? UiKit.CHIP_RED_FG : UiKit.CHIP_NEUTRAL_FG);
            UiKit.updateStatusChip(skipChip, DemoI18n.t("跳过: ", "SKIP: ") + s,
                    s > 0 ? UiKit.CHIP_AMBER_BG : UiKit.CHIP_NEUTRAL_BG,
                    s > 0 ? UiKit.CHIP_AMBER_FG : UiKit.CHIP_NEUTRAL_FG);
        });
    }

    private void clearReport() {
        synchronized (logLines) {
            logLines.clear();
        }
        if (!destroyed.get()) {
            activity.runOnUiThread(() -> {
                if (!destroyed.get()) {
                    reportView.setText("");
                }
            });
        }
        updateChips(0, 0, 0);
    }

    private void appendLog(final String msg) {
        Log.i(TAG, msg);
        if (destroyed.get()) return;
        final String snapshot;
        boolean incremental = false;
        synchronized (logLines) {
            if (logLines.size() >= MAX_LOG_LINES) {
                logLines.removeFirst();
                logLines.addLast(msg);
                StringBuilder sb = new StringBuilder();
                for (String line : logLines) {
                    sb.append(line).append('\n');
                }
                snapshot = sb.toString();
            } else {
                logLines.addLast(msg);
                snapshot = msg + '\n';
                incremental = true;
            }
        }
        final boolean isInc = incremental;
        activity.runOnUiThread(() -> {
            if (!destroyed.get()) {
                if (isInc) {
                    reportView.append(snapshot);
                } else {
                    reportView.setText(snapshot);
                }
                scrollView.post(() -> scrollView.fullScroll(View.FOCUS_DOWN));
            }
        });
    }
}
