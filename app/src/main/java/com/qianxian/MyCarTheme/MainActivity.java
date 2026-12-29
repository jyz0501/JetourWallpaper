package com.qianxian.MyCarTheme;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.BitmapFactory;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.preference.PreferenceManager;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.slider.Slider;
import com.qianxian.MyCarTheme.online.OnlineTheme;
import com.qianxian.MyCarTheme.online.OnlineThemeManager;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

public class MainActivity extends AppCompatActivity {

    private static final int PAGE_GALLERY = 0;
    private static final int PAGE_CATALOG = 1;
    private static final int PAGE_WORKBENCH = 2;
    private static final int PAGE_MINE = 3;
    private static final int PAGE_ONLINE = 4;

    private static final String PREF_FLOW_ENABLED = "flow_enabled";
    private static final String PREF_FLOW_WIDTH = "flow_width_dp";
    private static final String PREF_FLOW_SENSITIVITY = "flow_sensitivity";
    private static final String PREF_FLOW_STYLE = "flow_style";
    private static final String PREF_SHIMMER_ENABLED = "flow_shimmer_enabled";
    private static final String PREF_SHIMMER_MIGRATED = "flow_shimmer_extracted_migrated";
    private static final String PREF_MUSIC_RHYTHM_ENABLED = "flow_music_rhythm_enabled";
    private static final String PREF_MUSIC_RHYTHM_MIGRATED = "flow_music_rhythm_extracted_migrated";
    private static final String PREF_FLOW_BRIGHTNESS = "flow_brightness_pct";
    private static final String PREF_FLOW_SPEED = "flow_speed_pct";
    private static final String PREF_VIDEO_ENABLED = "video_enabled";
    private static final String PREF_AUTO_BG_EFFECTS = "auto_bg_effects";

    private static final int REQ_AUDIO_PERM = 1001;

    private static final String[] STYLE_GROUP_NAMES = { "音乐可视化类", "流光边框类" };
    private static final String[][] STYLE_GROUP_LABELS = {
            { "频谱柱", "环形频谱", "波形示波", "粒子律动" },
            { "单色呼吸", "多色呼吸", "Siri 流光" }
    };
    private static final int[][] STYLE_GROUP_VALUES = {
            { AudioVisualizerView.STYLE_VIS_SPECTRUM, AudioVisualizerView.STYLE_VIS_RADIAL,
                    AudioVisualizerView.STYLE_VIS_WAVE, AudioVisualizerView.STYLE_VIS_PARTICLES },
            { AudioVisualizerView.STYLE_SINGLE_BREATH, AudioVisualizerView.STYLE_MULTI_BREATH,
                    AudioVisualizerView.STYLE_SIRI_GLOW }
    };
    private static final String[] GALLERY_CAT_LABELS = {
            "全屏主题", "视频", "流光", "扫光", "我的主题"
    };

    private SharedPreferences prefs;
    private float density;
    private AudioAnalyzer analyzer;
    private Runnable pendingAudioStart;
    private final List<AudioVisualizerView> visualizers = new ArrayList<>();

    private FrameLayout pageContainer;
    private final Map<Integer, MaterialButton> railButtons = new HashMap<>();
    private final View[] pages = new View[5];
    private int currentPage = PAGE_GALLERY;
    private String currentCategory = ThemeStore.CATEGORY_ALL;

    private boolean videoEnabled = true;
    private boolean flowEnabled = true;
    private boolean autoBgEffects = true;
    private ThemeItem applied;
    private ThemeItem draft;
    private List<VideoSource.Item> videoItems = new ArrayList<>();
    private String chosenVideoPath = "";
    private boolean syncingWorkbench = false;

    private ThemePreviewView galleryBg;
    private AudioVisualizerView galleryGlow;
    private TextView galleryCounter;
    private TextView galleryTitle;
    private TextView galleryDesc;
    private LinearLayout galleryBadges;
    private TextView galleryDetail;
    private MaterialButton galleryApply;
    private LinearLayout galleryDots;
    private List<ThemeItem> galleryItems = new ArrayList<>();
    private int galleryIndex = 0;

    private RecyclerView catalogList;
    private ThemePreviewView catalogPreview;
    private AudioVisualizerView catalogGlow;
    private TextView catalogTitle;
    private TextView catalogSub;
    private TextView catalogPreviewName;
    private TextView catalogPreviewDesc;
    private List<ThemeItem> catalogItems = new ArrayList<>();
    private ThemeItem catalogSelected;
    private final CatalogAdapter catalogAdapter = new CatalogAdapter();

    private ScrollView wbScroll;
    private MaterialButton wbBrowse;
    private RecyclerView wbVideoList;
    private RecyclerView wbStyleList;
    private final WorkbenchVideoAdapter wbVideoAdapter = new WorkbenchVideoAdapter();
    private LinearLayout wbStyleGroups;
    private final List<View> styleCards = new ArrayList<>();
    private final List<Integer> styleCardValues = new ArrayList<>();
    private MaterialSwitch wbShimmer;
    private MaterialSwitch wbMusicRhythm;
    private MaterialSwitch wbFlowEnabled;
    private MaterialSwitch wbVideoEnabled;
    private Slider wbWidth;
    private Slider wbSpeed;
    private Slider wbSens;
    private Slider wbBright;
    private TextView wbWidthVal;
    private TextView wbSpeedVal;
    private TextView wbSensVal;
    private TextView wbBrightVal;
    private ThemePreviewView wbPreview;
    private AudioVisualizerView wbGlow;

    private RecyclerView mineGrid;
    private ThemePreviewView mineCurrentPreview;
    private TextView mineCurrentName;
    private TextView mineCurrentInfo;
    private MaterialSwitch mineAutoBg;
    private List<ThemeItem> mineItems = new ArrayList<>();
    private final MineAdapter mineAdapter = new MineAdapter();

    private RecyclerView onlineList;
    private TextView onlineStatus;
    private List<OnlineTheme> onlineItems = new ArrayList<>();
    private final OnlineAdapter onlineAdapter = new OnlineAdapter();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WallpaperConfig.bind(this);
        WallpaperConfig.ensureLauncherPlugin(this);

        getWindow().setFlags(
                WindowManager.LayoutParams.FLAG_FULLSCREEN
                        | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                WindowManager.LayoutParams.FLAG_FULLSCREEN
                        | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        setContentView(R.layout.activity_main);

        prefs = PreferenceManager.getDefaultSharedPreferences(this);
        density = getResources().getDisplayMetrics().density;
        runMigrations();

        flowEnabled = prefs.getBoolean(PREF_FLOW_ENABLED, true);
        autoBgEffects = prefs.getBoolean(PREF_AUTO_BG_EFFECTS, true);
        boolean cfgExists = new File(WallpaperConfig.CONFIG_PATH).exists();
        WallpaperConfig.State cfg = WallpaperConfig.read();
        videoEnabled = prefs.getBoolean(PREF_VIDEO_ENABLED, true);
        chosenVideoPath = cfgExists
                ? WallpaperConfig.fromConfigPath(
                        cfg.pagePath(WallpaperConfig.readActivePage()), this)
                : VideoSource.currentPath(this);
        VideoSource.setCurrent(this, chosenVideoPath);
        videoItems = VideoSource.list(this);
        ensureVideoItem(chosenVideoPath);

        applied = ThemeStore.current(this);
        draft = applied.copy();
        draft.id = "";
        draft.name = "我的混搭";
        draft.applied = false;

        if (!cfgExists) {
            List<String> defaults = new ArrayList<>();
            for (int i = 0; i < WallpaperConfig.PAGE_COUNT; i++) {
                defaults.add(i == WallpaperConfig.DEFAULT_PAGE
                        ? WallpaperConfig.toConfigPath(chosenVideoPath) : "");
            }
            WallpaperConfig.writePages(videoEnabled, defaults, WallpaperConfig.DEFAULT_PAGE);
        }

        initShell();
        initGallery();
        initCatalog();
        initWorkbench();
        initMine();
        initOnline();
        navigate(PAGE_GALLERY, ThemeStore.CATEGORY_ALL);

        analyzer = AudioAnalyzer.get();
        analyzer.setListener(frame -> {
            for (AudioVisualizerView v : visualizers) {
                v.onFrame(frame);
            }
        });
        ensurePermissionsThen(() -> analyzer.start(this));
    }

