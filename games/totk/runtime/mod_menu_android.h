/* Live in-game floating MOD menu native bridge (TotK 1.4.3 / 277178B7DBA1B6D4).
   Registered in runtime/companion_jni.c under com/aure/totk/modmenu/ModMenuNative.

   Offset safety policy:
   - Only offsets already verified and SHA-256 prologue-guarded in the repository
     (GameData reads via companion_snapshot.c and Zonai battery refill via
      companion_actions.c's guarded F_FLAG_BOOL / F_COMPONENT / F_BATTERY_TYPE / F_REFILL)
     execute live calls/writes.
   - All unverified 1.4.3 hooks (rupees write, add item, health lock, no gloom,
     stamina lock, unbreakable weapons, Zonai device durability, damage multiplier,
     2x swim speed, high jump, fast glide) are cleanly stubbed until verified
     1.4.3 offsets are supplied in assets/builtin_cheats/1.4.3/offsets.json or below. */
#pragma once

#include "companion.h"
#include "android_pause.h"
#include <jni.h>
#include <pthread.h>
#include <stdatomic.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

static void mod_menu_set_pending(int on);

static pthread_mutex_t g_mod_mu = PTHREAD_MUTEX_INITIALIZER;
static struct {
    int lock_health;
    int lock_no_gloom;
    int lock_stamina;
    int lock_battery;
    int lock_unbreakable_weapons;
    int lock_zonai_durability;
    int damage_mult;
    int tweak_swim2x;
    int tweak_high_jump;
    int tweak_fast_glide;
    uint64_t last_battery_ns;
    int offsets_configured;
    int hook_verified_rupees_write;
    int hook_verified_item_add;
    int hook_verified_health_lock;
    int hook_verified_no_gloom;
    int hook_verified_stamina_lock;
    int hook_verified_unbreakable;
    int hook_verified_zonai_durability;
    int hook_verified_damage_mult;
    int hook_verified_swim2x;
    int hook_verified_high_jump;
    int hook_verified_fast_glide;
} g_mod = {
    .damage_mult = 1,
};

/* Verified 1.4.3 battery refill offsets & SHA-256 prologue guards (matching companion_actions.c). */
enum {
    MM_F_COMPONENT = 0x89f9b0,
    MM_F_BATTERY_TYPE = 0xc1ee50,
    MM_F_FLAG_BOOL = 0x3d01a0,
    MM_F_REFILL = 0x1fa4fec,
    MM_PLAYER_SLOT = 0x3add238,
    MM_PLAYER_GOT = 0x395dc70,
    MM_MAIN_TEXT = 0x2bb9c00,
    MM_BATTERY_COMPONENT = 0x1f,
    MM_BATTERY_OWNED = 0x613f16d,
    MM_BAT_ENERGY = 0x54,
};

static uintptr_t g_mm_guarded_main;
static int g_mm_guard_ok;

static int mm_check_battery_guard(uintptr_t main_base) {
    if (!main_base) return 0;
    if (g_mm_guarded_main == main_base) return g_mm_guard_ok;
    static const struct { uint32_t off; const char *sha64; } fns[] = {
        {MM_F_COMPONENT, "04c287171e1caf5b90f9c6eb55718010cd4ce68fb811d695ad41f5721947e22b"},
        {MM_F_BATTERY_TYPE, "17e7f50f915561ec09f4d4db62d68e3c0376f1512761315c4a2fdaa471736f1b"},
        {MM_F_FLAG_BOOL, "d780f7811fc0ad53c7ce457c8f1e47130cd7df2d0ac794433fcc232a536fe2ec"},
        {MM_F_REFILL, "0dcba5ce96fe243c89ec21efaf05a6dcb6440fc3f5e0027cd8d1e77bfa8b5fe9"},
    };
    uint64_t got = 0;
    int ok = host_safe_read(main_base + MM_PLAYER_GOT, &got, 8) && got == main_base + MM_PLAYER_SLOT;
    for (unsigned i = 0; ok && i < sizeof fns / sizeof *fns; i++) {
        uint8_t code[64];
        char hex[65];
        if (!host_safe_read(main_base + fns[i].off, code, sizeof code)) { ok = 0; break; }
        companion_sha256_hex(code, sizeof code, hex);
        if (strcmp(hex, fns[i].sha64)) ok = 0;
    }
    g_mm_guarded_main = main_base;
    g_mm_guard_ok = ok;
    return ok;
}

