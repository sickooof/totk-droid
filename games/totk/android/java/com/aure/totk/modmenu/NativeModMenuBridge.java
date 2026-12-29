package com.aure.totk.modmenu;

import android.content.Context;
import android.graphics.Bitmap;
import com.aure.totk.companion.AssetStore;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Runtime bridge backed by assets/builtin_cheats/1.4.3/ (offsets.json + items_catalog.json),
 * ModMenuNative JNI hooks, and optional AssetStore icons/text generated during setup.
 */
public final class NativeModMenuBridge implements ModMenuBridge {
    private static final String OFFSETS_ASSET = "builtin_cheats/1.4.3/offsets.json";
    private static final String CATALOG_ASSET = "builtin_cheats/1.4.3/items_catalog.json";
    private static final int MAX_RUPEES = 999_999;

    private final Context context;
    private final android.content.SharedPreferences prefs;
    private final Map<Category, List<ItemEntry>> catalog = new EnumMap<>(Category.class);
    private final Map<String, Boolean> verifiedHooks = new HashMap<>();
    private final LocksState locks = new LocksState();
    private final TweaksState tweaks = new TweaksState();
    private AssetStore assetStore;
    private String mapNote =
            "Applied packs, rupees, and map unlocks auto-patch your newest progress.sav permanently on next launch (with automatic backup).";

    public NativeModMenuBridge(Context context, Runnable onIconLoaded) {
        this.context = context.getApplicationContext();
        this.prefs = this.context.getSharedPreferences("modmenu_prefs", Context.MODE_PRIVATE);
        for (Category c : Category.values()) {
            catalog.put(c, new ArrayList<>());
        }
        loadOffsets();
        loadCatalog();
        loadSavedState();
        syncNativeState();
        if (AssetStore.available(this.context)) {
            assetStore = new AssetStore(this.context, () -> {
                if (onIconLoaded != null) onIconLoaded.run();
            });
        }
    }

    private void loadSavedState() {
        locks.healthLock = prefs.getBoolean("lock_health", false);
        locks.noGloomDamage = prefs.getBoolean("lock_no_gloom", false);
        locks.infiniteStamina = prefs.getBoolean("lock_stamina", false);
        locks.infiniteZonaiBattery = prefs.getBoolean("lock_battery", false);
        locks.unbreakableWeapons = prefs.getBoolean("lock_unbreakable", false);
        locks.infiniteZonaiDurability = prefs.getBoolean("lock_zonai_dur", false);
        tweaks.damageMultiplier = prefs.getInt("tweak_dmg", 1);
        tweaks.swimSpeed2x = prefs.getBoolean("tweak_swim2x", false);
        tweaks.highJump = prefs.getBoolean("tweak_high_jump", false);
        tweaks.fastGlide = prefs.getBoolean("tweak_fast_glide", false);
        tweaks.noFog = prefs.getBoolean("tweak_no_fog_v2", false);
        int defaultSpeed = tweaks.swimSpeed2x ? 2 : 1;
        tweaks.moveSpeedMult = prefs.getInt("tweak_move_speed", defaultSpeed);
        if (tweaks.moveSpeedMult != 1 && tweaks.moveSpeedMult != 2 && tweaks.moveSpeedMult != 3) {
            tweaks.moveSpeedMult = 1;
        }
    }

    private void saveState() {
        prefs.edit()
                .putBoolean("lock_health", locks.healthLock)
                .putBoolean("lock_no_gloom", locks.noGloomDamage)
                .putBoolean("lock_stamina", locks.infiniteStamina)
                .putBoolean("lock_battery", locks.infiniteZonaiBattery)
                .putBoolean("lock_unbreakable", locks.unbreakableWeapons)
                .putBoolean("lock_zonai_dur", locks.infiniteZonaiDurability)
                .putInt("tweak_dmg", tweaks.damageMultiplier)
                .putBoolean("tweak_swim2x", tweaks.moveSpeedMult >= 2)
                .putInt("tweak_move_speed", tweaks.moveSpeedMult)
                .putBoolean("tweak_high_jump", tweaks.highJump)
                .putBoolean("tweak_fast_glide", tweaks.fastGlide)
                .putBoolean("tweak_no_fog_v2", tweaks.noFog)
                .apply();
    }

