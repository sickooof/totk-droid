# TotK 1.4.3 Built-in Cheats Configuration (`277178B7DBA1B6D4`)

This directory backs the live in-game floating **MOD** menu (`com.aure.totk.modmenu` + `games/totk/runtime/mod_menu_android.h`).

## Offset & Guard Policy
- **No guessed offsets**: Only offsets already verified and guarded in `companion_snapshot.c` and `companion_actions.c` (such as `GameDataMgr` read lookups and `battery` refill) are marked `"verified": true` in `offsets.json`.
- **Stubbed write/tweak hooks**: Unverified 1.4.3 write/patch hooks (`rupees_write`, `item_add`, `health_lock`, `no_gloom`, `stamina_lock`, `unbreakable_weapons`, `zonai_device_durability`, `damage_multiplier`, `swim_speed_2x`, `high_jump`, `fast_glide`) are configured with `"verified": false` and `"address": null`.
- To enable a hook once you have a verified 1.4.3 offset or code patch, update `offsets.json` and implement/enable the corresponding hook in `games/totk/runtime/mod_menu_android.h` with a SHA-256 prologue guard.

## All Map & Teleport Locations
All Map & Teleport Locations cannot be safely unlocked via a one-line live memory poke while gameplay is running; apply a pre-unlocked save file (`slot_00` / `slot_01`) instead.
