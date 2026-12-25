/* TotK 1.4.3 (BID 277178B7DBA1B6D4) live-toggleable trampoline hooks sourced from
   Arch9SK7/MyNXCheats 0100F2C0115B6000/cheats/277178B7DBA1B6D4.txt.
   Installed once at startup inside runtime_game_patches() before main text is made RX.
   Every hook verifies the exact original ARM64 instruction word before patching, saves/restores
   x16/x17 without touching NZCV or x18, and gates behavior on a live RW flag page so toggles
   switch instantly with zero runtime mprotect or I-cache hazards. */
#pragma once

#include "runtime.h"
#include <stdatomic.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>

enum {
    MC_FLAG_HEALTH = 0,       /* u32: 0/1 */
    MC_FLAG_NO_GLOOM = 1,     /* u32: 0/1 */
    MC_FLAG_STAMINA = 2,      /* u32: 0/1 */
    MC_FLAG_BATTERY = 3,      /* u32: 0/1 */
    MC_FLAG_UNBREAKABLE = 4,  /* u32: 0/1 */
    MC_FLAG_ZONAI_DUR = 5,    /* u32: 0/1 */
    MC_FLAG_DMG_MULT = 6,     /* u32: 0=1x, 2=2x, 4=4x, 10=10x, 30=30x */
    MC_FLAG_SPEED2X = 7,      /* u32: 0/1 */
    MC_FLAG_HIGH_JUMP = 8,    /* u32: 0/1 */
    MC_FLAG_INF_ARROWS = 9,   /* u32: 0/1 */
    MC_FLAG_INF_ZONAI = 10,   /* u32: 0/1 */
    MC_FLAG_INF_FOOD = 11,    /* u32: 0/1 */
    MC_FLAG_INSTANT_SAGE = 12,/* u32: 0/1 */
    MC_FLAG_THERMO = 13,      /* u32: 0/1 */
    MC_FLAG_STEALTH = 14,     /* u32: 0/1 */
    MC_FLAG_NO_FOG = 15,      /* u32: 0/1 */
    MC_FLAG_COUNT = 16
};

extern _Atomic(uint32_t *) g_mc_flags;
extern _Atomic uint32_t g_mc_installed_mask;

#ifdef MOD_CHEATS_DEFINE_GLOBALS
_Atomic(uint32_t *) g_mc_flags = NULL;
_Atomic uint32_t g_mc_installed_mask = 0;
#endif

static inline void mc_set_flag(unsigned idx, uint32_t val) {
    uint32_t *f = atomic_load_explicit(&g_mc_flags, memory_order_acquire);
    if (f && idx < MC_FLAG_COUNT) {
        atomic_store_explicit((_Atomic uint32_t *)(void *)&f[idx], val, memory_order_release);
    }
}

static inline uint32_t mc_get_flag(unsigned idx) {
    uint32_t *f = atomic_load_explicit(&g_mc_flags, memory_order_acquire);
    if (f && idx < MC_FLAG_COUNT) {
        return atomic_load_explicit((_Atomic uint32_t *)(void *)&f[idx], memory_order_acquire);
    }
    return 0;
}

static inline int mc_flag_supported(unsigned idx) {
    return (atomic_load_explicit(&g_mc_installed_mask, memory_order_acquire) & (1u << idx)) != 0u;
}

