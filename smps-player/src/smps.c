#include "smps.h"
#include <math.h>
#include <string.h>

const int smps_fargs[32] = {1,1,1,0,1,1,1,0,1,1,1,1,1,-1,-1,1,4,0,0,1,0,1,2,4,2,0,-1,-1,-1,-1,-1,-1};
static const int FMT[12] = {0x284,0x2AB,0x2D3,0x2FE,0x32D,0x35C,0x38F,0x3C5,0x3FF,0x43C,0x47C,0x4BC};
const int smps_fargs_z80[32] = {1,1,1,0,0,1,1,0,1,1,1,1,1,0,0,1,4,0,0,1,0,1,2,4,2,0,-1,-1,-1,-1,-1,-1};
#include "z80_tables.inc"
static psg_env_t Z80_DEF[14];
static int z80_ready;
const psg_env_t *smps_default_envs_z80(int *n)
{
    if (!z80_ready) {
        for (int i = 0; i < 13; i++) { memcpy(Z80_DEF[i + 1].b, Z80_ENVS[i].b, Z80_ENVS[i].n); Z80_DEF[i + 1].n = Z80_ENVS[i].n; }
        z80_ready = 1;
    }
    *n = 13;
    return Z80_DEF;
}
static const int CARR[8] = {0x8,0x8,0x8,0x8,0xC,0xE,0xE,0xF}; /* máscara de operadores portadores */

/* Envolventes aproximadas por defecto (índices 1..9) */
static psg_env_t DEF_ENV[10];
static int def_ready;
static void def_env_init(void)
{
    static const struct { int n; uint8_t b[80]; } e[9] = {
        {23,{0,0,0,1,1,1,2,2,2,3,3,3,4,4,4,5,5,5,6,6,6,7,0x81}},
        {7,{0,2,4,6,8,0x10,0x81}},
        {17,{0,0,1,1,2,2,3,3,4,4,5,5,6,6,7,7,0x81}},
        {11,{0,0,2,3,4,4,5,5,5,6,0x81}},
        {25,{3,3,3,2,2,2,2,1,1,1,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0x81}},
        {30,{0,0,0,0,0,0,1,1,1,1,1,2,2,2,2,2,3,3,3,4,4,4,5,5,5,6,6,6,7,0x81}},
        {48,{0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,1,1,1,1,1,1,1,1,2,2,2,2,2,2,3,3,3,3,4,4,4,5,5,5,6,6,7,0x81}},
        {73,{0,0,0,0,0,0,0,0,0,0,1,1,1,1,1,1,1,1,1,1,2,2,2,2,2,2,2,2,2,2,3,3,3,3,3,3,3,3,3,3,4,4,4,4,4,4,4,4,5,5,5,5,5,5,5,5,6,6,6,6,6,6,6,7,0x81}},
        {17,{0,1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,0x81}}};
    for (int i = 0; i < 9; i++) { memcpy(DEF_ENV[i + 1].b, e[i].b, e[i].n); DEF_ENV[i + 1].n = e[i].n; }
    def_ready = 1;
}
const psg_env_t *smps_default_envs(int *n)
{
    if (!def_ready) def_env_init();
    *n = 9;
    return DEF_ENV;
}

static int clampi(int v, int a, int b) { return v < a ? a : v > b ? b : v; }
static int be16(const uint8_t *d, int o) { return (d[o] << 8) | d[o + 1]; }
static int s8(int v) { return v & 0x80 ? v - 256 : v; }
static int s16(int v) { return v & 0x8000 ? v - 65536 : v; }

static int fm_freq(int i)
{
    i = clampi(i, 0, 95);
    return FMT[i % 12] | ((i / 12) << 11);
}
static int psg_period(const smps_t *s, int i)
{
    if (i < 0) i = 0;
    if (s->fmt == SMPS_Z80) return Z80_PSG_PERIODS[i < Z80_PSG_NPERIODS ? i : Z80_PSG_NPERIODS - 1];
    return clampi((int)lround(854.0 / pow(2.0, i / 12.0)), 1, 1023);
}
static int fm_midi(int i)
{
    int f = fm_freq(i);
    double hz = (f & 0x7FF) * YM_RATE / 2097152.0 * (double)(1 << (f >> 11));
    return (int)lround(69 + 12 * log2(hz / 440.0));
}

