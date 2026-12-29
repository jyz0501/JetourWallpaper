package com.qianxian.launcherpatch.plugin;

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
import android.os.Build;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class PatchService extends Service {
    private static final String TAG = "LWPPlugin";
    private static final String LAUNCHER_PKG = "com.autolink.launcher";
    private static final String THEME_PKG = "com.qianxian.MyCarTheme";
    private static final String ASSET_PREFIX = "asset:";
    private static final String DEFAULT_CONFIG = "/sdcard/Movies/jetour_wallpaper.json";
    private static final String STATUS_PATH = "/sdcard/Movies/jetour_wallpaper_status.json";
    private static final String DEFAULT_VIDEO = "asset:builtin/snow.mp4";
    private static final String LAYER_TAG_0 = "lwp_layer_0";
    private static final String LAYER_TAG_1 = "lwp_layer_1";
    private static final int PAGE_COUNT = 5;
    private static final int ID_WALLPAPER_PAGER = 0x7f0a097a;
    private static final long RELOAD_INTERVAL_MS = 300L;
    private static final long COMMIT_FALLBACK_MS = 350L;

    private static volatile PatchService INSTANCE;
    private static volatile boolean callbacksRegistered;
    private static volatile String configPath = DEFAULT_CONFIG;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Layer[] layers = new Layer[2];
    private Layer front;
    private View pagerView;
    private Object installedPageListener;
    private List<String> pages = new ArrayList<>();
    private int activePage = 0;
    private int requestedPage = -1;
    private String requestedPath = "";
    private boolean requestedEnabled = true;
    private int requestSeq = 0;
    private boolean configEnabled = true;
    private long lastConfigMtime = -1L;
    private final Runnable reloadTask = new ReloadTask(this);

    static final class Layer {
        final int slot;
        final TextureView view;
        MediaPlayer player;
        String source = "";
        int token = -1;
        boolean committed = false;

        Layer(int slot, TextureView view) {
            this.slot = slot;
            this.view = view;
        }

        void releasePlayer() {
            if (player != null) {
                try { player.release(); } catch (Throwable ignored) { }
                player = null;
            }
            source = "";
            token = -1;
        }
    }

    static final class ReloadTask implements Runnable {
        final PatchService svc;
        ReloadTask(PatchService svc) { this.svc = svc; }
        @Override public void run() {
            try {
                svc.syncNativePage();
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
        final Layer layer;
        SurfaceListener(PatchService svc, Layer layer) {
            this.svc = svc;
            this.layer = layer;
        }
        @Override public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) {
            svc.applyCurrentPage(true);
        }
        @Override public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) { }
        @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
            layer.releasePlayer();
            return true;
        }
        @Override public void onSurfaceTextureUpdated(SurfaceTexture st) { }
    }

    static final class Prepared implements MediaPlayer.OnPreparedListener {
        final PatchService svc;
        final Layer layer;
        final int token;
        Prepared(PatchService svc, Layer layer, int token) {
            this.svc = svc;
            this.layer = layer;
            this.token = token;
        }
        @Override public void onPrepared(MediaPlayer mp) {
            if (svc.requestSeq != token || layer.token != token || layer.player != mp) {
                try { mp.release(); } catch (Throwable ignored) { }
                return;
            }
            Log.i(TAG, "PREPARED page=" + svc.activePage + " slot=" + layer.slot
                    + " path=" + layer.source
                    + " size=" + mp.getVideoWidth() + "x" + mp.getVideoHeight());
            mp.start();
            svc.waitFirstFrame(layer, token);
        }
    }

    static final class ErrorListener implements MediaPlayer.OnErrorListener {
        @Override public boolean onError(MediaPlayer mp, int what, int extra) {
            Log.e(TAG, "PLAYER_ERROR what=" + what + " extra=" + extra);
            return true;
        }
    }

    static final class FirstFrameListener implements SurfaceTexture.OnFrameAvailableListener {
        final PatchService svc;
        final Layer layer;
        final int token;
        FirstFrameListener(PatchService svc, Layer layer, int token) {
            this.svc = svc;
            this.layer = layer;
            this.token = token;
        }
        @Override public void onFrameAvailable(SurfaceTexture st) {
            try { st.setOnFrameAvailableListener(null); } catch (Throwable ignored) { }
            svc.handler.post(new CommitTask(svc, layer, token));
        }
    }

    static final class CommitTask implements Runnable {
        final PatchService svc;
        final Layer layer;
        final int token;
        CommitTask(PatchService svc, Layer layer, int token) {
            this.svc = svc;
            this.layer = layer;
            this.token = token;
        }
        @Override public void run() { svc.commitSwitch(layer, token); }
    }

    static final class PageListener implements InvocationHandler {
        final PatchService svc;
        final Object original;
        PageListener(PatchService svc, Object original) {
            this.svc = svc;
            this.original = original;
        }
        @Override public Object invoke(Object proxy, Method method, Object[] args) {
            if ("onPageSelected".equals(method.getName())
                    && args != null && args.length == 1 && args[0] instanceof Integer) {
                svc.onNativePageSelected((Integer) args[0]);
            }
            if (original != null) {
                try {
                    return method.invoke(original, args);
                } catch (Throwable t) {
                    Log.w(TAG, "forward page listener failed: " + t.getMessage());
                }
            }
            Class<?> ret = method.getReturnType();
            if (ret == boolean.class) return Boolean.FALSE;
            if (ret == int.class) return 0;
            return null;
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        INSTANCE = this;
        pages = defaultPages();
        Application app = getApplication();
        Log.i(TAG, "CREATED pid=" + android.os.Process.myPid()
                + " app=" + (app == null ? "null" : app.getPackageName()));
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
        if (!new File(STATUS_PATH).exists()) writeStatus(activePage);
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
        releaseAll();
        if (INSTANCE == this) INSTANCE = null;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    private static List<String> defaultPages() {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < PAGE_COUNT; i++) out.add(i == 0 ? DEFAULT_VIDEO : "");
        return out;
    }

    private static List<String> normalizePages(List<String> src) {
        List<String> out = defaultPages();
        if (src != null) {
            for (int i = 0; i < Math.min(PAGE_COUNT, src.size()); i++) {
                String p = src.get(i);
                out.set(i, p == null ? "" : p);
            }
        }
        return out;
    }

    private static int clampPage(int page) {
        return page < 0 || page >= PAGE_COUNT ? 0 : page;
    }

    private static Field findField(Class<?> cls, String name) {
        Class<?> c = cls;
        while (c != null) {
            try {
                return c.getDeclaredField(name);
            } catch (NoSuchFieldException ignored) {
                c = c.getSuperclass();
            }
        }
        return null;
    }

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
        pagerView = pager;
        installPageListener(pager);
        ViewGroup p = (ViewGroup) pager.getParent();
        int idx = p.indexOfChild(pager);

        for (int i = p.getChildCount() - 1; i >= 0; i--) {
            View child = p.getChildAt(i);
            if (!(child instanceof TextureView)) continue;
            Object tag = child.getTag();
            if (LAYER_TAG_0.equals(tag)) {
                if (layers[0] == null || layers[0].view != child) {
                    layers[0] = new Layer(0, (TextureView) child);
                }
            } else if (LAYER_TAG_1.equals(tag)) {
                if (layers[1] == null || layers[1].view != child) {
                    layers[1] = new Layer(1, (TextureView) child);
                }
            } else {
                p.removeViewAt(i);
            }
        }
        boolean created = false;
        for (int slot = 0; slot < 2; slot++) {
            if (layers[slot] == null) {
                TextureView v = new TextureView(activity);
                v.setOpaque(false);
                v.setTag(slot == 0 ? LAYER_TAG_0 : LAYER_TAG_1);
                layers[slot] = new Layer(slot, v);
                created = true;
            }
        }
        if (front != layers[0] && front != layers[1]) front = layers[0];
        for (int slot = 0; slot < 2; slot++) {
            Layer l = layers[slot];
            int want = idx >= 0 ? idx + 1 + slot : p.getChildCount();
            if (l.view.getParent() == null) {
                p.addView(l.view, Math.min(want, p.getChildCount()),
                        new ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT));
            } else if (p.indexOfChild(l.view) != want) {
                p.removeView(l.view);
                p.addView(l.view, Math.min(want, p.getChildCount()));
            }
            if (l != front) l.view.setVisibility(View.INVISIBLE);
            l.view.setSurfaceTextureListener(new SurfaceListener(this, l));
            ensureSurface(l);
        }
        Log.i(TAG, "ATTACHED layers=" + (created ? "created" : "reused")
                + " pagerIndex=" + idx + " childCount=" + p.getChildCount());
        activePage = readNativePage();
        lastConfigMtime = -1L;
        reloadIfChanged();
        applyCurrentPage(false);
    }

    /** 隐藏状态的 TextureView 不会自动建立 SurfaceTexture，需主动创建以支持后台预加载。 */
    private void ensureSurface(Layer layer) {
        if (layer.view.isAvailable() || Build.VERSION.SDK_INT < 26) return;
        try {
            layer.view.setSurfaceTexture(new SurfaceTexture(false));
            Log.i(TAG, "SURFACE_CREATED slot=" + layer.slot);
        } catch (Throwable t) {
            Log.w(TAG, "ensureSurface failed: " + t.getMessage());
        }
    }

    private void installPageListener(View pager) {
        try {
            Field lf = findField(pager.getClass(), "mIDragViewListener");
            if (lf == null) {
                for (Field f : pager.getClass().getDeclaredFields()) {
                    if (f.getType().getName().endsWith("IDragViewListener")) {
                        lf = f;
                        break;
                    }
                }
            }
            if (lf == null) {
                Log.w(TAG, "page listener field not found");
                return;
            }
            lf.setAccessible(true);
            final Object original = lf.get(pager);
            if (original == installedPageListener) return;
            final Class<?> listenerType = lf.getType();
            if (!listenerType.isInterface()) return;
            Object wrapped = Proxy.newProxyInstance(
                    listenerType.getClassLoader(),
                    new Class<?>[]{listenerType},
                    new PageListener(this, original));
            Method setter = null;
            try {
                setter = pager.getClass().getMethod("setIDragViewListener", listenerType);
            } catch (NoSuchMethodException ignored) { }
            if (setter != null) {
                setter.invoke(pager, wrapped);
            } else {
                lf.set(pager, wrapped);
            }
            installedPageListener = wrapped;
            Log.i(TAG, "PAGE_LISTENER installed, nativePages=" + nativePageCount());
        } catch (Throwable t) {
            Log.w(TAG, "installPageListener failed: " + t.getMessage());
        }
    }

    private int nativePageCount() {
        try {
            Field f = findField(pagerView.getClass(), "mWallpapers");
            if (f == null) {
                for (Field cand : pagerView.getClass().getDeclaredFields()) {
                    if (List.class.isAssignableFrom(cand.getType())) {
                        f = cand;
                        break;
                    }
                }
            }
            if (f != null) {
                f.setAccessible(true);
                Object val = f.get(pagerView);
                if (val instanceof List) {
                    int size = ((List<?>) val).size();
                    if (size > 0 && size <= 16) return size;
                }
            }
        } catch (Throwable ignored) { }
        return PAGE_COUNT;
    }

    private int readNativePage() {
        if (pagerView == null) return activePage;
        try {
            Method m = pagerView.getClass().getMethod("getCurrentIndex");
            Object val = m.invoke(pagerView);
            if (val instanceof Integer) return clampPage((Integer) val);
        } catch (Throwable ignored) { }
        try {
            Field f = findField(pagerView.getClass(), "mCurrentIndex");
            if (f != null) {
                f.setAccessible(true);
                return clampPage(f.getInt(pagerView));
            }
        } catch (Throwable ignored) { }
        return activePage;
    }

    private void syncNativePage() {
        if (pagerView == null) return;
        int page = readNativePage();
        if (page != activePage) onNativePageSelected(page);
    }

    private void onNativePageSelected(int page) {
        int p = clampPage(page);
        if (p == activePage) return;
        activePage = p;
        Log.i(TAG, "PAGE_SELECTED " + p);
        writeStatus(p);
        applyCurrentPage(false);
    }

    private void writeStatus(int page) {
        File target = new File(STATUS_PATH);
        File tmp = new File(STATUS_PATH + ".tmp");
        FileOutputStream out = null;
        try {
            out = new FileOutputStream(tmp, false);
            out.write(("{\"page\":" + page + "}").getBytes("UTF-8"));
            out.close();
            out = null;
            if (!tmp.renameTo(target)) {
                if (target.exists()) target.delete();
                tmp.renameTo(target);
            }
        } catch (Throwable t) {
            Log.w(TAG, "writeStatus failed: " + t.getMessage());
        } finally {
            if (out != null) {
                try { out.close(); } catch (Throwable ignored) { }
            }
        }
    }

    private void releaseAll() {
        for (int i = 0; i < 2; i++) {
            if (layers[i] != null) layers[i].releasePlayer();
        }
        front = null;
    }

    private void detachView() {
        requestSeq++;
        releaseAll();
        for (int i = 0; i < 2; i++) {
            Layer l = layers[i];
            if (l != null && l.view.getParent() instanceof ViewGroup) {
                ((ViewGroup) l.view.getParent()).removeView(l.view);
            }
            layers[i] = null;
        }
        pagerView = null;
        installedPageListener = null;
        requestedPage = -1;
        requestedPath = "";
        Log.i(TAG, "DETACHED");
    }

    private void reloadIfChanged() {
        File cfg = new File(configPath);
        long mtime = cfg.exists() ? cfg.lastModified() : 0L;
        if (mtime == lastConfigMtime) return;
        lastConfigMtime = mtime;

        configEnabled = true;
        int configuredPage = 0;
        List<String> parsed = null;
        if (cfg.exists()) {
            String json = readAll(cfg);
            try {
                JSONObject jo = new JSONObject(json);
                configEnabled = jo.optBoolean("enabled", true);
                configuredPage = clampPage(jo.optInt("page", 0));
                JSONArray arr = jo.optJSONArray("pages");
                if (arr != null) {
                    parsed = new ArrayList<>();
                    for (int i = 0; i < arr.length(); i++) parsed.add(arr.optString(i, ""));
                } else {
                    parsed = defaultPages();
                    parsed.set(0, jo.optString("videoPath", ""));
                }
            } catch (Throwable t) {
                Log.w(TAG, "parse config failed: " + t.getMessage());
                String p = extractString(json, "videoPath");
                Boolean en = extractBoolean(json, "enabled");
                if (en != null) configEnabled = en;
                parsed = defaultPages();
                if (p != null) parsed.set(0, p);
            }
        } else {
            parsed = defaultPages();
        }
        pages = normalizePages(parsed);
        if (pagerView != null) {
            activePage = readNativePage();
        } else {
            activePage = configuredPage;
        }
        Log.i(TAG, "CONFIG_LOADED enabled=" + configEnabled
                + " pages=" + pages + " activePage=" + activePage);
        applyCurrentPage(false);
    }

    private void applyCurrentPage(boolean force) {
        if (front == null) return;
        String path = (configEnabled && activePage >= 0 && activePage < pages.size())
                ? pages.get(activePage) : "";
        if (!force && activePage == requestedPage
                && path.equals(requestedPath) && configEnabled == requestedEnabled) {
            return;
        }
        requestedPage = activePage;
        requestedPath = path;
        requestedEnabled = configEnabled;

        if (path.isEmpty()) {
            cancelPending();
            front.view.setVisibility(View.INVISIBLE);
            front.releasePlayer();
            Log.i(TAG, "native wallpaper visible page=" + activePage
                    + " enabled=" + configEnabled);
            return;
        }

        if (!force) requestSeq++;
        final int token = requestSeq;
        boolean firstLoad = front.player == null;
        Layer target = firstLoad ? front : (front == layers[0] ? layers[1] : layers[0]);
        if (target.player != null) {
            try { target.player.release(); } catch (Throwable ignored) { }
            target.player = null;
        }
        target.committed = false;
        target.token = token;
        target.source = path;
        target.view.setVisibility(firstLoad ? View.VISIBLE : View.INVISIBLE);
        Log.i(TAG, "PREPARE page=" + activePage + " slot=" + target.slot
                + " first=" + firstLoad + " path=" + path
                + " exists=" + (path.startsWith(ASSET_PREFIX) ? "asset"
                : String.valueOf(new File(path).exists())));
        ensureSurface(target);
        if (target.view.isAvailable()) {
            prepareLayer(target, new Surface(target.view.getSurfaceTexture()), token);
        } else {
            Log.i(TAG, "WAIT_SURFACE slot=" + target.slot);
        }
    }

    private void cancelPending() {
        requestSeq++;
        for (int i = 0; i < 2; i++) {
            Layer l = layers[i];
            if (l != null && l != front) {
                l.releasePlayer();
                l.committed = false;
                l.view.setVisibility(View.INVISIBLE);
            }
        }
    }

    private void prepareLayer(Layer layer, Surface surface, int token) {
        FileInputStream fis = null;
        AssetFileDescriptor afd = null;
        try {
            MediaPlayer mp = new MediaPlayer();
            if (layer.source.startsWith(ASSET_PREFIX)) {
                Context themeCtx = createPackageContext(THEME_PKG,
                        Context.CONTEXT_IGNORE_SECURITY);
                String asset = layer.source.substring(ASSET_PREFIX.length());
                afd = themeCtx.getAssets().openFd(asset);
                mp.setDataSource(afd.getFileDescriptor(),
                        afd.getStartOffset(), afd.getLength());
            } else {
                File f = new File(layer.source);
                if (!f.exists()) {
                    Log.w(TAG, "source missing: " + layer.source);
                    return;
                }
                fis = new FileInputStream(f);
                mp.setDataSource(fis.getFD(), 0, f.length());
            }
            mp.setSurface(surface);
            mp.setLooping(true);
            mp.setVideoScalingMode(MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING);
            mp.setOnPreparedListener(new Prepared(this, layer, token));
            mp.setOnErrorListener(new ErrorListener());
            layer.player = mp;
            mp.prepareAsync();
        } catch (Throwable t) {
            Log.e(TAG, "prepareLayer failed: " + t, t);
        } finally {
            if (fis != null) try { fis.close(); } catch (Throwable ignored) { }
            if (afd != null) try { afd.close(); } catch (Throwable ignored) { }
        }
    }

    private void waitFirstFrame(Layer layer, int token) {
        SurfaceTexture st = layer.view.getSurfaceTexture();
        if (st != null) {
            try {
                st.setOnFrameAvailableListener(new FirstFrameListener(this, layer, token), handler);
                handler.postDelayed(new CommitTask(this, layer, token), COMMIT_FALLBACK_MS);
                return;
            } catch (Throwable ignored) { }
        }
        handler.post(new CommitTask(this, layer, token));
    }

    private void commitSwitch(Layer layer, int token) {
        if (layer.committed || token != requestSeq || layer.token != token
                || layer.player == null) {
            return;
        }
        if (front == layer) {
            layer.committed = true;
            return;
        }
        Layer old = front;
        layer.committed = true;
        layer.view.setVisibility(View.VISIBLE);
        old.view.setVisibility(View.INVISIBLE);
        old.releasePlayer();
        front = layer;
        Log.i(TAG, "SWITCHED page=" + activePage + " slot=" + layer.slot
                + " path=" + layer.source);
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
