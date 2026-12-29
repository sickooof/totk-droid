package com.aure.totk.setup;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Progress-safe offline patcher for TotK 1.4.3 progress.sav files.
 * Writes directly to the save file on disk (while the game is closed) so PouchMgr loads every
 * change cleanly on startup and never overwrites it during gameplay saves.
 * Plain Java without Android imports so host unit tests verify it against real 1.4.3 saves. */
final class ProgressSavePatcher {
    private ProgressSavePatcher() { }

    static final int MAGIC_LE = 0x01020304;
    static final int VERSION_143 = 0x0049e946;
    static final int TABLE_START = 0x28;
    static final int MAX_RUPEES = 999999;
    static final int STR_ELEM_LEN = 64;
    static final int CAI_BLOB_SIZE = 6688;
    static final int CAI_WITH_CAM_SIZE = 6712;
    static final int DRAFT_COUNT = 30;
    static final int MAX_FAVORITES = 8;
    static final int HASH_CAI = 0xa56722b6;
    static final int HASH_IDX = 0xd27f8651;
    static final int HASH_FAV = 0x67f4b46b;
    static final int HASH_CPOS = 0xc5bf2815;
    static final int HASH_CAT = 0xef74dca7;
    static final String BACKUP_NAME = "progress.sav.bak";
    static final String PENDING_FILE = "pending_save_patch.txt";

    static final class Options {
        boolean armor;
        boolean materials;
        boolean zonai;
        boolean vehicleKit;
        boolean keyItems;
        boolean maxRupees;
        int minRupees;
        boolean map;
        boolean speedBlueprint;
        boolean hoverbikeBlueprint;
        boolean quadFlyerBlueprint;
        byte[] blueprint;
        List<byte[]> blueprints;

        boolean any() {
            return armor || materials || zonai || vehicleKit || keyItems || maxRupees || minRupees > 0
                    || map || speedBlueprint || hoverbikeBlueprint || quadFlyerBlueprint
                    || blueprint != null || (blueprints != null && !blueprints.isEmpty());
        }
    }

    static final class SlotInfo {
        final String name;
        final File progressFile;
        final File backupFile;
        final long lastModified;

        SlotInfo(String name, File progressFile, File backupFile, long lastModified) {
            this.name = name;
            this.progressFile = progressFile;
            this.backupFile = backupFile;
            this.lastModified = lastModified;
        }
    }

    static final class Result {
        final int armorAdded, armorOwned;
        final int materialsAdded, materialsRaised;
        final int zonaiAdded, zonaiRaised;
        final int keyAdded, keyRaised;
        final boolean rupeesSet;
        final int shrinesOpened, rootsOpened, boolsSet;
        final boolean blueprintAdded;
        final int partition;
        final boolean backupCreated;

        Result(int armorAdded, int armorOwned, int materialsAdded, int materialsRaised,
               int zonaiAdded, int zonaiRaised, int keyAdded, int keyRaised, boolean rupeesSet,
               int shrinesOpened, int rootsOpened, int boolsSet,
               int partition, boolean backupCreated) {
            this(armorAdded, armorOwned, materialsAdded, materialsRaised, zonaiAdded, zonaiRaised,
                    keyAdded, keyRaised, rupeesSet, shrinesOpened, rootsOpened, boolsSet, false,
                    partition, backupCreated);
        }

        Result(int armorAdded, int armorOwned, int materialsAdded, int materialsRaised,
               int zonaiAdded, int zonaiRaised, int keyAdded, int keyRaised, boolean rupeesSet,
               int shrinesOpened, int rootsOpened, int boolsSet, boolean blueprintAdded,
               int partition, boolean backupCreated) {
            this.armorAdded = armorAdded; this.armorOwned = armorOwned;
            this.materialsAdded = materialsAdded; this.materialsRaised = materialsRaised;
            this.zonaiAdded = zonaiAdded; this.zonaiRaised = zonaiRaised;
            this.keyAdded = keyAdded; this.keyRaised = keyRaised;
            this.rupeesSet = rupeesSet;
            this.shrinesOpened = shrinesOpened; this.rootsOpened = rootsOpened;
            this.boolsSet = boolsSet; this.blueprintAdded = blueprintAdded;
            this.partition = partition; this.backupCreated = backupCreated;
        }

