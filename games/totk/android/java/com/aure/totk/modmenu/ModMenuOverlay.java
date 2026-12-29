package com.aure.totk.modmenu;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Translucent TotK-aesthetic in-game floating MOD menu overlay.
 * Opened/closed via ZL/LT + R3 chord (Touch + Gamepad).
 * Keeps UI presentation isolated behind {@link ModMenuBridge}.
 */
public final class ModMenuOverlay {

    private enum TopTab { RUPEES, ITEMS, PLAYER, MAP }

    // Translucent TotK olive-charcoal glass palette matching the target aesthetic.
    private static final int COL_SCRIM = 0x44000000;
    private static final int COL_GLASS = 0xB80E1410;
    private static final int COL_GLASS_INNER = 0x550C110E;
    private static final int COL_CARD = 0x66121A14;
    private static final int COL_CARD_ACTIVE = 0x3BA7BA68;
    private static final int COL_BORDER = 0x7A9EB36B;
    private static final int COL_BORDER_DIM = 0x389EB36B;
    private static final int COL_BORDER_GLOW = 0xFFCEDF8E;
    private static final int COL_TEXT = 0xFFF4F1E4;
    private static final int COL_MUTED = 0xFFB8C0AE;
    private static final int COL_GOLD = 0xFFD9E39A;
    private static final int COL_TEAL = 0xFF56E2C0;
    private static final int COL_WARN = 0xFFFFB454;

    private final Activity activity;
    private final WindowManager wm;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ModMenuBridge bridge;
    private final float dp;

    private FrameLayout scrimRoot;
    private LinearLayout panelRoot;
    private boolean panelAttached;
    private boolean open;
    private boolean closed;

    private TopTab currentTab = TopTab.RUPEES;
    private final LinearLayout[] topTabViews = new LinearLayout[TopTab.values().length];
    private final View[] topTabPips = new View[TopTab.values().length];
    private FrameLayout contentHost;

    private View statusDot;
    private TextView statusBanner;

    // Rupees tab
    private TextView rupeeTitleView;
    private final TextView[] rupeeBtns = new TextView[4];
    private int rupeeFocusIdx = 0;

    // Items tab
    private ModMenuBridge.Category currentCategory = ModMenuBridge.Category.WEAPONS;
    private boolean onlyOwned;
    private ModMenuBridge.ItemEntry selectedItem;
    private ModMenuBridge.SnapshotState lastSnapshot;
    private final TextView[] catButtons = new TextView[ModMenuBridge.Category.values().length];
    private TextView haveFilterBtn;
    private TextView allFilterBtn;
    private GridLayout itemsGrid;
    private TextView detailTitle;
    private TextView detailOwned;
    private ImageView detailIcon;
    private TextView detailAddBtn;
    private LinearLayout quickAddRow;

    // Player tab state
    private int[] dmgMultValues = {1, 2, 4, 10, 30};
    private final TextView[] dmgButtons = new TextView[5];
    private final int[] moveSpeedValues = {1, 2, 3};
    private final TextView[] moveSpeedButtons = new TextView[3];
    private ScrollView playerScroll;
    private final java.util.ArrayList<View> playerRows = new java.util.ArrayList<>();
    private int playerFocusIdx = 0;
    private View playerDmgCard;
    private View playerSpeedCard;

    // Map / Bosses tab state (one-tap live Purah Pad StampData writer)
    private static final String MAP_LOCATIONS_ASSET = "builtin_cheats/1.4.3/map_locations.json";
    private static final String[] MAP_LAYERS = {"All", "Depths", "Surface", "Sky", "Cave"};
    private static final String[] MAP_CARD_KEYS = {
            "Temple Boss", "Gleeok", "Molduga", "Frox", "Lynel", "Flux Construct",
            "Hinox", "Stalnox", "Talus", "Master Kohga", "Gloom Spawn", "Phantom Ganon",
            "Story Boss", "Lightroot", "Shrine", "Tower"
    };
    private static final String[] MAP_CARD_TITLES = {
            "Temple Bosses", "Gleeoks", "Moldugas", "Frox", "Lynels", "Flux Constructs",
            "Hinox", "Stalnox", "Talus", "Master Kohga", "Gloom Spawn", "Phantom Ganon",
            "Story Bosses", "Lightroots", "Shrines", "Skyview Towers"
    };
    private static final String[] MAP_CARD_SUBS = {
            "Colgera, Mucktorok, Gohma, Gibdo", "Flame, Frost, Thunder & King", "Gerudo Desert",
            "Normal, Obsidian & Blue-White", "Red, Blue, White, Silver & Armored", "I, II & III (Sky & Depths)",
            "Normal, Blue & Black", "Night / Underground", "Stone, Luminous, Rare, Battle, Igneo, Frost",
            "All 4 Depths mines", "Gloom hand ambushes", "Castle & Gloom's Approach",
            "Temple & finale bosses", "All 120 Depths Lightroots", "Surface, Sky & Cave", "All 15 Skyview Towers"
    };
    // Icon enum indices matching companion_snapshot.c STAMPS[]: 1=Sword, 4=Rhombus, 6=Star, 8=Skull, 10=Ore
    private static final int[] MAP_CARD_ICONS = {
            1, 8, 8, 8, 8, 4,
            8, 8, 10, 8, 8, 8,
            6, 6, 6, 6
    };

    private static final class MapEntry {
        final String cat;
        final String name;
        final String layer;
        final int x, y, z;

        MapEntry(String cat, String name, String layer, int x, int y, int z) {
            this.cat = cat;
            this.name = name;
            this.layer = layer;
            this.x = x;
            this.y = y;
            this.z = z;
        }
    }

    private volatile List<MapEntry> allMapEntries;
    private boolean mapLoading;
    private int mapLayerIdx = 0;
    private int mapFocusIdx = 0;
    private int mapUsedStamps = -1;
    private int mapTotalStamps = 300;
    private long clearAllArmedAtMs = 0L;
    private final TextView[] mapLayerBtns = new TextView[MAP_LAYERS.length];
    private final LinearLayout[] mapCards = new LinearLayout[MAP_CARD_KEYS.length];
    private final TextView[] mapCardCounts = new TextView[MAP_CARD_KEYS.length];
    private final TextView[] mapCardBadges = new TextView[MAP_CARD_KEYS.length];
    private final boolean[] mapCardStamped = new boolean[MAP_CARD_KEYS.length];
    private TextView mapCountLabel;
    private TextView mapClearAllBtn;
    private ScrollView mapScroll;

    private final Runnable autoRefreshTask = new Runnable() {
        @Override public void run() {
            if (closed || !open) return;
            refreshAsync(false);
            main.postDelayed(this, 1000L);
        }
    };

    private final Runnable retryAttachPanelTask = new Runnable() {
        @Override public void run() {
            if (closed || panelAttached || !open) return;
            attachPanelWindow();
        }
    };

    public ModMenuOverlay(Activity activity) {
        this.activity = activity;
        this.wm = activity.getWindowManager();
        DisplayMetrics dm = activity.getResources().getDisplayMetrics();
        this.dp = Math.max(1f, dm.density);
        this.bridge = new NativeModMenuBridge(activity, () -> main.post(() -> {
            if (open && currentTab == TopTab.ITEMS) {
                renderItemsGrid();
                renderItemDetail();
            }
        }));
        buildPanelUi();
        if (bridge instanceof NativeModMenuBridge) {
            final NativeModMenuBridge nb = (NativeModMenuBridge) bridge;
            for (long ms : new long[]{1500L, 4500L, 9000L}) {
                main.postDelayed(() -> {
                    if (!closed) worker.execute(nb::syncNativeState);
                }, ms);
            }
        }
    }

    private void notifyNativeOpen(boolean isOpen) {
        try {
            com.aure.totk.TotkActivity.nativeModMenuOpen(isOpen);
        } catch (LinkageError ignored) {
        }
    }

    public boolean isOpen() {
        return open;
    }

    public void toggle() {
        if (closed) return;
        if (open) dismiss();
        else showPanel();
    }

    public void dismiss() {
        if (!open) return;
        open = false;
        notifyNativeOpen(false);
        main.removeCallbacks(autoRefreshTask);
        if (scrimRoot != null) {
            scrimRoot.setVisibility(View.GONE);
        }
    }

    public void resume() {
        if (closed) return;
        if (bridge instanceof NativeModMenuBridge) {
            final NativeModMenuBridge nb = (NativeModMenuBridge) bridge;
            worker.execute(nb::syncNativeState);
        }
        if (open) {
            attachPanelWindow();
            notifyNativeOpen(true);
            if (scrimRoot != null) scrimRoot.setVisibility(View.VISIBLE);
            main.removeCallbacks(autoRefreshTask);
            main.post(autoRefreshTask);
        }
    }

    public void pause() {
        notifyNativeOpen(false);
        main.removeCallbacks(autoRefreshTask);
        main.removeCallbacks(retryAttachPanelTask);
        detachPanelWindow();
    }

    public void close() {
        closed = true;
        open = false;
        notifyNativeOpen(false);
        main.removeCallbacksAndMessages(null);
        detachPanelWindow();
        bridge.close();
        worker.shutdownNow();
    }

    private void showPanel() {
        if (closed) return;
        open = true;
        notifyNativeOpen(true);
        attachPanelWindow();
        if (scrimRoot != null) {
            scrimRoot.setVisibility(View.VISIBLE);
            scrimRoot.bringToFront();
        }
        renderActiveTab();
        refreshAsync(true);
        main.removeCallbacks(autoRefreshTask);
        main.postDelayed(autoRefreshTask, 1000L);
    }

    private void attachPanelWindow() {
        if (closed || panelAttached || scrimRoot == null) return;
        View decor = activity.getWindow() != null ? activity.getWindow().getDecorView() : null;
        if (decor == null || decor.getWindowToken() == null) {
            main.removeCallbacks(retryAttachPanelTask);
            main.postDelayed(retryAttachPanelTask, 120L);
            return;
        }
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_PANEL,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        lp.token = decor.getWindowToken();
        lp.gravity = Gravity.CENTER;
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        try {
            wm.addView(scrimRoot, lp);
            panelAttached = true;
        } catch (RuntimeException ignored) {
            panelAttached = false;
            main.removeCallbacks(retryAttachPanelTask);
            main.postDelayed(retryAttachPanelTask, 200L);
        }
    }

    private void detachPanelWindow() {
        if (panelAttached && scrimRoot != null) {
            try {
                wm.removeViewImmediate(scrimRoot);
            } catch (RuntimeException ignored) {
            }
            panelAttached = false;
        }
    }

    // -------------------------------------------------------------------------
    // Main Overlay Frame
    // -------------------------------------------------------------------------

