/* Verified TotK 1.4.3 (277178B7DBA1B6D4) live in-game Mod Menu runtime backend.
   All GameDataMgr / PouchMgr reads and writes verify GUARD_SHA256 and execute on the
   game's frame-end thread (frame_end_tick in companion_jni.c). Battery refill additionally
   verifies the 64-byte prologues of F_COMPONENT / F_BATTERY_TYPE / F_FLAG_BOOL / F_REFILL. */
#pragma once

#include "android_pause.h"
#include "companion.h"
#include "host_os.h"
#include "mod_cheats_v143.h"
#include "mod_pack_v143.h"
#include "mod_map_v143.h"
#include "runtime.h"
#include <errno.h>
#include <jni.h>
#include <pthread.h>
#include <stdatomic.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <time.h>

static void mod_menu_set_pending(int on);

enum {
    MM_GDM_SLOT = 0x3ad66b0u,
    MM_POUCH_SLOT = 0x3a81678u,
    MM_POUCH_PART = 0x188u,
    MM_PLAYER_SLOT = 0x3add238u,
    MM_PLAYER_GOT = 0x395dc70u,
    MM_MAIN_TEXT = 0x2bb9c00u,
    MM_BATTERY_COMPONENT = 0x1fu,
    MM_BATTERY_OWNED = 0x613f16du,
    MM_F_COMPONENT = 0x89f9b0u,
    MM_F_BATTERY_TYPE = 0xc1ee50u,
    MM_F_FLAG_BOOL = 0x3d01a0u,
    MM_F_REFILL = 0x1fa4fecu,
    MM_GD_T_BOOL = 0x008u,
    MM_GD_T_BOOL_STRIDE = 0x18u,
    MM_GD_T_BOOL_VAL = 0x16u,
    MM_GD_T_INT = 0x0c8u,
    MM_GD_T_INT_STRIDE = 0x28u,
    MM_GD_T_INT_VAL = 0x1cu,
    MM_GD_T_INTARR = 0x128u,
    MM_GD_T_INTARR_STRIDE = 0x40u,
    MM_GD_T_INTARR_CNT = 0x20u,
    MM_GD_T_INTARR_DATA = 0x28u,
    MM_GD_T_ENUM = 0x248u,
    MM_GD_T_ENUM_STRIDE = 0x38u,
    MM_GD_T_ENUM_VAL = 0x1cu,
    MM_GD_T_ENUMARR = 0x2a8u,
    MM_GD_T_ENUMARR_STRIDE = 0x50u,
    MM_GD_T_ENUMARR_CNT = 0x20u,
    MM_GD_T_ENUMARR_DATA = 0x28u,
    MM_GD_T_VEC2ARR = 0x368u,
    MM_GD_T_VEC2ARR_STRIDE = 0x48u,
    MM_GD_T_VEC2ARR_CNT = 0x28u,
    MM_GD_T_VEC2ARR_DATA = 0x30u,
    MM_GD_T_STRARR = 0x668u,
    MM_GD_T_STRARR_STRIDE = 0x90u,
    MM_GD_T_STRARR_CNT = 0x70u,
    MM_GD_T_STRARR_DATA = 0x78u,
    MM_STRREC_STRIDE = 0x50u,
    MM_STAMP_MAX = 300u,
    MM_MAX_RUPEES = 999999
};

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
    int tweak_no_fog;
    int tweak_move_speed;
    int offsets_configured;
} g_mod = {0, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0};

typedef struct {
    int active;
    int kind; /* 1 = rupees, 2 = item, 3 = pack, 4 = map stamps */
    int delta;
    int set_max;
    char category[24];
    char actor[96];
    int count;
    int done;
    int ok;
    int out_rupees;
    char message[160];
} ModMenuReq;

/* Dedicated static buffer for kind=4 (MapData.IconData.StampData live updates), guarded by g_mod_mu. */
static struct {
    int mode; /* 0 = add, 1 = clear matching, 2 = clear all, 3 = query count */
    int count;
    float xz[MM_STAMP_MAX * 2];
    uint32_t layer[MM_STAMP_MAX];
    uint32_t icon[MM_STAMP_MAX];
    int out_added;
    int out_skipped;
    int out_used;
    int out_total;
} g_stamp_req;

static pthread_mutex_t g_mod_mu = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t g_mod_cv = PTHREAD_COND_INITIALIZER;
static ModMenuReq g_mod_req;
static _Atomic int g_mod_req_pending = 0;
static _Atomic int g_mod_fast_glide = 0;
static _Atomic int g_mod_tick_locks = 0;
static _Atomic(uint32_t *) g_mc_synced = NULL;
static _Atomic int g_gd_guard_state = -1;
static _Atomic int g_bat_guard_state = -1;

typedef struct {
    uint32_t name_hash;
    int32_t peak_life;
} ModDurTrack;

static ModDurTrack g_dur_weapons[20];
static ModDurTrack g_dur_combined[20];
static ModDurTrack g_dur_bows[14];
static ModDurTrack g_dur_shields[20];

static int mm_rd(uint64_t addr, void *out, size_t n) {
    if (!addr || !out || !n || addr > UINTPTR_MAX - n) return 0;
    return host_safe_read(addr, out, n);
}

static int mm_wr(uint64_t addr, const void *src, size_t n) {
    if (!addr || !src || !n || n > 128 || addr > UINTPTR_MAX - n) return 0;
    uint8_t probe[128];
    if (!host_safe_read(addr, probe, n)) return 0;
    memcpy((void *)(uintptr_t)addr, src, n);
    return 1;
}

static int mm_guard_v143(uintptr_t main_base) {
    int cached = atomic_load_explicit(&g_gd_guard_state, memory_order_acquire);
    if (cached >= 0) return cached;
    if (!main_base) return 0;
    static const uint32_t offs[8] = {
        0x787554u, 0x7875a4u, 0x61fde4u, 0x61fe90u,
        0x282964u, 0x282970u, 0x2097688u, 0x209768cu
    };
    static const char expected[] = "0a2d05de9f11934c5e775c1d61b344fe609fdb9336a8e64ebd38fd706ec6b8cb";
    uint32_t words[8];
    for (unsigned i = 0; i < 8; i++) {
        if (!mm_rd(main_base + offs[i], &words[i], 4)) return 0;
    }
    char hex[65];
    host_sha256_hex(words, sizeof words, hex);
    int ok = strcmp(hex, expected) == 0 ? 1 : 0;
    atomic_store_explicit(&g_gd_guard_state, ok, memory_order_release);
    if (!ok) {
        fprintf(stderr, "[modmenu] 1.4.3 GameData guard mismatch (non-1.4.3 build); memory writes disabled\n");
    }
    return ok;
}

static int mm_guard_battery_v143(uintptr_t main_base) {
    int cached = atomic_load_explicit(&g_bat_guard_state, memory_order_acquire);
    if (cached >= 0) return cached;
    if (!main_base) return 0;
    uint64_t player_got = 0;
    if (!mm_rd(main_base + MM_PLAYER_GOT, &player_got, 8) || player_got != (uint64_t)main_base + MM_PLAYER_SLOT) {
        atomic_store_explicit(&g_bat_guard_state, 0, memory_order_release);
        return 0;
    }
    static const struct {
        uint32_t off;
        const char *sha64;
    } fns[4] = {
        {MM_F_COMPONENT,    "04c287171e1caf5b90f9c6eb55718010cd4ce68fb811d695ad41f5721947e22b"},
        {MM_F_BATTERY_TYPE, "17e7f50f915561ec09f4d4db62d68e3c0376f1512761315c4a2fdaa471736f1b"},
        {MM_F_FLAG_BOOL,    "d780f7811fc0ad53c7ce457c8f1e47130cd7df2d0ac794433fcc232a536fe2ec"},
        {MM_F_REFILL,       "0dcba5ce96fe243c89ec21efaf05a6dcb6440fc3f5e0027cd8d1e77bfa8b5fe9"},
    };
    uint8_t code[64];
    char hex[65];
    for (unsigned i = 0; i < 4; i++) {
        if (!mm_rd(main_base + fns[i].off, code, sizeof code)) return 0;
        host_sha256_hex(code, sizeof code, hex);
        if (strcmp(hex, fns[i].sha64) != 0) {
            atomic_store_explicit(&g_bat_guard_state, 0, memory_order_release);
            return 0;
        }
    }
    atomic_store_explicit(&g_bat_guard_state, 1, memory_order_release);
    return 1;
}

static uint64_t mm_gd_mgr(uintptr_t main_base) {
    uint64_t g = 0;
    if (!mm_rd(main_base + MM_GDM_SLOT, &g, 8)) return 0;
    return g;
}

static int mm_pouch_part(uintptr_t main_base, uint32_t *part_out) {
    uint64_t p = 0;
    uint32_t part = 0;
    if (!mm_rd(main_base + MM_POUCH_SLOT, &p, 8) || !p) return 0;
    if (!mm_rd(p + MM_POUCH_PART, &part, 4) || part > 1) return 0;
    *part_out = part;
    return 1;
}

static int mm_gd_table_valid(uint64_t g, uint32_t table_off, uint32_t *entry_n_out, uint32_t *cap_out) {
    if (!g) return 0;
    uint32_t entry_n = 0, cap = 0;
    uint64_t entries = 0, index = 0;
    if (!mm_rd(g + table_off + 0x08u, &entry_n, 4)) return 0;
    if (!mm_rd(g + table_off + 0x10u, &entries, 8)) return 0;
    if (!mm_rd(g + table_off + 0x18u, &index, 8)) return 0;
    if (!mm_rd(g + table_off + 0x24u, &cap, 4)) return 0;
    /* Match companion_snapshot.c (MAX_TABLE = 1 << 20): TotK 1.4.3 T_BOOL exceeds 65536 capacity. */
    if (!entries || !index || !entry_n || entry_n > (1u << 20) || !cap || cap > (2u << 20)) return 0;
    if (entry_n_out) *entry_n_out = entry_n;
    if (cap_out) *cap_out = cap;
    return 1;
}

