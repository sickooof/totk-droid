package com.aure.totk.touch;

/** Default layout: x, y = centre in % of the screen; w, h in % of the screen width. */
final class TouchLayout {
    static final int TOG = 1, HOV = 2, THRU_BTN = 4, THRU_CAM = 8, NOSKEW = 16, OUT = 32, BELOW = 64, NOFIT = 128;
    static final class StickDef {
        final String id, label;
        final float cx, cy, r; // percentage of screen width/height; r in % of screen width
        StickDef(String id, String label, float cx, float cy, float r) {
            this.id = id; this.label = label; this.cx = cx; this.cy = cy; this.r = r;
        }
        StickDef copy(float ncx, float ncy, float nr) {
            return new StickDef(id, label, ncx, ncy, nr);
        }
    }
    static final class Btn {
        final String id, label; final float x, y, w, h, rp; final int bit, flags, icon;
        int sides; float rot;   // sides: 0 = rounded rectangle, 6..9 = polygon; rot in degrees
        Btn(String label, float x, float y, float w, float h, float rp, int bit, int flags, int icon) {
            this(label, label, x, y, w, h, rp, bit, flags, icon);
        }
        Btn(String id, String label, float x, float y, float w, float h, float rp, int bit, int flags, int icon) {
            this.id = id; this.label = label; this.x = x; this.y = y; this.w = w; this.h = h; this.rp = rp;
            this.bit = bit; this.flags = flags; this.icon = icon;
        }
        Btn shape(int sides, float rot) { this.sides = sides; this.rot = rot; return this; }
        Btn copy(float nx, float ny, float nw, float nh) {
            Btn copy = new Btn(id, label, nx, ny, nw, nh, rp, bit, flags, icon);
            copy.sides = sides;
            copy.rot = rot;
            return copy;
        }
    }
    private static Btn b(String l, double x, double y, double w, double h, double rp, int bit, int flags, int icon) {
        return new Btn(l, l, (float) x, (float) y, (float) w, (float) h, (float) rp, bit, flags, icon);
    }
    private static Btn bId(String id, String l, double x, double y, double w, double h, double rp, int bit, int flags, int icon) {
        return new Btn(id, l, (float) x, (float) y, (float) w, (float) h, (float) rp, bit, flags, icon);
    }

    static final String PRESET_XBOX = "xbox";
    static final String PRESET_MOBILE = "mobile";

    static StickDef[] defaultSticks() {
        return defaultSticks(PRESET_XBOX);
    }

    static StickDef[] defaultSticks(String preset) {
        if (PRESET_MOBILE.equals(preset)) {
            return new StickDef[] {
                new StickDef("lstick", "LS", 14.5f, 72.0f, 9.5f),
                new StickDef("rstick", "RS", 66.5f, 74.5f, 7.6f),
            };
        }
        return new StickDef[] {
            new StickDef("lstick", "LS", 9.5f, 78.4f, 6.85f),
            new StickDef("rstick", "RS", 71.0f, 73.5f, 8.8f),
        };
    }

    /* bit = libnx Npad bit: A0 B1 X2 Y3 L3 4 R3 5 L6 R7 ZL8 ZR9 Plus10 Minus11 Left12 Up13 Right14 Down15; -1 = macro/toggle */
    static Btn[] defaults() {
        return defaults(PRESET_XBOX);
    }

    static Btn[] defaults(String preset) {
        if (PRESET_MOBILE.equals(preset)) {
            return mobileDefaults();
        }
        final int O = OUT;
        return new Btn[] {
            bId("ZL", "ZL/LT", 4.2, 6.5, 15.8, 6.9, 80, 8, 0, 0),
            bId("L", "L/LB", 2.5, 19.2, 12.2, 7.0, 40, 6, 0, 0),
            bId("Up", "\u2191", 11.8, 28.0, 5, 3.5, 100, 13, NOSKEW, 0),
            bId("Down", "\u2193", 11.8, 44.4, 5, 3.5, 100, 15, NOSKEW, 0),
            bId("Left", "\u2190", 7.4, 36.2, 3.5, 5, 100, 12, NOSKEW, 0),
            bId("Right", "\u2192", 16.8, 36.2, 3.5, 5, 100, 14, NOSKEW, 0),
            bId("Camera", "Cam", 67.8, 5.8, 3.2, 4.4, 100, -1, O, 0xFFA8D020),
            bId("Minus", "\u2013", 21.8, 15.8, 6, 5, 100, 11, 0, 0),
            bId("Plus", "+", 77.9, 17.5, 6, 5, 100, 10, 0, 0),
            bId("Autobuild", "Auto", 74.1, 32.6, 3.2, 4.4, 100, -1, O, 0xFFA78BFA),
            // Top-left ability cluster matching user's preferred layout
            bId("Ascend", "Ascend", 30.2, 19.0, 2.8, 4.0, 100, -1, O, 0xFF8FC0A8),
            bId("Recall", "Recall", 26.6, 27.3, 2.8, 4.0, 100, -1, O, 0xFFF0A030),
            bId("Ultrahand", "Hand", 34.6, 13.1, 2.8, 4.0, 100, -1, O, 0xFFFF5A3D),
            bId("Fuse", "Fuse", 30.5, 5.8, 2.8, 4.0, 100, -1, O, 0xFF38D6D0),
            bId("L3", "L3", 35.8, 89.2, 5.5, 5.5, 100, 4, 0, 0),
            bId("Surf", "Surf", 56.8, 90.0, 8.2, 5.2, 45, -1, 0, 0),
            bId("R3", "R3", 65.8, 33.8, 5.5, 5.5, 100, 5, 0, 0),
            bId("R", "R/RB", 96.2, 19.2, 12.5, 7.8, 40, 7, 0, 0),
            bId("ZR", "ZR/RT", 92.8, 6.8, 15.8, 6.9, 80, 9, 0, 0),
            // Raised Xbox-style face diamond clear of the bottom-right minimap
            bId("Y", "Y", 84.5, 44.2, 6.8, 6.8, 100, 3, 0, 0),
            bId("X", "X", 88.6, 30.7, 6.8, 6.8, 100, 2, HOV | THRU_BTN | THRU_CAM, 0),
            bId("B", "B", 90.5, 54.2, 6.8, 6.8, 100, 1, TOG | THRU_BTN | THRU_CAM, 0),
            bId("A", "A", 95.1, 39.6, 6.8, 6.8, 100, 0, 0, 0),
            bId("Gyro", "Gyro", 58.0, 16.3, 7.4, 3.8, 100, -1, TOG, 0),
            // Placed cleanly below Gyro toggle so it does not cover the hardcoded Hide pill
            bId("GyroHold", "Gyro", 58.0, 26.5, 8, 3.5, 100, -1, HOV, 0),
        };
    }