/* ---------- ARM64 instruction encoders (x18-free, NZCV-safe) ---------- */
static inline uint32_t mc_b(uint64_t pc, uint64_t target) {
    int64_t d = (int64_t)(target - pc);
    return 0x14000000u | (uint32_t)((d >> 2) & 0x03ffffff);
}
static inline int mc_b_fits(uint64_t pc, uint64_t target) {
    int64_t d = (int64_t)(target - pc);
    return (d & 3) == 0 && d >= -(1LL << 27) && d < (1LL << 27);
}
static inline uint32_t mc_adrp(unsigned rd, uint64_t pc, uint64_t target) {
    int64_t imm = (int64_t)((target >> 12) - (pc >> 12));
    return 0x90000000u | (uint32_t)((imm & 3) << 29) | (uint32_t)(((imm >> 2) & 0x7ffff) << 5) | (rd & 31u);
}
static inline int mc_adrp_fits(uint64_t pc, uint64_t target) {
    int64_t imm = (int64_t)((target >> 12) - (pc >> 12));
    return imm >= -(1LL << 20) && imm < (1LL << 20);
}
static inline uint32_t mc_cbz_w(unsigned rt, uint64_t pc, uint64_t target) {
    int64_t d = (int64_t)(target - pc);
    return 0x34000000u | (uint32_t)(((d >> 2) & 0x7ffff) << 5) | (rt & 31u);
}
static inline uint32_t mc_ldr_w(unsigned rt, unsigned rn, uint32_t byte_off) {
    return 0xB9400000u | ((byte_off >> 2) << 10) | ((rn & 31u) << 5) | (rt & 31u);
}
static inline uint32_t mc_sub_w_imm(unsigned rd, unsigned rn, uint32_t imm12) {
    return 0x51000000u | ((imm12 & 0xfffu) << 10) | ((rn & 31u) << 5) | (rd & 31u);
}

static inline int mc_site_ok(const Module *m, uint64_t site, uint32_t expected_orig, uint64_t stub, size_t stub_bytes, uint64_t data) {
    if (site + 4 > m->text_end) return 0;
    uint32_t got = 0;
    memcpy(&got, m->base + site, 4);
    if (got != expected_orig) return 0;
    uintptr_t b = (uintptr_t)m->base;
    if (!mc_b_fits(b + site, b + stub) || !mc_b_fits(b + stub + stub_bytes - 4, b + site + 4)) return 0;
    if (!mc_adrp_fits(b + stub + 4, b + data)) return 0;
    return 1;
}

static inline uint64_t mc_emit_swap1(Module *m, uint64_t site, uint32_t orig, uint32_t cheat, unsigned flag_idx, uint64_t stub, uint64_t data) {
    enum { WORDS = 10 };
    if (!mc_site_ok(m, site, orig, stub, WORDS * 4, data)) return 0;
    uintptr_t b = (uintptr_t)m->base;
    uint64_t pc = b + stub;
    uint64_t faddr = b + data + (uint64_t)flag_idx * 4u;
    uint64_t orig_lbl = pc + 28; /* word 7: .orig */
    uint32_t code[WORDS] = {
        0xA9BF47F0u,                                 /* 0: stp x16, x17, [sp, #-16]! */
        mc_adrp(17, pc + 4, faddr),                  /* 1: adrp x17, flags_page */
        mc_ldr_w(16, 17, (uint32_t)(faddr & 0xfff)), /* 2: ldr w16, [x17, #off] */
        mc_cbz_w(16, pc + 12, orig_lbl),             /* 3: cbz w16, .orig */
        0xA8C147F0u,                                 /* 4: ldp x16, x17, [sp], #16 */
        cheat,                                       /* 5: cheat replacement insn */
        mc_b(pc + 24, b + site + 4),                 /* 6: b site+4 */
        0xA8C147F0u,                                 /* 7: .orig: ldp x16, x17, [sp], #16 */
        orig,                                        /* 8: original insn */
        mc_b(pc + 36, b + site + 4),                 /* 9: b site+4 */
    };
    if (!mc_b_fits(pc + 24, b + site + 4) || !mc_b_fits(pc + 36, b + site + 4)) return 0;
    memcpy(m->base + stub, code, sizeof code);
    uint32_t jmp = mc_b(b + site, pc);
    memcpy(m->base + site, &jmp, 4);
    return stub + sizeof code;
}