int smps_valid_header(const uint8_t *d, int len)
{
    return len >= 12 && be16(d, 0) < len && d[2] >= 1 && d[2] <= 7 && d[3] <= 4;
}

static void ymw(smps_t *s, smps_track_t *t, int reg, int v)
{
    chips_ym_write(s->chips, t->hw >= 3, reg + t->hw % 3, v);
}
static void psgw(smps_t *s, int v) { chips_psg_write(s->chips, v); }

static void apply_tl(smps_t *s, smps_track_t *t)
{
    for (int k = 0; k < 4; k++)
        ymw(s, t, 0x40 + k * 4, (CARR[t->alg] >> k) & 1 ? clampi(t->tl[k] + t->vol, 0, 127) : t->tl[k]);
}
static void set_voice(smps_t *s, smps_track_t *t, int n)
{
    if (n >= s->nvoices) return;
    const uint8_t *v = s->d + s->vptr + 25 * n;
    t->alg = v[0] & 7;
    ymw(s, t, 0xB0, v[0]);
    for (int k = 0; k < 4; k++) {
        int off = k * 4;
        ymw(s, t, 0x30 + off, v[1 + k]);
        ymw(s, t, 0x50 + off, v[5 + k]);
        ymw(s, t, 0x60 + off, v[9 + k]);
        ymw(s, t, 0x70 + off, v[13 + k]);
        ymw(s, t, 0x80 + off, v[17 + k]);
        t->tl[k] = v[21 + k] & 127;
    }
    apply_tl(s, t);
}
static int code(smps_track_t *t) { return t->hw < 3 ? t->hw : t->hw + 1; }
static void fm_freq_w(smps_t *s, smps_track_t *t)
{
    int f = t->freq + t->det + t->acc;
    ymw(s, t, 0xA4, (f >> 8) & 0x3F);
    ymw(s, t, 0xA0, f & 255);
}
static void psg_tone(smps_t *s, smps_track_t *t)
{
    int p = clampi(s->fmt == SMPS_Z80 ? psg_period(s, t->pidx) + t->det + t->acc
                                      : psg_period(s, t->pidx) - t->det - t->acc, 1, 1023);
    if (t->noise >= 0 && (t->noise & 3) != 3) return;   /* ruido de tasa fija: no toca el tono 3 */
    int ch = t->noise >= 0 ? 2 : t->pch;
    psgw(s, 0x80 | (ch << 5) | (p & 15));
    psgw(s, (p >> 4) & 0x3F);
}
static void psg_att(smps_t *s, smps_track_t *t, int v)
{
    int ch = t->noise >= 0 ? 3 : t->pch;
    psgw(s, 0x90 | (ch << 5) | v);
}
static void key_off(smps_t *s, smps_track_t *t)
{
    if (t->kind == 1) chips_ym_write(s->chips, 0, 0x28, code(t));
    else if (t->kind == 2) { t->keyed = 0; psg_att(s, t, 15); }
}
static void key_on(smps_t *s, smps_track_t *t)
{
    if (t->kind == 1) chips_ym_write(s->chips, 0, 0x28, 0xF0 | code(t));
}
static void psg_env(smps_t *s, smps_track_t *t)
{
    if (!t->keyed) return;
    int v = 0;
    const psg_env_t *e = (t->venv >= 1 && t->venv <= s->nenv) ? &s->env[t->venv] : NULL;
    if (s->fmt == SMPS_Z80) {   /* el 0x80 final mantiene el ultimo valor; la suma es de 8 bits sin signo */
        if (e && e->n) {
            int x = t->ep < e->n ? e->b[t->ep] : 0x80;
            if (x < 0x80) { t->ep++; t->ev = x; }
            v = t->ev;
        }
        int pv = (t->vol + v) & 255;
        psg_att(s, t, pv >= 16 ? 15 : pv);
        return;
    }
    if (e && e->n) {
        for (int g = 0; g < 4; g++) {
            int x = t->ep < e->n ? e->b[t->ep] : 0x81;
            if (x < 0x80) { t->ep++; t->ev = x; break; }
            if (x == 0x83) { key_off(s, t); return; }
            if (x == 0x80) { t->ep = 0; continue; }
            if (x == 0x82) { t->ep = t->ep + 1 < e->n ? e->b[t->ep + 1] : 0; continue; }
            break;
        }
        v = t->ev;
    }
    psg_att(s, t, v + t->vol > 15 ? 15 : v + t->vol);
}
static void vib(smps_t *s, smps_track_t *t)
{
    if (!t->mod_on || t->rest || t->kind == 0) return;
    if (s->fmt == SMPS_Z80) {
        if (t->mwc > 0) { t->mwc--; return; }
        t->msc = (t->msc - 1) & 255;
        if (t->msc) return;
        t->msc = t->ms;
        if (t->mstc == 0) { t->mstc = t->mst; t->mdl = -t->mdl; return; }
        t->mstc--;
        t->acc += t->mdl;
        if (t->kind == 1) fm_freq_w(s, t); else psg_tone(s, t);
        return;
    }
    if (t->mwc > 0) { t->mwc--; return; }
    if (--t->msc > 0) return;
    t->msc = t->ms;
    if (t->mstc == 0) { t->mstc = t->mst; t->mdl = -t->mdl; }
    t->mstc--;
    t->acc += t->mdl;
    if (t->kind == 1) fm_freq_w(s, t); else psg_tone(s, t);
}
static void note(smps_t *s, smps_track_t *t, int b)
{
    if (b == 0x80) { key_off(s, t); t->rest = 1; t->tie = 0; return; }
    t->rest = 0;
    if (t->kind == 0) {
        const sample_t *sm = (b >= 0x81 && b <= 0x8F && s->samples[b - 0x80].data) ? &s->samples[b - 0x80] : &s->samples[7];
        t->midi = b;
        if (sm->data) {
            chips_ym_write(s->chips, 0, 0x2B, 0x80);
            chips_dac_play(s->chips, sm->data, sm->len, sm->rate / YM_RATE);
        }
        return;
    }
    int i = (b - 0x81) + t->key;
    if (s->fmt == SMPS_68K || !t->tie) { t->acc = 0; t->mwc = t->mw; t->msc = t->ms; t->mdl = t->md; t->mstc = t->mst >> 1; }
    if (t->kind == 1) {
        t->freq = fm_freq(i); t->midi = fm_midi(i); fm_freq_w(s, t);
        if (!t->tie) { key_off(s, t); key_on(s, t); }
    } else {
        t->pidx = i; t->midi = 48 + i;
        if (s->fmt == SMPS_Z80 && i >= 0) t->midi = 48 + i;
        if (t->noise >= 0) { psgw(s, 0xE0 | (t->noise & 7)); psgw(s, 0x90 | (2 << 5) | 15); }
        psg_tone(s, t);
        if (!t->tie) { t->keyed = 1; t->ep = 0; t->ev = 0; }
    }
    t->tie = 0; t->fill_cnt = t->fill;
}
static int zptr(const smps_t *s, int a) { return (s->d[a] | (s->d[a + 1] << 8)) - s->base; }

