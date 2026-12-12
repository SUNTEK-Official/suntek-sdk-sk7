package com.suntek.kiosk.demo;

import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;

import com.suntek.kiosk.sdk.GpioDirection;
import com.suntek.kiosk.sdk.GpioState;
import com.suntek.kiosk.sdk.KioskResult;
import com.suntek.kiosk.sdk.RelayMode;
import com.suntek.kiosk.sdk.SuntekKioskDevice;
import com.suntek.kiosk.sdk.Ws2812bLedController;

import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Module 4: WS2812B LED strip, mainboard GPIO, and relay panel.
 */
final class IoLedPanel {
    private static final String[] GPIO_LABELS = {
            "GPIO 1", "GPIO 2", "GPIO 3", "GPIO 4", "GPIO 5",
            "GPIO 6", "GPIO 7", "GPIO 8", "GPIO 9", "GPIO 10"
    };

    private final Activity activity;
    private final LinearLayout rootView;
    private final TextView outView;
    private final Spinner gpioSpinner;
    private final SeekBar ledBriBar;

    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "IoLedWorker");
        t.setDaemon(true);
        return t;
    });
    private volatile boolean destroyed = false;
    private volatile String cachedLedPort = null;

    IoLedPanel(Activity activity) {
        this.activity = activity;

        rootView = new LinearLayout(activity);
        rootView.setOrientation(LinearLayout.VERTICAL);

        final String readyText = DemoI18n.t("等待灯带 / GPIO / 继电器操作...", "Ready for LED / GPIO / Relay checks...");
        UiKit.PinnedOutputCard pinnedOut = UiKit.makePinnedOutputCard(
                activity,
                DemoI18n.t("IO 与灯带输出（置顶）", "IO & LED Output (Pinned)"),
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

        // Card 1: WS2812B LED Strip
        LinearLayout ledCard = UiKit.makeCard(activity);
        ledCard.addView(UiKit.makeSectionHeader(
                activity,
                DemoI18n.t("WS2812B 串口状态灯带控制", "WS2812B Serial Status LED Strip"),
                DemoI18n.t(
                        "自动探测 /dev/ttyUSB* / /dev/ttyS* 上挂载的 STC8G1K08A 灯带控制板（115200 8N1，AA 55 协议），支持三原色、白色、关闭及亮度调节。",
                        "Auto-probes /dev/ttyUSB* and /dev/ttyS* for the STC8G1K08A LED board (115200 8N1, AA 55 protocol) to set color, power, and brightness.")));

        final String briPrefix = DemoI18n.t("灯带亮度 (0~255): ", "LED Brightness (0~255): ");
        final TextView briLabel = UiKit.makeInfoText(activity, briPrefix + 180);
        ledBriBar = new SeekBar(activity);
        ledBriBar.setMax(255);
        ledBriBar.setProgress(180);
        ledBriBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                briLabel.setText(briPrefix + progress);
            }

            @Override public void onStartTrackingTouch(SeekBar seekBar) {}

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                final int val = seekBar.getProgress();
                runBg(() -> sendLedFrame(Ws2812bLedController.buildSetBrightnessFrame(val), "Brightness=" + val));
            }
        });
        ledCard.addView(briLabel);
        ledCard.addView(ledBriBar);

        LinearLayout ledRow1 = UiKit.makeRow(activity);
        Button btnRed = UiKit.makeButton(activity, DemoI18n.t("红灯", "Red"), UiKit.BTN_DANGER, 1f);
        Button btnGreen = UiKit.makeButton(activity, DemoI18n.t("绿灯", "Green"), UiKit.ACCENT_GREEN, 1f);
        Button btnBlue = UiKit.makeButton(activity, DemoI18n.t("蓝灯", "Blue"), UiKit.ACCENT_BLUE, 1f);
        Button btnOff = UiKit.makeButton(activity, DemoI18n.t("关灯", "Off"), UiKit.BTN_NEUTRAL, 1f);
        ledRow1.addView(btnRed);
        ledRow1.addView(btnGreen);
        ledRow1.addView(btnBlue);
        ledRow1.addView(btnOff);
        ledCard.addView(ledRow1);
        body.addView(ledCard);

        // Card 2: GPIO
        LinearLayout gpioCard = UiKit.makeCard(activity);
        gpioCard.addView(UiKit.makeSectionHeader(
                activity,
                DemoI18n.t("主板 GPIO 读写控制", "Mainboard GPIO Read / Write"),
                DemoI18n.t("选择 GPIO 1..10 读取方向与电平，或切换输出 HIGH / LOW。",
                        "Select GPIO 1..10 to read direction/state or drive OUTPUT HIGH / LOW.")));

        gpioSpinner = UiKit.makeStyledSpinner(activity, GPIO_LABELS);
        gpioCard.addView(gpioSpinner);

        LinearLayout gpioRow = UiKit.makeRow(activity);
        Button btnGpioRead = UiKit.makeButton(activity, DemoI18n.t("读方向/电平", "Read Pin"), UiKit.ACCENT_TEAL, 1f);
        Button btnGpioHigh = UiKit.makeButton(activity, DemoI18n.t("输出 HIGH", "Write HIGH"), UiKit.BTN_NEUTRAL, 1f);
        Button btnGpioLow = UiKit.makeButton(activity, DemoI18n.t("输出 LOW", "Write LOW"), UiKit.BTN_NEUTRAL, 1f);
        gpioRow.addView(btnGpioRead);
        gpioRow.addView(btnGpioHigh);
        gpioRow.addView(btnGpioLow);
        gpioCard.addView(gpioRow);
        body.addView(gpioCard);

        // Card 3: Relay Status
        LinearLayout relayCard = UiKit.makeCard(activity);
        relayCard.addView(UiKit.makeSectionHeader(
                activity,
                DemoI18n.t("继电器状态查询", "Relay Status"),
                DemoI18n.t("查询主板继电器模式与原始状态（是否支持取决于 SK7 硬件版本）。",
                        "Queries onboard relay mode and raw state (availability depends on SK7 hardware SKU).")));

        LinearLayout rwRow = UiKit.makeRow(activity);
        Button btnRelay = UiKit.makeButton(activity, DemoI18n.t("查继电器", "Query Relay"), UiKit.BTN_NEUTRAL, 1f);
        rwRow.addView(btnRelay);
        relayCard.addView(rwRow);
        body.addView(relayCard);

        btnRed.setOnClickListener(v -> {
            final int bri = ledBriBar.getProgress();
            runBg(() -> sendLedColor(255, 0, 0, bri, "Red"));
        });
        btnGreen.setOnClickListener(v -> {
            final int bri = ledBriBar.getProgress();
            runBg(() -> sendLedColor(0, 255, 0, bri, "Green"));
        });
        btnBlue.setOnClickListener(v -> {
            final int bri = ledBriBar.getProgress();
            runBg(() -> sendLedColor(0, 0, 255, bri, "Blue"));
        });
        btnOff.setOnClickListener(v -> runBg(() -> sendLedFrame(Ws2812bLedController.buildSetPowerFrame(false), "Power Off")));

        btnGpioRead.setOnClickListener(v -> {
            final int pin = gpioSpinner.getSelectedItemPosition() + 1;
            runBg(() -> {
                SuntekKioskDevice dev = SuntekKioskDevice.getInstance(activity);
                GpioDirection d = dev.getGpioDirection(pin);
                GpioState s = dev.getGpioState(pin);
                setOutput(String.format(Locale.US,
                        DemoI18n.t("GPIO %d：方向=%s，电平=%s", "GPIO %d: direction=%s, state=%s"),
                        pin, d, s));
            });
        });
        btnGpioHigh.setOnClickListener(v -> {
            final int pin = gpioSpinner.getSelectedItemPosition() + 1;
            runBg(() -> {
                KioskResult<Void> r = SuntekKioskDevice.getInstance(activity)
                        .setGpio(pin, GpioDirection.OUTPUT, GpioState.HIGH);
                setOutput(DemoI18n.t("GPIO " + pin + " 设为输出高电平: ", "GPIO " + pin + " -> OUTPUT HIGH: ") + r);
            });
        });
        btnGpioLow.setOnClickListener(v -> {
            final int pin = gpioSpinner.getSelectedItemPosition() + 1;
            runBg(() -> {
                KioskResult<Void> r = SuntekKioskDevice.getInstance(activity)
                        .setGpio(pin, GpioDirection.OUTPUT, GpioState.LOW);
                setOutput(DemoI18n.t("GPIO " + pin + " 设为输出低电平: ", "GPIO " + pin + " -> OUTPUT LOW: ") + r);
            });
        });

        btnRelay.setOnClickListener(v -> runBg(() -> {
            SuntekKioskDevice dev = SuntekKioskDevice.getInstance(activity);
            RelayMode mode = dev.getRelayMode();
            int en = dev.getRelayEnabledRaw();
            setOutput(String.format(Locale.US,
                    DemoI18n.t("继电器模式=%s，原始状态=%d", "Relay mode=%s, enabledRaw=%d"), mode, en));
        }));
    }

    View getView() {
        return rootView;
    }

    void onDestroy() {
        destroyed = true;
        worker.shutdownNow();
    }

    private void sendLedColor(int r, int g, int b, int bri, String label) {
        sendLedFrame(Ws2812bLedController.buildStaticColorFrame(r, g, b, bri), label + " bri=" + bri);
    }

    private void sendLedFrame(byte[] frame, String label) {
        String port = cachedLedPort;
        if (port == null) {
            port = Ws2812bLedController.probeLedPort(180);
            cachedLedPort = port;
        }
        if (port == null) {
            setOutput(DemoI18n.t(
                    "未检测到 WS2812B 灯带控制板（已扫描 /dev/ttyUSB* / ttyS*）。候选节点：",
                    "No WS2812B LED controller replied (scanned /dev/ttyUSB* / ttyS*). Candidates: ")
                    + Ws2812bLedController.findCandidatePorts());
            return;
        }
        byte[] reply = Ws2812bLedController.sendAndReceive(port, frame, 250);
        if (reply.length == 0) {
            cachedLedPort = null;
            Ws2812bLedController.invalidatePortConfigCache();
        }
        setOutput(String.format(Locale.US,
                DemoI18n.t("灯带 [%s] %s -> 回包 %d 字节 (校验=%s)",
                        "LED [%s] %s -> reply %d bytes (valid=%s)"),
                port, label, reply.length, Ws2812bLedController.isValidReplyFrame(reply)));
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
