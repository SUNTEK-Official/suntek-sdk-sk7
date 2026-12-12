package com.suntek.kiosk.demo;

import android.app.Activity;
import android.app.AlertDialog;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import com.suntek.kiosk.sdk.DeviceInfo;
import com.suntek.kiosk.sdk.DisplayStatus;
import com.suntek.kiosk.sdk.KioskResult;
import com.suntek.kiosk.sdk.SuntekKioskDevice;

import java.io.File;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Module 8: Device identity, LCD backlight, Kiosk lockdown bars, Watchdog, RTC schedule & confirmed power controls.
 */
final class SystemKioskPanel {
    private final Activity activity;
    private final LinearLayout rootView;
    private final TextView outView;
    private final TextView briLabel;
    private final SeekBar briBar;

    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "SystemKioskWorker");
        t.setDaemon(true);
        return t;
    });
    private volatile boolean destroyed = false;
    private AlertDialog activeDialog;
    private final AtomicInteger pendingBrightness = new AtomicInteger(-1);
    private volatile int minBri = 10;
    private volatile int maxBri = 255;

    SystemKioskPanel(Activity activity) {
        this.activity = activity;

        rootView = new LinearLayout(activity);
        rootView.setOrientation(LinearLayout.VERTICAL);

        final String readyText = DemoI18n.t("等待系统或 Kiosk 锁屏操作...", "Ready for Kiosk & system actions...");
        UiKit.PinnedOutputCard pinnedOut = UiKit.makePinnedOutputCard(
                activity,
                DemoI18n.t("系统与 Kiosk 回执（置顶）", "System & Kiosk Output (Pinned)"),
                DemoI18n.t("清空", "Clear"),
                v -> setOutput(readyText));
        outView = pinnedOut.outputView;
        outView.setText(readyText);
        rootView.addView(pinnedOut.root);

        ScrollView scrollRoot = new ScrollView(activity);
        scrollRoot.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.0f));
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        scrollRoot.addView(body);
        rootView.addView(scrollRoot);

        // Card 1: Device Info & Backlight
        LinearLayout infoCard = UiKit.makeCard(activity);
        infoCard.addView(UiKit.makeSectionHeader(
                activity,
                DemoI18n.t("设备信息、显示背光与截屏", "Device Info, Backlight & Screenshot"),
                DemoI18n.t(
                        "查询 SK7 序列号/Android/MCU/NPU/存储/时区信息，调节 LCD 背光，或触发系统截屏。",
                        "Reads SK7 SN/Android/MCU/NPU/storage/timezone info, adjusts LCD backlight, or saves a system screenshot.")));

        LinearLayout iRow1 = UiKit.makeRow(activity);
        Button btnInfo = UiKit.makeButton(activity, DemoI18n.t("读设备与显示详情", "Device & Display"), UiKit.ACCENT_TEAL, 1f);
        Button btnShot = UiKit.makeButton(activity, DemoI18n.t("系统截屏", "Screenshot"), UiKit.ACCENT_BLUE, 1f);
        iRow1.addView(btnInfo);
        iRow1.addView(btnShot);
        infoCard.addView(iRow1);

        final String briPrefix = DemoI18n.t("屏幕背光 setBacklight: ", "LCD Backlight setBacklight: ");
        briLabel = UiKit.makeInfoText(activity, briPrefix + "-- (10..255)");
        briLabel.setPadding(0, UiKit.dp(activity, 8), 0, 0);
        briBar = new SeekBar(activity);
        briBar.setMax(Math.max(1, maxBri - minBri));
        briBar.setProgress(0);
        briBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int target = minBri + progress;
                briLabel.setText(briPrefix + target + " (" + minBri + ".." + maxBri + ")");
                if (fromUser) {
                    scheduleBrightnessCoalesced(target);
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                scheduleBrightnessCoalesced(minBri + seekBar.getProgress());
            }
        });
        infoCard.addView(briLabel);
        infoCard.addView(briBar);
        body.addView(infoCard);

        // Card 2: Kiosk Bars, DropDown, IME, Watchdog & RTC
        LinearLayout kioskCard = UiKit.makeCard(activity);
        kioskCard.addView(UiKit.makeSectionHeader(
                activity,
                DemoI18n.t("Kiosk 沉浸锁屏、看门狗与定时开关机", "Kiosk Bars, Watchdog & RTC Schedule"),
                DemoI18n.t(
                        "支持隐藏/恢复状态栏、下拉抽屉、导航栏、手势条与软键盘；支持硬件看门狗查询与喂狗、RTC 定时开关机查询。",
                        "Toggles StatusBar/DropDown/NavBar/GestureBar/IME for kiosk lockdown, queries & feeds hardware watchdog, and inspects RTC schedule.")));

        LinearLayout kRow1 = UiKit.makeRow(activity);
        Button btnStatus = UiKit.makeButton(activity, DemoI18n.t("状态栏显/隐", "Toggle StatusBar"), UiKit.BTN_NEUTRAL, 1f);
        Button btnNav = UiKit.makeButton(activity, DemoI18n.t("导航栏显/隐", "Toggle NavBar"), UiKit.BTN_NEUTRAL, 1f);
        Button btnImmersive = UiKit.makeButton(activity, DemoI18n.t("恢复全栏显示", "Restore All Bars"), UiKit.ACCENT_TEAL, 1f);
        kRow1.addView(btnStatus);
        kRow1.addView(btnNav);
        kRow1.addView(btnImmersive);
        kioskCard.addView(kRow1);

        LinearLayout kRow2 = UiKit.makeRow(activity);
        Button btnDrag = UiKit.makeButton(activity, DemoI18n.t("下拉栏开/关", "Toggle PullDown"), UiKit.BTN_NEUTRAL, 1f);
        Button btnIme = UiKit.makeButton(activity, DemoI18n.t("软键盘开/关", "Toggle SoftIME"), UiKit.BTN_NEUTRAL, 1f);
        kRow2.addView(btnDrag);
        kRow2.addView(btnIme);
        kioskCard.addView(kRow2);

        LinearLayout kRow3 = UiKit.makeRow(activity);
        Button btnWdtQuery = UiKit.makeButton(activity, DemoI18n.t("查看门狗 & RTC", "Watchdog & RTC"), UiKit.BTN_NEUTRAL, 1f);
        Button btnWdtFeed = UiKit.makeButton(activity, DemoI18n.t("立即喂狗", "Feed Watchdog"), UiKit.ACCENT_GREEN, 1f);
        kRow3.addView(btnWdtQuery);
        kRow3.addView(btnWdtFeed);
        kioskCard.addView(kRow3);
        body.addView(kioskCard);

        // Card 3: Power Controls
        LinearLayout pwrCard = UiKit.makeCard(activity);
        pwrCard.addView(UiKit.makeSectionHeader(
                activity,
                DemoI18n.t("电源控制（危险操作二次确认）", "Power Control (Confirmation Required)"),
                DemoI18n.t("调用 SDK reboot() / shutdown() 执行整机重启或关机，弹窗确认防误触。",
                        "Invokes SDK reboot() / shutdown() with confirmation prompt.")));

        LinearLayout pRow = UiKit.makeRow(activity);
        Button btnReboot = UiKit.makeButton(activity, DemoI18n.t("重启 (需确认)", "Reboot (Confirm)"), UiKit.BTN_DANGER, 1f);
        Button btnShutdown = UiKit.makeButton(activity, DemoI18n.t("关机 (需确认)", "Shutdown (Confirm)"), UiKit.BTN_DANGER, 1f);
        pRow.addView(btnReboot);
        pRow.addView(btnShutdown);
        pwrCard.addView(pRow);
        body.addView(pwrCard);

        btnInfo.setOnClickListener(v -> runBg(() -> {
            SuntekKioskDevice d = SuntekKioskDevice.getInstance(activity);
            KioskResult<DeviceInfo> ir = d.getDeviceInfo();
            KioskResult<DisplayStatus> dr = d.getDisplayStatus();
            if (!ir.isOk()) {
                setOutput(DemoI18n.t("读取设备信息失败: ", "Device info error: ") + ir);
                return;
            }
            DeviceInfo info = ir.getValue();
            String disp = dr.isOk()
                    ? String.format(Locale.US, "%dx%d rot=%d dpi=%d bri=%d",
                    dr.getValue().screenWidth, dr.getValue().screenHeight,
                    dr.getValue().rotation, dr.getValue().densityDpi, dr.getValue().backlight)
                    : dr.toString();
            setOutput(String.format(Locale.US,
                    DemoI18n.t(
                            "型号=%s (%s) | 序列号=%s | Android=%s | 接口=%s\nMCU=%s | NPU=%s | 内存=%s/%s | 存储=%s/%s\n显示=%s | 桌面=%s\n自启=%s | 时区=%s | NTP=%s",
                            "Model=%s (%s) | SN=%s | Android=%s | API=%s\nMCU=%s | NPU=%s | RAM=%s/%s | Storage=%s/%s\nDisplay=%s | Launcher=%s\nBootApp=%s | TZ=%s | NTP=%s"),
                    info.productModel, info.boardType, info.serialNumber, info.androidVersion, info.apiVersion,
                    info.mcuVersion, info.npuVersion, info.availMemory, info.totalMemory,
                    info.availStorage, info.totalStorage, disp, d.getDefaultLauncher(),
                    d.getBootApp(), d.getTimeZone(), d.isNetworkTimeSyncEnabled()));
        }));

        btnShot.setOnClickListener(v -> runBg(() -> {
            File dir = activity.getExternalFilesDir(null);
            String path = new File(dir != null ? dir : activity.getFilesDir(), "sk7_screenshot.png").getAbsolutePath();
            KioskResult<Void> r = SuntekKioskDevice.getInstance(activity).takeScreenshot(path);
            setOutput(DemoI18n.t("系统截屏 ", "takeScreenshot(") + path + "): " + r);
        }));

        btnStatus.setOnClickListener(v -> runBg(() -> {
            SuntekKioskDevice d = SuntekKioskDevice.getInstance(activity);
            KioskResult<DisplayStatus> ds = d.getDisplayStatus();
            boolean next = !ds.isOk() || !ds.getValue().statusBarVisible;
            KioskResult<Void> r = d.setStatusBarVisible(next);
            setOutput(DemoI18n.t("切换状态栏显示=", "setStatusBarVisible(") + next + "): " + r);
        }));

        btnNav.setOnClickListener(v -> runBg(() -> {
            SuntekKioskDevice d = SuntekKioskDevice.getInstance(activity);
            KioskResult<DisplayStatus> ds = d.getDisplayStatus();
            boolean next = !ds.isOk() || !ds.getValue().navBarVisible;
            KioskResult<Void> r = d.setNavigationBarVisible(next);
            setOutput(DemoI18n.t("切换导航栏显示=", "setNavigationBarVisible(") + next + "): " + r);
        }));

        btnImmersive.setOnClickListener(v -> runBg(() -> {
            KioskResult<Void> r = SuntekKioskDevice.getInstance(activity).setKioskImmersive(false);
            setOutput(DemoI18n.t("恢复全栏显示结果: ", "Restore all Kiosk bars: ") + r);
        }));

        btnDrag.setOnClickListener(v -> runBg(() -> {
            SuntekKioskDevice d = SuntekKioskDevice.getInstance(activity);
            boolean next = !d.isStatusBarDropDownEnabled();
            KioskResult<Void> r = d.setStatusBarDropDownEnabled(next);
            setOutput(DemoI18n.t("切换状态栏下拉=", "setStatusBarDropDownEnabled(") + next + "): " + r);
        }));

        btnIme.setOnClickListener(v -> runBg(() -> {
            SuntekKioskDevice d = SuntekKioskDevice.getInstance(activity);
            boolean next = !d.isSoftKeyboardEnabled();
            KioskResult<Void> r = d.setSoftKeyboardEnabled(next);
            setOutput(DemoI18n.t("切换系统软键盘=", "setSoftKeyboardEnabled(") + next + "): " + r);
        }));

        btnWdtQuery.setOnClickListener(v -> runBg(() -> {
            SuntekKioskDevice d = SuntekKioskDevice.getInstance(activity);
            setOutput(String.format(Locale.US,
                    DemoI18n.t(
                            "看门狗启用=%s，超时=%ds | 定时开关机=%s (%s) | ADB USB=%s 网络=%s",
                            "Watchdog enabled=%s, timeout=%ds | RTC enabled=%s (%s) | ADB USB=%s NET=%s"),
                    d.isWatchdogEnabled(), d.getWatchdogTimeoutSeconds(),
                    d.isAutoPowerScheduleEnabled(), d.getAutoPowerScheduleSummary(),
                    d.isAdbUsbEnabled(), d.isAdbNetworkEnabled()));
        }));

        btnWdtFeed.setOnClickListener(v -> runBg(() -> {
            KioskResult<Void> r = SuntekKioskDevice.getInstance(activity).feedWatchdog();
            setOutput(DemoI18n.t("看门狗喂狗结果: ", "feedWatchdog(): ") + r);
        }));

        btnReboot.setOnClickListener(v -> confirmAction(
                DemoI18n.t("确认重启 SK7？", "Confirm Reboot?"),
                () -> setOutput(DemoI18n.t("重启指令结果: ", "reboot(): ")
                        + SuntekKioskDevice.getInstance(activity).reboot())));
        btnShutdown.setOnClickListener(v -> confirmAction(
                DemoI18n.t("确认关闭 SK7 电源？", "Confirm Shutdown?"),
                () -> setOutput(DemoI18n.t("关机指令结果: ", "shutdown(): ")
                        + SuntekKioskDevice.getInstance(activity).shutdown())));

        loadInitialDisplayAsync();
    }

    View getView() {
        return rootView;
    }

    void onDestroy() {
        destroyed = true;
        if (activeDialog != null && activeDialog.isShowing()) {
            activeDialog.dismiss();
            activeDialog = null;
        }
        worker.shutdownNow();
    }

    private void loadInitialDisplayAsync() {
        runBg(() -> {
            KioskResult<DisplayStatus> initDisp = SuntekKioskDevice.getInstance(activity).getDisplayStatus();
            if (destroyed || !initDisp.isOk()) return;
            DisplayStatus ds = initDisp.getValue();
            final int min = ds.backlightMin;
            final int max = ds.backlightMax;
            final int cur = Math.max(min, Math.min(max, ds.backlight));
            activity.runOnUiThread(() -> {
                if (destroyed) return;
                minBri = min;
                maxBri = max;
                briBar.setMax(Math.max(1, max - min));
                briBar.setProgress(Math.max(0, cur - min));
                briLabel.setText(DemoI18n.t("屏幕背光 setBacklight: ", "LCD Backlight setBacklight: ")
                        + cur + " (" + min + ".." + max + ")");
            });
        });
    }

    private void scheduleBrightnessCoalesced(int value) {
        if (destroyed) return;
        pendingBrightness.set(value);
        runBg(() -> {
            int val = pendingBrightness.getAndSet(-1);
            if (val >= 0 && !destroyed) {
                KioskResult<Void> r = SuntekKioskDevice.getInstance(activity).setBacklight(val);
                setOutput(DemoI18n.t("设置背光亮度 ", "setBacklight(") + val + "): " + r);
            }
        });
    }

    private void confirmAction(String title, final Runnable action) {
        if (destroyed) return;
        if (activeDialog != null && activeDialog.isShowing()) {
            activeDialog.dismiss();
        }
        activeDialog = new AlertDialog.Builder(activity)
                .setTitle(title)
                .setMessage(DemoI18n.t("该操作将作用于整机硬件电源，确认继续？",
                        "This action acts directly on device power. Continue?"))
                .setPositiveButton(DemoI18n.t("确认", "Confirm"), (d, w) -> runBg(action))
                .setNegativeButton(DemoI18n.t("取消", "Cancel"), null)
                .show();
    }

    private void runBg(final Runnable task) {
        if (destroyed) return;
        try {
            worker.execute(() -> {
                if (destroyed) return;
                try {
                    task.run();
                } catch (Throwable t) {
                    setOutput(DemoI18n.t("异常：", "Error: ") + t.getMessage());
                }
            });
        } catch (RuntimeException ignored) {
        }
    }

    private void setOutput(final String text) {
        if (destroyed) return;
        activity.runOnUiThread(() -> {
            if (!destroyed) {
                outView.setText(text);
            }
        });
    }
}
