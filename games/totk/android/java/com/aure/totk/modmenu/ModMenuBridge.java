package com.aure.totk.modmenu;

import android.graphics.Bitmap;
import java.util.List;
import java.util.Map;

/** Clean interface separating the floating MOD menu UI from runtime memory/offset hooks. */
public interface ModMenuBridge {

    enum Category {
        WEAPONS("weapons", "Weapons", false, 1, 20),
        BOWS("bows", "Bows", false, 1, 14),
        SHIELDS("shields", "Shields", false, 1, 20),
        ARROWS("arrows", "Arrows", true, 20, 1),
        MATERIALS("materials", "Materials", true, 5, 255),
        ZONAI("zonai", "Zonai", true, 5, 30);

        public final String key;
        public final String label;
        public final boolean stackable;
        public final int defaultAdd;
        public final int defaultSlotCap;

        Category(String key, String label, boolean stackable, int defaultAdd, int defaultSlotCap) {
            this.key = key;
            this.label = label;
            this.stackable = stackable;
            this.defaultAdd = defaultAdd;
            this.defaultSlotCap = defaultSlotCap;
        }
    }

    final class ItemEntry {
        public final Category category;
        public final String actorId;
        public final String name;
        public final String note;
        public final int defaultAdd;

        public ItemEntry(Category category, String actorId, String name, String note, int defaultAdd) {
            this.category = category;
            this.actorId = actorId;
            this.name = name;
            this.note = note;
            this.defaultAdd = defaultAdd;
        }
    }

    final class OwnedInfo {
        public final int slotsUsed;
        public final int slotCap;
        public final int totalCount;
        public final int bestDurability;
        public final boolean equipped;

        public OwnedInfo(int slotsUsed, int slotCap, int totalCount, int bestDurability, boolean equipped) {
            this.slotsUsed = slotsUsed;
            this.slotCap = slotCap;
            this.totalCount = totalCount;
            this.bestDurability = bestDurability;
            this.equipped = equipped;
        }
    }

    final class SnapshotState {
        public final String status;
        public final boolean ready;
        public final int rupees;
        public final int life;
        public final int maxLife;
        public final int breakLife;
        public final Map<Category, Integer> usedSlots;
        public final Map<Category, Integer> maxSlots;
        public final Map<String, OwnedInfo> ownedByActor;

        public SnapshotState(
                String status,
                boolean ready,
                int rupees,
                int life,
                int maxLife,
                int breakLife,
                Map<Category, Integer> usedSlots,
                Map<Category, Integer> maxSlots,
                Map<String, OwnedInfo> ownedByActor) {
            this.status = status;
            this.ready = ready;
            this.rupees = rupees;
            this.life = life;
            this.maxLife = maxLife;
            this.breakLife = breakLife;
            this.usedSlots = usedSlots;
            this.maxSlots = maxSlots;
            this.ownedByActor = ownedByActor;
        }
    }

    final class LocksState {
        public boolean healthLock;
        public boolean noGloomDamage;
        public boolean infiniteStamina;
        public boolean infiniteZonaiBattery;
        public boolean unbreakableWeapons;
        public boolean infiniteZonaiDurability;

        public LocksState copy() {
            LocksState s = new LocksState();
            s.healthLock = healthLock;
            s.noGloomDamage = noGloomDamage;
            s.infiniteStamina = infiniteStamina;
            s.infiniteZonaiBattery = infiniteZonaiBattery;
            s.unbreakableWeapons = unbreakableWeapons;
            s.infiniteZonaiDurability = infiniteZonaiDurability;
            return s;
        }
    }

    final class TweaksState {
        public int damageMultiplier = 1;
        public boolean swimSpeed2x;
        public boolean highJump;
        public boolean fastGlide;
        public boolean noFog = false;
        public int moveSpeedMult = 1;

        public TweaksState copy() {
            TweaksState s = new TweaksState();
            s.damageMultiplier = damageMultiplier;
            s.swimSpeed2x = swimSpeed2x;
            s.highJump = highJump;
            s.fastGlide = fastGlide;
            s.noFog = noFog;
            s.moveSpeedMult = moveSpeedMult;
            return s;
        }
    }

    final class ActionResult {
        public final boolean ok;
        public final boolean stubbed;
        public final String message;

        public ActionResult(boolean ok, boolean stubbed, String message) {
            this.ok = ok;
            this.stubbed = stubbed;
            this.message = message;
        }
    }

    SnapshotState refreshSnapshot();

    List<ItemEntry> itemsFor(Category category, boolean onlyOwned, SnapshotState snapshot);

    String resolveItemName(ItemEntry item);

    Bitmap itemIcon(String actorId);

    ActionResult addRupees(int delta, boolean setMax);

    ActionResult addItem(ItemEntry item, SnapshotState snapshot);

    ActionResult addItemCount(ItemEntry item, int count, SnapshotState snapshot);

    ActionResult grantPack(String packKey);

    default ActionResult queueBlueprint(String blueprintKey) {
        return new ActionResult(false, true, "Blueprint importer unavailable");
    }

    default ActionResult applyMapStamps(float[] xzPairs, int[] layers, int[] iconTypes, int mode) {
        return new ActionResult(false, true, "Map stamp writer unavailable");
    }

    ActionResult applyLocks(LocksState locks);

    ActionResult applyTweaks(TweaksState tweaks);

    default ActionResult applyNoFog(boolean enabled) {
        TweaksState t = currentTweaks();
        t.noFog = enabled;
        return applyTweaks(t);
    }

    LocksState currentLocks();

    TweaksState currentTweaks();

    String mapTeleportNote();

    boolean isHookVerified(String hookKey);

    void close();
}