    public void syncNativeState() {
        if (!ModMenuNative.isLoaded()) return;
        try {
            ModMenuNative.nativeSetLocks(
                    locks.healthLock,
                    locks.noGloomDamage,
                    locks.infiniteStamina,
                    locks.infiniteZonaiBattery,
                    locks.unbreakableWeapons,
                    locks.infiniteZonaiDurability);
            ModMenuNative.nativeSetTweaks(
                    tweaks.damageMultiplier,
                    tweaks.moveSpeedMult >= 2,
                    tweaks.highJump,
                    tweaks.fastGlide);
            ModMenuNative.nativeSetNoFog(tweaks.noFog);
            ModMenuNative.nativeSetMoveSpeed(tweaks.moveSpeedMult);
        } catch (Throwable ignored) {
        }
    }

    private String readAsset(String path) {
        try (InputStream in = context.getAssets().open(path)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (Exception ignored) {
            return "";
        }
    }

    private void loadOffsets() {
        String raw = readAsset(OFFSETS_ASSET);
        if (raw.isEmpty()) return;
        try {
            JSONObject root = new JSONObject(raw);
            JSONObject hooks = root.optJSONObject("hooks");
            if (hooks != null) {
                for (java.util.Iterator<String> it = hooks.keys(); it.hasNext(); ) {
                    String k = it.next();
                    JSONObject h = hooks.optJSONObject(k);
                    if (h != null) {
                        boolean v = h.optBoolean("verified", false);
                        if (h.has("address") && h.isNull("address") && "tick_write".equals(h.optString("kind"))) {
                            v = false;
                        }
                        verifiedHooks.put(k, v);
                    }
                }
            }
            JSONObject mapObj = root.optJSONObject("map_teleport_locations");
            if (mapObj != null) {
                String n = mapObj.optString("note", "");
                if (!n.isEmpty()) mapNote = n;
            }
            if (ModMenuNative.isLoaded()) {
                try {
                    ModMenuNative.nativeConfigureOffsets(raw);
                } catch (LinkageError ignored) {
                }
            }
        } catch (Exception ignored) {
        }
    }

    private void loadCatalog() {
        String raw = readAsset(CATALOG_ASSET);
        if (raw.isEmpty()) return;
        try {
            JSONObject root = new JSONObject(raw);
            JSONArray cats = root.optJSONArray("categories");
            if (cats == null) return;
            for (int i = 0; i < cats.length(); i++) {
                JSONObject catObj = cats.optJSONObject(i);
                if (catObj == null) continue;
                Category cat = categoryByKey(catObj.optString("id", ""));
                if (cat == null) continue;
                int catDefault = catObj.optInt("defaultAdd", cat.defaultAdd);
                JSONArray items = catObj.optJSONArray("items");
                if (items == null) continue;
                List<ItemEntry> list = catalog.get(cat);
                for (int j = 0; j < items.length(); j++) {
                    JSONObject it = items.optJSONObject(j);
                    if (it == null) continue;
                    String actor = it.optString("actor", "");
                    if (actor.isEmpty()) continue;
                    String name = it.optString("name", AssetStore.humanize(actor));
                    String note = it.optString("note", "");
                    int defAdd = it.optInt("defaultAdd", catDefault);
                    list.add(new ItemEntry(cat, actor, name, note, defAdd));
                }
            }
        } catch (Exception ignored) {
        }
    }

    private static Category categoryByKey(String key) {
        for (Category c : Category.values()) {
            if (c.key.equals(key)) return c;
        }
        return null;
    }

    @Override
    public SnapshotState refreshSnapshot() {
        Map<Category, Integer> used = new EnumMap<>(Category.class);
        Map<Category, Integer> caps = new EnumMap<>(Category.class);
        for (Category c : Category.values()) {
            used.put(c, 0);
            caps.put(c, c.defaultSlotCap);
        }
        Map<String, OwnedInfo> owned = new LinkedHashMap<>();
        if (!ModMenuNative.isLoaded()) {
            return new SnapshotState("unavailable", false, -1, -1, -1, 0, used, caps, owned);
        }
        String raw;
        try {
            raw = ModMenuNative.nativeSnapshot();
        } catch (LinkageError e) {
            return new SnapshotState("unavailable", false, -1, -1, -1, 0, used, caps, owned);
        }
        try {
            JSONObject root = new JSONObject(raw == null ? "{}" : raw);
            String status = root.optString("status", "starting");
            boolean ready = "ready".equals(status);
            JSONObject player = root.optJSONObject("player");
            int rupees = player != null && player.has("rupees") ? player.optInt("rupees", -1) : -1;
            int life = player != null && player.has("life") ? player.optInt("life", -1) : -1;
            int maxLife = player != null && player.has("maxLife") ? player.optInt("maxLife", -1) : -1;
            int breakLife = player != null && player.has("breakLife") ? player.optInt("breakLife", 0) : 0;

            JSONObject slots = root.optJSONObject("slots");
            if (slots != null) {
                if (slots.optInt("weapons", 0) > 0) caps.put(Category.WEAPONS, slots.optInt("weapons"));
                if (slots.optInt("bows", 0) > 0) caps.put(Category.BOWS, slots.optInt("bows"));
                if (slots.optInt("shields", 0) > 0) caps.put(Category.SHIELDS, slots.optInt("shields"));
            }

            JSONObject pouch = root.optJSONObject("pouch");
            if (pouch != null) {
                for (Category c : Category.values()) {
                    JSONArray arr = pouch.optJSONArray(c.key);
                    if (arr == null) continue;
                    used.put(c, arr.length());
                    int cap = caps.get(c);
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject item = arr.optJSONObject(i);
                        if (item == null) continue;
                        String name = item.optString("name", "");
                        if (name.isEmpty()) continue;
                        int cnt = item.has("count") ? item.optInt("count", 1) : 1;
                        int dur = item.has("life") ? item.optInt("life", -1) : -1;
                        boolean eq = item.optBoolean("equipped", false);
                        OwnedInfo prev = owned.get(name);
                        if (prev == null) {
                            owned.put(name, new OwnedInfo(1, cap, cnt, dur, eq));
                        } else {
                            owned.put(name, new OwnedInfo(
                                    prev.slotsUsed + 1,
                                    cap,
                                    prev.totalCount + cnt,
                                    Math.max(prev.bestDurability, dur),
                                    prev.equipped || eq));
                        }
                    }
                }
            }
            return new SnapshotState(status, ready, rupees, life, maxLife, breakLife, used, caps, owned);
        } catch (Exception e) {
            return new SnapshotState("starting", false, -1, -1, -1, 0, used, caps, owned);
        }
    }