static void flag_z80(smps_t *s, smps_track_t *t, int b)
{
    const uint8_t *d = s->d;
    int n = smps_fargs_z80[b - 0xE0];
    if (n < 0) { t->on = 0; return; }
    int a = t->pos;
    t->pos += n;
    if (a + n > s->len) { t->on = 0; return; }
    switch (b) {
    case 0xE0: t->pan = (t->pan & 0x37) | d[a]; if (t->kind == 1) ymw(s, t, 0xB4, t->pan); break;
    case 0xE1: t->det = s8(d[a]); break;
    case 0xE3:
        if (t->sp) t->pos = t->stack[--t->sp]; else { key_off(s, t); t->on = 0; }
        break;
    case 0xE5: t->mult = d[a]; break;
    case 0xE6:
        if (t->kind == 1) { t->vol = clampi(t->vol + s8(d[a]), 0, 127); apply_tl(s, t); }
        else if (t->kind == 2) t->vol = s8((t->vol + s8(d[a])) & 255);
        break;
    case 0xE7: t->tie = 1; break;
    case 0xE8: t->fill = d[a]; break;
    case 0xE9: t->key += s8(d[a]); break;
    case 0xEA: s->tempo = d[a]; break;
    case 0xEB: for (int i = 0; i < s->ntracks; i++) s->tr[i].mult = d[a]; break;
    case 0xEC: if (t->kind == 2) t->vol = s8((t->vol + s8(d[a])) & 255); break;
    case 0xEF: t->voice = d[a]; if (t->kind == 1) set_voice(s, t, d[a]); break;
    case 0xF0:
        t->mw = d[a]; t->ms = d[a + 1]; t->md = s8(d[a + 2]); t->mst = d[a + 3];
        t->mwc = t->mw; t->msc = t->ms; t->mdl = t->md; t->mstc = t->mst >> 1; t->acc = 0;
        t->mod_on = 1;
        break;
    case 0xF1: t->mod_on = 1; break;
    case 0xF4: t->mod_on = 0; t->acc = 0; break;
    case 0xF2: key_off(s, t); t->on = 0; break;
    case 0xF3: t->noise = d[a]; psgw(s, 0xE0 | (t->noise & 7)); psgw(s, 0x90 | (2 << 5) | 15); break;
    case 0xF5: t->venv = d[a]; break;
    case 0xF6: t->pos = zptr(s, a); break;
    case 0xF7: {
        int idx = d[a], cnt = d[a + 1], c = t->loops[idx];
        if (c == 0) c = cnt;
        c--;
        t->loops[idx] = c;
        if (c != 0) t->pos = zptr(s, a + 2);
        break; }
    case 0xF8:
        if (t->sp < 8) t->stack[t->sp++] = t->pos;
        t->pos = zptr(s, a);
        break;
    default: break;   /* E2, E4, ED, EE, F9: sin efecto audible aqui */
    }
}