static uint64_t mm_gd_lookup(uint64_t g, uint32_t table_off, uint32_t stride, uint32_t hash) {
    if (!g || !hash) return 0;
    uint32_t entry_n = 0, cap = 0;
    uint64_t entries = 0, index = 0;
    if (!mm_rd(g + table_off + 0x08u, &entry_n, 4)) return 0;
    if (!mm_rd(g + table_off + 0x10u, &entries, 8)) return 0;
    if (!mm_rd(g + table_off + 0x18u, &index, 8)) return 0;
    if (!mm_rd(g + table_off + 0x24u, &cap, 4)) return 0;
    if (!entries || !index || !entry_n || entry_n > (1u << 20) || !cap || cap > (2u << 20)) return 0;
    uint32_t slot = hash % cap;
    for (uint32_t step = 0; step < cap; step++) {
        uint32_t pair[2] = {0, 0};
        if (!mm_rd(index + (uint64_t)slot * 8u, pair, sizeof pair)) return 0;
        if (pair[0] == 0) return 0;
        if (pair[0] == hash) {
            if (pair[1] >= entry_n) return 0;
            return entries + (uint64_t)pair[1] * stride;
        }
        if (++slot == cap) slot = 0;
    }
    return 0;
}

static uint64_t mm_gd_int_addr(uint64_t g, const char *flag_name) {
    uint64_t e = mm_gd_lookup(g, MM_GD_T_INT, MM_GD_T_INT_STRIDE, companion_hash(flag_name));
    return e ? e + MM_GD_T_INT_VAL : 0;
}

static int mm_set_is_get_flag(uint64_t g, const char *actor) {
    if (!g || !actor || !*actor) return 0;
    char flag[96];
    int n = snprintf(flag, sizeof flag, "IsGet.%s", actor);
    if (n <= 6 || n >= (int)sizeof flag) return 0;
    uint64_t e = mm_gd_lookup(g, MM_GD_T_BOOL, MM_GD_T_BOOL_STRIDE, companion_hash(flag));
    if (!e) return 0;
    uint8_t cur = 0;
    if (!mm_rd(e + MM_GD_T_BOOL_VAL, &cur, 1)) return 0;
    if (cur & 1u) return 1;
    uint8_t val = (uint8_t)(cur | 1u);
    return mm_wr(e + MM_GD_T_BOOL_VAL, &val, 1);
}

static int mm_gd_intarr(uint64_t g, const char *flag_name, uint64_t *data_out, uint32_t *count_out) {
    uint64_t e = mm_gd_lookup(g, MM_GD_T_INTARR, MM_GD_T_INTARR_STRIDE, companion_hash(flag_name));
    if (!e) return 0;
    uint32_t cnt = 0;
    uint64_t data = 0;
    if (!mm_rd(e + MM_GD_T_INTARR_CNT, &cnt, 4) || !mm_rd(e + MM_GD_T_INTARR_DATA, &data, 8)) return 0;
    if (!data || !cnt || cnt > 65536u) return 0;
    *data_out = data;
    *count_out = cnt;
    return 1;
}

static int mm_gd_strarr(uint64_t g, const char *flag_name, uint64_t *data_out, uint32_t *count_out) {
    uint64_t e = mm_gd_lookup(g, MM_GD_T_STRARR, MM_GD_T_STRARR_STRIDE, companion_hash(flag_name));
    if (!e) return 0;
    uint32_t cnt = 0;
    uint64_t data = 0;
    if (!mm_rd(e + MM_GD_T_STRARR_CNT, &cnt, 4) || !mm_rd(e + MM_GD_T_STRARR_DATA, &data, 8)) return 0;
    if (!data || !cnt || cnt > 65536u) return 0;
    *data_out = data;
    *count_out = cnt;
    return 1;
}

static int mm_read_strarr_slot(uint64_t arr_data, uint32_t idx, char out[64], uint64_t *buf_out, int32_t *cap_out) {
    uint64_t rec = arr_data + (uint64_t)idx * MM_STRREC_STRIDE;
    uint64_t buf = 0;
    int32_t cap = 0;
    if (!mm_rd(rec, &buf, 8) || !mm_rd(rec + 8u, &cap, 4) || !buf || cap < 8 || cap > 256) return 0;
    memset(out, 0, 64);
    size_t to_read = (size_t)(cap < 64 ? cap : 63);
    if (!mm_rd(buf, out, to_read)) return 0;
    out[63] = '\0';
    if (buf_out) *buf_out = buf;
    if (cap_out) *cap_out = cap;
    return 1;
}

static int mm_is_game_ready(uintptr_t main_base) {
    CompanionBuf b = {0};
    int ok = companion_snapshot(main_base, COMPANION_LIVE, host_safe_read, &b) &&
             b.data && strstr(b.data, "\"status\":\"ready\"") != NULL;
    free(b.data);
    return ok;
}

static int mm_exec_rupees(uintptr_t main_base, int delta, int set_max, int *rupees_out, char *msg, size_t msg_sz) {
    if (!mm_guard_v143(main_base)) {
        snprintf(msg, msg_sz, "1.4.3 GameData guard check failed");
        return 0;
    }
    uint64_t g = mm_gd_mgr(main_base);
    uint64_t addr = mm_gd_int_addr(g, "PlayerStatus.CurrentRupee");
    if (!addr) {
        snprintf(msg, msg_sz, "Load a save first");
        return 0;
    }
    int32_t cur = 0;
    if (!mm_rd(addr, &cur, 4)) {
        snprintf(msg, msg_sz, "Rupees flag unreadable");
        return 0;
    }
    int64_t next = set_max ? MM_MAX_RUPEES : (int64_t)cur + (int64_t)delta;
    if (next < 0) next = 0;
    if (next > MM_MAX_RUPEES) next = MM_MAX_RUPEES;
    int32_t next32 = (int32_t)next;
    if (!mm_wr(addr, &next32, 4)) {
        snprintf(msg, msg_sz, "Rupees write failed");
        return 0;
    }
    if (rupees_out) *rupees_out = next32;
    snprintf(msg, msg_sz, "Rupees set to %d", (int)next32);
    return 1;
}

typedef struct {
    const char *key;
    const char *pouch_cat;
    uint32_t slots;
    int stackable;
    int has_valid_num;
    int32_t default_life;
} ModPouchCatSpec;

static const ModPouchCatSpec *mm_cat_spec(const char *cat_key) {
    static const ModPouchCatSpec SPECS[] = {
        {"weapons",   "Weapon",       20u,  0, 1, 30},
        {"bows",      "Bow",          14u,  0, 1, 40},
        {"shields",   "Shield",       20u,  0, 1, 30},
        {"arrows",    "Arrow",        1u,   1, 0, 0},
        {"materials", "Material",     255u, 1, 0, 0},
        {"zonai",     "SpecialParts", 30u,  1, 0, 0},
    };
    if (!cat_key) return NULL;
    for (unsigned i = 0; i < sizeof SPECS / sizeof *SPECS; i++) {
        if (!strcmp(cat_key, SPECS[i].key)) return &SPECS[i];
    }
    return NULL;
}