static void mm_tick_battery_refill(uintptr_t main_base) {
    if (!mm_check_battery_guard(main_base)) return;
    CompanionView v;
    if (!companion_view(main_base, host_safe_read, -1, 0, &v)) return;
    if (v.loading || v.event || v.pause_menu || v.receiver == -1 || !(v.player_flags & 1u)) return;
    uint64_t (*fn_bool)(uint64_t) = (uint64_t (*)(uint64_t))(uintptr_t)(main_base + MM_F_FLAG_BOOL);
    if (!(fn_bool(MM_BATTERY_OWNED) & 0xff)) return;
    uint64_t player = 0;
    if (!host_safe_read(main_base + MM_PLAYER_SLOT, &player, 8) || !player) return;
    uint64_t (*fn_comp)(uint64_t, uint64_t) = (uint64_t (*)(uint64_t, uint64_t))(uintptr_t)(main_base + MM_F_COMPONENT);
    uint64_t (*fn_btype)(void) = (uint64_t (*)(void))(uintptr_t)(main_base + MM_F_BATTERY_TYPE);
    uint64_t comp = fn_comp(player, MM_BATTERY_COMPONENT);
    if (!comp) return;
    uint64_t vtbl = 0, query = 0;
    if (!host_safe_read(comp, &vtbl, 8) || !vtbl || !host_safe_read(vtbl, &query, 8)) return;
    if (query < main_base || query >= main_base + MM_MAIN_TEXT) return;
    uint64_t (*fn_query)(uint64_t, uint64_t) = (uint64_t (*)(uint64_t, uint64_t))(uintptr_t)query;
    uint64_t bat = fn_query(comp, fn_btype());
    if (!bat) return;
    uint64_t (*fn_refill)(uint64_t, uint64_t) = (uint64_t (*)(uint64_t, uint64_t))(uintptr_t)(main_base + MM_F_REFILL);
    fn_refill(bat, 1);
}

/* Called on the game's frame-end thread from companion_jni.c. */
static void mod_menu_tick(uintptr_t main_base, uint64_t frame) {
    (void)frame;
    if (!main_base || runtime_android_game_paused()) return;
    int battery = 0, health = 0, no_gloom = 0, stamina = 0, unbreakable = 0, zonai_dur = 0;
    uint64_t now = runtime_now_ns();
    pthread_mutex_lock(&g_mod_mu);
    if (now - g_mod.last_battery_ns >= 200000000ull) {
        g_mod.last_battery_ns = now;
        battery = g_mod.lock_battery;
        health = g_mod.lock_health;
        no_gloom = g_mod.lock_no_gloom;
        stamina = g_mod.lock_stamina;
        unbreakable = g_mod.lock_unbreakable_weapons;
        zonai_dur = g_mod.lock_zonai_durability;
    }
    pthread_mutex_unlock(&g_mod_mu);

    if (battery) mm_tick_battery_refill(main_base);
    /* Clean stubs for unverified 1.4.3 tick hooks; drop verified offsets here: */
    (void)health;
    (void)no_gloom;
    (void)stamina;
    (void)unbreakable;
    (void)zonai_dur;
}

