package com.qianxian.MyCarTheme.online;

import android.os.Handler;
import android.os.Looper;

import com.qianxian.MyCarTheme.ThemeItem;
import com.qianxian.MyCarTheme.ThemeStore;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

public final class OnlineThemeManager {

    public static final String CONFIG_PATH = "/sdcard/Movies/mycartheme_online.json";

    private static final OnlineThemeManager INSTANCE = new OnlineThemeManager();
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile OnlineThemeProvider customProvider;
    private Config config = new Config();

    private OnlineThemeManager() {
        config = loadConfig();
    }

    public static OnlineThemeManager get() {
        return INSTANCE;
    }

    public void registerProvider(OnlineThemeProvider provider) {
        customProvider = provider;
    }

    public OnlineThemeProvider getProvider() {
        if (customProvider != null) return customProvider;
        if (!config.enabled || config.endpoint.isEmpty()) return null;
        return new HttpOnlineThemeProvider(config.endpoint, config.headers);
    }

    public Config getConfig() {
        return config;
    }

    public void saveConfig(Config cfg) {
        config = cfg == null ? new Config() : cfg;
        try {
            File f = new File(CONFIG_PATH);
            File parent = f.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();
            try (FileOutputStream fos = new FileOutputStream(f)) {
                fos.write(config.toJson().toString().getBytes(StandardCharsets.UTF_8));
            }
        } catch (Throwable ignored) { }
    }

    public static Config loadConfig() {
        try {
            File f = new File(CONFIG_PATH);
            if (!f.isFile()) return new Config();
            String json = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            return Config.fromJson(new JSONObject(json));
        } catch (Throwable ignored) {
            return new Config();
        }
    }

    public void refreshAsync(Consumer<RefreshResult> callback) {
        executor.execute(() -> {
            RefreshResult res = new RefreshResult();
            OnlineThemeProvider p = getProvider();
            res.providerName = p == null ? "未配置" : p.getName();
            if (p == null) {
                res.ok = false;
                res.error = "未配置在线接口：请设置 /sdcard/Movies/mycartheme_online.json 或注册 Provider";
            } else {
                try {
                    res.themes = p.listThemes();
                    res.ok = true;
                } catch (Throwable e) {
                    res.ok = false;
                    res.error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                }
            }
            if (callback != null) main.post(() -> callback.accept(res));
        });
    }

    public void downloadAsync(OnlineTheme theme, Consumer<ThemeItem> onDone,
                              Consumer<String> onError) {
        executor.execute(() -> {
            try {
                OnlineThemeProvider p = getProvider();
                if (p == null) throw new IllegalStateException("online provider unavailable");
                ThemeItem item = downloadNow(p, theme);
                if (onDone != null) main.post(() -> onDone.accept(item));
            } catch (Throwable e) {
                String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                if (onError != null) main.post(() -> onError.accept(msg));
            }
        });
    }

    public ThemeItem downloadNow(OnlineThemeProvider provider, OnlineTheme theme) throws Exception {
        File dir = new File(config.cacheDir, theme.safeId());
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IllegalStateException("cannot create cache dir: " + dir);
        }
        File video = new File(dir, "video.mp4");
        File thumb = new File(dir, "thumb.jpg");
        provider.downloadVideo(theme, video, null);
        try {
            provider.downloadImage(theme, thumb);
        } catch (Throwable ignored) {
        }
        ThemeItem item = theme.toThemeItem(video.getAbsolutePath());
        ThemeStore.saveMine(item);
        return item;
    }

    public static final class RefreshResult {
        public boolean ok;
        public String providerName;
        public String error;
        public List<OnlineTheme> themes;
    }

    public static final class Config {
        public boolean enabled = true;
        public String endpoint = "";
        public String cacheDir = ThemeStore.THEMES_DIR;
        public Map<String, String> headers = new HashMap<>();

        public static Config fromJson(JSONObject jo) {
            Config c = new Config();
            if (jo == null) return c;
            c.enabled = jo.optBoolean("enabled", true);
            c.endpoint = jo.optString("endpoint", "");
            c.cacheDir = jo.optString("cacheDir", ThemeStore.THEMES_DIR);
            JSONObject h = jo.optJSONObject("headers");
            if (h != null) {
                c.headers = new HashMap<>();
                java.util.Iterator<String> it = h.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    c.headers.put(k, h.optString(k, ""));
                }
            }
            return c;
        }

        public JSONObject toJson() {
            JSONObject jo = new JSONObject();
            try {
                jo.put("enabled", enabled);
                jo.put("endpoint", endpoint == null ? "" : endpoint);
                jo.put("cacheDir", cacheDir == null ? ThemeStore.THEMES_DIR : cacheDir);
                jo.put("headers", new JSONObject(headers));
            } catch (Throwable ignored) { }
            return jo;
        }
    }
}