    /** Mobile Action preset (Genshin Impact / Wuthering Waves / PUBG style): wide thumbstick, arc action cluster, clean swipe area. */
    static Btn[] mobileDefaults() {
        final int O = OUT;
        return new Btn[] {
            // Top compact utility strip
            bId("ZL", "Lock", 7.0, 8.0, 11.2, 5.6, 80, 8, 0, 0),
            bId("L", "Skill", 7.0, 18.0, 11.2, 5.6, 80, 6, 0, 0),
            bId("Up", "\u2191", 19.5, 6.0, 4.4, 3.2, 100, 13, NOSKEW, 0),
            bId("Down", "\u2193", 19.5, 15.8, 4.4, 3.2, 100, 15, NOSKEW, 0),
            bId("Left", "\u2190", 15.2, 10.9, 3.2, 4.4, 100, 12, NOSKEW, 0),
            bId("Right", "\u2192", 23.8, 10.9, 3.2, 4.4, 100, 14, NOSKEW, 0),
            bId("Minus", "Map", 69.5, 6.0, 6.4, 4.4, 80, 11, 0, 0),
            bId("Plus", "Menu", 77.5, 6.0, 6.4, 4.4, 80, 10, 0, 0),
            bId("Gyro", "Gyro", 86.0, 6.0, 7.0, 4.2, 80, -1, TOG, 0),
            // Slim left-edge ability quick pills
            bId("Ultrahand", "Hand", 3.3, 29.5, 2.7, 3.8, 100, -1, O, 0xFFFF5A3D),
            bId("Fuse", "Fuse", 3.3, 38.0, 2.7, 3.8, 100, -1, O, 0xFF38D6D0),
            bId("Ascend", "Ascend", 3.3, 46.5, 2.7, 3.8, 100, -1, O, 0xFF8FC0A8),
            bId("Recall", "Recall", 3.3, 55.0, 2.7, 3.8, 100, -1, O, 0xFFF0A030),
            bId("Autobuild", "Auto", 12.2, 34.0, 2.7, 3.8, 100, -1, O, 0xFFA78BFA),
            bId("Camera", "Cam", 12.2, 43.0, 2.7, 3.8, 100, -1, O, 0xFFA8D020),
            // Bottom-center sprint/crouch/surf pills
            bId("L3", "Crouch", 32.0, 88.5, 7.8, 4.8, 80, 4, 0, 0),
            bId("Surf", "Surf", 42.5, 88.5, 7.4, 4.8, 80, -1, 0, 0),
            bId("R3", "Scope", 53.0, 88.5, 7.4, 4.8, 80, 5, 0, 0),
            // Right-side Genshin/WuWa action arc: big Attack (Y), Jump (X), Dodge/Sprint (B), Interact (A), Aim/Bow (ZR), Throw (R)
            bId("R", "Throw", 94.0, 23.0, 9.6, 5.4, 80, 7, 0, 0),
            bId("ZR", "Bow", 91.5, 39.5, 9.2, 7.0, 100, 9, 0, 0),
            bId("Y", "ATK", 88.8, 72.5, 10.0, 10.0, 100, 3, 0, 0),
            bId("X", "Jump", 93.8, 54.5, 7.2, 7.2, 100, 2, HOV | THRU_BTN | THRU_CAM, 0),
            bId("B", "Dash", 80.2, 57.5, 7.2, 7.2, 100, 1, TOG | THRU_BTN | THRU_CAM, 0),
            bId("A", "Use", 78.2, 81.5, 7.2, 7.2, 100, 0, 0, 0),
            bId("GyroHold", "Gyro", 25, 27.778, 8, 3.5, 100, -1, HOV, 0),
        };
    }
}