    private void buildPanelUi() {
        scrimRoot = new FrameLayout(activity);
        scrimRoot.setBackgroundColor(COL_SCRIM);
        scrimRoot.setVisibility(View.GONE);
        scrimRoot.setClickable(true);
        scrimRoot.setOnClickListener(v -> dismiss());

        DisplayMetrics dm = activity.getResources().getDisplayMetrics();
        int screenW = Math.max(dm.widthPixels, dm.heightPixels);
        int screenH = Math.min(dm.widthPixels, dm.heightPixels);
        int panelW = Math.min(Math.round(screenW * 0.86f), px(820));
        int panelH = Math.min(Math.round(screenH * 0.86f), px(455));

        panelRoot = new LinearLayout(activity);
        panelRoot.setOrientation(LinearLayout.VERTICAL);
        panelRoot.setBackground(roundRect(COL_GLASS, COL_BORDER, 1.2f, 10, 10, 10, 10));
        panelRoot.setPadding(px(16), px(10), px(16), px(10));
        panelRoot.setClickable(true);
        panelRoot.setOnClickListener(v -> {}); // absorb clicks inside menu

        FrameLayout.LayoutParams panelLp = new FrameLayout.LayoutParams(panelW, panelH, Gravity.CENTER);
        scrimRoot.addView(panelRoot, panelLp);

        panelRoot.addView(buildHeaderBar(), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Inner framed content box matching screenshot hairline frame
        LinearLayout innerFrame = new LinearLayout(activity);
        innerFrame.setOrientation(LinearLayout.VERTICAL);
        innerFrame.setBackground(roundRect(COL_GLASS_INNER, COL_BORDER_DIM, 1.0f, 6, 6, 6, 6));
        innerFrame.setPadding(px(12), px(10), px(12), px(8));
        LinearLayout.LayoutParams innerLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        innerLp.topMargin = px(6);
        panelRoot.addView(innerFrame, innerLp);

        contentHost = new FrameLayout(activity);
        innerFrame.addView(contentHost, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        innerFrame.addView(buildFooterBar(), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private View buildHeaderBar() {
        FrameLayout bar = new FrameLayout(activity);
        bar.setPadding(px(2), 0, px(2), px(2));

        // Left: Sparkle + Title
        LinearLayout titleRow = new LinearLayout(activity);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView star = new TextView(activity);
        star.setText("\u2726");
        star.setTextColor(COL_GOLD);
        star.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        star.setPadding(0, 0, px(8), 0);
        TextView title = new TextView(activity);
        title.setText("Mod menu");
        title.setTextColor(COL_TEXT);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        titleRow.addView(star);
        titleRow.addView(title);
        bar.addView(titleRow, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.START | Gravity.CENTER_VERTICAL));

        // Center: 4 properly sized horizontal icon + label tabs with diamond pip below active tab
        LinearLayout tabsRow = new LinearLayout(activity);
        tabsRow.setOrientation(LinearLayout.HORIZONTAL);
        tabsRow.setGravity(Gravity.CENTER);
        TopTab[] tabs = TopTab.values();
        String[] labels = {"Rupees", "Items", "Player", "Map"};
        int[] iconKinds = {0, 1, 2, 3};
        for (int i = 0; i < tabs.length; i++) {
            final TopTab t = tabs[i];
            LinearLayout holder = new LinearLayout(activity);
            holder.setOrientation(LinearLayout.VERTICAL);
            holder.setGravity(Gravity.CENTER_HORIZONTAL);
            LinearLayout.LayoutParams hlp = marginLp(px(3), 0, px(3), 0);

            LinearLayout btn = new LinearLayout(activity);
            btn.setOrientation(LinearLayout.HORIZONTAL);
            btn.setGravity(Gravity.CENTER);
            btn.setMinimumWidth(px(74));
            btn.setPadding(px(10), px(6), px(10), px(6));
            btn.setClickable(true);
            btn.setFocusable(false);

            ImageView iv = new ImageView(activity);
            iv.setImageDrawable(new TabIconDrawable(iconKinds[i], COL_TEXT));
            LinearLayout.LayoutParams ivLp = new LinearLayout.LayoutParams(px(16), px(16));
            ivLp.rightMargin = px(6);

            TextView tv = new TextView(activity);
            tv.setText(labels[i]);
            tv.setTextColor(COL_TEXT);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            tv.setTypeface(Typeface.DEFAULT_BOLD);
            tv.setSingleLine(true);

            btn.addView(iv, ivLp);
            btn.addView(tv, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            btn.setOnClickListener(v -> {
                currentTab = t;
                renderActiveTab();
            });

            View pip = new View(activity);
            pip.setBackground(new DiamondPipDrawable(COL_GOLD));
            LinearLayout.LayoutParams pipLp = new LinearLayout.LayoutParams(px(7), px(7));
            pipLp.topMargin = px(2);

            topTabViews[i] = btn;
            topTabPips[i] = pip;
            holder.addView(btn, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            holder.addView(pip, pipLp);
            tabsRow.addView(holder, hlp);
        }
        bar.addView(tabsRow, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER));

        return bar;
    }

    private View buildFooterBar() {
        LinearLayout wrap = new LinearLayout(activity);
        wrap.setOrientation(LinearLayout.VERTICAL);

        View divider = new View(activity);
        divider.setBackgroundColor(COL_BORDER_DIM);
        LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, px(0.8f)));
        divLp.topMargin = px(4);
        divLp.bottomMargin = px(6);
        wrap.addView(divider, divLp);

        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        statusDot = new View(activity);
        statusDot.setBackground(roundRect(COL_TEAL, 0, 0, 4, 4, 4, 4));
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(px(5), px(5));
        dotLp.rightMargin = px(8);

        statusBanner = new TextView(activity);
        statusBanner.setTextColor(COL_MUTED);
        statusBanner.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        statusBanner.setText("Tap an amount to add it");
        statusBanner.setSingleLine(true);
        statusBanner.setEllipsize(TextUtils.TruncateAt.END);

        LinearLayout closeBtn = new LinearLayout(activity);
        closeBtn.setOrientation(LinearLayout.HORIZONTAL);
        closeBtn.setGravity(Gravity.CENTER_VERTICAL);
        closeBtn.setPadding(px(12), px(4), px(6), px(4));
        closeBtn.setClickable(true);
        closeBtn.setOnClickListener(v -> dismiss());
        TextView xMark = new TextView(activity);
        xMark.setText("\u2715");
        xMark.setTextColor(COL_TEXT);
        xMark.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        xMark.setPadding(0, 0, px(6), 0);
        TextView closeTxt = new TextView(activity);
        closeTxt.setText("Close");
        closeTxt.setTextColor(COL_TEXT);
        closeTxt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        closeTxt.setTypeface(Typeface.DEFAULT_BOLD);
        closeBtn.addView(xMark);
        closeBtn.addView(closeTxt);

        TextView padHint = new TextView(activity);
        padHint.setText("LB/RB Tabs \u00b7 D-Pad Move \u00b7 A Select \u00b7 B Close");
        padHint.setTextColor(0x99B8C0AE);
        padHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
        padHint.setPadding(0, 0, px(12), 0);

        row.addView(statusDot, dotLp);
        row.addView(statusBanner, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(padHint);
        row.addView(closeBtn);
        wrap.addView(row);
        return wrap;
    }

    private void showBanner(String message, boolean warn) {
        if (statusBanner == null) return;
        statusBanner.setText(message != null ? message : "");
        statusBanner.setTextColor(warn ? COL_WARN : 0xFFB8F5A6);
        if (statusDot != null) {
            statusDot.setBackground(roundRect(warn ? COL_WARN : 0xFF8BE28B, 0, 0, 4, 4, 4, 4));
        }
    }

    private void renderActiveTab() {
        for (int i = 0; i < TopTab.values().length; i++) {
            boolean active = (currentTab.ordinal() == i);
            topTabViews[i].setBackground(active
                    ? roundRect(COL_CARD_ACTIVE, COL_BORDER_GLOW, 1.1f, 6, 6, 6, 6)
                    : roundRect(0x00000000, 0x00000000, 0, 6, 6, 6, 6));
            topTabPips[i].setVisibility(active ? View.VISIBLE : View.INVISIBLE);
        }
        contentHost.removeAllViews();
        if (currentTab == TopTab.RUPEES) {
            contentHost.addView(buildRupeesView(), new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            updateRupeeText();
            showBanner("Tap an amount to add it", false);
        } else if (currentTab == TopTab.ITEMS) {
            contentHost.addView(buildItemsView(), new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            renderItemsGrid();
            renderItemDetail();
            showBanner("Select an item and tap Add", false);
        } else if (currentTab == TopTab.PLAYER) {
            contentHost.addView(buildPlayerView(), new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            showBanner("Locks stay on after you close the menu, until you turn them off or the game closes.", false);
        } else {
            contentHost.addView(buildMapView(), new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            ensureMapLoaded();
            refreshMapStampCount();
            showBanner("Tap any card to stamp ALL variants on your Purah Pad map \u00b7 ZL/ZR Layer \u00b7 X Clear Mod", false);
        }
    }

    // -------------------------------------------------------------------------
    // Tab 1: Rupees
    // -------------------------------------------------------------------------

    private View buildRupeesView() {
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setPadding(px(16), px(8), px(16), px(8));

        // Emerald Rupee inside gold-olive ring matching screenshot 1
        FrameLayout ringWrap = new FrameLayout(activity);
        ringWrap.setBackground(roundRect(0x28101812, COL_GOLD, 1.3f, 40, 40, 40, 40));
        ImageView gem = new ImageView(activity);
        gem.setImageDrawable(new RupeeGemDrawable());
        ringWrap.addView(gem, new FrameLayout.LayoutParams(px(40), px(40), Gravity.CENTER));
        LinearLayout.LayoutParams ringLp = new LinearLayout.LayoutParams(px(68), px(68));
        ringLp.bottomMargin = px(12);
        root.addView(ringWrap, ringLp);

        rupeeTitleView = new TextView(activity);
        rupeeTitleView.setTextColor(COL_TEXT);
        rupeeTitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f);
        rupeeTitleView.setTypeface(Typeface.DEFAULT_BOLD);
        rupeeTitleView.setGravity(Gravity.CENTER);
        root.addView(rupeeTitleView);

        TextView sub = new TextView(activity);
        sub.setText("A wallet holds up to 999,999");
        sub.setTextColor(COL_MUTED);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        sub.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = px(3);
        subLp.bottomMargin = px(20);
        root.addView(sub, subLp);

        LinearLayout btnRow = new LinearLayout(activity);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.CENTER);
        String[] labels = {"+100", "+1,000", "+10,000", "Max"};
        int[] deltas = {100, 1000, 10000, 999999};
        boolean[] isMax = {false, false, false, true};
        for (int i = 0; i < labels.length; i++) {
            final int delta = deltas[i];
            final boolean maxFlag = isMax[i];
            TextView b = new TextView(activity);
            b.setText(labels[i]);
            b.setTextColor(COL_TEXT);
            b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            b.setTypeface(Typeface.DEFAULT_BOLD);
            b.setGravity(Gravity.CENTER);
            b.setBackground(roundRect(COL_CARD, COL_BORDER, 1.1f, 6, 6, 6, 6));
            b.setPadding(px(14), px(10), px(14), px(10));
            b.setClickable(true);
            b.setOnClickListener(v -> runBridgeAction(() -> bridge.addRupees(delta, maxFlag)));
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(px(96), ViewGroup.LayoutParams.WRAP_CONTENT);
            blp.setMargins(px(6), 0, px(6), 0);
            rupeeBtns[i] = b;
            btnRow.addView(b, blp);
        }
        styleRupeeFocus();
        root.addView(btnRow);
        return root;
    }

    private void styleRupeeFocus() {
        for (int i = 0; i < rupeeBtns.length; i++) {
            TextView b = rupeeBtns[i];
            if (b == null) continue;
            boolean foc = (i == rupeeFocusIdx);
            b.setBackground(foc
                    ? roundRect(COL_CARD_ACTIVE, COL_BORDER_GLOW, 1.8f, 6, 6, 6, 6)
                    : roundRect(COL_CARD, COL_BORDER, 1.1f, 6, 6, 6, 6));
            b.setTextColor(foc ? COL_GOLD : COL_TEXT);
        }
    }

    private void updateRupeeText() {
        if (rupeeTitleView == null) return;
        if (lastSnapshot != null && lastSnapshot.ready && lastSnapshot.rupees >= 0) {
            String formatted = NumberFormat.getIntegerInstance(Locale.US).format(lastSnapshot.rupees);
            rupeeTitleView.setText("Rupees: " + formatted);
        } else {
            rupeeTitleView.setText("Rupees: --");
        }
    }

    // -------------------------------------------------------------------------
    // Tab 2: Items
    // -------------------------------------------------------------------------

    private View buildItemsView() {
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);

        // Sub-tabs row: Categories on left + Have / All filter on right
        LinearLayout topBar = new LinearLayout(activity);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(0, 0, 0, px(6));

        HorizontalScrollView catScroll = new HorizontalScrollView(activity);
        catScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout catRow = new LinearLayout(activity);
        catRow.setOrientation(LinearLayout.HORIZONTAL);
        ModMenuBridge.Category[] cats = ModMenuBridge.Category.values();
        for (int i = 0; i < cats.length; i++) {
            final ModMenuBridge.Category cat = cats[i];
            TextView tv = new TextView(activity);
            tv.setText(cat.label);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            tv.setTypeface(Typeface.DEFAULT_BOLD);
            tv.setPadding(px(10), px(5), px(10), px(5));
            tv.setClickable(true);
            tv.setOnClickListener(v -> {
                currentCategory = cat;
                selectedItem = null;
                styleItemsSubTabs();
                renderItemsGrid();
                renderItemDetail();
            });
            catButtons[i] = tv;
            LinearLayout.LayoutParams clp = marginLp(0, 0, px(4), 0);
            catRow.addView(tv, clp);
        }
        catScroll.addView(catRow);
        topBar.addView(catScroll, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        haveFilterBtn = new TextView(activity);
        haveFilterBtn.setText("Have");
        haveFilterBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        haveFilterBtn.setTypeface(Typeface.DEFAULT_BOLD);
        haveFilterBtn.setPadding(px(9), px(4), px(9), px(4));
        haveFilterBtn.setClickable(true);
        haveFilterBtn.setOnClickListener(v -> {
            onlyOwned = true;
            styleItemsSubTabs();
            renderItemsGrid();
            renderItemDetail();
        });

        allFilterBtn = new TextView(activity);
        allFilterBtn.setText("All");
        allFilterBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        allFilterBtn.setTypeface(Typeface.DEFAULT_BOLD);
        allFilterBtn.setPadding(px(9), px(4), px(9), px(4));
        allFilterBtn.setClickable(true);
        allFilterBtn.setOnClickListener(v -> {
            onlyOwned = false;
            styleItemsSubTabs();
            renderItemsGrid();
            renderItemDetail();
        });
        topBar.addView(haveFilterBtn, marginLp(px(6), 0, px(3), 0));
        topBar.addView(allFilterBtn);
        root.addView(topBar);

        styleItemsSubTabs();

        // Split: Left item grid + Right detail card
        LinearLayout split = new LinearLayout(activity);
        split.setOrientation(LinearLayout.HORIZONTAL);

        ScrollView gridScroll = new ScrollView(activity);
        gridScroll.setFillViewport(false);
        itemsGrid = new GridLayout(activity);
        itemsGrid.setColumnCount(5);
        gridScroll.addView(itemsGrid, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams leftLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.62f);
        leftLp.rightMargin = px(8);
        split.addView(gridScroll, leftLp);

        LinearLayout detailCard = new LinearLayout(activity);
        detailCard.setOrientation(LinearLayout.VERTICAL);
        detailCard.setBackground(roundRect(COL_GLASS_INNER, COL_BORDER_DIM, 1f, 6, 6, 6, 6));
        detailCard.setPadding(px(14), px(12), px(14), px(12));

        detailTitle = new TextView(activity);
        detailTitle.setTextColor(COL_TEXT);
        detailTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        detailTitle.setTypeface(Typeface.DEFAULT_BOLD);
        detailTitle.setSingleLine(true);
        detailTitle.setEllipsize(TextUtils.TruncateAt.END);
        detailCard.addView(detailTitle);

        detailOwned = new TextView(activity);
        detailOwned.setTextColor(COL_MUTED);
        detailOwned.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        LinearLayout.LayoutParams ownLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ownLp.topMargin = px(2);
        detailCard.addView(detailOwned, ownLp);

        FrameLayout centerWrap = new FrameLayout(activity);
        FrameLayout iconRing = new FrameLayout(activity);
        iconRing.setBackground(roundRect(0x28101812, COL_GOLD, 1.2f, 52, 52, 52, 52));
        detailIcon = new ImageView(activity);
        detailIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        iconRing.addView(detailIcon, new FrameLayout.LayoutParams(px(58), px(58), Gravity.CENTER));
        centerWrap.addView(iconRing, new FrameLayout.LayoutParams(px(86), px(86), Gravity.CENTER));
        detailCard.addView(centerWrap, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        detailAddBtn = new TextView(activity);
        detailAddBtn.setText("Add");
        detailAddBtn.setTextColor(COL_TEXT);
        detailAddBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        detailAddBtn.setTypeface(Typeface.DEFAULT_BOLD);
        detailAddBtn.setGravity(Gravity.CENTER);
        detailAddBtn.setPadding(px(12), px(9), px(12), px(9));
        detailAddBtn.setBackground(roundRect(COL_CARD, COL_BORDER_GLOW, 1.1f, 6, 6, 6, 6));
        detailAddBtn.setClickable(true);
        detailAddBtn.setOnClickListener(v -> {
            final ModMenuBridge.ItemEntry item = selectedItem;
            final ModMenuBridge.SnapshotState snap = lastSnapshot;
            if (item == null) {
                showBanner("Select an item first", true);
                return;
            }
            runBridgeAction(() -> bridge.addItem(item, snap));
        });
        detailCard.addView(detailAddBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        quickAddRow = new LinearLayout(activity);
        quickAddRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams qrlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        qrlp.topMargin = px(5);
        int[] qAmts = {50, 100, 970};
        String[] qLabels = {"+50", "+100", "\u00d7970"};
        for (int qi = 0; qi < qAmts.length; qi++) {
            final int amt = qAmts[qi];
            TextView qb = new TextView(activity);
            qb.setText(qLabels[qi]);
            qb.setTextColor(COL_TEXT);
            qb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            qb.setTypeface(Typeface.DEFAULT_BOLD);
            qb.setGravity(Gravity.CENTER);
            qb.setPadding(px(4), px(6), px(4), px(6));
            qb.setBackground(roundRect(COL_CARD, COL_BORDER_DIM, 0.9f, 5, 5, 5, 5));
            qb.setClickable(true);
            qb.setOnClickListener(v -> {
                final ModMenuBridge.ItemEntry item = selectedItem;
                final ModMenuBridge.SnapshotState snap = lastSnapshot;
                if (item == null) {
                    showBanner("Select an item first", true);
                    return;
                }
                int count = amt;
                if (amt == 970 && ("Item_Ore_M".equals(item.actorId) || "Item_Ore_L".equals(item.actorId))) {
                    count = 909990;
                }
                final int finalCount = count;
                runBridgeAction(() -> bridge.addItemCount(item, finalCount, snap));
            });
            LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (qi > 0) qlp.leftMargin = px(4);
            quickAddRow.addView(qb, qlp);
        }
        detailCard.addView(quickAddRow, qrlp);

        split.addView(detailCard, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.38f));
        root.addView(split, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return root;
    }

    private void styleItemsSubTabs() {
        ModMenuBridge.Category[] cats = ModMenuBridge.Category.values();
        for (int i = 0; i < cats.length; i++) {
            boolean active = (cats[i] == currentCategory);
            TextView tv = catButtons[i];
            if (tv == null) continue;
            tv.setTextColor(active ? COL_TEXT : COL_MUTED);
            tv.setBackground(active
                    ? roundRect(COL_CARD_ACTIVE, COL_BORDER_GLOW, 1f, 6, 6, 6, 6)
                    : roundRect(0x00000000, 0x00000000, 0, 6, 6, 6, 6));
        }
        if (haveFilterBtn != null) {
            haveFilterBtn.setTextColor(onlyOwned ? COL_TEXT : COL_MUTED);
            haveFilterBtn.setBackground(onlyOwned
                    ? roundRect(COL_CARD_ACTIVE, COL_BORDER_GLOW, 1f, 5, 5, 5, 5)
                    : roundRect(COL_CARD, COL_BORDER_DIM, 0.8f, 5, 5, 5, 5));
        }
        if (allFilterBtn != null) {
            allFilterBtn.setTextColor(!onlyOwned ? COL_TEXT : COL_MUTED);
            allFilterBtn.setBackground(!onlyOwned
                    ? roundRect(COL_CARD_ACTIVE, COL_BORDER_GLOW, 1f, 5, 5, 5, 5)
                    : roundRect(COL_CARD, COL_BORDER_DIM, 0.8f, 5, 5, 5, 5));
        }
    }

    private void renderItemsGrid() {
        if (itemsGrid == null) return;
        itemsGrid.removeAllViews();
        List<ModMenuBridge.ItemEntry> items = bridge.itemsFor(currentCategory, onlyOwned, lastSnapshot);
        if (items.isEmpty()) {
            selectedItem = null;
            TextView empty = new TextView(activity);
            empty.setText(onlyOwned ? "No owned items in this category" : "No items");
            empty.setTextColor(COL_MUTED);
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            empty.setPadding(px(12), px(24), px(12), px(12));
            itemsGrid.addView(empty);
            return;
        }
        boolean keepSelected = false;
        if (selectedItem != null) {
            for (ModMenuBridge.ItemEntry e : items) {
                if (e.actorId.equals(selectedItem.actorId)) {
                    selectedItem = e;
                    keepSelected = true;
                    break;
                }
            }
        }
        if (!keepSelected) selectedItem = items.get(0);

        for (final ModMenuBridge.ItemEntry item : items) {
            boolean isSel = selectedItem != null && selectedItem.actorId.equals(item.actorId);
            LinearLayout cell = new LinearLayout(activity);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER_HORIZONTAL);
            cell.setPadding(px(5), px(6), px(5), px(5));
            cell.setClickable(true);
            cell.setBackground(isSel
                    ? roundRect(0x36A7BA68, COL_BORDER_GLOW, 1.4f, 6, 6, 6, 6)
                    : roundRect(0x30101712, COL_BORDER_DIM, 0.7f, 6, 6, 6, 6));

            ImageView iv = new ImageView(activity);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            String label = bridge.resolveItemName(item);
            Bitmap bmp = bridge.itemIcon(item.actorId);
            if (bmp != null) iv.setImageBitmap(bmp);
            else iv.setImageDrawable(new ItemFallbackDrawable(label, item.category));
            cell.addView(iv, new LinearLayout.LayoutParams(px(36), px(36)));

            TextView nameTv = new TextView(activity);
            nameTv.setText(label);
            nameTv.setTextColor(isSel ? COL_GOLD : COL_TEXT);
            nameTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
            nameTv.setGravity(Gravity.CENTER);
            nameTv.setMaxLines(2);
            nameTv.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            nlp.topMargin = px(3);
            cell.addView(nameTv, nlp);

            ModMenuBridge.OwnedInfo owned = lastSnapshot != null ? lastSnapshot.ownedByActor.get(item.actorId) : null;
            if (owned != null && owned.totalCount > 0) {
                TextView qty = new TextView(activity);
                qty.setText(item.category.stackable ? "x" + owned.totalCount : owned.slotsUsed + " owned");
                qty.setTextColor(COL_TEAL);
                qty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f);
                qty.setTypeface(Typeface.DEFAULT_BOLD);
                cell.addView(qty);
            }

            cell.setOnClickListener(v -> {
                selectedItem = item;
                renderItemsGrid();
                renderItemDetail();
            });

            GridLayout.LayoutParams glp = new GridLayout.LayoutParams();
            glp.width = 0;
            glp.columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f);
            glp.setMargins(px(3), px(3), px(3), px(3));
            itemsGrid.addView(cell, glp);
        }
    }

    private void renderItemDetail() {
        if (detailTitle == null) return;
        if (selectedItem == null) {
            detailTitle.setText("No item selected");
            detailOwned.setText("");
            detailIcon.setImageDrawable(null);
            detailAddBtn.setText("Add");
            if (quickAddRow != null) quickAddRow.setVisibility(View.GONE);
            return;
        }
        String label = bridge.resolveItemName(selectedItem);
        detailTitle.setText(label);
        ModMenuBridge.OwnedInfo owned = lastSnapshot != null ? lastSnapshot.ownedByActor.get(selectedItem.actorId) : null;
        if (owned == null || owned.totalCount <= 0) {
            detailOwned.setText("You have none");
        } else if (selectedItem.category.stackable) {
            detailOwned.setText("Owned: x" + owned.totalCount);
        } else {
            detailOwned.setText("Owned: " + owned.slotsUsed + " in pouch");
        }
        Bitmap bmp = bridge.itemIcon(selectedItem.actorId);
        if (bmp != null) detailIcon.setImageBitmap(bmp);
        else detailIcon.setImageDrawable(new ItemFallbackDrawable(label, selectedItem.category));
        detailAddBtn.setText(selectedItem.defaultAdd > 1 ? "Add (+" + selectedItem.defaultAdd + ")" : "Add");
        if (quickAddRow != null) {
            quickAddRow.setVisibility(selectedItem.category.stackable ? View.VISIBLE : View.GONE);
        }
    }

    // -------------------------------------------------------------------------
    // Tab 3: Player (Locks + Extra Tweaks)
    // -------------------------------------------------------------------------

    private View buildPlayerView() {
        playerRows.clear();
        playerScroll = new ScrollView(activity);
        playerScroll.setFillViewport(true);
        playerScroll.setClipToPadding(false);
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(px(4), px(2), px(4), px(18));

        final ModMenuBridge.LocksState locks = bridge.currentLocks();
        final ModMenuBridge.TweaksState tweaks = bridge.currentTweaks();

        body.addView(makeSectionTitle("Locks"));

        View r0 = makeToggleRow(
                "Health lock",
                "Blocks damage and refills hearts to full in real time.",
                locks.healthLock,
                bridge.isHookVerified("health_lock"),
                checked -> {
                    locks.healthLock = checked;
                    runBridgeAction(() -> bridge.applyLocks(locks));
                });
        playerRows.add(r0); body.addView(r0);

        View r1 = makeToggleRow(
                "No gloom damage",
                "Prevents gloom from breaking hearts and clears broken hearts.",
                locks.noGloomDamage,
                bridge.isHookVerified("no_gloom"),
                checked -> {
                    locks.noGloomDamage = checked;
                    runBridgeAction(() -> bridge.applyLocks(locks));
                });
        playerRows.add(r1); body.addView(r1);

        View r2 = makeToggleRow(
                "Infinite stamina",
                "Keeps the stamina wheel full while running, climbing, and gliding.",
                locks.infiniteStamina,
                bridge.isHookVerified("stamina_lock"),
                checked -> {
                    locks.infiniteStamina = checked;
                    runBridgeAction(() -> bridge.applyLocks(locks));
                });
        playerRows.add(r2); body.addView(r2);

        View r3 = makeToggleRow(
                "Infinite Zonai battery",
                "Keeps Link's Zonai energy cell full during device use.",
                locks.infiniteZonaiBattery,
                bridge.isHookVerified("battery_lock"),
                checked -> {
                    locks.infiniteZonaiBattery = checked;
                    runBridgeAction(() -> bridge.applyLocks(locks));
                });
        playerRows.add(r3); body.addView(r3);

        View r4 = makeToggleRow(
                "Unbreakable weapons",
                "Keeps weapons, bows, and shields at full durability in combat and pouch.",
                locks.unbreakableWeapons,
                bridge.isHookVerified("unbreakable_weapons"),
                checked -> {
                    locks.unbreakableWeapons = checked;
                    runBridgeAction(() -> bridge.applyLocks(locks));
                });
        playerRows.add(r4); body.addView(r4);

        View r5 = makeToggleRow(
                "Infinite Zonai device durability",
                "Prevents wings and Zonai devices from blinking or despawning.",
                locks.infiniteZonaiDurability,
                bridge.isHookVerified("zonai_device_durability"),
                checked -> {
                    locks.infiniteZonaiDurability = checked;
                    runBridgeAction(() -> bridge.applyLocks(locks));
                });
        playerRows.add(r5); body.addView(r5);

        LinearLayout tweaksHeader = new LinearLayout(activity);
        tweaksHeader.setOrientation(LinearLayout.HORIZONTAL);
        tweaksHeader.setGravity(Gravity.CENTER_VERTICAL);
        tweaksHeader.setPadding(0, px(12), 0, px(4));
        tweaksHeader.addView(makeSectionTitle("Extra Tweaks"));
        TextView verTag = makeHookBadge(bridge.isHookVerified("damage_multiplier"));
        LinearLayout.LayoutParams tagLp = marginLp(px(8), 0, 0, px(5));
        tweaksHeader.addView(verTag, tagLp);
        body.addView(tweaksHeader);

        // Damage Multiplier Selector (mutually exclusive)
        LinearLayout dmgCard = new LinearLayout(activity);
        playerDmgCard = dmgCard;
        dmgCard.setOrientation(LinearLayout.VERTICAL);
        dmgCard.setBackground(roundRect(COL_CARD, COL_BORDER_DIM, 0.8f, 6, 6, 6, 6));
        dmgCard.setPadding(px(12), px(8), px(12), px(10));

        TextView dmgTitle = new TextView(activity);
        dmgTitle.setText("Damage Multiplier");
        dmgTitle.setTextColor(COL_TEXT);
        dmgTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        dmgTitle.setTypeface(Typeface.DEFAULT_BOLD);
        dmgCard.addView(dmgTitle);

        TextView dmgSub = new TextView(activity);
        dmgSub.setText("Scales Link's attack damage live (use D-Pad Left/Right on controller).");
        dmgSub.setTextColor(COL_MUTED);
        dmgSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        dmgSub.setPadding(0, px(1), 0, px(6));
        dmgCard.addView(dmgSub);

        LinearLayout dmgRow = new LinearLayout(activity);
        dmgRow.setOrientation(LinearLayout.HORIZONTAL);
        String[] dmgLabels = {"1x (Default)", "2x", "4x", "10x", "30x"};
        for (int i = 0; i < dmgMultValues.length; i++) {
            final int mult = dmgMultValues[i];
            TextView pill = new TextView(activity);
            pill.setText(dmgLabels[i]);
            pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            pill.setTypeface(Typeface.DEFAULT_BOLD);
            pill.setGravity(Gravity.CENTER);
            pill.setPadding(px(10), px(6), px(10), px(6));
            pill.setClickable(true);
            pill.setOnClickListener(v -> {
                tweaks.damageMultiplier = mult;
                styleDmgPills(tweaks.damageMultiplier);
                runBridgeAction(() -> bridge.applyTweaks(tweaks));
            });
            dmgButtons[i] = pill;
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, i == 0 ? 1.4f : 1f);
            plp.setMargins(i == 0 ? 0 : px(4), 0, 0, 0);
            dmgRow.addView(pill, plp);
        }
        styleDmgPills(tweaks.damageMultiplier);
        dmgCard.addView(dmgRow);
        LinearLayout.LayoutParams dmgCardLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dmgCardLp.bottomMargin = px(6);
        playerRows.add(dmgCard);
        body.addView(dmgCard, dmgCardLp);

        // Movement Speed Selector (1x / 2x / 3x — verified 1.4.3 0x0047E09C hook affects Run, Swim & Climb)
        LinearLayout speedCard = new LinearLayout(activity);
        playerSpeedCard = speedCard;
        speedCard.setOrientation(LinearLayout.VERTICAL);
        speedCard.setBackground(roundRect(COL_CARD, COL_BORDER_DIM, 0.8f, 6, 6, 6, 6));
        speedCard.setPadding(px(12), px(8), px(12), px(10));

        TextView speedTitle = new TextView(activity);
        speedTitle.setText("Movement Speed (Run · Swim · Climb)");
        speedTitle.setTextColor(COL_TEXT);
        speedTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        speedTitle.setTypeface(Typeface.DEFAULT_BOLD);
        speedCard.addView(speedTitle);

        TextView speedSub = new TextView(activity);
        speedSub.setText("Uses verified 1.4.3 global speed hook (0x0047E09C). Separate Run/Swim/Climb 1.4.3 offsets are unavailable.");
        speedSub.setTextColor(COL_MUTED);
        speedSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.2f);
        speedSub.setPadding(0, px(1), 0, px(6));
        speedCard.addView(speedSub);

        LinearLayout speedRow = new LinearLayout(activity);
        speedRow.setOrientation(LinearLayout.HORIZONTAL);
        String[] speedLabels = {"1x (Default)", "2x", "3x"};
        for (int i = 0; i < moveSpeedValues.length; i++) {
            final int sp = moveSpeedValues[i];
            TextView pill = new TextView(activity);
            pill.setText(speedLabels[i]);
            pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            pill.setTypeface(Typeface.DEFAULT_BOLD);
            pill.setGravity(Gravity.CENTER);
            pill.setPadding(px(10), px(6), px(10), px(6));
            pill.setClickable(true);
            pill.setOnClickListener(v -> {
                tweaks.moveSpeedMult = sp;
                tweaks.swimSpeed2x = sp >= 2;
                styleSpeedPills(tweaks.moveSpeedMult);
                runBridgeAction(() -> bridge.applyTweaks(tweaks));
            });
            moveSpeedButtons[i] = pill;
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, i == 0 ? 1.4f : 1f);
            plp.setMargins(i == 0 ? 0 : px(4), 0, 0, 0);
            speedRow.addView(pill, plp);
        }
        styleSpeedPills(tweaks.moveSpeedMult);
        speedCard.addView(speedRow);
        LinearLayout.LayoutParams speedCardLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        speedCardLp.bottomMargin = px(6);
        playerRows.add(speedCard);
        body.addView(speedCard, speedCardLp);

        View r8 = makeToggleRow(
                "High Jump",
                "Increases vertical jump height while keeping normal air control.",
                tweaks.highJump,
                bridge.isHookVerified("high_jump"),
                checked -> {
                    tweaks.highJump = checked;
                    runBridgeAction(() -> bridge.applyTweaks(tweaks));
                });
        playerRows.add(r8); body.addView(r8);

        View r9 = makeToggleRow(
                "Faster Gliding",
                "Hold A while gliding for 2x glide speed (normal jump/glide when released).",
                tweaks.fastGlide,
                bridge.isHookVerified("fast_glide"),
                checked -> {
                    tweaks.fastGlide = checked;
                    runBridgeAction(() -> bridge.applyTweaks(tweaks));
                });
        playerRows.add(r9); body.addView(r9);

        View r10 = makeToggleRow(
                "No Fog (Distance Haze)",
                "Defaults off. Toggles 0x67FCC4 haze multiplier; Depths cavern mist is separate.",
                tweaks.noFog,
                bridge.isHookVerified("no_fog"),
                checked -> {
                    tweaks.noFog = checked;
                    runBridgeAction(() -> bridge.applyNoFog(checked));
                });
        playerRows.add(r10); body.addView(r10);

        // Progress-safe Easy Start Pack (bulk unlocks without touching shrine/sage/story progress)
        body.addView(makeSectionTitle("Easy Start Pack (Progress-Safe)"));
        TextView packNote = new TextView(activity);
        packNote.setText("Only adds missing items or raises counts. Never touches Lights of Blessing, Sage's Wills, Sages, Purah Pad, Paraglider, shrines, hearts, or stamina. Auto-patches progress.sav on next launch.");
        packNote.setTextColor(COL_MUTED);
        packNote.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.2f);
        packNote.setPadding(px(4), 0, px(4), px(4));
        body.addView(packNote);

        View pArmor = makeActionRow(
                "Unlock Armor Pack (76 pieces)",
                "Adds missing armor pieces in default undyed color. Skips pieces you already own.",
                "Apply",
                () -> bridge.grantPack("armor"));
        playerRows.add(pArmor); body.addView(pArmor);

        View pMats = makeActionRow(
                "Fill Materials (251 items)",
                "Sets materials to at least x970 (Zonaite & Large Zonaite to x909,990).",
                "Fill",
                () -> bridge.grantPack("materials"));
        playerRows.add(pMats); body.addView(pMats);

        View pZonai = makeActionRow(
                "Fill Zonai Devices (26 capsules)",
                "Sets all 26 Zonai device capsules to at least x970.",
                "Fill",
                () -> bridge.grantPack("zonai"));
        playerRows.add(pZonai); body.addView(pZonai);

        View pVehicle = makeActionRow(
                "Speed Vehicle Parts Kit (11 parts)",
                "Grants Fan, Steering Stick, Rocket, Small/Big Wheels, Wing, Sled, Batteries, Spring & Stabilizer (x970).",
                "Fill",
                () -> bridge.grantPack("vehicle_kit"));
        playerRows.add(pVehicle); body.addView(pVehicle);

        View pAutobuild = makeActionRow(
                "Unlock Autobuild",
                "Sets IsGet.Obj_AutoBuilder (0x51330f2b) without altering other quest progress. Save & reload to refresh the L wheel.",
                "Unlock",
                () -> bridge.grantPack("autobuild"));
        playerRows.add(pAutobuild); body.addView(pAutobuild);

        View pFlyPack = makeActionRow(
                "Add All Flying Devices to Autobuild",
                "Queues Hoverbike (9Z), Quad-Fan Flyer (15Z) & 11-Fan Speed Flyer (57Z) into free Autobuild slots on next launch.",
                "Add All",
                () -> bridge.queueBlueprint("flying_pack"));
        playerRows.add(pFlyPack); body.addView(pFlyPack);

        View pHover = makeActionRow(
                "Hoverbike Blueprint (9 Zonaite)",
                "Classic 2-Fan + Steering Stick flyer pitched 45° — lowest battery drain, agile everywhere.",
                "Queue",
                () -> bridge.queueBlueprint("hoverbike_blueprint"));
        playerRows.add(pHover); body.addView(pHover);

        View pQuad = makeActionRow(
                "Quad-Fan Flyer Blueprint (15 Zonaite)",
                "Stable 4-Fan + Steering Stick lifter pitched 60° — smooth takeoff & easy handling.",
                "Queue",
                () -> bridge.queueBlueprint("quad_flyer_blueprint"));
        playerRows.add(pQuad); body.addView(pQuad);

        View pBlueprint = makeActionRow(
                "11-Fan Speed Flyer Blueprint (57 Zonaite)",
                "Adds the HyruleWorks 19-part Shrine Rail + 11-Fan speed flyer to Autobuild on next launch.",
                "Queue",
                () -> bridge.queueBlueprint("speed_blueprint"));
        playerRows.add(pBlueprint); body.addView(pBlueprint);

        View pKeys = makeActionRow(
                "Grant 3 Key Items Only",
                "Korok Seeds x800, Crystallized Charges x909,990, Bubbul Gems x970. All other key items untouched.",
                "Grant",
                () -> bridge.grantPack("keyitems"));
        playerRows.add(pKeys); body.addView(pKeys);

        View pMap = makeActionRow(
                "Unlock Map, Depths & Boss Arenas",
                "Opens 152 Shrines (preserves cleared), 120 Depths Lightroots, 15 Towers, 32 Chasms, 21 Underground regions, Coliseums & boss arena labels (vanilla map has no monster icons). No Koroks or boss defeats.",
                "Unlock",
                () -> bridge.grantPack("map"));
        playerRows.add(pMap); body.addView(pMap);

        // Read-only Map & Teleport Locations Note
        LinearLayout noteBox = new LinearLayout(activity);
        noteBox.setOrientation(LinearLayout.VERTICAL);
        noteBox.setBackground(roundRect(0x40101712, COL_BORDER_DIM, 0.8f, 6, 6, 6, 6));
        noteBox.setPadding(px(12), px(8), px(12), px(8));
        TextView noteHead = new TextView(activity);
        noteHead.setText("Map & Auto-Save-Patch Note");
        noteHead.setTextColor(COL_GOLD);
        noteHead.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        noteHead.setTypeface(Typeface.DEFAULT_BOLD);
        TextView noteBody = new TextView(activity);
        noteBody.setText("Applied packs, rupees, and map unlocks are queued and automatically patched into your newest progress.sav on the next game launch (automatic backup saved under patch-backups/). Save in-game before closing so your latest slot is patched. Vanilla TotK maps show arena/Coliseum names only (no enemy icons).");
        noteBody.setTextColor(COL_MUTED);
        noteBody.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        noteBody.setPadding(0, px(2), 0, 0);
        noteBox.addView(noteHead);
        noteBox.addView(noteBody);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nlp.topMargin = px(4);
        body.addView(noteBox, nlp);

        stylePlayerFocus();
        playerScroll.addView(body);
        return playerScroll;
    }

