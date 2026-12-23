import json
import sys
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
ASSETS_DIR = ROOT / "games" / "totk" / "assets" / "builtin_cheats" / "1.4.3"
sys.path.insert(0, str(ROOT / "games" / "totk" / "android" / "apk"))

import audit_apk  # noqa: E402


class BuiltinCheatsTest(unittest.TestCase):
    def test_offsets_json_has_expected_build_and_no_unverified_addresses(self):
        data = json.loads((ASSETS_DIR / "offsets.json").read_text(encoding="utf-8"))
        self.assertEqual(data.get("title_id"), "0100F2C0115B6000")
        self.assertEqual(data.get("display_version"), "1.4.3")
        self.assertEqual(data.get("build_id"), "277178B7DBA1B6D4")
        hooks = data.get("hooks", {})
        self.assertTrue(hooks)
        for name, hook in hooks.items():
            if not hook.get("verified", False):
                self.assertIsNone(
                    hook.get("address"),
                    f"Unverified hook {name} must keep null address",
                )

    def test_items_catalog_contains_all_six_categories(self):
        catalog = json.loads((ASSETS_DIR / "items_catalog.json").read_text(encoding="utf-8"))
        by_id = {cat["id"]: cat for cat in catalog.get("categories", [])}
        for key in ("weapons", "bows", "shields", "arrows", "materials", "zonai"):
            self.assertIn(key, by_id)
            self.assertGreater(len(by_id[key].get("items", [])), 0)

    def test_audit_apk_allows_builtin_cheats_assets(self):
        for rel in (
            "assets/builtin_cheats/1.4.3/offsets.json",
            "assets/builtin_cheats/1.4.3/items_catalog.json",
            "assets/builtin_cheats/1.4.3/README.md",
        ):
            self.assertTrue(
                any(pat.fullmatch(rel) for pat in audit_apk.ALLOWED),
                f"{rel} should match audit_apk.ALLOWED",
            )


if __name__ == "__main__":
    unittest.main()
