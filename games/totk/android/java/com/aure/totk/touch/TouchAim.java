
package com.aure.totk.touch;

import android.content.SharedPreferences;

/**
 * Touch aim controller.
 *
 * Direct mode returns camera-angle deltas rather than right-stick deflection.
 * Fling momentum and overlapping fling carry are preserved.
 */
final class TouchAim {
    float sensX = 1.45f, sensY = 1.30f, curve = 0.85f, offset = 0.26f,
            smoothMs = 14f, tau = 55f, cutMs = 180f, rampMs = 40f,
            minFling = 550f, backlogMs = 0f, headroom = 1f;
    boolean invertY;

    private static final float V0 = 280f;
    private static final float IDLE_HOLD_S = 0.045f; // bridges 60 Hz digitizer gaps on 120 Hz screens during slow Ultrahand drags
    static final int TUNING_VER = 5;

    private boolean down, coasting;
    private float accX, accY, vx, vy, v0x, v0y, coastT, idleDownT;
    private float debt, dirX, dirY, carryX, carryY, carryT;

    void load(SharedPreferences sp) {
        if (sp.getInt("aimTuningVer", 1) < TUNING_VER) {
            sp.edit()
                    .putInt("aimTuningVer", TUNING_VER)
                    .putFloat("sensX", 1.45f)
                    .putFloat("sensY", 1.30f)
                    .putFloat("curve", 0.85f)
                    .putFloat("offset", 0.26f)
                    .putFloat("smooth", 14f)
                    .putFloat("tau", 55f)
                    .putFloat("cut", 180f)
                    .putFloat("ramp", 40f)
                    .putFloat("minfling", 550f)
                    .apply();
        }
        sensX = sp.getFloat("sensX", 1.45f);
        sensY = sp.getFloat("sensY", 1.30f);
        curve = sp.getFloat("curve", 0.85f);
        offset = sp.getFloat("offset", 0.26f);
        smoothMs = sp.getFloat("smooth", 14f);
        tau = Math.max(1f, sp.getFloat("tau", 55f));
        cutMs = sp.getFloat("cut", 180f);
        rampMs = Math.max(1f, sp.getFloat("ramp", 40f));
        minFling = sp.getFloat("minfling", 550f);
        backlogMs = sp.getFloat("backlog", 0f);
        headroom = Math.max(1f, sp.getFloat("headroom", 1f));
        invertY = sp.getBoolean("invertY", false);
    }

    private float coastFactor() {
        float ms = coastT * 1000f;
        float f = (float) Math.exp(-ms / tau);
        return ms > cutMs
                ? f * Math.max(0f, 1f - (ms - cutMs) / rampMs)
                : f;
    }

    void touchDown() {
        if (coasting) {
            float f = coastFactor();
            carryX = v0x * f;
            carryY = v0y * f;
        } else {
            carryX = carryY = 0;
        }

        carryT = 0;
        idleDownT = 0;
        down = true;
        coasting = false;
        vx = vy = 0;
        accX = accY = 0;
    }

    void move(float dxDp, float dyDp) {
        accX += dxDp;
        accY += dyDp;
    }

    void touchUp() {
        down = false;
        idleDownT = 0;

        if (Math.hypot(vx, vy) >= minFling) {
            float cf = (float) Math.exp(-carryT * 1000f / tau);
            v0x = vx + carryX * cf;
            v0y = vy + carryY * cf;
            coastT = 0;
            coasting = true;
        }

        vx = vy = 0;
        carryX = carryY = 0;
    }

    void cancel() {
        down = false;
        coasting = false;
        idleDownT = 0;
        vx = vy = 0;
        carryX = carryY = 0;
        debt = 0;
        accX = accY = 0;
    }

    boolean active() {
        return down || coasting || debt > 0;
    }

