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
} S;

/* ---- ganchos que PicoDrive espera de la plataforma ---- */
void lprintf(const char *fmt, ...) { (void)fmt; }
void emu_video_mode_change(int start_line, int line_count, int start_col, int col_count)
{ (void)start_line; (void)line_count; (void)start_col; (void)col_count; }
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

int spm_run(short *out, int max_samples)
{
    S.outn = 0;
    PicoIn.skipFrame = 1;
    PicoFrame();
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