static int mm_exec_add_item(uintptr_t main_base, const char *cat_key, const char *actor, int add_count, char *msg, size_t msg_sz) {
    if (!mm_guard_v143(main_base)) {
        snprintf(msg, msg_sz, "1.4.3 GameData guard check failed");
        return 0;
    }
    const ModPouchCatSpec *spec = mm_cat_spec(cat_key);
    if (!spec || !actor || !*actor) {
        snprintf(msg, msg_sz, "Invalid item category or actor");
        return 0;
    }
    size_t actor_len = strlen(actor);
    if (actor_len >= 63) {
        snprintf(msg, msg_sz, "Actor name too long");
        return 0;
    }
    uint64_t g = mm_gd_mgr(main_base);
    uint32_t part = 0;
    if (!g || !mm_pouch_part(main_base, &part)) {
        snprintf(msg, msg_sz, "Load a save first");
        return 0;
    }
    char name_flag[96];
    snprintf(name_flag, sizeof name_flag, "Pouch.%s.Content.Name", spec->pouch_cat);
    uint64_t names_data = 0;
    uint32_t names_cnt = 0;
    if (!mm_gd_strarr(g, name_flag, &names_data, &names_cnt) || names_cnt < 2u * spec->slots) {
        snprintf(msg, msg_sz, "Pouch table unavailable");
        return 0;
    }

    uint32_t base = part * spec->slots;
    uint32_t slot_limit = spec->slots;
    if (spec->has_valid_num) {
        char valid_flag[96];
        uint64_t valid_data = 0;
        uint32_t valid_cnt = 0;
        snprintf(valid_flag, sizeof valid_flag, "Pouch.%s.ValidNum", spec->pouch_cat);
        if (mm_gd_intarr(g, valid_flag, &valid_data, &valid_cnt) && valid_cnt >= 2u) {
            int32_t vn = 0;
            if (mm_rd(valid_data + (uint64_t)part * 4u, &vn, 4) && vn >= 0 && (uint32_t)vn <= spec->slots) {
                slot_limit = (uint32_t)vn;
            }
        }
    }

    if (spec->stackable) {
        int32_t max_stack = (!strcmp(actor, "Item_Ore_M") || !strcmp(actor, "Item_Ore_L") ||
                             !strcmp(actor, "Energy_Material_01")) ? 999999 : 999;
        char stock_flag[96];
        uint64_t stock_data = 0;
        uint32_t stock_cnt = 0;
        snprintf(stock_flag, sizeof stock_flag, "Pouch.%s.Content.StockNum", spec->pouch_cat);
        if (!mm_gd_intarr(g, stock_flag, &stock_data, &stock_cnt) || stock_cnt < 2u * spec->slots) {
            snprintf(msg, msg_sz, "Pouch stock table unavailable");
            return 0;
        }
        for (uint32_t i = 0; i < slot_limit; i++) {
            char cur[64];
            if (!mm_read_strarr_slot(names_data, base + i, cur, NULL, NULL)) continue;
            if (!strcmp(cur, actor)) {
                int32_t cur_stock = 0;
                uint64_t saddr = stock_data + (uint64_t)(base + i) * 4u;
                if (!mm_rd(saddr, &cur_stock, 4)) break;
                int64_t next64 = (int64_t)cur_stock + (int64_t)(add_count > 0 ? add_count : 1);
                if (next64 < 1) next64 = 1;
                if (next64 > max_stack) next64 = max_stack;
                int32_t next = (int32_t)next64;
                if (!mm_wr(saddr, &next, 4)) {
                    snprintf(msg, msg_sz, "Could not update stock");
                    return 0;
                }
                uint32_t alt_base = (1u - part) * spec->slots;
                for (uint32_t j = 0; j < spec->slots; j++) {
                    char alt_cur[64];
                    if (mm_read_strarr_slot(names_data, alt_base + j, alt_cur, NULL, NULL) && !strcmp(alt_cur, actor)) {
                        mm_wr(stock_data + (uint64_t)(alt_base + j) * 4u, &next, 4);
                        break;
                    }
                }
                mm_set_is_get_flag(g, actor);
                snprintf(msg, msg_sz, "Added %s (x%d)", actor, (int)next);
                return 1;
            }
        }
    }

    uint32_t alt_base = (1u - part) * spec->slots;
    for (uint32_t i = 0; i < slot_limit; i++) {
        char cur[64];
        uint64_t buf = 0;
        int32_t cap = 0;
        if (!mm_read_strarr_slot(names_data, base + i, cur, &buf, &cap)) continue;
        if (cur[0] == '\0' || !strcmp(cur, "None")) {
            if ((size_t)cap <= actor_len) continue;
            char zbuf[64];
            memset(zbuf, 0, sizeof zbuf);
            memcpy(zbuf, actor, actor_len + 1);
            if (!mm_wr(buf, zbuf, actor_len + 1)) {
                snprintf(msg, msg_sz, "Could not write pouch slot");
                return 0;
            }
            uint64_t alt_buf = 0;
            int32_t alt_cap = 0;
            char alt_cur[64];
            int has_alt = mm_read_strarr_slot(names_data, alt_base + i, alt_cur, &alt_buf, &alt_cap) &&
                          (alt_cur[0] == '\0' || !strcmp(alt_cur, "None")) && (size_t)alt_cap > actor_len;
            if (has_alt) mm_wr(alt_buf, zbuf, actor_len + 1);
            if (spec->stackable) {
                int32_t max_stack = (!strcmp(actor, "Item_Ore_M") || !strcmp(actor, "Item_Ore_L") ||
                                     !strcmp(actor, "Energy_Material_01")) ? 999999 : 999;
                char stock_flag[96];
                uint64_t stock_data = 0;
                uint32_t stock_cnt = 0;
                snprintf(stock_flag, sizeof stock_flag, "Pouch.%s.Content.StockNum", spec->pouch_cat);
                if (mm_gd_intarr(g, stock_flag, &stock_data, &stock_cnt) && stock_cnt >= 2u * spec->slots) {
                    int32_t qty = add_count > 0 ? add_count : 1;
                    if (qty > max_stack) qty = max_stack;
                    mm_wr(stock_data + (uint64_t)(base + i) * 4u, &qty, 4);
                    if (has_alt) mm_wr(stock_data + (uint64_t)(alt_base + i) * 4u, &qty, 4);
                }
            } else {
                char life_flag[96], eff_t_flag[96], eff_v_flag[96], comb_n_flag[96], comb_l_flag[96];
                uint64_t arr_d = 0;
                uint32_t arr_c = 0;
                int32_t life = spec->default_life;
                if (!strcmp(actor, "Weapon_Shield_030")) life = 800; /* Hylian Shield */
                else if (!strcmp(actor, "Weapon_Sword_070")) life = 40; /* Master Sword */
                else if (!strcmp(actor, "Weapon_Bow_032")) life = 45; /* Savage Lynel Bow */
                else if (!strcmp(actor, "Weapon_Bow_028")) life = 60; /* Great Eagle Bow */
                else if (!strcmp(actor, "Weapon_Sword_052")) life = 60; /* Scimitar of the Seven */
                else if (!strcmp(actor, "Weapon_Lsword_054")) life = 40; /* Boulder Breaker */
                else if (!strcmp(actor, "Weapon_Spear_050")) life = 70; /* Lightscale Trident */
                else if (!strcmp(actor, "Weapon_Shield_037")) life = 60; /* Daybreaker */
                snprintf(life_flag, sizeof life_flag, "Pouch.%s.Content.Life", spec->pouch_cat);
                if (mm_gd_intarr(g, life_flag, &arr_d, &arr_c) && arr_c >= 2u * spec->slots) {
                    mm_wr(arr_d + (uint64_t)(base + i) * 4u, &life, 4);
                    if (has_alt) mm_wr(arr_d + (uint64_t)(alt_base + i) * 4u, &life, 4);
                }
                snprintf(eff_t_flag, sizeof eff_t_flag, "Pouch.%s.Content.Effect.Type", spec->pouch_cat);
                if (mm_gd_intarr(g, eff_t_flag, &arr_d, &arr_c) && arr_c >= 2u * spec->slots) {
                    uint32_t none_hash = companion_hash("None");
                    mm_wr(arr_d + (uint64_t)(base + i) * 4u, &none_hash, 4);
                    if (has_alt) mm_wr(arr_d + (uint64_t)(alt_base + i) * 4u, &none_hash, 4);
                }
                snprintf(eff_v_flag, sizeof eff_v_flag, "Pouch.%s.Content.Effect.Value", spec->pouch_cat);
                if (mm_gd_intarr(g, eff_v_flag, &arr_d, &arr_c) && arr_c >= 2u * spec->slots) {
                    int32_t zero = 0;
                    mm_wr(arr_d + (uint64_t)(base + i) * 4u, &zero, 4);
                    if (has_alt) mm_wr(arr_d + (uint64_t)(alt_base + i) * 4u, &zero, 4);
                }
                snprintf(comb_n_flag, sizeof comb_n_flag, "Pouch.%s.Content.Combined.Name", spec->pouch_cat);
                if (mm_gd_strarr(g, comb_n_flag, &arr_d, &arr_c) && arr_c >= 2u * spec->slots) {
                    char empty[64], cb_cur[64];
                    uint64_t cb_buf = 0;
                    int32_t cb_cap = 0;
                    memset(empty, 0, sizeof empty);
                    if (mm_read_strarr_slot(arr_d, base + i, cb_cur, &cb_buf, &cb_cap) && cb_cap > 0) {
                        mm_wr(cb_buf, empty, 1);
                    }
                    if (has_alt && mm_read_strarr_slot(arr_d, alt_base + i, cb_cur, &cb_buf, &cb_cap) && cb_cap > 0) {
                        mm_wr(cb_buf, empty, 1);
                    }
                }
                snprintf(comb_l_flag, sizeof comb_l_flag, "Pouch.%s.Content.Combined.Life", spec->pouch_cat);
                if (mm_gd_intarr(g, comb_l_flag, &arr_d, &arr_c) && arr_c >= 2u * spec->slots) {
                    int32_t zero = 0;
                    mm_wr(arr_d + (uint64_t)(base + i) * 4u, &zero, 4);
                    if (has_alt) mm_wr(arr_d + (uint64_t)(alt_base + i) * 4u, &zero, 4);
                }
            }
            mm_set_is_get_flag(g, actor);
            snprintf(msg, msg_sz, "Added to pouch (slot %u)", (unsigned)(i + 1u));
            return 1;
        }
    }

    snprintf(msg, msg_sz, "That pouch has no free slot");
    return 0;
}

static int mm_pack_unlock_armor(uint64_t g, uint32_t part, char *msg, size_t msg_sz) {
    const uint32_t slots = 150u;
    const uint32_t base = part * slots;
    uint64_t names_data = 0, color_data = 0;
    uint32_t names_cnt = 0, color_cnt = 0;
    if (!mm_gd_strarr(g, "Pouch.Armor.Content.Name", &names_data, &names_cnt) || names_cnt < 2u * slots) {
        snprintf(msg, msg_sz, "Armor pouch table unavailable");
        return 0;
    }
    int has_color = mm_gd_intarr(g, "Pouch.Armor.Content.ColorVariation", &color_data, &color_cnt) &&
                    color_cnt >= 2u * slots;

    char existing[150][64];
    int free_slots[150];
    uint32_t free_n = 0;
    memset(existing, 0, sizeof existing);
    for (uint32_t i = 0; i < slots; i++) {
        if (mm_read_strarr_slot(names_data, base + i, existing[i], NULL, NULL) &&
            (existing[i][0] == '\0' || !strcmp(existing[i], "None"))) {
            free_slots[free_n++] = (int)i;
        }
    }

    uint32_t added = 0, owned = 0, full = 0, fi = 0;
    for (unsigned k = 0; k < MM_PACK_ARMOR_COUNT; k++) {
        const char *actor = MM_PACK_ARMOR[k];
        int found = 0;
        for (uint32_t i = 0; i < slots; i++) {
            if (!strcmp(existing[i], actor)) { found = 1; break; }
        }
        if (found) { owned++; continue; }
        if (fi >= free_n) { full = 1; break; }
        uint32_t slot = (uint32_t)free_slots[fi++];
        char cur[64], zbuf[64];
        uint64_t buf = 0;
        int32_t cap = 0;
        size_t alen = strlen(actor);
        if (!mm_read_strarr_slot(names_data, base + slot, cur, &buf, &cap) || (size_t)cap <= alen) continue;
        memset(zbuf, 0, sizeof zbuf);
        memcpy(zbuf, actor, alen + 1);
        if (!mm_wr(buf, zbuf, alen + 1)) continue;
        if (has_color) {
            uint32_t def_col = MM_ARMOR_DEFAULT_COLOR;
            mm_wr(color_data + (uint64_t)(base + slot) * 4u, &def_col, 4);
        }
        /* Mirror into the opposite double-buffer partition so swaps/reloads keep the new piece. */
        uint32_t alt_base = (1u - part) * slots;
        char alt_cur[64];
        uint64_t alt_buf = 0;
        int32_t alt_cap = 0;
        if (mm_read_strarr_slot(names_data, alt_base + slot, alt_cur, &alt_buf, &alt_cap) &&
            (alt_cur[0] == '\0' || !strcmp(alt_cur, "None")) && (size_t)alt_cap > alen) {
            mm_wr(alt_buf, zbuf, alen + 1);
            if (has_color) {
                uint32_t def_col = MM_ARMOR_DEFAULT_COLOR;
                mm_wr(color_data + (uint64_t)(alt_base + slot) * 4u, &def_col, 4);
            }
        }
        snprintf(existing[slot], sizeof existing[slot], "%s", actor);
        mm_set_is_get_flag(g, actor);
        added++;
    }
    if (full) {
        snprintf(msg, msg_sz, "Armor: +%u added, %u owned (pouch full)", (unsigned)added, (unsigned)owned);
    } else {
        snprintf(msg, msg_sz, "Armor: +%u added (%u already owned). Save & reload!", (unsigned)added, (unsigned)owned);
    }
    return added > 0 || owned > 0;
}