static int mm_has_verified_field(const char *json, const char *hook_key) {
    if (!json || !hook_key) return 0;
    char needle[96];
    snprintf(needle, sizeof needle, "\"%s\"", hook_key);
    const char *p = strstr(json, needle);
    if (!p) return 0;
    const char *brace = strchr(p, '{');
    const char *end = brace ? strchr(brace, '}') : NULL;
    if (!brace || !end) return 0;
    const char *v = strstr(brace, "\"verified\":");
    if (!v || v > end) return 0;
    v += 11;
    while (*v == ' ' || *v == '\t') v++;
    if (strncmp(v, "true", 4) != 0) return 0;
    const char *addr = strstr(brace, "\"address\":");
    if (!addr || addr > end) return 1;
    addr += 10;
    while (*addr == ' ' || *addr == '\t') addr++;
    return strncmp(addr, "null", 4) != 0;
}

static jstring JNICALL mod_menu_native_configure_offsets(JNIEnv *env, jclass cls, jstring json_text) {
    (void)cls;
    const char *raw = json_text ? (*env)->GetStringUTFChars(env, json_text, NULL) : NULL;
    pthread_mutex_lock(&g_mod_mu);
    if (raw) {
        g_mod.offsets_configured = 1;
        g_mod.hook_verified_rupees_write = mm_has_verified_field(raw, "rupees_write");
        g_mod.hook_verified_item_add = mm_has_verified_field(raw, "item_add");
        g_mod.hook_verified_health_lock = mm_has_verified_field(raw, "health_lock");
        g_mod.hook_verified_no_gloom = mm_has_verified_field(raw, "no_gloom");
        g_mod.hook_verified_stamina_lock = mm_has_verified_field(raw, "stamina_lock");
        g_mod.hook_verified_unbreakable = mm_has_verified_field(raw, "unbreakable_weapons");
        g_mod.hook_verified_zonai_durability = mm_has_verified_field(raw, "zonai_device_durability");
        g_mod.hook_verified_damage_mult = mm_has_verified_field(raw, "damage_multiplier");
        g_mod.hook_verified_swim2x = mm_has_verified_field(raw, "swim_speed_2x");
        g_mod.hook_verified_high_jump = mm_has_verified_field(raw, "high_jump");
        g_mod.hook_verified_fast_glide = mm_has_verified_field(raw, "fast_glide");
    }
    pthread_mutex_unlock(&g_mod_mu);
    if (raw) (*env)->ReleaseStringUTFChars(env, json_text, raw);
    return (*env)->NewStringUTF(env, "{\"ok\":true,\"buildId\":\"277178B7DBA1B6D4\"}");
}

static jstring JNICALL mod_menu_native_snapshot(JNIEnv *env, jclass cls) {
    (void)cls;
    CompanionBuf b = {0};
    jstring res = NULL;
    if (companion_snapshot((uintptr_t)runtime_module_base("main"), COMPANION_FULL, host_safe_read, &b) && b.data) {
        res = (*env)->NewStringUTF(env, b.data);
    } else {
        res = (*env)->NewStringUTF(env, "{\"schema\":1,\"status\":\"starting\"}");
    }
    free(b.data);
    return res;
}

static jstring JNICALL mod_menu_native_add_rupees(JNIEnv *env, jclass cls, jint delta, jboolean set_max) {
    (void)cls;
    (void)delta;
    (void)set_max;
    uintptr_t main_base = (uintptr_t)runtime_module_base("main");
    CompanionView v;
    if (!companion_view(main_base, host_safe_read, -1, 0, &v)) {
        return (*env)->NewStringUTF(env, "{\"ok\":false,\"stubbed\":false,\"message\":\"Load into gameplay first\"}");
    }
    int verified = 0;
    pthread_mutex_lock(&g_mod_mu);
    verified = g_mod.hook_verified_rupees_write;
    pthread_mutex_unlock(&g_mod_mu);
    if (!verified) {
        return (*env)->NewStringUTF(env,
            "{\"ok\":false,\"stubbed\":true,\"message\":\"Rupees write hook stubbed: add verified 1.4.3 offset in offsets.json\"}");
    }
    /* Drop verified 1.4.3 GameData setInt call / write implementation here once enabled. */
    return (*env)->NewStringUTF(env,
        "{\"ok\":false,\"stubbed\":true,\"message\":\"Rupees write hook unimplemented in native bridge\"}");
}