static inline uint64_t mc_emit_health(Module *m, uint64_t stub, uint64_t data) {
    const uint64_t site = 0x004407D0u;
    const uint32_t orig = 0xF9400008u; /* ldr x8, [x0] */
    enum { WORDS = 13 };
    if (!mc_site_ok(m, site, orig, stub, WORDS * 4, data)) return 0;
    uintptr_t b = (uintptr_t)m->base;
    uint64_t pc = b + stub;
    uint64_t faddr = b + data + (uint64_t)MC_FLAG_HEALTH * 4u;
    uint32_t code[WORDS] = {
        0xA9BF47F0u,                                 /* 0 */
        mc_adrp(17, pc + 4, faddr),                  /* 1 */
        mc_ldr_w(16, 17, (uint32_t)(faddr & 0xfff)), /* 2 */
        mc_cbz_w(16, pc + 12, pc + 40),              /* 3 -> .orig (word 10) */
        0xA8C147F0u,                                 /* 4 */
        0xB9401808u,                                 /* 5: ldr w8, [x0, #0x18] (max hp) */
        0x34000048u,                                 /* 6: cbz w8, word 8 */
        0xB9000808u,                                 /* 7: str w8, [x0, #0x08] (cur hp) */
        orig,                                        /* 8: ldr x8, [x0] */
        mc_b(pc + 36, b + site + 4),                 /* 9 */
        0xA8C147F0u,                                 /* 10: .orig */
        orig,                                        /* 11 */
        mc_b(pc + 48, b + site + 4),                 /* 12 */
    };
    if (!mc_b_fits(pc + 48, b + site + 4)) return 0;
    memcpy(m->base + stub, code, sizeof code);
    uint32_t jmp = mc_b(b + site, pc);
    memcpy(m->base + site, &jmp, 4);
    return stub + sizeof code;
}

static inline uint64_t mc_emit_durability(Module *m, uint64_t site, uint64_t stub, uint64_t data) {
    const uint32_t orig = 0xB9400901u; /* ldr w1, [x8, #0x8] */
    enum { WORDS = 11 };
    if (!mc_site_ok(m, site, orig, stub, WORDS * 4, data)) return 0;
    uintptr_t b = (uintptr_t)m->base;
    uint64_t pc = b + stub;
    uint64_t faddr = b + data + (uint64_t)MC_FLAG_UNBREAKABLE * 4u;
    uint32_t code[WORDS] = {
        0xA9BF47F0u,
        mc_adrp(17, pc + 4, faddr),
        mc_ldr_w(16, 17, (uint32_t)(faddr & 0xfff)),
        mc_cbz_w(16, pc + 12, pc + 32),              /* cbz w16, .orig (word 8) */
        0xA8C147F0u,
        0xB9401901u,                                 /* ldr w1, [x8, #0x18] */
        0xB9000901u,                                 /* str w1, [x8, #0x08] */
        mc_b(pc + 28, b + site + 4),
        0xA8C147F0u,                                 /* word 8: .orig */
        orig,
        mc_b(pc + 40, b + site + 4),
    };
    if (!mc_b_fits(pc + 40, b + site + 4)) return 0;
    memcpy(m->base + stub, code, sizeof code);
    uint32_t jmp = mc_b(b + site, pc);
    memcpy(m->base + site, &jmp, 4);
    return stub + sizeof code;
}

