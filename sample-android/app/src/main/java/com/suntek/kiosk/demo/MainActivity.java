package com.suntek.kiosk.demo;

import android.Manifest;
import android.app.Activity;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.nfc.NfcAdapter;
import android.nfc.tech.NfcA;
import android.nfc.tech.NfcB;
import android.nfc.tech.NfcF;
import android.nfc.tech.NfcV;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsetsController;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.suntek.kiosk.sdk.DeviceInfo;
import com.suntek.kiosk.sdk.KioskResult;
import com.suntek.kiosk.sdk.SdkBuildInfo;
import com.suntek.kiosk.sdk.SuntekKioskDevice;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * SUNTEK SK7 Kiosk SDK customer-facing 8-module Light-theme bilingual (EN / ZH) Demo entry point.
 * Uses lazy tab inflation and zero synchronous Binder IPCs on the main thread for fast cold start.
 */
public class MainActivity extends Activity {
    private static final int TAB_AUTO = 0;
    private static final int TAB_PRINTER = 1;
    private static final int TAB_SCAN_NFC = 2;
    private static final int TAB_IO_LED = 3;
    private static final int TAB_UART_USB = 4;
    private static final int TAB_AUDIO_CAM = 5;
    private static final int TAB_NET_APK = 6;
    private static final int TAB_SYSTEM = 7;
    private static final int TAB_COUNT = 8;

    private static final String STATE_TAB = "active_tab";
    private static final String EXTRA_APPLY_RECREATE = "_apply_on_recreate";
    private static final int REQ_PERMISSIONS = 1000;

    private TextView statusBanner;
    private TextView svcChip;
    private FrameLayout contentContainer;
    private final Button[] tabButtons = new Button[TAB_COUNT];
    private final View[] tabPanels = new View[TAB_COUNT];

    private AutoCheckPanel autoCheckPanel;
    private PrinterPanel printerPanel;
    private ScannerNfcPanel scannerNfcPanel;
    private IoLedPanel ioLedPanel;
    private SerialUsbPanel serialUsbPanel;
    private AudioCameraPanel audioCameraPanel;
    private NetworkInstallPanel networkInstallPanel;
    private SystemKioskPanel systemKioskPanel;
    private SystemMonitorBar systemMonitorBar;

