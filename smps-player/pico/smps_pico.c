/* smps_pico.c: envoltorio de PicoDrive para reproducir la musica de una ROM sin video ni entrada. */
#include <stdio.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <ctype.h>
#include <pico/pico_int.h>
#include "smps_pico.h"

static struct {
    int open, rate, game, booted, pal;
    char space; unsigned addr; int add;       /* buzon activo */
    short *snd; int sndcap;
    short *out; int outn, outcap;
    unsigned short *vout;
    int video, vl, vlines, vc, vcols;
    unsigned char patched[2048]; unsigned char pdata[2048][32];   /* ediciones de baldosas de la sesion */          /* video activado y geometria del ultimo cuadro */
} S;

/* ---- ganchos que PicoDrive espera de la plataforma ---- */
void lprintf(const char *fmt, ...) { (void)fmt; }
void emu_video_mode_change(int start_line, int line_count, int start_col, int col_count)
{ S.vl = start_line; S.vlines = line_count; S.vc = start_col; S.vcols = col_count; }
void emu_32x_startup(void) { PicoDrawSetOutFormat(PDF_RGB555, 0); }

static void snd_write(int len)
{
    int n = len / 4;                              /* len en bytes; 2 canales s16 */
    if (n > S.outcap) n = S.outcap;
    memcpy(S.out, S.snd, (size_t)n * 4);
    S.outn = n;
}

/* vaciado de cache de instrucciones (lo usa el compilador del SVP en ARM) */
void cache_flush_d_inval_i(void *start, void *end) { __builtin___clear_cache((char *)start, (char *)end); }

/* CD (MP3) no se usa */
int mp3_get_bitrate(void *f, int size) { (void)f; (void)size; return 0; }
void mp3_start_play(void *f, int pos) { (void)f; (void)pos; }
void mp3_update(int *buffer, int length, int stereo) { (void)buffer; (void)length; (void)stereo; }