        String summary() {
            List<String> parts = new ArrayList<>();
            if (armorAdded > 0 || armorOwned > 0) parts.add("Armor +" + armorAdded + " (" + armorOwned + " owned)");
            if (materialsAdded > 0 || materialsRaised > 0) parts.add("Mats +" + materialsAdded + "/" + materialsRaised);
            if (zonaiAdded > 0 || zonaiRaised > 0) parts.add("Zonai +" + zonaiAdded + "/" + zonaiRaised);
            if (keyAdded > 0 || keyRaised > 0) parts.add("Keys +" + keyAdded + "/" + keyRaised);
            if (rupeesSet) parts.add("Rupees updated");
            if (shrinesOpened > 0 || rootsOpened > 0 || boolsSet > 0) {
                parts.add("Map +" + shrinesOpened + "S/+" + rootsOpened + "L/+" + boolsSet + "F");
            }
            if (blueprintAdded) parts.add("Autobuild blueprint added");
            if (parts.isEmpty()) parts.add("Already up to date");
            return String.join(" · ", parts) + (backupCreated ? " (backup saved)" : "");
        }
    }

    static File backupFor(File progressFile) {
        if (progressFile == null) return null;
        File slotDir = progressFile.getParentFile();
        File saveRoot = slotDir == null ? null : slotDir.getParentFile();
        File savesBase = saveRoot == null ? null : saveRoot.getParentFile();
        if (slotDir == null || saveRoot == null || savesBase == null) {
            return new File(progressFile.getParentFile(), BACKUP_NAME);
        }
        File dir = new File(savesBase, "patch-backups");
        return new File(dir, saveRoot.getName() + "_" + slotDir.getName() + "_" + BACKUP_NAME);
    }

    static List<SlotInfo> listSlots(File saveRoot) {
        List<SlotInfo> out = new ArrayList<>();
        if (saveRoot == null || !saveRoot.isDirectory()) return out;
        File[] children = saveRoot.listFiles();
        if (children == null) return out;
        for (File dir : children) {
            if (!dir.isDirectory()) continue;
            String name = dir.getName();
            if (!name.matches("slot_\\d\\d")) continue;
            File p = new File(dir, "progress.sav");
            if (!p.isFile() || p.length() < 0x40) continue;
            out.add(new SlotInfo(name, p, backupFor(p), p.lastModified()));
        }
        out.sort(Comparator.comparingLong((SlotInfo s) -> s.lastModified).reversed().thenComparing(s -> s.name));
        return out;
    }

    static int murmur3(String s) {
        byte[] p = s.getBytes(StandardCharsets.UTF_8);
        int n = p.length;
        int h = 0;
        final int c1 = 0xcc9e2d51;
        final int c2 = 0x1b873593;
        int i = 0;
        while (i + 4 <= n) {
            int k = (p[i] & 0xff)
                    | ((p[i + 1] & 0xff) << 8)
                    | ((p[i + 2] & 0xff) << 16)
                    | ((p[i + 3] & 0xff) << 24);
            k *= c1;
            k = Integer.rotateLeft(k, 15);
            k *= c2;
            h ^= k;
            h = Integer.rotateLeft(h, 13);
            h = h * 5 + 0xe6546b64;
            i += 4;
        }
        int k = 0;
        int rem = n & 3;
        if (rem == 3) k ^= (p[i + 2] & 0xff) << 16;
        if (rem >= 2) k ^= (p[i + 1] & 0xff) << 8;
        if (rem >= 1) {
            k ^= (p[i] & 0xff);
            k *= c1;
            k = Integer.rotateLeft(k, 15);
            k *= c2;
            h ^= k;
        }
        h ^= n;
        h ^= (h >>> 16);
        h *= 0x85ebca6b;
        h ^= (h >>> 13);
        h *= 0xc2b2ae35;
        h ^= (h >>> 16);
        return h;
    }

    private static int readI32(byte[] buf, int off) {
        return (buf[off] & 0xff)
                | ((buf[off + 1] & 0xff) << 8)
                | ((buf[off + 2] & 0xff) << 16)
                | ((buf[off + 3] & 0xff) << 24);
    }

    private static void writeI32(byte[] buf, int off, int v) {
        buf[off] = (byte) (v & 0xff);
        buf[off + 1] = (byte) ((v >>> 8) & 0xff);
        buf[off + 2] = (byte) ((v >>> 16) & 0xff);
        buf[off + 3] = (byte) ((v >>> 24) & 0xff);
    }