    private void pauseDesktopEffects() {
        stopService(new Intent(this, OverlayService.class));
        WallpaperConfig.setEnabled(false);
    }

    private void resumeDesktopEffects() {
        WallpaperConfig.State cfg = WallpaperConfig.read();
        if (videoEnabled && !cfg.enabled) {
            WallpaperConfig.setEnabled(true);
        }
        if (flowEnabled) startService(new Intent(this, OverlayService.class));
    }

    private void runMigrations() {
        int flowStyle = prefs.getInt(PREF_FLOW_STYLE, AudioVisualizerView.STYLE_DEFAULT);
        int widthDp = prefs.getInt(PREF_FLOW_WIDTH, 12);
        boolean shimmerEnabled = prefs.getBoolean(PREF_SHIMMER_ENABLED, true);
        boolean musicRhythmEnabled = prefs.getBoolean(PREF_MUSIC_RHYTHM_ENABLED, false);
        if (!prefs.contains("flow_style_default_migrated")) {
            flowStyle = AudioVisualizerView.STYLE_DEFAULT;
            prefs.edit().putInt(PREF_FLOW_STYLE, flowStyle)
                    .putBoolean("flow_style_default_migrated", true).apply();
        }
        if (!prefs.contains("edge_glow_width_migrated")) {
            widthDp = 12;
            prefs.edit().putInt(PREF_FLOW_WIDTH, widthDp)
                    .putBoolean("edge_glow_width_migrated", true).apply();
        }
        if (!prefs.contains(PREF_SHIMMER_MIGRATED)) {
            if (flowStyle == AudioVisualizerView.STYLE_SHIMMER) {
                flowStyle = AudioVisualizerView.STYLE_FLOWING;
                shimmerEnabled = true;
            }
            prefs.edit().putInt(PREF_FLOW_STYLE, flowStyle)
                    .putBoolean(PREF_SHIMMER_ENABLED, shimmerEnabled)
                    .putBoolean(PREF_SHIMMER_MIGRATED, true).apply();
        }
        if (!prefs.contains(PREF_MUSIC_RHYTHM_MIGRATED)) {
            if (flowStyle == AudioVisualizerView.STYLE_SPECTRUM) {
                flowStyle = AudioVisualizerView.STYLE_FLOWING;
                musicRhythmEnabled = true;
            }
            prefs.edit().putInt(PREF_FLOW_STYLE, flowStyle)
                    .putBoolean(PREF_MUSIC_RHYTHM_ENABLED, musicRhythmEnabled)
                    .putBoolean(PREF_MUSIC_RHYTHM_MIGRATED, true).apply();
        }
        if (!prefs.contains("flow_shimmer_default_on_migrated")) {
            shimmerEnabled = true;
            prefs.edit().putBoolean(PREF_SHIMMER_ENABLED, true)
                    .putBoolean("flow_shimmer_default_on_migrated", true).apply();
        }
        if (!prefs.contains("flow_three_styles_migrated")) {
            prefs.edit().putInt(PREF_FLOW_STYLE,
                            AudioVisualizerView.normalizeStyle(flowStyle))
                    .putBoolean("flow_three_styles_migrated", true).apply();
        }
    }


    private void initShell() {
        pageContainer = findViewById(R.id.pageContainer);
        try {
            android.content.pm.PackageInfo pi =
                    getPackageManager().getPackageInfo(getPackageName(), 0);
            ((TextView) findViewById(R.id.railVersion)).setText("v" + pi.versionName);
        } catch (Exception ignored) { }

        int[] ids = {
                R.id.navGallery, R.id.navMine, R.id.navCatalog, R.id.navOnline, R.id.navWorkbench
        };
        for (int id : ids) {
            railButtons.put(id, findViewById(id));
        }
        railButtons.get(R.id.navGallery).setOnClickListener(
                v -> navigate(PAGE_GALLERY, ThemeStore.CATEGORY_ALL));
        railButtons.get(R.id.navMine).setOnClickListener(
                v -> navigate(PAGE_MINE, ThemeStore.CATEGORY_ALL));
        railButtons.get(R.id.navCatalog).setOnClickListener(
                v -> navigate(PAGE_CATALOG, ThemeStore.CATEGORY_MINE));
        railButtons.get(R.id.navWorkbench).setOnClickListener(
                v -> navigate(PAGE_WORKBENCH, currentCategory));
        railButtons.get(R.id.navOnline).setOnClickListener(
                v -> navigate(PAGE_ONLINE, currentCategory));
    }