static jstring JNICALL mod_menu_native_add_item(JNIEnv *env, jclass cls, jstring category, jstring actor, jint count) {
    (void)cls;
    (void)count;
    uintptr_t main_base = (uintptr_t)runtime_module_base("main");
    CompanionView v;
    if (!companion_view(main_base, host_safe_read, -1, 0, &v)) {
        return (*env)->NewStringUTF(env, "{\"ok\":false,\"stubbed\":false,\"message\":\"Load into gameplay first\"}");
    }
    const char *cat = category ? (*env)->GetStringUTFChars(env, category, NULL) : NULL;
    const char *act = actor ? (*env)->GetStringUTFChars(env, actor, NULL) : NULL;
    int verified = 0;
    pthread_mutex_lock(&g_mod_mu);
    verified = g_mod.hook_verified_item_add;
    pthread_mutex_unlock(&g_mod_mu);
    if (cat) (*env)->ReleaseStringUTFChars(env, category, cat);
    if (act) (*env)->ReleaseStringUTFChars(env, actor, act);
    if (!verified) {
        return (*env)->NewStringUTF(env,
            "{\"ok\":false,\"stubbed\":true,\"message\":\"Item add hook stubbed: add verified 1.4.3 offset in offsets.json\"}");
    }
    /* Drop verified 1.4.3 PouchMgr add-item call implementation here once enabled. */
    return (*env)->NewStringUTF(env,
        "{\"ok\":false,\"stubbed\":true,\"message\":\"Item add hook unimplemented in native bridge\"}");
}

static jstring JNICALL mod_menu_native_set_locks(
        JNIEnv *env, jclass cls,
        jboolean health, jboolean no_gloom, jboolean stamina,
        jboolean battery, jboolean unbreakable_weapons, jboolean zonai_durability) {
    (void)cls;
    pthread_mutex_lock(&g_mod_mu);
    g_mod.lock_health = health ? 1 : 0;
    g_mod.lock_no_gloom = no_gloom ? 1 : 0;
    g_mod.lock_stamina = stamina ? 1 : 0;
    g_mod.lock_battery = battery ? 1 : 0;
    g_mod.lock_unbreakable_weapons = unbreakable_weapons ? 1 : 0;
    g_mod.lock_zonai_durability = zonai_durability ? 1 : 0;
    int any = g_mod.lock_health || g_mod.lock_no_gloom || g_mod.lock_stamina ||
              g_mod.lock_battery || g_mod.lock_unbreakable_weapons || g_mod.lock_zonai_durability;
    pthread_mutex_unlock(&g_mod_mu);
    mod_menu_set_pending(any);
    return (*env)->NewStringUTF(env, "{\"ok\":true}");
}

static jstring JNICALL mod_menu_native_set_tweaks(
        JNIEnv *env, jclass cls,
        jint damage_mult, jboolean swim2x, jboolean high_jump, jboolean fast_glide) {
    (void)cls;
    int dm = damage_mult;
    if (dm != 1 && dm != 2 && dm != 5 && dm != 10 && dm != 30) dm = 1;
    pthread_mutex_lock(&g_mod_mu);
    g_mod.damage_mult = dm;
    g_mod.tweak_swim2x = swim2x ? 1 : 0;
    g_mod.tweak_high_jump = high_jump ? 1 : 0;
    g_mod.tweak_fast_glide = fast_glide ? 1 : 0;
    pthread_mutex_unlock(&g_mod_mu);
    /* Stubbed: apply verified 1.4.3 tweak code patches / float writes here when offsets are verified. */
    return (*env)->NewStringUTF(env, "{\"ok\":true,\"stubbed\":true}");
}