    private static String readStr64(byte[] buf, int off) {
        int end = off;
        int limit = off + STR_ELEM_LEN;
        while (end < limit && buf[end] != 0) end++;
        return new String(buf, off, end - off, StandardCharsets.UTF_8);
    }

    private static void writeStr64(byte[] buf, int off, String s) {
        byte[] bytes = s.getBytes(StandardCharsets.UTF_8);
        if (bytes.length >= STR_ELEM_LEN) throw new IllegalArgumentException("actor name too long: " + s);
        Arrays.fill(buf, off, off + STR_ELEM_LEN, (byte) 0);
        System.arraycopy(bytes, 0, buf, off, bytes.length);
    }

    static Map<Integer, Integer> parseTable(byte[] buf) throws IOException {
        if (buf.length < 0x40) throw new IOException("progress.sav is too small");
        int magic = readI32(buf, 0);
        if (magic != MAGIC_LE) throw new IOException("invalid progress.sav magic: 0x" + Integer.toHexString(magic));
        int version = readI32(buf, 4);
        if (version != VERSION_143) {
            throw new IOException("unsupported save version 0x" + Integer.toHexString(version) + " (expected TotK 1.4.3)");
        }
        int tableEnd = readI32(buf, 8);
        if (tableEnd <= TABLE_START || tableEnd > buf.length || ((tableEnd - TABLE_START) & 7) != 0) {
            throw new IOException("invalid progress.sav hash table bounds: 0x" + Integer.toHexString(tableEnd));
        }
        Map<Integer, Integer> tbl = new HashMap<>((tableEnd - TABLE_START) / 6 + 16);
        for (int off = TABLE_START; off < tableEnd; off += 8) {
            int hash = readI32(buf, off);
            if (hash != 0) tbl.put(hash, off + 4);
        }
        return tbl;
    }

    private static int arrayOffset(byte[] buf, Map<Integer, Integer> tbl, String flag, int minCount, int elemBytes) throws IOException {
        Integer valOff = tbl.get(murmur3(flag));
        if (valOff == null) throw new IOException("missing save flag: " + flag);
        int ptr = readI32(buf, valOff);
        if (ptr < 0x40 || ptr + 4 > buf.length) throw new IOException("invalid array offset for " + flag);
        int count = readI32(buf, ptr);
        if (count < minCount || (long) ptr + 4L + (long) count * elemBytes > buf.length) {
            throw new IOException("invalid array bounds for " + flag + " (count=" + count + ")");
        }
        return ptr;
    }

    private static int choosePartition(byte[] buf, int nameArrOff, int slots) {
        int p0 = 0, p1 = 0;
        for (int i = 0; i < slots; i++) {
            String s0 = readStr64(buf, nameArrOff + 4 + i * STR_ELEM_LEN);
            if (!s0.isEmpty() && !"None".equals(s0)) p0++;
            String s1 = readStr64(buf, nameArrOff + 4 + (slots + i) * STR_ELEM_LEN);
            if (!s1.isEmpty() && !"None".equals(s1)) p1++;
        }
        return p1 > p0 ? 1 : 0;
    }

    private static boolean setBool(byte[] buf, Map<Integer, Integer> tbl, int hash) {
        Integer valOff = tbl.get(hash);
        if (valOff == null) return false;
        int cur = readI32(buf, valOff);
        if ((cur & 1) != 0) return false;
        writeI32(buf, valOff, cur | 1);
        return true;
    }

    private static void setIsGet(byte[] buf, Map<Integer, Integer> tbl, String actor) {
        setBool(buf, tbl, murmur3("IsGet." + actor));
    }

    private static int maxStackFor(String actor) {
        if ("Item_Ore_M".equals(actor) || "Item_Ore_L".equals(actor) || "Energy_Material_01".equals(actor)) {
            return 999999;
        }
        return 999;
    }

