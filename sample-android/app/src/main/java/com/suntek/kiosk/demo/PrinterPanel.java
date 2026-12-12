package com.suntek.kiosk.demo;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.suntek.kiosk.sdk.DeviceInfo;
import com.suntek.kiosk.sdk.KioskResult;
import com.suntek.kiosk.sdk.SuntekKioskDevice;
import com.suntek.kiosk.sdk.UsbEscPosPrinter;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Module 2: USB Host ESC/POS thermal receipt printer panel (discovery, permission, receipt + QR, cut).
 */
final class PrinterPanel {
    private static final String ACTION_USB_PERMISSION = "com.suntek.kiosk.demo.USB_PRINTER_PERMISSION";

    private final Activity activity;
    private final UsbManager usbManager;
    private final UsbEscPosPrinter printer;
    private final LinearLayout rootView;
    private final TextView outView;
    private final EditText customTextEdit;

    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "PrinterWorker");
        t.setDaemon(true);
        return t;
    });
    private volatile boolean destroyed = false;
    private BroadcastReceiver usbReceiver;
    private BroadcastReceiver usbDetachReceiver;

    PrinterPanel(Activity activity) {
        this.activity = activity;
        this.usbManager = (UsbManager) activity.getSystemService(Context.USB_SERVICE);
        this.printer = new UsbEscPosPrinter(usbManager);

        registerUsbReceiver();

        rootView = new LinearLayout(activity);
        rootView.setOrientation(LinearLayout.VERTICAL);

        final String readyText = DemoI18n.t("等待 USB 打印机检测或打印指令...", "Ready for USB ESC/POS printer checks...");
        UiKit.PinnedOutputCard pinnedOut = UiKit.makePinnedOutputCard(
                activity,
                DemoI18n.t("热敏小票打印机输出（置顶）", "Thermal Printer Output (Pinned)"),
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

        LinearLayout connCard = UiKit.makeCard(activity);
        connCard.addView(UiKit.makeSectionHeader(
                activity,
                DemoI18n.t("USB 热敏打印机连接 (Class 7/1)", "USB Thermal Printer Connection (Class 7/1)"),
                DemoI18n.t(
                        "使用 Android 标准 UsbManager 枚举并申请权限（Android 12+ 使用 FLAG_MUTABLE + 显式包名 PendingIntent），通过 bulkTransfer 分片写入 ESC/POS 指令。",
                        "Discovers USB Printer Class (7/1) devices via UsbManager, requests permission with explicit PendingIntent, and streams ESC/POS frames.")));

        LinearLayout cRow = UiKit.makeRow(activity);
        Button btnDetect = UiKit.makeButton(activity, DemoI18n.t("扫描并连接", "Scan & Connect"), UiKit.ACCENT_BLUE, 1.2f);
        Button btnDisconnect = UiKit.makeButton(activity, DemoI18n.t("断开连接", "Disconnect"), UiKit.BTN_NEUTRAL, 1f);
        cRow.addView(btnDetect);
        cRow.addView(btnDisconnect);
        connCard.addView(cRow);
        body.addView(connCard);

        LinearLayout printCard = UiKit.makeCard(activity);
        printCard.addView(UiKit.makeSectionHeader(
                activity,
                DemoI18n.t("小票与原生二维码打印测试", "Receipt & Native QR Print Tests"),
                DemoI18n.t(
                        "支持打印含 SK7 设备信息的标准样票（文本 + GS(k) 二维码 + 切纸）、自定义文本及单独走纸切纸。",
                        "Prints a formatted SK7 test receipt (text + native GS(k) QR code + cut), custom UTF-8 lines, or standalone feed & cut.")));

        customTextEdit = UiKit.makeEditText(
                activity,
                DemoI18n.t("输入自定义打印文本", "Custom receipt text"),
                "SUNTEK SK7 Kiosk Test Ticket");
        printCard.addView(customTextEdit);

        LinearLayout pRow1 = UiKit.makeRow(activity);
        Button btnTestReceipt = UiKit.makeButton(activity, DemoI18n.t("打印测试样票+二维码", "Print Test Receipt + QR"), UiKit.ACCENT_GREEN, 1.3f);
        Button btnCut = UiKit.makeButton(activity, DemoI18n.t("走纸并切纸", "Feed & Cut"), UiKit.BTN_NEUTRAL, 0.9f);
        pRow1.addView(btnTestReceipt);
        pRow1.addView(btnCut);
        printCard.addView(pRow1);

        LinearLayout pRow2 = UiKit.makeRow(activity);
        Button btnCustomPrint = UiKit.makeButton(activity, DemoI18n.t("打印自定义文本并切纸", "Print Custom Text & Cut"), UiKit.ACCENT_TEAL, 1f);
        pRow2.addView(btnCustomPrint);
        printCard.addView(pRow2);
        body.addView(printCard);

        btnDetect.setOnClickListener(v -> runBg(this::scanAndConnect));
        btnDisconnect.setOnClickListener(v -> runBg(() -> {
            printer.close();
            setOutput(DemoI18n.t("打印机连接已关闭", "Printer connection closed"));
        }));
        btnTestReceipt.setOnClickListener(v -> runBg(this::printTestReceipt));
        btnCut.setOnClickListener(v -> runBg(() -> writeOrFail(UsbEscPosPrinter.buildFeedAndCut(4), "Feed & Cut")));
        btnCustomPrint.setOnClickListener(v -> {
            final String text = customTextEdit.getText().toString();
            runBg(() -> writeOrFail(UsbEscPosPrinter.buildTextTicket(text, true), "Custom Ticket"));
        });
    }

    View getView() {
        return rootView;
    }

    void onDestroy() {
        destroyed = true;
        if (usbReceiver != null) {
            try {
                activity.unregisterReceiver(usbReceiver);
            } catch (Throwable ignored) {
            }
            usbReceiver = null;
        }
        if (usbDetachReceiver != null) {
            try {
                activity.unregisterReceiver(usbDetachReceiver);
            } catch (Throwable ignored) {
            }
            usbDetachReceiver = null;
        }
        printer.close();
        worker.shutdownNow();
    }

    private void registerUsbReceiver() {
        usbReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (!ACTION_USB_PERMISSION.equals(intent.getAction())) {
                    return;
                }
                UsbDevice dev = intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);
                boolean granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false);
                if (granted && dev != null) {
                    runBg(() -> connectDevice(dev));
                } else {
                    setOutput(DemoI18n.t("USB 打印机权限被拒绝", "USB printer permission denied"));
                }
            }
        };
        IntentFilter filter = new IntentFilter(ACTION_USB_PERMISSION);
        if (Build.VERSION.SDK_INT >= 33) {
            activity.registerReceiver(usbReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            activity.registerReceiver(usbReceiver, filter);
        }

        usbDetachReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (!UsbManager.ACTION_USB_DEVICE_DETACHED.equals(intent.getAction())) {
                    return;
                }
                UsbDevice detached = intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);
                UsbDevice current = printer.getDevice();
                if (detached != null && current != null
                        && detached.getDeviceName().equals(current.getDeviceName())) {
                    runBg(() -> {
                        printer.close();
                        setOutput(DemoI18n.t("USB 打印机已拔出并释放句柄", "USB printer detached and closed"));
                    });
                }
            }
        };
        IntentFilter detachFilter = new IntentFilter(UsbManager.ACTION_USB_DEVICE_DETACHED);
        if (Build.VERSION.SDK_INT >= 33) {
            activity.registerReceiver(usbDetachReceiver, detachFilter, Context.RECEIVER_EXPORTED);
        } else {
            activity.registerReceiver(usbDetachReceiver, detachFilter);
        }
    }

    private void scanAndConnect() {
        List<UsbDevice> list = UsbEscPosPrinter.findPrinters(usbManager);
        if (list.isEmpty()) {
            setOutput(DemoI18n.t("未发现 USB 热敏打印机 (Class 7/1)", "No USB thermal printer (Class 7/1) found"));
            return;
        }
        UsbDevice target = list.get(0);
        if (!usbManager.hasPermission(target)) {
            int flags = Build.VERSION.SDK_INT >= 31
                    ? PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE
                    : PendingIntent.FLAG_UPDATE_CURRENT;
            Intent intent = new Intent(ACTION_USB_PERMISSION);
            intent.setPackage(activity.getPackageName());
            PendingIntent pi = PendingIntent.getBroadcast(activity, 0, intent, flags);
            usbManager.requestPermission(target, pi);
            setOutput(String.format(Locale.US,
                    DemoI18n.t("已发现打印机 %04x:%04x，正在请求 USB 访问权限...",
                            "Found printer %04x:%04x, requesting USB permission..."),
                    target.getVendorId(), target.getProductId()));
            return;
        }
        connectDevice(target);
    }

    private void connectDevice(UsbDevice target) {
        String err = printer.connect(target);
        if (err == null) {
            setOutput(String.format(Locale.US,
                    DemoI18n.t("打印机已连接：%04x:%04x (%s)", "Printer connected: %04x:%04x (%s)"),
                    target.getVendorId(), target.getProductId(),
                    target.getProductName() != null ? target.getProductName().trim() : "USB Printer"));
        } else {
            setOutput(DemoI18n.t("连接失败：", "Connect failed: ") + err);
        }
    }

    private void printTestReceipt() {
        if (!printer.isConnected()) {
            scanAndConnect();
            if (!printer.isConnected()) {
                return;
            }
        }
        String summary = "Model: SK7";
        KioskResult<DeviceInfo> res = SuntekKioskDevice.getInstance(activity).getDeviceInfo();
        if (res.isOk()) {
            DeviceInfo d = res.getValue();
            summary = "Model: " + d.productModel + " | SN: " + d.serialNumber;
        }
        byte[] payload = UsbEscPosPrinter.buildTestReceipt(
                "SUNTEK SK7 KIOSK", summary, "https://github.com/SUNTEK-Official/suntek-sdk-sk7");
        writeOrFail(payload, "Test Receipt + QR");
    }

    private void writeOrFail(byte[] data, String label) {
        if (!printer.isConnected()) {
            scanAndConnect();
            if (!printer.isConnected()) {
                return;
            }
        }
        int written = printer.writeWithReconnect(data, 3000);
        if (written > 0) {
            setOutput(String.format(Locale.US,
                    DemoI18n.t("已发送「%s」指令 (%d/%d 字节)", "Sent %s (%d/%d bytes)"),
                    label, written, data.length));
        } else {
            setOutput(String.format(Locale.US,
                    DemoI18n.t("打印写入失败 (%s, code=%d)", "Printer write failed (%s, code=%d)"),
                    label, written));
        }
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
