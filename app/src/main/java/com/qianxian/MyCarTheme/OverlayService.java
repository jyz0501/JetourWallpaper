package com.qianxian.MyCarTheme;

import android.app.ActivityManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.PixelFormat;
import android.graphics.SurfaceTexture;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.preference.PreferenceManager;
import android.util.Log;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.ViewConfiguration;
import android.view.TextureView;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.util.List;

public class OverlayService extends Service {
    private static final String TAG = "OverlayService";
    private static final String CHAN_ID = "overlay_video";
    private static final String PREF_GEAR_X = "gear_pos_x";
    private static final String PREF_GEAR_Y = "gear_pos_y";
    private static final int NOTI_ID = 0xA1;
    private static final String LAUNCHER_PKG = "com.autolink.launcher";
    private static final long POLL_MS = 500L;

    private WindowManager wm;
    private TextureView textureView;
    private View overlayView;          
    private View flowOverlayView;      
    private AudioVisualizerView flowView;  
    private View settingsButton;        
    private MediaPlayer player;
    private boolean added;
    private boolean flowAdded;
    private int usedType = -1;

    private AudioAnalyzer audioAnalyzer;
    private SharedPreferences prefs;

    /** 主题商城应用主题后写 flow_* 偏好，运行中的悬浮流光窗口据此实时热重载。 */
    private final SharedPreferences.OnSharedPreferenceChangeListener prefsListener =
            (sp, key) -> {
                if (key == null) return;
                if ("flow_enabled".equals(key)) {
                    if (sp.getBoolean("flow_enabled", true)) startFlowLight();
                    else stopFlowLight();
                    return;
                }
                if (key.startsWith("flow_") && flowView != null) {
                    applyFlowPrefs(flowView);
                    Log.i(TAG, "FlowLight reloaded on pref change: " + key);
                }
            };

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable poller = new Runnable() {
        @Override public void run() {
            updateVisibility();
            handler.postDelayed(this, POLL_MS);
        }
    };

    
    private volatile boolean naviActive = false;
    
    private volatile boolean manualHide = false;

    private LogcatWatcher logcatWatcher;

    /** 车机桌面不存在（例如装在普通手机上测试）时，放宽为一直显示，否则叠加层永远不可见。 */
    private volatile boolean launcherInstalled = true;