    private void stylePlayerFocus() {
        for (int i = 0; i < playerRows.size(); i++) {
            View row = playerRows.get(i);
            boolean foc = (i == playerFocusIdx);
            if (row == playerDmgCard || row == playerSpeedCard) {
                row.setBackground(roundRect(
                        foc ? COL_CARD_ACTIVE : COL_CARD,
                        foc ? COL_BORDER_GLOW : COL_BORDER_DIM,
                        foc ? 1.6f : 0.8f, 6, 6, 6, 6));
            } else {
                row.setBackground(roundRect(
                        foc ? 0x38A7BA68 : 0x28101712,
                        foc ? COL_BORDER_GLOW : COL_BORDER_DIM,
                        foc ? 1.5f : 0.6f, 6, 6, 6, 6));
            }
        }
        if (playerScroll != null && playerFocusIdx >= 0 && playerFocusIdx < playerRows.size()) {
            final View target = playerRows.get(playerFocusIdx);
            playerScroll.post(() -> {
                int top = target.getTop();
                int bot = target.getBottom();
                int sy = playerScroll.getScrollY();
                int h = playerScroll.getHeight();
                if (top < sy) playerScroll.smoothScrollTo(0, Math.max(0, top - px(8)));
                else if (bot > sy + h) playerScroll.smoothScrollTo(0, bot - h + px(8));
            });
        }
    }