    private final ExecutorService bannerWorker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "BannerProbe");
        t.setDaemon(true);
        return t;
    });

    private NfcAdapter nfcAdapter;
    private int currentTab = TAB_AUTO;
    private boolean permissionDialogInFlight = false;
    private volatile boolean destroyed = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        Intent launch = getIntent();
        boolean isFreshOrIntentRecreate = (savedInstanceState == null)
                || (launch != null && launch.getBooleanExtra(EXTRA_APPLY_RECREATE, false));
        String intentLang = (isFreshOrIntentRecreate && launch != null) ? launch.getStringExtra("lang") : null;
        if (launch != null) {
            launch.removeExtra("lang");
        }
        DemoI18n.init(this, intentLang);
        super.onCreate(savedInstanceState);

        nfcAdapter = NfcAdapter.getDefaultAdapter(this);

        LinearLayout root = new LinearLayout(this) {
            @Override
            public boolean dispatchKeyEventPreIme(KeyEvent event) {
                if (currentTab == TAB_SCAN_NFC && scannerNfcPanel != null && scannerNfcPanel.handleKeyEvent(event)) {
                    return true;
                }
                return super.dispatchKeyEventPreIme(event);
            }
        };
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(UiKit.BG_PAGE);

        LinearLayout headerWrap = new LinearLayout(this);
        headerWrap.setOrientation(LinearLayout.VERTICAL);
        headerWrap.setBackgroundColor(UiKit.BG_HEADER);
        int hPad = UiKit.dp(this, 12);
        int vPad = UiKit.dp(this, 10);
        headerWrap.setPadding(hPad, vPad, hPad, UiKit.dp(this, 8));

        LinearLayout headerRow = new LinearLayout(this);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(this);
        title.setText(DemoI18n.t(
                "SK7 自助终端 SDK 演示 v" + SdkBuildInfo.SDK_VERSION,
                "SK7 Kiosk SDK Demo v" + SdkBuildInfo.SDK_VERSION));
        title.setTextColor(UiKit.TEXT_PRIMARY);
        title.setTextSize(17f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        headerRow.addView(title);

        svcChip = UiKit.makeStatusChip(this, DemoI18n.t("探测中", "Probing"),
                UiKit.CHIP_NEUTRAL_BG, UiKit.CHIP_NEUTRAL_FG);
        LinearLayout.LayoutParams chipLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        chipLp.rightMargin = UiKit.dp(this, 6);
        svcChip.setLayoutParams(chipLp);
        headerRow.addView(svcChip);

        Button btnLang = UiKit.makeButton(this, DemoI18n.isZh() ? "EN" : "中文", UiKit.ACCENT_TEAL, 0f);
        btnLang.setMinHeight(UiKit.dp(this, 36));
        btnLang.setMinimumHeight(UiKit.dp(this, 36));
        btnLang.setPadding(UiKit.dp(this, 12), UiKit.dp(this, 4), UiKit.dp(this, 12), UiKit.dp(this, 4));
        btnLang.setOnClickListener(v -> {
            if (getIntent() != null) {
                getIntent().removeExtra("lang");
            }
            DemoI18n.toggle(MainActivity.this);
            recreate();
        });
        headerRow.addView(btnLang);
        headerWrap.addView(headerRow);

        statusBanner = new TextView(this);
        statusBanner.setTextColor(UiKit.TEXT_MUTED);
        statusBanner.setTextSize(11.5f);
        statusBanner.setText(DemoI18n.t("正在初始化硬件服务...", "Initializing kiosk service..."));
        LinearLayout.LayoutParams banLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        banLp.topMargin = UiKit.dp(this, 3);
        banLp.bottomMargin = UiKit.dp(this, 8);
        statusBanner.setLayoutParams(banLp);
        headerWrap.addView(statusBanner);

        String[] labels = {
                DemoI18n.t("一键自检", "Auto Check"),
                DemoI18n.t("小票打印", "Printer"),
                DemoI18n.t("扫码/NFC", "Scan & NFC"),
                DemoI18n.t("灯带/IO", "IO & LED"),
                DemoI18n.t("串口/USB", "UART & USB"),
                DemoI18n.t("音频/视觉", "Audio & Cam"),
                DemoI18n.t("网络/安装", "Net & APK"),
                DemoI18n.t("系统/锁屏", "Kiosk & Sys")
        };

        LinearLayout tabRow1 = new LinearLayout(this);
        tabRow1.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout tabRow2 = new LinearLayout(this);
        tabRow2.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams r2Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        r2Lp.topMargin = UiKit.dp(this, 6);
        tabRow2.setLayoutParams(r2Lp);

        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            Button b = UiKit.makeTabButton(this, labels[i]);
            b.setOnClickListener(v -> selectTab(idx));
            tabButtons[i] = b;
            if (i < 4) {
                tabRow1.addView(b);
            } else {
                tabRow2.addView(b);
            }
        }
        headerWrap.addView(tabRow1);
        headerWrap.addView(tabRow2);
        root.addView(headerWrap);

        View divider = new View(this);
        divider.setBackgroundColor(UiKit.BORDER_SUBTLE);
        divider.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, UiKit.dp(this, 1))));
        root.addView(divider);

        FrameLayout overlayHost = new FrameLayout(this);
        overlayHost.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.0f));

        contentContainer = new FrameLayout(this);
        contentContainer.setPadding(hPad, UiKit.dp(this, 10), hPad, UiKit.dp(this, 76));
        contentContainer.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        overlayHost.addView(contentContainer);

        systemMonitorBar = new SystemMonitorBar(this, () -> {
            int bottomPad = UiKit.dp(this, systemMonitorBar.isCollapsed() ? 54 : 76);
            contentContainer.setPadding(hPad, UiKit.dp(this, 10), hPad, bottomPad);
        });
        overlayHost.addView(systemMonitorBar.getView());
        root.addView(overlayHost);
        setContentView(root);
        applyLightStatusBar();

        boolean applyLaunchIntent = (savedInstanceState == null)
                || (launch != null && launch.getBooleanExtra(EXTRA_APPLY_RECREATE, false));
        if (launch != null) {
            launch.removeExtra(EXTRA_APPLY_RECREATE);
        }

        if (applyLaunchIntent) {
            int target = resolveInitialTab(launch);
            selectTab(target);
            handleIntentActions(launch);
        } else {
            int restoredTab = savedInstanceState.getInt(STATE_TAB, TAB_AUTO);
            if (restoredTab < 0 || restoredTab >= TAB_COUNT) {
                restoredTab = TAB_AUTO;
            }
            selectTab(restoredTab);
        }

        refreshBanner();
        requestAllStartupPermissions();
    }

    private View ensurePanel(int idx) {
        if (tabPanels[idx] != null) {
            return tabPanels[idx];
        }
        View view;
        switch (idx) {
            case TAB_PRINTER:
                printerPanel = new PrinterPanel(this);
                view = printerPanel.getView();
                break;
            case TAB_SCAN_NFC:
                scannerNfcPanel = new ScannerNfcPanel(this);
                view = scannerNfcPanel.getView();
                break;
            case TAB_IO_LED:
                ioLedPanel = new IoLedPanel(this);
                view = ioLedPanel.getView();
                break;
            case TAB_UART_USB:
                serialUsbPanel = new SerialUsbPanel(this);
                view = serialUsbPanel.getView();
                break;
            case TAB_AUDIO_CAM:
                audioCameraPanel = new AudioCameraPanel(
                        this,
                        () -> requestPermissionsCoordinated(Manifest.permission.CAMERA),
                        () -> requestPermissionsCoordinated(Manifest.permission.RECORD_AUDIO));
                view = audioCameraPanel.getView();
                break;
            case TAB_NET_APK:
                networkInstallPanel = new NetworkInstallPanel(this);
                view = networkInstallPanel.getView();
                break;
            case TAB_SYSTEM:
                systemKioskPanel = new SystemKioskPanel(this);
                view = systemKioskPanel.getView();
                break;
            case TAB_AUTO:
            default:
                autoCheckPanel = new AutoCheckPanel(this, this::refreshBanner);
                view = autoCheckPanel.getView();
                break;
        }
        tabPanels[idx] = view;
        contentContainer.addView(view, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return view;
    }

    @SuppressWarnings("deprecation")
    private void applyLightStatusBar() {
        if (getWindow() == null) return;
        getWindow().setStatusBarColor(UiKit.BG_HEADER);
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) {
                c.setSystemBarsAppearance(
                        WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS,
                        WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS);
            }
        } else if (Build.VERSION.SDK_INT >= 23) {
            View decor = getWindow().getDecorView();
            if (decor != null) {
                decor.setSystemUiVisibility(decor.getSystemUiVisibility() | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
            }
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt(STATE_TAB, currentTab);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent != null && intent.hasExtra("lang")) {
            String reqLang = intent.getStringExtra("lang");
            intent.removeExtra("lang");
            String norm = DemoI18n.LANG_ZH.equalsIgnoreCase(reqLang)
                    ? DemoI18n.LANG_ZH
                    : (DemoI18n.LANG_EN.equalsIgnoreCase(reqLang) ? DemoI18n.LANG_EN : DemoI18n.lang());
            if (!norm.equals(DemoI18n.lang())) {
                DemoI18n.init(this, norm);
                intent.putExtra(EXTRA_APPLY_RECREATE, true);
                recreate();
                return;
            }
        }
        if (NfcAdapter.ACTION_TAG_DISCOVERED.equals(intent != null ? intent.getAction() : null)
                || NfcAdapter.ACTION_NDEF_DISCOVERED.equals(intent != null ? intent.getAction() : null)
                || NfcAdapter.ACTION_TECH_DISCOVERED.equals(intent != null ? intent.getAction() : null)) {
            selectTab(TAB_SCAN_NFC);
            if (scannerNfcPanel != null) {
                scannerNfcPanel.onNfcIntent(intent);
            }
        }
        if (intent != null) {
            if (intent.hasExtra("initial_tab")) {
                selectTab(resolveInitialTab(intent));
            }
            handleIntentActions(intent);
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (currentTab == TAB_SCAN_NFC && scannerNfcPanel != null && scannerNfcPanel.handleKeyEvent(event)) {
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (systemMonitorBar != null) {
            systemMonitorBar.onResume();
        }
        enableNfcDispatch();
        if (!destroyed && currentTab == TAB_SCAN_NFC && scannerNfcPanel != null) {
            scannerNfcPanel.ensureScanFocus();
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && !destroyed && currentTab == TAB_SCAN_NFC && scannerNfcPanel != null) {
            scannerNfcPanel.ensureScanFocus();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        disableNfcDispatch();
        if (systemMonitorBar != null) systemMonitorBar.onPause();
        if (audioCameraPanel != null) audioCameraPanel.onPause();
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        super.onDestroy();
        bannerWorker.shutdownNow();
        if (systemMonitorBar != null) systemMonitorBar.onDestroy();
        if (autoCheckPanel != null) autoCheckPanel.onDestroy();
        if (printerPanel != null) printerPanel.onDestroy();
        if (scannerNfcPanel != null) scannerNfcPanel.onDestroy();
        if (ioLedPanel != null) ioLedPanel.onDestroy();
        if (serialUsbPanel != null) serialUsbPanel.onDestroy();
        if (audioCameraPanel != null) audioCameraPanel.onDestroy();
        if (networkInstallPanel != null) networkInstallPanel.onDestroy();
        if (systemKioskPanel != null) systemKioskPanel.onDestroy();
        if (isFinishing()) {
            try {
                SuntekKioskDevice.getInstance(this).releaseListeners();
            } catch (Throwable ignored) {
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_PERMISSIONS) {
            permissionDialogInFlight = false;
        }
    }

    private void enableNfcDispatch() {
        if (nfcAdapter == null || !nfcAdapter.isEnabled()) return;
        try {
            int flags = Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0;
            Intent intent = new Intent(this, getClass()).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
            PendingIntent pi = PendingIntent.getActivity(this, 0, intent, flags);
            IntentFilter[] filters = new IntentFilter[]{
                    new IntentFilter(NfcAdapter.ACTION_TAG_DISCOVERED),
                    new IntentFilter(NfcAdapter.ACTION_NDEF_DISCOVERED),
                    new IntentFilter(NfcAdapter.ACTION_TECH_DISCOVERED)
            };
            String[][] techLists = new String[][]{
                    {NfcA.class.getName()}, {NfcB.class.getName()}, {NfcF.class.getName()}, {NfcV.class.getName()}
            };
            nfcAdapter.enableForegroundDispatch(this, pi, filters, techLists);
        } catch (Throwable ignored) {
        }
    }

    private void disableNfcDispatch() {
        if (nfcAdapter == null) return;
        try {
            nfcAdapter.disableForegroundDispatch(this);
        } catch (Throwable ignored) {
        }
    }

    private void selectTab(int idx) {
        if (idx < 0 || idx >= TAB_COUNT) {
            idx = TAB_AUTO;
        }
        ensurePanel(idx);
        currentTab = idx;
        for (int i = 0; i < TAB_COUNT; i++) {
            if (tabPanels[i] != null) {
                tabPanels[i].setVisibility(i == idx ? View.VISIBLE : View.GONE);
            }
            UiKit.setTabButtonActive(tabButtons[i], i == idx);
        }
        if (idx != TAB_AUDIO_CAM && audioCameraPanel != null) {
            audioCameraPanel.onPause();
        }
        if (scannerNfcPanel != null) {
            scannerNfcPanel.onTabSelected(idx == TAB_SCAN_NFC);
        }
    }

    private static int resolveInitialTab(Intent intent) {
        if (intent == null) return TAB_AUTO;
        String tab = intent.getStringExtra("initial_tab");
        if (tab == null) return TAB_AUTO;
        if ("printer".equalsIgnoreCase(tab)) return TAB_PRINTER;
        if ("scanner".equalsIgnoreCase(tab) || "scan".equalsIgnoreCase(tab) || "nfc".equalsIgnoreCase(tab)) {
            return TAB_SCAN_NFC;
        }
        if ("io".equalsIgnoreCase(tab) || "led".equalsIgnoreCase(tab) || "gpio".equalsIgnoreCase(tab)) {
            return TAB_IO_LED;
        }
        if ("uart".equalsIgnoreCase(tab) || "serial".equalsIgnoreCase(tab) || "usb".equalsIgnoreCase(tab)) {
            return TAB_UART_USB;
        }
        if ("audio".equalsIgnoreCase(tab) || "camera".equalsIgnoreCase(tab)) return TAB_AUDIO_CAM;
        if ("net".equalsIgnoreCase(tab) || "network".equalsIgnoreCase(tab) || "install".equalsIgnoreCase(tab)) {
            return TAB_NET_APK;
        }
        if ("system".equalsIgnoreCase(tab) || "kiosk".equalsIgnoreCase(tab)) return TAB_SYSTEM;
        return TAB_AUTO;
    }

    private void handleIntentActions(Intent intent) {
        if (intent == null) return;
        if (intent.getBooleanExtra("health_audit", false)) {
            selectTab(TAB_AUTO);
            if (autoCheckPanel != null) {
                autoCheckPanel.triggerHealthAudit();
            }
        } else if (intent.getBooleanExtra("auto_run", false) || intent.getBooleanExtra("autorun", false)) {
            selectTab(TAB_AUTO);
            if (autoCheckPanel != null) {
                autoCheckPanel.triggerSuite(true);
            }
        }
    }

    private void requestAllStartupPermissions() {
        if (Build.VERSION.SDK_INT >= 31) {
            requestPermissionsCoordinated(
                    Manifest.permission.CAMERA,
                    Manifest.permission.RECORD_AUDIO,
                    Manifest.permission.BLUETOOTH_CONNECT);
        } else {
            requestPermissionsCoordinated(
                    Manifest.permission.CAMERA,
                    Manifest.permission.RECORD_AUDIO);
        }
    }

    private void requestPermissionsCoordinated(String... candidates) {
        if (permissionDialogInFlight) return;
        List<String> needed = new ArrayList<>();
        for (String perm : candidates) {
            if (checkSelfPermission(perm) != PackageManager.PERMISSION_GRANTED) {
                needed.add(perm);
            }
        }
        if (!needed.isEmpty()) {
            permissionDialogInFlight = true;
            requestPermissions(needed.toArray(new String[0]), REQ_PERMISSIONS);
        }
    }

    private void refreshBanner() {
        if (destroyed) return;
        try {
            bannerWorker.execute(() -> {
                if (destroyed) return;
                SuntekKioskDevice dev = SuntekKioskDevice.getInstance(getApplicationContext());
                boolean avail = dev.isServiceAvailable();
                String msg;
                if (avail) {
                    KioskResult<DeviceInfo> res = dev.getStaticDeviceInfo();
                    if (res.isOk()) {
                        DeviceInfo d = res.getValue();
                        msg = String.format(Locale.US,
                                DemoI18n.t("%s | Android %s | 接口 %s | 序列号 %s",
                                        "%s | Android %s | API %s | SN %s"),
                                d.productModel, d.androidVersion, d.apiVersion, d.serialNumber);
                    } else {
                        msg = DemoI18n.t(
                                SdkBuildInfo.PRODUCT_SERIES + " | 接口 " + dev.getApiVersion(),
                                SdkBuildInfo.PRODUCT_SERIES + " | API " + dev.getApiVersion());
                    }
                } else {
                    msg = DemoI18n.t("未检测到硬件服务 (smdtserver)", "Kiosk hardware service offline");
                }
                final String text = msg;
                final boolean connected = avail;
                runOnUiThread(() -> {
                    if (destroyed) return;
                    statusBanner.setText(text);
                    UiKit.updateStatusChip(
                            svcChip,
                            connected ? DemoI18n.t("SDK 已连接", "SDK Ready") : DemoI18n.t("未连接", "Offline"),
                            connected ? UiKit.CHIP_GREEN_BG : UiKit.CHIP_RED_BG,
                            connected ? UiKit.CHIP_GREEN_FG : UiKit.CHIP_RED_FG);
                });
            });
        } catch (RuntimeException ignored) {
        }
    }
}
