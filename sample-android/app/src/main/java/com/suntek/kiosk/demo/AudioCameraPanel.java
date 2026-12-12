package com.suntek.kiosk.demo;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaRecorder;
import android.media.audiofx.AcousticEchoCanceler;
import android.media.audiofx.NoiseSuppressor;
import android.os.Handler;
import android.os.HandlerThread;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import com.suntek.kiosk.sdk.SuntekKioskDevice;

import java.io.ByteArrayOutputStream;
import java.util.Collections;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Module 6: Audio (SDK volume + AudioTrack/AudioRecord loopback) and optional Camera2 preview panel.
 */
final class AudioCameraPanel {
    private static final int SAMPLE_RATE = 16000;

    private final Activity activity;
    private final Runnable cameraPermissionRequester;
    private final Runnable recordPermissionRequester;
    private final LinearLayout rootView;
    private final TextView outView;
    private final TextView volLabel;
    private final SeekBar volBar;
    private final TextureView previewView;

    private final AtomicBoolean workerBusy = new AtomicBoolean(false);
    private final AtomicBoolean cancelTask = new AtomicBoolean(false);
    private final AtomicInteger pendingVolume = new AtomicInteger(-1);
    private final ExecutorService controlWorker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Sk7AudioCtrl");
        t.setDaemon(true);
        return t;
    });

    private volatile Thread activeAudioThread;
    private volatile boolean destroyed = false;
    private volatile int volMax = 15;

    private HandlerThread camThread;
    private Handler camHandler;
    private CameraDevice cameraDevice;
    private CameraCaptureSession captureSession;
    private Surface previewSurface;
    private volatile boolean surfaceReady = false;
    private volatile boolean cameraRequested = false;

    AudioCameraPanel(Activity activity, Runnable cameraPermissionRequester, Runnable recordPermissionRequester) {
        this.activity = activity;
        this.cameraPermissionRequester = cameraPermissionRequester;
        this.recordPermissionRequester = recordPermissionRequester;

        rootView = new LinearLayout(activity);
        rootView.setOrientation(LinearLayout.VERTICAL);

        final String readyText = DemoI18n.t("正在加载音频与视觉状态...", "Loading audio & camera status...");
        UiKit.PinnedOutputCard pinnedOut = UiKit.makePinnedOutputCard(
                activity,
                DemoI18n.t("音频与摄像头状态（置顶）", "Audio & Camera Status (Pinned)"),
                DemoI18n.t("清空", "Clear"),
                v -> setStatus(readyText));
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

        // Card 1: Audio & Volume
        LinearLayout audioCard = UiKit.makeCard(activity);
        audioCard.addView(UiKit.makeSectionHeader(
                activity,
                DemoI18n.t("音频调节、测试音与麦克风回放", "Volume, Tone & Mic Record Playback"),
                DemoI18n.t(
                        "支持通过 SDK 调节整机音量与静音，并验证 1kHz 正弦波扬声器播放及 3 秒录音回放。",
                        "Controls system volume and mute via SDK, plays a 1kHz test tone, and verifies 3s mic record & playback.")));

        volLabel = UiKit.makeInfoText(activity,
                DemoI18n.t("系统音量 setVolume: -- / --", "System Volume setVolume: -- / --"));
        volBar = new SeekBar(activity);
        volBar.setMax(volMax);
        volBar.setProgress(0);
        volBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                volLabel.setText(DemoI18n.t("系统音量 setVolume: ", "System Volume setVolume: ") + progress + " / " + volMax);
                if (fromUser) {
                    scheduleVolumeCoalesced(progress);
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                scheduleVolumeCoalesced(seekBar.getProgress());
            }
        });
        audioCard.addView(volLabel);
        audioCard.addView(volBar);

        LinearLayout aRow = UiKit.makeRow(activity);
        Button btnTone = UiKit.makeButton(activity, DemoI18n.t("播放 1kHz 测试音", "Play 1kHz Tone"), UiKit.ACCENT_BLUE, 1f);
        Button btnRec = UiKit.makeButton(activity, DemoI18n.t("录音 3 秒并回放", "Record 3s & Play"), UiKit.ACCENT_GREEN, 1f);
        Button btnMute = UiKit.makeButton(activity, DemoI18n.t("切换静音", "Toggle Mute"), UiKit.BTN_NEUTRAL, 0.9f);
        aRow.addView(btnTone);
        aRow.addView(btnRec);
        aRow.addView(btnMute);
        audioCard.addView(aRow);
        body.addView(audioCard);

        // Card 2: Camera2 Preview
        LinearLayout camCard = UiKit.makeCard(activity);
        camCard.addView(UiKit.makeSectionHeader(
                activity,
                DemoI18n.t("摄像头预览 (Camera2)", "Camera Preview (Camera2)"),
                DemoI18n.t("若 SK7 选配或外接 USB 摄像头，可开启实时预览验证画面；未接摄像头时自动提示。",
                        "Verifies live Camera2 preview when a built-in or USB UVC camera is attached.")));

        previewView = new TextureView(activity);
        LinearLayout.LayoutParams pvLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(activity, 200));
        pvLp.bottomMargin = UiKit.dp(activity, 8);
        previewView.setLayoutParams(pvLp);
        previewView.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override
            public void onSurfaceTextureAvailable(SurfaceTexture surface, int width, int height) {
                surfaceReady = true;
            }
            @Override public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int width, int height) {}
            @Override
            public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) {
                surfaceReady = false;
                stopCamera();
                return true;
            }
            @Override public void onSurfaceTextureUpdated(SurfaceTexture surface) {}
        });
        camCard.addView(previewView);

        LinearLayout cRow = UiKit.makeRow(activity);
        Button btnStartCam = UiKit.makeButton(activity, DemoI18n.t("开启摄像头预览", "Start Camera"), UiKit.ACCENT_TEAL, 1f);
        Button btnStopCam = UiKit.makeButton(activity, DemoI18n.t("停止预览", "Stop Camera"), UiKit.BTN_NEUTRAL, 1f);
        cRow.addView(btnStartCam);
        cRow.addView(btnStopCam);
        camCard.addView(cRow);
        body.addView(camCard);

        btnTone.setOnClickListener(v -> playTestTone());
        btnRec.setOnClickListener(v -> recordAndPlayback());
        btnMute.setOnClickListener(v -> runCtrl(() -> {
            SuntekKioskDevice dev = SuntekKioskDevice.getInstance(activity);
            boolean next = !dev.isVolumeMuted();
            dev.setVolumeMute(next);
            setStatus(DemoI18n.t("静音状态=", "Muted=") + dev.isVolumeMuted());
        }));
        btnStartCam.setOnClickListener(v -> startCamera());
        btnStopCam.setOnClickListener(v -> stopCamera());

        loadInitialAudioStateAsync();
    }

    View getView() {
        return rootView;
    }

    void onPause() {
        cancelTask.set(true);
        cameraRequested = false;
        stopCamera();
    }

    void onDestroy() {
        destroyed = true;
        cancelTask.set(true);
        cameraRequested = false;
        stopCamera();
        controlWorker.shutdownNow();
        Thread prev = activeAudioThread;
        if (prev != null && prev.isAlive()) {
            try {
                prev.join(300);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void loadInitialAudioStateAsync() {
        runCtrl(() -> {
            SuntekKioskDevice dev = SuntekKioskDevice.getInstance(activity);
            final int max = Math.max(1, dev.getVolumeMax());
            final int cur = Math.max(0, Math.min(max, dev.getVolume()));
            final boolean aec = AcousticEchoCanceler.isAvailable();
            final boolean ns = NoiseSuppressor.isAvailable();
            if (destroyed) return;
            activity.runOnUiThread(() -> {
                if (destroyed) return;
                volMax = max;
                volBar.setMax(max);
                volBar.setProgress(cur);
                volLabel.setText(DemoI18n.t("系统音量 setVolume: ", "System Volume setVolume: ") + cur + " / " + max);
                outView.setText(String.format(Locale.US,
                        DemoI18n.t("硬件 AEC=%s | 硬件 NS=%s | SDK 音量=%d/%d",
                                "Hardware AEC=%s | NS=%s | SDK Volume=%d/%d"),
                        aec, ns, cur, max));
            });
        });
    }

    private void scheduleVolumeCoalesced(int value) {
        if (destroyed) return;
        pendingVolume.set(value);
        runCtrl(() -> {
            int val = pendingVolume.getAndSet(-1);
            if (val >= 0 && !destroyed) {
                SuntekKioskDevice.getInstance(activity).setVolume(val);
            }
        });
    }

    private void runCtrl(final Runnable task) {
        if (destroyed) return;
        try {
            controlWorker.execute(() -> {
                if (!destroyed) {
                    try {
                        task.run();
                    } catch (Throwable ignored) {
                    }
                }
            });
        } catch (RuntimeException ignored) {
        }
    }

    void startCamera() {
        if (destroyed) return;
        if (activity.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            setStatus(DemoI18n.t("请先授予 CAMERA 权限", "Grant CAMERA permission first"));
            if (cameraPermissionRequester != null) cameraPermissionRequester.run();
            return;
        }
        if (!surfaceReady || previewView.getSurfaceTexture() == null) {
            setStatus(DemoI18n.t("预览纹理尚未就绪，请稍候重试", "Preview surface not ready yet"));
            return;
        }
        try {
            CameraManager cm = (CameraManager) activity.getSystemService(Context.CAMERA_SERVICE);
            String[] ids = cm != null ? cm.getCameraIdList() : new String[0];
            if (ids.length == 0) {
                setStatus(DemoI18n.t("当前设备未接入摄像头", "No camera detected on this SK7 unit"));
                return;
            }
            stopCamera();
            cameraRequested = true;
            camThread = new HandlerThread("Sk7CamThread");
            camThread.start();
            camHandler = new Handler(camThread.getLooper());
            final String camId = ids[0];
            Integer facing = cm.getCameraCharacteristics(camId).get(CameraCharacteristics.LENS_FACING);
            setStatus(DemoI18n.t("正在打开摄像头 ", "Opening camera ")
                    + camId + " (" + UiKit.cameraFacingLabel(facing) + ")...");
            cm.openCamera(camId, new CameraDevice.StateCallback() {
                @Override
                public void onOpened(CameraDevice camera) {
                    if (destroyed || !cameraRequested) {
                        camera.close();
                        return;
                    }
                    cameraDevice = camera;
                    createPreviewSession(camera, camId);
                }

                @Override
                public void onDisconnected(CameraDevice camera) {
                    camera.close();
                    cameraDevice = null;
                }

                @Override
                public void onError(CameraDevice camera, int error) {
                    camera.close();
                    cameraDevice = null;
                    setStatus(DemoI18n.t("摄像头错误 code=", "Camera error code=") + error);
                }
            }, camHandler);
        } catch (Throwable t) {
            setStatus(DemoI18n.t("启动摄像头失败: ", "Camera start error: ") + t.getMessage());
        }
    }

    private void createPreviewSession(CameraDevice camera, final String camId) {
        try {
            SurfaceTexture st = previewView.getSurfaceTexture();
            if (st == null) return;
            st.setDefaultBufferSize(640, 480);
            if (previewSurface != null) {
                try { previewSurface.release(); } catch (Throwable ignored) {}
            }
            previewSurface = new Surface(st);
            final CaptureRequest.Builder req = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            req.addTarget(previewSurface);
            camera.createCaptureSession(Collections.singletonList(previewSurface), new CameraCaptureSession.StateCallback() {
                @Override
                public void onConfigured(CameraCaptureSession session) {
                    if (destroyed || !cameraRequested || cameraDevice == null) {
                        session.close();
                        return;
                    }
                    captureSession = session;
                    try {
                        req.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
                        session.setRepeatingRequest(req.build(), null, camHandler);
                        setStatus(DemoI18n.t("摄像头 ", "Camera ") + camId
                                + DemoI18n.t(" 预览已启动", " preview active"));
                    } catch (Throwable t) {
                        setStatus(DemoI18n.t("预览请求异常: ", "Camera repeat error: ") + t.getMessage());
                    }
                }

                @Override
                public void onConfigureFailed(CameraCaptureSession session) {
                    setStatus(DemoI18n.t("摄像头会话配置失败", "Camera configure failed"));
                }
            }, camHandler);
        } catch (Throwable t) {
            setStatus(DemoI18n.t("预览会话异常: ", "Preview session error: ") + t.getMessage());
        }
    }

    void stopCamera() {
        cameraRequested = false;
        if (captureSession != null) {
            try { captureSession.close(); } catch (Throwable ignored) {}
            captureSession = null;
        }
        if (cameraDevice != null) {
            try { cameraDevice.close(); } catch (Throwable ignored) {}
            cameraDevice = null;
        }
        if (previewSurface != null) {
            try { previewSurface.release(); } catch (Throwable ignored) {}
            previewSurface = null;
        }
        if (camThread != null) {
            try { camThread.quitSafely(); } catch (Throwable ignored) {}
            camThread = null;
            camHandler = null;
        }
    }

    private void playTestTone() {
        if (destroyed || !workerBusy.compareAndSet(false, true)) return;
        cancelTask.set(false);
        Thread t = new Thread(() -> {
            AudioTrack track = null;
            try {
                setStatus(DemoI18n.t("正在播放 1kHz 测试音 (1.5秒)...", "Playing 1kHz test tone (1.5s)..."));
                int total = (int) (SAMPLE_RATE * 1.5);
                short[] pcm = new short[total];
                for (int i = 0; i < total; i++) {
                    pcm[i] = (short) (Math.sin(2.0 * Math.PI * 1000.0 * i / SAMPLE_RATE) * 12000);
                }
                int minBuf = Math.max(4096, AudioTrack.getMinBufferSize(
                        SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT));
                track = new AudioTrack.Builder()
                        .setAudioAttributes(new AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                                .build())
                        .setAudioFormat(new AudioFormat.Builder()
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setSampleRate(SAMPLE_RATE)
                                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                                .build())
                        .setBufferSizeInBytes(minBuf)
                        .setTransferMode(AudioTrack.MODE_STREAM)
                        .build();
                track.play();
                int offset = 0;
                while (offset < pcm.length && !cancelTask.get() && !destroyed) {
                    int n = track.write(pcm, offset, Math.min(2048, pcm.length - offset));
                    if (n < 0) break;
                    offset += n;
                }
                track.stop();
                setStatus(DemoI18n.t("1kHz 测试音播放完毕", "1kHz test tone completed"));
            } catch (Throwable th) {
                setStatus(DemoI18n.t("测试音异常: ", "Tone error: ") + th.getMessage());
            } finally {
                if (track != null) {
                    try { track.release(); } catch (Throwable ignored) {}
                }
                activeAudioThread = null;
                workerBusy.set(false);
            }
        }, "Sk7AudioTone");
        activeAudioThread = t;
        t.setDaemon(true);
        t.start();
    }

    private void recordAndPlayback() {
        if (destroyed) return;
        if (activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            setStatus(DemoI18n.t("请先授予 RECORD_AUDIO 权限", "Grant RECORD_AUDIO permission first"));
            if (recordPermissionRequester != null) recordPermissionRequester.run();
            return;
        }
        if (!workerBusy.compareAndSet(false, true)) return;
        cancelTask.set(false);
        Thread t = new Thread(() -> {
            AudioRecord rec = null;
            AudioTrack track = null;
            try {
                int minRec = Math.max(4096, AudioRecord.getMinBufferSize(
                        SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT));
                rec = new AudioRecord.Builder()
                        .setAudioSource(MediaRecorder.AudioSource.MIC)
                        .setAudioFormat(new AudioFormat.Builder()
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setSampleRate(SAMPLE_RATE)
                                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                                .build())
                        .setBufferSizeInBytes(minRec)
                        .build();
                if (rec.getState() != AudioRecord.STATE_INITIALIZED) {
                    setStatus(DemoI18n.t("AudioRecord 初始化失败", "AudioRecord init failed"));
                    return;
                }
                setStatus(DemoI18n.t("正在录音 3 秒...", "Recording for 3s..."));
                rec.startRecording();
                ByteArrayOutputStream raw = new ByteArrayOutputStream();
                byte[] chunk = new byte[1024];
                int peak = 0;
                long end = System.currentTimeMillis() + 3000L;
                while (!cancelTask.get() && !destroyed && System.currentTimeMillis() < end) {
                    int n = rec.read(chunk, 0, chunk.length);
                    if (n < 0) {
                        break;
                    }
                    if (n > 0) {
                        raw.write(chunk, 0, n);
                        for (int i = 0; i + 1 < n; i += 2) {
                            int abs = Math.abs((short) ((chunk[i] & 0xFF) | (chunk[i + 1] << 8)));
                            if (abs > peak) peak = abs;
                        }
                    }
                }
                rec.stop();
                byte[] data = raw.toByteArray();
                int valid = data.length & ~1;
                if (valid < 4 || cancelTask.get() || destroyed) {
                    setStatus(DemoI18n.t("未采集到有效音频", "No valid PCM audio captured"));
                    return;
                }
                double db = peak > 0 ? 20.0 * Math.log10(peak / 32767.0) : -96.0;
                int minOut = Math.max(4096, AudioTrack.getMinBufferSize(
                        SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT));
                track = new AudioTrack.Builder()
                        .setAudioAttributes(new AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build())
                        .setAudioFormat(new AudioFormat.Builder()
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setSampleRate(SAMPLE_RATE)
                                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                                .build())
                        .setBufferSizeInBytes(minOut)
                        .setTransferMode(AudioTrack.MODE_STREAM)
                        .build();
                track.play();
                int off = 0;
                while (off < valid && !cancelTask.get() && !destroyed) {
                    int w = track.write(data, off, Math.min(4096, valid - off));
                    if (w < 0) break;
                    off += w;
                }
                track.stop();
                setStatus(String.format(Locale.US,
                        DemoI18n.t("3秒录音回放完成 (%d 字节, 峰值=%.1f dBFS)",
                                "3s record & playback done (%d bytes, peak=%.1f dBFS)"),
                        valid, db));
            } catch (Throwable th) {
                setStatus(DemoI18n.t("录音回放异常: ", "Record/playback error: ") + th.getMessage());
            } finally {
                if (rec != null) { try { rec.release(); } catch (Throwable ignored) {} }
                if (track != null) { try { track.release(); } catch (Throwable ignored) {} }
                activeAudioThread = null;
                workerBusy.set(false);
            }
        }, "Sk7AudioRec");
        activeAudioThread = t;
        t.setDaemon(true);
        t.start();
    }

    private void setStatus(final String text) {
        if (destroyed) return;
        activity.runOnUiThread(() -> {
            if (!destroyed) {
                outView.setText(text);
            }
        });
    }
}
