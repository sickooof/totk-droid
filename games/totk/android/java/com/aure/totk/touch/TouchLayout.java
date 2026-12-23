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

    static StickDef[] defaultSticks() {
        return new StickDef[] {
            new StickDef("lstick", "LS", 14.5f, 75.5f, 8.8f),
            new StickDef("rstick", "RS", 71.0f, 73.5f, 8.8f),
        };
    }

    /* bit = libnx Npad bit: A0 B1 X2 Y3 L3 4 R3 5 L6 R7 ZL8 ZR9 Plus10 Minus11 Left12 Up13 Right14 Down15; -1 = no button yet */
    static Btn[] defaults() {
        final int O = OUT;
        return new Btn[] {
            bId("ZL", "ZL/LT", 8.1, 7.7, 15.8, 6.9, 80, 8, 0, 0),
            bId("L", "L/LB", 6.5, 25.0, 12.5, 7.8, 40, 6, 0, 0),
            bId("Up", "\u2191", 25, 5.55, 5, 3.5, 100, 13, NOSKEW, 0),
            bId("Down", "\u2193", 25, 16.65, 5, 3.5, 100, 15, NOSKEW, 0),
            bId("Left", "\u2190", 20, 11.1, 3.5, 5, 100, 12, NOSKEW, 0),
            bId("Right", "\u2192", 30, 11.1, 3.5, 5, 100, 14, NOSKEW, 0),
            bId("Camera", "Camera", 35.5, 11.1, 3.2, 4.4, 100, -1, O, 0xFFA8D020),
            bId("Minus", "\u2013", 67.5, 5.55, 6, 5, 100, 11, 0, 0),
            bId("Plus", "+", 75, 5.55, 6, 5, 100, 10, 0, 0),
            bId("Autobuild", "Autobuild", 77.5, 21.5, 3.2, 4.4, 100, -1, O, 0xFFA78BFA),
            bId("Ascend", "Ascend", 3.2, 38.5, 2.8, 4.2, 100, -1, O, 0xFF8FC0A8),
            bId("Recall", "Recall", 12.5, 38.5, 2.8, 4.2, 100, -1, O, 0xFFF0A030),
            bId("Ultrahand", "Ultrahand", 7.8, 45.0, 2.8, 4.3, 100, -1, O, 0xFFFF5A3D),
            bId("Fuse", "Fuse", 3.2, 51.5, 2.8, 4.2, 100, -1, O, 0xFF38D6D0),
            bId("L3", "L3", 36.5, 89.2, 5.5, 5.5, 100, 4, 0, 0),
            bId("Surf", "Surf", 47.0, 89.2, 8.2, 5.2, 45, -1, 0, 0),
            bId("R3", "R3", 57.5, 89.2, 5.5, 5.5, 100, 5, 0, 0),
            bId("R", "R/RB", 93.5, 25.0, 12.5, 7.8, 40, 7, 0, 0),
            bId("ZR", "ZR/RT", 91.9, 7.7, 15.8, 6.9, 80, 9, 0, 0),
            // Xbox-style face diamond: Y top, X left, B right, A bottom
            bId("Y", "Y", 89.5, 57.5, 6.8, 6.8, 100, 3, 0, 0),
            bId("X", "X", 83.2, 70.0, 6.8, 6.8, 100, 2, HOV | THRU_BTN | THRU_CAM, 0),
            bId("B", "B", 95.8, 70.0, 6.8, 6.8, 100, 1, TOG | THRU_BTN | THRU_CAM, 0),
            bId("A", "A", 89.5, 82.5, 6.8, 6.8, 100, 0, 0, 0),
            bId("Gyro", "Gyro", 95.2, 41.0, 7.4, 3.8, 100, -1, TOG, 0),
            bId("GyroHold", "Gyro", 25, 27.778, 8, 3.5, 100, -1, HOV, 0),
        };
    }
}