    @Override
    public List<ItemEntry> itemsFor(Category category, boolean onlyOwned, SnapshotState snapshot) {
        List<ItemEntry> base = catalog.getOrDefault(category, Collections.emptyList());
        if (!onlyOwned) {
            return base;
        }
        List<ItemEntry> result = new ArrayList<>();
        Map<String, ItemEntry> byActor = new LinkedHashMap<>();
        for (ItemEntry e : base) {
            byActor.put(e.actorId, e);
        }
        if (snapshot != null) {
            for (String actor : snapshot.ownedByActor.keySet()) {
                ItemEntry known = byActor.get(actor);
                if (known != null) {
                    result.add(known);
                }
            }
            // Include owned pouch entries not in static catalog if they match category from snapshot.
            if (result.isEmpty() && snapshot.ready && ModMenuNative.isLoaded()) {
                try {
                    JSONObject root = new JSONObject(ModMenuNative.nativeSnapshot());
                    JSONArray arr = root.optJSONObject("pouch") != null
                            ? root.optJSONObject("pouch").optJSONArray(category.key)
                            : null;
                    if (arr != null) {
                        for (int i = 0; i < arr.length(); i++) {
                            JSONObject it = arr.optJSONObject(i);
                            if (it == null) continue;
                            String actor = it.optString("name", "");
                            if (actor.isEmpty()) continue;
                            boolean seen = false;
                            for (ItemEntry r : result) {
                                if (r.actorId.equals(actor)) { seen = true; break; }
                            }
                            if (!seen) {
                                result.add(new ItemEntry(category, actor, AssetStore.humanize(actor), "", category.defaultAdd));
                            }
                        }
                    }
                } catch (Exception ignored) {
                }
            }
        }
        return result;
    }