static int mm_pack_set_stack_cat(
        uint64_t g, uint32_t part, const char *pouch_cat, const char *label,
        const ModPackItem *items, unsigned count, uint32_t slots, char *msg, size_t msg_sz) {
    if (slots > 255u) return 0;
    char name_flag[96], stock_flag[96];
    snprintf(name_flag, sizeof name_flag, "Pouch.%s.Content.Name", pouch_cat);
    snprintf(stock_flag, sizeof stock_flag, "Pouch.%s.Content.StockNum", pouch_cat);
    uint64_t names_data = 0, stock_data = 0;
    uint32_t names_cnt = 0, stock_cnt = 0;
    if (!mm_gd_strarr(g, name_flag, &names_data, &names_cnt) || names_cnt < 2u * slots ||
        !mm_gd_intarr(g, stock_flag, &stock_data, &stock_cnt) || stock_cnt < 2u * slots) {
        snprintf(msg, msg_sz, "%s pouch table unavailable", label);
        return 0;
    }

    const uint32_t base = part * slots;
    const uint32_t alt_base = (1u - part) * slots;
    char existing[255][64];
    char alt_existing[255][64];
    int free_slots[255];
    uint32_t free_n = 0;
    memset(existing, 0, sizeof existing);
    memset(alt_existing, 0, sizeof alt_existing);
    for (uint32_t i = 0; i < slots; i++) {
        if (mm_read_strarr_slot(names_data, base + i, existing[i], NULL, NULL) &&
            (existing[i][0] == '\0' || !strcmp(existing[i], "None"))) {
            free_slots[free_n++] = (int)i;
        }
        mm_read_strarr_slot(names_data, alt_base + i, alt_existing[i], NULL, NULL);
    }

    uint32_t updated = 0, added = 0, skipped_full = 0, fi = 0;
    for (unsigned k = 0; k < count; k++) {
        const char *actor = items[k].actor;
        int32_t max_stack = (!strcmp(actor, "Item_Ore_M") || !strcmp(actor, "Item_Ore_L") ||
                             !strcmp(actor, "Energy_Material_01")) ? 999999 : 999;
        int32_t target = items[k].target;
        if (target < 1) target = 1;
        if (target > max_stack) target = max_stack;

        int found_idx = -1;
        for (uint32_t i = 0; i < slots; i++) {
            if (!strcmp(existing[i], actor)) { found_idx = (int)i; break; }
        }
        if (found_idx >= 0) {
            int32_t cur_stock = 0;
            uint64_t saddr = stock_data + (uint64_t)(base + (uint32_t)found_idx) * 4u;
            if (mm_rd(saddr, &cur_stock, 4) && cur_stock < target) {
                if (mm_wr(saddr, &target, 4)) updated++;
            }
            for (uint32_t j = 0; j < slots; j++) {
                if (!strcmp(alt_existing[j], actor)) {
                    int32_t alt_stock = 0;
                    uint64_t aaddr = stock_data + (uint64_t)(alt_base + j) * 4u;
                    if (mm_rd(aaddr, &alt_stock, 4) && alt_stock < target) mm_wr(aaddr, &target, 4);
                    break;
                }
            }
            mm_set_is_get_flag(g, actor);
            continue;
        }
        if (fi >= free_n) { skipped_full++; continue; }
        uint32_t slot = (uint32_t)free_slots[fi++];
        char cur[64], zbuf[64];
        uint64_t buf = 0;
        int32_t cap = 0;
        size_t alen = strlen(actor);
        if (!mm_read_strarr_slot(names_data, base + slot, cur, &buf, &cap) || (size_t)cap <= alen) continue;
        memset(zbuf, 0, sizeof zbuf);
        memcpy(zbuf, actor, alen + 1);
        if (!mm_wr(buf, zbuf, alen + 1)) continue;
        mm_wr(stock_data + (uint64_t)(base + slot) * 4u, &target, 4);
        /* Mirror new slot into the opposite partition as well. */
        char alt_cur[64];
        uint64_t alt_buf = 0;
        int32_t alt_cap = 0;
        if (mm_read_strarr_slot(names_data, alt_base + slot, alt_cur, &alt_buf, &alt_cap) &&
            (alt_cur[0] == '\0' || !strcmp(alt_cur, "None")) && (size_t)alt_cap > alen) {
            mm_wr(alt_buf, zbuf, alen + 1);
            mm_wr(stock_data + (uint64_t)(alt_base + slot) * 4u, &target, 4);
            snprintf(alt_existing[slot], sizeof alt_existing[slot], "%s", actor);
        }
        snprintf(existing[slot], sizeof existing[slot], "%s", actor);
        mm_set_is_get_flag(g, actor);
        added++;
    }
    if (skipped_full) {
        snprintf(msg, msg_sz, "%s: +%u added, %u raised (%u no slot)",
                 label, (unsigned)added, (unsigned)updated, (unsigned)skipped_full);
    } else {
        snprintf(msg, msg_sz, "%s: +%u added, %u raised. Save & reload!",
                 label, (unsigned)added, (unsigned)updated);
    }
    return 1;
}

static int mm_pack_unlock_map(uint64_t g, char *msg, size_t msg_sz) {
    uint32_t enum_n = 0, enum_cap = 0, bool_n = 0, bool_cap = 0;
    if (!mm_gd_table_valid(g, MM_GD_T_ENUM, &enum_n, &enum_cap) ||
        !mm_gd_table_valid(g, MM_GD_T_BOOL, &bool_n, &bool_cap)) {
        fprintf(stderr, "[modmenu] unlock_map refused: enum=%u/%u bool=%u/%u\n",
                (unsigned)enum_n, (unsigned)enum_cap, (unsigned)bool_n, (unsigned)bool_cap);
        snprintf(msg, msg_sz, "Map table unavailable (enum %u, bool %u)", (unsigned)enum_n, (unsigned)bool_n);
        return 0;
    }

    uint32_t shrines_opened = 0, roots_opened = 0, bools_set = 0, bools_found = 0;

    for (unsigned i = 0; i < MM_MAP_SHRINE_ENUMS_COUNT; i++) {
        uint64_t e = mm_gd_lookup(g, MM_GD_T_ENUM, MM_GD_T_ENUM_STRIDE, MM_MAP_SHRINE_ENUMS[i]);
        if (!e) continue;
        uint32_t cur = 0;
        if (!mm_rd(e + MM_GD_T_ENUM_VAL, &cur, 4)) continue;
        /* Only promote Hidden/Appear -> Open; preserve Enter and Clear! */
        if (cur == MM_ENUM_HIDDEN || cur == MM_ENUM_APPEAR) {
            uint32_t val = MM_ENUM_OPEN;
            if (mm_wr(e + MM_GD_T_ENUM_VAL, &val, 4)) shrines_opened++;
        }
    }

    for (unsigned i = 0; i < MM_MAP_LIGHTROOT_ENUMS_COUNT; i++) {
        uint64_t e = mm_gd_lookup(g, MM_GD_T_ENUM, MM_GD_T_ENUM_STRIDE, MM_MAP_LIGHTROOT_ENUMS[i]);
        if (!e) continue;
        uint32_t cur = 0;
        if (!mm_rd(e + MM_GD_T_ENUM_VAL, &cur, 4)) continue;
        if (cur != MM_ENUM_OPEN) {
            uint32_t val = MM_ENUM_OPEN;
            if (mm_wr(e + MM_GD_T_ENUM_VAL, &val, 4)) roots_opened++;
        }
    }

    for (unsigned i = 0; i < MM_MAP_BOOLS_COUNT; i++) {
        uint64_t e = mm_gd_lookup(g, MM_GD_T_BOOL, MM_GD_T_BOOL_STRIDE, MM_MAP_BOOLS[i]);
        if (!e) continue;
        uint8_t cur = 0;
        if (!mm_rd(e + MM_GD_T_BOOL_VAL, &cur, 1)) continue;
        bools_found++;
        if (!(cur & 1u)) {
            uint8_t val = (uint8_t)(cur | 1u);
            if (mm_wr(e + MM_GD_T_BOOL_VAL, &val, 1)) bools_set++;
        }
    }

    fprintf(stderr, "[modmenu] unlock_map: enum=%u/%u bool=%u/%u shrines=+%u roots=+%u bools=+%u/%u\n",
            (unsigned)enum_n, (unsigned)enum_cap, (unsigned)bool_n, (unsigned)bool_cap,
            (unsigned)shrines_opened, (unsigned)roots_opened, (unsigned)bools_set, (unsigned)bools_found);
    snprintf(msg, msg_sz, "Map: +%u shrines, +%u roots, +%u/%u flags. Save & reload!",
             (unsigned)shrines_opened, (unsigned)roots_opened, (unsigned)bools_set, (unsigned)bools_found);
    return 1;
}

