#include "rom.h"
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

static const int DPCM_TAB[16] = {0,1,2,4,8,16,32,64,128,-1,-2,-4,-8,-16,-32,-64};

uint8_t *file_read(const char *path, int *len)
{
    FILE *f = fopen(path, "rb");
    if (!f) return NULL;
    fseek(f, 0, SEEK_END);
    long n = ftell(f);
    fseek(f, 0, SEEK_SET);
    if (n < 0 || n > (64L << 20)) { fclose(f); return NULL; }
    uint8_t *b = malloc(n ? n : 1);
    if (!b || fread(b, 1, n, f) != (size_t)n) { free(b); fclose(f); return NULL; }
    fclose(f);
    *len = (int)n;
    return b;
}

static int be16(const uint8_t *r, int p) { return (r[p] << 8) | r[p + 1]; }
static unsigned r32(const uint8_t *r, int p)
{
    return (((unsigned)r[p] << 24) | (r[p + 1] << 16) | (r[p + 2] << 8) | r[p + 3]) & 0xFFFFFF;
}

/* Formato .smd: cabecera de 512 bytes y bloques de 16 KB con los bytes pares/impares separados. */
static uint8_t *deinterleave(uint8_t *u, int *len)
{
    if (*len > 512 && (*len - 512) % 16384 == 0 && u[8] == 0xAA && u[9] == 0xBB) {
        int n = (*len - 512) / 16384;
        uint8_t *out = malloc((size_t)n * 16384);
        if (!out) return u;
        for (int b = 0; b < n; b++) {
            const uint8_t *o = u + 512 + (size_t)b * 16384;
            for (int i = 0; i < 8192; i++) {
                out[(size_t)b * 16384 + 2 * i + 1] = o[i];
                out[(size_t)b * 16384 + 2 * i] = o[8192 + i];
            }
        }
        free(u);
        *len = n * 16384;
        return out;
    }
    return u;
}

static int walk_ok(const uint8_t *r, int p, int lim)
{
    for (int steps = 0; p < lim && steps < 80; steps++) {
        int b = r[p++];
        if (b >= 0xE0) {
            int n = smps_fargs[b - 0xE0];
            if (n < 0) return 0;
            p += n;
            if (b == 0xF2 || b == 0xF6 || b == 0xF9) return 1;
        }
    }
    return 1;
}

static int check_song(const uint8_t *r, int len, int a, rom_song_t *o)
{
    if (a + 6 > len) return 0;
    int nfm = r[a + 2], npsg = r[a + 3], div = r[a + 4], tempo = r[a + 5];
    if (nfm < 1 || nfm > 7 || npsg > 3 || div < 1 || div > 16 || tempo == 0) return 0;
    int v = be16(r, a), hdr = 6 + 4 * nfm + 6 * npsg;
    if (v < hdr || v > 0x4000 || a + v >= len) return 0;
    int ptrs[10], np = 0, p = a + 6, mn = 1 << 30;
    for (int i = 0; i < nfm; i++) { ptrs[np++] = be16(r, p); p += 4; }
    for (int i = 0; i < npsg; i++) { ptrs[np++] = be16(r, p); p += 6; }
    for (int i = 0; i < np; i++) if (ptrs[i] < mn) mn = ptrs[i];
    int gap = mn - hdr;
    if (gap < 0 || gap > 18 || gap % 6) return 0;
    int real = 0;
    for (int i = 0; i < np; i++) {
        if (ptrs[i] < hdr || ptrs[i] >= v || !walk_ok(r, a + ptrs[i], a + v)) return 0;
        if (r[a + ptrs[i]] != 0xF2) real = 1;
    }
    if (!real) return 0;
    o->fmt = SMPS_68K; o->base = 0; o->addr = a; o->nfm = nfm; o->npsg = npsg; o->div = div; o->tempo = tempo; o->vptr = v; o->id = -1;
    return 1;
}

static void scan_songs(rom_t *R)
{
    const uint8_t *r = R->data;
    int cap = 64;
    R->songs = malloc(cap * sizeof *R->songs);
    R->nsongs = 0;
    for (int a = 0; a + 6 < R->len; a += 2) {
        if (r[a + 2] < 1 || r[a + 2] > 7 || r[a + 3] > 3) continue;
        rom_song_t s;
        if (check_song(r, R->len, a, &s)) {
            if (R->nsongs == cap) { cap *= 2; R->songs = realloc(R->songs, cap * sizeof *R->songs); }
            R->songs[R->nsongs++] = s;
            a = ((a + s.vptr + 1) & ~1) - 2;
        }
    }
    for (int i = 0; i < R->nsongs; i++) {
        int next = i + 1 < R->nsongs ? R->songs[i + 1].addr : R->len;
        int l = next - R->songs[i].addr, m = R->songs[i].vptr + 25 * 20;
        R->songs[i].len = l < m ? l : m;
    }
}