    @Override
    public String resolveItemName(ItemEntry item) {
        if (item == null) return "";
        if (assetStore != null) {
            String localized = assetStore.itemName(item.actorId);
            if (localized != null && !localized.isEmpty() && !localized.equals(AssetStore.humanize(item.actorId))) {
                return localized;
            }
        }
        return item.name;
    }

    @Override
    public Bitmap itemIcon(String actorId) {
        if (assetStore == null || actorId == null || actorId.isEmpty()) return null;
        return assetStore.icon(actorId);
    }

    private void queuePendingSavePatch(String key, int value) {
        if (key == null || key.isEmpty() || value <= 0) return;
        java.io.File dir = context.getFilesDir();
        java.io.File target = new java.io.File(dir, "pending_save_patch.txt");
        java.io.File temp = new java.io.File(dir, "pending_save_patch.txt.tmp");
        try {
            Map<String, Integer> map = new LinkedHashMap<>();
            if (target.isFile()) {
                String text = new String(java.nio.file.Files.readAllBytes(target.toPath()), StandardCharsets.UTF_8);
                for (String line : text.split("\\r?\\n")) {
                    int eq = line.indexOf('=');
                    if (eq <= 0) continue;
                    try {
                        String k = line.substring(0, eq).trim();
                        int v = Integer.parseInt(line.substring(eq + 1).trim());
                        if (v > 0) map.put(k, v);
                    } catch (NumberFormatException ignored) { }
                }
            }
            int prev = map.getOrDefault(key, 0);
            map.put(key, Math.max(prev, value));
            StringBuilder sb = new StringBuilder();
            for (Map.Entry<String, Integer> e : map.entrySet()) {
                sb.append(e.getKey()).append('=').append(e.getValue()).append('\n');
            }
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(temp)) {
                out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
                out.getFD().sync();
            }
            java.nio.file.Files.move(temp.toPath(), target.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        } catch (Throwable ignored) {
            temp.delete();
        }
    }

    @Override
    public ActionResult addRupees(int delta, boolean setMax) {
        if (!ModMenuNative.isLoaded()) {
            return new ActionResult(false, true, "Runtime library not loaded");
        }
        try {
            String raw = ModMenuNative.nativeAddRupees(setMax ? MAX_RUPEES : delta, setMax);
            JSONObject obj = new JSONObject(raw);
            boolean ok = obj.optBoolean("ok", false);
            boolean stubbed = obj.optBoolean("stubbed", false);
            if (ok && !stubbed) {
                int outRupees = obj.optInt("rupees", 0);
                if (setMax) queuePendingSavePatch("max_rupees", 1);
                else if (outRupees > 0) queuePendingSavePatch("min_rupees", outRupees);
            }
            return new ActionResult(
                    ok,
                    stubbed,
                    obj.optString("message", "Tap an amount to add it"));
        } catch (Throwable t) {
            return new ActionResult(false, true, "Rupees hook unavailable");
        }
    }

    @Override
    public ActionResult addItem(ItemEntry item, SnapshotState snapshot) {
        return addItemCount(item, item != null ? item.defaultAdd : 1, snapshot);
    }

    @Override
    public ActionResult addItemCount(ItemEntry item, int count, SnapshotState snapshot) {
        if (item == null) {
            return new ActionResult(false, false, "Select an item first");
        }
        int safeCount = Math.max(1, Math.min(999999, count));
        if (snapshot != null && snapshot.ready) {
            int used = snapshot.usedSlots.getOrDefault(item.category, 0);
            int cap = snapshot.maxSlots.getOrDefault(item.category, item.category.defaultSlotCap);
            boolean alreadyOwned = snapshot.ownedByActor.containsKey(item.actorId);
            if ((!item.category.stackable || !alreadyOwned) && used >= cap) {
                return new ActionResult(false, false, "That pouch has no free slot");
            }
        }
        if (!ModMenuNative.isLoaded()) {
            return new ActionResult(false, true, "Runtime library not loaded");
        }
        try {
            String raw = ModMenuNative.nativeAddItem(item.category.key, item.actorId, safeCount);
            JSONObject obj = new JSONObject(raw);
            return new ActionResult(
                    obj.optBoolean("ok", false),
                    obj.optBoolean("stubbed", false),
                    obj.optString("message", "Item add requested"));
        } catch (Throwable t) {
            return new ActionResult(false, true, "Item add hook unavailable");
        }
    }

