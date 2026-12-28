package com.qianxian.launcherpatch;

import android.app.Activity;
import android.app.Application;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.res.AssetFileDescriptor;
import android.graphics.SurfaceTexture;
import android.media.MediaPlayer;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;

import java.io.File;
import java.io.FileInputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;

/**
 * 麦咖主题桌面壁纸插件：与 com.autolink.launcher 同 UID、同进程。
 *
 * 在桌面 ConstraintLayout 中把全屏 TextureView 插到 wallpaperPager 之后、
 * HorizontalNavLayouts(widgetList) 之前，因此：
 *   - 视频 100% 全屏铺满，无裁切、无抠洞；
 *   - 原桌面悬浮卡片及其自动滚动/拖拽始终自然位于视频之上；
 *   - 完全不改动 ALauncher.apk。
 *
 * 配置由麦咖主题写入 /sdcard/Movies/jetour_wallpaper.json，本服务按 mtime 热重载。
 */
public class PatchService extends Service {
    private static final String TAG = "LWPPlugin";
    private static final String LAUNCHER_PKG = "com.autolink.launcher";
    private static final String THEME_PKG = "com.qianxian.MyCarTheme";
    private static final String ASSET_PREFIX = "asset:";
    private static final String DEFAULT_CONFIG = "/sdcard/Movies/jetour_wallpaper.json";
    private static final String DEFAULT_VIDEO = "asset:builtin/snow.mp4";
    private static final int ID_WALLPAPER_PAGER = 0x7f0a097a;
    private static final long RELOAD_INTERVAL_MS = 600L;

    private static volatile PatchService INSTANCE;
    private static volatile boolean callbacksRegistered;
    private static volatile String configPath = DEFAULT_CONFIG;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextureView texture;
    private MediaPlayer player;
    private String currentSource = "";
    private long lastConfigMtime = -1L;
    private boolean lastEnabled = true;
    private final Runnable reloadTask = new ReloadTask(this);

    static final class ReloadTask implements Runnable {
        final PatchService svc;
        ReloadTask(PatchService svc) { this.svc = svc; }
        @Override public void run() {
            try {
                svc.reloadIfChanged();
            } catch (Throwable t) {
                Log.w(TAG, "reload task error: " + t.getMessage());
            }
            svc.handler.postDelayed(this, RELOAD_INTERVAL_MS);
        }
    }

    static final class Lifecycle implements Application.ActivityLifecycleCallbacks {
        @Override public void onActivityCreated(Activity a, Bundle b) { attachIfLauncher(a); }
        @Override public void onActivityStarted(Activity a) { attachIfLauncher(a); }
        @Override public void onActivityResumed(Activity a) { attachIfLauncher(a); }
        @Override public void onActivityPaused(Activity a) { }
        @Override public void onActivityStopped(Activity a) { }
        @Override public void onActivitySaveInstanceState(Activity a, Bundle b) { }
        @Override public void onActivityDestroyed(Activity a) { }
        private void attachIfLauncher(Activity a) {
            PatchService s = INSTANCE;
            if (s != null && LAUNCHER_PKG.equals(a.getPackageName())) {
                s.attach(a);
            }
        }
    }