    static Result patchBytes(byte[] buf, Options opts) throws IOException {
        Map<Integer, Integer> tbl = parseTable(buf);
        int armorAdded = 0, armorOwned = 0;
        int matAdded = 0, matRaised = 0;
        int zonaiAdded = 0, zonaiRaised = 0;
        int keyAdded = 0, keyRaised = 0;
        boolean rupeesSet = false;
        int shrinesOpened = 0, rootsOpened = 0, boolsSet = 0;
        int activePart = 0;

        if (opts.armor) {
            final int slots = 150;
            int nameOff = arrayOffset(buf, tbl, "Pouch.Armor.Content.Name", slots * 2, STR_ELEM_LEN);
            int colorOff = -1;
            try {
                colorOff = arrayOffset(buf, tbl, "Pouch.Armor.Content.ColorVariation", slots * 2, 4);
            } catch (IOException ignored) { }
            int part = choosePartition(buf, nameOff, slots);
            activePart = part;
            int base = part * slots;
            String[] existing = new String[slots];
            int[] freeSlots = new int[slots];
            int freeN = 0;
            for (int i = 0; i < slots; i++) {
                String cur = readStr64(buf, nameOff + 4 + (base + i) * STR_ELEM_LEN);
                existing[i] = cur;
                if (cur.isEmpty() || "None".equals(cur)) freeSlots[freeN++] = i;
            }
            int fi = 0;
            for (String actor : ProgressSaveData.ARMOR) {
                boolean found = false;
                for (int i = 0; i < slots; i++) {
                    if (actor.equals(existing[i])) { found = true; break; }
                }
                if (found) {
                    setIsGet(buf, tbl, actor);
                    armorOwned++;
                    continue;
                }
                if (fi >= freeN) continue;
                int slot = freeSlots[fi++];
                writeStr64(buf, nameOff + 4 + (base + slot) * STR_ELEM_LEN, actor);
                if (colorOff >= 0) writeI32(buf, colorOff + 4 + (base + slot) * 4, ProgressSaveData.ARMOR_DEFAULT_COLOR);
                existing[slot] = actor;
                setIsGet(buf, tbl, actor);
                armorAdded++;
            }
        }

        if (opts.materials) {
            int[] r = patchStack(buf, tbl, "Material", ProgressSaveData.MATERIALS, 255);
            matAdded = r[0]; matRaised = r[1]; activePart = r[2];
        }
        if (opts.zonai) {
            int[] r = patchStack(buf, tbl, "SpecialParts", ProgressSaveData.ZONAI, 30);
            zonaiAdded = r[0]; zonaiRaised = r[1]; activePart = r[2];
        }
        if (opts.vehicleKit) {
            int[] r = patchStack(buf, tbl, "SpecialParts", ProgressSaveData.VEHICLE_KIT, 30);
            zonaiAdded += r[0]; zonaiRaised += r[1]; activePart = r[2];
        }
        if (opts.keyItems) {
            int[] r = patchStack(buf, tbl, "KeyItem", ProgressSaveData.KEY_ITEMS, 100);
            keyAdded = r[0]; keyRaised = r[1]; activePart = r[2];
        }
        if (opts.maxRupees || opts.minRupees > 0) {
            Integer valOff = tbl.get(murmur3("PlayerStatus.CurrentRupee"));
            if (valOff != null) {
                int target = opts.maxRupees ? MAX_RUPEES : Math.min(MAX_RUPEES, opts.minRupees);
                if (opts.maxRupees || readI32(buf, valOff) < target) {
                    writeI32(buf, valOff, target);
                    rupeesSet = true;
                }
            }
        }
        if (opts.map) {
            for (int hash : ProgressSaveData.MAP_SHRINE_ENUMS) {
                Integer valOff = tbl.get(hash);
                if (valOff == null) continue;
                int cur = readI32(buf, valOff);
                if (cur == ProgressSaveData.ENUM_HIDDEN || cur == ProgressSaveData.ENUM_APPEAR) {
                    writeI32(buf, valOff, ProgressSaveData.ENUM_OPEN);
                    shrinesOpened++;
                }
            }
            for (int hash : ProgressSaveData.MAP_LIGHTROOT_ENUMS) {
                Integer valOff = tbl.get(hash);
                if (valOff == null) continue;
                int cur = readI32(buf, valOff);
                if (cur != ProgressSaveData.ENUM_OPEN) {
                    writeI32(buf, valOff, ProgressSaveData.ENUM_OPEN);
                    rootsOpened++;
                }
            }
            for (int hash : ProgressSaveData.MAP_BOOLS) {
                if (setBool(buf, tbl, hash)) boolsSet++;
            }
        }

        boolean blueprintAdded = false;
        if (opts.blueprint != null) {
            blueprintAdded = patchBlueprint(buf, opts.blueprint);
        }
        if (opts.blueprints != null) {
            for (byte[] bp : opts.blueprints) {
                if (bp != null && patchBlueprint(buf, bp)) blueprintAdded = true;
            }
        }

        return new Result(armorAdded, armorOwned, matAdded, matRaised, zonaiAdded, zonaiRaised,
                keyAdded, keyRaised, rupeesSet, shrinesOpened, rootsOpened, boolsSet, blueprintAdded,
                activePart, false);
    }

