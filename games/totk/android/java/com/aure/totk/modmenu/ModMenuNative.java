package com.aure.totk.modmenu;

/** JNI bridge for the in-game floating MOD menu (registered in runtime/companion_jni.c). */
public final class ModMenuNative {
    private static volatile boolean loaded;

    static {
        try {
            System.loadLibrary("totk");
            loaded = true;
        } catch (UnsatisfiedLinkError ignored) {
            loaded = false;
        }
    }

    private ModMenuNative() {}

    public static boolean isLoaded() {
        return loaded;
    }

    public static native String nativeConfigureOffsets(String offsetsJson);

    public static native String nativeSnapshot();

    public static native String nativeAddRupees(int delta, boolean setMax);

    public static native String nativeAddItem(String category, String actorId, int count);

    public static native String nativeGrantPack(String packKey);

    public static native String nativeSetLocks(
            boolean health,
            boolean noGloom,
            boolean stamina,
            boolean battery,
            boolean unbreakableWeapons,
            boolean zonaiDurability);

    public static native String nativeSetTweaks(
            int damageMultiplier,
            boolean swimSpeed2x,
            boolean highJump,
            boolean fastGlide);

    public static native String nativeSetNoFog(boolean enabled);

    public static native String nativeSetMoveSpeed(int speedMult);

    public static native String nativeApplyMapStamps(float[] xzPairs, int[] layers, int[] iconTypes, int mode);
}