    /**
     * Direct camera mode.
     * out[0] = yaw delta in degrees.
     * out[1] = pitch delta in degrees.
     *
     * Finger displacement is not normalized or clamped to stick range.
     */
    void stepDirect(float dt, float[] out) {
        if (dt <= 0f) {
            out[0] = out[1] = 0f;
            return;
        }

        float dx = 0f;
        float dy = 0f;

        if (down) {
            dx = accX;
            dy = accY;
            accX = accY = 0f;

            float ix = dx / dt;
            float iy = dy / dt;

            float a = smoothMs <= 0f
                    ? 1f
                    : 1f - (float) Math.exp(-dt * 1000f / smoothMs);

            vx += (ix - vx) * a;
            vy += (iy - vy) * a;

            carryT += dt;
            float cf = (float) Math.exp(-carryT * 1000f / tau);

            dx += carryX * cf * dt;
            dy += carryY * cf * dt;
        } else if (coasting) {
            coastT += dt;
            float f = coastFactor();

            if (f < 0.01f) {
                coasting = false;
            } else {
                dx = v0x * f * dt;
                dy = v0y * f * dt;
            }
        }

        float speed = (float) Math.hypot(vx, vy);
        float gain = 1f;

        if (curve > 1f && speed > V0) {
            gain = (float) Math.pow(speed / V0, curve - 1f);
        }

        float yaw = -dx * 0.08f * sensX * gain;
        float pitch = dy * 0.08f * sensY * gain
                * (invertY ? -1f : 1f);

        out[0] = yaw;
        out[1] = pitch;
    }

    /** Right-stick output mode with radial curve shaping for fluid diagonals and steady Ultrahand panning. */
    void step(float dt, float[] out) {
        dt = Math.max(0.002f, Math.min(0.05f, dt));
        float ox = 0, oy = 0;

        if (down) {
            boolean hasMove = (accX != 0f || accY != 0f);
            float ix = accX / dt;
            float iy = accY / dt;
            accX = accY = 0;

            float a = smoothMs <= 0
                    ? 1f
                    : 1f - (float) Math.exp(-dt * 1000f / smoothMs);
            if (hasMove) {
                idleDownT = 0f;
                vx += (ix - vx) * a;
                vy += (iy - vy) * a;
            } else {
                idleDownT += dt;
                if (idleDownT > IDLE_HOLD_S) {
                    float damp = 1f - (float) Math.exp(-dt * 1000f / Math.max(smoothMs, 18f));
                    vx += (0f - vx) * damp;
                    vy += (0f - vy) * damp;
                }
            }

            carryT += dt;
            float cf = (float) Math.exp(-carryT * 1000f / tau);
            ox = vx + carryX * cf;
            oy = vy + carryY * cf;
        } else if (coasting) {
            coastT += dt;
            float f = coastFactor();

            if (f < 0.01f) {
                coasting = false;
            } else {
                ox = v0x * f;
                oy = v0y * f;
            }
        }

        // Radial shaping avoids diagonal skew and lifts slow/medium Ultrahand drags cleanly past deadzone.
        float sx = ox * sensX;
        float sy = -oy * sensY * (invertY ? -1f : 1f);
        float speed = (float) Math.hypot(sx, sy);
        float m = 0f;
        if (speed > 0.5f) {
            dirX = sx / speed;
            dirY = sy / speed;
            m = (float) Math.pow(speed / V0, curve) / headroom;
        }

        float cap = backlogMs / 1000f;

        if (m > 1f) {
            debt = Math.min(cap, debt + (m - 1f) * dt);
            m = 1f;
        } else if (debt > 0f && cap > 0f) {
            float add = Math.min(1f - m, debt / dt);
            m += add;
            debt -= add * dt;
        } else {
            debt = 0f;
        }

        if (m < 0.01f) {
            m = 0f;
        } else {
            m = offset + (1f - offset) * Math.min(1f, m);
        }

        out[0] = dirX * m;
        out[1] = dirY * m;
    }
}