    private static boolean isInlineSection(int secId) {
        return secId == 0 || secId == 2 || secId == 4 || secId == 6 || secId == 20;
    }

    static boolean validateCai(byte[] cai) {
        if (cai == null || (cai.length != CAI_BLOB_SIZE && cai.length != CAI_WITH_CAM_SIZE)) return false;
        if (cai[0] != 'C' || cai[1] != 'm' || cai[2] != 'b' || cai[3] != 'A' || cai[4] != 'c' || cai[5] != 't') {
            return false;
        }
        int ver = cai[8] & 0xff;
        int cnt = cai[9] & 0xff;
        int cntM1 = cai[10] & 0xff;
        if (ver != 2 || cnt < 1 || cnt > 21 || cntM1 != cnt - 1) return false;
        for (int i = 0; i < cnt; i++) {
            int off = 0x0c + i * 280;
            for (int f = 0; f < 38; f++) {
                float val = Float.intBitsToFloat(readI32(cai, off + f * 4));
                if (!Float.isFinite(val)) return false;
            }
            int nameOff = off + 152;
            int nul = -1;
            for (int j = 0; j < 128; j++) {
                int c = cai[nameOff + j] & 0xff;
                if (c == 0) { nul = j; break; }
                if (c < 0x20 || c > 0x7e) return false;
            }
            if (nul <= 0) return false;
        }
        for (int f = 0; f < 6; f++) {
            if (!Float.isFinite(Float.intBitsToFloat(readI32(cai, 0x1800 + f * 4)))) return false;
        }
        if (cai.length == CAI_WITH_CAM_SIZE) {
            for (int f = 0; f < 6; f++) {
                if (!Float.isFinite(Float.intBitsToFloat(readI32(cai, CAI_BLOB_SIZE + f * 4)))) return false;
            }
        }
        return true;
    }