static void flag(smps_t *s, smps_track_t *t, int b)
{
    if (s->fmt == SMPS_Z80) { flag_z80(s, t, b); return; }
    const uint8_t *d = s->d;
    int n = smps_fargs[b - 0xE0];
    if (n < 0) { t->on = 0; return; }
    int a = t->pos;
    t->pos += n;
    if (a + n > s->len) { t->on = 0; return; }
    switch (b) {
    case 0xE0: if (t->kind == 1) ymw(s, t, 0xB4, d[a]); break;
    case 0xE1: t->det = s8(d[a]); break;
    case 0xE5: case 0xE6:
        if (t->kind == 1) { t->vol = clampi(t->vol + s8(d[a]), 0, 127); apply_tl(s, t); }
        break;
    case 0xE7: t->tie = 1; break;
    case 0xE8: t->fill = d[a]; break;
    case 0xE9: t->key += s8(d[a]); break;
    case 0xEA: s->tempo = d[a]; break;
    case 0xEB: for (int i = 0; i < s->ntracks; i++) s->tr[i].mult = d[a]; break;
    case 0xEC:
        if (t->kind == 2) {
            t->vol = clampi(t->vol + s8(d[a]), 0, 15);
            if (t->keyed) psg_att(s, t, t->vol);
        }
        break;
    case 0xEF: t->voice = d[a]; if (t->kind == 1) set_voice(s, t, d[a]); break;
    case 0xF0: t->mw = d[a]; t->ms = d[a + 1]; t->md = s8(d[a + 2]); t->mst = d[a + 3]; t->mod_on = 1; break;
    case 0xF1: t->mod_on = 1; break;
    case 0xF4: t->mod_on = 0; t->acc = 0; break;
    case 0xF2: key_off(s, t); t->on = 0; break;
    case 0xF3: t->noise = d[a]; psgw(s, 0xE0 | (t->noise & 7)); psgw(s, 0x90 | (2 << 5) | 15); break;
    case 0xF5: t->venv = d[a]; break;
    case 0xF6: t->pos = a + 1 + s16(be16(d, a)); break;
    case 0xF7: {
        int idx = d[a], cnt = d[a + 1], c = t->loops[idx];
        if (c == 0) c = cnt;
        c--;
        t->loops[idx] = c;
        if (c != 0) t->pos = a + 3 + s16(be16(d, a + 2));
        break; }
    case 0xF8:
        if (t->sp < 8) t->stack[t->sp++] = t->pos;
        t->pos = a + 1 + s16(be16(d, a));
        break;
    case 0xF9:
        if (t->sp) t->pos = t->stack[--t->sp]; else { key_off(s, t); t->on = 0; }
        break;
    }
}
static void next(smps_t *s, smps_track_t *t)
{
    const uint8_t *d = s->d;
    for (int guard = 0; guard < 4000; guard++) {
        if (t->pos < 0 || t->pos >= s->len) { key_off(s, t); t->on = 0; return; }
        int b = d[t->pos++];
        if (b >= 0xE0) { flag(s, t, b); if (!t->on) return; continue; }
        if (b >= 0x80) {
            note(s, t, b);
            if (t->pos < s->len && d[t->pos] < 0x80) {
                t->dur = d[t->pos++];
                t->saved = t->dur * t->mult;
            }
            t->timeout = s->fmt == SMPS_Z80 ? t->saved : t->dur * t->mult;
            if (t->kind == 2) psg_env(s, t);
            return;
        }
        t->dur = b; t->saved = b * t->mult;
        t->timeout = s->fmt == SMPS_Z80 ? t->saved : b * t->mult;
        if (!t->tie) key_off(s, t); else { t->tie = 0; t->fill_cnt = 0; }
        return;
    }
    t->on = 0;
}