static int mm_exec_grant_pack(uintptr_t main_base, const char *pack_key, char *msg, size_t msg_sz) {
    if (!mm_guard_v143(main_base)) {
        snprintf(msg, msg_sz, "1.4.3 GameData guard check failed");
        return 0;
    }
    uint64_t g = mm_gd_mgr(main_base);
    uint32_t part = 0;
    if (!g || !mm_pouch_part(main_base, &part)) {
        snprintf(msg, msg_sz, "Load a save first");
        return 0;
    }
    if (!pack_key) {
        snprintf(msg, msg_sz, "Invalid pack");
        return 0;
    }
    if (!strcmp(pack_key, "armor")) {
        return mm_pack_unlock_armor(g, part, msg, msg_sz);
    }
    if (!strcmp(pack_key, "materials")) {
        return mm_pack_set_stack_cat(g, part, "Material", "Materials",
                                     MM_PACK_MATERIALS, MM_PACK_MATERIALS_COUNT, 255u, msg, msg_sz);
    }
    if (!strcmp(pack_key, "zonai")) {
        return mm_pack_set_stack_cat(g, part, "SpecialParts", "Zonai",
                                     MM_PACK_ZONAI, MM_PACK_ZONAI_COUNT, 30u, msg, msg_sz);
    }
    if (!strcmp(pack_key, "keyitems")) {
        return mm_pack_set_stack_cat(g, part, "KeyItem", "Key Items (3)",
                                     MM_PACK_KEY_ITEMS, MM_PACK_KEY_ITEMS_COUNT, 100u, msg, msg_sz);
    }
    if (!strcmp(pack_key, "map")) {
        return mm_pack_unlock_map(g, msg, msg_sz);
    }
    if (!strcmp(pack_key, "autobuild")) {
        int ok = mm_set_is_get_flag(g, "Obj_AutoBuilder");
        snprintf(msg, msg_sz, "%s", ok
                ? "Autobuild unlocked! Save & reload to refresh the ability wheel."
                : "Could not find IsGet.Obj_AutoBuilder flag");
        return ok;
    }
    if (!strcmp(pack_key, "vehicle_kit")) {
        return mm_pack_set_stack_cat(g, part, "SpecialParts", "Vehicle Kit",
                                     MM_PACK_VEHICLE_KIT, MM_PACK_VEHICLE_KIT_COUNT, 30u, msg, msg_sz);
    }
    snprintf(msg, msg_sz, "Unknown pack: %s", pack_key);
    return 0;
}

static void mm_tick_battery_refill(uintptr_t main_base) {
    if (!mm_guard_battery_v143(main_base)) return;
    uint64_t (*fn_bool)(uint64_t) = (uint64_t (*)(uint64_t))(uintptr_t)(main_base + MM_F_FLAG_BOOL);
    if (!(fn_bool(MM_BATTERY_OWNED) & 0xffu)) return;
    uint64_t player = 0;
    if (!mm_rd(main_base + MM_PLAYER_SLOT, &player, 8) || !player) return;
    uint64_t (*fn_comp)(uint64_t, uint64_t) = (uint64_t (*)(uint64_t, uint64_t))(uintptr_t)(main_base + MM_F_COMPONENT);
    uint64_t (*fn_btype)(void) = (uint64_t (*)(void))(uintptr_t)(main_base + MM_F_BATTERY_TYPE);
    uint64_t comp = fn_comp(player, MM_BATTERY_COMPONENT);
    if (!comp) return;
    uint64_t vtbl = 0, query = 0;
    if (!mm_rd(comp, &vtbl, 8) || !vtbl || !mm_rd(vtbl, &query, 8)) return;
    if (!query || query < main_base || query >= main_base + MM_MAIN_TEXT) return;
    uint64_t battery = ((uint64_t (*)(uint64_t, uint64_t))(uintptr_t)query)(comp, fn_btype());
    if (!battery) return;
    uint64_t (*fn_refill)(uint64_t, uint64_t) = (uint64_t (*)(uint64_t, uint64_t))(uintptr_t)(main_base + MM_F_REFILL);
    fn_refill(battery, 1u);
}

static void mm_tick_life_and_gloom(uintptr_t main_base, int lock_health, int lock_no_gloom) {
    if ((!lock_health && !lock_no_gloom) || !mm_guard_v143(main_base)) return;
    uint64_t g = mm_gd_mgr(main_base);
    if (!g) return;
    uint64_t break_addr = mm_gd_int_addr(g, "PlayerStatus.BreakLife");
    int32_t break_life = 0;
    if (break_addr && mm_rd(break_addr, &break_life, 4)) {
        if (lock_no_gloom && break_life > 0) {
            int32_t zero = 0;
            if (mm_wr(break_addr, &zero, 4)) break_life = 0;
        }
    }
    if (lock_health) {
        uint64_t max_addr = mm_gd_int_addr(g, "PlayerStatus.MaxLife");
        uint64_t life_addr = mm_gd_int_addr(g, "PlayerStatus.Life");
        int32_t max_life = 0, life = 0;
        if (max_addr && life_addr && mm_rd(max_addr, &max_life, 4) && mm_rd(life_addr, &life, 4) && max_life >= 4) {
            int32_t avail = max_life - (break_life > 0 ? break_life : 0);
            if (avail < 4) avail = 4;
            if (life < avail) {
                mm_wr(life_addr, &avail, 4);
            }
        }
    }
}

static void mm_tick_durability_cat(
        uint64_t g, uint32_t part, const char *pouch_cat, const char *name_suffix,
        const char *life_suffix, uint32_t slots, ModDurTrack *track) {
    char nflag[96], lflag[96];
    snprintf(nflag, sizeof nflag, "Pouch.%s.%s", pouch_cat, name_suffix);
    snprintf(lflag, sizeof lflag, "Pouch.%s.%s", pouch_cat, life_suffix);
    uint64_t ndata = 0, ldata = 0;
    uint32_t ncnt = 0, lcnt = 0;
    if (!mm_gd_strarr(g, nflag, &ndata, &ncnt) || !mm_gd_intarr(g, lflag, &ldata, &lcnt)) return;
    if (ncnt < 2u * slots || lcnt < 2u * slots) return;
    uint32_t base = part * slots;
    for (uint32_t i = 0; i < slots; i++) {
        char name[64];
        if (!mm_read_strarr_slot(ndata, base + i, name, NULL, NULL) || name[0] == '\0' || !strcmp(name, "None")) {
            track[i].name_hash = 0;
            track[i].peak_life = 0;
            continue;
        }
        int32_t life = 0;
        uint64_t laddr = ldata + (uint64_t)(base + i) * 4u;
        if (!mm_rd(laddr, &life, 4) || life <= 0) continue;
        uint32_t nh = companion_hash(name);
        if (track[i].name_hash != nh || life > track[i].peak_life) {
            track[i].name_hash = nh;
            track[i].peak_life = life;
        } else if (life < track[i].peak_life) {
            mm_wr(laddr, &track[i].peak_life, 4);
        }
    }
}

static void mm_tick_unbreakable(uintptr_t main_base) {
    if (!mm_guard_v143(main_base)) return;
    uint64_t g = mm_gd_mgr(main_base);
    uint32_t part = 0;
    if (!g || !mm_pouch_part(main_base, &part)) return;
    mm_tick_durability_cat(g, part, "Weapon", "Content.Name", "Content.Life", 20u, g_dur_weapons);
    mm_tick_durability_cat(g, part, "Weapon", "Content.Combined.Name", "Content.Combined.Life", 20u, g_dur_combined);
    mm_tick_durability_cat(g, part, "Bow", "Content.Name", "Content.Life", 14u, g_dur_bows);
    mm_tick_durability_cat(g, part, "Shield", "Content.Name", "Content.Life", 20u, g_dur_shields);
}

extern int runtime_android_button_a_held(void);
static _Atomic int g_glide_applied = 0;
static _Atomic int g_glide_supported = -1;
static int mm_set_glider_speed(int enable);

static void mm_sync_glider_speed(int want) {
    if (atomic_load_explicit(&g_glide_supported, memory_order_acquire) == 0) return;
    if (atomic_load_explicit(&g_glide_applied, memory_order_acquire) == (want ? 1 : 0)) return;
    mm_set_glider_speed(want ? 1 : 0);
}

static void mm_update_pending_flag_locked(void) {
    int req = g_mod_req.active && !g_mod_req.done;
    int tick_locks = g_mod.lock_health || g_mod.lock_no_gloom ||
                     g_mod.lock_battery || g_mod.lock_unbreakable_weapons;
    int glide = g_mod.tweak_fast_glide;
    atomic_store_explicit(&g_mod_req_pending, req, memory_order_release);
    atomic_store_explicit(&g_mod_tick_locks, tick_locks, memory_order_release);
    atomic_store_explicit(&g_mod_fast_glide, glide, memory_order_release);
    mod_menu_set_pending(req || tick_locks || glide);
}

static struct {
    int settled;
    uint64_t last_ms;
    uint64_t settle_ms;
    uint64_t settle_frame;
    uint64_t actor;
    unsigned part;
} g_mod_world;

static int mm_gd_arr_ex(uint64_t g, uint32_t table_off, uint32_t stride, uint32_t cnt_off, uint32_t data_off,
                        const char *flag_name, uint64_t *data_out, uint32_t *count_out) {
    uint64_t e = mm_gd_lookup(g, table_off, stride, companion_hash(flag_name));
    if (!e) return 0;
    uint32_t cnt = 0;
    uint64_t data = 0;
    if (!mm_rd(e + cnt_off, &cnt, 4) || !mm_rd(e + data_off, &data, 8)) return 0;
    if (!data || !cnt || cnt > 4096u) return 0;
    *data_out = data;
    *count_out = cnt;
    return 1;
}

static uint32_t mm_stamp_layer_hash(int idx) {
    if (idx == 1) return companion_hash("Sky");
    if (idx == 2) return companion_hash("Underground"); /* stamps spell it Underground */
    return companion_hash("Ground");
}

static uint32_t mm_stamp_icon_hash(int idx) {
    static const char *const NAMES[] = {
        "Invalid", "Sword", "Pot", "Human", "Rhombus", "Heart", "Star", "TreasureBox", "Skull", "Leaf", "Ore"
    };
    if (idx < 0 || idx > 10) return companion_hash("Skull");
    return companion_hash(NAMES[idx]);
}

/* Reads/updates TotK 1.4.3 MapData.IconData.StampData.{Pos,Type,Layer} (300 slots max).
   Runs on the game's frame-end thread after mm_guard_v143(main_base). */