    static boolean patchBlueprint(byte[] buf, byte[] cai) throws IOException {
        if (!validateCai(cai)) throw new IOException("invalid .cai Autobuild blueprint");
        int tableEnd = readI32(buf, 8);
        if (tableEnd <= TABLE_START || tableEnd > buf.length || ((tableEnd - TABLE_START) & 7) != 0) {
            throw new IOException("invalid progress.sav hash table bounds");
        }
        int sec = 0;
        int caiOff = -1, idxOff = -1, favOff = -1, cposOff = -1, catOff = -1;
        int caiSec = -1, idxSec = -1, favSec = -1, cposSec = -1, catSec = -1;
        for (int off = TABLE_START; off < tableEnd; off += 8) {
            int h = readI32(buf, off);
            int v = readI32(buf, off + 4);
            if (h == 0) { sec = v; continue; }
            if (h == HASH_CAI) { caiOff = v; caiSec = sec; }
            else if (h == HASH_IDX) { idxOff = v; idxSec = sec; }
            else if (h == HASH_FAV) { favOff = v; favSec = sec; }
            else if (h == HASH_CPOS) { cposOff = v; cposSec = sec; }
            else if (h == HASH_CAT) { catOff = v; catSec = sec; }
        }
        if (caiOff < tableEnd || idxOff < tableEnd || favOff < tableEnd || cposOff < tableEnd || catOff < tableEnd) {
            throw new IOException("missing AutoBuilder.Draft.Content arrays in progress.sav");
        }
        if (caiSec != 19 || idxSec != 3 || favSec != 1 || cposSec != 11 || catSec != 11) {
            throw new IOException("unexpected AutoBuilder section layout in progress.sav");
        }
        if (readI32(buf, caiOff) != DRAFT_COUNT || readI32(buf, idxOff) != DRAFT_COUNT
                || readI32(buf, favOff) != DRAFT_COUNT || readI32(buf, cposOff) != DRAFT_COUNT
                || readI32(buf, catOff) != DRAFT_COUNT) {
            throw new IOException("unexpected AutoBuilder array count (expected 30)");
        }

        int[] szOff = new int[DRAFT_COUNT];
        int[] sz = new int[DRAFT_COUNT];
        int[] dataOff = new int[DRAFT_COUNT];
        int p = caiOff + 4;
        for (int i = 0; i < DRAFT_COUNT; i++) {
            if (p + 4 > buf.length) throw new IOException("truncated CombinedActorInfo entry " + i);
            int len = readI32(buf, p);
            if (len < 0 || (long) p + 4L + len > buf.length) {
                throw new IOException("invalid CombinedActorInfo entry size " + len);
            }
            szOff[i] = p;
            sz[i] = len;
            dataOff[i] = p + 4;
            if (len == CAI_BLOB_SIZE) {
                boolean same = true;
                for (int b = 0; b < CAI_BLOB_SIZE; b++) {
                    if (buf[p + 4 + b] != cai[b]) { same = false; break; }
                }
                if (same) return false;
            }
            p += 4 + len;
        }
        int oldEnd = p;

        int[] idx = new int[DRAFT_COUNT];
        for (int i = 0; i < DRAFT_COUNT; i++) idx[i] = readI32(buf, idxOff + 4 + i * 4);
        int favBits = readI32(buf, favOff + 4);

        int slot = -1;
        for (int i = 0; i < DRAFT_COUNT; i++) {
            if (sz[i] == 0) { slot = i; break; }
        }
        if (slot < 0) {
            int oldestAge = -1;
            for (int i = 0; i < DRAFT_COUNT; i++) {
                if (((favBits >>> i) & 1) != 0) continue;
                if (idx[i] > oldestAge) { oldestAge = idx[i]; slot = i; }
            }
        }
        if (slot < 0) throw new IOException("no free or non-favorite Autobuild slot");

        int delta = CAI_BLOB_SIZE - sz[slot];
        int tailStart = dataOff[slot] + sz[slot];
        if (delta > 0) {
            if ((long) oldEnd + delta > buf.length) throw new IOException("insufficient progress.sav space for blueprint");
            for (int i = buf.length - delta; i < buf.length; i++) {
                if (buf[i] != 0) throw new IOException("progress.sav tail is not empty; refusing to shift");
            }
            System.arraycopy(buf, tailStart, buf, tailStart + delta, buf.length - tailStart - delta);
        } else if (delta < 0) {
            System.arraycopy(buf, tailStart, buf, tailStart + delta, buf.length - tailStart);
            Arrays.fill(buf, buf.length + delta, buf.length, (byte) 0);
        }
        if (delta != 0) {
            sec = 0;
            for (int off = TABLE_START; off < tableEnd; off += 8) {
                int h = readI32(buf, off);
                int v = readI32(buf, off + 4);
                if (h == 0) { sec = v; continue; }
                if (isInlineSection(sec)) continue;
                long uv = Integer.toUnsignedLong(v);
                if (uv >= oldEnd && uv < buf.length) {
                    int nv = (int) (uv + delta);
                    writeI32(buf, off + 4, nv);
                    if (h == HASH_IDX) idxOff = nv;
                    else if (h == HASH_FAV) favOff = nv;
                    else if (h == HASH_CPOS) cposOff = nv;
                    else if (h == HASH_CAT) catOff = nv;
                }
            }
        }

        writeI32(buf, szOff[slot], CAI_BLOB_SIZE);
        System.arraycopy(cai, 0, buf, dataOff[slot], CAI_BLOB_SIZE);

        int oldAge = idx[slot];
        for (int i = 0; i < DRAFT_COUNT; i++) {
            if (i == slot || idx[i] < 0) continue;
            if (oldAge < 0) {
                if (idx[i] < DRAFT_COUNT - 1) idx[i]++;
            } else if (idx[i] < oldAge) {
                idx[i]++;
            }
        }
        idx[slot] = 0;
        for (int i = 0; i < DRAFT_COUNT; i++) writeI32(buf, idxOff + 4 + i * 4, idx[i]);

        if (Integer.bitCount(favBits) < MAX_FAVORITES) {
            favBits |= (1 << slot);
            writeI32(buf, favOff + 4, favBits);
        }
        if (cai.length == CAI_WITH_CAM_SIZE) {
            System.arraycopy(cai, CAI_BLOB_SIZE, buf, cposOff + 4 + slot * 12, 12);
            System.arraycopy(cai, CAI_BLOB_SIZE + 12, buf, catOff + 4 + slot * 12, 12);
        }
        return true;
    }