    private String lastTopPkg = "";
    private boolean lastNaviActive = false;
    private boolean lastManualHide = false;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        startForegroundCompat();
        launcherInstalled = isPackageInstalled(LAUNCHER_PKG);
        if (!launcherInstalled) {
            Log.i(TAG, "launcher " + LAUNCHER_PKG + " not installed, overlay always visible");
        }
        addOverlay();
        startLogcatWatcher();
        prefs = PreferenceManager.getDefaultSharedPreferences(this);
        prefs.registerOnSharedPreferenceChangeListener(prefsListener);
        startFlowLight();
        // 齿轮按钮与流光层同级且后添加，保证 Z 序始终位于流光之上
        addSettingsButton();
        handler.post(poller);
    }

    @Override
    public void onDestroy() {
        if (prefs != null) {
            prefs.unregisterOnSharedPreferenceChangeListener(prefsListener);
        }
        handler.removeCallbacks(poller);
        stopLogcatWatcher();
        stopFlowLight();
        removeOverlay();
        removeFlowOverlay();
        removeSettingsButton();
        super.onDestroy();
    }

    

    /** 流光层 z 序置顶：按系统窗口层级从高到低尝试，覆盖状态栏、导航栏与其他窗口。 */
    private void addFlowOverlay() {
        if (wm == null || flowAdded) return;

        android.util.DisplayMetrics dm = new android.util.DisplayMetrics();
        wm.getDefaultDisplay().getRealMetrics(dm);
        int screenW = dm.widthPixels;
        int screenH = dm.heightPixels;

        int[] topTypes = new int[] {
                WindowManager.LayoutParams.TYPE_SYSTEM_ERROR,        // 2010 最高层
                WindowManager.LayoutParams.TYPE_SYSTEM_OVERLAY,      // 2006 状态栏/导航栏之上
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, // 2038 应用之上
                2004                                              // TYPE_KEYGUARD 兜底
        };
        FrameLayout container = new FrameLayout(this);
        container.setLayoutParams(new FrameLayout.LayoutParams(screenW, screenH));
        for (int t : topTypes) {
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    screenW, screenH,
                    t,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.setTitle("MyCarThemeFlowLight");
            try {
                wm.addView(container, lp);
                flowOverlayView = container;
                flowAdded = true;
                Log.i(TAG, "FlowOverlay added top type=" + t);
                return;
            } catch (Exception e) {
                Log.w(TAG, "FlowOverlay type=" + t + " failed: " + e.getMessage());
            }
        }
        Log.e(TAG, "addFlowOverlay failed: no top window type available");
    }

    private void removeFlowOverlay() {
        if (wm != null && flowAdded && flowOverlayView != null) {
            try {
                wm.removeView(flowOverlayView);
            } catch (Exception e) {
                Log.e(TAG, "removeFlowOverlay failed", e);
            }
            flowAdded = false;
            flowOverlayView = null;
        }
    }

    private void startFlowLight() {
        if (prefs == null) prefs = PreferenceManager.getDefaultSharedPreferences(this);
        boolean enabled = prefs.getBoolean("flow_enabled", true);
        if (!enabled || flowView != null) return;

        addFlowOverlay();
        if (flowOverlayView == null) {
            Log.w(TAG, "startFlowLight skipped: flowOverlayView not available");
            return;
        }

        flowView = new AudioVisualizerView(this);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT);
        flowView.setLayoutParams(lp);
        applyFlowPrefs(flowView);

        ((FrameLayout) flowOverlayView).addView(flowView);

        audioAnalyzer = AudioAnalyzer.get();
        audioAnalyzer.setListener(frame -> {
            if (flowView != null) flowView.onFrame(frame);
        });
        audioAnalyzer.start(this);
        Log.i(TAG, "FlowLight started (top-level window)");
    }

    /** 将当前全部流光偏好一次性应用到悬浮窗口，启动与偏好变更共用。 */
    private void applyFlowPrefs(AudioVisualizerView view) {
        if (prefs == null) prefs = PreferenceManager.getDefaultSharedPreferences(this);
        float density = getResources().getDisplayMetrics().density;
        int widthDp = prefs.getInt("flow_width_dp", 12);
        int sensPct = prefs.getInt("flow_sensitivity", 50);
        int brightPct = prefs.getInt("flow_brightness_pct", 100);
        int speedPct = prefs.getInt("flow_speed_pct", 50);
        int style = prefs.getBoolean("flow_style_default_migrated", false)
                ? prefs.getInt("flow_style", AudioVisualizerView.STYLE_DEFAULT)
                : AudioVisualizerView.STYLE_DEFAULT;
        int rawStyle = style;
        style = AudioVisualizerView.normalizeStyle(style);
        if (!prefs.getBoolean("flow_shimmer_default_on_migrated", false)) {
            prefs.edit().putBoolean("flow_shimmer_enabled", true)
                    .putBoolean("flow_shimmer_default_on_migrated", true).apply();
        }
        boolean shimmerEnabled = prefs.getBoolean("flow_shimmer_enabled", true);
        boolean musicRhythmEnabled = prefs.getBoolean("flow_music_rhythm_enabled", false);
        if (rawStyle == AudioVisualizerView.STYLE_SHIMMER
                && !prefs.contains("flow_shimmer_enabled")) {
            shimmerEnabled = true;
        }
        if (rawStyle == AudioVisualizerView.STYLE_SPECTRUM
                && !prefs.contains("flow_music_rhythm_enabled")) {
            musicRhythmEnabled = true;
        }
        if (rawStyle != style) {
            prefs.edit().putInt("flow_style", style)
                    .putBoolean("flow_shimmer_enabled", shimmerEnabled)
                    .putBoolean("flow_music_rhythm_enabled", musicRhythmEnabled)
                    .putBoolean("flow_shimmer_extracted_migrated", true)
                    .putBoolean("flow_music_rhythm_extracted_migrated", true).apply();
        }

        view.setEnabled2(true);
        view.setFlowWidth(widthDp * density);
        view.setSensitivity(0.5f + (sensPct / 100f) * 1.5f);
        view.setBrightness(brightPct / 100f);
        view.setFlowSpeed(speedPct / 100f);
        view.setStyle(style);
        view.setShimmerEnabled(shimmerEnabled);
        view.setMusicRhythmEnabled(musicRhythmEnabled);
        Log.i(TAG, "FlowLight applied style=" + style + " shimmer=" + shimmerEnabled
                + " musicRhythm=" + musicRhythmEnabled
                + " widthDp=" + widthDp + " sensPct=" + sensPct
                + " brightPct=" + brightPct + " speedPct=" + speedPct);
    }

    private void stopFlowLight() {
        if (audioAnalyzer != null) {
            audioAnalyzer.stop();
            audioAnalyzer = null;
        }
        if (flowView != null && flowOverlayView instanceof FrameLayout) {
            try {
                ((FrameLayout) flowOverlayView).removeView(flowView);
            } catch (Exception ignored) { }
            flowView = null;
        }
        Log.i(TAG, "FlowLight stopped");
    }

    

    private void startLogcatWatcher() {
        if (logcatWatcher != null) return;
        logcatWatcher = new LogcatWatcher();
        logcatWatcher.start();
        Log.i(TAG, "LogcatWatcher started");
    }

    private void stopLogcatWatcher() {
        if (logcatWatcher != null) {
            logcatWatcher.stopWatching();
            logcatWatcher = null;
        }
    }


    private class LogcatWatcher extends Thread {
        private static final String SCHEME_MARK = "scheme = [cmdWakeUp_internal.]";
        private static final String END_MARK = "addCommandWakeUp end,";
        private static final String UPDATE_MARK = "updateBlackWords end,";

        private Process process;
        private volatile boolean running = true;

        @Override
        public void run() {
            try {
                process = new ProcessBuilder("logcat", "-s", "AIN-CommandWakeUpRegistry:V")
                        .redirectErrorStream(true)
                        .start();
                BufferedReader reader = new BufferedReader(
                        new InputStreamReader(process.getInputStream()));
                String line;
                while (running && (line = reader.readLine()) != null) {
                    boolean active;
                    boolean matched = true;
                    if (line.contains(SCHEME_MARK)) {
                        active = line.contains("放大地图") || line.contains("缩小地图");
                    } else if (line.contains(END_MARK) || line.contains(UPDATE_MARK)) {
                        active = false;
                    } else {
                        matched = false;
                        active = naviActive;
                    }
                    if (matched && active != naviActive) {
                        naviActive = active;
                        Log.i(TAG, "naviActive=" + naviActive
                                + " (from AIN-CommandWakeUpRegistry)");
                    }
                }
            } catch (Exception e) {
                if (running) Log.w(TAG, "LogcatWatcher error: " + e.getMessage());
            }
        }

        void stopWatching() {
            running = false;
            if (process != null) {
                process.destroy();
            }
        }
    }

    

    private boolean isLauncherForeground() {
        ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
        if (am == null) return false;
        String topPkg = null;
        try {
            List<ActivityManager.RunningTaskInfo> tasks = am.getRunningTasks(10);
            if (tasks != null && !tasks.isEmpty()) {
                for (ActivityManager.RunningTaskInfo t : tasks) {
                    if (t.topActivity == null) continue;
                    String pkg = t.topActivity.getPackageName();
                    if (pkg == null) continue;
                    topPkg = pkg;
                    break;
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "getRunningTasks failed: " + e.getMessage());
        }
        boolean launcherTop = LAUNCHER_PKG.equals(topPkg);
        if (!String.valueOf(topPkg).equals(lastTopPkg)) {
            Log.i(TAG, "topActivity=" + topPkg + " launcherTop=" + launcherTop);
            lastTopPkg = String.valueOf(topPkg);
        }
        return launcherTop;
    }

    private boolean isPackageInstalled(String pkg) {
        try {
            return getPackageManager().getPackageInfo(pkg, 0) != null;
        } catch (Exception e) {
            return false;
        }
    }

    private void updateVisibility() {
        boolean launcherTop = launcherInstalled ? isLauncherForeground() : true;

        boolean showOverlay;
        boolean showButton;
        if (manualHide) {
            
            showOverlay = false;
            showButton = launcherTop;
        } else {
            boolean show = launcherTop && !naviActive;
            showOverlay = show;
            showButton = show;
        }

        float target = showOverlay ? 1f : 0f;
        if (overlayView != null && overlayView.getAlpha() != target) {
            overlayView.setAlpha(target);
            Log.i(TAG, "Overlay alpha=" + target
                    + " (launcher=" + launcherTop + " naviActive=" + naviActive
                    + " manualHide=" + manualHide + ")");
        }
        float btnTarget = showButton ? 1f : 0f;
        if (settingsButton != null && settingsButton.getAlpha() != btnTarget) {
            settingsButton.setAlpha(btnTarget);
        }

        if (naviActive != lastNaviActive) {
            Log.i(TAG, "naviActive=" + naviActive + " (state changed)");
            lastNaviActive = naviActive;
        }
        if (manualHide != lastManualHide) {
            Log.i(TAG, "manualHide=" + manualHide);
            lastManualHide = manualHide;
        }
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void addOverlay() {
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        if (wm == null) {
            Log.e(TAG, "WindowManager null");
            return;
        }

        // 桌面视频由 launcher 按统一配置渲染（含桌面 widget），叠加层视频默认关闭，
        // 仅在显式打开 overlay_video_enabled 时才创建独立视频叠加窗口（会盖住 widget）。
        boolean overlayVideoEnabled = PreferenceManager.getDefaultSharedPreferences(this)
                .getBoolean("overlay_video_enabled", false);
        if (!overlayVideoEnabled) {
            Log.i(TAG, "overlay video disabled (launcher renders video), flow light only");
            return;
        }

        
        
        
        int[] tryTypes = new int[] {
                2013, 
                2004, 
                2010, 
                2014, 
                2017, 
                2006, 
                2005, 
                2003, 
                2002, 
                2038  
        };

        
        android.util.DisplayMetrics dm = new android.util.DisplayMetrics();
        wm.getDefaultDisplay().getRealMetrics(dm);
        int screenW = dm.widthPixels;
        int screenH = dm.heightPixels;

        FrameLayout container = null;
        for (int t : tryTypes) {
            WindowManager.LayoutParams fLp = new WindowManager.LayoutParams(
                    screenW, screenH,
                    t,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                    PixelFormat.TRANSLUCENT);
            fLp.gravity = Gravity.TOP | Gravity.START;
            fLp.setTitle("MyCarThemeOverlay");
            
            FrameLayout c = new FrameLayout(this);
            c.setLayoutParams(new FrameLayout.LayoutParams(screenW, screenH));
            c.setAlpha(0f);
            try {
                wm.addView(c, fLp);
                container = c;
                usedType = t;
                added = true;
                Log.i(TAG, "Overlay added type=" + t);
                break;
            } catch (Exception ex) {
                Log.w(TAG, "  type=" + t + " failed: " + ex.getMessage());
                try { wm.removeViewImmediate(c); } catch (Exception ignore) { }
            }
        }
        if (container == null) {
            Log.e(TAG, "addView all types failed");
            return;
        }
        overlayView = container;

        
        
        final FrameLayout fContainer = container;
        final int fType = usedType;
        textureView = new TextureView(this);
        FrameLayout.LayoutParams tvLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT);
        textureView.setLayoutParams(tvLp);
        container.addView(textureView);

        textureView.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override
            public void onSurfaceTextureAvailable(SurfaceTexture surface, int width, int height) {
                startPlayback(new Surface(surface));
            }
            @Override
            public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int width, int height) { }
            @Override
            public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) {
                stopPlayback();
                return true;
            }
            @Override
            public void onSurfaceTextureUpdated(SurfaceTexture surface) { }
        });
    }

    /** 设置齿轮按钮 Z 序置顶：与流光层同级的最高窗口类型，且在其之后添加。 */
    private void addSettingsButton() {
        if (wm == null) return;
        int[] topTypes = new int[] {
                WindowManager.LayoutParams.TYPE_SYSTEM_ERROR,        // 2010 最高层
                WindowManager.LayoutParams.TYPE_SYSTEM_ALERT,        // 2007 兼容兜底
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY  // 2038 普通叠加层
        };

        int size = dp(36);
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                size, size,
                topTypes[0],
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        final android.util.DisplayMetrics dm = new android.util.DisplayMetrics();
        wm.getDefaultDisplay().getRealMetrics(dm);
        int defaultX = (int) (dm.widthPixels * 0.719f) - size / 2;
        int defaultY = dp(13);
        int savedX = prefs == null ? -1 : prefs.getInt(PREF_GEAR_X, -1);
        int savedY = prefs == null ? -1 : prefs.getInt(PREF_GEAR_Y, -1);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.x = Math.max(0, Math.min(dm.widthPixels - size, savedX >= 0 ? savedX : defaultX));
        lp.y = Math.max(0, Math.min(dm.heightPixels - size, savedY >= 0 ? savedY : defaultY));
        lp.setTitle("MyCarThemeSettingsBtn");

        TextView btn = new TextView(this);
        btn.setText("\u2699");
        btn.setTextSize(18);
        btn.setTextColor(0xFFFFFFFF);
        btn.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(0x66000000);
        btn.setBackground(bg);

        final int[] startScreen = new int[2];
        final float[] downPos = new float[2];
        final boolean[] moved = {false};
        final int touchSlop = dp(6);
        final Runnable longPress = () -> {
            if (moved[0]) return;
            btn.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            Intent i = new Intent(this, MainActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        };
        btn.setOnTouchListener((v, event) -> {
            switch (event.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    downPos[0] = event.getRawX();
                    downPos[1] = event.getRawY();
                    v.getLocationOnScreen(startScreen);
                    moved[0] = false;
                    handler.removeCallbacks(longPress);
                    handler.postDelayed(longPress, ViewConfiguration.getLongPressTimeout());
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dx = event.getRawX() - downPos[0];
                    float dy = event.getRawY() - downPos[1];
                    if (!moved[0] && Math.hypot(dx, dy) > touchSlop) {
                        moved[0] = true;
                        handler.removeCallbacks(longPress);
                    }
                    if (moved[0]) {
                        int x = Math.max(0, Math.min(dm.widthPixels - size,
                                startScreen[0] + (int) dx));
                        int y = Math.max(0, Math.min(dm.heightPixels - size,
                                startScreen[1] + (int) dy));
                        lp.x = x;
                        lp.y = y;
                        try { wm.updateViewLayout(v, lp); } catch (Exception ignored) { }
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                    handler.removeCallbacks(longPress);
                    if (moved[0]) {
                        if (prefs != null) {
                            prefs.edit().putInt(PREF_GEAR_X, lp.x)
                                    .putInt(PREF_GEAR_Y, lp.y).apply();
                        }
                        Log.i(TAG, "gear moved to lp=(" + lp.x + "," + lp.y + ")");
                    } else {
                        manualHide = !manualHide;
                        v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
                        updateVisibility();
                        Log.i(TAG, "gear single click -> manualHide=" + manualHide);
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    handler.removeCallbacks(longPress);
                    return true;
                default:
                    return true;
            }
        });

        for (int t : topTypes) {
            lp.type = t;
            try {
                wm.addView(btn, lp);
                // 归一化窗口坐标系，确保后续拖拽与保存的可见坐标一致
                wm.updateViewLayout(btn, lp);
                settingsButton = btn;
                settingsButton.setAlpha(0f);
                Log.i(TAG, "settingsButton added top type=" + t
                        + " pos=(" + lp.x + "," + lp.y + ")");
                return;
            } catch (Exception e) {
                Log.w(TAG, "settingsButton type=" + t + " failed: " + e.getMessage());
            }
        }
        Log.e(TAG, "addSettingsButton failed: no top window type available");
    }

    private void startPlayback(Surface surface) {
        String path = VideoSource.currentPath(this);
        if (path == null || path.isEmpty()) {
            Log.w(TAG, "No video source available");
            return;
        }
        android.content.res.AssetFileDescriptor afd = null;
        try {
            stopPlayback();
            player = new MediaPlayer();
            if (BuiltinVideos.isAssetPath(path)) {
                afd = BuiltinVideos.openFd(this, path);
                if (afd == null) {
                    Log.w(TAG, "Builtin asset not found: " + path);
                    return;
                }
                player.setDataSource(afd.getFileDescriptor(),
                        afd.getStartOffset(), afd.getLength());
            } else {
                File f = new File(path);
                if (!f.isFile()) {
                    Log.w(TAG, "No local video available: " + path);
                    return;
                }
                player.setDataSource(this, Uri.fromFile(f));
            }
            if (afd != null) {
                try { afd.close(); } catch (Exception ignored) { }
                afd = null;
            }
            player.setSurface(surface);
            player.setLooping(true);
            player.setVideoScalingMode(
                    MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING);
            player.setOnPreparedListener(mp -> {
                mp.start();
                Log.i(TAG, "Playback started "
                        + mp.getVideoWidth() + "x" + mp.getVideoHeight()
                        + " path=" + path);
            });
            player.setOnErrorListener((mp, what, extra) -> {
                Log.e(TAG, "MediaPlayer error what=" + what + " extra=" + extra);
                return true;
            });
            player.prepareAsync();
        } catch (Exception e) {
            Log.e(TAG, "startPlayback failed", e);
        } finally {
            if (afd != null) {
                try { afd.close(); } catch (Exception ignored) { }
            }
        }
    }

    private void stopPlayback() {
        if (player != null) {
            try {
                player.stop();
                player.release();
            } catch (Exception ignored) { }
            player = null;
        }
    }

    private void removeOverlay() {
        stopPlayback();
        if (wm != null && added && overlayView != null) {
            try {
                wm.removeView(overlayView);
            } catch (Exception e) {
                Log.e(TAG, "removeView failed", e);
            }
            added = false;
            overlayView = null;
        }
    }

    private void removeSettingsButton() {
        if (wm != null && settingsButton != null) {
            try {
                wm.removeView(settingsButton);
            } catch (Exception ignored) { }
            settingsButton = null;
        }
    }

    private void startForegroundCompat() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(
                    CHAN_ID, "动态壁纸叠加", NotificationManager.IMPORTANCE_LOW);
            nm.createNotificationChannel(ch);
        }
        Notification n = new Notification.Builder(this, CHAN_ID)
                .setContentTitle("捷徒动画")
                .setContentText("叠加播放中 · 单击齿轮隐藏/长按设置")
                .setSmallIcon(android.R.drawable.presence_video_online)
                .setOngoing(true)
                .build();
        startForeground(NOTI_ID, n);
    }
}