static int mm_exec_map_stamps(uintptr_t main_base, int mode, int req_count,
                              const float *xz, const uint32_t *layers, const uint32_t *icons,
                              int *out_added, int *out_skipped, int *out_used, int *out_total,
                              char *msg, size_t msg_sz) {
    *out_added = 0; *out_skipped = 0; *out_used = 0; *out_total = 0;
    if (!mm_guard_v143(main_base)) {
        snprintf(msg, msg_sz, "1.4.3 GameData guard check failed");
        return 0;
    }
    uint64_t g = mm_gd_mgr(main_base);
    if (!g) {
        snprintf(msg, msg_sz, "Load a save in-game first");
        return 0;
    }
    uint64_t pos_d = 0, type_d = 0, layer_d = 0;
    uint32_t pos_c = 0, type_c = 0, layer_c = 0;
    if (!mm_gd_arr_ex(g, MM_GD_T_VEC2ARR, MM_GD_T_VEC2ARR_STRIDE, MM_GD_T_VEC2ARR_CNT, MM_GD_T_VEC2ARR_DATA,
                      "MapData.IconData.StampData.Pos", &pos_d, &pos_c) ||
        !mm_gd_arr_ex(g, MM_GD_T_ENUMARR, MM_GD_T_ENUMARR_STRIDE, MM_GD_T_ENUMARR_CNT, MM_GD_T_ENUMARR_DATA,
                      "MapData.IconData.StampData.Type", &type_d, &type_c) ||
        !mm_gd_arr_ex(g, MM_GD_T_ENUMARR, MM_GD_T_ENUMARR_STRIDE, MM_GD_T_ENUMARR_CNT, MM_GD_T_ENUMARR_DATA,
                      "MapData.IconData.StampData.Layer", &layer_d, &layer_c)) {
        snprintf(msg, msg_sz, "Map stamp table unavailable on this build");
        return 0;
    }
    uint32_t n = pos_c;
    if (type_c < n) n = type_c;
    if (layer_c < n) n = layer_c;
    if (n > MM_STAMP_MAX) n = MM_STAMP_MAX;
    if (!n) {
        snprintf(msg, msg_sz, "Map stamp table empty");
        return 0;
    }

    float cur_pos[MM_STAMP_MAX * 2];
    uint32_t cur_type[MM_STAMP_MAX];
    uint32_t cur_layer[MM_STAMP_MAX];
    if (!mm_rd(pos_d, cur_pos, 8ull * n) ||
        !mm_rd(type_d, cur_type, 4ull * n) ||
        !mm_rd(layer_d, cur_layer, 4ull * n)) {
        snprintf(msg, msg_sz, "Could not read map stamp arrays");
        return 0;
    }

    uint32_t inv_h = companion_hash("Invalid");
    uint32_t ground_h = companion_hash("Ground");
    int used = 0;
    for (uint32_t i = 0; i < n; i++) {
        if (cur_type[i] != inv_h && cur_type[i] != 0u) used++;
    }

    if (mode == 3) {
        *out_used = used;
        *out_total = (int)n;
        snprintf(msg, msg_sz, "Stamps: %d / %d used", used, (int)n);
        return 1;
    }

    if (mode == 2) {
        int cleared = 0;
        float zero2[2] = {0.0f, 0.0f};
        for (uint32_t i = 0; i < n; i++) {
            if (cur_type[i] != inv_h && cur_type[i] != 0u) {
                mm_wr(pos_d + 8ull * i, zero2, 8);
                mm_wr(type_d + 4ull * i, &inv_h, 4);
                mm_wr(layer_d + 4ull * i, &ground_h, 4);
                cleared++;
            }
        }
        *out_added = cleared;
        *out_used = 0;
        *out_total = (int)n;
        snprintf(msg, msg_sz, "Cleared all %d map stamps (0/%d used)", cleared, (int)n);
        return 1;
    }

    if (mode == 1) {
        int cleared = 0;
        float zero2[2] = {0.0f, 0.0f};
        for (int r = 0; r < req_count; r++) {
            float tx = xz[2 * r], tz = xz[2 * r + 1];
            uint32_t lh = layers[r];
            for (uint32_t i = 0; i < n; i++) {
                if (cur_type[i] == inv_h || cur_type[i] == 0u) continue;
                if (cur_layer[i] != lh) continue;
                float dx = cur_pos[2 * i] - tx, dz = cur_pos[2 * i + 1] - tz;
                if (dx * dx + dz * dz <= 625.0f) {
                    cur_pos[2 * i] = 0.0f; cur_pos[2 * i + 1] = 0.0f;
                    cur_type[i] = inv_h; cur_layer[i] = ground_h;
                    mm_wr(pos_d + 8ull * i, zero2, 8);
                    mm_wr(type_d + 4ull * i, &inv_h, 4);
                    mm_wr(layer_d + 4ull * i, &ground_h, 4);
                    cleared++; used--;
                }
            }
        }
        if (used < 0) used = 0;
        *out_added = cleared;
        *out_used = used;
        *out_total = (int)n;
        snprintf(msg, msg_sz, "Removed %d mod stamps (%d/%d used)", cleared, used, (int)n);
        return 1;
    }

    /* mode == 0: add stamps into free Invalid slots, deduplicating within 25m on same layer. */
    int added = 0, skipped = 0, full_hit = 0;
    for (int r = 0; r < req_count; r++) {
        float tx = xz[2 * r], tz = xz[2 * r + 1];
        uint32_t lh = layers[r];
        uint32_t ih = icons[r];
        if (!ih || ih == inv_h) continue;
        int dup = 0;
        for (uint32_t i = 0; i < n; i++) {
            if (cur_type[i] == inv_h || cur_type[i] == 0u) continue;
            if (cur_layer[i] != lh) continue;
            float dx = cur_pos[2 * i] - tx, dz = cur_pos[2 * i + 1] - tz;
            if (dx * dx + dz * dz <= 625.0f) { dup = 1; break; }
        }
        if (dup) { skipped++; continue; }
        int free_slot = -1;
        for (uint32_t i = 0; i < n; i++) {
            if (cur_type[i] == inv_h || cur_type[i] == 0u) { free_slot = (int)i; break; }
        }
        if (free_slot < 0) { full_hit = 1; skipped++; continue; }
        float p2[2] = {tx, tz};
        if (mm_wr(pos_d + 8ull * (uint32_t)free_slot, p2, 8) &&
            mm_wr(layer_d + 4ull * (uint32_t)free_slot, &lh, 4) &&
            mm_wr(type_d + 4ull * (uint32_t)free_slot, &ih, 4)) {
            cur_pos[2 * free_slot] = tx;
            cur_pos[2 * free_slot + 1] = tz;
            cur_layer[free_slot] = lh;
            cur_type[free_slot] = ih;
            added++; used++;
        } else {
            skipped++;
        }
    }
    *out_added = added;
    *out_skipped = skipped;
    *out_used = used;
    *out_total = (int)n;
    if (full_hit) {
        snprintf(msg, msg_sz, "Map full (%d/%d): added %d, %d skipped. Clear Mod to free slots.", used, (int)n, added, skipped);
    } else if (added == 0 && skipped > 0) {
        snprintf(msg, msg_sz, "Already marked (%d skipped, %d/%d used)", skipped, used, (int)n);
    } else {
        snprintf(msg, msg_sz, "Marked +%d on Purah Pad map (%d/%d used)", added, used, (int)n);
    }
    return 1;
}

static int mm_world_settled(uintptr_t main_base, uint64_t frame, int *pause_menu_out) {
    CompanionView v;
    memset(&v, 0, sizeof v);
    int ready = companion_view(main_base, host_safe_read, -1, 0, &v) &&
                v.status && strcmp(v.status, "ready") == 0 &&
                v.receiver != -1 && !v.loading && !v.event &&
                ((v.player_flags & 1u) != 0u);
    uint64_t now = runtime_now_ns() / 1000000u;
    if (!ready || !g_mod_world.settled ||
        v.actor != g_mod_world.actor || v.part != g_mod_world.part ||
        (g_mod_world.last_ms && now - g_mod_world.last_ms > 1000u)) {
        if (v.actor != g_mod_world.actor || v.part != g_mod_world.part) {
            memset(g_dur_weapons, 0, sizeof g_dur_weapons);
            memset(g_dur_combined, 0, sizeof g_dur_combined);
            memset(g_dur_bows, 0, sizeof g_dur_bows);
            memset(g_dur_shields, 0, sizeof g_dur_shields);
        }
        g_mod_world.settled = ready;
        g_mod_world.settle_ms = now;
        g_mod_world.settle_frame = frame;
        g_mod_world.actor = v.actor;
        g_mod_world.part = v.part;
    }
    g_mod_world.last_ms = now;
    if (pause_menu_out) *pause_menu_out = ready ? v.pause_menu : 1;
    if (!ready) return 0;
    if (now - g_mod_world.settle_ms < 1000u || frame - g_mod_world.settle_frame < 20u) return 0;
    return 1;
}