    @Override
    public ActionResult grantPack(String packKey) {
        if (packKey == null || packKey.isEmpty()) {
            return new ActionResult(false, false, "Invalid pack selection");
        }
        if (!ModMenuNative.isLoaded()) {
            return new ActionResult(false, true, "Runtime library not loaded");
        }
        try {
            String raw = ModMenuNative.nativeGrantPack(packKey);
            JSONObject obj = new JSONObject(raw == null ? "{}" : raw);
            boolean ok = obj.optBoolean("ok", false);
            boolean stubbed = obj.optBoolean("stubbed", false);
            if (ok && !stubbed) {
                queuePendingSavePatch(packKey, 1);
            }
            return new ActionResult(
                    ok,
                    stubbed,
                    obj.optString("message", "Pack applied"));
        } catch (Throwable t) {
            return new ActionResult(false, true, "Pack hook unavailable");
        }
    }

    @Override
    public ActionResult queueBlueprint(String blueprintKey) {
        switch (blueprintKey) {
            case "hoverbike_blueprint":
                queuePendingSavePatch("hoverbike_blueprint", 1);
                return new ActionResult(true, false,
                        "Queued Hoverbike (2x Fan + Stick, 9 Zonaite)! Save & relaunch to add to Autobuild.");
            case "quad_flyer_blueprint":
                queuePendingSavePatch("quad_flyer_blueprint", 1);
                return new ActionResult(true, false,
                        "Queued Quad-Fan Flyer (4x Fan + Stick, 15 Zonaite)! Save & relaunch to add to Autobuild.");
            case "speed_blueprint":
                queuePendingSavePatch("speed_blueprint", 1);
                return new ActionResult(true, false,
                        "Queued 11-Fan Speed Flyer (19 parts, 57 Zonaite)! Save & relaunch to add to Autobuild.");
            case "flying_pack":
                queuePendingSavePatch("hoverbike_blueprint", 1);
                queuePendingSavePatch("quad_flyer_blueprint", 1);
                queuePendingSavePatch("speed_blueprint", 1);
                return new ActionResult(true, false,
                        "Queued all 3 flying devices (Hoverbike, Quad-Fan, 11-Fan)! Save & relaunch to add to Autobuild.");
            default:
                return new ActionResult(false, false, "Unknown blueprint");
        }
    }

    @Override
    public ActionResult applyMapStamps(float[] xzPairs, int[] layers, int[] iconTypes, int mode) {
        if (!ModMenuNative.isLoaded()) {
            return new ActionResult(false, true, "Runtime offline — launch a save first");
        }
        try {
            String raw = ModMenuNative.nativeApplyMapStamps(xzPairs, layers, iconTypes, mode);
            JSONObject obj = new JSONObject(raw == null ? "{}" : raw);
            boolean ok = obj.optBoolean("ok", false);
            int used = obj.optInt("used", -1);
            int total = obj.optInt("total", 300);
            String msg = obj.optString("message", ok ? "Map stamps updated" : "Could not update map stamps");
            if (ok && used >= 0 && !msg.contains("/")) {
                msg = msg + " (" + used + "/" + total + ")";
            }
            return new ActionResult(ok, false, msg);
        } catch (Throwable t) {
            return new ActionResult(false, true, "Map stamp hook unavailable");
        }
    }

    @Override
    public ActionResult applyLocks(LocksState next) {
        locks.healthLock = next.healthLock;
        locks.noGloomDamage = next.noGloomDamage;
        locks.infiniteStamina = next.infiniteStamina;
        locks.infiniteZonaiBattery = next.infiniteZonaiBattery;
        locks.unbreakableWeapons = next.unbreakableWeapons;
        locks.infiniteZonaiDurability = next.infiniteZonaiDurability;
        saveState();
        if (!ModMenuNative.isLoaded()) {
            return new ActionResult(false, true, "Saved toggle state (runtime offline)");
        }
        try {
            String raw = ModMenuNative.nativeSetLocks(
                    locks.healthLock,
                    locks.noGloomDamage,
                    locks.infiniteStamina,
                    locks.infiniteZonaiBattery,
                    locks.unbreakableWeapons,
                    locks.infiniteZonaiDurability);
            JSONObject obj = new JSONObject(raw == null ? "{}" : raw);
            boolean ok = obj.optBoolean("ok", true);
            boolean stubbed = obj.optBoolean("stubbed", false);
            String msg = obj.optString("message", "Locks saved & applied live");
            return new ActionResult(ok, stubbed, msg);
        } catch (Throwable t) {
            return new ActionResult(false, true, "Lock hook unavailable");
        }
    }