    private View inflatePage(int layoutRes) {
        View page = LayoutInflater.from(this).inflate(layoutRes, pageContainer, false);
        page.setVisibility(View.GONE);
        pageContainer.addView(page, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return page;
    }

    private void navigate(int page, String category) {
        currentPage = page;
        currentCategory = category == null ? ThemeStore.CATEGORY_ALL : category;
        for (int i = 0; i < pages.length; i++) {
            if (pages[i] != null) pages[i].setVisibility(i == page ? View.VISIBLE : View.GONE);
        }
        int navId = navIdFor(currentPage, currentCategory);
        for (Map.Entry<Integer, MaterialButton> e : railButtons.entrySet()) {
            styleChip(e.getValue(), e.getKey() == navId);
        }
        if (page == PAGE_GALLERY) {
            refreshGallery();
        } else if (page == PAGE_CATALOG) {
            refreshCatalog();
        } else if (page == PAGE_WORKBENCH) {
            syncWorkbenchControls();
            updateWorkbenchPreview();
            if (wbScroll != null) wbScroll.scrollTo(0, 0);
        } else if (page == PAGE_MINE) {
            refreshMine();
        } else if (page == PAGE_ONLINE) {
            refreshOnline();
        }
    }

    private static int navIdFor(int page, String category) {
        if (page == PAGE_ONLINE) return R.id.navOnline;
        if (page == PAGE_CATALOG) return R.id.navCatalog;
        if (page == PAGE_WORKBENCH) return R.id.navWorkbench;
        if (page == PAGE_MINE) return R.id.navMine;
        return R.id.navGallery;
    }

    private static String categoryName(String category) {
        for (int i = 0; i < ThemeStore.CATEGORIES.length; i++) {
            if (ThemeStore.CATEGORIES[i].equals(category)) {
                return GALLERY_CAT_LABELS[i].replace("全屏主题", "推荐主题");
            }
        }
        return "推荐主题";
    }


    private void initGallery() {
        pages[PAGE_GALLERY] = inflatePage(R.layout.page_gallery);
        galleryBg = findViewById(R.id.galleryBg);
        galleryGlow = findViewById(R.id.galleryGlow);
        galleryCounter = findViewById(R.id.galleryCounter);
        galleryTitle = findViewById(R.id.galleryTitle);
        galleryDesc = findViewById(R.id.galleryDesc);
        galleryBadges = findViewById(R.id.galleryBadges);
        galleryDetail = findViewById(R.id.galleryDetail);
        galleryApply = findViewById(R.id.galleryApply);
        galleryDots = findViewById(R.id.galleryDots);
        registerVisualizer(galleryGlow);

        findViewById(R.id.galleryPrev).setOnClickListener(v -> stepGallery(-1));
        findViewById(R.id.galleryNext).setOnClickListener(v -> stepGallery(1));
        galleryApply.setOnClickListener(v -> {
            ThemeItem t = currentGalleryItem();
            if (t != null) applyTheme(t);
        });
        findViewById(R.id.galleryTune).setOnClickListener(v -> {
            ThemeItem t = currentGalleryItem();
            if (t == null) return;
            draft = t.copy();
            draft.applied = false;
            navigate(PAGE_WORKBENCH, currentCategory);
        });

        ((SwipeGalleryLayout) pages[PAGE_GALLERY]).setSwipeCallbacks(
                () -> {
                    if (currentPage == PAGE_GALLERY) stepGallery(1);
                },
                () -> {
                    if (currentPage == PAGE_GALLERY) stepGallery(-1);
                });
    }

    private ThemeItem currentGalleryItem() {
        return galleryIndex >= 0 && galleryIndex < galleryItems.size()
                ? galleryItems.get(galleryIndex) : null;
    }

    private void stepGallery(int delta) {
        if (galleryItems.isEmpty()) return;
        galleryIndex = (galleryIndex + delta + galleryItems.size()) % galleryItems.size();
        renderGallery();
    }

    private void refreshGallery() {
        galleryItems = ThemeStore.byCategory(this, currentCategory);
        if (galleryItems.isEmpty()) galleryItems = ThemeStore.builtin(this);
        if (galleryIndex >= galleryItems.size()) galleryIndex = 0;
        renderGallery();
    }

    private void renderGallery() {
        ThemeItem t = currentGalleryItem();
        if (t == null) return;
        galleryBg.setTheme(t);
        configureVisualizer(galleryGlow, t);
        galleryCounter.setText(pad2(galleryIndex + 1) + " / " + pad2(galleryItems.size())
                + " · " + categoryName(currentCategory));
        galleryTitle.setText(t.name);
        galleryDesc.setText(t.desc);

        galleryBadges.removeAllViews();
        addBadge(galleryBadges, isApplied(t) ? "当前生效" : (t.builtin ? "内置" : "自建"), true);
        addBadge(galleryBadges, "视频 + 流光", false);
        addBadge(galleryBadges, "向内 " + t.widthDp + "dp", false);
        if (t.shimmerEnabled) addBadge(galleryBadges, "叠加扫光", true);
        if (t.musicRhythmEnabled) addBadge(galleryBadges, "音乐律动", true);

        StringBuilder sb = new StringBuilder();
        sb.append("视频：").append(videoLabel(t.videoPath)).append("\n");
        sb.append("样式：").append(styleName(t.style))
                .append(" · 速度 ").append(formatSpeed(t.speedPct))
                .append(" · 灵敏度 ").append(t.sensPct).append("%")
                .append(" · 亮度 ").append(t.brightPct).append("%");
        galleryDetail.setText(sb.toString());
        galleryApply.setText(isApplied(t) ? "已应用 · 重新应用" : "应用此主题");

        galleryDots.removeAllViews();
        int dot = (int) (8 * density);
        int activeDot = (int) (28 * density);
        int dotGap = (int) (8 * density);
        for (int i = 0; i < galleryItems.size(); i++) {
            View v = new View(this);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    i == galleryIndex ? activeDot : dot, dot);
            lp.gravity = android.view.Gravity.CENTER_VERTICAL;
            if (i > 0) lp.setMarginStart(dotGap);
            v.setBackgroundColor(i == galleryIndex ? 0xFFE4E8F0 : 0x59FFFFFF);
            galleryDots.addView(v, lp);
        }
    }


    private void initCatalog() {
        pages[PAGE_CATALOG] = inflatePage(R.layout.page_catalog);
        catalogList = findViewById(R.id.catalogList);
        catalogPreview = findViewById(R.id.catalogPreview);
        catalogGlow = findViewById(R.id.catalogGlow);
        catalogTitle = findViewById(R.id.catalogTitle);
        catalogSub = findViewById(R.id.catalogSub);
        catalogPreviewName = findViewById(R.id.catalogPreviewName);
        catalogPreviewDesc = findViewById(R.id.catalogPreviewDesc);
        registerVisualizer(catalogGlow);

        catalogList.setLayoutManager(new LinearLayoutManager(this));
        int vGap = (int) (10 * density);
        catalogList.addItemDecoration(new RecyclerView.ItemDecoration() {
            @Override
            public void getItemOffsets(Rect outRect, View view, RecyclerView parent,
                                       RecyclerView.State state) {
                outRect.set(0, vGap, 0, vGap);
            }
        });
        catalogList.setAdapter(catalogAdapter);
        findViewById(R.id.catalogToGallery).setOnClickListener(v ->
                navigate(PAGE_GALLERY, currentCategory));
        findViewById(R.id.catalogApply).setOnClickListener(v -> {
            if (catalogSelected != null) applyTheme(catalogSelected);
        });
    }

    private void refreshCatalog() {
        catalogItems = ThemeStore.byCategory(this, currentCategory);
        String name = categoryName(currentCategory);
        catalogTitle.setText(name);
        catalogSub.setText("动态视频 + 贴边流光组合 · 共 " + catalogItems.size() + " 款");
        ThemeItem keep = catalogSelected;
        catalogSelected = null;
        if (keep != null) {
            for (ThemeItem t : catalogItems) {
                if (t.id.equals(keep.id)) { catalogSelected = t; break; }
            }
        }
        if (catalogSelected == null && !catalogItems.isEmpty()) {
            catalogSelected = catalogItems.get(0);
        }
        catalogAdapter.notifyDataSetChanged();
        selectCatalog(catalogSelected);
    }

    private void selectCatalog(ThemeItem t) {
        catalogSelected = t;
        if (t == null) return;
        catalogPreview.setTheme(t);
        configureVisualizer(catalogGlow, t);
        catalogPreviewName.setText(t.name);
        catalogPreviewDesc.setText("内含：1 段视频 + 1 套流光 · 向内 " + t.widthDp + "dp");
        catalogAdapter.notifyDataSetChanged();
    }

    private final class CatalogAdapter extends RecyclerView.Adapter<CatalogAdapter.VH> {
        final class VH extends RecyclerView.ViewHolder {
            final MaterialCardView card;
            final ThemePreviewView thumb;
            final TextView name;
            final TextView desc;
            final TextView badge;
            final MaterialButton apply;
            final MaterialButton delete;
            VH(View v) {
                super(v);
                card = (MaterialCardView) v;
                thumb = v.findViewById(R.id.itemThumb);
                name = v.findViewById(R.id.itemName);
                desc = v.findViewById(R.id.itemDesc);
                badge = v.findViewById(R.id.itemBadge);
                apply = v.findViewById(R.id.itemApply);
                delete = v.findViewById(R.id.itemDelete);
            }
        }

        @Override public VH onCreateViewHolder(ViewGroup parent, int type) {
            return new VH(LayoutInflater.from(MainActivity.this)
                    .inflate(R.layout.item_theme, parent, false));
        }