    static final class SurfaceListener implements TextureView.SurfaceTextureListener {
        final PatchService svc;
        SurfaceListener(PatchService svc) { this.svc = svc; }
        @Override public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) {
            svc.openPlayer(new Surface(st));
        }
        @Override public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) { }
        @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
            svc.releasePlayer();
            return true;
        }
        @Override public void onSurfaceTextureUpdated(SurfaceTexture st) { }
    }

    static final class Prepared implements MediaPlayer.OnPreparedListener {
        final PatchService svc;
        Prepared(PatchService svc) { this.svc = svc; }
        @Override public void onPrepared(MediaPlayer mp) {
            Log.i(TAG, "PREPARED path=" + svc.currentSource
                    + " size=" + mp.getVideoWidth() + "x" + mp.getVideoHeight());
            mp.start();
        }
    }

    static final class ErrorListener implements MediaPlayer.OnErrorListener {
        @Override public boolean onError(MediaPlayer mp, int what, int extra) {
            Log.e(TAG, "PLAYER_ERROR what=" + what + " extra=" + extra);
            return true;
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        INSTANCE = this;
        Application app = getApplication();
        Log.i(TAG, "CREATED pid=" + android.os.Process.myPid()
                + " app=" + (app == null ? "null" : app.getPackageName()));
        // 共享进程中 Application 归属可能为插件本身，只要进程名为 com.autolink.launcher 即正常工作
        if (app == null || !LAUNCHER_PKG.equals(app.getPackageName())) {
            Log.w(TAG, "process owner is " + (app == null ? "null" : app.getPackageName())
                    + "; locating launcher activity via ActivityThread");
        }
        if (app != null && !callbacksRegistered) {
            app.registerActivityLifecycleCallbacks(new Lifecycle());
            callbacksRegistered = true;
        }
        attachRunningActivities();
        lastConfigMtime = -1L;
        reloadIfChanged();
        handler.postDelayed(reloadTask, RELOAD_INTERVAL_MS);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        INSTANCE = this;
        if (intent != null) {
            if (intent.getBooleanExtra("detach", false)) {
                detachView();
                return START_NOT_STICKY;
            }
            String cfg = intent.getStringExtra("config");
            if (cfg != null && !cfg.isEmpty()) configPath = cfg;
        }
        attachRunningActivities();
        lastConfigMtime = -1L;
        reloadIfChanged();
        handler.removeCallbacks(reloadTask);
        handler.postDelayed(reloadTask, RELOAD_INTERVAL_MS);
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(reloadTask);
        releasePlayer();
        if (INSTANCE == this) INSTANCE = null;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    private void attachRunningActivities() {
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Method m = at.getDeclaredMethod("currentActivityThread");
            m.setAccessible(true);
            Object thread = m.invoke(null);
            Field f = at.getDeclaredField("mActivities");
            f.setAccessible(true);
            Object map = f.get(thread);
            if (map instanceof Map) {
                for (Object val : ((Map<?, ?>) map).values()) {
                    if (val == null) continue;
                    Field af = val.getClass().getDeclaredField("activity");
                    af.setAccessible(true);
                    Object act = af.get(val);
                    if (act instanceof Activity
                            && LAUNCHER_PKG.equals(((Activity) act).getPackageName())) {
                        attach((Activity) act);
                    }
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "attachRunningActivities: " + t.getMessage());
        }
    }

    private void attach(Activity activity) {
        View pager = activity.findViewById(ID_WALLPAPER_PAGER);
        if (pager == null) {
            int id = activity.getResources().getIdentifier("wallpaper_pager", "id", LAUNCHER_PKG);
            if (id != 0) pager = activity.findViewById(id);
        }
        if (pager == null || !(pager.getParent() instanceof ViewGroup)) return;
        ViewGroup p = (ViewGroup) pager.getParent();
        int idx = p.indexOfChild(pager);
        // 复用同一父容器中已存在的 TextureView，并清理重复实例（重启/热升级场景）
        TextureView existing = null;
        for (int i = p.getChildCount() - 1; i >= 0; i--) {
            if (p.getChildAt(i) instanceof TextureView) {
                if (existing == null) {
                    existing = (TextureView) p.getChildAt(i);
                } else {
                    p.removeViewAt(i);
                }
            }
        }
        if (existing != null) {
            texture = existing;
            if (idx >= 0 && p.indexOfChild(texture) != idx + 1) {
                p.removeView(texture);
                p.addView(texture, Math.min(idx + 1, p.getChildCount()));
            }
            if (texture.getSurfaceTexture() == null) {
                texture.setSurfaceTextureListener(new SurfaceListener(this));
            }
            Log.i(TAG, "REUSED index=" + p.indexOfChild(texture) + " pagerIndex=" + idx);
            lastConfigMtime = -1L;
            reloadIfChanged();
            return;
        }

        texture = new TextureView(activity);
        texture.setOpaque(false);
        ViewGroup.LayoutParams lp = new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        p.addView(texture, idx >= 0 ? idx + 1 : p.getChildCount(), lp);
        texture.setSurfaceTextureListener(new SurfaceListener(this));
        Log.i(TAG, "ATTACHED parent=" + p.getClass().getSimpleName()
                + " index=" + p.indexOfChild(texture) + " pagerIndex=" + p.indexOfChild(pager)
                + " childCount=" + p.getChildCount());
        lastConfigMtime = -1L;
        reloadIfChanged();
    }

    private void detachView() {
        releasePlayer();
        if (texture != null && texture.getParent() instanceof ViewGroup) {
            ((ViewGroup) texture.getParent()).removeView(texture);
            Log.i(TAG, "DETACHED");
        }
        texture = null;
    }

    private void reloadIfChanged() {
        File cfg = new File(configPath);
        long mtime = cfg.exists() ? cfg.lastModified() : 0L;
        if (mtime == lastConfigMtime) return;
        lastConfigMtime = mtime;

        String path = DEFAULT_VIDEO;
        boolean enabled = true;
        if (cfg.exists()) {
            String json = readAll(cfg);
            String p = extractString(json, "videoPath");
            if (p != null && !p.isEmpty()) path = p;
            Boolean en = extractBoolean(json, "enabled");
            if (en != null) enabled = en.booleanValue();
        }
        lastEnabled = enabled;
        if (!enabled) {
            releasePlayer();
            if (texture != null) texture.setVisibility(View.INVISIBLE);
            Log.i(TAG, "disabled by config");
            return;
        }
        if (texture != null) texture.setVisibility(View.VISIBLE);
        if (path.equals(currentSource) && player != null) return;
        currentSource = path;
        Log.i(TAG, "SOURCE " + path + " exists="
                + (path.startsWith(ASSET_PREFIX) ? "asset" : String.valueOf(new File(path).exists())));
        if (texture != null && texture.isAvailable()) {
            openPlayer(new Surface(texture.getSurfaceTexture()));
        }
    }

    private void openPlayer(Surface surface) {
        releasePlayer();
        FileInputStream fis = null;
        AssetFileDescriptor afd = null;
        try {
            player = new MediaPlayer();
            if (currentSource.startsWith(ASSET_PREFIX)) {
                Context themeCtx = createPackageContext(THEME_PKG,
                        Context.CONTEXT_IGNORE_SECURITY);
                String asset = currentSource.substring(ASSET_PREFIX.length());
                afd = themeCtx.getAssets().openFd(asset);
                player.setDataSource(afd.getFileDescriptor(),
                        afd.getStartOffset(), afd.getLength());
            } else {
                File f = new File(currentSource);
                if (!f.exists()) {
                    Log.w(TAG, "source missing: " + currentSource);
                    return;
                }
                fis = new FileInputStream(f);
                player.setDataSource(fis.getFD(), 0, f.length());
            }
            player.setSurface(surface);
            player.setLooping(true);
            player.setVideoScalingMode(MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING);
            player.setOnPreparedListener(new Prepared(this));
            player.setOnErrorListener(new ErrorListener());
            player.prepareAsync();
        } catch (Throwable t) {
            Log.e(TAG, "openPlayer failed: " + t, t);
        } finally {
            if (fis != null) try { fis.close(); } catch (Throwable ignored) { }
            if (afd != null) try { afd.close(); } catch (Throwable ignored) { }
        }
    }

    private void releasePlayer() {
        if (player != null) {
            try { player.release(); } catch (Throwable ignored) { }
            player = null;
        }
    }

    private static String readAll(File f) {
        try {
            FileInputStream fis = new FileInputStream(f);
            byte[] buf = new byte[(int) f.length()];
            int off = 0;
            while (off < buf.length) {
                int n = fis.read(buf, off, buf.length - off);
                if (n <= 0) break;
                off += n;
            }
            fis.close();
            return new String(buf, 0, off, "UTF-8");
        } catch (Throwable t) {
            return "";
        }
    }

    private static int valueStart(String json, String key) {
        if (json == null) return -1;
        String k = "\"" + key + "\"";
        int i = json.indexOf(k);
        if (i < 0) return -1;
        int c = json.indexOf(':', i + k.length());
        if (c < 0) return -1;
        int s = c + 1;
        while (s < json.length() && Character.isWhitespace(json.charAt(s))) s++;
        return s;
    }

    private static String extractString(String json, String key) {
        int s = valueStart(json, key);
        if (s < 0 || s >= json.length() || json.charAt(s) != '"') return null;
        StringBuilder sb = new StringBuilder();
        for (int i = s + 1; i < json.length(); i++) {
            char ch = json.charAt(i);
            if (ch == '\\' && i + 1 < json.length()) {
                char nx = json.charAt(++i);
                if (nx == '/') sb.append('/');
                else if (nx == '"') sb.append('"');
                else if (nx == '\\') sb.append('\\');
                else sb.append(nx);
                continue;
            }
            if (ch == '"') break;
            sb.append(ch);
        }
        return sb.toString();
    }

    private static Boolean extractBoolean(String json, String key) {
        int s = valueStart(json, key);
        if (s < 0) return null;
        int e = s;
        while (e < json.length() && json.charAt(e) != ',' && json.charAt(e) != '}'
                && !Character.isWhitespace(json.charAt(e))) e++;
        String v = json.substring(s, e).trim();
        if ("true".equalsIgnoreCase(v)) return Boolean.TRUE;
        if ("false".equalsIgnoreCase(v)) return Boolean.FALSE;
        return null;
    }
}