    @Override
    public ActionResult applyTweaks(TweaksState next) {
        tweaks.damageMultiplier = next.damageMultiplier;
        tweaks.moveSpeedMult = (next.moveSpeedMult == 2 || next.moveSpeedMult == 3) ? next.moveSpeedMult : 1;
        tweaks.swimSpeed2x = tweaks.moveSpeedMult >= 2;
        tweaks.highJump = next.highJump;
        tweaks.fastGlide = next.fastGlide;
        tweaks.noFog = next.noFog;
        saveState();
        if (!ModMenuNative.isLoaded()) {
            return new ActionResult(false, true, "Saved tweak state (runtime offline)");
        }
        try {
            String raw = ModMenuNative.nativeSetTweaks(
                    tweaks.damageMultiplier,
                    tweaks.swimSpeed2x,
                    tweaks.highJump,
                    tweaks.fastGlide);
            String rawFog = ModMenuNative.nativeSetNoFog(tweaks.noFog);
            String rawSpeed = ModMenuNative.nativeSetMoveSpeed(tweaks.moveSpeedMult);
            JSONObject obj = new JSONObject(raw == null ? "{}" : raw);
            JSONObject fogObj = new JSONObject(rawFog == null ? "{}" : rawFog);
            JSONObject speedObj = new JSONObject(rawSpeed == null ? "{}" : rawSpeed);
            boolean ok = obj.optBoolean("ok", true)
                    && fogObj.optBoolean("ok", true)
                    && speedObj.optBoolean("ok", true);
            boolean stubbed = obj.optBoolean("stubbed", false)
                    || fogObj.optBoolean("stubbed", false)
                    || speedObj.optBoolean("stubbed", false);
            String msg;
            if (!fogObj.optBoolean("ok", true)) {
                msg = fogObj.optString("message", "No Fog hook unavailable");
            } else if (!speedObj.optBoolean("ok", true)) {
                msg = speedObj.optString("message", "Speed hook unavailable");
            } else {
                msg = obj.optString("message", "Tweaks saved & applied live");
            }
            return new ActionResult(ok, stubbed, msg);
        } catch (Throwable t) {
            return new ActionResult(false, true, "Tweak hook unavailable");
        }
    }

    @Override
    public ActionResult applyNoFog(boolean enabled) {
        tweaks.noFog = enabled;
        saveState();
        if (!ModMenuNative.isLoaded()) {
            return new ActionResult(false, true, "Saved No Fog state (runtime offline)");
        }
        try {
            String rawFog = ModMenuNative.nativeSetNoFog(tweaks.noFog);
            JSONObject fogObj = new JSONObject(rawFog == null ? "{}" : rawFog);
            boolean ok = fogObj.optBoolean("ok", false);
            boolean stubbed = fogObj.optBoolean("stubbed", !ok);
            String msg = fogObj.optString("message", ok ? "No Fog updated" : "No Fog hook unavailable");
            return new ActionResult(ok, stubbed, msg);
        } catch (Throwable t) {
            return new ActionResult(false, true, "No Fog hook unavailable");
        }
    }

    @Override
    public LocksState currentLocks() {
        return locks.copy();
    }

    @Override
    public TweaksState currentTweaks() {
        return tweaks.copy();
    }

    @Override
    public String mapTeleportNote() {
        return mapNote;
    }

    @Override
    public boolean isHookVerified(String hookKey) {
        Boolean v = verifiedHooks.get(hookKey);
        return v != null && v;
    }

    @Override
    public void close() {
        if (assetStore != null) {
            assetStore.close("modmenu_closed");
            assetStore = null;
        }
    }
}