    private static void clearDraftIcons(File saveRoot) {
        if (saveRoot == null) return;
        File saveBase = saveRoot.getParentFile();
        File profileDir = saveBase == null ? null : saveBase.getParentFile();
        if (profileDir == null) return;
        File cacheDir = new File(profileDir, "cache");
        File[] children = cacheDir.listFiles();
        if (children == null) return;
        for (File sub : children) {
            File iconDir = new File(sub, "icon");
            File[] icons = iconDir.listFiles();
            if (icons == null) continue;
            for (File icon : icons) {
                String n = icon.getName();
                if (n.startsWith("Draft_") && n.endsWith(".png")) icon.delete();
            }
        }
    }

    private static int[] patchStack(byte[] buf, Map<Integer, Integer> tbl, String cat,
                                    ProgressSaveData.Item[] items, int slots) throws IOException {
        int nameOff = arrayOffset(buf, tbl, "Pouch." + cat + ".Content.Name", slots * 2, STR_ELEM_LEN);
        int stockOff = arrayOffset(buf, tbl, "Pouch." + cat + ".Content.StockNum", slots * 2, 4);
        int part = choosePartition(buf, nameOff, slots);
        int base = part * slots;
        String[] existing = new String[slots];
        int[] freeSlots = new int[slots];
        int freeN = 0;
        for (int i = 0; i < slots; i++) {
            String cur = readStr64(buf, nameOff + 4 + (base + i) * STR_ELEM_LEN);
            existing[i] = cur;
            if (cur.isEmpty() || "None".equals(cur)) freeSlots[freeN++] = i;
        }
        int added = 0, raised = 0, fi = 0;
        for (ProgressSaveData.Item item : items) {
            int maxStack = maxStackFor(item.actor);
            int target = Math.max(1, Math.min(maxStack, item.target));
            int found = -1;
            for (int i = 0; i < slots; i++) {
                if (item.actor.equals(existing[i])) { found = i; break; }
            }
            if (found >= 0) {
                int sOff = stockOff + 4 + (base + found) * 4;
                if (readI32(buf, sOff) < target) {
                    writeI32(buf, sOff, target);
                    raised++;
                }
                setIsGet(buf, tbl, item.actor);
                continue;
            }
            if (fi >= freeN) continue;
            int slot = freeSlots[fi++];
            writeStr64(buf, nameOff + 4 + (base + slot) * STR_ELEM_LEN, item.actor);
            writeI32(buf, stockOff + 4 + (base + slot) * 4, target);
            existing[slot] = item.actor;
            setIsGet(buf, tbl, item.actor);
            added++;
        }
        return new int[]{added, raised, part};
    }

    static Result apply(File progressFile, Options opts) throws IOException {
        if (progressFile == null || !progressFile.isFile()) throw new IOException("progress.sav not found");
        byte[] orig = Files.readAllBytes(progressFile.toPath());
        File backup = backupFor(progressFile);
        boolean backupCreated = false;
        if (backup != null && !backup.exists()) {
            File dir = backup.getParentFile();
            if (dir != null && !dir.isDirectory() && !dir.mkdirs()) {
                throw new IOException("cannot create backup directory: " + dir);
            }
            writeAtomic(backup, orig);
            backupCreated = true;
        }
        Result r = patchBytes(orig, opts);
        writeAtomic(progressFile, orig);
        return new Result(r.armorAdded, r.armorOwned, r.materialsAdded, r.materialsRaised,
                r.zonaiAdded, r.zonaiRaised, r.keyAdded, r.keyRaised, r.rupeesSet,
                r.shrinesOpened, r.rootsOpened, r.boolsSet, r.blueprintAdded,
                r.partition, backupCreated);
    }

    static File pendingFile(File filesDir) {
        return filesDir == null ? null : new File(filesDir, PENDING_FILE);
    }

