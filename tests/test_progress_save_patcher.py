"""Host unit tests for ProgressSavePatcher.java against a synthetic TotK 1.4.3 progress.sav layout."""
from pathlib import Path
import shutil
import struct
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]
SETUP = ROOT / 'games/totk/android/java/com/aure/totk/setup'


def murmur3(s: str) -> int:
    data = s.encode('utf-8')
    length = len(data)
    h1 = 0
    c1, c2 = 0xcc9e2d51, 0x1b873593
    for i in range(length // 4):
        k1 = struct.unpack_from('<I', data, i * 4)[0]
        k1 = (k1 * c1) & 0xffffffff
        k1 = ((k1 << 15) | (k1 >> 17)) & 0xffffffff
        k1 = (k1 * c2) & 0xffffffff
        h1 ^= k1
        h1 = ((h1 << 13) | (h1 >> 19)) & 0xffffffff
        h1 = (h1 * 5 + 0xe6546b64) & 0xffffffff
    tail = data[(length // 4) * 4:]
    k1 = 0
    if len(tail) == 3:
        k1 ^= tail[2] << 16
    if len(tail) >= 2:
        k1 ^= tail[1] << 8
    if len(tail) >= 1:
        k1 ^= tail[0]
        k1 = (k1 * c1) & 0xffffffff
        k1 = ((k1 << 15) | (k1 >> 17)) & 0xffffffff
        k1 = (k1 * c2) & 0xffffffff
        h1 ^= k1
    h1 ^= length
    h1 ^= h1 >> 16
    h1 = (h1 * 0x85ebca6b) & 0xffffffff
    h1 ^= h1 >> 13
    h1 = (h1 * 0xc2b2ae35) & 0xffffffff
    h1 ^= h1 >> 16
    return h1


def build_synthetic_save() -> bytes:
    """Minimal valid 1.4.3 progress.sav with armor/material/zonai/key arrays, rupees, 2 shrines, 2 lightroots, 2 bools."""
    arrays = [
        ('Pouch.Armor.Content.Name', 300, 64, {0: b'Armor_064_Head'}),
        ('Pouch.Armor.Content.ColorVariation', 300, 4, {0: struct.pack('<I', 0xb6eede09)}),
        ('Pouch.Material.Content.Name', 510, 64, {0: b'Item_Fruit_A'}),
        ('Pouch.Material.Content.StockNum', 510, 4, {0: struct.pack('<i', 5)}),
        ('Pouch.SpecialParts.Content.Name', 60, 64, {}),
        ('Pouch.SpecialParts.Content.StockNum', 60, 4, {}),
        ('Pouch.KeyItem.Content.Name', 200, 64, {}),
        ('Pouch.KeyItem.Content.StockNum', 200, 4, {}),
    ]
    inline = [
        (murmur3('PlayerStatus.CurrentRupee'), 120),
        (murmur3('IsGet.Armor_064_Head'), 0),
        (murmur3('IsGet.Item_Fruit_A'), 0),
        (murmur3('PlayerStatus.MaxLife'), 20),  # sentinel: must remain untouched
        (0x00c44710, 0x7698141c),               # shrine 0: Appear -> Open
        (0x00e03162, 0x62965740),               # shrine 1: Clear -> preserved!
        (0x006e7a5a, 0x8a88c430),               # lightroot 0: Close -> Open
        (0x043414d5, 0x1818ec02),               # lightroot 1: Open -> stays Open
        (0x006a3402, 0),                        # map bool 0
    ]
    total_pairs = len(arrays) + len(inline)
    table_end = 0x28 + total_pairs * 8
    body = bytearray()
    entries = []
    for name, count, elem_bytes, init in arrays:
        off = table_end + len(body)
        body += struct.pack('<I', count)
        chunk = bytearray(count * elem_bytes)
        for idx, raw in init.items():
            chunk[idx * elem_bytes: idx * elem_bytes + len(raw)] = raw
        body += chunk
        entries.append((murmur3(name), off))
    entries.extend(inline)
    hdr = bytearray(0x28)
    struct.pack_into('<III', hdr, 0, 0x01020304, 0x0049e946, table_end)
    tbl = b''.join(struct.pack('<II', h, v) for h, v in entries)
    return bytes(hdr) + tbl + bytes(body)


class ProgressSavePatcherTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        javac, java = shutil.which('javac'), shutil.which('java')
        if not javac or not java:
            raise unittest.SkipTest('javac/java not found')
        cls.java = java
        cls.temp = tempfile.TemporaryDirectory(prefix='totk-savepatch-')
        cls.classes = Path(cls.temp.name)
        probe = cls.classes / 'SavePatchProbe.java'
        probe.write_text('''package com.aure.totk.setup;
import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;
public final class SavePatchProbe {
    public static void main(String[] args) throws Exception {
        File sav = new File(args[0]);
        byte[] orig = Files.readAllBytes(sav.toPath());
        ProgressSavePatcher.Options all = new ProgressSavePatcher.Options();
        all.armor = all.materials = all.zonai = all.vehicleKit = all.keyItems = all.maxRupees = all.map = true;
        ProgressSavePatcher.Result r1 = ProgressSavePatcher.apply(sav, all);
        File bak = ProgressSavePatcher.backupFor(sav);
        if (!bak.isFile()) throw new AssertionError("backup missing");
        if (bak.getParentFile().equals(sav.getParentFile())) throw new AssertionError("backup must sit outside saveRoot");
        ProgressSavePatcher.Result r2 = ProgressSavePatcher.apply(sav, all);
        System.out.println("R1=" + r1.armorAdded + "," + r1.armorOwned + "," + r1.materialsAdded + "," + r1.materialsRaised + "," + r1.zonaiAdded + "," + r1.keyAdded + "," + r1.shrinesOpened + "," + r1.rootsOpened + "," + r1.boolsSet + "," + r1.rupeesSet + "," + r1.backupCreated);
        System.out.println("R2=" + r2.armorAdded + "," + r2.armorOwned + "," + r2.materialsAdded + "," + r2.materialsRaised + "," + r2.zonaiAdded + "," + r2.keyAdded + "," + r2.shrinesOpened + "," + r2.rootsOpened + "," + r2.boolsSet + "," + r2.rupeesSet + "," + r2.backupCreated);
        byte[] patched = Files.readAllBytes(sav.toPath());
        if (!ProgressSavePatcher.restoreBackup(sav)) throw new AssertionError("restore failed");
        byte[] restored = Files.readAllBytes(sav.toPath());
        if (!Arrays.equals(orig, restored)) throw new AssertionError("restore mismatch");
        File filesDir = sav.getParentFile().getParentFile().getParentFile().getParentFile();
        File saveRoot = sav.getParentFile().getParentFile();
        ProgressSavePatcher.queuePending(filesDir, "vehicle_kit", 1);
        ProgressSavePatcher.queuePending(filesDir, "min_rupees", 5500);
        String msg = ProgressSavePatcher.applyPending(filesDir, saveRoot);
        if (msg == null || !msg.contains("Auto-patched slot_00")) throw new AssertionError("bad auto-patch msg: " + msg);
        if (ProgressSavePatcher.pendingFile(filesDir).exists()) throw new AssertionError("pending file not cleared");
        System.out.println("AUTO_OK=true");
        System.out.println("EXACT_RESTORE=" + !Arrays.equals(orig, patched));
    }
}
''')
        subprocess.run([javac, '--release', '17', '-encoding', 'UTF-8', '-d', str(cls.classes),
                        str(SETUP / 'ProgressSaveData.java'), str(SETUP / 'ProgressSavePatcher.java'), str(probe)],
                       check=True, capture_output=True, text=True)

    @classmethod
    def tearDownClass(cls):
        cls.temp.cleanup()

    def test_patch_idempotency_preserves_progress_and_restores_exact_bytes(self):
        with tempfile.TemporaryDirectory() as td:
            slot = Path(td) / 'save' / '0123456789abcdef0123456789abcdef' / 'slot_00'
            slot.mkdir(parents=True)
            sav = slot / 'progress.sav'
            sav.write_bytes(build_synthetic_save())
            out = subprocess.run([self.java, '-cp', str(self.classes), 'com.aure.totk.setup.SavePatchProbe', str(sav)],
                                 check=True, capture_output=True, text=True).stdout.splitlines()
            self.assertEqual(out, [
                'R1=75,1,250,1,27,3,1,1,1,true,true',
                'R2=0,76,0,0,0,0,0,0,0,true,false',
                'AUTO_OK=true',
                'EXACT_RESTORE=true',
            ])
            # Verify auto-patched save kept MaxLife untouched, raised rupees to 5500, and stored backup outside saveRoot.
            data = sav.read_bytes()
            table_end = struct.unpack_from('<I', data, 8)[0]
            tbl = dict(struct.unpack_from('<II', data, off) for off in range(0x28, table_end, 8))
            self.assertEqual(tbl[murmur3('PlayerStatus.MaxLife')], 20)
            self.assertEqual(tbl[murmur3('PlayerStatus.CurrentRupee')], 5500)
            self.assertFalse((slot / 'progress.sav.bak').exists())
            self.assertTrue((Path(td) / 'save' / 'patch-backups' / '0123456789abcdef0123456789abcdef_slot_00_progress.sav.bak').is_file())


if __name__ == '__main__':
    unittest.main()