        @Override public void onBindViewHolder(VH h, int pos) {
            ThemeItem t = catalogItems.get(pos);
            boolean selected = catalogSelected != null && t.id.equals(catalogSelected.id);
            h.thumb.setTheme(t);
            h.name.setText(t.name);
            h.desc.setText(videoLabel(t.videoPath) + " + " + styleName(t.style)
                    + " · " + t.widthDp + "dp");
            h.badge.setText(isApplied(t) ? "已应用" : (t.builtin ? "内置主题" : "我的主题"));
            h.card.setCardBackgroundColor(selected ? 0xFF222730 : 0xFF1A1A1E);
            styleChip(h.apply, selected);
            h.itemView.setOnClickListener(v -> selectCatalog(t));
            h.apply.setOnClickListener(v -> applyTheme(t));
            if (t.builtin) {
                h.delete.setVisibility(View.GONE);
            } else {
                h.delete.setVisibility(View.VISIBLE);
                h.delete.setOnClickListener(v -> confirmDeleteTheme(t));
            }
        }

        @Override public int getItemCount() { return catalogItems.size(); }
    }


    private void initWorkbench() {
        pages[PAGE_WORKBENCH] = inflatePage(R.layout.page_workbench);
        wbScroll = findViewById(R.id.wbScroll);
        wbBrowse = findViewById(R.id.wbBrowse);
        wbVideoList = findViewById(R.id.wbVideoList);
        wbStyleGroups = findViewById(R.id.wbStyleGroups);
        wbShimmer = findViewById(R.id.wbShimmer);
        wbMusicRhythm = findViewById(R.id.wbMusicRhythm);
        wbFlowEnabled = findViewById(R.id.wbFlowEnabled);
        wbVideoEnabled = findViewById(R.id.wbVideoEnabled);
        wbWidth = findViewById(R.id.wbWidth);
        wbSpeed = findViewById(R.id.wbSpeed);
        wbSens = findViewById(R.id.wbSens);
        wbBright = findViewById(R.id.wbBright);
        wbWidthVal = findViewById(R.id.wbWidthVal);
        wbSpeedVal = findViewById(R.id.wbSpeedVal);
        wbSensVal = findViewById(R.id.wbSensVal);
        wbBrightVal = findViewById(R.id.wbBrightVal);
        wbPreview = findViewById(R.id.wbPreview);
        wbGlow = findViewById(R.id.wbGlow);
        registerVisualizer(wbGlow);

        int halfGap = (int) (12 * density);
        RecyclerView.ItemDecoration decoration = new RecyclerView.ItemDecoration() {
            @Override
            public void getItemOffsets(Rect outRect, View view, RecyclerView parent,
                                       RecyclerView.State state) {
                outRect.set(halfGap, halfGap, halfGap, halfGap);
            }
        };
        wbVideoList.setLayoutManager(new GridLayoutManager(this, 4));
        wbVideoList.addItemDecoration(decoration);
        wbVideoList.setAdapter(wbVideoAdapter);
        buildStyleGroups();
        expandWorkbenchLists();
        wbVideoList.post(this::expandWorkbenchLists);

        findViewById(R.id.wbBack).setOnClickListener(v -> navigate(PAGE_GALLERY, currentCategory));
        wbBrowse.setOnClickListener(v -> showDirDialog(
                Environment.getExternalStorageDirectory(), ".mp4", this::onBrowseVideoPicked));
        findViewById(R.id.wbPreset).setOnClickListener(v -> showPresetDialog());
        findViewById(R.id.wbSave).setOnClickListener(v -> showSaveThemeDialog());
        findViewById(R.id.wbApply).setOnClickListener(v -> showApplyToDesktopDialog());

        wbShimmer.setOnCheckedChangeListener((b, checked) -> {
            if (syncingWorkbench) return;
            draft.shimmerEnabled = checked;
            updateWorkbenchPreview();
        });
        wbMusicRhythm.setOnCheckedChangeListener((b, checked) -> {
            if (syncingWorkbench) return;
            draft.musicRhythmEnabled = checked;
            applyWorkbenchSwitches();
            updateWorkbenchPreview();
        });
        wbFlowEnabled.setOnCheckedChangeListener((b, checked) -> {
            if (syncingWorkbench) return;
            flowEnabled = checked;
            prefs.edit().putBoolean(PREF_FLOW_ENABLED, checked).apply();
            syncAllVisualizers();
            applyWorkbenchSwitches();
        });
        wbVideoEnabled.setOnCheckedChangeListener((b, checked) -> {
            if (syncingWorkbench) return;
            videoEnabled = checked;
            prefs.edit().putBoolean(PREF_VIDEO_ENABLED, checked).apply();
            WallpaperConfig.setEnabled(videoEnabled);
            applyWorkbenchSwitches();
        });

        bindSlider(wbWidth, v -> {
            draft.widthDp = v;
            wbWidthVal.setText(v + "dp");
            updateWorkbenchPreview();
        }, null);
        bindSlider(wbSpeed, v -> {
            draft.speedPct = v;
            wbSpeedVal.setText(formatSpeed(v));
            updateWorkbenchPreview();
        }, null);
        bindSlider(wbSens, v -> {
            draft.sensPct = v;
            wbSensVal.setText(v + "%");
            updateWorkbenchPreview();
        }, null);
        bindSlider(wbBright, v -> {
            draft.brightPct = v;
            wbBrightVal.setText(v + "%");
            updateWorkbenchPreview();
        }, null);
    }

    private void buildStyleGroups() {
        wbStyleGroups.removeAllViews();
        styleCards.clear();
        styleCardValues.clear();
        int halfGap = (int) (10 * density);
        for (int g = 0; g < STYLE_GROUP_NAMES.length; g++) {
            TextView header = new TextView(this);
            header.setText(STYLE_GROUP_NAMES[g]);
            header.setTextColor(0xFFE4E8F0);
            header.setTextSize(13);
            header.setTypeface(null, Typeface.BOLD);
            header.setPadding(0, g == 0 ? 0 : (int) (14 * density), 0, (int) (6 * density));
            wbStyleGroups.addView(header);

            GridLayout grid = new GridLayout(this);
            grid.setColumnCount(3);
            grid.setAlignmentMode(GridLayout.ALIGN_MARGINS);
            String[] labels = STYLE_GROUP_LABELS[g];
            int[] values = STYLE_GROUP_VALUES[g];
            for (int i = 0; i < values.length; i++) {
                View card = LayoutInflater.from(this).inflate(
                        R.layout.item_wb_style, grid, false);
                TextView name = card.findViewById(R.id.wbStyleName);
                name.setText(labels[i]);
                GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
                lp.width = 0;
                lp.height = GridLayout.LayoutParams.WRAP_CONTENT;
                lp.columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f);
                lp.setMargins(halfGap, halfGap, halfGap, halfGap);
                card.setLayoutParams(lp);
                final int value = values[i];
                card.setOnClickListener(v -> {
                    if (!flowEnabled) return;
                    draft.style = value;
                    syncWorkbenchControls();
                    updateWorkbenchPreview();
                });
                grid.addView(card, lp);
                styleCards.add(card);
                styleCardValues.add(value);
            }
            wbStyleGroups.addView(grid, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
        }
        refreshStyleCards();
    }

    private void refreshStyleCards() {
        for (int i = 0; i < styleCards.size(); i++) {
            View card = styleCards.get(i);
            boolean selected = draft != null && draft.style == styleCardValues.get(i);
            ((MaterialCardView) card).setStrokeColor(selected ? 0xFFE4E8F0 : 0xFF2C2C34);
            ((MaterialCardView) card).setStrokeWidth(selected ? 2 : 1);
        }
    }

    private void syncWorkbenchControls() {
        syncingWorkbench = true;
        wbShimmer.setChecked(draft.shimmerEnabled);
        wbMusicRhythm.setChecked(draft.musicRhythmEnabled);
        wbWidth.setValue(draft.widthDp);
        wbSpeed.setValue(draft.speedPct);
        wbSens.setValue(draft.sensPct);
        wbBright.setValue(draft.brightPct);
        wbWidthVal.setText(draft.widthDp + "dp");
        wbSpeedVal.setText(formatSpeed(draft.speedPct));
        wbSensVal.setText(draft.sensPct + "%");
        wbBrightVal.setText(draft.brightPct + "%");

        wbVideoAdapter.notifyDataSetChanged();
        refreshStyleCards();
        expandWorkbenchLists();
        applyWorkbenchSwitches();
        syncingWorkbench = false;
    }

