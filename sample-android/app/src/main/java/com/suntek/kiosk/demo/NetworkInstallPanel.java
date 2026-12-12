package com.suntek.kiosk.demo;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.suntek.kiosk.sdk.KioskResult;
import com.suntek.kiosk.sdk.NetworkStatus;
import com.suntek.kiosk.sdk.SuntekKioskDevice;

import java.io.File;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Module 7: Ethernet / Wi-Fi / Bluetooth status and silent APK install + whitelist panel.
 */
final class NetworkInstallPanel {
    private final Activity activity;
    private final LinearLayout rootView;
    private final TextView outView;
    private final EditText apkPathEdit;
    private final Button btnPkgReceiver;

    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "NetInstallWorker");
        t.setDaemon(true);
        return t;
    });
    private volatile boolean destroyed = false;
    private BroadcastReceiver pkgInstallReceiver;

    NetworkInstallPanel(Activity activity) {
        this.activity = activity;

        rootView = new LinearLayout(activity);
        rootView.setOrientation(LinearLayout.VERTICAL);

        final String readyText = DemoI18n.t("等待网络或静默安装操作...", "Ready for network & install checks...");
        UiKit.PinnedOutputCard pinnedOut = UiKit.makePinnedOutputCard(
                activity,
                DemoI18n.t("网络 / 安装输出（置顶）", "Network / Install Output (Pinned)"),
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

        // Card 1: Network & Bluetooth
        LinearLayout netCard = UiKit.makeCard(activity);
        netCard.addView(UiKit.makeSectionHeader(
                activity,
                DemoI18n.t("以太网 / Wi-Fi / 蓝牙状态检查", "Ethernet / Wi-Fi / Bluetooth Status"),
                DemoI18n.t(
                        "通过 SDK getNetworkStatus() 读取以太网、Wi-Fi、MAC/IP 与网络优先级，同时查询系统 Wi-Fi 与蓝牙适配器状态。",
                        "Queries Ethernet, Wi-Fi, MAC/IP, and route priority via SDK getNetworkStatus(), alongside native WifiManager & BluetoothAdapter.")));

        LinearLayout netRow = UiKit.makeRow(activity);
        Button btnNet = UiKit.makeButton(activity, DemoI18n.t("刷新网络与蓝牙状态", "Refresh Net & BT"), UiKit.ACCENT_BLUE, 1f);
        Button btnToggleBt = UiKit.makeButton(activity, DemoI18n.t("开/关蓝牙", "Toggle BT"), UiKit.ACCENT_TEAL, 0.8f);
        Button btnWhitelist = UiKit.makeButton(activity, DemoI18n.t("查询安装白名单", "App Whitelist"), UiKit.BTN_NEUTRAL, 0.9f);
        netRow.addView(btnNet);
        netRow.addView(btnToggleBt);
        netRow.addView(btnWhitelist);
        netCard.addView(netRow);
        body.addView(netCard);

        // Card 2: Silent APK Install
        LinearLayout apkCard = UiKit.makeCard(activity);
        apkCard.addView(UiKit.makeSectionHeader(
                activity,
                DemoI18n.t("APK 静默安装 & 广播监听", "Silent APK Install & Package Receiver"),
                DemoI18n.t(
                        "先开启 ACTION_PACKAGE_ADDED / REPLACED 动态广播（API 33+ 带 RECEIVER_EXPORTED），再调用 SDK silentInstallApk 验证升级回调。",
                        "Registers PACKAGE_ADDED / REPLACED receiver (RECEIVER_EXPORTED on API 33+), then calls silentInstallApk(path, callback).")));

        apkPathEdit = UiKit.makeEditText(
                activity,
                DemoI18n.t("输入设备上存在的 APK 绝对路径", "Absolute APK path on device"),
                "/data/local/tmp/test.apk");
        apkCard.addView(apkPathEdit);

        LinearLayout apkRow = UiKit.makeRow(activity);
        btnPkgReceiver = UiKit.makeButton(activity, DemoI18n.t("开启安装广播", "Start Receiver"), UiKit.ACCENT_TEAL, 1f);
        Button btnInstall = UiKit.makeButton(activity, DemoI18n.t("静默安装 APK", "Silent Install"), UiKit.BTN_NEUTRAL, 1f);
        apkRow.addView(btnPkgReceiver);
        apkRow.addView(btnInstall);
        apkCard.addView(apkRow);
        body.addView(apkCard);

        btnNet.setOnClickListener(v -> runBg(this::queryNetworkState));
        btnToggleBt.setOnClickListener(v -> runBg(() -> {
            SuntekKioskDevice dev = SuntekKioskDevice.getInstance(activity);
            boolean next = !dev.isBluetoothEnabled();
            KioskResult<Void> r = dev.setBluetoothEnabled(next);
            setOutput(DemoI18n.t("设置蓝牙=", "setBluetoothEnabled(") + next + "): " + r);
        }));
        btnWhitelist.setOnClickListener(v -> runBg(() -> {
            List<String> list = SuntekKioskDevice.getInstance(activity).getAppWhitelist();
            setOutput(DemoI18n.t("安装白名单 (", "Install Whitelist (") + list.size() + "): " + list);
        }));
        btnPkgReceiver.setOnClickListener(v -> togglePkgReceiver());
        btnInstall.setOnClickListener(v -> {
            final String path = apkPathEdit.getText().toString().trim();
            runBg(() -> triggerSilentInstall(path));
        });
    }

    View getView() {
        return rootView;
    }

    void onDestroy() {
        destroyed = true;
        if (pkgInstallReceiver != null) {
            try { activity.unregisterReceiver(pkgInstallReceiver); } catch (Throwable ignored) {}
            pkgInstallReceiver = null;
        }
        worker.shutdownNow();
    }

    private void queryNetworkState() {
        KioskResult<NetworkStatus> res = SuntekKioskDevice.getInstance(activity).getNetworkStatus();
        WifiManager wm = (WifiManager) activity.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        BluetoothManager bm = (BluetoothManager) activity.getSystemService(Context.BLUETOOTH_SERVICE);
        BluetoothAdapter bt = bm != null ? bm.getAdapter() : null;

        String btDesc = DemoI18n.t("无", "none");
        if (bt != null) {
            boolean canRead = Build.VERSION.SDK_INT < 31
                    || activity.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
            btDesc = canRead
                    ? (bt.getName() + (bt.isEnabled() ? DemoI18n.t("(已开启)", "(on)") : DemoI18n.t("(已关闭)", "(off)")))
                    : DemoI18n.t("已配备(未授 BLUETOOTH_CONNECT 权限)", "present (no BLUETOOTH_CONNECT)");
        }
        if (res.isOk()) {
            NetworkStatus ns = res.getValue();
            setOutput(String.format(Locale.US,
                    DemoI18n.t(
                            "当前网络=%s | 以太网=%s (%s %s) | Wi-Fi=%s (%s %s)\n系统 Wi-Fi=%s | 蓝牙=%s",
                            "Active=%s | Eth=%s (%s %s) | WiFi=%s (%s %s)\nSysWiFi=%s | BT=%s"),
                    ns.currentType, ns.ethEnabled, ns.ethMac, ns.ethIp,
                    ns.wifiEnabled, ns.wifiMac, ns.wifiIp,
                    wm != null && wm.isWifiEnabled(), btDesc));
        } else {
            setOutput(DemoI18n.t("网络查询失败：", "Network query failed: ") + res);
        }
    }

    private void togglePkgReceiver() {
        if (pkgInstallReceiver != null) {
            try { activity.unregisterReceiver(pkgInstallReceiver); } catch (Throwable ignored) {}
            pkgInstallReceiver = null;
            btnPkgReceiver.setText(DemoI18n.t("开启安装广播", "Start Receiver"));
            UiKit.setButtonBg(btnPkgReceiver, UiKit.ACCENT_TEAL);
            setOutput(DemoI18n.t("安装广播监听已停止", "Package receiver stopped"));
            return;
        }
        pkgInstallReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                String pkg = intent.getData() != null ? intent.getData().getSchemeSpecificPart() : "";
                setOutput(DemoI18n.t("收到广播: ", "Broadcast: ") + intent.getAction() + " -> " + pkg);
            }
        };
        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_PACKAGE_ADDED);
        filter.addAction(Intent.ACTION_PACKAGE_REPLACED);
        filter.addDataScheme("package");
        if (Build.VERSION.SDK_INT >= 33) {
            activity.registerReceiver(pkgInstallReceiver, filter, Context.RECEIVER_EXPORTED);
        } else {
            activity.registerReceiver(pkgInstallReceiver, filter);
        }
        btnPkgReceiver.setText(DemoI18n.t("停止广播监听", "Stop Receiver"));
        UiKit.setButtonBg(btnPkgReceiver, UiKit.BTN_DANGER);
        setOutput(DemoI18n.t("已开启 PACKAGE_ADDED / REPLACED 监听", "Package receiver active"));
    }

    private void triggerSilentInstall(String path) {
        File f = new File(path);
        if (!f.exists()) {
            setOutput(DemoI18n.t("文件不存在：", "File does not exist: ") + path);
            return;
        }
        setOutput(DemoI18n.t("正在提交静默安装：", "Submitting silent install: ") + path);
        SuntekKioskDevice.getInstance(activity).silentInstallApk(path, (pkg, err, detail) ->
                setOutput(String.format(Locale.US,
                        DemoI18n.t("安装结果: 包名=%s, 状态=%s, 详情=%s",
                                "Install result: pkg=%s, err=%s, detail=%s"),
                        pkg, err, detail)));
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