static inline uint64_t mc_emit_damage(Module *m, uint64_t site, uint32_t orig, uint64_t stub, uint64_t data) {
    enum { WORDS = 27 };
    if (!mc_site_ok(m, site, orig, stub, WORDS * 4, data)) return 0;
    uintptr_t b = (uintptr_t)m->base;
    uint64_t pc = b + stub;
    uint64_t faddr = b + data + (uint64_t)MC_FLAG_DMG_MULT * 4u;
    uint32_t code[WORDS] = {
        0xA9BF47F0u,                                 /* 0: stp x16, x17, [sp, #-16]! */
        mc_adrp(17, pc + 4, faddr),                  /* 1 */
        mc_ldr_w(16, 17, (uint32_t)(faddr & 0xfff)), /* 2 */
        mc_cbz_w(16, pc + 12, pc + 48),              /* 3 -> .orig (12) */
        mc_sub_w_imm(17, 16, 2),                     /* 4: NZCV unchanged */
        mc_cbz_w(17, pc + 20, pc + 60),              /* 5 -> .m2 (15) */
        mc_sub_w_imm(17, 16, 4),                     /* 6 */
        mc_cbz_w(17, pc + 28, pc + 72),              /* 7 -> .m4 (18) */
        mc_sub_w_imm(17, 16, 10),                    /* 8 */
        mc_cbz_w(17, pc + 36, pc + 84),              /* 9 -> .m10 (21) */
        mc_sub_w_imm(17, 16, 30),                    /* 10 */
        mc_cbz_w(17, pc + 44, pc + 96),              /* 11 -> .m30 (24) */
        0xA8C147F0u,                                 /* 12: .orig */
        orig,                                        /* 13 */
        mc_b(pc + 56, b + site + 4),                 /* 14 */
        0xA8C147F0u,                                 /* 15: .m2 */
        0x1E201008u,                                 /* 16 */
        mc_b(pc + 68, b + site + 4),                 /* 17 */
        0xA8C147F0u,                                 /* 18: .m4 */
        0x1E221008u,                                 /* 19 */
        mc_b(pc + 80, b + site + 4),                 /* 20 */
        0xA8C147F0u,                                 /* 21: .m10 */
        0x1E249008u,                                 /* 22 */
        mc_b(pc + 92, b + site + 4),                 /* 23 */
        0xA8C147F0u,                                 /* 24: .m30 */
        0x1E27D008u,                                 /* 25 */
        mc_b(pc + 104, b + site + 4),                /* 26 */
    };
    if (!mc_b_fits(pc + 104, b + site + 4)) return 0;
    memcpy(m->base + stub, code, sizeof code);
    uint32_t jmp = mc_b(b + site, pc);
    memcpy(m->base + site, &jmp, 4);
    return stub + sizeof code;
}

static inline uint64_t mc_emit_speed(Module *m, uint64_t stub, uint64_t data) {
    /* Verified MyNXCheats 1.4.3 (277178B7DBA1B6D4) at 0x0047E09C:
       1x = 0x52A7F008 (1.0f), 2x = 0x52A80008 (2.0f), 3x = 0x52A80808 (3.0f). */
    const uint64_t site = 0x0047E09Cu;
    const uint32_t orig = 0x52A7F008u;
    enum { WORDS = 16 };
    if (!mc_site_ok(m, site, orig, stub, WORDS * 4, data)) return 0;
    uintptr_t b = (uintptr_t)m->base;
    uint64_t pc = b + stub;
    uint64_t faddr = b + data + (uint64_t)MC_FLAG_SPEED2X * 4u;
    uint32_t code[WORDS] = {
        0xA9BF47F0u,                                 /* 0: stp x16, x17, [sp, #-16]! */
        mc_adrp(17, pc + 4, faddr),                  /* 1 */
        mc_ldr_w(16, 17, (uint32_t)(faddr & 0xfff)), /* 2 */
        mc_sub_w_imm(17, 16, 2),                     /* 3: NZCV unchanged */
        mc_cbz_w(17, pc + 16, pc + 40),              /* 4 -> .s2 (word 10) */
        mc_sub_w_imm(17, 16, 3),                     /* 5 */
        mc_cbz_w(17, pc + 24, pc + 52),              /* 6 -> .s3 (word 13) */
        0xA8C147F0u,                                 /* 7: .orig (1x) */
        orig,                                        /* 8: mov w8, #0x3f800000 (1.0f) */
        mc_b(pc + 36, b + site + 4),                 /* 9 */
        0xA8C147F0u,                                 /* 10: .s2 (2x) */
        0x52A80008u,                                 /* 11: mov w8, #0x40000000 (2.0f) */
        mc_b(pc + 48, b + site + 4),                 /* 12 */
        0xA8C147F0u,                                 /* 13: .s3 (3x) */
        0x52A80808u,                                 /* 14: mov w8, #0x40400000 (3.0f) */
        mc_b(pc + 60, b + site + 4),                 /* 15 */
    };
    if (!mc_b_fits(pc + 36, b + site + 4) || !mc_b_fits(pc + 48, b + site + 4) || !mc_b_fits(pc + 60, b + site + 4)) return 0;
    memcpy(m->base + stub, code, sizeof code);
    uint32_t jmp = mc_b(b + site, pc);
    memcpy(m->base + site, &jmp, 4);
    return stub + sizeof code;
}