static void mk(smps_t *s, int kind, int ptr, int key, int vol, int idx)
{
    smps_track_t *t = &s->tr[s->ntracks++];
    memset(t, 0, sizeof *t);
    t->kind = kind; t->ptr = t->pos = ptr; t->key = s8(key); t->vol = vol;
    t->timeout = 1; t->mult = s->div; t->on = 1; t->noise = -1; t->midi = -1;
    t->hw = idx; t->pch = idx; t->pan = 0xC0;
    t->empty = ptr < 0 || ptr >= s->len || s->d[ptr] == 0xF2;
}

/* ---------- Z80: validacion y deteccion ---------- */

static int walk_z80(const uint8_t *d, int len, int p)
{
    for (int steps = 0; p >= 0 && p < len && steps < 120; steps++) {
        int b = d[p++];
        if (b >= 0xE0) {
            int n = smps_fargs_z80[b - 0xE0];
            if (n < 0) return 0;
            p += n;
            if (b == 0xF2 || b == 0xF6 || b == 0xE3) return 1;
        }
    }
    return 1;
}

int smps_z80_try(const uint8_t *d, int len, int base, int *onfm, int *onpsg, int *odiv, int *otempo)
{
    if (len < 12) return 0;
    int nfm = d[2], npsg = d[3], div = d[4], tempo = d[5];
    if (nfm < 1 || nfm > 7 || npsg > 3 || div < 1 || div > 16 || tempo == 0) return 0;
    int hdr = 6 + 4 * nfm + 6 * npsg;
    if (hdr > len) return 0;
    int vptr = (d[0] | (d[1] << 8)) - base;
    if (vptr < hdr || vptr > len) return 0;
    int real = 0, o = 6;
    for (int i = 0; i < nfm + npsg; i++) {
        int q = (d[o] | (d[o + 1] << 8)) - base;
        o += i < nfm ? 4 : 6;
        if (q < hdr || q >= len || !walk_z80(d, vptr > q ? vptr : len, q)) return 0;
        if (d[q] != 0xF2) real = 1;
    }
    if (!real) return 0;
    if (onfm) *onfm = nfm;
    if (onpsg) *onpsg = npsg;
    if (odiv) *odiv = div;
    if (otempo) *otempo = tempo;
    return 1;
}

/* Deduce la direccion base de un .bin suelto: 0x1380 (canciones de Sonic 2 descomprimidas), o la del primer
 * puntero menos el tamano de cabecera (con algo de holgura por relleno). Devuelve -1 si no encaja. */
int smps_z80_check(const uint8_t *d, int len, int *onfm, int *onpsg, int *odiv, int *otempo)
{
    if (len < 12) return -1;
    int nfm = d[2], npsg = d[3];
    if (nfm < 1 || nfm > 7 || npsg > 3) return -1;
    int hdr = 6 + 4 * nfm + 6 * npsg, mn = 0x10000, o = 6;
    for (int i = 0; i < nfm + npsg; i++) {
        int q = d[o] | (d[o + 1] << 8);
        o += i < nfm ? 4 : 6;
        if (q < mn) mn = q;
    }
    if (mn < 0x100) return -1;                        /* los punteros Z80 son direcciones, no desplazamientos */
    if (smps_z80_try(d, len, 0x1380, onfm, onpsg, odiv, otempo)) return 0x1380;
    for (int g = 0; g <= 32; g++) {
        int base = mn - hdr - g;
        if (base >= 0 && smps_z80_try(d, len, base, onfm, onpsg, odiv, otempo)) return base;
    }
    return -1;
}

