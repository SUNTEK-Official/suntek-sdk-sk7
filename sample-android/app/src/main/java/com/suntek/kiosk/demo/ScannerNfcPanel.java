package com.suntek.kiosk.demo;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.graphics.Typeface;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.nfc.NdefMessage;
import android.nfc.NdefRecord;
import android.nfc.NfcAdapter;
import android.nfc.Tag;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcelable;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.suntek.kiosk.sdk.UsbBarcodeScanner;

import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Module 3: Clean reference implementation for {@link UsbBarcodeScanner} (Direct USB-HID +
 * KeyEvent streaming fallback + terminal AudioTrack chime) and {@link NfcAdapter} foreground dispatch.
 */
final class ScannerNfcPanel {
    private static final String ACTION_USB_SCANNER_PERMISSION = "com.suntek.kiosk.demo.USB_SCANNER_PERMISSION";
    private static final int MAX_HISTORY = 30;
    private static final int BEEP_SAMPLE_RATE = 16000;
    private static final int BG_IDLE = Color.parseColor("#EFF6FF");
    private static final int BORDER_IDLE = Color.parseColor("#93C5FD");
    private static final int BG_DONE = Color.parseColor("#DCFCE7");
    private static final int BORDER_DONE = Color.parseColor("#22C55E");

    private final Activity activity;
    private final UsbManager usbManager;
    private final UsbBarcodeScanner usbScanner;
    private final LinearLayout rootView;
    private final ScrollView scrollRoot;
    private final TextView outView;
    private final TextView scannerStatusChip;
    private final TextView latestResultView;
    private final TextView latestMetaView;
    private final TextView historyView;
    private final Button btnUsbMode;
    private final Button btnBeepToggle;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ArrayDeque<String> historyLines = new ArrayDeque<>();
    private final SimpleDateFormat timeFmt = new SimpleDateFormat("HH:mm:ss", Locale.US);
    private final short[] beepPcm = synthesizeChimePcm();
    private final ExecutorService beepExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Sk7ScanBeep");
        t.setDaemon(true);
        return t;
    });

    private BroadcastReceiver usbPermReceiver;
    private BroadcastReceiver usbHotplugReceiver;
    private volatile boolean beepEnabled = true;
    private volatile boolean destroyed = false;
    private volatile boolean tabActive = false;
    private int scanCount = 0;
    private String lastCommittedCode = "";

    private final Runnable flashResetTask = () -> {
        if (!destroyed) setResultBoxStyle(BG_IDLE, BORDER_IDLE);
    };

    ScannerNfcPanel(Activity activity) {
        this.activity = activity;
        this.usbManager = (UsbManager) activity.getSystemService(Context.USB_SERVICE);
        this.usbScanner = new UsbBarcodeScanner(createScannerListener());
        registerUsbReceivers();

        rootView = new LinearLayout(activity);
        rootView.setOrientation(LinearLayout.VERTICAL);

        final String readyText = DemoI18n.t(
                "切到本页签即可直接扫码（支持 USB HID 直读或 KeyEvent 流式捕获），或贴近 NFC 卡片...",
                "Ready: scan via Direct USB-HID or streaming KeyEvent fallback, or tap an NFC card...");
        UiKit.PinnedOutputCard pinnedOut = UiKit.makePinnedOutputCard(
                activity, DemoI18n.t("扫码与 NFC 状态（置顶）", "Scanner & NFC Status (Pinned)"),
                DemoI18n.t("清空", "Clear"), v -> setOutput(readyText));
        outView = pinnedOut.outputView;
        outView.setText(readyText);
        rootView.addView(pinnedOut.root);

        scrollRoot = new ScrollView(activity);
        scrollRoot.setFocusable(true);
        scrollRoot.setFocusableInTouchMode(true);
        scrollRoot.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.0f));
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        scrollRoot.addView(body);
        rootView.addView(scrollRoot);

        // Card 1: Scanner Controls
        LinearLayout scanCard = UiKit.makeCard(activity);
        scanCard.addView(UiKit.makeSectionHeader(activity,
                DemoI18n.t("USB HID 扫码引擎 (NT4600SS)", "USB HID Scanner Engine (NT4600SS)"),
                DemoI18n.t("通过 SDK UsbBarcodeScanner 支持 Direct USB-HID 直读与 KeyEvent 免权流式捕获；App 提示音控制终端扬声器。",
                        "Uses SDK UsbBarcodeScanner for Direct USB-HID or KeyEvent streaming; App Beep controls terminal chime.")));

        scannerStatusChip = UiKit.makeStatusChip(activity, "", UiKit.CHIP_NEUTRAL_BG, UiKit.CHIP_NEUTRAL_FG);
        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        scLp.bottomMargin = UiKit.dp(activity, 8);
        scannerStatusChip.setLayoutParams(scLp);
        scanCard.addView(scannerStatusChip);

        LinearLayout sRow1 = UiKit.makeRow(activity);
        btnUsbMode = UiKit.makeButton(activity, DemoI18n.t("直连 USB 扫码枪", "Direct USB HID"), UiKit.ACCENT_BLUE, 1.1f);
        btnBeepToggle = UiKit.makeButton(activity, formatBeepLabel(), UiKit.ACCENT_GREEN, 1f);
        sRow1.addView(btnUsbMode);
        sRow1.addView(btnBeepToggle);
        scanCard.addView(sRow1);

        LinearLayout sRow2 = UiKit.makeRow(activity);
        Button btnCopy = UiKit.makeButton(activity, DemoI18n.t("复制最新", "Copy Last"), UiKit.ACCENT_TEAL, 1f);
        Button btnClearHist = UiKit.makeButton(activity, DemoI18n.t("清空记录", "Clear History"), UiKit.BTN_NEUTRAL, 1f);
        Button btnEnumHid = UiKit.makeButton(activity, DemoI18n.t("枚举外设", "List HID"), UiKit.BTN_NEUTRAL, 1f);
        sRow2.addView(btnCopy);
        sRow2.addView(btnClearHist);
        sRow2.addView(btnEnumHid);
        scanCard.addView(sRow2);
        body.addView(scanCard);

        // Card 2: Latest Scan Result
        LinearLayout latestCard = UiKit.makeCard(activity);
        latestCard.addView(UiKit.makeSectionTitle(activity, DemoI18n.t("最新扫码结果", "Latest Scan Result")));
        latestResultView = new TextView(activity);
        latestResultView.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        latestResultView.setTextColor(UiKit.TEXT_PRIMARY);
        latestResultView.setTextSize(16f);
        latestResultView.setFocusable(false);
        latestResultView.setFocusableInTouchMode(false);
        latestResultView.setPadding(UiKit.dp(activity, 12), UiKit.dp(activity, 12),
                UiKit.dp(activity, 12), UiKit.dp(activity, 12));
        setResultBoxStyle(BG_IDLE, BORDER_IDLE);
        latestResultView.setText(DemoI18n.t("等待扫码...", "Waiting for barcode / QR scan..."));
        latestCard.addView(latestResultView);

        latestMetaView = UiKit.makeInfoText(activity, DemoI18n.t(
                "提示：点击「直连 USB 扫码枪」可启用绕过 InputDispatcher 的高速直读；或直接免权扫码。",
                "Tip: Tap 'Direct USB HID' to bypass InputDispatcher, or scan directly in fallback mode."));
        LinearLayout.LayoutParams lmLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lmLp.topMargin = UiKit.dp(activity, 6);
        latestMetaView.setLayoutParams(lmLp);
        latestCard.addView(latestMetaView);
        body.addView(latestCard);

        // Card 3: Scan History
        LinearLayout histCard = UiKit.makeCard(activity);
        histCard.addView(UiKit.makeSectionTitle(activity,
                DemoI18n.t("历史扫码记录（最新在前，最多 30 条）", "Scan History (Newest First, Max 30)")));
        historyView = new TextView(activity);
        historyView.setTypeface(Typeface.MONOSPACE);
        historyView.setTextColor(UiKit.TEXT_MONO);
        historyView.setTextSize(11.5f);
        historyView.setFocusable(false);
        historyView.setFocusableInTouchMode(false);
        historyView.setLineSpacing(UiKit.dp(activity, 3), 1.05f);
        historyView.setText(DemoI18n.t("暂无扫码记录", "No scans recorded yet"));
        histCard.addView(historyView);
        body.addView(histCard);

        // Card 4: NFC Reader
        LinearLayout nfcCard = UiKit.makeCard(activity);
        nfcCard.addView(UiKit.makeSectionHeader(activity,
                DemoI18n.t("NFC 非接触读卡 (NfcAdapter)", "NFC Contactless Reader (NfcAdapter)"),
                DemoI18n.t("使用 foreground dispatch 实时捕获卡片 UID 与 NDEF。",
                        "Uses NfcAdapter foreground dispatch to capture tag UID and NDEF.")));
        NfcAdapter adapter = NfcAdapter.getDefaultAdapter(activity);
        String nfcText = adapter == null
                ? DemoI18n.t("未配备 NFC 读卡器", "NFC hardware absent")
                : (adapter.isEnabled()
                ? DemoI18n.t("NFC 已启用，等待贴卡", "NFC ready, tap card")
                : DemoI18n.t("NFC 已关闭，请在系统设置开启", "NFC disabled in Settings"));
        int chipBg = adapter == null ? UiKit.CHIP_AMBER_BG : (adapter.isEnabled() ? UiKit.CHIP_GREEN_BG : UiKit.CHIP_RED_BG);
        int chipFg = adapter == null ? UiKit.CHIP_AMBER_FG : (adapter.isEnabled() ? UiKit.CHIP_GREEN_FG : UiKit.CHIP_RED_FG);
        nfcCard.addView(UiKit.makeStatusChip(activity, nfcText, chipBg, chipFg));
        body.addView(nfcCard);

        btnUsbMode.setOnClickListener(v -> toggleUsbDirectMode());
        btnBeepToggle.setOnClickListener(v -> toggleAppBeep());
        btnCopy.setOnClickListener(v -> copyLatestScan());
        btnClearHist.setOnClickListener(v -> clearHistory());
        btnEnumHid.setOnClickListener(v -> enumerateInputDevices());

        tryAutoConnectDirectHidIfPermitted();
        refreshScannerHardwareStatus();
    }

    View getView() { return rootView; }

    void onTabSelected(boolean active) {
        tabActive = active;
        if (active) {
            ensureScanFocus();
            tryAutoConnectDirectHidIfPermitted();
            refreshScannerHardwareStatus();
        } else {
            usbScanner.resetPending();
        }
    }

    void ensureScanFocus() {
        if (destroyed || !tabActive) return;
        hideSoftKeyboard();
        scrollRoot.requestFocus();
    }

    void onDestroy() {
        destroyed = true;
        tabActive = false;
        mainHandler.removeCallbacksAndMessages(null);
        usbScanner.close();
        beepExecutor.shutdownNow();
        unregisterSafe(usbPermReceiver);
        unregisterSafe(usbHotplugReceiver);
        usbPermReceiver = null;
        usbHotplugReceiver = null;
    }

    boolean handleKeyEvent(KeyEvent event) {
        return !destroyed && tabActive && usbScanner.onKeyEvent(event);
    }

    void onNfcIntent(Intent intent) {
        if (destroyed || intent == null) return;
        String action = intent.getAction();
        if (!NfcAdapter.ACTION_TAG_DISCOVERED.equals(action)
                && !NfcAdapter.ACTION_NDEF_DISCOVERED.equals(action)
                && !NfcAdapter.ACTION_TECH_DISCOVERED.equals(action)) return;
        Tag tag = intent.getParcelableExtra(NfcAdapter.EXTRA_TAG);
        if (tag == null) return;
        String ndefText = extractFirstNdefText(intent);
        setOutput(String.format(Locale.US,
                DemoI18n.t("NFC 读卡成功 | UID=%s\n技术栈=%s%s", "NFC Tag Detected | UID=%s\nTech=%s%s"),
                toHex(tag.getId()), Arrays.toString(tag.getTechList()), ndefText.isEmpty() ? "" : "\nNDEF=" + ndefText));
    }

    private void runOnUi(Runnable task) {
        if (destroyed) return;
        if (Looper.myLooper() == Looper.getMainLooper()) {
            task.run();
        } else {
            mainHandler.post(() -> { if (!destroyed) task.run(); });
        }
    }

    private UsbBarcodeScanner.Listener createScannerListener() {
        return new UsbBarcodeScanner.Listener() {
            @Override public void onScanComplete(UsbBarcodeScanner.ScanResult r) {
                runOnUi(() -> handleScanComplete(r));
            }
            @Override public void onScanProgress(String partial, int count) {
                runOnUi(() -> handleScanProgress(partial, count));
            }
            @Override public void onStateChanged(UsbBarcodeScanner.Mode mode, boolean connected, String detail) {
                runOnUi(() -> {
                    refreshScannerHardwareStatus();
                    setOutput(DemoI18n.t("扫码模式：", "Scanner mode: ") + formatModeLabel(mode) + " (" + detail + ")");
                });
            }
            @Override public void onError(String reason) {
                runOnUi(() -> {
                    refreshScannerHardwareStatus();
                    setOutput(DemoI18n.t("扫码通道异常：", "Scanner error: ") + reason);
                });
            }
        };
    }

    private void registerUsbReceivers() {
        usbPermReceiver = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                if (destroyed || !ACTION_USB_SCANNER_PERMISSION.equals(intent.getAction())) return;
                UsbDevice dev = intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);
                if (intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false) && dev != null) {
                    openDirectHidDevice(dev);
                } else {
                    refreshScannerHardwareStatus();
                    setOutput(DemoI18n.t("未授 USB 权限，使用 KeyEvent 模式。", "USB permission denied; using KeyEvent mode."));
                }
            }
        };
        IntentFilter permFilter = new IntentFilter(ACTION_USB_SCANNER_PERMISSION);
        if (Build.VERSION.SDK_INT >= 33) activity.registerReceiver(usbPermReceiver, permFilter, Context.RECEIVER_NOT_EXPORTED);
        else activity.registerReceiver(usbPermReceiver, permFilter);

        usbHotplugReceiver = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                if (destroyed) return;
                UsbDevice dev = intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);
                if (UsbManager.ACTION_USB_DEVICE_ATTACHED.equals(intent.getAction()) && UsbBarcodeScanner.isScannerDevice(dev)) {
                    tryAutoConnectDirectHidIfPermitted();
                    refreshScannerHardwareStatus();
                } else if (UsbManager.ACTION_USB_DEVICE_DETACHED.equals(intent.getAction())) {
                    UsbDevice cur = usbScanner.getConnectedDevice();
                    if (cur != null && dev != null && cur.getDeviceName().equals(dev.getDeviceName())) {
                        usbScanner.switchToKeyEventMode();
                        refreshScannerHardwareStatus();
                    }
                }
            }
        };
        IntentFilter hpFilter = new IntentFilter();
        hpFilter.addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED);
        hpFilter.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        if (Build.VERSION.SDK_INT >= 33) activity.registerReceiver(usbHotplugReceiver, hpFilter, Context.RECEIVER_EXPORTED);
        else activity.registerReceiver(usbHotplugReceiver, hpFilter);
    }

    private void tryAutoConnectDirectHidIfPermitted() {
        if (usbManager == null || usbScanner.isDirectHidConnected()) return;
        for (UsbDevice d : UsbBarcodeScanner.findScanners(usbManager)) {
            if (UsbBarcodeScanner.isScannerDevice(d) && usbManager.hasPermission(d)) {
                openDirectHidDevice(d);
                return;
            }
        }
    }

    private void toggleUsbDirectMode() {
        if (usbScanner.isDirectHidConnected()) {
            usbScanner.switchToKeyEventMode();
            refreshScannerHardwareStatus();
            return;
        }
        List<UsbDevice> scanners = UsbBarcodeScanner.findScanners(usbManager);
        if (usbManager == null || scanners.isEmpty()) {
            setOutput(DemoI18n.t("未检测到 USB HID 扫码枪设备", "No USB HID barcode scanner found"));
            return;
        }
        UsbDevice target = scanners.get(0);
        if (!usbManager.hasPermission(target)) {
            int flags = Build.VERSION.SDK_INT >= 31
                    ? PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE
                    : PendingIntent.FLAG_UPDATE_CURRENT;
            Intent intent = new Intent(ACTION_USB_SCANNER_PERMISSION).setPackage(activity.getPackageName());
            usbManager.requestPermission(target, PendingIntent.getBroadcast(activity, 1, intent, flags));
            setOutput(String.format(Locale.US, DemoI18n.t("已发现 %04x:%04x，请授权 USB 权限...",
                    "Found %04x:%04x; approve USB permission dialog..."), target.getVendorId(), target.getProductId()));
            return;
        }
        openDirectHidDevice(target);
    }

    private void openDirectHidDevice(UsbDevice device) {
        String err = usbScanner.openDirectHid(usbManager, device);
        refreshScannerHardwareStatus();
        if (err == null) {
            setOutput(String.format(Locale.US, DemoI18n.t("USB HID 直读已激活 (%04x:%04x)",
                    "Direct USB-HID active (%04x:%04x)"), device.getVendorId(), device.getProductId()));
        } else {
            setOutput(DemoI18n.t("USB 直读开启失败（已回退 KeyEvent）：", "Direct USB-HID failed (using KeyEvent): ") + err);
        }
    }

    private void handleScanProgress(String partial, int charCount) {
        if (charCount == 1) {
            latestMetaView.setText(DemoI18n.t("正在接收扫码数据...", "Receiving barcode..."));
        }
    }

    private void handleScanComplete(UsbBarcodeScanner.ScanResult res) {
        scanCount++;
        lastCommittedCode = res.code;
        String ts = timeFmt.format(new Date());
        latestResultView.setText(res.code);
        setResultBoxStyle(BG_DONE, BORDER_DONE);
        mainHandler.removeCallbacks(flashResetTask);
        mainHandler.postDelayed(flashResetTask, 350L);

        latestMetaView.setText(String.format(Locale.US,
                DemoI18n.t("第 #%d 次 | %s | %d 字符 | %d ms | %s | %s",
                        "Scan #%d | %s | %d chars | %d ms | %s | %s"),
                scanCount, formatModeLabel(res.mode), res.charCount, res.elapsedMs, ts, res.source));

        historyLines.addFirst(String.format(Locale.US, "#%d [%s] [%s | %dch | %dms] %s",
                scanCount, ts, formatModeLabel(res.mode), res.charCount, res.elapsedMs, res.code));
        while (historyLines.size() > MAX_HISTORY) historyLines.removeLast();
        renderHistory();
        setOutput(String.format(Locale.US, DemoI18n.t("扫码成功 #%d · %s · %d 字符 · %d ms",
                "Captured #%d · %s · %d chars · %d ms"),
                scanCount, formatModeLabel(res.mode), res.charCount, res.elapsedMs));
        if (beepEnabled && !destroyed) playBeepNow();
    }

    private void toggleAppBeep() {
        beepEnabled = !beepEnabled;
        btnBeepToggle.setText(formatBeepLabel());
        UiKit.setButtonBg(btnBeepToggle, beepEnabled ? UiKit.ACCENT_GREEN : UiKit.BTN_NEUTRAL);
        if (beepEnabled) {
            playBeepNow();
            setOutput(DemoI18n.t(
                    "App 软件提示音已开启（已试听，使用媒体音量通道）。注：扫码枪硬件蜂鸣器需通过设置码配置。",
                    "App software chime ON (preview chime played on media channel). Note: scanner physical buzzer requires its setup barcode."));
        } else {
            setOutput(DemoI18n.t(
                    "App 软件提示音已关闭（扫码枪自身蜂鸣器由硬件固件控制）。",
                    "App software chime OFF (scanner hardware buzzer remains controlled by scanner firmware)."));
        }
    }

    private void renderHistory() {
        if (historyLines.isEmpty()) {
            historyView.setText(DemoI18n.t("暂无扫码记录", "No scans recorded yet"));
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (String line : historyLines) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(line);
        }
        historyView.setText(sb.toString());
    }

    private void clearHistory() {
        usbScanner.resetPending();
        scanCount = 0;
        lastCommittedCode = "";
        historyLines.clear();
        latestResultView.setText(DemoI18n.t("等待扫码...", "Waiting for barcode / QR scan..."));
        latestMetaView.setText(DemoI18n.t("记录已清空，直接刷码即可继续测试。", "History cleared; scan any code to continue."));
        renderHistory();
        setOutput(DemoI18n.t("扫码历史已清空", "Scan history cleared"));
    }

    private void copyLatestScan() {
        if (lastCommittedCode.isEmpty()) {
            setOutput(DemoI18n.t("暂无可复制的扫码内容", "No scan result to copy yet"));
            return;
        }
        ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("SK7 Scan", lastCommittedCode));
            setOutput(DemoI18n.t("已复制最新扫码内容：", "Copied latest scan: ") + lastCommittedCode);
        }
    }

    private void refreshScannerHardwareStatus() {
        UsbDevice connected = usbScanner.getConnectedDevice();
        if (usbScanner.isDirectHidConnected() && connected != null) {
            String prod = connected.getProductName() != null ? connected.getProductName().trim() : "USB Scanner";
            UiKit.updateStatusChip(scannerStatusChip, String.format(Locale.US,
                    DemoI18n.t("USB HID 直读已连接：%s (%04x:%04x)", "Direct USB-HID Active: %s (%04x:%04x)"),
                    prod, connected.getVendorId(), connected.getProductId()), UiKit.CHIP_GREEN_BG, UiKit.CHIP_GREEN_FG);
            btnUsbMode.setText(DemoI18n.t("切回 KeyEvent", "Use KeyEvent"));
            UiKit.setButtonBg(btnUsbMode, UiKit.BTN_NEUTRAL);
            return;
        }
        btnUsbMode.setText(DemoI18n.t("直连 USB 扫码枪", "Direct USB HID"));
        UiKit.setButtonBg(btnUsbMode, UiKit.ACCENT_BLUE);
        List<UsbDevice> scanners = UsbBarcodeScanner.findScanners(usbManager);
        if (!scanners.isEmpty()) {
            UsbDevice d = scanners.get(0);
            String prod = d.getProductName() != null ? d.getProductName().trim() : "USB Scanner";
            UiKit.updateStatusChip(scannerStatusChip, String.format(Locale.US,
                    DemoI18n.t("已就绪 (KeyEvent 流式)：%s (%04x:%04x)", "Ready (KeyEvent Streaming): %s (%04x:%04x)"),
                    prod, d.getVendorId(), d.getProductId()), UiKit.CHIP_GREEN_BG, UiKit.CHIP_GREEN_FG);
        } else {
            UiKit.updateStatusChip(scannerStatusChip, DemoI18n.t(
                    "未检测到外接 HID 扫码枪（仍监听 KeyEvent 输入）",
                    "No External HID Scanner Detected (Listening via KeyEvent)"), UiKit.CHIP_AMBER_BG, UiKit.CHIP_AMBER_FG);
        }
    }

    private void enumerateInputDevices() {
        StringBuilder sb = new StringBuilder();
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice d = InputDevice.getDevice(id);
            if (d == null) continue;
            if (sb.length() > 0) sb.append('\n');
            sb.append(String.format(Locale.US, "#%d %s (%04x:%04x kbd=%d)",
                    id, d.getName(), d.getVendorId(), d.getProductId(), d.getKeyboardType()));
        }
        setOutput(sb.length() > 0 ? sb.toString() : DemoI18n.t("未枚举到输入设备", "No input devices found"));
    }

    private void hideSoftKeyboard() {
        try {
            InputMethodManager imm = (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
            View focus = activity.getCurrentFocus();
            if (imm != null && focus != null) {
                imm.hideSoftInputFromWindow(focus.getWindowToken(), 0);
                focus.clearFocus();
            }
        } catch (Throwable ignored) {
        }
    }

    private void playBeepNow() {
        if (destroyed) return;
        try {
            beepExecutor.execute(() -> {
                if (destroyed) return;
                AudioTrack track = null;
                try {
                    int minBytes = AudioTrack.getMinBufferSize(
                            BEEP_SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
                    track = new AudioTrack.Builder()
                            .setAudioAttributes(new AudioAttributes.Builder()
                                    .setUsage(AudioAttributes.USAGE_MEDIA)
                                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                                    .build())
                            .setAudioFormat(new AudioFormat.Builder()
                                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                    .setSampleRate(BEEP_SAMPLE_RATE)
                                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                                    .build())
                            .setBufferSizeInBytes(Math.max(beepPcm.length * 2, minBytes))
                            .setTransferMode(AudioTrack.MODE_STATIC)
                            .build();
                    track.write(beepPcm, 0, beepPcm.length);
                    track.play();
                    Thread.sleep(140L);
                    track.stop();
                } catch (Throwable ignored) {
                } finally {
                    if (track != null) {
                        try { track.release(); } catch (Throwable ignored) {}
                    }
                }
            });
        } catch (RuntimeException ignored) {
        }
    }

    private static short[] synthesizeChimePcm() {
        int count = (BEEP_SAMPLE_RATE * 120) / 1000;
        short[] pcm = new short[count];
        int half = count / 2;
        int fade = (BEEP_SAMPLE_RATE * 10) / 1000;
        for (int i = 0; i < count; i++) {
            double freq = i < half ? 2200.0 : 2700.0;
            double env = i < fade ? (i / (double) fade) : (i > count - fade ? (count - i) / (double) fade : 1.0);
            pcm[i] = (short) (Math.sin(2.0 * Math.PI * freq * i / BEEP_SAMPLE_RATE) * 18000.0 * env);
        }
        return pcm;
    }

    private void setResultBoxStyle(int bg, int border) {
        if (latestResultView != null) {
            latestResultView.setBackground(UiKit.makeRoundRect(activity, bg, 8, border, 1));
        }
    }

    private String formatBeepLabel() {
        return beepEnabled ? DemoI18n.t("App 提示音: 开", "App Beep: ON") : DemoI18n.t("App 提示音: 关", "App Beep: OFF");
    }

    private static String formatModeLabel(UsbBarcodeScanner.Mode mode) {
        return mode == UsbBarcodeScanner.Mode.DIRECT_USB_HID ? "USB-Direct" : "KeyEvent";
    }

    private static String extractFirstNdefText(Intent intent) {
        Parcelable[] rawMsgs = intent.getParcelableArrayExtra(NfcAdapter.EXTRA_NDEF_MESSAGES);
        if (rawMsgs == null || rawMsgs.length == 0) return "";
        NdefRecord[] recs = ((NdefMessage) rawMsgs[0]).getRecords();
        if (recs == null || recs.length == 0 || recs[0].getPayload() == null) return "";
        return new String(recs[0].getPayload(), StandardCharsets.UTF_8).trim();
    }

    private static String toHex(byte[] bytes) {
        if (bytes == null) return "";
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) sb.append(String.format(Locale.US, "%02X", b & 0xFF));
        return sb.toString();
    }

    private void unregisterSafe(BroadcastReceiver r) {
        if (r != null) {
            try { activity.unregisterReceiver(r); } catch (Throwable ignored) {}
        }
    }

    private void setOutput(final String text) {
        if (destroyed) return;
        activity.runOnUiThread(() -> {
            if (!destroyed) outView.setText(text);
        });
    }
}
