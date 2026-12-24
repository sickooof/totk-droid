package com.aure.totk.modmenu;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.text.NumberFormat;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Floating translucent in-game MOD menu overlay opened by a draggable left-edge pill.
 * Keeps UI presentation isolated behind {@link ModMenuBridge}.
 */
public final class ModMenuOverlay {
    private static final String PREFS = "mod_menu_ui";
    private static final String KEY_PILL_Y = "pill_y_ratio";
    private static final String KEY_TUCKED = "pill_tucked";

    private static final int COL_BACKDROP = 0x99050911;
    private static final int COL_PANEL_BG = 0xE6101622;
    private static final int COL_CARD_BG = 0xCC172133;
    private static final int COL_CARD_ALT = 0xCC1D293E;
    private static final int COL_GOLD = 0xFFD8BE78;
    private static final int COL_CYAN = 0xFF66E2C8;
    private static final int COL_TEXT = 0xFFF2F5F8;
    private static final int COL_MUTED = 0xFFA2B1C4;
    private static final int COL_BORDER = 0x66D8BE78;
    private static final int COL_WARN = 0xFFFFB454;

    private enum TopTab { RUPEES, ITEMS, PLAYER }

    private final Activity activity;
    private final WindowManager wm;
    private final SharedPreferences prefs;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ModMenuBridge bridge;
    private final float dp;

    private final Runnable onPillIconsRefresh = new Runnable() {
        @Override public void run() {
            if (panelShown && currentTab == TopTab.ITEMS) {
                renderItemsGrid();
                renderItemDetail();
            }
        }
    };

    private final Runnable pollTask = new Runnable() {
        @Override public void run() {
            if (!resumed || !panelShown) return;
            refreshAsync(false);
            main.postDelayed(this, 550);
        }
    };

    private static final String TAG = "TotkModMenu";
    private boolean resumed;
    private boolean closed;
    private boolean pillAdded;
    private boolean panelShown;
    private boolean tucked;
    private int pillTries;
    private float pillYRatio = 0.62f;
    private Runnable onVisibilityListener;

    private final Runnable retryPillTask = new Runnable() {
        @Override public void run() {
            if (resumed && !closed && !pillAdded) {
                ensurePillAdded();
            }
        }
    };

    private View pillRoot;
    private WindowManager.LayoutParams pillLp;
    private TextView pillLabel;

    private FrameLayout panelBackdrop;
    private WindowManager.LayoutParams panelLp;

    private TopTab currentTab = TopTab.RUPEES;
    private ModMenuBridge.Category currentCategory = ModMenuBridge.Category.WEAPONS;
    private boolean onlyOwned;
    private ModMenuBridge.ItemEntry selectedItem;
    private ModMenuBridge.SnapshotState lastSnapshot;
    private String bannerMessage = "";
    private boolean bannerIsWarning;

    private TextView tabRupeesBtn, tabItemsBtn, tabPlayerBtn;
    private TextView statusBannerView;
    private FrameLayout tabContentHost;

    // Rupees tab views
    private TextView rupeeValueView;

    // Items tab views
    private LinearLayout catTabsRow;
    private TextView filterAllBtn, filterHaveBtn, slotCountView;
    private GridLayout itemsGrid;
    private ScrollView itemsGridScroll;
    private ImageView detailIconView;
    private TextView detailNameView, detailOwnedView, detailNoteView, detailStatusView, detailAddBtn;

    // Player tab views
    private final TextView[] dmgButtons = new TextView[5];
    private static final int[] DMG_VALUES = {1, 2, 5, 10, 30};

    public ModMenuOverlay(Activity activity) {
        this.activity = activity;
        this.wm = activity.getWindowManager();
        this.prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        DisplayMetrics dm = activity.getResources().getDisplayMetrics();
        this.dp = Math.max(1.0f, dm.density);
        this.pillYRatio = clamp(prefs.getFloat(KEY_PILL_Y, 0.62f), 0.10f, 0.85f);
        this.tucked = prefs.getBoolean(KEY_TUCKED, false);
        this.bridge = new NativeModMenuBridge(activity, () -> main.post(onPillIconsRefresh));
    }

    public void setOnOpenChanged(Runnable listener) {
        this.onVisibilityListener = listener;
    }

    public boolean isOpen() {
        return panelShown;
    }

    public void open() {
        main.post(() -> {
            if (resumed && !closed && !panelShown) {
                showPanel();
            }
        });
    }

    public void toggle() {
        main.post(this::togglePanel);
    }

    public void dismiss() {
        main.post(this::hidePanel);
    }

    public void resume() {
        resumed = true;
        pillTries = 0;
        main.removeCallbacks(retryPillTask);
    }

    public void pause() {
        resumed = false;
        main.removeCallbacks(retryPillTask);
        main.removeCallbacks(pollTask);
        hidePanel();
        removePill();
    }

    public void close() {
        if (closed) return;
        closed = true;
        resumed = false;
        main.removeCallbacksAndMessages(null);
        hidePanel();
        removePill();
        worker.execute(bridge::close);
        worker.shutdown();
    }

    private void notifyOpenChanged() {
        if (onVisibilityListener != null) {
            onVisibilityListener.run();
        }
    }

    // -------------------------------------------------------------------------
    // Floating left-edge MOD pill
    // -------------------------------------------------------------------------

    private void ensurePillAdded() {
        if (pillAdded || closed || !resumed) return;
        View decor = activity.getWindow() != null ? activity.getWindow().getDecorView() : null;
        if (decor == null || decor.getWindowToken() == null) {
            if (pillTries++ < 80) {
                main.postDelayed(retryPillTask, 120);
            }
            return;
        }

        if (pillRoot == null) {
            pillRoot = buildPillView();
        }

        DisplayMetrics dm = activity.getResources().getDisplayMetrics();
        int flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;
        pillLp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_ATTACHED_DIALOG,
                flags,
                PixelFormat.TRANSLUCENT);
        pillLp.token = decor.getWindowToken();
        pillLp.setTitle("TotkModPill");
        pillLp.gravity = Gravity.TOP | Gravity.START;
        pillLp.x = tucked ? 0 : px(8);
        pillLp.y = Math.round(dm.heightPixels * pillYRatio);