int smps_detect(const uint8_t *d, int len, int *fmt, int *base)
{
    int b = smps_z80_check(d, len, NULL, NULL, NULL, NULL);
    if (b >= 0) { *fmt = SMPS_Z80; *base = b; return 1; }
    if (smps_valid_header(d, len)) { *fmt = SMPS_68K; *base = 0; return 1; }
    return 0;
}

int smps_init(smps_t *s, const uint8_t *d, int len, chips_t *c,
              const sample_t *samples, const psg_env_t *env, int nenv, int fmt, int base)
{
    int z80 = fmt == SMPS_Z80;
    if (z80) {
        if (base < 0) base = smps_z80_check(d, len, NULL, NULL, NULL, NULL);
        if (base < 0 || len < 12 || d[2] < 1 || d[2] > 7 || d[3] > 3) return -1;
    } else if (!smps_valid_header(d, len)) return -1;
    memset(s, 0, sizeof *s);
    s->d = d; s->len = len; s->chips = c; s->samples = samples;
    s->fmt = z80 ? SMPS_Z80 : SMPS_68K; s->base = z80 ? base : 0;
    if (!env) env = z80 ? smps_default_envs_z80(&nenv) : smps_default_envs(&nenv);
    s->env = env; s->nenv = nenv;
#define PTR(o) (z80 ? ((d[o] | (d[(o) + 1] << 8)) - base) : be16(d, o))
    s->vptr = PTR(0);
    int nfm = d[2], npsg = d[3];
    s->div = d[4]; s->tempo = d[5]; s->tt = s->tempo; s->tacc = s->tempo;
    s->nvoices = (len - s->vptr) / 25;
    if (s->nvoices < 0) s->nvoices = 0;
    int o = 6;
    if (o + 4 * nfm > len) return -1;
    mk(s, 0, PTR(o), 0, 0, 5); o += 4;
    for (int i = 0; i < nfm - 1; i++) { mk(s, 1, PTR(o), d[o + 2], d[o + 3], i); o += 4; }
    int first = 1 << 30;
    for (int i = 0; i < s->ntracks; i++) if (s->tr[i].ptr < first) first = s->tr[i].ptr;
    int gap = (first - o) / 6;
    if (!z80 && gap != npsg && gap >= 0 && gap <= 4) npsg = gap;
    if (s->ntracks + npsg > SMPS_MAX_TRACKS || o + 6 * npsg > len) return -1;
    for (int i = 0; i < npsg; i++) {
        mk(s, 2, PTR(o), d[o + 2], d[o + 3], i);
        s->tr[s->ntracks - 1].venv = d[o + 5];
        o += 6;
    }
#undef PTR
    s->nfm = nfm; s->npsg = npsg;
    for (int i = 0; i < s->ntracks; i++) {
        smps_track_t *t = &s->tr[i];
        if (t->kind == 1) ymw(s, t, 0xB4, 0xC0);
        if (t->kind == 2) psgw(s, 0x90 | (t->pch << 5) | 15);
    }
    return 0;
}

void smps_frame(smps_t *s)
{
    if (s->fmt == SMPS_Z80) {
        /* acumulador de 8 bits: si no hay acarreo, este cuadro se "salta" un tick en todas las pistas */
        int sum = s->tacc + s->tempo;
        s->tacc = sum & 255;
        if (sum < 256) for (int i = 0; i < s->ntracks; i++) s->tr[i].timeout++;
    } else if (--s->tt < 0) {
        s->tt = s->tempo;
        for (int i = 0; i < s->ntracks; i++) s->tr[i].timeout++;
    }
    int any = 0;
    for (int i = 0; i < s->ntracks; i++) {
        smps_track_t *t = &s->tr[i];
        if (!t->on) continue;
        any = 1;
        if (--t->timeout <= 0) next(s, t);
        else {
            if (t->fill && t->fill_cnt > 0 && --t->fill_cnt == 0 && !t->tie) key_off(s, t);
            vib(s, t);
            if (t->kind == 2) psg_env(s, t);
        }
    }
    if (!any) s->finished = 1;
}