static inline void mod_cheats_v143_install(Module *m) {
    if (!m || !m->base || m->text_end == 0 || m->file_size == 0) return;
    uint64_t patch_end = (m->file_size + 0x3fffULL) & ~0x3fffULL;
    uint64_t stub = (m->file_size + 0xfffULL) & ~0xfffULL;
    uint64_t data = patch_end + 0x800u;
    if (stub < m->patch_off || stub + 0x800u > patch_end || data + 0x100u > m->size) {
        fprintf(stderr, "[modcheats] 1.4.3 tail/data space unavailable; live hooks skipped\n");
        return;
    }
    for (uint64_t i = 0; i < 0x800u; i++) {
        if (m->base[stub + i]) {
            fprintf(stderr, "[modcheats] 1.4.3 stub space already in use; live hooks skipped\n");
            return;
        }
    }
    for (uint64_t i = 0; i < 0x100u; i++) {
        if (m->base[data + i]) {
            fprintf(stderr, "[modcheats] 1.4.3 data space already in use; live hooks skipped\n");
            return;
        }
    }

    uint64_t cur = stub, next = 0;
    uint32_t mask = 0;
    unsigned applied = 0;

    if ((next = mc_emit_health(m, cur, data))) { cur = next; mask |= 1u << MC_FLAG_HEALTH; applied++; }

    uint64_t g0 = mc_emit_swap1(m, 0x004414FCu, 0x1A89C115u, 0x1A89C135u, MC_FLAG_NO_GLOOM, cur, data);
    if (g0) {
        uint64_t g1 = mc_emit_swap1(m, 0x00441520u, 0x52800095u, 0x2A1F03F5u, MC_FLAG_NO_GLOOM, g0, data);
        if (g1) { cur = g1; mask |= 1u << MC_FLAG_NO_GLOOM; applied++; }
    }

    if ((next = mc_emit_swap1(m, 0x0031D398u, 0x1F080800u, 0x1E204040u, MC_FLAG_STAMINA, cur, data))) {
        cur = next; mask |= 1u << MC_FLAG_STAMINA; applied++;
    }

    uint64_t b0 = mc_emit_swap1(m, 0x0078251Cu, 0xBD004668u, 0xBD004662u, MC_FLAG_BATTERY, cur, data);
    if (b0) {
        uint64_t b1 = mc_emit_swap1(m, 0x00782568u, 0xBD004668u, 0xBD004662u, MC_FLAG_BATTERY, b0, data);
        if (b1) { cur = b1; mask |= 1u << MC_FLAG_BATTERY; applied++; }
    }

    uint64_t d0 = mc_emit_durability(m, 0x00282E58u, cur, data);
    if (d0) {
        uint64_t d1 = mc_emit_durability(m, 0x002829F4u, d0, data);
        uint64_t d2 = d1 ? mc_emit_swap1(m, 0x021ECA9Cu, 0x1B09A148u, 0x1B09A3E8u, MC_FLAG_UNBREAKABLE, d1, data) : 0;
        if (d2) { cur = d2; mask |= 1u << MC_FLAG_UNBREAKABLE; applied++; }
    }

    if ((next = mc_emit_swap1(m, 0x01CCC718u, 0x1E201C42u, 0x1E2703E2u, MC_FLAG_ZONAI_DUR, cur, data))) {
        cur = next; mask |= 1u << MC_FLAG_ZONAI_DUR; applied++;
    }

    uint64_t dm0 = mc_emit_damage(m, 0x00335C40u, 0x1E2E1008u, cur, data);
    if (dm0) {
        uint64_t dm1 = mc_emit_damage(m, 0x00335CA0u, 0xBD400008u, dm0, data);
        if (dm1) { cur = dm1; mask |= 1u << MC_FLAG_DMG_MULT; applied++; }
    }

    if ((next = mc_emit_speed(m, cur, data))) {
        cur = next; mask |= 1u << MC_FLAG_SPEED2X; applied++;
    }
    if ((next = mc_emit_swap1(m, 0x00BD3788u, 0x1E211C41u, 0x1E209001u, MC_FLAG_HIGH_JUMP, cur, data))) {
        cur = next; mask |= 1u << MC_FLAG_HIGH_JUMP; applied++;
    }
    if ((next = mc_emit_swap1(m, 0x01B78CD0u, 0x12800001u, 0x2A1F03E1u, MC_FLAG_INF_ARROWS, cur, data))) {
        cur = next; mask |= 1u << MC_FLAG_INF_ARROWS; applied++;
    }
    if ((next = mc_emit_swap1(m, 0x020B2A1Cu, 0x12800001u, 0x2A1F03E1u, MC_FLAG_INF_ZONAI, cur, data))) {
        cur = next; mask |= 1u << MC_FLAG_INF_ZONAI; applied++;
    }
    if ((next = mc_emit_swap1(m, 0x020B3ABCu, 0x12800001u, 0x2A1F03E1u, MC_FLAG_INF_FOOD, cur, data))) {
        cur = next; mask |= 1u << MC_FLAG_INF_FOOD; applied++;
    }

    uint64_t s0 = mc_emit_swap1(m, 0x001AE99Cu, 0x1E212000u, 0x1E212020u, MC_FLAG_INSTANT_SAGE, cur, data);
    if (s0) {
        uint64_t s1 = mc_emit_swap1(m, 0x001B5B2Cu, 0x1E280400u, 0x1E282100u, MC_FLAG_INSTANT_SAGE, s0, data);
        uint64_t s2 = s1 ? mc_emit_swap1(m, 0x006343D0u, 0x1E212000u, 0x1E212020u, MC_FLAG_INSTANT_SAGE, s1, data) : 0;
        if (s2) { cur = s2; mask |= 1u << MC_FLAG_INSTANT_SAGE; applied++; }
    }

    uint64_t t0 = mc_emit_swap1(m, 0x00324C14u, 0x52800068u, 0x52800068u, MC_FLAG_THERMO, cur, data);
    if (t0) {
        uint64_t t1 = mc_emit_swap1(m, 0x0072AE28u, 0x1A9F57E0u, 0x2A1F03E0u, MC_FLAG_THERMO, t0, data);
        uint64_t t2 = t1 ? mc_emit_swap1(m, 0x0072B124u, 0xBD400009u, 0xBD400809u, MC_FLAG_THERMO, t1, data) : 0;
        if (t2) { cur = t2; mask |= 1u << MC_FLAG_THERMO; applied++; }
    }

    uint64_t st0 = mc_emit_swap1(m, 0x004C4D14u, 0x1E204100u, 0x1E2703E0u, MC_FLAG_STEALTH, cur, data);
    if (st0) {
        uint64_t st1 = mc_emit_swap1(m, 0x004CB9BCu, 0x1E200C20u, 0x1E2703E0u, MC_FLAG_STEALTH, st0, data);
        if (st1) { cur = st1; mask |= 1u << MC_FLAG_STEALTH; applied++; }
    }

    if ((next = mc_emit_swap1(m, 0x0067FCC4u, 0x1E2E1003u, 0x1E2703E3u, MC_FLAG_NO_FOG, cur, data))) {
        cur = next; mask |= 1u << MC_FLAG_NO_FOG; applied++;
    }

    memset(m->base + data, 0, MC_FLAG_COUNT * 4u);
    if (mask & (1u << MC_FLAG_NO_FOG)) {
        uint32_t on = 1u;
        memcpy(m->base + data + (uint64_t)MC_FLAG_NO_FOG * 4u, &on, 4u);
    }
    atomic_store_explicit(&g_mc_installed_mask, mask, memory_order_release);
    atomic_store_explicit(&g_mc_flags, (uint32_t *)(void *)(m->base + data), memory_order_release);
    fprintf(stderr, "[modcheats] 1.4.3 live hooks installed: %u groups (mask=%#x, stub_used=%llu/%u bytes, no_fog=%u)\n",
            applied, mask, (unsigned long long)(cur - stub), 0x800u, (mask & (1u << MC_FLAG_NO_FOG)) ? 1u : 0u);
}