static int env_at(const uint8_t *r, int len, unsigned p, psg_env_t *e)
{
    if (p <= 0x200 || p >= (unsigned)len - 2) return 0;
    int n = 0;
    for (int i = 0; i < 256; i++) {
        if ((int)p + i >= len) return 0;
        int b = r[p + i];
        if (b >= 0x80) {
            if (b > 0x84 || !n) return 0;
            if (e) { e->b[n] = b; if (b == 0x82 && p + i + 1 < (unsigned)len) e->b[n + 1] = r[p + i + 1]; }
            n += (b == 0x82) ? 2 : 1;
            if (e) e->n = n;
            return 1;
        }
        if (b > 0x1F) return 0;
        if (e) e->b[n] = b;
        n++;
    }
    return 0;
}

/* Canciones SMPS Z80 (Sonic 2/3): punteros little-endian absolutos dentro de la ventana de banco (>= 0x8000). */
static int in_68k_song(const rom_t *R, int a)
{
    for (int i = 0; i < R->nsongs; i++)
        if (R->songs[i].fmt == SMPS_68K && a >= R->songs[i].addr && a < R->songs[i].addr + R->songs[i].len) return 1;
    return 0;
}

static void scan_songs_z80(rom_t *R)
{
    const uint8_t *r = R->data;
    int cap = R->nsongs + 64;
    R->songs = realloc(R->songs, cap * sizeof *R->songs);
    for (int a = 0; a + 12 <= R->len; a++) {
        const uint8_t *d = r + a;
        if (d[2] < 1 || d[2] > 7 || d[3] > 3 || d[4] < 1 || d[4] > 16 || !d[5]) continue;
        int lim = R->len - a < 0x8000 ? R->len - a : 0x8000;
        int nfm, npsg, div, tempo;
        int base = 0x8000 + (a & 0x7FFF);   /* ventana de banco del Z80: direccion ROM -> direccion Z80 */
        if (!smps_z80_try(d, lim, base, &nfm, &npsg, &div, &tempo)) continue;
        int hdr = 6 + 4 * nfm + 6 * npsg;
        if (in_68k_song(R, a)) continue;
        int vptr = (d[0] | (d[1] << 8)) - base;
        if (R->nsongs == cap) { cap *= 2; R->songs = realloc(R->songs, cap * sizeof *R->songs); }
        rom_song_t *s = &R->songs[R->nsongs++];
        s->addr = a; s->id = -1; s->nfm = nfm; s->npsg = npsg; s->div = div; s->tempo = tempo;
        s->vptr = vptr; s->fmt = SMPS_Z80; s->base = base;
        s->len = vptr + 25 * 20 < lim ? vptr + 25 * 20 : lim;
        a += hdr - 1;
    }
    /* orden por direccion y longitud acotada por la siguiente cancion */
    for (int i = 1; i < R->nsongs; i++) {
        rom_song_t k = R->songs[i];
        int j = i - 1;
        while (j >= 0 && R->songs[j].addr > k.addr) { R->songs[j + 1] = R->songs[j]; j--; }
        R->songs[j + 1] = k;
    }
    for (int i = 0; i + 1 < R->nsongs; i++)
        if (R->songs[i].fmt == SMPS_Z80 && R->songs[i].addr + R->songs[i].len > R->songs[i + 1].addr)
            R->songs[i].len = R->songs[i + 1].addr - R->songs[i].addr;
}

static void scan_envs(rom_t *R)
{
    const uint8_t *r = R->data;
    int best_p = -1, best_n = 0;
    for (int p = 0; p + 4 <= R->len; p += 2) {
        unsigned first = r32(r, p);
        if (first >= (unsigned)R->len || !env_at(r, R->len, first, NULL)) continue;
        int q = p, n = 0;
        while (q + 4 <= R->len) {
            unsigned t = r32(r, q);
            if (t >= (unsigned)R->len || !env_at(r, R->len, t, NULL)) break;
            n++; q += 4;
        }
        if (n >= 5 && n > best_n) { best_n = n; best_p = p; }
        p = q - 2;
    }
    if (best_p < 0) return;
    R->envs = calloc(best_n, sizeof *R->envs);
    R->nenvs = best_n;
    R->env_addr = best_p;
    for (int i = 0; i < best_n; i++) env_at(r, R->len, r32(r, best_p + 4 * i), &R->envs[i]);
}