static void mod_menu_tick(uintptr_t main_base, uint64_t frame) {
    if (!main_base || runtime_android_game_paused() || runtime_fs_save_busy()) {
        mm_sync_glider_speed(0);
        return;
    }

    int fast_glide = atomic_load_explicit(&g_mod_fast_glide, memory_order_acquire);
    int req_pending = atomic_load_explicit(&g_mod_req_pending, memory_order_acquire);
    int tick_locks = atomic_load_explicit(&g_mod_tick_locks, memory_order_acquire);
    uint32_t *mc_now = atomic_load_explicit(&g_mc_flags, memory_order_acquire);
    int need_mc_sync = mc_now && atomic_load_explicit(&g_mc_synced, memory_order_acquire) != mc_now;
    int do_lock_tick = tick_locks && ((frame % 10u) == 0u);

    if (!req_pending && !need_mc_sync) {
        /* MyNXCheats №19 gates 0x02D01D70 on holding A (button bit 0). Never leave it forced on during normal jumps. */
        mm_sync_glider_speed(fast_glide && runtime_android_button_a_held());
        if (!do_lock_tick) return;
    }

    pthread_mutex_lock(&g_mod_mu);
    if (g_mod_req.active && !g_mod_req.done) {
        ModMenuReq req = g_mod_req;
        int sm = g_stamp_req.mode, sc = g_stamp_req.count;
        static float s_xz[MM_STAMP_MAX * 2];
        static uint32_t s_layer[MM_STAMP_MAX], s_icon[MM_STAMP_MAX];
        if (req.kind == 4 && sc > 0) {
            if (sc > (int)MM_STAMP_MAX) sc = (int)MM_STAMP_MAX;
            memcpy(s_xz, g_stamp_req.xz, sizeof(float) * 2u * (size_t)sc);
            memcpy(s_layer, g_stamp_req.layer, sizeof(uint32_t) * (size_t)sc);
            memcpy(s_icon, g_stamp_req.icon, sizeof(uint32_t) * (size_t)sc);
        }
        pthread_mutex_unlock(&g_mod_mu);

        int ok = 0, rupees = 0;
        int s_add = 0, s_skip = 0, s_used = 0, s_tot = 0;
        char msg[160] = {0};
        if (req.kind == 1) {
            ok = mm_exec_rupees(main_base, req.delta, req.set_max, &rupees, msg, sizeof msg);
        } else if (req.kind == 2) {
            ok = mm_exec_add_item(main_base, req.category, req.actor, req.count, msg, sizeof msg);
        } else if (req.kind == 3) {
            ok = mm_exec_grant_pack(main_base, req.category, msg, sizeof msg);
        } else if (req.kind == 4) {
            ok = mm_exec_map_stamps(main_base, sm, sc, s_xz, s_layer, s_icon,
                                    &s_add, &s_skip, &s_used, &s_tot, msg, sizeof msg);
        }

        pthread_mutex_lock(&g_mod_mu);
        if (g_mod_req.active && g_mod_req.kind == req.kind) {
            g_mod_req.done = 1;
            g_mod_req.active = 0;
            g_mod_req.ok = ok;
            g_mod_req.out_rupees = rupees;
            if (req.kind == 4) {
                g_stamp_req.out_added = s_add;
                g_stamp_req.out_skipped = s_skip;
                g_stamp_req.out_used = s_used;
                g_stamp_req.out_total = s_tot;
            }
            snprintf(g_mod_req.message, sizeof g_mod_req.message, "%s", msg);
            pthread_cond_broadcast(&g_mod_cv);
        }
    }

    int bat = g_mod.lock_battery;
    int hp = g_mod.lock_health;
    int gloom = g_mod.lock_no_gloom;
    int dur = g_mod.lock_unbreakable_weapons;
    fast_glide = g_mod.tweak_fast_glide;
    mc_now = atomic_load_explicit(&g_mc_flags, memory_order_acquire);
    if (mc_now && atomic_load_explicit(&g_mc_synced, memory_order_relaxed) != mc_now) {
        mc_set_flag(MC_FLAG_HEALTH, (uint32_t)g_mod.lock_health);
        mc_set_flag(MC_FLAG_NO_GLOOM, (uint32_t)g_mod.lock_no_gloom);
        mc_set_flag(MC_FLAG_STAMINA, (uint32_t)g_mod.lock_stamina);
        mc_set_flag(MC_FLAG_BATTERY, (uint32_t)g_mod.lock_battery);
        mc_set_flag(MC_FLAG_UNBREAKABLE, (uint32_t)g_mod.lock_unbreakable_weapons);
        mc_set_flag(MC_FLAG_ZONAI_DUR, (uint32_t)g_mod.lock_zonai_durability);
        int dm = g_mod.damage_mult;
        mc_set_flag(MC_FLAG_DMG_MULT, dm == 1 ? 0u : (uint32_t)dm);
        mc_set_flag(MC_FLAG_SPEED2X, (uint32_t)g_mod.tweak_move_speed);
        mc_set_flag(MC_FLAG_HIGH_JUMP, (uint32_t)g_mod.tweak_high_jump);
        mc_set_flag(MC_FLAG_NO_FOG, (uint32_t)g_mod.tweak_no_fog);
        atomic_store_explicit(&g_mc_synced, mc_now, memory_order_release);
    }
    mm_update_pending_flag_locked();
    pthread_mutex_unlock(&g_mod_mu);

    /* MyNXCheats №19 gates 0x02D01D70 on holding A (button bit 0). Never leave it forced on during normal jumps. */
    mm_sync_glider_speed(fast_glide && runtime_android_button_a_held());

    if (!bat && !hp && !gloom && !dur) return;
    if ((frame % 10u) != 0u) return;

    int pause_menu = 1;
    if (!mm_world_settled(main_base, frame, &pause_menu)) return;

    if (bat && !pause_menu) {
        unsigned bat_period = mc_flag_supported(MC_FLAG_BATTERY) ? 30u : 10u;
        if ((frame % bat_period) == 0u) mm_tick_battery_refill(main_base);
    }
    if (hp || gloom) mm_tick_life_and_gloom(main_base, hp, gloom);
    if (dur) mm_tick_unbreakable(main_base);
}

static int mm_dispatch_req(int kind, int delta, int set_max, const char *cat, const char *actor, int count,
                           int *ok_out, int *rupees_out, char *msg_out, size_t msg_sz) {
    uintptr_t main_base = (uintptr_t)runtime_module_base("main");
    if (!main_base || !mm_is_game_ready(main_base)) {
        snprintf(msg_out, msg_sz, "Load a save in-game first");
        *ok_out = 0;
        return 0;
    }

    pthread_mutex_lock(&g_mod_mu);
    memset(&g_mod_req, 0, sizeof g_mod_req);
    g_mod_req.active = 1;
    g_mod_req.kind = kind;
    g_mod_req.delta = delta;
    g_mod_req.set_max = set_max;
    if (cat) snprintf(g_mod_req.category, sizeof g_mod_req.category, "%s", cat);
    if (actor) snprintf(g_mod_req.actor, sizeof g_mod_req.actor, "%s", actor);
    g_mod_req.count = count;
    mm_update_pending_flag_locked();

    struct timespec ts;
    clock_gettime(CLOCK_REALTIME, &ts);
    ts.tv_sec += 2; /* Allow enough headroom for large bulk packs (armor/materials/map) at 15-30 fps. */
    while (!g_mod_req.done) {
        if (pthread_cond_timedwait(&g_mod_cv, &g_mod_mu, &ts) == ETIMEDOUT) break;
    }

    int completed = g_mod_req.done;
    if (completed) {
        *ok_out = g_mod_req.ok;
        *rupees_out = g_mod_req.out_rupees;
        snprintf(msg_out, msg_sz, "%s", g_mod_req.message);
        g_mod_req.active = 0;
    } else {
        g_mod_req.active = 0;
        *ok_out = 0;
        snprintf(msg_out, msg_sz, "Game busy or paused; try again in play");
    }
    mm_update_pending_flag_locked();
    pthread_mutex_unlock(&g_mod_mu);
    return completed;
}

static jstring JNICALL mod_menu_native_configure_offsets(JNIEnv *env, jclass cls, jstring json_text) {
    (void)cls;
    pthread_mutex_lock(&g_mod_mu);
    g_mod.offsets_configured = json_text != NULL ? 1 : 0;
    pthread_mutex_unlock(&g_mod_mu);
    return (*env)->NewStringUTF(env, "{\"ok\":true,\"version\":\"1.4.3\",\"build_id\":\"277178B7DBA1B6D4\"}");
}

static jstring JNICALL mod_menu_native_snapshot(JNIEnv *env, jclass cls) {
    (void)cls;
    CompanionBuf b = {0};
    uintptr_t main_base = (uintptr_t)runtime_module_base("main");
    if (!main_base || !companion_snapshot(main_base, COMPANION_FULL, host_safe_read, &b) || !b.data) {
        free(b.data);
        return (*env)->NewStringUTF(env, "{\"status\":\"starting\"}");
    }
    jstring r = (*env)->NewStringUTF(env, b.data);
    free(b.data);
    return r;
}

static jstring JNICALL mod_menu_native_add_rupees(JNIEnv *env, jclass cls, jint delta, jboolean set_max) {
    (void)cls;
    int ok = 0, rupees = 0;
    char msg[160] = {0};
    mm_dispatch_req(1, (int)delta, set_max ? 1 : 0, NULL, NULL, 0, &ok, &rupees, msg, sizeof msg);
    char json[256];
    snprintf(json, sizeof json, "{\"ok\":%s,\"stubbed\":false,\"rupees\":%d,\"message\":\"%s\"}",
             ok ? "true" : "false", rupees, msg);
    return (*env)->NewStringUTF(env, json);
}

static jstring JNICALL mod_menu_native_add_item(JNIEnv *env, jclass cls, jstring category, jstring actor, jint count) {
    (void)cls;
    const char *cat = category ? (*env)->GetStringUTFChars(env, category, NULL) : NULL;
    const char *act = actor ? (*env)->GetStringUTFChars(env, actor, NULL) : NULL;
    int ok = 0, unused = 0;
    char msg[160] = {0};
    if (cat && act && *act) {
        mm_dispatch_req(2, 0, 0, cat, act, (int)count, &ok, &unused, msg, sizeof msg);
    } else {
        snprintf(msg, sizeof msg, "Invalid item selection");
    }
    if (cat) (*env)->ReleaseStringUTFChars(env, category, cat);
    if (act) (*env)->ReleaseStringUTFChars(env, actor, act);
    char json[256];
    snprintf(json, sizeof json, "{\"ok\":%s,\"stubbed\":false,\"message\":\"%s\"}", ok ? "true" : "false", msg);
    return (*env)->NewStringUTF(env, json);
}

static jstring JNICALL mod_menu_native_grant_pack(JNIEnv *env, jclass cls, jstring pack_key) {
    (void)cls;
    const char *pk = pack_key ? (*env)->GetStringUTFChars(env, pack_key, NULL) : NULL;
    int ok = 0, unused = 0;
    char msg[160] = {0};
    if (pk && *pk) {
        mm_dispatch_req(3, 0, 0, pk, NULL, 0, &ok, &unused, msg, sizeof msg);
    } else {
        snprintf(msg, sizeof msg, "Invalid pack selection");
    }
    if (pk) (*env)->ReleaseStringUTFChars(env, pack_key, pk);
    char json[256];
    snprintf(json, sizeof json, "{\"ok\":%s,\"stubbed\":false,\"message\":\"%s\"}", ok ? "true" : "false", msg);
    return (*env)->NewStringUTF(env, json);
}

