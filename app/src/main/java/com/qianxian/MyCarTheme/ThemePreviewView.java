package com.qianxian.MyCarTheme;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.media.MediaMetadataRetriever;
import android.util.AttributeSet;
import android.view.View;

import java.io.File;
import java.util.HashMap;
import java.util.Map;

/** 主题预览背景：原样显示视频首帧缩略图，不叠加滤镜；仅样式卡片可单独绘制贴边光晕示意。 */
public class ThemePreviewView extends View {

    private static Bitmap builtinThumb;
    private static final Map<String, Bitmap> videoThumbs = new HashMap<>();

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix thumbMatrix = new Matrix();
    private Bitmap thumbnail;
    private int[] edgeColors;
    private int w, h;

    public ThemePreviewView(Context c) { super(c); }
    public ThemePreviewView(Context c, AttributeSet a) { super(c, a); }

    public void setThumbnail(Bitmap b) {
        if (thumbnail == b) return;
        thumbnail = b;
        invalidate();
    }

    /** 为样式卡片绘制静态贴边同心柔光示意，无需动画帧循环。 */
    public void setEdgeGlow(int[] cs) {
        edgeColors = cs == null || cs.length < 2 ? null : cs.clone();
        invalidate();
    }

    /** 按主题的视频源选择首帧缩略图：内置主题用资源，自建主题找同目录 thumb.jpg。 */
    public void setTheme(ThemeItem t) {
        if (t == null) return;
        setThumbnail(resolveThumbnail(getContext(), t));
    }

    private static Bitmap resolveThumbnail(Context ctx, ThemeItem t) {
        String p = t.videoPath;
        boolean asset = BuiltinVideos.isAssetPath(p);
        if (p == null || p.isEmpty() || (!asset && !new File(p).isFile())) {
            return builtinThumb(ctx);
        }
        // 内置虚拟路径没有磁盘文件与主题包 thumb.jpg，直接解码对应 asset 视频首帧
        if (!asset && t.id != null && !t.id.isEmpty()) {
            File f = new File(ThemeStore.THEMES_DIR,
                    t.id.replaceAll("[^a-zA-Z0-9_-]", "_") + File.separator + "thumb.jpg");
            if (f.isFile()) {
                try { return BitmapFactory.decodeFile(f.getAbsolutePath()); }
                catch (Throwable ignored) { }
            }
        }
        return videoThumb(ctx, p);
    }

    /** 本地视频或内置 assets 首帧缩略图，按路径缓存，避免反复解码。 */
    private static Bitmap videoThumb(Context ctx, String path) {
        if (path == null || path.isEmpty()) return null;
        Bitmap cached = videoThumbs.get(path);
        if (cached != null) return cached;
        MediaMetadataRetriever mmr = new MediaMetadataRetriever();
        AssetFileDescriptor afd = null;
        try {
            if (BuiltinVideos.isAssetPath(path)) {
                afd = BuiltinVideos.openFd(ctx, path);
                if (afd == null) return null;
                mmr.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
            } else {
                if (!new File(path).isFile()) return null;
                mmr.setDataSource(path);
            }
            long[] timesUs = {0L, 1_000_000L, 2_000_000L};
            for (long t : timesUs) {
                Bitmap b = mmr.getFrameAtTime(t, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                if (b != null) {
                    if (videoThumbs.size() > 16) videoThumbs.clear();
                    videoThumbs.put(path, b);
                    return b;
                }
            }
        } catch (Throwable ignored) { }
        finally {
            if (afd != null) {
                try { afd.close(); } catch (Throwable ignored) { }
            }
            try { mmr.release(); } catch (Throwable ignored) { }
        }
        return null;
    }

    private static Bitmap builtinThumb(Context ctx) {
        if (builtinThumb == null && ctx != null) {
            try {
                builtinThumb = BitmapFactory.decodeResource(
                        ctx.getApplicationContext().getResources(), R.drawable.builtin_theme_thumb);
            } catch (Throwable ignored) { }
        }
        return builtinThumb;
    }

    @Override
    protected void onSizeChanged(int nw, int nh, int ow, int oh) {
        super.onSizeChanged(nw, nh, ow, oh);
        w = nw;
        h = nh;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (w <= 0 || h <= 0) return;

        paint.setShader(null);
        paint.setAlpha(255);
        paint.setColor(0xFF0C0C0C);
        canvas.drawRect(0, 0, w, h, paint);

        if (thumbnail != null && thumbnail.getWidth() > 0 && thumbnail.getHeight() > 0) {
            float scale = Math.max((float) w / thumbnail.getWidth(),
                    (float) h / thumbnail.getHeight());
            float dw = thumbnail.getWidth() * scale;
            float dh = thumbnail.getHeight() * scale;
            thumbMatrix.setScale(scale, scale);
            thumbMatrix.postTranslate((w - dw) / 2f, (h - dh) / 2f);
            canvas.drawBitmap(thumbnail, thumbMatrix, paint);
        }

        if (edgeColors != null && edgeColors.length >= 2) {
            int[] stops = edgeColors.length >= 4 ? edgeColors
                    : new int[]{edgeColors[0], edgeColors[1], edgeColors[edgeColors.length - 1]};
            float glowWidth = Math.min(w, h) * 0.16f;
            float corner = 10f * getResources().getDisplayMetrics().density;
            RectF rect = new RectF();
            paint.setShader(new LinearGradient(0, 0, w, h, stops, null, Shader.TileMode.CLAMP));
            for (int i = 0; i < 8; i++) {
                float depth = glowWidth * (i + 1) / 8f;
                float inset = depth / 2f;
                float r = Math.max(corner - inset, 0f);
                rect.set(inset, inset, w - inset, h - inset);
                paint.setStrokeWidth(depth);
                paint.setAlpha(26);
                canvas.drawRoundRect(rect, r, r, paint);
            }
            paint.setAlpha(255);
        }
        paint.setShader(null);
    }
}
