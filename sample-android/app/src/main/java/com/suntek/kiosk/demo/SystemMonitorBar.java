package com.suntek.kiosk.demo;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Context;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.suntek.kiosk.sdk.SuntekKioskDevice;

import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Collapsible bottom telemetry bar reading CPU load/temperature via SDK
 * (avoiding restricted sysfs/debugfs polling) and system RAM via {@link ActivityManager}.
 */
final class SystemMonitorBar {
    private static final long POLL_INTERVAL_MS = 2500L;

    private final Activity activity;
    private final LinearLayout cardView;
    private final TextView line1View;
    private final TextView line2View;
    private final Button btnToggle;
    private final Runnable onCollapseChanged;

    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "SysMonWorker");
        t.setDaemon(true);
        return t;
    });
    private ScheduledFuture<?> pollTask;
    private volatile boolean destroyed = false;
    private volatile boolean collapsed = false;

    private volatile String lastCpuUsage = "--";
    private volatile String lastCpuTemp = "--";
    private volatile int lastMemPct = -1;
    private volatile double lastMemUsedGb = -1.0;
    private volatile double lastMemTotalGb = -1.0;

    SystemMonitorBar(Activity activity, Runnable onCollapseChanged) {
        this.activity = activity;
        this.onCollapseChanged = onCollapseChanged;

        cardView = new LinearLayout(activity);
        cardView.setOrientation(LinearLayout.HORIZONTAL);
        cardView.setGravity(Gravity.CENTER_VERTICAL);
        cardView.setBackground(UiKit.makeRoundRect(activity, UiKit.BG_CARD, 12, UiKit.BORDER_INPUT, 1));
        cardView.setElevation(UiKit.dp(activity, 6));
        cardView.setPadding(UiKit.dp(activity, 12), UiKit.dp(activity, 8),
                UiKit.dp(activity, 8), UiKit.dp(activity, 8));

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        int m = UiKit.dp(activity, 10);
        lp.leftMargin = m;
        lp.rightMargin = m;
        lp.bottomMargin = m;
        cardView.setLayoutParams(lp);

        LinearLayout textCol = new LinearLayout(activity);
        textCol.setOrientation(LinearLayout.VERTICAL);
        textCol.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        line1View = new TextView(activity);
        line1View.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        line1View.setTextColor(UiKit.TEXT_PRIMARY);
        line1View.setTextSize(11.5f);
        line1View.setSingleLine(true);
        textCol.addView(line1View);

        line2View = new TextView(activity);
        line2View.setTypeface(Typeface.MONOSPACE);
        line2View.setTextColor(UiKit.TEXT_SECONDARY);
        line2View.setTextSize(11f);
        line2View.setSingleLine(true);
        LinearLayout.LayoutParams l2Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        l2Lp.topMargin = UiKit.dp(activity, 2);
        line2View.setLayoutParams(l2Lp);
        textCol.addView(line2View);
        cardView.addView(textCol);

        btnToggle = new Button(activity);
        btnToggle.setText("-");
        btnToggle.setAllCaps(false);
        btnToggle.setTextSize(14f);
        btnToggle.setTypeface(Typeface.DEFAULT_BOLD);
        btnToggle.setGravity(Gravity.CENTER);
        btnToggle.setFocusable(false);
        btnToggle.setFocusableInTouchMode(false);
        UiKit.setButtonBg(btnToggle, UiKit.BTN_NEUTRAL);
        int bSize = UiKit.dp(activity, 34);
        btnToggle.setPadding(0, 0, 0, 0);
        btnToggle.setMinWidth(bSize);
        btnToggle.setMinimumWidth(bSize);
        btnToggle.setMinHeight(bSize);
        btnToggle.setMinimumHeight(bSize);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(bSize, bSize);
        bLp.leftMargin = UiKit.dp(activity, 8);
        btnToggle.setLayoutParams(bLp);
        btnToggle.setOnClickListener(v -> toggleCollapsed());
        cardView.addView(btnToggle);

        renderSnapshot();
    }

    View getView() {
        return cardView;
    }

    boolean isCollapsed() {
        return collapsed;
    }

    synchronized void onResume() {
        if (destroyed) return;
        if (pollTask == null || pollTask.isCancelled() || pollTask.isDone()) {
            pollTask = scheduler.scheduleAtFixedRate(
                    this::sampleAndRender, 200L, POLL_INTERVAL_MS, TimeUnit.MILLISECONDS);
        }
    }

    synchronized void onPause() {
        if (pollTask != null) {
            pollTask.cancel(false);
            pollTask = null;
        }
    }

    synchronized void onDestroy() {
        destroyed = true;
        if (pollTask != null) {
            pollTask.cancel(false);
            pollTask = null;
        }
        scheduler.shutdownNow();
    }

    private void toggleCollapsed() {
        collapsed = !collapsed;
        btnToggle.setText(collapsed ? "+" : "-");
        renderSnapshot();
        if (onCollapseChanged != null) {
            onCollapseChanged.run();
        }
    }

    private void sampleAndRender() {
        if (destroyed) return;
        try {
            SuntekKioskDevice dev = SuntekKioskDevice.getInstance(activity.getApplicationContext());
            lastCpuUsage = formatCpuPercent(dev.getCpuUsage());
            lastCpuTemp = formatTemp(dev.getCpuTemperature());
            readMemoryInfo();
            if (!destroyed) {
                activity.runOnUiThread(() -> {
                    if (!destroyed) {
                        renderSnapshot();
                    }
                });
            }
        } catch (Throwable ignored) {
        }
    }

    private void renderSnapshot() {
        String memStr = lastMemPct >= 0
                ? String.format(Locale.US, "%d%%(%.1f/%.1fG)", lastMemPct, lastMemUsedGb, lastMemTotalGb)
                : "--";
        if (collapsed) {
            line1View.setText(String.format(Locale.US, "CPU %s | MEM %d%% | %s",
                    lastCpuUsage, Math.max(0, lastMemPct), lastCpuTemp));
            line2View.setVisibility(View.GONE);
        } else {
            line1View.setText(String.format(Locale.US, "CPU %s | MEM %s | %s %s",
                    lastCpuUsage, memStr, DemoI18n.t("温度", "Temp"), lastCpuTemp));
            line2View.setText(DemoI18n.t(
                    "运行态遥测通过 SDK 1s 缓存通道采集",
                    "Telemetry sampled via SDK 1s cached service channel"));
            line2View.setVisibility(View.VISIBLE);
        }
    }

    private void readMemoryInfo() {
        ActivityManager am = (ActivityManager) activity.getSystemService(Context.ACTIVITY_SERVICE);
        if (am == null) return;
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(mi);
        if (mi.totalMem <= 0L) return;
        long used = Math.max(0L, mi.totalMem - mi.availMem);
        lastMemPct = (int) Math.max(0, Math.min(100, Math.round(used * 100.0 / mi.totalMem)));
        lastMemUsedGb = used / (1024.0 * 1024.0 * 1024.0);
        lastMemTotalGb = mi.totalMem / (1024.0 * 1024.0 * 1024.0);
    }

    private static String formatCpuPercent(String raw) {
        if (raw == null || raw.isEmpty()) return "--";
        try {
            double v = Double.parseDouble(raw.replace("%", "").trim());
            if (v > 0.0 && v <= 1.0) v *= 100.0;
            return Math.max(0, Math.min(100, (int) Math.round(v))) + "%";
        } catch (NumberFormatException e) {
            return raw;
        }
    }

    private static String formatTemp(String raw) {
        if (raw == null || raw.isEmpty()) return "--";
        try {
            double v = Double.parseDouble(raw.replace("C", "").replace("c", "").trim());
            if (v > 1000.0) v /= 1000.0;
            return String.format(Locale.US, "%.1fC", v);
        } catch (NumberFormatException e) {
            return raw;
        }
    }
}