    private void expandWorkbenchLists() {
        sizeWorkbenchList(wbVideoList, wbVideoAdapter.getItemCount(), 4, 80);
    }

    private void sizeWorkbenchList(RecyclerView rv, int count, int columns, int fallbackDp) {
        if (rv == null) return;
        int rows = count <= 0 ? 1 : (count + columns - 1) / columns;
        int gap = (int) (18 * density);
        int itemH = measureWorkbenchItem(rv, columns, gap);
        if (itemH <= 0) itemH = (int) (fallbackDp * density);
        int height = rows * itemH + (rows + 1) * gap;
        ViewGroup.LayoutParams lp = rv.getLayoutParams();
        if (lp != null && lp.height != height) {
            lp.height = height;
            rv.setLayoutParams(lp);
        }
    }

    private int measureWorkbenchItem(RecyclerView rv, int columns, int gap) {
        RecyclerView.Adapter adapter = rv.getAdapter();
        int width = rv.getWidth() - gap * (columns - 1);
        if (adapter == null || adapter.getItemCount() == 0 || width <= 0) return 0;
        RecyclerView.ViewHolder holder = adapter.createViewHolder(rv, adapter.getItemViewType(0));
        adapter.bindViewHolder(holder, 0);
        View item = holder.itemView;
        item.measure(View.MeasureSpec.makeMeasureSpec(width / columns, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.UNSPECIFIED);
        return item.getMeasuredHeight();
    }

    private void applyWorkbenchSwitches() {
        boolean prev = syncingWorkbench;
        syncingWorkbench = true;
        wbVideoEnabled.setChecked(videoEnabled);
        wbFlowEnabled.setChecked(flowEnabled);
        syncingWorkbench = prev;

        wbVideoList.setAlpha(videoEnabled ? 1f : 0.45f);
        wbBrowse.setEnabled(videoEnabled);
        wbBrowse.setAlpha(videoEnabled ? 1f : 0.45f);

        wbStyleGroups.setAlpha(flowEnabled ? 1f : 0.45f);
        for (View card : styleCards) card.setEnabled(flowEnabled);
        boolean visual = draft != null && AudioVisualizerView.isVisualizerStyle(draft.style);
        float tuneAlpha = flowEnabled ? 1f : 0.45f;
        View[] tuneItems = {wbWidth, wbSpeed, wbBright};
        for (View v : tuneItems) {
            v.setEnabled(flowEnabled);
            v.setAlpha(tuneAlpha);
        }
        boolean overlayApplicable = flowEnabled && !visual;
        wbShimmer.setEnabled(overlayApplicable);
        wbMusicRhythm.setEnabled(overlayApplicable);
        wbShimmer.setAlpha(overlayApplicable ? 1f : 0.45f);
        wbMusicRhythm.setAlpha(overlayApplicable ? 1f : 0.45f);
        wbSens.setEnabled(flowEnabled);
        wbSens.setAlpha(tuneAlpha);
    }

    private final class WorkbenchVideoAdapter
            extends RecyclerView.Adapter<WorkbenchVideoAdapter.VH> {
        final class VH extends RecyclerView.ViewHolder {
            final MaterialCardView card;
            final ThemePreviewView thumb;
            final TextView name;
            final TextView tag;
            final TextView check;
            VH(View v) {
                super(v);
                card = (MaterialCardView) v;
                thumb = v.findViewById(R.id.wbVideoThumb);
                name = v.findViewById(R.id.wbVideoName);
                tag = v.findViewById(R.id.wbVideoTag);
                check = v.findViewById(R.id.wbVideoCheck);
            }
        }

        @Override public VH onCreateViewHolder(ViewGroup parent, int type) {
            return new VH(LayoutInflater.from(MainActivity.this)
                    .inflate(R.layout.item_wb_video, parent, false));
        }

        @Override public void onBindViewHolder(VH h, int pos) {
            VideoSource.Item it = videoItems.get(pos);
            boolean selected = TextUtils.equals(draft.videoPath, it.path);
            ThemeItem preview = new ThemeItem();
            preview.id = "wb_" + it.path.replaceAll("[^a-zA-Z0-9]", "_");
            preview.videoPath = it.path;
            preview.style = draft.style;
            h.thumb.setTheme(preview);
            h.name.setText(it.name);
            h.tag.setText(it.builtin ? "内置" : "本地");
            h.check.setVisibility(selected ? View.VISIBLE : View.GONE);
            h.card.setStrokeColor(selected ? 0xFFE4E8F0 : 0xFF2C2C34);
            h.card.setStrokeWidth(selected ? 2 : 1);
            h.itemView.setEnabled(videoEnabled);
            h.itemView.setOnClickListener(v -> {
                if (!videoEnabled) return;
                draft.videoPath = it.path;
                chosenVideoPath = it.path;
                VideoSource.setCurrent(MainActivity.this, it.path);
                syncWorkbenchControls();
                updateWorkbenchPreview();
            });
        }

        @Override public int getItemCount() { return videoItems.size(); }
    }

    private void updateWorkbenchPreview() {
        if (draft == null || wbPreview == null) return;
        wbPreview.setTheme(draft);
        configureVisualizer(wbGlow, draft);
    }

    private void showPresetDialog() {
        List<ThemeItem> presets = ThemeStore.builtin(this);
        String[] names = new String[presets.size()];
        for (int i = 0; i < presets.size(); i++) names[i] = presets.get(i).name;
        new MaterialAlertDialogBuilder(this)
                .setTitle("载入预设主题")
                .setItems(names, (d, which) -> {
                    ThemeItem t = presets.get(which);
                    draft = t.copy();
                    draft.applied = false;
                    syncWorkbenchControls();
                    updateWorkbenchPreview();
                    Toast.makeText(this, "已载入：" + t.name, Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showSaveThemeDialog() {
        EditText input = new EditText(this);
        input.setHint("例如：我的霓虹扫光");
        input.setText(draft.name == null || "我的混搭".equals(draft.name)
                ? "我的主题 " + (ThemeStore.loadMine(this).size() + 1) : draft.name);
        input.setSingleLine(true);
        new MaterialAlertDialogBuilder(this)
                .setTitle("保存为我的主题")
                .setView(input)
                .setPositiveButton("保存", (d, which) -> {
                    String name = input.getText().toString().trim();
                    if (name.isEmpty()) name = "我的主题";
                    ThemeItem t = draft.copy();
                    t.id = "custom_" + System.currentTimeMillis();
                    t.name = name;
                    t.desc = videoLabel(t.videoPath) + " + " + styleName(t.style)
                            + " · 向内 " + t.widthDp + "dp";
                    t.builtin = false;
                    t.applied = false;
                    if (ThemeStore.saveMine(t)) {
                        Toast.makeText(this, "已保存：" + name, Toast.LENGTH_SHORT).show();
                        refreshMine();
                    } else {
                        Toast.makeText(this, "保存失败", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }


    private void initMine() {
        pages[PAGE_MINE] = inflatePage(R.layout.page_mine);
        mineGrid = findViewById(R.id.mineGrid);
        mineCurrentPreview = findViewById(R.id.mineCurrentPreview);
        mineCurrentName = findViewById(R.id.mineCurrentName);
        mineCurrentInfo = findViewById(R.id.mineCurrentInfo);
        mineAutoBg = findViewById(R.id.mineAutoBg);
        mineAutoBg.setChecked(autoBgEffects);
        mineAutoBg.setOnCheckedChangeListener((b, checked) -> {
            autoBgEffects = checked;
            prefs.edit().putBoolean(PREF_AUTO_BG_EFFECTS, checked).apply();
        });
        mineGrid.setLayoutManager(new GridLayoutManager(this, 3));
        int halfGap = (int) (12 * density);
        mineGrid.addItemDecoration(new RecyclerView.ItemDecoration() {
            @Override
            public void getItemOffsets(Rect outRect, View view, RecyclerView parent,
                                       RecyclerView.State state) {
                outRect.set(halfGap, halfGap, halfGap, halfGap);
            }
        });
        mineGrid.setAdapter(mineAdapter);

        findViewById(R.id.mineImport).setOnClickListener(v -> showDirDialog(
                Environment.getExternalStorageDirectory(), ".json", this::onImportThemePicked));
        findViewById(R.id.mineToWorkbench).setOnClickListener(v -> {
            draft = applied.copy();
            draft.applied = false;
            navigate(PAGE_WORKBENCH, currentCategory);
        });
        findViewById(R.id.mineExport).setOnClickListener(v -> exportCurrentTheme());
        findViewById(R.id.mineDesktop).setOnClickListener(v -> {
            ThemeStore.apply(this, applied, videoEnabled);
            startService(new Intent(MainActivity.this, OverlayService.class));
            finish();
        });
    }

    private void refreshMine() {
        applied = ThemeStore.current(this);
        mineCurrentPreview.setTheme(applied);
        mineCurrentName.setText(appliedThemeName() + " · 当前生效");
        mineCurrentInfo.setText(
                "videoPath: " + applied.videoPath + "\n"
                        + "style: " + styleName(applied.style) + "\n"
                        + "glowWidth: " + applied.widthDp + "dp\n"
                        + "speed / sens / bright: "
                        + formatSpeed(applied.speedPct) + " / "
                        + applied.sensPct + "% / " + applied.brightPct + "%\n"
                        + "shimmer: " + (applied.shimmerEnabled ? "开" : "关") + "\n"
                        + "musicRhythm: " + (applied.musicRhythmEnabled ? "开" : "关") + "\n"
                        + WallpaperConfig.CONFIG_PATH);

        mineItems = ThemeStore.byCategory(this, ThemeStore.CATEGORY_ALL);
        mineAdapter.notifyDataSetChanged();
    }

    private final class MineAdapter extends RecyclerView.Adapter<MineAdapter.VH> {
        private static final int TYPE_CREATE = 1;

        final class VH extends RecyclerView.ViewHolder {
            final MaterialCardView card;
            final ThemePreviewView thumb;
            final TextView name;
            final TextView desc;
            final TextView badge;
            final MaterialButton apply;
            final MaterialButton delete;
            VH(View v, int type) {
                super(v);
                card = (MaterialCardView) v;
                if (type == TYPE_CREATE) {
                    thumb = null; name = null; desc = null;
                    badge = null; apply = null; delete = null;
                } else {
                    thumb = v.findViewById(R.id.cardThumb);
                    name = v.findViewById(R.id.cardName);
                    desc = v.findViewById(R.id.cardDesc);
                    badge = v.findViewById(R.id.cardBadge);
                    apply = v.findViewById(R.id.cardApply);
                    delete = v.findViewById(R.id.cardDelete);
                }
            }
        }

        @Override public int getItemViewType(int pos) {
            return pos == mineItems.size() ? TYPE_CREATE : 0;
        }

        @Override public VH onCreateViewHolder(ViewGroup parent, int type) {
            if (type == TYPE_CREATE) {
                int h = (int) (220 * density);
                MaterialCardView card = new MaterialCardView(MainActivity.this);
                card.setCardBackgroundColor(0xFF141418);
                card.setStrokeColor(0xFF3A3A44);
                card.setStrokeWidth(1);
                LinearLayout box = new LinearLayout(MainActivity.this);
                box.setOrientation(LinearLayout.VERTICAL);
                box.setGravity(android.view.Gravity.CENTER);
                TextView plus = new TextView(MainActivity.this);
                plus.setText("＋");
                plus.setTextSize(32);
                plus.setTextColor(0xFF9B9BA9);
                plus.setGravity(android.view.Gravity.CENTER);
                TextView title = new TextView(MainActivity.this);
                title.setText("混搭新主题");
                title.setTextColor(0xFFE8E8F0);
                title.setTextSize(14);
                title.setGravity(android.view.Gravity.CENTER);
                TextView sub = new TextView(MainActivity.this);
                sub.setText("从工作台创建");
                sub.setTextColor(0xFF9B9BA9);
                sub.setTextSize(11);
                sub.setGravity(android.view.Gravity.CENTER);
                box.addView(plus, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                box.addView(title, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                box.addView(sub, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                card.addView(box, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, h, android.view.Gravity.CENTER));
                return new VH(card, TYPE_CREATE);
            }
            return new VH(LayoutInflater.from(MainActivity.this)
                    .inflate(R.layout.item_theme_card, parent, false), 0);
        }

        @Override public void onBindViewHolder(VH h, int pos) {
            if (pos >= mineItems.size()) {
                h.card.setOnClickListener(v -> {
                    draft = applied.copy();
                    draft.applied = false;
                            navigate(PAGE_WORKBENCH, currentCategory);
                });
                return;
            }
            ThemeItem t = mineItems.get(pos);
            h.thumb.setTheme(t);
            h.name.setText(t.name);
            h.badge.setText(isApplied(t) ? "当前" : (t.builtin ? "内置" : "自建"));
            h.desc.setText((t.builtin ? "内置 · " : "自建混搭 · ")
                    + t.widthDp + "dp · " + styleName(t.style));
            h.apply.setOnClickListener(v -> applyTheme(t));
            if (t.builtin) {
                h.delete.setVisibility(View.GONE);
            } else {
                h.delete.setVisibility(View.VISIBLE);
                h.delete.setOnClickListener(v -> confirmDeleteTheme(t));
            }
        }

        @Override public int getItemCount() { return mineItems.size() + 1; }
    }


    private void confirmDeleteTheme(ThemeItem t) {
        if (t == null || t.builtin) return;
        new MaterialAlertDialogBuilder(this)
                .setTitle("删除主题")
                .setMessage("确定删除「" + t.name + "」？")
                .setPositiveButton("删除", (d, which) -> {
                    if (ThemeStore.deleteMine(t)) {
                        refreshMine();
                        if (currentPage == PAGE_CATALOG) refreshCatalog();
                        Toast.makeText(this, "已删除：" + t.name, Toast.LENGTH_SHORT).show();
                    } else {
                        Toast.makeText(this, "删除失败", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void applyTheme(ThemeItem t) {
        applyTheme(t, WallpaperConfig.readActivePage());
    }

    private void applyTheme(ThemeItem t, int page) {
        if (t == null) return;
        int target = WallpaperConfig.clampPage(page);
        boolean ok = ThemeStore.apply(this, t, videoEnabled, target);
        if (!ok) {
            Toast.makeText(this, "配置保存失败", Toast.LENGTH_SHORT).show();
            return;
        }
        applied = t.copy();
        applied.applied = true;
        chosenVideoPath = applied.videoPath;
        ensureVideoItem(chosenVideoPath);
        draft = applied.copy();
        draft.id = "";
        draft.name = "我的混搭";
        draft.applied = false;
        Toast.makeText(this, "已应用到桌面 " + (target + 1) + "：" + t.name
                + "（" + videoLabel(t.videoPath) + " + " + styleName(t.style) + "）",
                Toast.LENGTH_SHORT).show();
        if (currentPage == PAGE_GALLERY) renderGallery();
        else if (currentPage == PAGE_CATALOG) catalogAdapter.notifyDataSetChanged();
        else if (currentPage == PAGE_WORKBENCH) {
            syncWorkbenchControls();
            updateWorkbenchPreview();
        } else if (currentPage == PAGE_MINE) refreshMine();
    }

    private void exportCurrentTheme() {
        File dir = new File(ThemeStore.THEMES_DIR, "export");
        if (!dir.exists() && !dir.mkdirs()) {
            Toast.makeText(this, "导出目录创建失败", Toast.LENGTH_SHORT).show();
            return;
        }
        ThemeItem t = applied.copy();
        t.id = "import_" + System.currentTimeMillis();
        t.name = applied.name;
        String safe = t.name.replaceAll("[^a-zA-Z0-9_\\u4e00-\\u9fa5-]", "_");
        File out = new File(dir, safe + ".json");
        try (FileOutputStream fos = new FileOutputStream(out)) {
            fos.write(ThemeStore.toJson(t).toString().getBytes(StandardCharsets.UTF_8));
            Toast.makeText(this, "已导出：" + out.getAbsolutePath(), Toast.LENGTH_LONG).show();
        } catch (Throwable e) {
            Toast.makeText(this, "导出失败", Toast.LENGTH_SHORT).show();
        }
    }

    private void onBrowseVideoPicked(File file) {
        chosenVideoPath = file.getAbsolutePath();
        ensureVideoItem(chosenVideoPath);
        VideoSource.setCurrent(this, chosenVideoPath);
        if (draft != null) {
            draft.videoPath = chosenVideoPath;
            syncWorkbenchControls();
            updateWorkbenchPreview();
        }
        Toast.makeText(this, "已选取：" + file.getName(), Toast.LENGTH_SHORT).show();
    }

    private void onImportThemePicked(File file) {
        try {
            String json = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
            ThemeItem t = ThemeStore.fromJson(new org.json.JSONObject(json));
            if (t == null) throw new IllegalArgumentException("invalid theme");
            t.id = "import_" + System.currentTimeMillis();
            t.name = t.name + " (导入)";
            if (ThemeStore.saveMine(t)) {
                refreshMine();
                Toast.makeText(this, "已导入：" + t.name, Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, "导入保存失败", Toast.LENGTH_SHORT).show();
            }
        } catch (Throwable e) {
            Toast.makeText(this, "主题包解析失败", Toast.LENGTH_SHORT).show();
        }
    }

    private void ensureVideoItem(String path) {
        if (path == null) return;
        for (VideoSource.Item it : videoItems) {
            if (it.path.equals(path)) return;
        }
        if (new File(path).exists()) {
            videoItems.add(new VideoSource.Item(new File(path).getName(), path));
        }
    }

    private String appliedThemeName() {
        for (ThemeItem t : ThemeStore.byCategory(this, ThemeStore.CATEGORY_ALL)) {
            if (isApplied(t)) return t.name;
        }
        return "自定义混搭";
    }

    private boolean isApplied(ThemeItem t) {
        return applied != null && t != null
                && t.style == applied.style
                && t.widthDp == applied.widthDp
                && t.sensPct == applied.sensPct
                && t.brightPct == applied.brightPct
                && t.speedPct == applied.speedPct
                && t.shimmerEnabled == applied.shimmerEnabled
                && t.musicRhythmEnabled == applied.musicRhythmEnabled
                && TextUtils.equals(t.videoPath, applied.videoPath);
    }


    private void registerVisualizer(AudioVisualizerView v) {
        visualizers.add(v);
    }

    private void configureVisualizer(AudioVisualizerView v, ThemeItem t) {
        v.setEnabled2(flowEnabled);
        v.setStyle(t.style);
        v.setFlowWidth(t.widthDp * density);
        v.setSensitivity(0.5f + (t.sensPct / 100f) * 1.5f);
        v.setBrightness(t.brightPct / 100f);
        v.setFlowSpeed(t.speedPct / 100f);
        v.setShimmerEnabled(t.shimmerEnabled);
        v.setMusicRhythmEnabled(t.musicRhythmEnabled);
    }

    private void syncAllVisualizers() {
        for (AudioVisualizerView v : visualizers) {
            v.setEnabled2(flowEnabled);
        }
    }


    private static MaterialButton makeChip(Context ctx, String text) {
        MaterialButton chip = new MaterialButton(ctx, null, R.style.Widget_Jetour_Button_Rounded);
        chip.setMinWidth(0);
        chip.setText(text);
        return chip;
    }

    private MaterialButton makeChip(String text) {
        return makeChip(this, text);
    }

    private static void styleChip(MaterialButton chip, boolean checked) {
        chip.setStrokeWidth(0);
        chip.setStrokeColor(null);
        chip.setBackgroundTintList(ColorStateList.valueOf(
                checked ? 0xFFE4E8F0 : 0xFF24242A));
        chip.setTextColor(checked ? 0xFF0C0C0C : 0xFFFFFFFF);
    }

    private void addBadge(LinearLayout group, String text, boolean highlight) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(11);
        tv.setTextColor(highlight ? 0xFFB8C4D4 : 0xFFC9C9D6);
        tv.setBackgroundColor(highlight ? 0xFF2A303A : 0xFF2C2C36);
        tv.setPadding((int) (9 * density), (int) (4 * density),
                (int) (9 * density), (int) (4 * density));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMarginEnd((int) (8 * density));
        group.addView(tv, lp);
    }

    private interface SliderChange { void onValue(int p); }
    private interface SliderCommit { void onCommit(int p); }

    private static void bindSlider(Slider slider, SliderChange onChange, SliderCommit onCommit) {
        slider.addOnChangeListener((s, value, fromUser) -> onChange.onValue(Math.round(value)));
        if (onCommit != null) {
            slider.addOnSliderTouchListener(new Slider.OnSliderTouchListener() {
                @Override public void onStartTrackingTouch(Slider s) { }
                @Override public void onStopTrackingTouch(Slider s) {
                    onCommit.onCommit(Math.round(s.getValue()));
                }
            });
        }
    }

    private static String pad2(int n) {
        return n < 10 ? "0" + n : String.valueOf(n);
    }

    private static String formatSpeed(int progressPct) {
        int p = Math.max(1, Math.min(200, progressPct));
        return (p / 100f) + " 圈/s";
    }

    private static String videoLabel(String path) {
        if (path == null || path.isEmpty()) return "未选择视频";
        if (BuiltinVideos.isAssetPath(path)) {
            for (VideoSource.Item it : BuiltinVideos.items()) {
                if (it.path.equals(path)) return it.name;
            }
        }
        return new File(path).getName();
    }

    private static String styleName(int style) {
        for (int g = 0; g < STYLE_GROUP_VALUES.length; g++) {
            for (int i = 0; i < STYLE_GROUP_VALUES[g].length; i++) {
                if (STYLE_GROUP_VALUES[g][i] == style) return STYLE_GROUP_LABELS[g][i];
            }
        }
        return "多色呼吸";
    }

    private void showDirDialog(final File dir, final String extension, final Consumer<File> onPick) {
        File base = dir != null && dir.isDirectory() ? dir : new File("/sdcard");
        List<File> subDirs = new ArrayList<>();
        List<File> files = new ArrayList<>();
        File[] children = base.listFiles();
        if (children != null) {
            for (File f : children) {
                if (f.isDirectory()) {
                    subDirs.add(f);
                } else if (f.getName().toLowerCase().endsWith(extension)) {
                    files.add(f);
                }
            }
        }
        Collections.sort(subDirs, Comparator.comparing(File::getName, String.CASE_INSENSITIVE_ORDER));
        Collections.sort(files, Comparator.comparing(File::getName, String.CASE_INSENSITIVE_ORDER));

        List<String> names = new ArrayList<>();
        List<File> targets = new ArrayList<>();
        boolean isRoot = isStorageRoot(base);
        if (!isRoot && base.getParentFile() != null) {
            names.add("↑ 返回上级");
            targets.add(base.getParentFile());
        }
        for (File d : subDirs) {
            names.add("📁 " + d.getName());
            targets.add(d);
        }
        for (File f : files) {
            names.add("📄 " + f.getName());
            targets.add(f);
        }

        String title = base.getAbsolutePath();
        if (title.length() > 40) title = "..." + title.substring(title.length() - 38);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this,
                android.R.layout.simple_list_item_1, names);
        new MaterialAlertDialogBuilder(this)
                .setTitle(title)
                .setAdapter(adapter, (dialog, which) -> {
                    File target = targets.get(which);
                    if (target == null) return;
                    if (target.isDirectory()) {
                        showDirDialog(target, extension, onPick);
                    } else {
                        onPick.accept(target);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private boolean isStorageRoot(File dir) {
        if (dir == null) return true;
        File parent = dir.getParentFile();
        return parent == null || !parent.canRead()
                || "/storage".equals(dir.getAbsolutePath())
                || "/sdcard".equals(dir.getAbsolutePath())
                || Environment.getExternalStorageDirectory().getAbsolutePath()
                .equals(dir.getAbsolutePath());
    }

    private void ensurePermissionsThen(Runnable onGranted) {
        boolean needMic = checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED;
        boolean needOverlay = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                && !Settings.canDrawOverlays(this);

        if (needOverlay) {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName())));
            } catch (Exception ignored) { }
        }
        if (needMic) {
            pendingAudioStart = onGranted;
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_AUDIO_PERM);
        } else {
            onGranted.run();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == REQ_AUDIO_PERM && pendingAudioStart != null) {
            Runnable r = pendingAudioStart;
            pendingAudioStart = null;
            r.run();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (autoBgEffects) pauseDesktopEffects();
    }

    @Override
    protected void onPause() {
        if (autoBgEffects) resumeDesktopEffects();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (analyzer != null) analyzer.stop();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            View decor = getWindow().getDecorView();
            decor.setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                            | View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        }
    }


    private void showApplyToDesktopDialog() {
        if (draft == null) return;
        WallpaperConfig.State cfg = WallpaperConfig.read();
        int activePage = WallpaperConfig.readActivePage();
        List<String> labels = new ArrayList<>();
        for (int i = 0; i < WallpaperConfig.PAGE_COUNT; i++) {
            String path = cfg.pagePath(i);
            String current = path.isEmpty() ? "原生静态壁纸" : videoLabel(path);
            labels.add("桌面 " + (i + 1) + (i == activePage ? "（当前）" : "")
                    + " · " + current);
        }
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this,
                android.R.layout.simple_list_item_1, labels);
        new MaterialAlertDialogBuilder(this)
                .setTitle("应用到哪个桌面？")
                .setAdapter(adapter, (dialog, which) -> applyTheme(draft, which))
                .setNegativeButton("取消", null)
                .show();
    }

    private void initOnline() {
        pages[PAGE_ONLINE] = inflatePage(R.layout.page_online);
        onlineList = findViewById(R.id.onlineList);
        onlineStatus = findViewById(R.id.onlineStatus);
        onlineList.setLayoutManager(new LinearLayoutManager(this));
        onlineList.setAdapter(onlineAdapter);
        findViewById(R.id.onlineRefresh).setOnClickListener(v -> refreshOnline());
        findViewById(R.id.onlineConfig).setOnClickListener(v -> showOnlineConfigDialog());
    }

    private void refreshOnline() {
        OnlineThemeManager.Config cfg = OnlineThemeManager.get().getConfig();
        onlineStatus.setText(cfg.enabled && !cfg.endpoint.isEmpty()
                ? "接口已配置：" + cfg.endpoint
                : "未配置在线接口（可通过注册 Provider 接入）");
        OnlineThemeManager.get().refreshAsync(res -> {
            onlineItems = res.ok && res.themes != null ? res.themes : new ArrayList<>();
            onlineAdapter.notifyDataSetChanged();
            onlineStatus.setText(res.ok
                    ? "提供方 " + res.providerName + " · 共 " + onlineItems.size() + " 款"
                    : "拉取失败：" + res.error);
        });
    }

    private void showOnlineConfigDialog() {
        OnlineThemeManager.Config cfg = OnlineThemeManager.get().getConfig();
        EditText input = new EditText(this);
        input.setText(cfg.endpoint);
        input.setHint("https://your-platform.example.com/api/themes.json");
        input.setTextColor(0xFFFFFFFF);
        input.setHintTextColor(0xFF7A7A88);
        new MaterialAlertDialogBuilder(this)
                .setTitle("在线资源接口")
                .setMessage("也可直接编辑 /sdcard/Movies/mycartheme_online.json 配置 endpoint 与 headers")
                .setView(input)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存并刷新", (d, w) -> {
                    cfg.endpoint = input.getText().toString().trim();
                    OnlineThemeManager.get().saveConfig(cfg);
                    refreshOnline();
                })
                .show();
    }

    private void downloadAndApply(OnlineTheme t) {
        Toast.makeText(this, "正在获取「" + t.name + "」…", Toast.LENGTH_SHORT).show();
        OnlineThemeManager.get().downloadAsync(t, item -> {
            applyTheme(item);
            Toast.makeText(this, "已应用在线主题：" + item.name, Toast.LENGTH_SHORT).show();
        }, err -> Toast.makeText(this, "获取失败：" + err, Toast.LENGTH_LONG).show());
    }

    private final class OnlineAdapter extends RecyclerView.Adapter<OnlineAdapter.VH> {
        final class VH extends RecyclerView.ViewHolder {
            final ThemePreviewView thumb;
            final TextView name;
            final TextView desc;
            final TextView badge;
            final MaterialButton apply;
            VH(View v) {
                super(v);
                thumb = v.findViewById(R.id.itemThumb);
                name = v.findViewById(R.id.itemName);
                desc = v.findViewById(R.id.itemDesc);
                badge = v.findViewById(R.id.itemBadge);
                apply = v.findViewById(R.id.itemApply);
                v.findViewById(R.id.itemDelete).setVisibility(View.GONE);
            }
        }

        @Override public VH onCreateViewHolder(ViewGroup parent, int type) {
            return new VH(LayoutInflater.from(MainActivity.this)
                    .inflate(R.layout.item_theme, parent, false));
        }

        @Override public void onBindViewHolder(VH h, int pos) {
            OnlineTheme t = onlineItems.get(pos);
            h.name.setText(t.name);
            h.desc.setText(t.desc == null || t.desc.isEmpty() ? t.videoUrl : t.desc);
            h.badge.setText("在线资源 · 视频 + 图片 · " + styleName(t.style));
            File cached = new File(ThemeStore.THEMES_DIR, t.safeId() + File.separator + "thumb.jpg");
            if (cached.isFile()) {
                try {
                    h.thumb.setThumbnail(BitmapFactory.decodeFile(cached.getAbsolutePath()));
                } catch (Throwable ignored) {
                    h.thumb.setEdgeGlow(t.previewColors);
                }
            } else {
                h.thumb.setEdgeGlow(t.previewColors);
            }
            h.apply.setText("获取并应用");
            h.apply.setOnClickListener(v -> downloadAndApply(t));
        }

        @Override public int getItemCount() { return onlineItems.size(); }
    }
}