/* memoria para el DRC del SH2 (32X) y mapeos: version POSIX */
#ifndef _WIN32
#include <sys/mman.h>
void *plat_mmap(unsigned long addr, size_t size, int need_exec, int is_fixed)
{
    (void)need_exec;
    void *r = mmap((void *)(uintptr_t)addr, size, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    if (r == MAP_FAILED) return NULL;
    if (addr != 0 && r != (void *)(uintptr_t)addr && is_fixed) { munmap(r, size); return NULL; }
    return r;
}
void *plat_mremap(void *ptr, size_t oldsize, size_t newsize)
{
    void *tmp = malloc(oldsize < newsize ? oldsize : newsize), *r;
    if (!tmp) return NULL;
    memcpy(tmp, ptr, oldsize < newsize ? oldsize : newsize);
    munmap(ptr, oldsize);
    r = mmap(ptr, newsize, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    if (r == MAP_FAILED) { free(tmp); return NULL; }
    memcpy(r, tmp, oldsize < newsize ? oldsize : newsize);
    free(tmp);
    return r;
}
void plat_munmap(void *ptr, size_t size) { if (ptr) munmap(ptr, size); }
void *plat_mem_get_for_drc(size_t size) { (void)size; return NULL; }
int plat_mem_set_exec(void *ptr, size_t size) { return mprotect(ptr, size, PROT_READ | PROT_WRITE | PROT_EXEC); }
#endif

int spm_api_version(void) { return SMPSPICO_API_VERSION; }

static int ci_find(const unsigned char *rom, int len, const char *needle)
{
    size_t nl = strlen(needle);
    for (int i = 0; i + (int)nl <= len; i++) {
        size_t k = 0;
        while (k < nl && toupper(rom[i + k]) == (unsigned char)needle[k]) k++;
        if (k == nl) return 1;
    }
    return 0;
}

static int detect(void)
{
    const unsigned char *r = Pico.rom;
    if (!r || Pico.romsize < 0x200) return SPM_GAME_UNKNOWN;
    char name[97];
    for (int i = 0; i < 96; i++) { unsigned char c = r[(0x120 + i) ^ 1];   /* PicoDrive guarda la ROM con los bytes de cada palabra intercambiados */ name[i] = (char)toupper(c >= 32 && c < 127 ? c : ' '); }
    name[96] = 0;
    if (strstr(name, "3D BLAST") || strstr(name, "SONIC 3D")) return SPM_GAME_S3D;
    if (strstr(name, "KNUCKLES")) return SPM_GAME_SK;
    if (strstr(name, "HEDGEHOG 3")) return SPM_GAME_S3;
    if (strstr(name, "HEDGEHOG 2")) return SPM_GAME_S2;
    if (strstr(name, "HEDGEHOG")) return SPM_GAME_S1;
    (void)ci_find;
    return SPM_GAME_UNKNOWN;
}

const char *spm_game_name(void)
{
    static const char *n[] = {"desconocido", "Sonic 1", "Sonic 2", "Sonic 3", "Sonic & Knuckles", "Sonic 3D Blast", "buzon personalizado"};
    return n[S.game >= 0 && S.game <= SPM_GAME_CUSTOM ? S.game : 0];
}

void spm_set_game(int g) { S.game = g; }
void spm_set_mailbox(char space, unsigned addr, int add) { S.game = SPM_GAME_CUSTOM; S.space = space; S.addr = addr; S.add = add; }

int spm_open(const char *path, int rate)
{
    if (S.open) spm_close();
    memset(&S, 0, sizeof S);
    PicoIn.opt = POPT_EN_STEREO | POPT_EN_FM | POPT_EN_PSG | POPT_EN_Z80 | POPT_EN_32X | POPT_EN_PWM
               | POPT_DIS_32C_BORDER;
#ifdef DRC_SH2
    PicoIn.opt |= POPT_EN_DRC;
#endif
    PicoIn.autoRgnOrder = 0x184;
    PicoIn.sndRate = rate > 0 ? rate : 44100;
    PicoInit();
    S.vout = (unsigned short *)calloc(320 * 240 + 64, 2);
    enum media_type_e m = PicoLoadMedia(path, NULL, 0, NULL, NULL, NULL, NULL);
    if (m == PM_BAD_DETECT || m == PM_BAD_CD || m == PM_BAD_CD_NO_BIOS || m == PM_ERROR) { PicoExit(); return -1; }
    PicoLoopPrepare();
    S.sndcap = 2 * 53267 / 50 + 2048;
    S.snd = (short *)calloc((size_t)S.sndcap * 2 + 64, sizeof(short));
    S.out = (short *)calloc((size_t)S.sndcap * 2 + 64, sizeof(short));
    S.outcap = S.sndcap;
    PicoIn.sndOut = S.snd;
    PicoIn.writeSound = snd_write;
    if (rate <= 0 || (PicoIn.sndRate > 52000 && PicoIn.sndRate < 54000)) PicoIn.sndRate = YM2612_NATIVE_RATE();
    PsndRerate(0);
    PicoDrawSetOutFormat(PDF_RGB555, 0);
    PicoDrawSetOutBuf(S.vout, 640);
    PicoIn.skipFrame = 1;                         /* sin video: solo emulacion y sonido */
    S.rate = PicoIn.sndRate;
    S.pal = Pico.m.pal;
    S.game = detect();
    S.open = 1;
    return 0;
}

void spm_close(void)
{
    if (!S.open) return;
    PicoExit();
    free(S.snd); free(S.out); free(S.vout);
    memset(&S, 0, sizeof S);
}

int spm_rate(void) { return S.rate; }
double spm_fps(void) { return Pico.m.pal ? 50.0 : 60.0; }
int spm_game(void) { return S.game; }
const unsigned char *spm_z80ram(void) { return PicoMem.zram; }
const unsigned char *spm_m68kram(void) { return PicoMem.ram; }

static uint32_t md_rgb(unsigned c);
static void put_tile(int t, const unsigned char *b)
{
    for (int i = 0; i < 16; i++) PicoMem.vram[(t & 0x7FF) * 16 + i] = (unsigned short)((b[i * 2] << 8) | b[i * 2 + 1]);
}
static void apply_patches(void)
{
    for (int t = 0; t < 2048; t++) if (S.patched[t]) put_tile(t, S.pdata[t]);
}

int spm_run(short *out, int max_samples)
{
    S.outn = 0;
    PicoIn.skipFrame = S.video ? 0 : 1;
    PicoFrame();
    apply_patches();
    int n = S.outn < max_samples ? S.outn : max_samples;
    if (out && n > 0) memcpy(out, S.out, (size_t)n * 4);
    return n;
}

int spm_boot(int frames)
{
    for (int i = 0; i < frames; i++) { PicoFrame(); }
    S.booted = 1;
    /* Los juegos con driver Z80 no necesitan la CPU 68k una vez cargado el driver: la congelamos para que
     * el juego no mande sus propios sonidos por encima de los que pedimos. */
    if (S.game == SPM_GAME_S2 || S.game == SPM_GAME_S3 || S.game == SPM_GAME_SK || S.game == SPM_GAME_S3D ||
        (S.game == SPM_GAME_CUSTOM && S.space == 'z'))
        SekSetStop(1);
    return 0;
}

static int wait_z80(unsigned addr, unsigned char want, int frames)
{
    for (int i = 0; i < frames; i++) {
        if (PicoMem.zram[addr] == want) return 1;
        PicoFrame();
    }
    return PicoMem.zram[addr] == want;
}

int spm_play(int id)
{
    switch (S.game) {
    case SPM_GAME_S2:
        /* QueueToPlay (zComRange+8) vale 0x80 cuando el driver esta libre */
        if (!wait_z80(0x1B88, 0x80, 120)) return -1;
        PicoMem.zram[0x1B88] = (unsigned char)id;
        return 0;
    case SPM_GAME_S3: case SPM_GAME_SK: case SPM_GAME_S3D:
        PicoMem.zram[0x1C0A] = (unsigned char)id;   /* zMusicNumber */
        return 0;
    case SPM_GAME_CUSTOM:
        if (S.space == 'z' && S.addr < 0x2000) { PicoMem.zram[S.addr] = (unsigned char)(id + S.add); return 0; }
        if (S.space == 'm' && S.addr >= 0xFF0000 && S.addr <= 0xFFFFFF) {
            PicoMem.ram[(S.addr & 0xFFFF) ^ 1] = (unsigned char)(id + S.add); return 0; }
        return -1;
    default:
        return -1;
    }
}

void spm_stop(void)
{
    if (S.game == SPM_GAME_S2) spm_play(0);
}

/* ---- video, mando y visor de VRAM (modo emulador) ---- */
/* Baldosa 't' de la VRAM como 32 bytes (4 bpp, en el orden de la consola). */
int spm_tile_get(int t, unsigned char *b)
{
    if (!S.open || t < 0 || t > 2047) return -1;
    for (int i = 0; i < 16; i++) { unsigned short w = PicoMem.vram[t * 16 + i]; b[i * 2] = w >> 8; b[i * 2 + 1] = w & 255; }
    return 0;
}
/* Edita la baldosa y la deja fija durante toda la sesion (se reescribe tras cada cuadro: el juego no la pisa). */
int spm_tile_patch(int t, const unsigned char *b)
{
    if (!S.open || t < 0 || t > 2047) return -1;
    memcpy(S.pdata[t], b, 32); S.patched[t] = 1; put_tile(t, b);
    return 0;
}
void spm_tile_unpatch(int t) { if (S.open && t >= 0 && t < 2048) S.patched[t] = 0; }
/* Paleta actual: 64 colores ARGB. */
int spm_cram(unsigned *argb)
{
    if (!S.open) return -1;
    for (int i = 0; i < 64; i++) argb[i] = md_rgb(PicoMem.cram[i]);
    return 0;
}

void spm_video(int on) { S.video = on; PicoIn.skipFrame = on ? 0 : 1; }
void spm_pad(unsigned bits) { PicoIn.pad[0] = (unsigned short)bits; }

static uint32_t md_rgb(unsigned c)            /* CRAM 0000BBB0GGG0RRR0 -> 0xAARRGGBB */
{
    unsigned r = (c >> 1) & 7, g = (c >> 5) & 7, b = (c >> 9) & 7;
    return 0xFF000000u | ((r * 255 / 7) << 16) | ((g * 255 / 7) << 8) | (b * 255 / 7);
}

int spm_frame(uint32_t *argb, int *w, int *h)
{
    if (!S.open || !S.video || !S.vout) return -1;
    int cols = (Pico.video.reg[12] & 1) ? 320 : 256;
    int lines = (Pico.video.reg[1] & 8) ? 240 : 224;
    int l0 = S.vlines == lines ? S.vl : (lines == 240 ? 0 : 8);
    if (l0 + lines > 240) l0 = 240 - lines;
    for (int y = 0; y < lines; y++) {
        const unsigned short *src = S.vout + (size_t)(l0 + y) * 320;
        for (int x = 0; x < cols; x++) {
            unsigned c = src[x];              /* RGB565 */
            unsigned r = (c >> 11) & 31, g = (c >> 5) & 63, b = c & 31;
            argb[y * cols + x] = 0xFF000000u | ((r << 3 | r >> 2) << 16) | ((g << 2 | g >> 4) << 8) | (b << 3 | b >> 2);
        }
    }
    *w = cols; *h = lines;
    return 0;
}

/* Dibuja la baldosa 't' de la VRAM (8x8, 4 bpp) en dst (stride px) con la paleta 'pal' (0..3). */
static void draw_tile(uint32_t *dst, int stride, unsigned t, int pal, int hflip, int vflip)
{
    const unsigned short *v = PicoMem.vram;
    for (int y = 0; y < 8; y++) {
        int sy = vflip ? 7 - y : y;
        unsigned a = ((t & 0x7FF) * 16 + sy * 2) & 0x7FFF;
        uint32_t row = ((uint32_t)v[a] << 16) | v[a + 1];
        for (int x = 0; x < 8; x++) {
            int sx = hflip ? 7 - x : x;
            unsigned ix = (row >> ((7 - sx) * 4)) & 15;
            dst[y * stride + x] = ix ? md_rgb(PicoMem.cram[(pal & 3) * 16 + ix]) : 0x00000000u;
        }
    }
}

/* Hoja de baldosas: las 2048 baldosas de la VRAM, 64 por fila -> imagen de 512x256 (argb debe tener 512*256). */
int spm_tiles(uint32_t *argb, int pal)
{
    if (!S.open) return -1;
    for (int i = 0; i < 512 * 256; i++) argb[i] = 0xFF202020u;
    for (int t = 0; t < 2048; t++) {
        uint32_t tmp[64];
        draw_tile(tmp, 8, (unsigned)t, pal, 0, 0);
        int bx = (t & 63) * 8, by = (t >> 6) * 8;
        for (int y = 0; y < 8; y++) for (int x = 0; x < 8; x++)
            if (tmp[y * 8 + x]) argb[(by + y) * 512 + bx + x] = tmp[y * 8 + x];
    }
    return 0;
}

/* Sprites cargados (tabla de atributos de sprites, siguiendo la lista enlazada). Cada uno se dibuja en una celda de
 * 32x32; la rejilla es de 10 columnas x 8 filas (imagen de 320x256, argb debe tener 320*256). info[i*6] = x, y, ancho,
 * alto (en baldosas), baldosa, paleta. Devuelve el numero de sprites. */
int spm_sprites(uint32_t *argb, int *info, int max)
{
    if (!S.open) return -1;
    for (int i = 0; i < 320 * 256; i++) argb[i] = 0xFF202020u;
    int h40 = Pico.video.reg[12] & 1;
    unsigned sat = ((unsigned)(Pico.video.reg[5] & (h40 ? 0x7E : 0x7F)) << 9) & 0xFFFF;
    int limit = h40 ? 80 : 64, n = 0, idx = 0;
    if (max > 80) max = 80;
    const unsigned char *vb = (const unsigned char *)PicoMem.vram;
    for (int guard = 0; guard < limit && n < max; guard++) {
        /* la VRAM esta guardada como palabras de 16 bits (valor de la palabra tal cual la escribio la CPU) */
        const unsigned short *w = PicoMem.vram + ((sat + (unsigned)idx * 8) >> 1);
        int y = w[0] & 0x3FF, hs = ((w[1] >> 10) & 3) + 1, vs = ((w[1] >> 8) & 3) + 1, link = w[1] & 0x7F;
        unsigned attr = w[2];
        int x = w[3] & 0x1FF;
        int pal = (attr >> 13) & 3, vf = (attr >> 12) & 1, hf = (attr >> 11) & 1;
        unsigned tile = attr & 0x7FF;
        uint32_t *cell = argb + (n / 10) * 32 * 320 + (n % 10) * 32;
        for (int cx = 0; cx < hs; cx++) for (int cy = 0; cy < vs; cy++) {
            int tx = hf ? hs - 1 - cx : cx, ty = vf ? vs - 1 - cy : cy;
            uint32_t tmp[64];
            draw_tile(tmp, 8, tile + (unsigned)(tx * vs + ty), pal, hf, vf);
            for (int yy = 0; yy < 8; yy++) for (int xx = 0; xx < 8; xx++)
                if (tmp[yy * 8 + xx]) cell[(cy * 8 + yy) * 320 + cx * 8 + xx] = tmp[yy * 8 + xx];
        }
        if (info) { info[n*6] = x - 128; info[n*6+1] = y - 128; info[n*6+2] = hs; info[n*6+3] = vs; info[n*6+4] = (int)tile; info[n*6+5] = pal; }
        n++;
        if (!link) break;
        idx = link;
    }
    (void)vb;
    return n;
}

/* ---- chips sueltos ---- */
static int chip_dac_en, chip_dac;
#include <pico/sound/ym2612.h>
#include <pico/sound/sn76496.h>

int spm_chip_open(int rate)
{
    YM2612Init_(OSC_NTSC / 7, rate, ST_SSG);
    SN76496_init(OSC_NTSC / 15, rate);
    SN76496Config(0xff);
    return 0;
}

void spm_chip_reset(void)
{
    chip_dac_en = 0; chip_dac = 0x80;
    YM2612ResetChip_();
    SN76496_init(OSC_NTSC / 15, 53267);
    SN76496Config(0xff);
}

/* El DAC de PicoDrive no sale de YM2612UpdateOne: la consola lo suma aparte (PsndDoDAC) con el ultimo valor escrito. Aqui igual. */

void spm_chip_ym_write(int port, int reg, int val)
{
    if (!port && reg == 0x2A) chip_dac = val & 255;
    else if (!port && reg == 0x2B) chip_dac_en = val & 0x80;
    YM2612Write_((unsigned)(port ? 2 : 0), (unsigned)reg);
    YM2612Write_((unsigned)(port ? 3 : 1), (unsigned)val);
}

void spm_chip_psg_write(int val) { SN76496Write(val & 255); }

void spm_chip_render(int *ym, short *psg, int n)
{
    memset(ym, 0, (size_t)n * 2 * sizeof *ym);
    YM2612UpdateOne_((s32 *)ym, n, 1, 1);
    if (chip_dac_en) {
        int d = (chip_dac - 0x80) << DAC_SHIFT;
        for (int i = 0; i < n * 2; i++) ym[i] += d;
    }
    memset(psg, 0, (size_t)n * 2 * sizeof *psg);
    SN76496Update(psg, n, 1);
}
