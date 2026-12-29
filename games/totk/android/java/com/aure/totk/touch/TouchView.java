package com.aure.totk.touch;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.CornerPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.util.Log;
import android.util.SparseArray;
import android.view.Choreographer;
import android.view.MotionEvent;
import android.view.View;
import java.util.Arrays;

final class TouchView extends View {
    private static final String TAG = "TotkTouch";
    private static final int PRESS_FILL = 0xFF065E25, PRESS_LINE = 0xFF89E8A9;
    private static final float THRU_INNER = 0.4f, SKEW = -0.158f;
    private static final long LOCK_HOLD_MS = 1200L;
    private static final int LAYOUT_DEF_VER = 2;
    private static final float[] SYS_X = {42.5f, 50f, 57.5f};
    private TouchLayout.Btn[] bs = TouchLayout.defaults();
    private TouchLayout.StickDef[] sticks = TouchLayout.defaultSticks();
    private final TouchLayout.Btn sys = new TouchLayout.Btn("", 0, 0, 4.9f, 3.5f, 100, -1, 0, 0);
    private boolean[] toggled = new boolean[bs.length];
    private float[] anim = new float[bs.length];
    private final SparseArray<Ptr> ptrs = new SparseArray<>();
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), tp = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final Matrix mx = new Matrix();
    private final RectF rs = new RectF();
    private final float[] hp = new float[96];
    private final Vibrator vib;
    private final float density;
    private boolean hidden, forceShow, controller, nativeOk = true, looping, animating;
    private boolean showRStick = false, swipeLook = true, gyroEnabled = false, invertY = false;
    private boolean longPressLock = true, transientGyroHeld = false;
    private boolean editMode = false, modChordLatched = false, touchHudDirty = false;
    private boolean staticCacheDirty = true;
    private Bitmap staticCache;
    private Canvas staticCanvas;
    private int editBtnIdx = -1, editStickIdx = -1, editDragPtrId = -1, editBarPos = 0;
    private float editGrabDx, editGrabDy;
    private long lastMask = -1, lastFrame, animLast;
    private final int[] lastAx = {1, 1, 1, 1};
    private final int[] axisBuf = new int[4];
    private float btnA = 0.4f, txtA = 1f;
    final TouchAim aim = new TouchAim();
    Runnable displayHook, aimHook, modHook;
    private final float[] aimOut = new float[2];
    private float stickSensX = 0.85f, stickSensY = 0.75f, rstickDz = 0.05f, stickCurve = 1.80f;
    private float gyroSens = 1f, gyroDz = 0.6f;
    private int gyroToggleIdx = -1;
    private String layoutPreset = TouchLayout.PRESET_XBOX;
    private final android.os.Handler macroHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final android.os.Handler lockHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private int macroGen;
    private long macroMask;
    private int macroRx, macroRy;

    // Explicit multi-touch pointer assignments so Left Stick + Right Stick + Buttons never fight
    private int leftStickPtrId = -1, rightStickPtrId = -1, aimPtrId = -1;
    private float lOriginX, lOriginY, lStickX, lStickY;
    private float rOriginX, rOriginY, rStickX, rStickY;

    private static final class Ptr {
        final boolean[] own, hov;
        final Runnable[] lockTasks;
        boolean aim;
        float px, py;
        Ptr(int n) { own = new boolean[n]; hov = new boolean[n]; lockTasks = new Runnable[n]; }
    }

    TouchView(Context context) {
        super(context);
        VibratorManager vm = context.getSystemService(VibratorManager.class);
        vib = vm == null ? null : vm.getDefaultVibrator();
        density = context.getResources().getDisplayMetrics().density;
        tp.setTypeface(loadTouchTypeface(context));
        for (int i = 0; i < bs.length; i++) {
            if ("Gyro".equals(bs[i].id)) { gyroToggleIdx = i; break; }
        }
        reloadAim();
    }

    @Override protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        lockHandler.removeCallbacksAndMessages(null);
        if (transientGyroHeld) {
            transientGyroHeld = false;
            applyGyroNative();
        }
        if (staticCache != null) {
            staticCache.recycle();
            staticCache = null;
            staticCanvas = null;
        }
        staticCacheDirty = true;
    }

    private static Typeface loadTouchTypeface(Context context) {
        final String[] archivoAssets = {
            "fonts/Archivo-Regular.ttf",
            "Archivo-Regular.ttf",
            "fonts/Archivo.ttf",
            "Archivo.ttf"
        };

        for (String asset : archivoAssets) {
            try {
                return Typeface.createFromAsset(context.getAssets(), asset);
            } catch (RuntimeException ignored) {
                // Try the next possible asset path.
            }
        }

        // Fall back to Android's regular Roboto font.
        return Typeface.create("sans-serif", Typeface.NORMAL);
    }

    private void loadSavedLayout(SharedPreferences sp) {
        layoutPreset = sp.getString("layoutPreset", TouchLayout.PRESET_XBOX);
        String pfx = "layout_" + layoutPreset + "_";
        TouchLayout.Btn[] defBtns = TouchLayout.defaults(layoutPreset);
        if (bs.length != defBtns.length) {
            bs = new TouchLayout.Btn[defBtns.length];
            anim = new float[defBtns.length];
            toggled = new boolean[defBtns.length];
        }
        gyroToggleIdx = -1;
        for (int i = 0; i < defBtns.length; i++) {
            TouchLayout.Btn d = defBtns[i];
            if ("Gyro".equals(d.id)) gyroToggleIdx = i;
            String pre = pfx + "btn_" + d.id + "_";
            float nx = sp.getFloat(pre + "x", d.x);
            float ny = sp.getFloat(pre + "y", d.y);
            float nw = sp.getFloat(pre + "w", d.w);
            float nh = sp.getFloat(pre + "h", d.h);
            bs[i] = d.copy(nx, ny, nw, nh);
        }
        if (gyroToggleIdx >= 0) toggled[gyroToggleIdx] = gyroEnabled;
        TouchLayout.StickDef[] defSticks = TouchLayout.defaultSticks(layoutPreset);
        for (int i = 0; i < defSticks.length; i++) {
            TouchLayout.StickDef s = defSticks[i];
            String pre = pfx + "stick_" + s.id + "_";
            float nx = sp.getFloat(pre + "x", s.cx);
            float ny = sp.getFloat(pre + "y", s.cy);
            float nr = sp.getFloat(pre + "r", s.r);
            sticks[i] = s.copy(nx, ny, nr);
        }
    }

    private void saveCustomLayout() {
        String pfx = "layout_" + layoutPreset + "_";
        SharedPreferences.Editor ed = TouchSettings.prefs(getContext()).edit();
        for (TouchLayout.Btn b : bs) {
            String pre = pfx + "btn_" + b.id + "_";
            ed.putFloat(pre + "x", b.x).putFloat(pre + "y", b.y)
                    .putFloat(pre + "w", b.w).putFloat(pre + "h", b.h);
        }
        for (TouchLayout.StickDef s : sticks) {
            String pre = pfx + "stick_" + s.id + "_";
            ed.putFloat(pre + "x", s.cx).putFloat(pre + "y", s.cy)
                    .putFloat(pre + "r", s.r);
        }
        ed.apply();
    }

    private void resetCustomLayout() {
        String pfx = "layout_" + layoutPreset + "_";
        SharedPreferences.Editor ed = TouchSettings.prefs(getContext()).edit();
        for (TouchLayout.Btn d : TouchLayout.defaults(layoutPreset)) {
            String pre = pfx + "btn_" + d.id + "_";
            ed.remove(pre + "x").remove(pre + "y").remove(pre + "w").remove(pre + "h");
        }
        for (TouchLayout.StickDef s : TouchLayout.defaultSticks(layoutPreset)) {
            String pre = pfx + "stick_" + s.id + "_";
            ed.remove(pre + "x").remove(pre + "y").remove(pre + "r");
        }
        ed.apply();
        bs = TouchLayout.defaults(layoutPreset);
        sticks = TouchLayout.defaultSticks(layoutPreset);
        editBtnIdx = -1;
        editStickIdx = -1;
        staticCacheDirty = true;
        invalidate();
    }

    void toggleEditMode() {
        editMode = !editMode;
        editDragPtrId = -1;
        editBtnIdx = -1;
        editStickIdx = -1;
        if (editMode) {
            release();
        } else {
            loadSavedLayout(TouchSettings.prefs(getContext()));
        }
        staticCacheDirty = true;
        invalidate();
    }

    void reloadAim() {
        SharedPreferences sp = TouchSettings.prefs(getContext());
        if (sp.getInt("layoutDefVer", 0) < LAYOUT_DEF_VER) {
            SharedPreferences.Editor ed = sp.edit();
            String pfx = "layout_" + TouchLayout.PRESET_XBOX + "_";
            for (TouchLayout.Btn d : TouchLayout.defaults(TouchLayout.PRESET_XBOX)) {
                String pre = pfx + "btn_" + d.id + "_";
                ed.remove(pre + "x").remove(pre + "y").remove(pre + "w").remove(pre + "h");
            }
            for (TouchLayout.StickDef s : TouchLayout.defaultSticks(TouchLayout.PRESET_XBOX)) {
                String pre = pfx + "stick_" + s.id + "_";
                ed.remove(pre + "x").remove(pre + "y").remove(pre + "r");
            }
            ed.putFloat("btnOp", 40f);
            ed.putBoolean("showRStick", false);
            ed.putBoolean("swipeLook", true);
            ed.putBoolean("gyroEnabled", false);
            ed.putBoolean("longPressLock", true);
            ed.putInt("layoutDefVer", LAYOUT_DEF_VER);
            ed.apply();
        }
        aim.load(sp);
        invertY = sp.getBoolean("invertY", false);
        showRStick = sp.getBoolean("showRStick", false);
        swipeLook = sp.getBoolean("swipeLook", true);
        gyroEnabled = sp.getBoolean("gyroEnabled", false);
        longPressLock = sp.getBoolean("longPressLock", true);
        stickSensX = sp.getFloat("stickSensX", 0.85f);
        stickSensY = sp.getFloat("stickSensY", 0.75f);
        rstickDz = Math.max(0.01f, Math.min(0.45f, sp.getFloat("rstickDz", 0.05f)));
        stickCurve = Math.max(1.0f, Math.min(3.0f, sp.getFloat("stickCurve", 1.80f)));
        gyroSens = Math.max(0.1f, Math.min(5.0f, sp.getFloat("gyroSens", 1f)));
        gyroDz = Math.max(0f, Math.min(15f, sp.getFloat("gyroDz", 0.6f)));
        btnA = sp.getFloat("btnOp", 40f) / 100f;
        txtA = sp.getFloat("txtOp", 100f) / 100f;
        if (gyroToggleIdx >= 0) {
            toggled[gyroToggleIdx] = gyroEnabled;
        }
        loadSavedLayout(sp);
        applyGyroNative();
        staticCacheDirty = true;
        invalidate();
    }

    private void applyGyroNative() {
        if (!nativeOk) return;
        try {
            TouchNative.nativeGyro(gyroEnabled, gyroSens, gyroDz);
        } catch (LinkageError ignored) {
        }
    }

    private void applyGyroTransient(boolean on) {
        if (!nativeOk) return;
        try {
            TouchNative.nativeGyro(on, gyroSens, gyroDz);
        } catch (LinkageError ignored) {
        }
    }

    void setController(boolean c) {
        controller = c;
        if (controller && !forceShow) {
            lockHandler.removeCallbacksAndMessages(null);
            if (transientGyroHeld) {
                transientGyroHeld = false;
                applyGyroNative();
            }
        }
        staticCacheDirty = true; publish(); invalidate();
    }
    private boolean showButtons() { return editMode || (!hidden && (!controller || forceShow)); }
    void release() {
        macroGen++;
        macroHandler.removeCallbacksAndMessages(null);
        lockHandler.removeCallbacksAndMessages(null);
        if (transientGyroHeld) {
            transientGyroHeld = false;
            applyGyroNative();
        }
        macroMask = 0;
        macroRx = 0;
        macroRy = 0;
        ptrs.clear();
        leftStickPtrId = -1;
        rightStickPtrId = -1;
        aimPtrId = -1;
        lastMask = -1;
        aim.cancel();
        send(0, 0, 0, 0, 0);
        sendAim(0f, 0f, 0f);
        invalidate();
    }
    private static int al(int c, float m) { return (c & 0xFFFFFF) | (Math.round(Math.min(255f, (c >>> 24) * m)) << 24); }

    @Override protected void onLayout(boolean changed, int l, int t, int rt, int b) {
        super.onLayout(changed, l, t, rt, b);
        if (changed) staticCacheDirty = true;
        int w = rt - l, h = b - t, m = (int) (w * 0.06f);   // keep the system back swipe off the screen edges
        setSystemGestureExclusionRects(Arrays.asList(new Rect(0, 0, m, h), new Rect(w - m, 0, w, h)));
    }

    // ---- loops: aim (per display frame while aiming or coasting) and button animation ----
    private final Choreographer.FrameCallback frame = new Choreographer.FrameCallback() {
        @Override public void doFrame(long t) {
            float dt = lastFrame == 0 ? 0.0083f : Math.min(0.05f, Math.max(0.0005f, (t - lastFrame) / 1e9f));
            lastFrame = t;
            aim.step(dt, aimOut);
            if (aim.active()) {
                sendAim(aimOut[0], aimOut[1], dt);
                Choreographer.getInstance().postFrameCallback(this);
            } else {
                sendAim(0f, 0f, 0f);
                looping = false;
                lastFrame = 0;
            }
        }
    };
    private void startLoop() { if (!looping) { looping = true; lastFrame = 0; Choreographer.getInstance().postFrameCallback(frame); } }
    private boolean aimBusy() { return aimPtrId != -1; }
    private final Choreographer.FrameCallback animCb = new Choreographer.FrameCallback() {
        @Override public void doFrame(long t) {
            float dt = animLast == 0 ? 0.0083f : Math.min(0.05f, (t - animLast) / 1e9f);
            animLast = t;
            boolean more = false, changed = false;
            for (int i = 0; i < bs.length; i++) {
                float target = pressed(i) ? 1f : 0f, a = anim[i];
                if (a == target) continue;
                changed = true;
                boolean up = target > a;
                a += up ? dt / 0.09f : -dt / 0.15f;
                a = up ? Math.min(a, 1f) : Math.max(a, 0f);
                anim[i] = a;
                if (a != target) more = true;
            }
            if (changed) invalidate();
            if (more) Choreographer.getInstance().postFrameCallback(this); else { animating = false; animLast = 0; }
        }
    };
    private void kickAnim() { if (!animating) { animating = true; animLast = 0; Choreographer.getInstance().postFrameCallback(animCb); } }

    // ---- shapes ----
    private static float d2(float[] q, int a, int b) { float dx = q[2 * a] - q[2 * b], dy = q[2 * a + 1] - q[2 * b + 1]; return dx * dx + dy * dy; }
    /** Convex hull (gift wrapping) of cnt points; returns the number of floats written to out. */
    private static int convexHull(float[] q, int cnt, float[] out) {
        int start = 0;
        for (int i = 1; i < cnt; i++)
            if (q[2 * i] < q[2 * start] - 1e-3f || (Math.abs(q[2 * i] - q[2 * start]) <= 1e-3f && q[2 * i + 1] < q[2 * start + 1])) start = i;
        int cur = start, m = 0;
        do {
            out[m++] = q[2 * cur]; out[m++] = q[2 * cur + 1];
            int next = -1;
            for (int i = 0; i < cnt; i++) {
                if (i == cur || d2(q, i, cur) < 1e-6f) continue;
                if (next < 0) { next = i; continue; }
                float cr = (q[2 * next] - q[2 * cur]) * (q[2 * i + 1] - q[2 * cur + 1]) - (q[2 * next + 1] - q[2 * cur + 1]) * (q[2 * i] - q[2 * cur]);
                if (cr < -1e-3f || (Math.abs(cr) <= 1e-3f && d2(q, cur, i) > d2(q, cur, next))) next = i;
            }
            if (next < 0) break;
            cur = next;
        } while (cur != start && m < out.length - 2);
        return m;
    }
    /** Polygon button outline: two regular n-gons (rotated by rot) joined by their convex hull, so a wide or tall button is a
     * rectangle between two hemi-polygons and rot turns only the polygons. grow offsets the outline outwards. */
    private int hull(TouchLayout.Btn b, float cx, float cy, float u, float grow, float[] out) {
        int n = b.sides;
        float hw = b.w * u / 2, hh = b.h * u / 2, a = Math.min(hw, hh) + grow, r = a / (float) Math.cos(Math.PI / n), d = Math.abs(hw - hh);
        boolean wide = hw >= hh;
        double base = -Math.PI / 2 + (n % 2 == 0 ? Math.PI / n : 0) + Math.toRadians(b.rot);
        float[] pts = new float[4 * n]; int m = 0;
        for (int s = -1; s <= 1; s += 2) for (int k = 0; k < n; k++) {
            double t = base + 2 * Math.PI * k / n;
            pts[m++] = cx + (wide ? s * d : 0) + r * (float) Math.cos(t);
            pts[m++] = cy + (wide ? 0 : s * d) + r * (float) Math.sin(t);
        }
        return convexHull(pts, 2 * n, out);
    }
    private Path shape(TouchLayout.Btn b, float cx, float cy, float u, float grow) {
        path.rewind();
        if (b.sides == 0) {
            float hw = b.w * u / 2, hh = b.h * u / 2, rad = Math.min(hw, hh) * b.rp / 100f + grow;
            rs.set(cx - hw - grow, cy - hh - grow, cx + hw + grow, cy + hh + grow);
            path.addRoundRect(rs, rad, rad, Path.Direction.CW);
            if (b.rot != 0) { mx.setRotate(b.rot, cx, cy); path.transform(mx); }
        } else {
            int m = hull(b, cx, cy, u, grow, hp);
            if (m >= 6) { path.moveTo(hp[0], hp[1]); for (int i = 2; i < m; i += 2) path.lineTo(hp[i], hp[i + 1]); path.close(); }
        }
        return path;
    }
    private void effect(TouchLayout.Btn b, float u, float grow) {
        p.setPathEffect(b.sides == 0 ? null : new CornerPathEffect(Math.max(0.01f, b.rp / 100f * Math.min(b.w, b.h) * u / 2 + grow)));
    }

    // ---- touch & layout editing ----
    private boolean contains(int i, float x, float y) {
        TouchLayout.Btn b = bs[i];
        float u = getWidth() / 100f, cx = b.x * u, cy = b.y * getHeight() / 100f, hw = b.w * u / 2, hh = b.h * u / 2;
        if (b.sides == 0) {
            double t = Math.toRadians(-b.rot); float dx = x - cx, dy = y - cy;
            float rx = (float) (dx * Math.cos(t) - dy * Math.sin(t)), ry = (float) (dx * Math.sin(t) + dy * Math.cos(t));
            return Math.abs(rx) <= hw && Math.abs(ry) <= hh;
        }
        int m = hull(b, cx, cy, u, 0, hp);
        if (m < 6) return false;
        boolean pos = false, neg = false;
        for (int k = 0; k < m; k += 2) {
            int n2 = (k + 2) % m;
            float cr = (hp[n2] - hp[k]) * (y - hp[k + 1]) - (hp[n2 + 1] - hp[k + 1]) * (x - hp[k]);
            if (cr > 0) pos = true; else if (cr < 0) neg = true;
        }
        return !(pos && neg);
    }
    private boolean rStickActive() {
        return showRStick && !(swipeLook && TouchLayout.PRESET_MOBILE.equals(layoutPreset));
    }
    private boolean inStick(int si, float x, float y) {
        float W = getWidth(), H = getHeight(), u = W / 100f;
        TouchLayout.StickDef st = sticks[si];
        float scale = (si == 1) ? 1.02f : 1.35f;
        float cx = st.cx * u, cy = st.cy * H / 100f, rad = st.r * u * scale;
        float dx = x - cx, dy = y - cy;
        return dx * dx + dy * dy <= rad * rad;
    }
    private int sysAt(float x, float y) {
        float u = getWidth() / 100f, cy = 5.56f * getHeight() / 100f;
        for (int i = 0; i < SYS_X.length; i++) if (Math.abs(x - SYS_X[i] * u) <= 2.45f * u && Math.abs(y - cy) <= 1.75f * u) return i;
        return -1;
    }
    private boolean pressed(int i) {
        if ((bs[i].flags & TouchLayout.TOG) != 0) {
            if (toggled[i]) return true;
            if (!longPressLock) return false;
        }
        for (int k = 0; k < ptrs.size(); k++) { Ptr q = ptrs.valueAt(k); if (q.own[i] || q.hov[i]) return true; }
        return false;
    }
    private void tick() { if (vib != null) vib.vibrate(VibrationEffect.createOneShot(12, 120)); }
    private void lockTick() { if (vib != null) vib.vibrate(VibrationEffect.createOneShot(28, 180)); }
    private void toggleGyroFlag(boolean on) {
        gyroEnabled = on;
        TouchSettings.prefs(getContext()).edit().putBoolean("gyroEnabled", gyroEnabled).apply();
        applyGyroNative();
    }
    private void end(int id) {
        Ptr q = ptrs.get(id);
        if (q != null) {
            for (int i = 0; i < q.lockTasks.length; i++) {
                if (q.lockTasks[i] != null) {
                    lockHandler.removeCallbacks(q.lockTasks[i]);
                    q.lockTasks[i] = null;
                }
            }
            if (gyroToggleIdx >= 0 && gyroToggleIdx < q.own.length && q.own[gyroToggleIdx]
                    && transientGyroHeld && !toggled[gyroToggleIdx]) {
                transientGyroHeld = false;
                applyGyroNative();
            }
        }
        if (id == leftStickPtrId) {
            leftStickPtrId = -1;
            lStickX = 0f; lStickY = 0f;
        }
        if (id == rightStickPtrId) {
            rightStickPtrId = -1;
            rStickX = 0f; rStickY = 0f;
        }
        if (id == aimPtrId) {
            aimPtrId = -1;
            aim.touchUp();
            startLoop();
        }
        ptrs.remove(id);
    }

    private static final float[] EDIT_X = {22.5f, 33.5f, 44.5f, 55.5f, 66.5f, 77.5f};
    private float editBarYPercent() {
        return editBarPos == 1 ? 82.0f : editBarPos == 2 ? 18.0f : 50.0f;
    }

    private boolean handleEditTouch(MotionEvent e) {
        int act = e.getActionMasked(), idx = e.getActionIndex();
        float W = getWidth(), H = getHeight(), u = W / 100f;
        if (W <= 0 || H <= 0) return true;
        if (act == MotionEvent.ACTION_DOWN) {
            float x = e.getX(0), y = e.getY(0);
            float barY = editBarYPercent() * H / 100f;
            for (int k = 0; k < EDIT_X.length; k++) {
                if (Math.abs(x - EDIT_X[k] * u) <= 4.8f * u && Math.abs(y - barY) <= 2.9f * u) {
                    tick();
                    if (k == 0) scaleSelected(0.90f);
                    else if (k == 1) resetCustomLayout();
                    else if (k == 2) toggleEditMode();
                    else if (k == 3) { saveCustomLayout(); toggleEditMode(); }
                    else if (k == 4) scaleSelected(1.11f);
                    else if (k == 5) { editBarPos = (editBarPos + 1) % 3; invalidate(); }
                    return true;
                }
            }
            editStickIdx = -1;
            editBtnIdx = -1;
            for (int s = 0; s < sticks.length; s++) {
                if (inStick(s, x, y)) {
                    editStickIdx = s;
                    editDragPtrId = e.getPointerId(0);
                    editGrabDx = sticks[s].cx * u - x;
                    editGrabDy = sticks[s].cy * H / 100f - y;
                    tick();
                    invalidate();
                    return true;
                }
            }
            for (int i = bs.length - 1; i >= 0; i--) {
                if (contains(i, x, y)) {
                    editBtnIdx = i;
                    editDragPtrId = e.getPointerId(0);
                    editGrabDx = bs[i].x * u - x;
                    editGrabDy = bs[i].y * H / 100f - y;
                    tick();
                    invalidate();
                    return true;
                }
            }
            invalidate();
        } else if (act == MotionEvent.ACTION_MOVE && editDragPtrId != -1) {
            int pIdx = e.findPointerIndex(editDragPtrId);
            if (pIdx >= 0) {
                float nx = Math.max(2f, Math.min(98f, (e.getX(pIdx) + editGrabDx) / W * 100f));
                float ny = Math.max(3f, Math.min(97f, (e.getY(pIdx) + editGrabDy) / H * 100f));
                if (editStickIdx >= 0) {
                    TouchLayout.StickDef s = sticks[editStickIdx];
                    sticks[editStickIdx] = s.copy(nx, ny, s.r);
                } else if (editBtnIdx >= 0) {
                    TouchLayout.Btn b = bs[editBtnIdx];
                    bs[editBtnIdx] = b.copy(nx, ny, b.w, b.h);
                }
                invalidate();
            }
        } else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL
                || (act == MotionEvent.ACTION_POINTER_UP && e.getPointerId(idx) == editDragPtrId)) {
            editDragPtrId = -1;
        }
        return true;
    }

    private void scaleSelected(float factor) {
        if (editStickIdx >= 0) {
            TouchLayout.StickDef s = sticks[editStickIdx];
            float nr = Math.max(5.0f, Math.min(16.0f, s.r * factor));
            sticks[editStickIdx] = s.copy(s.cx, s.cy, nr);
        } else if (editBtnIdx >= 0) {
            TouchLayout.Btn b = bs[editBtnIdx];
            float nw = Math.max(2.0f, Math.min(24.0f, b.w * factor));
            float nh = Math.max(2.0f, Math.min(20.0f, b.h * factor));
            bs[editBtnIdx] = b.copy(b.x, b.y, nw, nh);
        }
        invalidate();
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (editMode) return handleEditTouch(e);
        int act = e.getActionMasked(), idx = e.getActionIndex();
        touchHudDirty = act != MotionEvent.ACTION_MOVE || leftStickPtrId != -1 || rightStickPtrId != -1;
        switch (act) {
            case MotionEvent.ACTION_DOWN: requestUnbufferedDispatch(e); down(e.getPointerId(0), e.getX(0), e.getY(0)); break;
            case MotionEvent.ACTION_POINTER_DOWN: down(e.getPointerId(idx), e.getX(idx), e.getY(idx)); break;
            case MotionEvent.ACTION_MOVE: for (int k = 0; k < e.getPointerCount(); k++) move(e.getPointerId(k), e.getX(k), e.getY(k)); break;
            case MotionEvent.ACTION_UP: case MotionEvent.ACTION_POINTER_UP: end(e.getPointerId(idx)); break;
            case MotionEvent.ACTION_CANCEL: while (ptrs.size() > 0) end(ptrs.keyAt(0)); break;
            default: break;
        }
        publish();
        kickAnim();
        if (touchHudDirty) invalidate();
        return true;
    }
    private void down(int id, float x, float y) {
        int s = sysAt(x, y);
        if (s >= 0) {
            tick();
            touchHudDirty = true;
            if (s == 0) { if (aimHook != null) aimHook.run(); }
            else if (s == 1) { if (displayHook != null) displayHook.run(); }
            else {
                if (controller && !forceShow) forceShow = true; else hidden = !hidden;
                staticCacheDirty = true;
            }
            return;
        }
        if (!showButtons()) return;
        Ptr q = new Ptr(bs.length); ptrs.put(id, q);
        q.px = x; q.py = y;
        int top = -1;
        for (int i = bs.length - 1; i >= 0; i--) {   // topmost first; a button passes the touch on only with THRU_BTN
            if (!contains(i, x, y)) continue;
            if (top < 0) top = i;
            if ((bs[i].flags & TouchLayout.TOG) != 0) {
                if (longPressLock) {
                    if (toggled[i]) {
                        // Already locked ON: single tap unlocks cleanly without extra hold.
                        toggled[i] = false;
                        staticCacheDirty = true;
                        if (i == gyroToggleIdx) {
                            transientGyroHeld = false;
                            toggleGyroFlag(false);
                        }
                    } else {
                        // Unlocked: press/hold transiently now, and lock ON after 1.2s continuous hold.
                        q.own[i] = true;
                        if (i == gyroToggleIdx) {
                            transientGyroHeld = true;
                            applyGyroTransient(true);
                        }
                        final int btnIdx = i;
                        final Ptr owner = q;
                        final int ptrId = id;
                        Runnable lockTask = () -> {
                            if (ptrs.get(ptrId) != owner || !owner.own[btnIdx] || editMode || !showButtons()) return;
                            owner.lockTasks[btnIdx] = null;
                            toggled[btnIdx] = true;
                            staticCacheDirty = true;
                            if (btnIdx == gyroToggleIdx) {
                                transientGyroHeld = false;
                                toggleGyroFlag(true);
                            }
                            lockTick();
                            touchHudDirty = true;
                            publish();
                            kickAnim();
                            invalidate();
                        };
                        q.lockTasks[i] = lockTask;
                        lockHandler.postDelayed(lockTask, LOCK_HOLD_MS);
                    }
                } else {
                    q.own[i] = true;
                    toggled[i] = !toggled[i];
                    staticCacheDirty = true;
                    if (i == gyroToggleIdx) toggleGyroFlag(toggled[i]);
                }
            } else {
                q.own[i] = true;
            }
            if ((bs[i].flags & TouchLayout.THRU_BTN) == 0) break;
        }
        if (top >= 0) {
            tick();
            if (bs[top].bit == -1 && bs[top].id != null) {
                triggerAbilityMacro(bs[top].id);
            }
        }
        if (top < 0 || (bs[top].flags & TouchLayout.THRU_CAM) != 0) {
            float W = getWidth(), H = getHeight(), u = W / 100f;
            if (inStick(0, x, y) && leftStickPtrId == -1) {
                leftStickPtrId = id;
                lOriginX = sticks[0].cx * u;
                lOriginY = sticks[0].cy * H / 100f;
                lStickX = x; lStickY = y;
            } else if (rStickActive() && inStick(1, x, y) && rightStickPtrId == -1) {
                rightStickPtrId = id;
                rOriginX = x;
                rOriginY = y;
                rStickX = x; rStickY = y;
            } else if (top < 0 && x < W * 0.5f && leftStickPtrId == -1) {
                leftStickPtrId = id;
                lOriginX = x; lOriginY = y;
                lStickX = x; lStickY = y;
            } else if (x >= W * 0.5f) {
                if (swipeLook && !aimBusy()) {
                    aimPtrId = id;
                    q.aim = true;
                    aim.touchDown();
                    startLoop();
                } else if (!swipeLook && rightStickPtrId == -1) {
                    rightStickPtrId = id;
                    rOriginX = x; rOriginY = y;
                    rStickX = x; rStickY = y;
                }
            }
        }
    }
    private void move(int id, float x, float y) {
        Ptr q = ptrs.get(id);
        if (q == null) return;
        for (int i = 0; i < bs.length; i++) {
            if ((bs[i].flags & TouchLayout.HOV) == 0 || q.own[i]) continue;
            boolean in = contains(i, x, y);
            if (in && !q.hov[i]) {
                q.hov[i] = true;
                touchHudDirty = true;
                if ((bs[i].flags & TouchLayout.TOG) != 0 && !longPressLock) {
                    toggled[i] = !toggled[i];
                    staticCacheDirty = true;
                    if (i == gyroToggleIdx) toggleGyroFlag(toggled[i]);
                }
                tick();
            } else if (!in && q.hov[i]) {
                q.hov[i] = false;
                touchHudDirty = true;
            }
        }
        if (id == leftStickPtrId) {
            lStickX = x; lStickY = y;
        }
        if (id == rightStickPtrId) {
            rStickX = x; rStickY = y;
        }
        if (id == aimPtrId) {
            aim.move((x - q.px) / density, (y - q.py) / density);
        }
        q.px = x; q.py = y;
    }

    // ---- output ----
    private void mapStickAxis(float dx, float dy, float rad, float dz, float sxScale, float syScale,
                              boolean flipY, boolean curve, int[] out, int off) {
        float len = (float) Math.hypot(dx, dy);
        if (len <= 1e-4f || rad <= 1e-4f) {
            out[off] = 0;
            out[off + 1] = 0;
            return;
        }
        float m = Math.min(1f, len / rad);
        if (m <= dz) {
            out[off] = 0;
            out[off + 1] = 0;
            return;
        }
        float v = (m - dz) / Math.max(0.05f, 1f - dz);
        if (curve) v = (float) Math.pow(v, stickCurve);
        float ux = dx / len, uy = -dy / len; // Android +y down; Switch +y up
        if (flipY) uy = -uy;
        int sx = Math.round(ux * v * 32767f * sxScale);
        int sy = Math.round(uy * v * 32767f * syScale);
        out[off] = Math.max(-32767, Math.min(32767, sx));
        out[off + 1] = Math.max(-32767, Math.min(32767, sy));
    }

    private void triggerAbilityMacro(String id) {
        int rx = 0, ry = 0;
        boolean wheel = true;
        switch (id) {
            case "Ascend":    rx = 0;      ry = 32767;  break; // 12:00
            case "Camera":    rx = 23170;  ry = 23170;  break; // 1:30
            case "Ultrahand": rx = 32767;  ry = 0;      break; // 3:00
            case "Fuse":      rx = 0;      ry = -32767; break; // 6:00
            case "Autobuild": rx = -23170; ry = -23170; break; // 7:30
            case "Recall":    rx = -32767; ry = 0;      break; // 9:00
            case "Surf":      wheel = false;            break;
            default: return;
        }
        final int gen = ++macroGen;
        macroHandler.removeCallbacksAndMessages(null);
        if (wheel) {
            final long L = 1L << 6;
            final int fx = rx, fy = ry;
            aim.cancel();
            sendAim(0f, 0f, 0f);
            // Step 1: hold L long enough (~220 ms, ~6 frames at 28 FPS) so TotK opens the wheel instead of tapping L
            macroMask = L; macroRx = 0; macroRy = 0; publish();
            // Step 2: deflect right stick firmly to the target wedge while keeping L held
            macroHandler.postDelayed(() -> {
                if (gen != macroGen) return;
                macroMask = L; macroRx = fx; macroRy = fy; publish();
            }, 220L);
            // Step 3: release L after holding the wedge (~180 ms) so TotK activates the chosen ability
            macroHandler.postDelayed(() -> {
                if (gen != macroGen) return;
                macroMask = 0; macroRx = fx; macroRy = fy; publish();
            }, 400L);
            // Step 4: keep the wedge held briefly across the release frame, then center the stick cleanly
            macroHandler.postDelayed(() -> {
                if (gen != macroGen) return;
                macroMask = 0; macroRx = 0; macroRy = 0; publish();
            }, 490L);
        } else {
            // Shield Surf: hold ZL + jump (X), then press A mid-jump
            final long ZL = 1L << 8, X = 1L << 2, A = 1L << 0;
            macroMask = ZL | X; macroRx = 0; macroRy = 0; publish();
            macroHandler.postDelayed(() -> {
                if (gen != macroGen) return;
                macroMask = ZL; publish();
            }, 90L);
            macroHandler.postDelayed(() -> {
                if (gen != macroGen) return;
                macroMask = ZL | A; publish();
            }, 170L);
            macroHandler.postDelayed(() -> {
                if (gen != macroGen) return;
                macroMask = 0; publish();
            }, 290L);
        }
    }

    private void publish() {
        long mask = macroMask;
        int[] ax = axisBuf;
        ax[0] = 0; ax[1] = 0; ax[2] = macroRx; ax[3] = macroRy;
        if (showButtons() && !editMode) {
            for (int i = 0; i < bs.length; i++) if (bs[i].bit >= 0 && pressed(i)) mask |= 1L << bs[i].bit;
            final long modChordMask = (1L << 8) | (1L << 5); // ZL/LT + R3
            boolean modChordNow = (mask & modChordMask) == modChordMask;
            if (modChordNow && !modChordLatched) {
                modChordLatched = true;
                release();
                if (modHook != null) modHook.run();
                return;
            }
            if (!modChordNow) modChordLatched = false;

            float u = getWidth() / 100f;
            if (leftStickPtrId != -1) {
                mapStickAxis(lStickX - lOriginX, lStickY - lOriginY, sticks[0].r * u,
                        0.10f, 1f, 1f, false, false, ax, 0);
            }
            if (rightStickPtrId != -1 && macroRx == 0 && macroRy == 0) {
                mapStickAxis(rStickX - rOriginX, rStickY - rOriginY, sticks[1].r * u,
                        rstickDz, stickSensX, stickSensY, invertY, true, ax, 2);
            }
        } else {
            modChordLatched = false;
        }
        if (mask == lastMask && Arrays.equals(ax, lastAx)) return;
        lastMask = mask; System.arraycopy(ax, 0, lastAx, 0, 4);
        send(mask, ax[0], ax[1], ax[2], ax[3]);
    }
    private void send(long m, int lx, int ly, int rx, int ry) {
        if (!nativeOk) return;
        try { TouchNative.nativeSet(m, lx, ly, rx, ry); }
        catch (LinkageError missing) { nativeOk = false; Log.e(TAG, "touch hook missing in libtotk.so", missing); }
    }
    private void sendAim(float sx, float sy, float dt) {
        if (!nativeOk) return;
        try {
            TouchNative.nativeAim(sx, sy, dt);
        } catch (LinkageError missing) {
            nativeOk = false;
            Log.e(TAG, "touch aim hook missing in libtotk.so", missing);
        }
    }

    // ---- drawing ----
    private int xboxAccent(String id) {
        if ("A".equals(id)) return 0xFF22C55E;
        if ("B".equals(id)) return 0xFFEF4444;
        if ("X".equals(id)) return 0xFF3B82F6;
        if ("Y".equals(id)) return 0xFFFFB900;
        return 0;
    }

    private void ensureStaticCache(int w, int h, float u) {
        if (w <= 0 || h <= 0) return;
        if (staticCache != null && (staticCache.getWidth() != w || staticCache.getHeight() != h)) {
            staticCache.recycle();
            staticCache = null;
            staticCanvas = null;
            staticCacheDirty = true;
        }
        if (staticCache == null) {
            staticCache = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            staticCanvas = new Canvas(staticCache);
            staticCacheDirty = true;
        }
        if (!staticCacheDirty) return;
        staticCacheDirty = false;
        staticCache.eraseColor(0);
        if (showButtons()) {
            for (int i = 0; i < bs.length; i++) {
                TouchLayout.Btn b = bs[i];
                drawButton(staticCanvas, b, b.label, b.x * u, b.y * h / 100f, u, 0f, toggled[i], false);
            }
        }
        String[] names = {"Aim", "Display", controller && !forceShow ? "Show" : hidden ? "Show" : "Hide"};
        for (int i = 0; i < SYS_X.length; i++) {
            drawButton(staticCanvas, sys, names[i], SYS_X[i] * u, 5.56f * h / 100f, u, 0f, false, false);
        }
    }

    private void drawPressOverlay(Canvas c, TouchLayout.Btn b, float cx, float cy, float u, float an) {
        float ow = .25f * u;
        p.setShader(null);
        p.setPathEffect(null);
        p.setStyle(Paint.Style.FILL);
        p.setColor(al(PRESS_FILL, an));
        c.drawPath(shape(b, cx, cy, u, 0), p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(ow);
        p.setColor(al(PRESS_LINE, an));
        c.drawPath(shape(b, cx, cy, u, ow / 2), p);
        p.setStyle(Paint.Style.FILL);
    }

    @Override protected void onDraw(Canvas c) {
        float W = getWidth(), H = getHeight(), u = W / 100f;
        if (W <= 0 || H <= 0) return;
        if (editMode) {
            if (showButtons()) {
                for (int i = 0; i < bs.length; i++) {
                    TouchLayout.Btn b = bs[i];
                    drawButton(c, b, b.label, b.x * u, b.y * H / 100f, u, anim[i], toggled[i],
                            i == editBtnIdx);
                }
                drawStick(c, sticks[0], u, H, leftStickPtrId != -1, lOriginX, lOriginY, lStickX, lStickY,
                        0xCCFFFFFF, editStickIdx == 0);
                drawStick(c, sticks[1], u, H, rightStickPtrId != -1, rOriginX, rOriginY, rStickX, rStickY,
                        0xCC66E2C8, editStickIdx == 1);
            }
            float barYp = editBarYPercent();
            String[] editNames = {"Scale -", "Reset", "Cancel", "Save", "Scale +", "Bar \u21c5"};
            for (int i = 0; i < EDIT_X.length; i++) {
                TouchLayout.Btn eb = new TouchLayout.Btn(editNames[i], EDIT_X[i], barYp, 9.2f, 5.2f, 60f, -1, TouchLayout.NOSKEW, 0);
                drawButton(c, eb, editNames[i], EDIT_X[i] * u, barYp * H / 100f, u, i == 3 ? 0.6f : 0f, false, false);
            }
            return;
        }

        ensureStaticCache((int) W, (int) H, u);
        if (staticCache != null) c.drawBitmap(staticCache, 0f, 0f, null);
        if (showButtons()) {
            for (int i = 0; i < bs.length; i++) {
                if (anim[i] > 0f) {
                    TouchLayout.Btn b = bs[i];
                    drawPressOverlay(c, b, b.x * u, b.y * H / 100f, u, anim[i]);
                }
            }
            drawStick(c, sticks[0], u, H, leftStickPtrId != -1, lOriginX, lOriginY, lStickX, lStickY,
                    0xCCFFFFFF, false);
            if (rStickActive()) {
                drawStick(c, sticks[1], u, H, rightStickPtrId != -1, rOriginX, rOriginY, rStickX, rStickY,
                        0xCC66E2C8, false);
            }
        }
    }

    private void drawButton(Canvas c, TouchLayout.Btn b, String label, float cx, float cy, float u, float an, boolean togOn, boolean selected) {
        float k = .28f * u, g = .144f * u, e = g + k / 2, ow = .25f * u, hw = b.w * u / 2, hh = b.h * u / 2;
        boolean hov = (b.flags & TouchLayout.HOV) != 0, thru = (b.flags & (TouchLayout.THRU_BTN | TouchLayout.THRU_CAM)) != 0;
        int black = al(0xB8000000, btnA);
        float sc = 1f - .05f * an;
        c.save(); c.scale(sc, sc, cx, cy);
        p.setShader(null);
        if (hov) {   // hover buttons: the gap is filled and there is no outer ring
            effect(b, u, g); p.setStyle(Paint.Style.FILL); p.setColor(black); c.drawPath(shape(b, cx, cy, u, g), p);
        } else {
            effect(b, u, e); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(k); p.setColor(black); c.drawPath(shape(b, cx, cy, u, e), p);
        }
        effect(b, u, 0); p.setStyle(Paint.Style.FILL);
        if (thru) p.setShader(new RadialGradient(cx, cy, Math.max(hw, hh), new int[]{al(black, THRU_INNER), al(black, THRU_INNER), black},
                new float[]{0f, .28f, .92f}, Shader.TileMode.CLAMP));
        else p.setColor(black);
        c.drawPath(shape(b, cx, cy, u, 0), p);
        if (an < 1f) {
            p.setShader(new LinearGradient(0, cy - hh, 0, cy, al(0x14FFFFFF, btnA * (1f - an)), 0x00FFFFFF, Shader.TileMode.CLAMP));
            c.drawPath(shape(b, cx, cy, u, 0), p);
        }
        p.setShader(null);
        int xbox = xboxAccent(b.id);
        if (xbox != 0) {
            effect(b, u, 0);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1.5f, 0.24f * u));
            p.setColor(al(xbox, Math.max(0.45f, txtA * 0.78f)));
            c.drawPath(shape(b, cx, cy, u, 0), p);
        }
        if (selected) {
            effect(b, u, ow);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(2f, 0.34f * u));
            p.setColor(0xFF66E2C8);
            c.drawPath(shape(b, cx, cy, u, ow), p);
        }
        if (an > 0f) {   // press highlight, faded by the animation value
            p.setStyle(Paint.Style.FILL);
            p.setColor(al(PRESS_FILL, an)); c.drawPath(shape(b, cx, cy, u, 0), p);
            effect(b, u, ow / 2); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(ow); p.setColor(al(PRESS_LINE, an));
            c.drawPath(shape(b, cx, cy, u, ow / 2), p);
        }
        p.setPathEffect(null); p.setStyle(Paint.Style.FILL);
        drawLabel(c, b, label, cx, cy, u, togOn);
        c.restore();
    }
    /** Sets tp to the font at the widest width that keeps s within avail, and returns the text width. A variable font
     * narrows its width axis; a font without one is squeezed as a fallback. */
    
    private float fitWidth(String s, float avail, boolean autofit) {
        tp.setTextScaleX(1f);

        // Estimate width without Paint.measureText(), which crashes
        // in Android's Minikin text-layout cache on this device.
        float em = tp.getTextSize();
        float w = 0f;

        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);

            if (Character.isWhitespace(ch)) {
                w += em * 0.32f;
            } else if ("ilI.,'!:;|".indexOf(ch) >= 0) {
                w += em * 0.30f;
            } else if ("MW@%&#".indexOf(ch) >= 0) {
                w += em * 0.88f;
            } else if (Character.isUpperCase(ch)) {
                w += em * 0.66f;
            } else if (ch > 0x7f) {
                w += em * 0.95f;
            } else {
                w += em * 0.55f;
            }
        }

        if (!autofit || w <= avail) return w;

        float scale = Math.max(0.62f, avail / w);
        tp.setTextScaleX(scale);
        return w * scale;

    }
    
    private void putText(Canvas c, String s, float x, float base) {
        tp.setShader(new LinearGradient(
                0, base + tp.ascent(),
                0, base + tp.descent(),
                al(0xFFFFFFFF, txtA),
                al(0xFFCCCCCC, txtA),
                Shader.TileMode.CLAMP));
        c.drawText(s, x, base, tp);
        tp.setShader(null);
    }
    
    private void glyph(Canvas c, TouchLayout.Btn b, boolean togOn, float gx, float gy, float u) {
        p.setShader(null); p.setPathEffect(null);
        if (b.icon != 0) { p.setStyle(Paint.Style.FILL); p.setColor(al(b.icon, txtA)); c.drawCircle(gx, gy, 1.6f * u, p); }
        else { p.setStyle(togOn ? Paint.Style.FILL : Paint.Style.STROKE); p.setStrokeWidth(.2f * u); p.setColor(al(0xFFFFFFFF, txtA)); c.drawCircle(gx, gy, .5f * u, p); }
    }
    private void drawLabel(Canvas c, TouchLayout.Btn b, String s, float cx, float cy, float u, boolean togOn) {
        boolean out = (b.flags & TouchLayout.OUT) != 0, below = (b.flags & TouchLayout.BELOW) != 0, fit = (b.flags & TouchLayout.NOFIT) == 0;
        boolean has = b.icon != 0 || (b.flags & TouchLayout.TOG) != 0;
        float size = 1.95f * u, hw = b.w * u / 2, hh = b.h * u / 2, gd = b.icon != 0 ? 3.2f * u : 1.0f * u, gap = 0.6f * u;
        tp.setTextSize(size); tp.setTextSkewX((b.flags & TouchLayout.NOSKEW) != 0 ? 0 : SKEW);
        if (s.isEmpty()) { if (has) glyph(c, b, togOn, cx, cy, u); return; }
        float cap = size * 0.72f;
        if (out) {   // the glyph stays in the button; the label is always outside, a regular gap away
            if (has) glyph(c, b, togOn, cx, cy, u);
            float w = fitWidth(s, 1e6f, false), gp = 1.0f * u;
            if (below) putText(c, s, cx - w / 2, cy + hh + gp + cap); else putText(c, s, cx + hw + gp, cy - (tp.ascent() + tp.descent()) / 2 + cy - cy);
            return;
        }
        float full = 2 * hw * 0.84f;
        if (has && below) {   // glyph above, label below it, both inside
            float w = fitWidth(s, full, fit), stack = gd + 0.4f * u + cap, top = cy - stack / 2;
            glyph(c, b, togOn, cx, top + gd / 2, u); putText(c, s, cx - w / 2, top + gd + 0.4f * u + cap);
        } else if (has) {
            float w = fitWidth(s, full - gd - gap, fit), x0 = cx - (gd + gap + w) / 2;
            glyph(c, b, togOn, x0 + gd / 2, cy, u); putText(c, s, x0 + gd + gap, cy - (tp.ascent() + tp.descent()) / 2);
        } else {
            float w = fitWidth(s, full, fit); putText(c, s, cx - w / 2, cy - (tp.ascent() + tp.descent()) / 2);
        }
    }
    private void drawStick(Canvas c, TouchLayout.StickDef st, float u, float H,
                           boolean active, float ox, float oy, float px, float py,
                           int accent, boolean selected) {
        float baseCx = st.cx * u, baseCy = st.cy * H / 100f;
        float R = st.r * u;
        float ringCx = active ? ox : baseCx;
        float ringCy = active ? oy : baseCy;
        p.setShader(null);
        p.setPathEffect(null);

        if (active && Math.hypot(ringCx - baseCx, ringCy - baseCy) > 6f) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(.28f * u);
            p.setColor(al(accent, Math.max(0.20f, btnA * 0.45f)));
            c.drawCircle(baseCx, baseCy, R, p);
        }

        float ringAlpha = active ? Math.max(0.55f, btnA) : Math.max(0.32f, btnA * 0.65f);
        p.setStyle(Paint.Style.FILL);
        p.setColor(al(0x55000000, ringAlpha));
        c.drawCircle(ringCx, ringCy, R, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth((selected ? .55f : .35f) * u);
        p.setColor(selected ? 0xFF66E2C8 : al(accent, ringAlpha));
        c.drawCircle(ringCx, ringCy, R, p);

        float dx = active ? (px - ox) : 0f;
        float dy = active ? (py - oy) : 0f;
        float len = (float) Math.hypot(dx, dy);
        float k = len > R ? R / len : 1f;
        float kx = ringCx + dx * k, ky = ringCy + dy * k, kr = R * 0.40f;
        float thumbAlpha = active ? 1f : Math.max(0.45f, txtA * 0.7f);
        p.setStyle(Paint.Style.FILL);
        p.setColor(al(accent, thumbAlpha * 0.55f));
        c.drawCircle(kx, ky, kr, p);
        p.setColor(al(0xCCFFFFFF, thumbAlpha));
        c.drawCircle(kx, ky, kr * 0.76f, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(.24f * u);
        p.setColor(al(accent, thumbAlpha));
        c.drawCircle(kx, ky, kr, p);
        p.setStyle(Paint.Style.FILL);

        if (!active && st.label != null && !st.label.isEmpty()) {
            tp.setTextSize(1.55f * u);
            tp.setTextSkewX(0f);
            float tw = fitWidth(st.label, R * 1.1f, true);
            tp.setColor(al(0xCCFFFFFF, Math.max(0.45f, txtA * 0.75f)));
            c.drawText(st.label, ringCx - tw / 2f, ringCy + R * 0.78f, tp);
        }
    }
}