static int pcm_good(const uint8_t *r, int b)
{
    enum { BS = 256 };
    int sum = 0, sd = 0, mn = 255, mx = 0, prev = r[b * BS];
    for (int i = 0; i < BS; i++) {
        int v = r[b * BS + i];
        sum += v; sd += abs(v - prev); prev = v;
        if (v < mn) mn = v;
        if (v > mx) mx = v;
    }
    double mean = sum / (double)BS, d = sd / (double)BS;
    return mean > 96 && mean < 160 && d < 22 && d > 0.4 && (mx - mn) >= 20;
}

static int cmp_pcm(const void *a, const void *b) { return ((const rom_pcm_t *)b)->len - ((const rom_pcm_t *)a)->len; }

static void scan_pcm(rom_t *R)
{
    int nb = R->len / 256, start = -1, cap = 64;
    R->pcm = malloc(cap * sizeof *R->pcm);
    R->npcm = 0;
    for (int b = 0; b <= nb; b++) {
        int g = b < nb && pcm_good(R->data, b);
        if (g && start < 0) start = b;
        if (!g && start >= 0) {
            if (b - start >= 4) {
                if (R->npcm == cap) { cap *= 2; R->pcm = realloc(R->pcm, cap * sizeof *R->pcm); }
                R->pcm[R->npcm].off = start * 256;
                R->pcm[R->npcm].len = (b - start) * 256;
                R->npcm++;
            }
            start = -1;
        }
    }
    qsort(R->pcm, R->npcm, sizeof *R->pcm, cmp_pcm);
    if (R->npcm > 40) R->npcm = 40;
}

static void assign_ids(rom_t *R)
{
    const uint8_t *r = R->data;
    int best_p = -1, best_n = 0;
    for (int p = 0; p + 4 <= R->len; p += 2) {
        unsigned v = r32(r, p);
        int hit = 0;
        for (int i = 0; i < R->nsongs; i++) if ((unsigned)R->songs[i].addr == v) { hit = 1; break; }
        if (!hit) continue;
        int q = p, n = 0;
        for (;;) {
            if (q + 4 > R->len) break;
            unsigned w = r32(r, q);
            int h = 0;
            for (int i = 0; i < R->nsongs; i++) if ((unsigned)R->songs[i].addr == w) { h = 1; break; }
            if (!h) break;
            n++; q += 4;
        }
        if (n >= 3 && n > best_n) { best_n = n; best_p = p; }
        p = q - 2;
    }
    if (best_p < 0) return;
    for (int i = 0; i < best_n; i++) {
        unsigned w = r32(r, best_p + 4 * i);
        for (int k = 0; k < R->nsongs; k++)
            if ((unsigned)R->songs[k].addr == w && R->songs[k].id < 0) R->songs[k].id = 0x81 + i;
    }
}

int rom_load_buf(rom_t *R, uint8_t *u, int len)
{
    memset(R, 0, sizeof *R);
    R->data = deinterleave(u, &len);
    R->len = len;
    scan_songs(R);
    assign_ids(R);
    scan_songs_z80(R);
    scan_envs(R);
    scan_pcm(R);
    return 0;
}

int rom_load(rom_t *R, const char *path)
{
    int len;
    uint8_t *u = file_read(path, &len);
    if (!u) { memset(R, 0, sizeof *R); return -1; }
    return rom_load_buf(R, u, len);
}

void rom_free(rom_t *R)
{
    free(R->data); free(R->songs); free(R->envs); free(R->pcm);
    memset(R, 0, sizeof *R);
}

int8_t *rom_pcm_convert(const uint8_t *rom, int romlen, int off, int len, int fmt, int *outlen)
{
    if (off < 0 || len <= 0 || off + len > romlen) return NULL;
    int n = fmt ? len * 2 : len;
    int8_t *o = malloc(n);
    if (!o) return NULL;
    if (fmt) {
        int v = 0x80;
        for (int i = 0; i < len; i++) {
            int b = rom[off + i];
            v = (v + DPCM_TAB[b >> 4]) & 255; o[2 * i] = (int8_t)(v - 128);
            v = (v + DPCM_TAB[b & 15]) & 255; o[2 * i + 1] = (int8_t)(v - 128);
        }
    } else {
        for (int i = 0; i < len; i++) o[i] = (int8_t)(rom[off + i] - 128);
    }
    *outlen = n;
    return o;
}