static int mm_set_glider_speed(int enable) {
    uintptr_t main_base = (uintptr_t)runtime_module_base("main");
    if (!main_base) return 0;
    const uint64_t off = 0x02D01D70u;
    const uint32_t orig_val = 0x3D088889u;  /* ~1/30 default */
    const uint32_t fast_val = 0x3F28F5C3u;  /* ~2.0x glider speed */
    uint32_t cur = 0;
    if (!mm_rd(main_base + off, &cur, 4)) return 0;
    if (cur != orig_val && cur != fast_val) {
        atomic_store_explicit(&g_glide_supported, 0, memory_order_release);
        return 0;
    }
    atomic_store_explicit(&g_glide_supported, 1, memory_order_release);
    uint32_t want = enable ? fast_val : orig_val;
    if (cur == want) {
        atomic_store_explicit(&g_glide_applied, enable ? 1 : 0, memory_order_release);
        return 1;
    }
    uintptr_t addr = main_base + off;
    uintptr_t page = addr & ~(uintptr_t)0xfffu;
    if (mprotect((void *)page, 0x1000u, PROT_READ | PROT_WRITE) != 0) return 0;
    memcpy((void *)addr, &want, 4);
    mprotect((void *)page, 0x1000u, PROT_READ);
    atomic_store_explicit(&g_glide_applied, enable ? 1 : 0, memory_order_release);
    return 1;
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
    mc_set_flag(MC_FLAG_HEALTH, (uint32_t)g_mod.lock_health);
    mc_set_flag(MC_FLAG_NO_GLOOM, (uint32_t)g_mod.lock_no_gloom);
    mc_set_flag(MC_FLAG_STAMINA, (uint32_t)g_mod.lock_stamina);
    mc_set_flag(MC_FLAG_BATTERY, (uint32_t)g_mod.lock_battery);
    mc_set_flag(MC_FLAG_UNBREAKABLE, (uint32_t)g_mod.lock_unbreakable_weapons);
    mc_set_flag(MC_FLAG_ZONAI_DUR, (uint32_t)g_mod.lock_zonai_durability);
    mm_update_pending_flag_locked();
    pthread_mutex_unlock(&g_mod_mu);
    uint32_t mask = atomic_load_explicit(&g_mc_installed_mask, memory_order_acquire);
    char json[192];
    snprintf(json, sizeof json,
             "{\"ok\":true,\"stubbed\":false,\"installedMask\":%u,\"message\":\"Locks applied live\"}",
             (unsigned)mask);
    return (*env)->NewStringUTF(env, json);
}

static jstring JNICALL mod_menu_native_set_tweaks(
        JNIEnv *env, jclass cls,
        jint damage_mult, jboolean swim2x, jboolean high_jump, jboolean fast_glide) {
    (void)cls;
    int dm = damage_mult;
    if (dm == 5) dm = 4; /* match MyNXCheats 1.4.3 exact 4x immediate (0x1E221008) */
    if (dm != 1 && dm != 2 && dm != 4 && dm != 10 && dm != 30) dm = 1;
    pthread_mutex_lock(&g_mod_mu);
    g_mod.damage_mult = dm;
    g_mod.tweak_swim2x = swim2x ? 1 : 0;
    g_mod.tweak_high_jump = high_jump ? 1 : 0;
    g_mod.tweak_fast_glide = fast_glide ? 1 : 0;
    mc_set_flag(MC_FLAG_DMG_MULT, dm == 1 ? 0u : (uint32_t)dm);
    if (g_mod.tweak_move_speed != 3 || !swim2x) {
        g_mod.tweak_move_speed = swim2x ? 2 : 1;
        mc_set_flag(MC_FLAG_SPEED2X, (uint32_t)g_mod.tweak_move_speed);
    }
    mc_set_flag(MC_FLAG_HIGH_JUMP, (uint32_t)g_mod.tweak_high_jump);
    mm_update_pending_flag_locked();
    pthread_mutex_unlock(&g_mod_mu);
    /* Always return glider float to normal until A is actually held in-game. */
    int glide_ok = mm_set_glider_speed(fast_glide && !runtime_android_game_paused() && runtime_android_button_a_held());
    char json[192];
    snprintf(json, sizeof json,
             "{\"ok\":true,\"stubbed\":false,\"glideOk\":%s,\"message\":\"Tweaks applied live\"}",
             glide_ok ? "true" : "false");
    return (*env)->NewStringUTF(env, json);
}

static jstring JNICALL mod_menu_native_set_no_fog(JNIEnv *env, jclass cls, jboolean enabled) {
    (void)cls;
    pthread_mutex_lock(&g_mod_mu);
    g_mod.tweak_no_fog = enabled ? 1 : 0;
    mc_set_flag(MC_FLAG_NO_FOG, (uint32_t)g_mod.tweak_no_fog);
    pthread_mutex_unlock(&g_mod_mu);
    int supported = mc_flag_supported(MC_FLAG_NO_FOG);
    char json[160];
    snprintf(json, sizeof json,
             "{\"ok\":%s,\"stubbed\":%s,\"message\":\"%s\"}",
             supported ? "true" : "false",
             supported ? "false" : "true",
             supported ? (enabled ? "No Fog ON live (0x67FCC4; move/reload area for haze)" : "No Fog OFF (default fog restored)")
                       : "No Fog hook did not match this build (0x67FCC4)");
    return (*env)->NewStringUTF(env, json);
}

static jstring JNICALL mod_menu_native_set_move_speed(JNIEnv *env, jclass cls, jint speed_mult) {
    (void)cls;
    int sp = (speed_mult == 2 || speed_mult == 3) ? (int)speed_mult : 1;
    pthread_mutex_lock(&g_mod_mu);
    g_mod.tweak_move_speed = sp;
    g_mod.tweak_swim2x = (sp >= 2) ? 1 : 0;
    mc_set_flag(MC_FLAG_SPEED2X, (uint32_t)sp);
    pthread_mutex_unlock(&g_mod_mu);
    int supported = mc_flag_supported(MC_FLAG_SPEED2X);
    char json[160];
    snprintf(json, sizeof json,
             "{\"ok\":%s,\"stubbed\":%s,\"message\":\"%s%dx\"}",
             supported ? "true" : "false",
             supported ? "false" : "true",
             supported ? "Movement speed (Run/Swim/Climb) set to " : "Speed hook unavailable; saved ",
             sp);
    return (*env)->NewStringUTF(env, json);
}

static jstring JNICALL mod_menu_native_apply_map_stamps(
        JNIEnv *env, jclass cls,
        jfloatArray xz_arr, jintArray layer_arr, jintArray icon_arr, jint mode) {
    (void)cls;
    int m = (int)mode;
    if (m < 0 || m > 3) m = 3;

    uintptr_t main_base = (uintptr_t)runtime_module_base("main");
    if (!main_base || !mm_is_game_ready(main_base)) {
        return (*env)->NewStringUTF(env, "{\"ok\":false,\"message\":\"Load a save in-game first\"}");
    }

    int count = 0;
    if (m == 0 || m == 1) {
        if (!xz_arr || !layer_arr) {
            return (*env)->NewStringUTF(env, "{\"ok\":false,\"message\":\"No map points supplied\"}");
        }
        jsize xz_len = (*env)->GetArrayLength(env, xz_arr);
        jsize l_len = (*env)->GetArrayLength(env, layer_arr);
        jsize i_len = icon_arr ? (*env)->GetArrayLength(env, icon_arr) : l_len;
        count = (int)(xz_len / 2);
        if (l_len < count) count = (int)l_len;
        if (m == 0 && i_len < count) count = (int)i_len;
        if (count > (int)MM_STAMP_MAX) count = (int)MM_STAMP_MAX;
        if (count <= 0) {
            return (*env)->NewStringUTF(env, "{\"ok\":false,\"message\":\"No matching locations for this filter\"}");
        }
    }

    jfloat *xz = NULL;
    jint *ly = NULL, *ic = NULL;
    if (count > 0) {
        xz = (*env)->GetFloatArrayElements(env, xz_arr, NULL);
        ly = (*env)->GetIntArrayElements(env, layer_arr, NULL);
        if (icon_arr && m == 0) ic = (*env)->GetIntArrayElements(env, icon_arr, NULL);
    }

    pthread_mutex_lock(&g_mod_mu);
    memset(&g_mod_req, 0, sizeof g_mod_req);
    g_mod_req.active = 1;
    g_mod_req.kind = 4;
    g_stamp_req.mode = m;
    g_stamp_req.count = count;
    g_stamp_req.out_added = 0;
    g_stamp_req.out_skipped = 0;
    g_stamp_req.out_used = 0;
    g_stamp_req.out_total = 0;
    for (int i = 0; i < count; i++) {
        g_stamp_req.xz[2 * i] = xz ? (float)xz[2 * i] : 0.0f;
        g_stamp_req.xz[2 * i + 1] = xz ? (float)xz[2 * i + 1] : 0.0f;
        g_stamp_req.layer[i] = mm_stamp_layer_hash(ly ? (int)ly[i] : 0);
        g_stamp_req.icon[i] = (m == 0 && ic) ? mm_stamp_icon_hash((int)ic[i]) : companion_hash("Invalid");
    }
    mm_update_pending_flag_locked();

    struct timespec ts;
    clock_gettime(CLOCK_REALTIME, &ts);
    ts.tv_sec += 2;
    while (!g_mod_req.done) {
        if (pthread_cond_timedwait(&g_mod_cv, &g_mod_mu, &ts) == ETIMEDOUT) break;
    }

    int ok = 0, added = 0, skipped = 0, used = 0, total = 0;
    char msg[160] = {0};
    if (g_mod_req.done) {
        ok = g_mod_req.ok;
        added = g_stamp_req.out_added;
        skipped = g_stamp_req.out_skipped;
        used = g_stamp_req.out_used;
        total = g_stamp_req.out_total;
        snprintf(msg, sizeof msg, "%s", g_mod_req.message);
    } else {
        snprintf(msg, sizeof msg, "Game busy or paused; try again in play");
    }
    g_mod_req.active = 0;
    mm_update_pending_flag_locked();
    pthread_mutex_unlock(&g_mod_mu);

    if (xz) (*env)->ReleaseFloatArrayElements(env, xz_arr, xz, JNI_ABORT);
    if (ly) (*env)->ReleaseIntArrayElements(env, layer_arr, ly, JNI_ABORT);
    if (ic) (*env)->ReleaseIntArrayElements(env, icon_arr, ic, JNI_ABORT);

    char json[320];
    snprintf(json, sizeof json,
             "{\"ok\":%s,\"added\":%d,\"skipped\":%d,\"used\":%d,\"total\":%d,\"message\":\"%s\"}",
             ok ? "true" : "false", added, skipped, used, total, msg);
    return (*env)->NewStringUTF(env, json);
}