    // -------------------------------------------------------------------------
    // Tab 4: Map (One-Tap Live Purah Pad Stamps — All Variants per Boss Family)
    // -------------------------------------------------------------------------

    private View buildMapView() {
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);

        // Top bar: Layer filter pills + live Stamp count + Clear Mod + Clear All (2-tap confirm)
        LinearLayout topBar = new LinearLayout(activity);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(0, 0, 0, px(6));

        for (int i = 0; i < MAP_LAYERS.length; i++) {
            final int idx = i;
            TextView pill = new TextView(activity);
            pill.setText(MAP_LAYERS[i]);
            pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.8f);
            pill.setTypeface(Typeface.DEFAULT_BOLD);
            pill.setPadding(px(9), px(4), px(9), px(4));
            pill.setClickable(true);
            pill.setOnClickListener(v -> {
                mapLayerIdx = idx;
                refreshMapCards();
            });
            mapLayerBtns[i] = pill;
            topBar.addView(pill, marginLp(0, 0, px(4), 0));
        }

        topBar.addView(new View(activity), new LinearLayout.LayoutParams(0, 1, 1f));

        mapCountLabel = new TextView(activity);
        mapCountLabel.setTextColor(COL_GOLD);
        mapCountLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.2f);
        mapCountLabel.setTypeface(Typeface.DEFAULT_BOLD);
        mapCountLabel.setPadding(0, 0, px(8), 0);
        updateMapCountLabel();
        topBar.addView(mapCountLabel);

        TextView clearModBtn = new TextView(activity);
        clearModBtn.setText("Clear Mod");
        clearModBtn.setTextColor(COL_TEXT);
        clearModBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
        clearModBtn.setTypeface(Typeface.DEFAULT_BOLD);
        clearModBtn.setPadding(px(8), px(4), px(8), px(4));
        clearModBtn.setBackground(roundRect(0x44402818, COL_WARN, 0.9f, 5, 5, 5, 5));
        clearModBtn.setClickable(true);
        clearModBtn.setOnClickListener(v -> clearModStamps());
        topBar.addView(clearModBtn, marginLp(0, 0, px(5), 0));

        mapClearAllBtn = new TextView(activity);
        mapClearAllBtn.setText("Clear All");
        mapClearAllBtn.setTextColor(0xFFFFB0B0);
        mapClearAllBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
        mapClearAllBtn.setTypeface(Typeface.DEFAULT_BOLD);
        mapClearAllBtn.setPadding(px(8), px(4), px(8), px(4));
        mapClearAllBtn.setBackground(roundRect(0x383A1818, 0x99FF6B6B, 0.9f, 5, 5, 5, 5));
        mapClearAllBtn.setClickable(true);
        mapClearAllBtn.setOnClickListener(v -> onClearAllClicked());
        topBar.addView(mapClearAllBtn);
        root.addView(topBar);

        // Clean 3-column grid of one-tap Boss / Landmark family cards
        mapScroll = new ScrollView(activity);
        mapScroll.setFillViewport(false);
        LinearLayout gridHost = new LinearLayout(activity);
        gridHost.setOrientation(LinearLayout.VERTICAL);

        int cols = 3;
        int total = MAP_CARD_KEYS.length;
        int rows = (total + cols - 1) / cols;
        for (int r = 0; r < rows; r++) {
            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int c = 0; c < cols; c++) {
                final int idx = r * cols + c;
                if (idx >= total) {
                    LinearLayout.LayoutParams emptyLp = new LinearLayout.LayoutParams(0, 1, 1f);
                    emptyLp.leftMargin = c > 0 ? px(6) : 0;
                    row.addView(new View(activity), emptyLp);
                    continue;
                }
                LinearLayout card = new LinearLayout(activity);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setPadding(px(10), px(8), px(10), px(8));
                card.setClickable(true);
                card.setFocusable(false);

                LinearLayout head = new LinearLayout(activity);
                head.setOrientation(LinearLayout.HORIZONTAL);
                head.setGravity(Gravity.CENTER_VERTICAL);

                View dot = new View(activity);
                int accent = mapAccentColor(MAP_CARD_KEYS[idx]);
                dot.setBackground(roundRect(accent, 0, 0, 5, 5, 5, 5));
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(px(8), px(8));
                dlp.rightMargin = px(7);
                head.addView(dot, dlp);

                TextView title = new TextView(activity);
                title.setText(MAP_CARD_TITLES[idx]);
                title.setTextColor(COL_TEXT);
                title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
                title.setTypeface(Typeface.DEFAULT_BOLD);
                title.setSingleLine(true);
                title.setEllipsize(TextUtils.TruncateAt.END);
                head.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                TextView cnt = new TextView(activity);
                cnt.setTextColor(accent);
                cnt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                cnt.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
                head.addView(cnt, marginLp(px(6), 0, 0, 0));
                card.addView(head);

                LinearLayout subRow = new LinearLayout(activity);
                subRow.setOrientation(LinearLayout.HORIZONTAL);
                subRow.setGravity(Gravity.CENTER_VERTICAL);
                subRow.setPadding(0, px(3), 0, 0);

                TextView sub = new TextView(activity);
                sub.setText(MAP_CARD_SUBS[idx]);
                sub.setTextColor(COL_MUTED);
                sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
                sub.setSingleLine(true);
                sub.setEllipsize(TextUtils.TruncateAt.END);
                subRow.addView(sub, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                TextView badge = new TextView(activity);
                badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.8f);
                badge.setTypeface(Typeface.DEFAULT_BOLD);
                badge.setPadding(px(5), px(1), px(5), px(1));
                badge.setVisibility(View.GONE);
                subRow.addView(badge, marginLp(px(4), 0, 0, 0));
                card.addView(subRow);

                card.setOnClickListener(v -> {
                    mapFocusIdx = idx;
                    stampFamily(idx);
                });

                mapCards[idx] = card;
                mapCardCounts[idx] = cnt;
                mapCardBadges[idx] = badge;

                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                clp.leftMargin = c > 0 ? px(6) : 0;
                row.addView(card, clp);
            }
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = px(6);
            gridHost.addView(row, rlp);
        }

        TextView helper = new TextView(activity);
        helper.setText("All variants of each boss are stamped onto your in-game Purah Pad map in one tap (auto-saves with your game). Clear Mod only removes stamps placed here.");
        helper.setTextColor(0xBB9EB36B);
        helper.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.8f);
        helper.setPadding(px(4), px(2), px(4), px(4));
        gridHost.addView(helper);

        mapScroll.addView(gridHost);
        root.addView(mapScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        refreshMapCards();
        return root;
    }

    private void ensureMapLoaded() {
        if (allMapEntries != null || mapLoading) return;
        mapLoading = true;
        worker.execute(() -> {
            List<MapEntry> loaded = new ArrayList<>();
            try (InputStream in = activity.getAssets().open(MAP_LOCATIONS_ASSET)) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                JSONObject root = new JSONObject(new String(out.toByteArray(), StandardCharsets.UTF_8));
                JSONArray arr = root.getJSONArray("entries");
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.getJSONObject(i);
                    loaded.add(new MapEntry(
                            o.optString("c", ""),
                            o.optString("n", ""),
                            o.optString("l", ""),
                            o.optInt("x", 0),
                            o.optInt("y", 0),
                            o.optInt("z", 0)
                    ));
                }
            } catch (Exception ex) {
                main.post(() -> {
                    mapLoading = false;
                    showBanner("Failed to load map_locations.json: " + ex.getMessage(), true);
                });
                return;
            }
            allMapEntries = loaded;
            main.post(() -> {
                mapLoading = false;
                if (open && currentTab == TopTab.MAP) {
                    refreshMapCards();
                }
            });
        });
    }

    private List<MapEntry> entriesForCard(int idx) {
        List<MapEntry> out = new ArrayList<>();
        if (allMapEntries == null || idx < 0 || idx >= MAP_CARD_KEYS.length) return out;
        String key = MAP_CARD_KEYS[idx];
        String layerFilter = MAP_LAYERS[mapLayerIdx];
        for (MapEntry e : allMapEntries) {
            if (!key.equals(e.cat)) continue;
            if (!"All".equals(layerFilter) && !layerFilter.equals(e.layer)) continue;
            out.add(e);
        }
        return out;
    }

    private static int mapLayerEnum(String layer) {
        if ("Sky".equals(layer)) return 1;
        if ("Depths".equals(layer)) return 2;
        return 0; // Surface / Cave -> Ground
    }

    private void refreshMapCards() {
        for (int i = 0; i < mapLayerBtns.length; i++) {
            TextView tv = mapLayerBtns[i];
            if (tv == null) continue;
            boolean on = (i == mapLayerIdx);
            tv.setTextColor(on ? COL_TEXT : COL_MUTED);
            tv.setBackground(on
                    ? roundRect(COL_CARD_ACTIVE, COL_BORDER_GLOW, 1.1f, 6, 6, 6, 6)
                    : roundRect(0x440D130F, COL_BORDER_DIM, 0.7f, 6, 6, 6, 6));
        }
        for (int i = 0; i < MAP_CARD_KEYS.length; i++) {
            LinearLayout card = mapCards[i];
            if (card == null) continue;
            int cnt = allMapEntries != null ? entriesForCard(i).size() : 0;
            if (mapCardCounts[i] != null) {
                mapCardCounts[i].setText(allMapEntries != null ? String.valueOf(cnt) : "\u2026");
            }
            boolean foc = (i == mapFocusIdx);
            boolean stamped = mapCardStamped[i];
            int accent = mapAccentColor(MAP_CARD_KEYS[i]);
            int fill = stamped ? 0x331F3A26 : (foc ? COL_CARD_ACTIVE : 0x38101712);
            int stroke = foc ? COL_BORDER_GLOW : (stamped ? 0xFF6FE6A0 : COL_BORDER_DIM);
            float sw = foc ? 1.5f : (stamped ? 1.1f : 0.7f);
            card.setBackground(roundRect(fill, stroke, sw, 7, 7, 7, 7));
            card.setAlpha(allMapEntries == null || cnt > 0 ? 1f : 0.42f);
            if (mapCardBadges[i] != null) {
                if (stamped) {
                    mapCardBadges[i].setText("\u2713 Marked");
                    mapCardBadges[i].setTextColor(0xFF8EF5A8);
                    mapCardBadges[i].setBackground(roundRect(0x33205030, 0x778EF5A8, 0.6f, 4, 4, 4, 4));
                    mapCardBadges[i].setVisibility(View.VISIBLE);
                } else {
                    mapCardBadges[i].setVisibility(View.GONE);
                }
            }
        }
        if (mapScroll != null && mapFocusIdx >= 0 && mapFocusIdx < mapCards.length && mapCards[mapFocusIdx] != null) {
            final View row = (View) mapCards[mapFocusIdx].getParent();
            if (row != null) {
                mapScroll.post(() -> {
                    int top = row.getTop(), bot = row.getBottom();
                    int sy = mapScroll.getScrollY(), h = mapScroll.getHeight();
                    if (top < sy) mapScroll.smoothScrollTo(0, Math.max(0, top - px(6)));
                    else if (bot > sy + h) mapScroll.smoothScrollTo(0, bot - h + px(6));
                });
            }
        }
    }

    private void updateMapCountLabel() {
        if (mapCountLabel == null) return;
        if (mapUsedStamps < 0) mapCountLabel.setText("Stamps: \u2014 / " + mapTotalStamps);
        else mapCountLabel.setText("Stamps: " + mapUsedStamps + " / " + mapTotalStamps);
    }

    private void parseStampCounts(String msg) {
        if (msg == null) return;
        int sl = msg.indexOf('/');
        if (sl <= 0) return;
        int s = sl - 1;
        while (s >= 0 && Character.isDigit(msg.charAt(s))) s--;
        int e = sl + 1;
        while (e < msg.length() && Character.isDigit(msg.charAt(e))) e++;
        try {
            if (s + 1 < sl && sl + 1 < e) {
                mapUsedStamps = Integer.parseInt(msg.substring(s + 1, sl));
                mapTotalStamps = Integer.parseInt(msg.substring(sl + 1, e));
            }
        } catch (NumberFormatException ignored) {
        }
    }

    private void refreshMapStampCount() {
        worker.execute(() -> {
            ModMenuBridge.ActionResult res = bridge.applyMapStamps(null, null, null, 3);
            main.post(() -> {
                if (res != null && res.ok) {
                    parseStampCounts(res.message);
                    updateMapCountLabel();
                }
            });
        });
    }

    private java.util.Set<String> loadModStampKeys() {
        java.util.Set<String> saved = activity.getSharedPreferences("totk_mod_stamps", Context.MODE_PRIVATE)
                .getStringSet("placed_v1", null);
        return saved != null ? new java.util.HashSet<>(saved) : new java.util.HashSet<>();
    }

    private void saveModStampKeys(java.util.Set<String> keys) {
        activity.getSharedPreferences("totk_mod_stamps", Context.MODE_PRIVATE)
                .edit().putStringSet("placed_v1", keys).apply();
    }

    private void stampFamily(int idx) {
        if (allMapEntries == null) {
            showBanner("Still loading map data\u2026", true);
            return;
        }
        List<MapEntry> list = entriesForCard(idx);
        if (list.isEmpty()) {
            showBanner("No " + MAP_CARD_TITLES[idx] + " in " + MAP_LAYERS[mapLayerIdx], true);
            return;
        }
        int n = Math.min(list.size(), 300);
        final float[] xz = new float[n * 2];
        final int[] layers = new int[n];
        final int[] icons = new int[n];
        final List<String> placedKeys = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            MapEntry e = list.get(i);
            // TotK world X/Z (MapRenderer.java): X = Purah X, Z = -Purah Y (North is -Z).
            xz[2 * i] = (float) e.x;
            xz[2 * i + 1] = (float) (-e.y);
            layers[i] = mapLayerEnum(e.layer);
            icons[i] = MAP_CARD_ICONS[idx];
            placedKeys.add(layers[i] + ":" + e.x + ":" + (-e.y));
        }
        showBanner("Marking " + MAP_CARD_TITLES[idx] + " (" + n + ")\u2026", false);
        worker.execute(() -> {
            ModMenuBridge.ActionResult res = bridge.applyMapStamps(xz, layers, icons, 0);
            if (res.ok) {
                java.util.Set<String> tracked = loadModStampKeys();
                tracked.addAll(placedKeys);
                saveModStampKeys(tracked);
            }
            main.post(() -> {
                if (res.ok) {
                    mapCardStamped[idx] = true;
                    parseStampCounts(res.message);
                    updateMapCountLabel();
                }
                refreshMapCards();
                showBanner(MAP_CARD_TITLES[idx] + ": " + res.message, !res.ok || res.stubbed);
            });
        });
    }

    private void clearModStamps() {
        java.util.Set<String> tracked = loadModStampKeys();
        if (tracked.isEmpty()) {
            showBanner("No mod-placed stamps recorded yet (use Clear All to wipe manual stamps)", true);
            return;
        }
        List<String> keys = new ArrayList<>(tracked);
        int n = Math.min(keys.size(), 300);
        final float[] xz = new float[n * 2];
        final int[] layers = new int[n];
        int valid = 0;
        for (int i = 0; i < keys.size() && valid < 300; i++) {
            String[] parts = keys.get(i).split(":");
            if (parts.length != 3) continue;
            try {
                layers[valid] = Integer.parseInt(parts[0]);
                xz[2 * valid] = Float.parseFloat(parts[1]);
                xz[2 * valid + 1] = Float.parseFloat(parts[2]);
                valid++;
            } catch (NumberFormatException ignored) {
            }
        }
        if (valid == 0) {
            saveModStampKeys(new java.util.HashSet<>());
            showBanner("No mod stamps to remove", true);
            return;
        }
        final float[] trimmedXz = java.util.Arrays.copyOf(xz, valid * 2);
        final int[] trimmedLy = java.util.Arrays.copyOf(layers, valid);
        worker.execute(() -> {
            ModMenuBridge.ActionResult res = bridge.applyMapStamps(trimmedXz, trimmedLy, null, 1);
            if (res.ok) saveModStampKeys(new java.util.HashSet<>());
            main.post(() -> {
                if (res.ok) {
                    java.util.Arrays.fill(mapCardStamped, false);
                    parseStampCounts(res.message);
                    updateMapCountLabel();
                }
                refreshMapCards();
                showBanner(res.message, !res.ok || res.stubbed);
            });
        });
    }

    private void onClearAllClicked() {
        long now = android.os.SystemClock.uptimeMillis();
        if (clearAllArmedAtMs == 0L || now - clearAllArmedAtMs > 3500L) {
            clearAllArmedAtMs = now;
            if (mapClearAllBtn != null) mapClearAllBtn.setText("Tap again?");
            showBanner("Tap Clear All again within 3s to erase ALL 300 map stamps (including manual ones)", true);
            main.postDelayed(() -> {
                if (mapClearAllBtn != null && android.os.SystemClock.uptimeMillis() - clearAllArmedAtMs >= 3400L) {
                    clearAllArmedAtMs = 0L;
                    mapClearAllBtn.setText("Clear All");
                }
            }, 3500L);
            return;
        }
        clearAllArmedAtMs = 0L;
        if (mapClearAllBtn != null) mapClearAllBtn.setText("Clear All");
        worker.execute(() -> {
            ModMenuBridge.ActionResult res = bridge.applyMapStamps(null, null, null, 2);
            if (res.ok) saveModStampKeys(new java.util.HashSet<>());
            main.post(() -> {
                if (res.ok) {
                    java.util.Arrays.fill(mapCardStamped, false);
                    parseStampCounts(res.message);
                    updateMapCountLabel();
                }
                refreshMapCards();
                showBanner(res.message, !res.ok || res.stubbed);
            });
        });
    }

    private static int mapAccentColor(String cat) {
        switch (cat) {
            case "Temple Boss": return 0xFFFF8F5A;
            case "Gleeok": return 0xFFFF5E5E;
            case "Molduga": return 0xFFE8BE68;
            case "Frox": return 0xFF9C7DFF;
            case "Lynel": return 0xFFFF6BA3;
            case "Flux Construct": return 0xFF56E2C0;
            case "Hinox": return 0xFF7AD4FF;
            case "Stalnox": return 0xFFC5D1E0;
            case "Talus": return 0xFFB5C48B;
            case "Master Kohga": return 0xFFFF4D4D;
            case "Gloom Spawn": return 0xFFD9386A;
            case "Phantom Ganon": return 0xFFFF4060;
            case "Story Boss": return 0xFFFFD166;
            case "Lightroot": return 0xFF56F0FF;
            case "Shrine": return 0xFF7CFF9B;
            case "Tower": return 0xFFFFE57F;
            default: return COL_GOLD;
        }
    }

    /** Gamepad navigation dispatched from frontend_android.c while Mod menu is open.
     *  1=UP 2=DOWN 3=LEFT 4=RIGHT 5=A 6=B/START 7=LB 8=RB 9=ZL 10=ZR 11=X */
    public void onControllerAction(int action) {
        if (!open || closed) return;
        if (action == 6) {
            dismiss();
            return;
        }
        if (action == 7 || action == 8) {
            int n = TopTab.values().length;
            int idx = (currentTab.ordinal() + (action == 8 ? 1 : n - 1)) % n;
            currentTab = TopTab.values()[idx];
            renderActiveTab();
            return;
        }
        if (currentTab == TopTab.RUPEES) {
            if (action == 3) { rupeeFocusIdx = Math.max(0, rupeeFocusIdx - 1); styleRupeeFocus(); }
            else if (action == 4) { rupeeFocusIdx = Math.min(rupeeBtns.length - 1, rupeeFocusIdx + 1); styleRupeeFocus(); }
            else if (action == 5 && rupeeBtns[rupeeFocusIdx] != null) rupeeBtns[rupeeFocusIdx].performClick();
        } else if (currentTab == TopTab.ITEMS) {
            ModMenuBridge.Category[] cats = ModMenuBridge.Category.values();
            if (action == 9 || action == 10) {
                int ci = (currentCategory.ordinal() + (action == 10 ? 1 : cats.length - 1)) % cats.length;
                currentCategory = cats[ci];
                selectedItem = null;
                styleItemsSubTabs();
                renderItemsGrid();
                renderItemDetail();
            } else if (action == 11) {
                onlyOwned = !onlyOwned;
                styleItemsSubTabs();
                renderItemsGrid();
                renderItemDetail();
            } else if (action == 5) {
                if (detailAddBtn != null) detailAddBtn.performClick();
            } else if (action >= 1 && action <= 4) {
                List<ModMenuBridge.ItemEntry> list = bridge.itemsFor(currentCategory, onlyOwned, lastSnapshot);
                if (list.isEmpty()) return;
                int cur = 0;
                if (selectedItem != null) {
                    for (int i = 0; i < list.size(); i++) {
                        if (list.get(i).actorId.equals(selectedItem.actorId)) { cur = i; break; }
                    }
                }
                if (action == 3) cur = Math.max(0, cur - 1);
                else if (action == 4) cur = Math.min(list.size() - 1, cur + 1);
                else if (action == 1) cur = Math.max(0, cur - 5);
                else if (action == 2) cur = Math.min(list.size() - 1, cur + 5);
                selectedItem = list.get(cur);
                renderItemsGrid();
                renderItemDetail();
            }
        } else if (currentTab == TopTab.PLAYER) {
            if (playerRows.isEmpty()) return;
            if (action == 1) { playerFocusIdx = Math.max(0, playerFocusIdx - 1); stylePlayerFocus(); }
            else if (action == 2) { playerFocusIdx = Math.min(playerRows.size() - 1, playerFocusIdx + 1); stylePlayerFocus(); }
            else if (playerRows.get(playerFocusIdx) == playerDmgCard) {
                if (action == 3 || action == 4) {
                    int cur = 0;
                    int dm = bridge.currentTweaks().damageMultiplier;
                    for (int i = 0; i < dmgMultValues.length; i++) if (dmgMultValues[i] == dm) cur = i;
                    int nxt = action == 4 ? Math.min(dmgMultValues.length - 1, cur + 1) : Math.max(0, cur - 1);
                    if (dmgButtons[nxt] != null) dmgButtons[nxt].performClick();
                }
            } else if (playerRows.get(playerFocusIdx) == playerSpeedCard) {
                if (action == 3 || action == 4) {
                    int cur = 0;
                    int sp = bridge.currentTweaks().moveSpeedMult;
                    for (int i = 0; i < moveSpeedValues.length; i++) if (moveSpeedValues[i] == sp) cur = i;
                    int nxt = action == 4 ? Math.min(moveSpeedValues.length - 1, cur + 1) : Math.max(0, cur - 1);
                    if (moveSpeedButtons[nxt] != null) moveSpeedButtons[nxt].performClick();
                }
            } else if (action == 5) {
                playerRows.get(playerFocusIdx).performClick();
            }
        } else {
            int max = MAP_CARD_KEYS.length - 1;
            if (action == 9 || action == 10) {
                int n = MAP_LAYERS.length;
                mapLayerIdx = (mapLayerIdx + (action == 10 ? 1 : n - 1)) % n;
                refreshMapCards();
            } else if (action == 11) {
                clearModStamps();
            } else if (action == 1) {
                mapFocusIdx = Math.max(0, mapFocusIdx - 3);
                refreshMapCards();
            } else if (action == 2) {
                mapFocusIdx = Math.min(max, mapFocusIdx + 3);
                refreshMapCards();
            } else if (action == 3) {
                mapFocusIdx = Math.max(0, mapFocusIdx - 1);
                refreshMapCards();
            } else if (action == 4) {
                mapFocusIdx = Math.min(max, mapFocusIdx + 1);
                refreshMapCards();
            } else if (action == 5) {
                stampFamily(mapFocusIdx);
            }
        }
    }

    private void styleDmgPills(int activeMult) {
        for (int i = 0; i < dmgMultValues.length; i++) {
            TextView tv = dmgButtons[i];
            if (tv == null) continue;
            boolean on = (dmgMultValues[i] == activeMult);
            tv.setTextColor(on ? COL_TEXT : COL_MUTED);
            tv.setBackground(on
                    ? roundRect(COL_CARD_ACTIVE, COL_BORDER_GLOW, 1.1f, 6, 6, 6, 6)
                    : roundRect(0x440D130F, COL_BORDER_DIM, 0.8f, 6, 6, 6, 6));
        }
    }

    private void styleSpeedPills(int activeMult) {
        for (int i = 0; i < moveSpeedValues.length; i++) {
            TextView tv = moveSpeedButtons[i];
            if (tv == null) continue;
            boolean on = (moveSpeedValues[i] == activeMult);
            tv.setTextColor(on ? COL_TEXT : COL_MUTED);
            tv.setBackground(on
                    ? roundRect(COL_CARD_ACTIVE, COL_BORDER_GLOW, 1.1f, 6, 6, 6, 6)
                    : roundRect(0x440D130F, COL_BORDER_DIM, 0.8f, 6, 6, 6, 6));
        }
    }

    private View makeActionRow(String title, String desc, String buttonLabel, BridgeAction action) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        android.graphics.drawable.StateListDrawable rowBg = new android.graphics.drawable.StateListDrawable();
        rowBg.addState(new int[]{android.R.attr.state_pressed}, roundRect(0x55A7BA68, COL_BORDER_GLOW, 1.4f, 6, 6, 6, 6));
        rowBg.addState(new int[]{}, roundRect(0x28101712, COL_BORDER_DIM, 0.6f, 6, 6, 6, 6));
        row.setBackground(rowBg);
        row.setPadding(px(10), px(7), px(10), px(7));
        row.setClickable(true);
        row.setFocusable(false);

        LinearLayout textCol = new LinearLayout(activity);
        textCol.setOrientation(LinearLayout.VERTICAL);

        TextView tvTitle = new TextView(activity);
        tvTitle.setText(title);
        tvTitle.setTextColor(COL_TEXT);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        textCol.addView(tvTitle);

        TextView tvDesc = new TextView(activity);
        tvDesc.setText(desc);
        tvDesc.setTextColor(COL_MUTED);
        tvDesc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.2f);
        tvDesc.setPadding(0, px(1), 0, 0);
        textCol.addView(tvDesc);

        row.addView(textCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final TextView pill = new TextView(activity);
        pill.setText(buttonLabel);
        pill.setTextColor(COL_TEXT);
        pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        pill.setTypeface(Typeface.DEFAULT_BOLD);
        pill.setGravity(Gravity.CENTER);
        pill.setMinWidth(px(68));
        pill.setPadding(px(12), px(6), px(12), px(6));
        android.graphics.drawable.StateListDrawable pillBg = new android.graphics.drawable.StateListDrawable();
        pillBg.addState(new int[]{android.R.attr.state_pressed}, roundRect(0xFF4F7A42, 0xFFC7FF9E, 1.5f, 5, 5, 5, 5));
        pillBg.addState(new int[]{}, roundRect(COL_CARD_ACTIVE, COL_BORDER_GLOW, 1.0f, 5, 5, 5, 5));
        pill.setBackground(pillBg);
        pill.setClickable(true);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.leftMargin = px(8);
        row.addView(pill, plp);

        final View.OnClickListener trigger = v -> {
            if (action == null) return;
            pill.setText("…");
            pill.setTextColor(COL_GOLD);
            pill.setBackground(roundRect(0xFF3E4B28, COL_GOLD, 1.2f, 5, 5, 5, 5));
            row.animate().alpha(0.75f).setDuration(80).withEndAction(() -> row.animate().alpha(1f).setDuration(120).start()).start();
            worker.execute(() -> {
                ModMenuBridge.ActionResult res = action.run();
                ModMenuBridge.SnapshotState snap = bridge.refreshSnapshot();
                main.post(() -> {
                    if (snap != null) lastSnapshot = snap;
                    showBanner(res.message, !res.ok || res.stubbed);
                    if (res.ok && !res.stubbed) {
                        pill.setText("✓ Done");
                        pill.setTextColor(0xFF0E1D0C);
                        pill.setBackground(roundRect(0xFF9BF08E, 0xFFD9FFCC, 1.4f, 5, 5, 5, 5));
                    } else {
                        pill.setText("✕ Retry");
                        pill.setTextColor(0xFF2B1205);
                        pill.setBackground(roundRect(0xFFFFB074, 0xFFFFD6B0, 1.4f, 5, 5, 5, 5));
                    }
                    main.postDelayed(() -> {
                        pill.setText(buttonLabel);
                        pill.setTextColor(COL_TEXT);
                        android.graphics.drawable.StateListDrawable resetBg = new android.graphics.drawable.StateListDrawable();
                        resetBg.addState(new int[]{android.R.attr.state_pressed}, roundRect(0xFF4F7A42, 0xFFC7FF9E, 1.5f, 5, 5, 5, 5));
                        resetBg.addState(new int[]{}, roundRect(COL_CARD_ACTIVE, COL_BORDER_GLOW, 1.0f, 5, 5, 5, 5));
                        pill.setBackground(resetBg);
                    }, 2200L);
                });
            });
        };
        row.setOnClickListener(trigger);
        pill.setOnClickListener(trigger);

        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.bottomMargin = px(5);
        row.setLayoutParams(rlp);
        return row;
    }

    private interface ToggleListener {
        void onToggle(boolean checked);
    }

    private View makeToggleRow(String title, String desc, boolean initial, boolean verified, ToggleListener listener) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(roundRect(0x28101712, COL_BORDER_DIM, 0.6f, 6, 6, 6, 6));
        row.setPadding(px(10), px(7), px(10), px(7));
        row.setClickable(true);
        row.setFocusable(false);

        LinearLayout textCol = new LinearLayout(activity);
        textCol.setOrientation(LinearLayout.VERTICAL);

        LinearLayout titleLine = new LinearLayout(activity);
        titleLine.setOrientation(LinearLayout.HORIZONTAL);
        titleLine.setGravity(Gravity.CENTER_VERTICAL);
        TextView tvTitle = new TextView(activity);
        tvTitle.setText(title);
        tvTitle.setTextColor(COL_TEXT);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        titleLine.addView(tvTitle);
        titleLine.addView(makeHookBadge(verified), marginLp(px(8), 0, 0, 0));

        TextView tvDesc = new TextView(activity);
        tvDesc.setText(desc);
        tvDesc.setTextColor(COL_MUTED);
        tvDesc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        tvDesc.setPadding(0, px(1), px(8), 0);

        textCol.addView(titleLine);
        textCol.addView(tvDesc);
        row.addView(textCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // Right-side "On/Off" label + real sliding capsule switch matching screenshot 3
        LinearLayout switchWrap = new LinearLayout(activity);
        switchWrap.setOrientation(LinearLayout.HORIZONTAL);
        switchWrap.setGravity(Gravity.CENTER_VERTICAL);

        final View onDot = new View(activity);
        final TextView stateLabel = new TextView(activity);
        stateLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        stateLabel.setTypeface(Typeface.DEFAULT_BOLD);
        stateLabel.setPadding(px(5), 0, px(8), 0);

        final FrameLayout track = new FrameLayout(activity);
        final View thumb = new View(activity);
        FrameLayout.LayoutParams thumbLp = new FrameLayout.LayoutParams(px(14), px(14));
        thumbLp.gravity = Gravity.CENTER_VERTICAL;
        track.addView(thumb, thumbLp);

        switchWrap.addView(onDot, new LinearLayout.LayoutParams(px(5), px(5)));
        switchWrap.addView(stateLabel);
        switchWrap.addView(track, new LinearLayout.LayoutParams(px(34), px(18)));
        row.addView(switchWrap);

        final boolean[] state = {initial};
        styleSlideSwitch(onDot, stateLabel, track, thumb, state[0]);
        row.setOnClickListener(v -> {
            state[0] = !state[0];
            styleSlideSwitch(onDot, stateLabel, track, thumb, state[0]);
            listener.onToggle(state[0]);
        });

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = px(5);
        row.setLayoutParams(lp);
        return row;
    }

    private void styleSlideSwitch(View onDot, TextView stateLabel, FrameLayout track, View thumb, boolean on) {
        onDot.setVisibility(on ? View.VISIBLE : View.INVISIBLE);
        onDot.setBackground(roundRect(COL_TEAL, 0, 0, 3, 3, 3, 3));
        stateLabel.setText(on ? "On" : "Off");
        stateLabel.setTextColor(on ? COL_TEXT : COL_MUTED);
        track.setBackground(roundRect(
                on ? 0xFF7D8E52 : 0x661E2420,
                on ? COL_GOLD : COL_BORDER,
                1f, 9, 9, 9, 9));
        thumb.setBackground(roundRect(on ? 0xFFF2F5C8 : 0xFF9AA396, 0, 0, 7, 7, 7, 7));
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) thumb.getLayoutParams();
        lp.leftMargin = on ? px(17) : px(2);
        thumb.setLayoutParams(lp);
    }

    private TextView makeHookBadge(boolean verified) {
        TextView badge = new TextView(activity);
        badge.setText(verified ? "1.4.3 Live" : "Needs 1.4.3");
        badge.setTextColor(verified ? COL_TEAL : COL_WARN);
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        badge.setPadding(px(6), px(1), px(6), px(1));
        badge.setBackground(roundRect(
                verified ? 0x2656E2C0 : 0x26FFB454,
                verified ? 0x7756E2C0 : 0x77FFB454,
                0.8f, 5, 5, 5, 5));
        return badge;
    }

    private TextView makeSectionTitle(String text) {
        TextView tv = new TextView(activity);
        tv.setText(text);
        tv.setTextColor(COL_GOLD);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(px(2), 0, 0, px(5));
        return tv;
    }

    // -------------------------------------------------------------------------
    // Async Bridge Runner
    // -------------------------------------------------------------------------

    private interface BridgeAction {
        ModMenuBridge.ActionResult run();
    }

    private void runBridgeAction(BridgeAction action) {
        worker.execute(() -> {
            ModMenuBridge.ActionResult res = action.run();
            ModMenuBridge.SnapshotState snap = bridge.refreshSnapshot();
            main.post(() -> {
                if (snap != null) lastSnapshot = snap;
                showBanner(res.message, !res.ok || res.stubbed);
                if (currentTab == TopTab.RUPEES) updateRupeeText();
                else if (currentTab == TopTab.ITEMS) {
                    renderItemsGrid();
                    renderItemDetail();
                }
            });
        });
    }

    private void refreshAsync(boolean reportStatus) {
        worker.execute(() -> {
            ModMenuBridge.SnapshotState snap = bridge.refreshSnapshot();
            main.post(() -> {
                if (snap == null) return;
                lastSnapshot = snap;
                if (reportStatus && !snap.ready && snap.status != null && !snap.status.isEmpty()) {
                    showBanner(snap.status, true);
                }
                if (currentTab == TopTab.RUPEES) updateRupeeText();
                else if (currentTab == TopTab.ITEMS) {
                    renderItemsGrid();
                    renderItemDetail();
                }
            });
        });
    }

    // -------------------------------------------------------------------------
    // Helpers & Custom Vector Drawables
    // -------------------------------------------------------------------------

    private int px(float d) {
        return Math.round(d * dp);
    }

    private static LinearLayout.LayoutParams marginLp(int l, int t, int r, int b) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(l, t, r, b);
        return lp;
    }

    private GradientDrawable roundRect(int fill, int stroke, float strokeDp,
                                       float tl, float tr, float br, float bl) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fill);
        if (strokeDp > 0) gd.setStroke(Math.max(1, px(strokeDp)), stroke);
        float[] radii = {
                px(tl), px(tl),
                px(tr), px(tr),
                px(br), px(br),
                px(bl), px(bl)
        };
        gd.setCornerRadii(radii);
        return gd;
    }

    /** Crisp emerald Rupee crystal vector drawable for the Rupees tab. */
    private static final class RupeeGemDrawable extends Drawable {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint facet = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);

        RupeeGemDrawable() {
            fill.setColor(0xFF1CC94D);
            facet.setColor(0xFF69F08D);
            edge.setStyle(Paint.Style.STROKE);
            edge.setColor(0xFFD9FFC8);
        }

        @Override public void draw(Canvas c) {
            android.graphics.Rect b = getBounds();
            float cx = b.exactCenterX(), cy = b.exactCenterY();
            float w = b.width() * 0.28f, h = b.height() * 0.44f, s = h * 0.45f;
            Path outer = new Path();
            outer.moveTo(cx, cy - h);
            outer.lineTo(cx + w, cy - s);
            outer.lineTo(cx + w, cy + s);
            outer.lineTo(cx, cy + h);
            outer.lineTo(cx - w, cy + s);
            outer.lineTo(cx - w, cy - s);
            outer.close();
            c.drawPath(outer, fill);

            Path inner = new Path();
            inner.moveTo(cx, cy - h * 0.52f);
            inner.lineTo(cx + w * 0.46f, cy - s * 0.52f);
            inner.lineTo(cx + w * 0.46f, cy + s * 0.52f);
            inner.lineTo(cx, cy + h * 0.52f);
            inner.lineTo(cx - w * 0.46f, cy + s * 0.52f);
            inner.lineTo(cx - w * 0.46f, cy - s * 0.52f);
            inner.close();
            c.drawPath(inner, facet);

            edge.setStrokeWidth(Math.max(1.5f, b.width() * 0.04f));
            c.drawPath(outer, edge);
        }

        @Override public void setAlpha(int alpha) { fill.setAlpha(alpha); facet.setAlpha(alpha); edge.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter cf) { fill.setColorFilter(cf); facet.setColorFilter(cf); edge.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /** Small vector icons for the 4 top tabs (Rupee, Bag/Items, Heart/Player, Pin/Map). */
    private static final class TabIconDrawable extends Drawable {
        private final int kind;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        TabIconDrawable(int kind, int color) {
            this.kind = kind;
            p.setColor(color);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
        }

        @Override public void draw(Canvas c) {
            android.graphics.Rect b = getBounds();
            float cx = b.exactCenterX(), cy = b.exactCenterY();
            float r = Math.min(b.width(), b.height()) * 0.38f;
            p.setStrokeWidth(Math.max(1.4f, r * 0.24f));
            Path path = new Path();
            if (kind == 0) {
                path.moveTo(cx, cy - r);
                path.lineTo(cx + r * 0.65f, cy - r * 0.45f);
                path.lineTo(cx + r * 0.65f, cy + r * 0.45f);
                path.lineTo(cx, cy + r);
                path.lineTo(cx - r * 0.65f, cy + r * 0.45f);
                path.lineTo(cx - r * 0.65f, cy - r * 0.45f);
                path.close();
            } else if (kind == 1) {
                path.addRect(cx - r * 0.72f, cy - r * 0.45f, cx + r * 0.72f, cy + r * 0.85f, Path.Direction.CW);
                path.moveTo(cx - r * 0.35f, cy - r * 0.45f);
                path.lineTo(cx - r * 0.25f, cy - r * 0.88f);
                path.lineTo(cx + r * 0.25f, cy - r * 0.88f);
                path.lineTo(cx + r * 0.35f, cy - r * 0.45f);
            } else if (kind == 2) {
                path.moveTo(cx, cy + r * 0.85f);
                path.cubicTo(cx - r * 1.15f, cy + r * 0.05f, cx - r * 0.95f, cy - r * 0.95f, cx, cy - r * 0.32f);
                path.cubicTo(cx + r * 0.95f, cy - r * 0.95f, cx + r * 1.15f, cy + r * 0.05f, cx, cy + r * 0.85f);
            } else {
                path.addCircle(cx, cy - r * 0.22f, r * 0.56f, Path.Direction.CW);
                path.moveTo(cx - r * 0.46f, cy + r * 0.14f);
                path.lineTo(cx, cy + r * 0.94f);
                path.lineTo(cx + r * 0.46f, cy + r * 0.14f);
                c.drawCircle(cx, cy - r * 0.22f, r * 0.17f, p);
            }
            c.drawPath(path, p);
        }

        @Override public void setAlpha(int alpha) { p.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter cf) { p.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    private static final class DiamondPipDrawable extends Drawable {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        DiamondPipDrawable(int color) {
            p.setColor(color);
        }

        @Override public void draw(Canvas c) {
            android.graphics.Rect b = getBounds();
            float cx = b.exactCenterX(), cy = b.exactCenterY();
            float r = Math.min(b.width(), b.height()) * 0.48f;
            Path path = new Path();
            path.moveTo(cx, cy - r);
            path.lineTo(cx + r, cy);
            path.lineTo(cx, cy + r);
            path.lineTo(cx - r, cy);
            path.close();
            c.drawPath(path, p);
        }

        @Override public void setAlpha(int alpha) { p.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter cf) { p.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    private static final class ItemFallbackDrawable extends Drawable {
        private final String glyph;
        private final int accent;
        private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        ItemFallbackDrawable(String name, ModMenuBridge.Category cat) {
            String trimmed = name != null ? name.trim() : "?";
            this.glyph = trimmed.isEmpty() ? "?" : trimmed.substring(0, 1).toUpperCase(Locale.US);
            switch (cat) {
                case WEAPONS: this.accent = 0xFFE87A64; break;
                case BOWS: this.accent = 0xFF7AD4FF; break;
                case SHIELDS: this.accent = 0xFF8BE08B; break;
                case ARROWS: this.accent = 0xFFFFD166; break;
                case MATERIALS: this.accent = 0xFFE0A3FF; break;
                case ZONAI:
                default: this.accent = 0xFF56E2C0; break;
            }
            bgPaint.setColor(0x55121B15);
            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setColor(accent);
            textPaint.setColor(accent);
            textPaint.setTypeface(Typeface.DEFAULT_BOLD);
            textPaint.setTextAlign(Paint.Align.CENTER);
        }

        @Override public void draw(Canvas canvas) {
            android.graphics.Rect b = getBounds();
            float cx = b.exactCenterX();
            float cy = b.exactCenterY();
            float r = Math.max(4f, Math.min(b.width(), b.height()) * 0.44f);
            strokePaint.setStrokeWidth(Math.max(1.5f, r * 0.12f));
            canvas.drawCircle(cx, cy, r, bgPaint);
            canvas.drawCircle(cx, cy, r, strokePaint);
            textPaint.setTextSize(r * 1.05f);
            Paint.FontMetrics fm = textPaint.getFontMetrics();
            float ty = cy - (fm.ascent + fm.descent) * 0.5f;
            canvas.drawText(glyph, cx, ty, textPaint);
        }

        @Override public void setAlpha(int alpha) {
            bgPaint.setAlpha(alpha);
            strokePaint.setAlpha(alpha);
            textPaint.setAlpha(alpha);
        }

        @Override public void setColorFilter(ColorFilter colorFilter) {
            bgPaint.setColorFilter(colorFilter);
            strokePaint.setColorFilter(colorFilter);
            textPaint.setColorFilter(colorFilter);
        }

        @Override public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
