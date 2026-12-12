package com.suntek.kiosk.demo;

import android.app.Activity;
import android.content.Context;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import com.suntek.kiosk.sdk.KioskResult;
import com.suntek.kiosk.sdk.SuntekKioskDevice;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Module 5: Serial UART control (via SuntekKioskDevice) and USB device tree / USB power control panel.
 */
final class SerialUsbPanel {
    private static final String[] UART_NAMES = {"uart0", "uart1", "uart2", "uart4", "uart6", "uart7", "uart9"};
    private static final String[] BAUD_RATES = {"9600", "19200", "38400", "115200"};

    private final Activity activity;
    private final LinearLayout rootView;
    private final TextView outView;
    private final Spinner uartSpinner;
    private final Spinner baudSpinner;
    private final EditText txEdit;
    private volatile String activeOpenedPath;

    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "SerialUsbWorker");
        t.setDaemon(true);
        return t;
    });
    private volatile boolean destroyed = false;

    SerialUsbPanel(Activity activity) {
        this.activity = activity;

        rootView = new LinearLayout(activity);
        rootView.setOrientation(LinearLayout.VERTICAL);

        final String readyText = DemoI18n.t("等待串口或 USB 检测操作...", "Ready for UART & USB checks...");
        UiKit.PinnedOutputCard pinnedOut = UiKit.makePinnedOutputCard(
                activity,
                DemoI18n.t("串口 / USB 输出（置顶）", "UART / USB Output (Pinned)"),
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

        // Card 1: UART via SuntekKioskDevice
        LinearLayout uartCard = UiKit.makeCard(activity);
        uartCard.addView(UiKit.makeSectionHeader(
                activity,
                DemoI18n.t("板载串口解析与收发测试 (UART)", "Onboard Serial UART Probe & I/O"),
                DemoI18n.t(
                        "通过 SDK resolveUartPath 解析逻辑串口路径并枚举 /dev/ttyS* / ttyUSB* 节点，支持打开串口、设置波特率与 ASCII 发送接收。",
                        "Resolves logical UART paths via SDK, lists /dev/ttyS* & /dev/ttyUSB* nodes, and opens/transmits/receives UART frames.")));

        LinearLayout spRow = UiKit.makeRow(activity);
        uartSpinner = UiKit.makeStyledSpinner(activity, UART_NAMES);
        uartSpinner.setSelection(1); // uart1
        uartSpinner.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        baudSpinner = UiKit.makeStyledSpinner(activity, BAUD_RATES);
        baudSpinner.setSelection(3); // 115200
        baudSpinner.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        spRow.addView(uartSpinner);
        spRow.addView(baudSpinner);
        uartCard.addView(spRow);

        txEdit = UiKit.makeEditText(activity, DemoI18n.t("输入串口测试数据", "TX payload"), "AT\\r\\n");
        LinearLayout.LayoutParams txLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        txLp.topMargin = UiKit.dp(activity, 6);
        txEdit.setLayoutParams(txLp);
        uartCard.addView(txEdit);

        LinearLayout uRow1 = UiKit.makeRow(activity);
        Button btnProbeNodes = UiKit.makeButton(activity, DemoI18n.t("枚举串口节点", "List TTY Nodes"), UiKit.ACCENT_TEAL, 1f);
        Button btnOpen = UiKit.makeButton(activity, DemoI18n.t("打开并监听", "Open & Listen"), UiKit.ACCENT_BLUE, 1f);
        Button btnSend = UiKit.makeButton(activity, DemoI18n.t("发送", "Send"), UiKit.ACCENT_GREEN, 0.8f);
        Button btnClose = UiKit.makeButton(activity, DemoI18n.t("关闭", "Close"), UiKit.BTN_NEUTRAL, 0.8f);
        uRow1.addView(btnProbeNodes);
        uRow1.addView(btnOpen);
        uRow1.addView(btnSend);
        uRow1.addView(btnClose);
        uartCard.addView(uRow1);
        body.addView(uartCard);

        // Card 2: USB Tree & USB Power
        LinearLayout usbCard = UiKit.makeCard(activity);
        usbCard.addView(UiKit.makeSectionHeader(
                activity,
                DemoI18n.t("USB 外设树枚举与端口供电状态", "USB Device Tree & Port Power Status"),
                DemoI18n.t(
                        "枚举当前接入的打印机、扫码枪、触控屏与音频设备（VID:PID），并读取 SDK USB 供电接口状态。",
                        "Lists attached USB peripherals (printer, scanner, touch, audio) with VID:PID and reads SDK USB power state.")));

        LinearLayout usbRow = UiKit.makeRow(activity);
        Button btnUsbTree = UiKit.makeButton(activity, DemoI18n.t("枚举 USB 设备树", "Enumerate USB Tree"), UiKit.ACCENT_TEAL, 1f);
        Button btnUsbPower = UiKit.makeButton(activity, DemoI18n.t("查询 USB 供电", "Query USB Power"), UiKit.BTN_NEUTRAL, 1f);
        usbRow.addView(btnUsbTree);
        usbRow.addView(btnUsbPower);
        usbCard.addView(usbRow);
        body.addView(usbCard);

        btnProbeNodes.setOnClickListener(v -> {
            final String name = String.valueOf(uartSpinner.getSelectedItem());
            runBg(() -> listSerialNodes(name));
        });
        btnOpen.setOnClickListener(v -> {
            final String name = String.valueOf(uartSpinner.getSelectedItem());
            final int baud = Integer.parseInt(String.valueOf(baudSpinner.getSelectedItem()));
            runBg(() -> openAndListenUart(name, baud));
        });
        btnSend.setOnClickListener(v -> {
            final String name = String.valueOf(uartSpinner.getSelectedItem());
            final String text = txEdit.getText().toString();
            runBg(() -> sendUart(name, text));
        });
        btnClose.setOnClickListener(v -> {
            final String name = String.valueOf(uartSpinner.getSelectedItem());
            runBg(() -> closeActiveUart(name));
        });
        btnUsbTree.setOnClickListener(v -> runBg(this::enumerateUsb));
        btnUsbPower.setOnClickListener(v -> runBg(this::queryUsbPower));
    }

    View getView() {
        return rootView;
    }

    void onDestroy() {
        destroyed = true;
        if (activeOpenedPath != null) {
            try {
                SuntekKioskDevice.getInstance(activity).closeUart(activeOpenedPath);
            } catch (Throwable ignored) {
            }
            activeOpenedPath = null;
        }
        worker.shutdownNow();
    }

    private void listSerialNodes(String name) {
        SuntekKioskDevice dev = SuntekKioskDevice.getInstance(activity);
        String resolved = dev.resolveUartPath(name);
        List<String> nodes = dev.listDetectedSerialNodes();
        setOutput(String.format(Locale.US,
                DemoI18n.t("逻辑串口 %s -> %s\n已检测节点 (%d): %s",
                        "resolveUartPath(%s) = %s\nDetected nodes (%d): %s"),
                name, resolved, nodes.size(), nodes));
    }

    private void openAndListenUart(String name, int baud) {
        SuntekKioskDevice dev = SuntekKioskDevice.getInstance(activity);
        String path = dev.resolveUartPath(name);
        if (path.isEmpty()) {
            setOutput(DemoI18n.t("无法解析串口路径：", "Failed to resolve UART path for ") + name);
            return;
        }
        KioskResult<Void> openRes = dev.openUart(path, baud, 8, 1, 0, 0);
        if (openRes.isOk()) {
            activeOpenedPath = path;
            dev.startUartReceive(path, (data, len) -> {
                String txt = data != null && len > 0
                        ? new String(data, 0, Math.min(len, data.length), StandardCharsets.UTF_8)
                        : "";
                setOutput(DemoI18n.t("串口接收 [", "UART RX [") + path + "] (" + len + "B): " + txt);
            });
        }
        setOutput(DemoI18n.t("打开串口 ", "openUart(") + path + ", " + baud
                + DemoI18n.t(" 结果: ", "): ") + openRes);
    }

    private void sendUart(String selectedName, String raw) {
        SuntekKioskDevice dev = SuntekKioskDevice.getInstance(activity);
        String path = activeOpenedPath != null
                ? activeOpenedPath
                : dev.resolveUartPath(selectedName);
        String payload = raw.replace("\\r", "\r").replace("\\n", "\n");
        KioskResult<Void> res = dev.sendUart(path, payload, false);
        setOutput(DemoI18n.t("串口发送 ", "sendUart(") + path + DemoI18n.t(" 结果: ", "): ") + res);
    }

    private void closeActiveUart(String selectedName) {
        SuntekKioskDevice dev = SuntekKioskDevice.getInstance(activity);
        String path = activeOpenedPath != null
                ? activeOpenedPath
                : dev.resolveUartPath(selectedName);
        KioskResult<Void> res = dev.closeUart(path);
        activeOpenedPath = null;
        setOutput(DemoI18n.t("关闭串口 ", "closeUart(") + path + DemoI18n.t(" 结果: ", "): ") + res);
    }

    private void enumerateUsb() {
        UsbManager um = (UsbManager) activity.getSystemService(Context.USB_SERVICE);
        if (um == null) {
            setOutput(DemoI18n.t("UsbManager 不可用", "UsbManager unavailable"));
            return;
        }
        Map<String, UsbDevice> map = um.getDeviceList();
        if (map == null || map.isEmpty()) {
            setOutput(DemoI18n.t("未发现 USB 设备", "No USB devices connected"));
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (UsbDevice d : map.values()) {
            sb.append(String.format(Locale.US, "%04x:%04x | class=%d/%d | %s (%s)\n",
                    d.getVendorId(), d.getProductId(), d.getDeviceClass(), d.getDeviceSubclass(),
                    d.getProductName() != null ? d.getProductName().trim() : DemoI18n.t("未知设备", "Unknown"),
                    d.getDeviceName()));
        }
        setOutput(sb.toString().trim());
    }

    private void queryUsbPower() {
        SuntekKioskDevice dev = SuntekKioskDevice.getInstance(activity);
        int otg = dev.getUsbPower(0, 1);
        int host0 = dev.getUsbPower(1, 0);
        int host1 = dev.getUsbPower(1, 1);
        setOutput(String.format(Locale.US,
                DemoI18n.t("USB 供电状态：OTG(0,1)=%d，HOST0(1,0)=%d，HOST1(1,1)=%d",
                        "USB Power: OTG(0,1)=%d, HOST0(1,0)=%d, HOST1(1,1)=%d"),
                otg, host0, host1));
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