    static Options readPending(File filesDir) throws IOException {
        File f = pendingFile(filesDir);
        if (f == null || !f.isFile()) return null;
        String text = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        Options opts = new Options();
        for (String line : text.split("\\r?\\n")) {
            int eq = line.indexOf('=');
            if (eq <= 0) continue;
            String k = line.substring(0, eq).trim();
            String v = line.substring(eq + 1).trim();
            int iv;
            try { iv = Integer.parseInt(v); } catch (NumberFormatException ignored) { continue; }
            if (iv <= 0) continue;
            switch (k) {
                case "armor": opts.armor = true; break;
                case "materials": opts.materials = true; break;
                case "zonai": opts.zonai = true; break;
                case "vehicle_kit": opts.vehicleKit = true; break;
                case "keyitems": opts.keyItems = true; break;
                case "max_rupees": opts.maxRupees = true; break;
                case "min_rupees": opts.minRupees = Math.max(opts.minRupees, Math.min(MAX_RUPEES, iv)); break;
                case "map": opts.map = true; break;
                case "speed_blueprint": opts.speedBlueprint = true; break;
                case "hoverbike_blueprint": opts.hoverbikeBlueprint = true; break;
                case "quad_flyer_blueprint": opts.quadFlyerBlueprint = true; break;
                default: break;
            }
        }
        return opts.any() ? opts : null;
    }

    static void queuePending(File filesDir, String key, int value) throws IOException {
        File f = pendingFile(filesDir);
        if (f == null || key == null || key.isEmpty() || value <= 0) return;
        Map<String, Integer> map = new HashMap<>();
        if (f.isFile()) {
            String text = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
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
        writeAtomic(f, sb.toString().getBytes(StandardCharsets.UTF_8));
    }

    static String applyPending(File filesDir, File saveRoot) throws IOException {
        return applyPending(filesDir, saveRoot, null, null, null);
    }

    static String applyPending(File filesDir, File saveRoot, byte[] speedBlueprint) throws IOException {
        return applyPending(filesDir, saveRoot, speedBlueprint, null, null);
    }

    /** Automatically applies any queued mod-menu save patches to the newest 1.4.3 progress.sav slot
     *  while the game is closed, then clears the queue so future in-game spending is never undone. */
    static String applyPending(File filesDir, File saveRoot, byte[] speedBlueprint,
                               byte[] hoverbikeBlueprint, byte[] quadFlyerBlueprint) throws IOException {
        Options opts = readPending(filesDir);
        if (opts == null) return null;
        List<byte[]> bps = new ArrayList<>();
        if (opts.hoverbikeBlueprint && hoverbikeBlueprint != null) bps.add(hoverbikeBlueprint);
        if (opts.quadFlyerBlueprint && quadFlyerBlueprint != null) bps.add(quadFlyerBlueprint);
        if (opts.speedBlueprint && speedBlueprint != null) bps.add(speedBlueprint);
        if (!bps.isEmpty()) opts.blueprints = bps;
        boolean hasNonBlueprint = opts.armor || opts.materials || opts.zonai || opts.vehicleKit
                || opts.keyItems || opts.maxRupees || opts.minRupees > 0 || opts.map;
        if (bps.isEmpty() && !hasNonBlueprint) {
            return null;
        }
        List<SlotInfo> slots = listSlots(saveRoot);
        if (slots.isEmpty()) return null;
        SlotInfo newest = slots.get(0);
        Result r = apply(newest.progressFile, opts);
        if (r.blueprintAdded) clearDraftIcons(saveRoot);
        File f = pendingFile(filesDir);
        if (f != null && f.exists()) f.delete();
        return "Auto-patched " + newest.name + ": " + r.summary();
    }

    static boolean restoreBackup(File progressFile) throws IOException {
        if (progressFile == null) return false;
        File backup = backupFor(progressFile);
        if (backup == null || !backup.isFile()) return false;
        byte[] data = Files.readAllBytes(backup.toPath());
        parseTable(data);
        writeAtomic(progressFile, data);
        return true;
    }

    static void writeAtomic(File target, byte[] data) throws IOException {
        File temp = new File(target.getParentFile(), target.getName() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(temp)) {
            out.write(data);
            out.getFD().sync();
        } catch (IOException failed) {
            temp.delete();
            throw failed;
        }
        try {
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException failed) {
            temp.delete();
            throw failed;
        }
    }
}