        try {
            wm.addView(pillRoot, pillLp);
            pillAdded = true;
            updatePillAppearance();
        } catch (RuntimeException firstErr) {
            Log.w(TAG, "TYPE_APPLICATION_ATTACHED_DIALOG pill failed, retrying with TYPE_APPLICATION_PANEL", firstErr);
            pillLp.type = WindowManager.LayoutParams.TYPE_APPLICATION_PANEL;
            try {
                wm.addView(pillRoot, pillLp);
                pillAdded = true;
                updatePillAppearance();
            } catch (RuntimeException secondErr) {
                Log.w(TAG, "Mod pill window addView failed", secondErr);
                pillAdded = false;
                if (pillTries++ < 80) {
                    main.postDelayed(retryPillTask, 150);
                }
            }
        }
    }

    private void removePill() {
        if (!pillAdded || pillRoot == null) return;
        try {
            wm.removeViewImmediate(pillRoot);
        } catch (Throwable ignored) {
        }
        pillAdded = false;
    }

    private View buildPillView() {
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);

        pillLabel = new TextView(activity);
        pillLabel.setTextColor(COL_GOLD);
        pillLabel.setTextSize(12f);
        pillLabel.setTypeface(Typeface.DEFAULT_BOLD);
        pillLabel.setIncludeFontPadding(false);
        box.addView(pillLabel);

        box.setOnTouchListener(new View.OnTouchListener() {
            float downRawX, downRawY;
            int startY;
            boolean dragging;

            @Override public boolean onTouch(View v, MotionEvent ev) {
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downRawX = ev.getRawX();
                        downRawY = ev.getRawY();
                        startY = pillLp != null ? pillLp.y : 0;
                        dragging = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx = ev.getRawX() - downRawX;
                        float dy = ev.getRawY() - downRawY;
                        if (!dragging && (Math.abs(dy) > px(8) || Math.abs(dx) > px(14))) {
                            dragging = true;
                        }
                        if (dragging && pillLp != null && pillAdded) {
                            DisplayMetrics dm = activity.getResources().getDisplayMetrics();
                            int minY = px(20);
                            int maxY = Math.max(minY + 1, dm.heightPixels - px(64));
                            int ny = Math.max(minY, Math.min(maxY, Math.round(startY + dy)));
                            pillLp.y = ny;
                            pillYRatio = ny / (float) Math.max(1, dm.heightPixels);
                            try { wm.updateViewLayout(pillRoot, pillLp); } catch (Throwable ignored) {}
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (dragging) {
                            float dxUp = ev.getRawX() - downRawX;
                            if (dxUp < -px(22)) {
                                setTucked(true);
                            } else if (dxUp > px(22) && tucked) {
                                setTucked(false);
                            }
                            prefs.edit().putFloat(KEY_PILL_Y, pillYRatio).apply();
                        } else {
                            if (tucked) {
                                setTucked(false);
                            } else {
                                togglePanel();
                            }
                        }
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                        return true;
                }
                return false;
            }
        });

        box.setOnLongClickListener(v -> {
            setTucked(!tucked);
            return true;
        });

        return box;
    }

    private void setTucked(boolean tuck) {
        tucked = tuck;
        prefs.edit().putBoolean(KEY_TUCKED, tucked).apply();
        updatePillAppearance();
    }

    private void updatePillAppearance() {
        if (pillRoot == null || pillLabel == null) return;
        if (tucked) {
            pillLabel.setText("›");
            pillLabel.setPadding(px(4), px(12), px(5), px(12));
            pillRoot.setBackground(roundRect(0x99101622, 0x66D8BE78, 1, 0, 10, 10, 0));
            if (pillLp != null && pillAdded) {
                pillLp.x = 0;
                try { wm.updateViewLayout(pillRoot, pillLp); } catch (Throwable ignored) {}
            }
        } else {
            pillLabel.setText("MOD");
            pillLabel.setPadding(px(12), px(8), px(12), px(8));
            pillRoot.setBackground(roundRect(0xE6101622, COL_GOLD, 1.5f, 16, 16, 16, 16));
            pillRoot.setElevation(px(6));
            if (pillLp != null && pillAdded) {
                pillLp.x = px(8);
                try { wm.updateViewLayout(pillRoot, pillLp); } catch (Throwable ignored) {}
            }
        }
    }

    // -------------------------------------------------------------------------
    // Floating Modal Overlay Panel
    // -------------------------------------------------------------------------

    private void togglePanel() {
        if (panelShown) hidePanel();
        else showPanel();
    }

    private void showPanel() {
        if (panelShown || closed || !resumed) return;
        View decor = activity.getWindow() != null ? activity.getWindow().getDecorView() : null;
        if (decor == null || decor.getWindowToken() == null) return;

        if (panelBackdrop == null) {
            buildPanel();
        }
        panelLp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_ATTACHED_DIALOG,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_DIM_BEHIND,
                PixelFormat.TRANSLUCENT);
        panelLp.token = decor.getWindowToken();
        panelLp.setTitle("TotkModMenu");
        panelLp.dimAmount = 0.35f;

        try {
            wm.addView(panelBackdrop, panelLp);
        } catch (RuntimeException firstErr) {
            Log.w(TAG, "TYPE_APPLICATION_ATTACHED_DIALOG panel failed, retrying with TYPE_APPLICATION_PANEL", firstErr);
            panelLp.type = WindowManager.LayoutParams.TYPE_APPLICATION_PANEL;
            try {
                wm.addView(panelBackdrop, panelLp);
            } catch (RuntimeException secondErr) {
                Log.w(TAG, "Mod panel window addView failed", secondErr);
                panelShown = false;
                return;
            }
        }
        panelShown = true;
        if (pillRoot != null) pillRoot.setVisibility(View.GONE);
        panelBackdrop.requestFocus();
        notifyOpenChanged();
        renderActiveTab();
        refreshAsync(true);
        main.removeCallbacks(pollTask);
        main.postDelayed(pollTask, 550);
    }

    private void hidePanel() {
        main.removeCallbacks(pollTask);
        if (!panelShown) return;
        try {
            if (panelBackdrop != null) wm.removeViewImmediate(panelBackdrop);
        } catch (Throwable ignored) {
        }
        panelShown = false;
        if (pillRoot != null) pillRoot.setVisibility(View.VISIBLE);
        notifyOpenChanged();
    }

    private void buildPanel() {
        panelBackdrop = new FrameLayout(activity) {
            @Override public boolean dispatchKeyEvent(KeyEvent event) {
                if (event.getKeyCode() == KeyEvent.KEYCODE_BACK) {
                    if (event.getAction() == KeyEvent.ACTION_UP) {
                        hidePanel();
                    }
                    return true;
                }
                return super.dispatchKeyEvent(event);
            }
        };
        panelBackdrop.setBackgroundColor(COL_BACKDROP);
        panelBackdrop.setFocusableInTouchMode(true);
        panelBackdrop.setOnClickListener(v -> hidePanel());

        DisplayMetrics dm = activity.getResources().getDisplayMetrics();
        int cardW = Math.min(Math.round(dm.widthPixels * 0.88f), px(760));
        int cardH = Math.min(Math.round(dm.heightPixels * 0.86f), px(480));

        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundRect(COL_PANEL_BG, COL_GOLD, 1.5f, 14, 14, 14, 14));
        card.setPadding(px(14), px(10), px(14), px(10));
        card.setClickable(true); // prevent backdrop click from closing when tapping card

        FrameLayout.LayoutParams cardLp = new FrameLayout.LayoutParams(cardW, cardH, Gravity.CENTER);
        panelBackdrop.addView(card, cardLp);

        // Top Header + 3 Tabs
        LinearLayout header = new LinearLayout(activity);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(0, 0, 0, px(8));

        TextView title = new TextView(activity);
        title.setText("TOTK MOD MENU");
        title.setTextColor(COL_GOLD);
        title.setTextSize(15f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f);
        header.addView(title, titleLp);

        tabRupeesBtn = makeTopTabButton("Rupees", TopTab.RUPEES);
        tabItemsBtn = makeTopTabButton("Items", TopTab.ITEMS);
        tabPlayerBtn = makeTopTabButton("Player", TopTab.PLAYER);
        header.addView(tabRupeesBtn, marginLp(0, 0, px(6), 0));
        header.addView(tabItemsBtn, marginLp(0, 0, px(6), 0));
        header.addView(tabPlayerBtn);
        card.addView(header);

        // Thin divider
        View div = new View(activity);
        div.setBackgroundColor(0x33D8BE78);
        card.addView(div, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(1)));

        // Non-blocking status banner
        statusBannerView = new TextView(activity);
        statusBannerView.setTextSize(11.5f);
        statusBannerView.setPadding(px(8), px(4), px(8), px(4));
        statusBannerView.setVisibility(View.GONE);
        LinearLayout.LayoutParams bannerLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bannerLp.topMargin = px(6);
        card.addView(statusBannerView, bannerLp);

        // Tab content host
        tabContentHost = new FrameLayout(activity);
        LinearLayout.LayoutParams hostLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.0f);
        hostLp.topMargin = px(8);
        card.addView(tabContentHost, hostLp);

        // Footer bar with Tuck button on left + "X Close" button on bottom-right
        LinearLayout footer = new LinearLayout(activity);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        footer.setPadding(0, px(8), 0, 0);

        TextView shortcutHint = new TextView(activity);
        shortcutHint.setText("Shortcut: ZL/LT + R3");
        shortcutHint.setTextColor(COL_MUTED);
        shortcutHint.setTextSize(11.5f);
        footer.addView(shortcutHint);

        View spacer = new View(activity);
        footer.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        TextView closeBtn = new TextView(activity);
        closeBtn.setText("X Close");
        closeBtn.setTextColor(COL_TEXT);
        closeBtn.setTextSize(13f);
        closeBtn.setTypeface(Typeface.DEFAULT_BOLD);
        closeBtn.setPadding(px(16), px(7), px(16), px(7));
        closeBtn.setBackground(roundRect(0xCC2A1A22, 0xAAFF7A7A, 1f, 10, 10, 10, 10));
        closeBtn.setOnClickListener(v -> hidePanel());
        footer.addView(closeBtn);

        card.addView(footer);
        updateTopTabsStyle();
    }

    private TextView makeTopTabButton(String label, TopTab tab) {
        TextView tv = new TextView(activity);
        tv.setText(label);
        tv.setTextSize(13f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(px(14), px(6), px(14), px(6));
        tv.setOnClickListener(v -> {
            if (currentTab != tab) {
                currentTab = tab;
                updateTopTabsStyle();
                renderActiveTab();
            }
        });
        return tv;
    }

    private void updateTopTabsStyle() {
        styleTab(tabRupeesBtn, currentTab == TopTab.RUPEES);
        styleTab(tabItemsBtn, currentTab == TopTab.ITEMS);
        styleTab(tabPlayerBtn, currentTab == TopTab.PLAYER);
    }

    private void styleTab(TextView tv, boolean active) {
        if (tv == null) return;
        if (active) {
            tv.setTextColor(0xFF0E131D);
            tv.setBackground(roundRect(COL_GOLD, COL_GOLD, 1f, 8, 8, 8, 8));
        } else {
            tv.setTextColor(COL_TEXT);
            tv.setBackground(roundRect(COL_CARD_BG, COL_BORDER, 1f, 8, 8, 8, 8));
        }
    }

    private void showBanner(String msg, boolean warning) {
        bannerMessage = msg == null ? "" : msg;
        bannerIsWarning = warning;
        if (statusBannerView == null) return;
        if (bannerMessage.isEmpty()) {
            statusBannerView.setVisibility(View.GONE);
        } else {
            statusBannerView.setVisibility(View.VISIBLE);
            statusBannerView.setText(bannerMessage);
            statusBannerView.setTextColor(warning ? COL_WARN : COL_CYAN);
            statusBannerView.setBackground(roundRect(
                    warning ? 0x443B2710 : 0x4410332C,
                    warning ? COL_WARN : COL_CYAN,
                    1f, 8, 8, 8, 8));
        }
    }

    private void renderActiveTab() {
        if (tabContentHost == null) return;
        tabContentHost.removeAllViews();
        switch (currentTab) {
            case RUPEES:
                tabContentHost.addView(buildRupeesTab());
                updateRupeeText();
                break;
            case ITEMS:
                tabContentHost.addView(buildItemsTab());
                renderItemsGrid();
                renderItemDetail();
                break;
            case PLAYER:
                tabContentHost.addView(buildPlayerTab());
                break;
        }
    }

    // -------------------------------------------------------------------------
    // Tab 1: Rupees
    // -------------------------------------------------------------------------

    private View buildRupeesTab() {
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setPadding(px(16), px(12), px(16), px(12));
        root.setBackground(roundRect(COL_CARD_BG, COL_BORDER, 1f, 12, 12, 12, 12));

        rupeeValueView = new TextView(activity);
        rupeeValueView.setTextColor(COL_GOLD);
        rupeeValueView.setTextSize(26f);
        rupeeValueView.setTypeface(Typeface.DEFAULT_BOLD);
        rupeeValueView.setGravity(Gravity.CENTER);
        root.addView(rupeeValueView);

        TextView subtitle = new TextView(activity);
        subtitle.setText("A wallet holds up to 999,999");
        subtitle.setTextColor(COL_MUTED);
        subtitle.setTextSize(13f);
        subtitle.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = px(4);
        subLp.bottomMargin = px(20);
        root.addView(subtitle, subLp);

        LinearLayout btnRow = new LinearLayout(activity);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.CENTER);

        btnRow.addView(makeRupeeActionButton("+100", 100, false), marginLp(0, 0, px(10), 0));
        btnRow.addView(makeRupeeActionButton("+1,000", 1000, false), marginLp(0, 0, px(10), 0));
        btnRow.addView(makeRupeeActionButton("+10,000", 10000, false), marginLp(0, 0, px(10), 0));
        btnRow.addView(makeRupeeActionButton("Max", 0, true));
        root.addView(btnRow);

        TextView helper = new TextView(activity);
        helper.setText("Tap an amount to add it");
        helper.setTextColor(COL_MUTED);
        helper.setTextSize(12.5f);
        helper.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams helpLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        helpLp.topMargin = px(20);
        root.addView(helper, helpLp);

        return root;
    }

    private TextView makeRupeeActionButton(String text, int delta, boolean setMax) {
        TextView btn = new TextView(activity);
        btn.setText(text);
        btn.setTextColor(setMax ? 0xFF0E131D : COL_TEXT);
        btn.setTextSize(14f);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setGravity(Gravity.CENTER);
        btn.setMinWidth(px(92));
        btn.setPadding(px(16), px(12), px(16), px(12));
        btn.setBackground(roundRect(
                setMax ? COL_CYAN : COL_CARD_ALT,
                setMax ? COL_CYAN : COL_GOLD,
                1.2f, 10, 10, 10, 10));
        btn.setOnClickListener(v -> runBridgeAction(() -> bridge.addRupees(delta, setMax)));
        return btn;
    }

    private void updateRupeeText() {
        if (rupeeValueView == null) return;
        if (lastSnapshot != null && lastSnapshot.ready) {
            String formatted = NumberFormat.getIntegerInstance(Locale.US).format(Math.max(0, lastSnapshot.rupees));
            rupeeValueView.setText("Rupees: " + formatted);
        } else {
            rupeeValueView.setText("Rupees: --");
        }
    }

    // -------------------------------------------------------------------------
    // Tab 2: Items
    // -------------------------------------------------------------------------

    private View buildItemsTab() {
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);

        // Top controls row: Category sub-tabs + Have/All toggles
        LinearLayout topControls = new LinearLayout(activity);
        topControls.setOrientation(LinearLayout.HORIZONTAL);
        topControls.setGravity(Gravity.CENTER_VERTICAL);
        topControls.setPadding(0, 0, 0, px(6));

        catTabsRow = new LinearLayout(activity);
        catTabsRow.setOrientation(LinearLayout.HORIZONTAL);
        for (ModMenuBridge.Category cat : ModMenuBridge.Category.values()) {
            TextView tv = new TextView(activity);
            tv.setText(cat.label);
            tv.setTag(cat);
            tv.setTextSize(11.5f);
            tv.setTypeface(Typeface.DEFAULT_BOLD);
            tv.setPadding(px(10), px(5), px(10), px(5));
            tv.setOnClickListener(v -> {
                if (currentCategory != cat) {
                    currentCategory = cat;
                    selectedItem = null;
                    styleCategoryTabs();
                    renderItemsGrid();
                    renderItemDetail();
                }
            });
            catTabsRow.addView(tv, marginLp(0, 0, px(5), 0));
        }

        android.widget.HorizontalScrollView hScroll = new android.widget.HorizontalScrollView(activity);
        hScroll.setHorizontalScrollBarEnabled(false);
        hScroll.addView(catTabsRow);
        topControls.addView(hScroll, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        filterAllBtn = new TextView(activity);
        filterAllBtn.setText("All");
        filterAllBtn.setTextSize(11.5f);
        filterAllBtn.setTypeface(Typeface.DEFAULT_BOLD);
        filterAllBtn.setPadding(px(10), px(5), px(10), px(5));
        filterAllBtn.setOnClickListener(v -> {
            if (onlyOwned) {
                onlyOwned = false;
                styleFilterButtons();
                renderItemsGrid();
                renderItemDetail();
            }
        });

        filterHaveBtn = new TextView(activity);
        filterHaveBtn.setText("Have");
        filterHaveBtn.setTextSize(11.5f);
        filterHaveBtn.setTypeface(Typeface.DEFAULT_BOLD);
        filterHaveBtn.setPadding(px(10), px(5), px(10), px(5));
        filterHaveBtn.setOnClickListener(v -> {
            if (!onlyOwned) {
                onlyOwned = true;
                styleFilterButtons();
                renderItemsGrid();
                renderItemDetail();
            }
        });

        topControls.addView(filterHaveBtn, marginLp(px(6), 0, px(4), 0));
        topControls.addView(filterAllBtn);
        root.addView(topControls);

        // Split pane: left item grid, right detail panel
        LinearLayout split = new LinearLayout(activity);
        split.setOrientation(LinearLayout.HORIZONTAL);
        split.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout leftPane = new LinearLayout(activity);
        leftPane.setOrientation(LinearLayout.VERTICAL);
        leftPane.setBackground(roundRect(COL_CARD_BG, COL_BORDER, 1f, 10, 10, 10, 10));
        leftPane.setPadding(px(6), px(6), px(6), px(6));
        LinearLayout.LayoutParams leftLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.45f);
        leftLp.rightMargin = px(8);

        slotCountView = new TextView(activity);
        slotCountView.setTextColor(COL_MUTED);
        slotCountView.setTextSize(11f);
        slotCountView.setPadding(px(4), 0, px(4), px(4));
        leftPane.addView(slotCountView);

        itemsGridScroll = new ScrollView(activity);
        itemsGrid = new GridLayout(activity);
        itemsGrid.setColumnCount(3);
        itemsGridScroll.addView(itemsGrid, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        leftPane.addView(itemsGridScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        split.addView(leftPane, leftLp);

        // Right detail panel
        LinearLayout rightPane = new LinearLayout(activity);
        rightPane.setOrientation(LinearLayout.VERTICAL);
        rightPane.setGravity(Gravity.CENTER_HORIZONTAL);
        rightPane.setBackground(roundRect(COL_CARD_BG, COL_BORDER, 1f, 10, 10, 10, 10));
        rightPane.setPadding(px(12), px(12), px(12), px(12));
        LinearLayout.LayoutParams rightLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.0f);

        detailIconView = new ImageView(activity);
        detailIconView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(px(64), px(64));
        iconLp.bottomMargin = px(8);
        rightPane.addView(detailIconView, iconLp);

        detailNameView = new TextView(activity);
        detailNameView.setTextColor(COL_GOLD);
        detailNameView.setTextSize(14f);
        detailNameView.setTypeface(Typeface.DEFAULT_BOLD);
        detailNameView.setGravity(Gravity.CENTER);
        rightPane.addView(detailNameView);

        detailNoteView = new TextView(activity);
        detailNoteView.setTextColor(COL_MUTED);
        detailNoteView.setTextSize(11.5f);
        detailNoteView.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams noteLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        noteLp.topMargin = px(4);
        rightPane.addView(detailNoteView, noteLp);

        detailOwnedView = new TextView(activity);
        detailOwnedView.setTextColor(COL_TEXT);
        detailOwnedView.setTextSize(12.5f);
        detailOwnedView.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams ownedLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ownedLp.topMargin = px(10);
        rightPane.addView(detailOwnedView, ownedLp);

        detailStatusView = new TextView(activity);
        detailStatusView.setTextColor(COL_WARN);
        detailStatusView.setTextSize(11.5f);
        detailStatusView.setGravity(Gravity.CENTER);
        detailStatusView.setVisibility(View.GONE);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stLp.topMargin = px(8);
        rightPane.addView(detailStatusView, stLp);

        View detailSpacer = new View(activity);
        rightPane.addView(detailSpacer, new LinearLayout.LayoutParams(1, 0, 1f));

        detailAddBtn = new TextView(activity);
        detailAddBtn.setText("Add");
        detailAddBtn.setTextColor(0xFF0E131D);
        detailAddBtn.setTextSize(13.5f);
        detailAddBtn.setTypeface(Typeface.DEFAULT_BOLD);
        detailAddBtn.setGravity(Gravity.CENTER);
        detailAddBtn.setPadding(px(18), px(9), px(18), px(9));
        detailAddBtn.setBackground(roundRect(COL_CYAN, COL_CYAN, 1f, 10, 10, 10, 10));
        detailAddBtn.setOnClickListener(v -> onAddSelectedItem());
        rightPane.addView(detailAddBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        split.addView(rightPane, rightLp);
        root.addView(split);

        styleCategoryTabs();
        styleFilterButtons();
        return root;
    }

    private void styleCategoryTabs() {
        if (catTabsRow == null) return;
        for (int i = 0; i < catTabsRow.getChildCount(); i++) {
            View child = catTabsRow.getChildAt(i);
            if (!(child instanceof TextView)) continue;
            TextView tv = (TextView) child;
            boolean active = child.getTag() == currentCategory;
            tv.setTextColor(active ? 0xFF0E131D : COL_TEXT);
            tv.setBackground(roundRect(
                    active ? COL_CYAN : COL_CARD_ALT,
                    active ? COL_CYAN : 0x44A2B1C4,
                    1f, 8, 8, 8, 8));
        }
    }

    private void styleFilterButtons() {
        if (filterAllBtn == null || filterHaveBtn == null) return;
        filterAllBtn.setTextColor(!onlyOwned ? 0xFF0E131D : COL_TEXT);
        filterAllBtn.setBackground(roundRect(!onlyOwned ? COL_GOLD : COL_CARD_ALT, COL_BORDER, 1f, 8, 8, 8, 8));
        filterHaveBtn.setTextColor(onlyOwned ? 0xFF0E131D : COL_TEXT);
        filterHaveBtn.setBackground(roundRect(onlyOwned ? COL_GOLD : COL_CARD_ALT, COL_BORDER, 1f, 8, 8, 8, 8));
    }

    private void renderItemsGrid() {
        if (itemsGrid == null) return;
        itemsGrid.removeAllViews();

        if (slotCountView != null) {
            int used = 0;
            int cap = currentCategory.defaultSlotCap;
            if (lastSnapshot != null && lastSnapshot.ready) {
                Integer u = lastSnapshot.usedSlots.get(currentCategory);
                Integer c = lastSnapshot.maxSlots.get(currentCategory);
                if (u != null) used = u;
                if (c != null && c > 0) cap = c;
            }
            slotCountView.setText(currentCategory.label + " Pouch: " + used + " / " + cap
                    + (onlyOwned ? " (Owned)" : " (All)"));
        }

        List<ModMenuBridge.ItemEntry> items = bridge.itemsFor(currentCategory, onlyOwned, lastSnapshot);
        if (items.isEmpty()) {
            selectedItem = null;
            TextView empty = new TextView(activity);
            empty.setText(onlyOwned
                    ? "No owned items detected in this pouch."
                    : "No catalog items listed in this category.");
            empty.setTextColor(COL_MUTED);
            empty.setTextSize(12.5f);
            empty.setPadding(px(10), px(16), px(10), px(16));
            itemsGrid.addView(empty);
            return;
        }

        boolean foundSelected = false;
        for (ModMenuBridge.ItemEntry item : items) {
            if (selectedItem != null && item.actorId.equals(selectedItem.actorId)) {
                selectedItem = item;
                foundSelected = true;
                break;
            }
        }
        if (!foundSelected) {
            selectedItem = items.get(0);
        }

        for (ModMenuBridge.ItemEntry item : items) {
            boolean isSel = selectedItem != null && item.actorId.equals(selectedItem.actorId);
            LinearLayout tile = new LinearLayout(activity);
            tile.setOrientation(LinearLayout.VERTICAL);
            tile.setGravity(Gravity.CENTER_HORIZONTAL);
            tile.setPadding(px(6), px(6), px(6), px(6));
            tile.setBackground(roundRect(
                    isSel ? 0xCC243652 : COL_CARD_ALT,
                    isSel ? COL_CYAN : 0x33A2B1C4,
                    isSel ? 1.5f : 1f, 8, 8, 8, 8));

            ImageView iv = new ImageView(activity);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            String label = bridge.resolveItemName(item);
            Bitmap bmp = bridge.itemIcon(item.actorId);
            if (bmp != null) {
                iv.setImageBitmap(bmp);
            } else {
                iv.setImageDrawable(new ItemFallbackDrawable(label, item.category));
            }
            tile.addView(iv, new LinearLayout.LayoutParams(px(36), px(36)));

            TextView tv = new TextView(activity);
            tv.setText(label);
            tv.setTextColor(isSel ? COL_CYAN : COL_TEXT);
            tv.setTextSize(10.5f);
            tv.setMaxLines(2);
            tv.setEllipsize(TextUtils.TruncateAt.END);
            tv.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams nameLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            nameLp.topMargin = px(4);
            tile.addView(tv, nameLp);

            ModMenuBridge.OwnedInfo owned = lastSnapshot != null ? lastSnapshot.ownedByActor.get(item.actorId) : null;
            if (owned != null && owned.totalCount > 0) {
                TextView badge = new TextView(activity);
                badge.setText("x" + owned.totalCount);
                badge.setTextColor(COL_GOLD);
                badge.setTextSize(9.5f);
                badge.setTypeface(Typeface.DEFAULT_BOLD);
                tile.addView(badge);
            }

            tile.setOnClickListener(v -> {
                selectedItem = item;
                if (detailStatusView != null) detailStatusView.setVisibility(View.GONE);
                renderItemsGrid();
                renderItemDetail();
            });

            GridLayout.LayoutParams glp = new GridLayout.LayoutParams();
            glp.width = 0;
            glp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            glp.columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f);
            glp.setMargins(px(3), px(3), px(3), px(3));
            itemsGrid.addView(tile, glp);
        }
    }

    private void renderItemDetail() {
        if (detailNameView == null) return;
        if (selectedItem == null) {
            detailIconView.setImageDrawable(null);
            detailNameView.setText("Select an item");
            detailNoteView.setText("");
            detailOwnedView.setText("");
            detailAddBtn.setEnabled(false);
            detailAddBtn.setAlpha(0.5f);
            return;
        }
        String label = bridge.resolveItemName(selectedItem);
        Bitmap bmp = bridge.itemIcon(selectedItem.actorId);
        if (bmp != null) {
            detailIconView.setImageBitmap(bmp);
        } else {
            detailIconView.setImageDrawable(new ItemFallbackDrawable(label, selectedItem.category));
        }
        detailNameView.setText(label);
        detailNoteView.setText(selectedItem.note != null && !selectedItem.note.isEmpty()
                ? selectedItem.note
                : selectedItem.actorId);

        ModMenuBridge.OwnedInfo owned = lastSnapshot != null ? lastSnapshot.ownedByActor.get(selectedItem.actorId) : null;
        if (owned == null || owned.totalCount <= 0) {
            detailOwnedView.setText("You have none");
            detailOwnedView.setTextColor(COL_MUTED);
        } else {
            StringBuilder sb = new StringBuilder();
            sb.append("Owned: ").append(owned.totalCount);
            if (owned.equipped) sb.append(" (Equipped)");
            if (owned.bestDurability > 0) sb.append("  |  Durability ").append(owned.bestDurability);
            detailOwnedView.setText(sb.toString());
            detailOwnedView.setTextColor(COL_CYAN);
        }
        detailAddBtn.setText(selectedItem.defaultAdd > 1 ? "Add +" + selectedItem.defaultAdd : "Add");
        detailAddBtn.setEnabled(true);
        detailAddBtn.setAlpha(1.0f);
    }

    private void onAddSelectedItem() {
        if (selectedItem == null) return;
        final ModMenuBridge.ItemEntry item = selectedItem;
        final ModMenuBridge.SnapshotState snap = lastSnapshot;
        if (snap != null && snap.ready && !item.category.stackable) {
            Integer used = snap.usedSlots.get(item.category);
            Integer cap = snap.maxSlots.get(item.category);
            if (used != null && cap != null && cap > 0 && used >= cap) {
                if (detailStatusView != null) {
                    detailStatusView.setText("That pouch has no free slot");
                    detailStatusView.setVisibility(View.VISIBLE);
                }
                showBanner("That pouch has no free slot", true);
                return;
            }
        }
        worker.execute(() -> {
            ModMenuBridge.ActionResult res = bridge.addItem(item, snap);
            ModMenuBridge.SnapshotState refreshed = bridge.refreshSnapshot();
            main.post(() -> {
                if (refreshed != null) lastSnapshot = refreshed;
                if (detailStatusView != null) {
                    detailStatusView.setText(res.message);
                    detailStatusView.setTextColor(res.ok ? COL_CYAN : COL_WARN);
                    detailStatusView.setVisibility(View.VISIBLE);
                }
                showBanner(res.message, !res.ok || res.stubbed);
                if (currentTab == TopTab.ITEMS) {
                    renderItemsGrid();
                    renderItemDetail();
                }
            });
        });
    }

    // -------------------------------------------------------------------------
    // Tab 3: Player (Locks & Extra Tweaks)
    // -------------------------------------------------------------------------

    private View buildPlayerTab() {
        ScrollView scroll = new ScrollView(activity);
        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(0, 0, px(4), 0);

        final ModMenuBridge.LocksState locks = bridge.currentLocks();
        final ModMenuBridge.TweaksState tweaks = bridge.currentTweaks();

        content.addView(makeSectionTitle("LOCKS (PERSISTENT WHILE ACTIVE)"));

        content.addView(makeToggleRow(
                "Health lock",
                "Hearts refill to full several times a second.",
                bridge.isHookVerified("health_lock"),
                locks.healthLock,
                checked -> {
                    locks.healthLock = checked;
                    runBridgeAction(() -> bridge.applyLocks(locks));
                }));

        content.addView(makeToggleRow(
                "No gloom damage",
                "Gloom no longer breaks hearts.",
                bridge.isHookVerified("no_gloom_damage"),
                locks.noGloomDamage,
                checked -> {
                    locks.noGloomDamage = checked;
                    runBridgeAction(() -> bridge.applyLocks(locks));
                }));

        content.addView(makeToggleRow(
                "Infinite stamina",
                "Stamina wheel refills to full several times a second.",
                bridge.isHookVerified("infinite_stamina"),
                locks.infiniteStamina,
                checked -> {
                    locks.infiniteStamina = checked;
                    runBridgeAction(() -> bridge.applyLocks(locks));
                }));

        content.addView(makeToggleRow(
                "Infinite Zonai battery",
                "Zonai battery refills to full several times a second once unlocked.",
                bridge.isHookVerified("battery"),
                locks.infiniteZonaiBattery,
                checked -> {
                    locks.infiniteZonaiBattery = checked;
                    runBridgeAction(() -> bridge.applyLocks(locks));
                }));

        content.addView(makeToggleRow(
                "Unbreakable weapons",
                "Held weapon, bow, and shield stay at full durability.",
                bridge.isHookVerified("unbreakable_weapons"),
                locks.unbreakableWeapons,
                checked -> {
                    locks.unbreakableWeapons = checked;
                    runBridgeAction(() -> bridge.applyLocks(locks));
                }));

        content.addView(makeToggleRow(
                "Infinite Zonai device durability",
                "Deployed Zonai wings, wheels, and devices do not expire early.",
                bridge.isHookVerified("zonai_durability"),
                locks.infiniteZonaiDurability,
                checked -> {
                    locks.infiniteZonaiDurability = checked;
                    runBridgeAction(() -> bridge.applyLocks(locks));
                }));

        LinearLayout tweaksHeader = new LinearLayout(activity);
        tweaksHeader.setPadding(0, px(10), 0, 0);
        tweaksHeader.addView(makeSectionTitle("EXTRA TWEAKS"));
        content.addView(tweaksHeader);

        // Damage Multiplier mutually exclusive selector
        LinearLayout dmgCard = new LinearLayout(activity);
        dmgCard.setOrientation(LinearLayout.VERTICAL);
        dmgCard.setBackground(roundRect(COL_CARD_BG, COL_BORDER, 1f, 10, 10, 10, 10));
        dmgCard.setPadding(px(12), px(10), px(12), px(10));
        LinearLayout.LayoutParams dmgLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dmgLp.bottomMargin = px(8);

        LinearLayout dmgTitleRow = new LinearLayout(activity);
        dmgTitleRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView dmgTitle = new TextView(activity);
        dmgTitle.setText("Damage Multiplier");
        dmgTitle.setTextColor(COL_TEXT);
        dmgTitle.setTextSize(13.5f);
        dmgTitle.setTypeface(Typeface.DEFAULT_BOLD);
        dmgTitleRow.addView(dmgTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        dmgTitleRow.addView(makeHookBadge(bridge.isHookVerified("damage_multiplier")));
        dmgCard.addView(dmgTitleRow);

        LinearLayout dmgRow = new LinearLayout(activity);
        dmgRow.setOrientation(LinearLayout.HORIZONTAL);
        dmgRow.setPadding(0, px(8), 0, 0);
        String[] dmgLabels = {"1x (Default)", "2x", "5x", "10x", "30x"};
        for (int i = 0; i < DMG_VALUES.length; i++) {
            final int val = DMG_VALUES[i];
            TextView pill = new TextView(activity);
            pill.setText(dmgLabels[i]);
            pill.setTextSize(11.5f);
            pill.setTypeface(Typeface.DEFAULT_BOLD);
            pill.setGravity(Gravity.CENTER);
            pill.setPadding(px(10), px(7), px(10), px(7));
            pill.setOnClickListener(v -> {
                tweaks.damageMultiplier = val;
                styleDamagePills(val);
                runBridgeAction(() -> bridge.applyTweaks(tweaks));
            });
            dmgButtons[i] = pill;
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i < DMG_VALUES.length - 1) plp.rightMargin = px(6);
            dmgRow.addView(pill, plp);
        }
        styleDamagePills(tweaks.damageMultiplier);
        dmgCard.addView(dmgRow);
        content.addView(dmgCard, dmgLp);

        content.addView(makeToggleRow(
                "2x Swimming Speed",
                "Doubles swimming traversal speed across water.",
                bridge.isHookVerified("swim_speed_2x"),
                tweaks.swimSpeed2x,
                checked -> {
                    tweaks.swimSpeed2x = checked;
                    runBridgeAction(() -> bridge.applyTweaks(tweaks));
                }));

        content.addView(makeToggleRow(
                "High Jump",
                "Increases jump impulse height.",
                bridge.isHookVerified("high_jump"),
                tweaks.highJump,
                checked -> {
                    tweaks.highJump = checked;
                    runBridgeAction(() -> bridge.applyTweaks(tweaks));
                }));

        content.addView(makeToggleRow(
                "Faster Gliding",
                "Increases paraglider horizontal flight speed.",
                bridge.isHookVerified("fast_glide"),
                tweaks.fastGlide,
                checked -> {
                    tweaks.fastGlide = checked;
                    runBridgeAction(() -> bridge.applyTweaks(tweaks));
                }));

        // Read-only info card for All Map & Teleport Locations
        LinearLayout noteCard = new LinearLayout(activity);
        noteCard.setOrientation(LinearLayout.VERTICAL);
        noteCard.setBackground(roundRect(0x99121B2B, 0x55A2B1C4, 1f, 10, 10, 10, 10));
        noteCard.setPadding(px(12), px(10), px(12), px(10));
        TextView noteTitle = new TextView(activity);
        noteTitle.setText("All Map & Teleport Locations (Save-Based)");
        noteTitle.setTextColor(COL_GOLD);
        noteTitle.setTextSize(12.5f);
        noteTitle.setTypeface(Typeface.DEFAULT_BOLD);
        noteCard.addView(noteTitle);

        TextView noteBody = new TextView(activity);
        noteBody.setText(bridge.mapTeleportNote());
        noteBody.setTextColor(COL_MUTED);
        noteBody.setTextSize(11.5f);
        LinearLayout.LayoutParams nbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nbLp.topMargin = px(4);
        noteCard.addView(noteBody, nbLp);
        content.addView(noteCard, marginLp(0, px(4), 0, px(6)));

        scroll.addView(content);
        return scroll;
    }

    private void styleDamagePills(int activeMultiplier) {
        for (int i = 0; i < dmgButtons.length; i++) {
            TextView tv = dmgButtons[i];
            if (tv == null) continue;
            boolean active = DMG_VALUES[i] == activeMultiplier;
            tv.setTextColor(active ? 0xFF0E131D : COL_TEXT);
            tv.setBackground(roundRect(
                    active ? COL_CYAN : COL_CARD_ALT,
                    active ? COL_CYAN : 0x44A2B1C4,
                    1f, 8, 8, 8, 8));
        }
    }

    private interface ToggleCallback {
        void onChanged(boolean checked);
    }

    private View makeToggleRow(String title, String subtitle, boolean verified, boolean initial, ToggleCallback cb) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(roundRect(COL_CARD_BG, COL_BORDER, 1f, 10, 10, 10, 10));
        row.setPadding(px(12), px(9), px(12), px(9));
        row.setClickable(true);

        LinearLayout texts = new LinearLayout(activity);
        texts.setOrientation(LinearLayout.VERTICAL);

        LinearLayout titleLine = new LinearLayout(activity);
        titleLine.setOrientation(LinearLayout.HORIZONTAL);
        titleLine.setGravity(Gravity.CENTER_VERTICAL);

        TextView titleTv = new TextView(activity);
        titleTv.setText(title);
        titleTv.setTextColor(COL_TEXT);
        titleTv.setTextSize(13.5f);
        titleTv.setTypeface(Typeface.DEFAULT_BOLD);
        titleLine.addView(titleTv);

        titleLine.addView(makeHookBadge(verified), marginLp(px(8), 0, 0, 0));
        texts.addView(titleLine);

        TextView subTv = new TextView(activity);
        subTv.setText(subtitle);
        subTv.setTextColor(COL_MUTED);
        subTv.setTextSize(11.5f);
        texts.addView(subTv, marginLp(0, px(2), 0, 0));

        row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final boolean[] state = {initial};
        final TextView pill = new TextView(activity);
        pill.setTextSize(12f);
        pill.setTypeface(Typeface.DEFAULT_BOLD);
        pill.setGravity(Gravity.CENTER);
        pill.setMinWidth(px(58));
        pill.setPadding(px(14), px(7), px(14), px(7));
        styleTogglePill(pill, state[0]);

        View.OnClickListener toggleClick = v -> {
            state[0] = !state[0];
            styleTogglePill(pill, state[0]);
            cb.onChanged(state[0]);
        };
        row.setOnClickListener(toggleClick);
        pill.setOnClickListener(toggleClick);
        row.addView(pill, marginLp(px(10), 0, 0, 0));

        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.bottomMargin = px(7);
        row.setLayoutParams(rlp);
        return row;
    }

    private void styleTogglePill(TextView pill, boolean on) {
        if (on) {
            pill.setText("ON");
            pill.setTextColor(0xFF0E131D);
            pill.setBackground(roundRect(COL_CYAN, COL_CYAN, 1.2f, 10, 10, 10, 10));
        } else {
            pill.setText("OFF");
            pill.setTextColor(COL_MUTED);
            pill.setBackground(roundRect(COL_CARD_ALT, 0x66A2B1C4, 1.2f, 10, 10, 10, 10));
        }
    }

    private TextView makeHookBadge(boolean verified) {
        TextView badge = new TextView(activity);
        badge.setText(verified ? "1.4.3 Live" : "1.4.3 Stub");
        badge.setTextColor(verified ? COL_CYAN : COL_WARN);
        badge.setTextSize(9.5f);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        badge.setPadding(px(6), px(2), px(6), px(2));
        badge.setBackground(roundRect(
                verified ? 0x3366E2C8 : 0x33FFB454,
                verified ? 0x8866E2C8 : 0x88FFB454,
                1f, 6, 6, 6, 6));
        return badge;
    }

    private TextView makeSectionTitle(String text) {
        TextView tv = new TextView(activity);
        tv.setText(text);
        tv.setTextColor(COL_GOLD);
        tv.setTextSize(11.5f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(px(2), 0, 0, px(6));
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
    // Helpers & Fallback Item Badge Drawable
    // -------------------------------------------------------------------------

    private int px(float d) {
        return Math.round(d * dp);
    }

    private static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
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
                default: this.accent = 0xFF66E2C8; break;
            }
            bgPaint.setColor(0xFF1A2538);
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
