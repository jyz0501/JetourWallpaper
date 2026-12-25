package com.qianxian.MyCarTheme.online;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 通用 HTTP/JSON 在线主题提供方。
 *
 * 只要第三方平台按 README 中的 JSON 契约返回主题清单，并将 videoUrl / imageUrl
 * 指向可直接 GET 的 MP4 与图片资源，即可通过配置 endpoint 接入，无需重新编译。
 */
public class HttpOnlineThemeProvider implements OnlineThemeProvider {

    private final String endpoint;
    private final Map<String, String> headers;
    private int connectTimeoutMs = 8000;
    private int readTimeoutMs = 15000;

    public HttpOnlineThemeProvider(String endpoint) {
        this(endpoint, Collections.emptyMap());
    }

    public HttpOnlineThemeProvider(String endpoint, Map<String, String> headers) {
        this.endpoint = endpoint == null ? "" : endpoint.trim();
        this.headers = headers == null ? Collections.emptyMap() : headers;
    }

    public HttpOnlineThemeProvider withTimeouts(int connectTimeoutMs, int readTimeoutMs) {
        this.connectTimeoutMs = connectTimeoutMs;
        this.readTimeoutMs = readTimeoutMs;
        return this;
    }

    public String getEndpoint() {
        return endpoint;
    }

    @Override
    public String getName() {
        return "HTTP/JSON";
    }

    @Override
    public List<OnlineTheme> listThemes() throws Exception {
        if (endpoint.isEmpty()) throw new IllegalStateException("online endpoint is empty");
        String json = getText(endpoint);
        JSONArray arr;
        String trimmed = json.trim();
        if (trimmed.startsWith("[")) {
            arr = new JSONArray(trimmed);
        } else {
            JSONObject root = new JSONObject(trimmed);
            arr = root.optJSONArray("themes");
            if (arr == null) arr = root.optJSONArray("data");
            if (arr == null) arr = root.optJSONArray("items");
            if (arr == null) throw new IllegalStateException("themes/data/items array not found");
        }
        List<OnlineTheme> out = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            OnlineTheme t = OnlineTheme.fromJson(arr.optJSONObject(i));
            if (t != null && !t.videoUrl.isEmpty()) out.add(t);
        }
        return out;
    }

    @Override
    public void downloadVideo(OnlineTheme theme, File target, ProgressListener progress)
            throws Exception {
        download(theme.videoUrl, target, progress);
    }

    @Override
    public void downloadImage(OnlineTheme theme, File target) throws Exception {
        if (theme.imageUrl == null || theme.imageUrl.isEmpty()) return;
        download(theme.imageUrl, target, null);
    }

    private String resolve(String url) throws Exception {
        if (url == null || url.isEmpty()) throw new IllegalArgumentException("empty resource url");
        if (url.startsWith("http://") || url.startsWith("https://")) return url;
        if (endpoint.isEmpty()) throw new IllegalStateException("no base endpoint for relative url");
        return URI.create(endpoint).resolve(url).toString();
    }

    private HttpURLConnection open(String url) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(resolve(url)).openConnection();
        conn.setConnectTimeout(connectTimeoutMs);
        conn.setReadTimeout(readTimeoutMs);
        conn.setInstanceFollowRedirects(true);
        for (Map.Entry<String, String> e : headers.entrySet()) {
            if (e.getKey() != null && e.getValue() != null) {
                conn.setRequestProperty(e.getKey(), e.getValue());
            }
        }
        return conn;
    }

    private String getText(String url) throws Exception {
        HttpURLConnection conn = open(url);
        try {
            conn.setRequestMethod("GET");
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new IllegalStateException("HTTP " + code + " for " + url);
            }
            try (InputStream in = conn.getInputStream()) {
                return new String(readAll(in), StandardCharsets.UTF_8);
            }
        } finally {
            conn.disconnect();
        }
    }

    private void download(String url, File target, ProgressListener progress) throws Exception {
        HttpURLConnection conn = open(url);
        try {
            conn.setRequestMethod("GET");
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new IllegalStateException("HTTP " + code + " for " + url);
            }
            long total = conn.getContentLengthLong();
            File parent = target.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs()) {
                throw new IllegalStateException("cannot create dir: " + parent);
            }
            try (InputStream in = conn.getInputStream();
                 FileOutputStream out = new FileOutputStream(target)) {
                byte[] buf = new byte[32 * 1024];
                long done = 0;
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    done += n;
                    if (progress != null && total > 0) {
                        progress.onProgress(Math.min(1f, (float) done / total));
                    }
                }
            }
            if (target.length() == 0) {
                target.delete();
                throw new IllegalStateException("empty resource: " + url);
            }
        } finally {
            conn.disconnect();
        }
    }

    private static byte[] readAll(InputStream in) throws Exception {
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        return bos.toByteArray();
    }
}
