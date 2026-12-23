/* smps-player: reproductor/extractor de SMPS 68k (Sonic 1) con YM2612 y SN76489 emulados. */
#include "picodrv.h"
#include "pico_songs.h"
#include <math.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#ifdef _WIN32
#include <direct.h>
#define MKDIR(d) _mkdir(d)
#else
#include <sys/stat.h>
#define MKDIR(d) mkdir(d, 0777)
#endif
#ifdef HAVE_SDL2
#define SDL_MAIN_HANDLED
#include <SDL.h>
#endif
#include "player.h"
#include "rom.h"
#include "wav.h"

static void usage(void)
{
    puts("smps-player " SMPS_VERSION " - SMPS 68k (Sonic 1) con YM2612 + SN76489 emulados\n\n"
"Uso:\n"
"  smps-player CANCION.bin [opciones]       reproduce un .bin suelto\n"
"  smps-player --rom JUEGO.bin --list       lista canciones/envolventes/PCM de la ROM\n"
"  smps-player --rom JUEGO.bin --song 85    reproduce el ID 0x85 de la ROM\n"
"  smps-player --rom JUEGO.bin --extract DIR   extrae IDxx.bin, envolventes y PCM candidatos\n\n"
"Opciones:\n"
"  --wav SALIDA.wav     renderiza a WAV en vez de usar el audio (sin SDL2 es lo unico disponible)\n"
"  --seconds N          duracion maxima (defecto 60 en WAV; en vivo hasta que termine)\n"
"  --rate HZ            frecuencia de salida (defecto 48000)\n"
"  --pal                50 Hz en vez de 60 Hz\n"
"  --filter 0|1|2       0 ninguno, 1 Model 1 (3,4 kHz), 2 suave (8 kHz)\n"
"  --volume V           ganancia 0..2 (defecto 0.7)\n"
"  --psg-gain G         mezcla PSG (defecto 1.0)\n"
"  --mute LISTA         silencia canales: fm1..fm6 (dac = fm6), psg1..psg4. Ej: --mute fm2,psg3\n"
"  --dac N=ARCHIVO      muestra DAC 81..87 desde WAV o PCM crudo de 8 bits sin signo (13 kHz)\n"
"  --dac-rom N=OFF:LEN:pcm|dpcm:HZ   muestra DAC leida de la ROM (OFF en hex)\n"
"  --assert-sound       sale con error si el resultado es silencio (para pruebas)\n"
"  --format auto|68k|z80   formato SMPS (por defecto se detecta; Z80 = Sonic 2/3)\n"
"  --z80-base HEX       direccion Z80 de los punteros del primer byte (por defecto se deduce)\n"
"  --exact              motor Nuked ciclo a ciclo (mas fiel al chip, ~8x mas lento)\n"
"  --pico-chips         YM2612 y SN76489 del nucleo de PicoDrive (necesita --pico-lib)\n"
"  --fast               motor rapido (ymfm + PSG ligera), por defecto\n"
"  --stats              muestra picos por canal al final\n\n"
"Modo PicoDrive (emula la consola entera; necesita libsmpspico, ver pico/):\n"
"  smps-player --rom JUEGO.md --pico --song 05      el juego carga su propio driver y suena la cancion ID\n"
"  --pico               usar PicoDrive en vez del driver SMPS propio (sirve S1/S2/S3/S&K/3D Blast y mas)\n"
"  --pico-lib RUTA      ruta de libsmpspico (o variable SMPS_PICO_LIB)\n"
"  --pico-boot N        cuadros de arranque antes de pedir la cancion (defecto 240)\n"
"  --game s2|s3|sk|s3d  fuerza el juego si no se detecta por la cabecera\n"
"  --mailbox z:DIR[+N]  buzon propio: z = RAM del Z80 (hex), m = RAM del 68k (FFxxxx); +N se suma al ID\n");
}

static int parse_mute(const char *s, unsigned *ym, unsigned *psg)
{
    char buf[128];
    strncpy(buf, s, sizeof buf - 1); buf[sizeof buf - 1] = 0;
    for (char *t = strtok(buf, ","); t; t = strtok(NULL, ",")) {
        int n;
        if (sscanf(t, "fm%d", &n) == 1 && n >= 1 && n <= 6) *ym |= 1u << (n - 1);
        else if (!strcmp(t, "dac")) *ym |= 1u << 5;
        else if (sscanf(t, "psg%d", &n) == 1 && n >= 1 && n <= 4) *psg |= 1u << (n - 1);
        else { fprintf(stderr, "canal desconocido: %s\n", t); return -1; }
    }
    return 0;
}

typedef struct { int id, mode; char *arg; } dacopt_t;

#ifdef HAVE_SDL2
static void sdl_cb(void *u, Uint8 *stream, int bytes)
{
    player_t *p = u;
    int frames = bytes / 8;
    float *f = (float *)stream;
    player_render(p, f, frames);
}
#endif

static void mkdir_p(const char *d) { MKDIR(d); }

static int extract(rom_t *R, const char *dir)
{
    mkdir_p(dir);
    char path[1024];
    for (int i = 0; i < R->nsongs; i++) {
        rom_song_t *s = &R->songs[i];
        if (s->id >= 0) snprintf(path, sizeof path, "%s/ID%02X.bin", dir, s->id);
        else snprintf(path, sizeof path, "%s/%s_%06X.bin", dir, s->fmt == SMPS_Z80 ? "z80song" : "song", s->addr);
        FILE *f = fopen(path, "wb");
        if (!f) { perror(path); return -1; }
        fwrite(R->data + s->addr, 1, s->len, f);
        fclose(f);
    }
    if (R->nenvs) {
        snprintf(path, sizeof path, "%s/psg_envelopes.txt", dir);
        FILE *f = fopen(path, "w");
        if (f) {
            fprintf(f, "# Envolventes PSG leidas de la ROM (tabla en 0x%06X)\n", R->env_addr);
            for (int i = 0; i < R->nenvs; i++) {
                fprintf(f, "%d:", i + 1);
                for (int k = 0; k < R->envs[i].n; k++) fprintf(f, " %02X", R->envs[i].b[k]);
                fputc('\n', f);
            }
            fclose(f);
        }
    }
    for (int i = 0; i < R->npcm; i++) {
        int n;
        int8_t *d = rom_pcm_convert(R->data, R->len, R->pcm[i].off, R->pcm[i].len, 0, &n);
        if (!d) continue;
        snprintf(path, sizeof path, "%s/pcm_%06X.wav", dir, R->pcm[i].off);
        wav_write8_mono(path, d, n, 16000);
        free(d);
    }
    printf("Extraidos: %d canciones, %d envolventes, %d candidatos PCM -> %s\n", R->nsongs, R->nenvs, R->npcm, dir);
    return 0;
}

/* ---------- modo PicoDrive ---------- */
typedef struct {
    picodrv_t *pd; short *tmp; int tmpn, tmppos; float vol;
} picoaudio_t;

static void pico_fill(picoaudio_t *a, float *out, int frames)
{
    for (int i = 0; i < frames; i++) {
        if (a->tmppos >= a->tmpn) { a->tmpn = a->pd->run(a->tmp, 4096); a->tmppos = 0; if (a->tmpn <= 0) a->tmpn = 0; }
        if (a->tmpn == 0) { out[2 * i] = out[2 * i + 1] = 0; continue; }
        out[2 * i]     = a->tmp[2 * a->tmppos]     * (a->vol / 32768.f);
        out[2 * i + 1] = a->tmp[2 * a->tmppos + 1] * (a->vol / 32768.f);
        a->tmppos++;
    }
}

#ifdef HAVE_SDL2
static void sdl_pico_cb(void *ud, Uint8 *stream, int len)
{
    pico_fill((picoaudio_t *)ud, (float *)stream, len / 8);
}
#endif

static int run_pico(const char *rom, int song, int rate, double seconds, const char *wavout, int boot,
                    const char *lib, const char *game, const char *mailbox, double volume, int assert_sound, int list)
{
    picodrv_t pd; char err[256];
    if (picodrv_load(&pd, lib, err, sizeof err)) { fprintf(stderr, "%s\n", err); return 1; }
    if (pd.open(rom, rate)) { fprintf(stderr, "PicoDrive no pudo abrir %s\n", rom); picodrv_unload(&pd); return 1; }
    if (game) {
        static const char *names[] = { "", "s1", "s2", "s3", "sk", "s3d" };
        int g = 0;
        for (int i = 1; i < 6; i++) if (!strcmp(game, names[i])) g = i;
        if (!g) { fprintf(stderr, "--game: usa s1, s2, s3, sk o s3d\n"); return 2; }
        pd.set_game(g);
    }
    if (mailbox) {
        char sp = mailbox[0]; unsigned addr = 0; int add = 0;
        if ((sp != 'z' && sp != 'm') || mailbox[1] != ':') { fprintf(stderr, "--mailbox z:DIR[+N] o m:FFxxxx[+N]\n"); return 2; }
        const char *pl = strchr(mailbox, '+');
        addr = (unsigned)strtoul(mailbox + 2, NULL, 16);
        if (pl) add = (int)strtol(pl + 1, NULL, 16);
        pd.set_mailbox(sp, addr, add);
    }
    printf("Juego: %s (%s)\n", pd.game_name(), rom);
    if (pd.game() == 0) { fprintf(stderr, "No se reconoce el juego: usa --game o --mailbox.\n"); }
    if (list) {
        int n; const pico_song_t *l = pico_song_list(pd.game(), &n);
        for (int i = 0; i < n; i++) printf("%02X  %s\n", l[i].id, l[i].name);
        picodrv_unload(&pd);
        return 0;
    }
    pd.boot(boot);
    if (song >= 0 && pd.play(song)) { fprintf(stderr, "No se pudo pedir la cancion %02X (buzon no disponible).\n", song); }
    int sr = pd.rate();
    picoaudio_t A = { &pd, malloc(4096 * 4), 0, 0, (float)(volume / 0.7) };
    int rc = 0;
    if (wavout) {
        if (seconds < 0) seconds = 60;
        int total = (int)(seconds * sr), done = 0;
        int16_t *pcm = malloc((size_t)total * 4 + 4);
        double sumsq = 0; float peak = 0;
        float *buf = malloc(2048 * 2 * sizeof *buf);
        while (done < total) {
            int n = total - done < 2048 ? total - done : 2048;
            pico_fill(&A, buf, n);
            for (int i = 0; i < n * 2; i++) {
                float v = buf[i]; if (v > 1) v = 1; if (v < -1) v = -1;
                sumsq += (double)v * v; if (fabsf(v) > peak) peak = fabsf(v);
                pcm[done * 2 + i] = (int16_t)lrintf(v * 32767.f);
            }
            done += n;
        }
        if (wav_write16(wavout, pcm, done, sr)) { perror(wavout); rc = 1; }
        else {
            double rms = sqrt(sumsq / (done * 2.0 + 1));
            printf("%s: %.2f s, pico %.3f, RMS %.4f\n", wavout, done / (double)sr, peak, rms);
            if (assert_sound && rms < 0.001) { fprintf(stderr, "ERROR: salida en silencio\n"); rc = 3; }
        }
        free(buf); free(pcm);
    } else {
#ifdef HAVE_SDL2
        SDL_SetMainReady();
        if (SDL_Init(SDL_INIT_AUDIO) < 0) { fprintf(stderr, "SDL: %s\n", SDL_GetError()); return 1; }
        SDL_AudioSpec want, got; SDL_zero(want);
        want.freq = sr; want.format = AUDIO_F32SYS; want.channels = 2; want.samples = 1024;
        want.callback = sdl_pico_cb; want.userdata = &A;
        SDL_AudioDeviceID dev = SDL_OpenAudioDevice(NULL, 0, &want, &got, 0);
        if (!dev) { fprintf(stderr, "SDL: %s\n", SDL_GetError()); return 1; }
        SDL_PauseAudioDevice(dev, 0);
        printf("Reproduciendo (%d Hz). Ctrl+C para salir.\n", got.freq);
        Uint32 t0 = SDL_GetTicks();
        while (seconds < 0 || (SDL_GetTicks() - t0) / 1000.0 < seconds) SDL_Delay(50);
        SDL_CloseAudioDevice(dev);
        SDL_Quit();
#else
        fprintf(stderr, "Compilado sin SDL2: usa --wav SALIDA.wav para renderizar.\n"); rc = 2;
#endif
    }
    free(A.tmp);
    pd.close();
    picodrv_unload(&pd);
    return rc;
}

int main(int argc, char **argv)
{
    const char *bin = NULL, *rompath = NULL, *wavout = NULL, *extdir = NULL;
    int fmt = -1, zbase = -1, exact = 0, song = -1, list = 0, rate = 48000, fps = 60, filter = 0, assert_sound = 0, stats = 0;
    double seconds = -1, volume = 0.7, psg_gain = 1.0;
    unsigned ymm = 0, psgm = 0;
    int use_pico = 0, pboot = 240;
    const char *plib = NULL, *pgame = NULL, *pmail = NULL;
    dacopt_t dacs[16];
    int ndac = 0;

    for (int i = 1; i < argc; i++) {
        const char *a = argv[i];
#define NEXT (i + 1 < argc ? argv[++i] : (fprintf(stderr, "falta valor para %s\n", a), exit(2), (char *)0))
        if (!strcmp(a, "-h") || !strcmp(a, "--help")) { usage(); return 0; }
        else if (!strcmp(a, "--rom")) rompath = NEXT;
        else if (!strcmp(a, "--song")) song = (int)strtol(NEXT, NULL, 16);
        else if (!strcmp(a, "--list")) list = 1;
        else if (!strcmp(a, "--extract")) extdir = NEXT;
        else if (!strcmp(a, "--wav")) wavout = NEXT;
        else if (!strcmp(a, "--seconds")) seconds = atof(NEXT);
        else if (!strcmp(a, "--rate")) rate = atoi(NEXT);
        else if (!strcmp(a, "--pal")) fps = 50;
        else if (!strcmp(a, "--filter")) filter = atoi(NEXT);
        else if (!strcmp(a, "--volume")) volume = atof(NEXT);
        else if (!strcmp(a, "--psg-gain")) psg_gain = atof(NEXT);
        else if (!strcmp(a, "--mute")) { if (parse_mute(NEXT, &ymm, &psgm)) return 2; }
        else if (!strcmp(a, "--assert-sound")) assert_sound = 1;
        else if (!strcmp(a, "--stats")) stats = 1;
        else if (!strcmp(a, "--format")) {
            const char *v = NEXT;
            fmt = !strcmp(v, "z80") ? SMPS_Z80 : !strcmp(v, "68k") ? SMPS_68K : -1;
        }
        else if (!strcmp(a, "--z80-base")) zbase = (int)strtol(NEXT, NULL, 16);
        else if (!strcmp(a, "--pico")) use_pico = 1;
        else if (!strcmp(a, "--pico-lib")) plib = NEXT;
        else if (!strcmp(a, "--pico-boot")) pboot = atoi(NEXT);
        else if (!strcmp(a, "--game")) pgame = NEXT;
        else if (!strcmp(a, "--mailbox")) pmail = NEXT;
        else if (!strcmp(a, "--exact")) exact = 1;
        else if (!strcmp(a, "--pico-chips")) exact = 2;
        else if (!strcmp(a, "--fast")) exact = 0;
        else if (!strcmp(a, "--dac") || !strcmp(a, "--dac-rom")) {
            char *v = NEXT;
            if (ndac >= 16 || !strchr(v, '=')) { fprintf(stderr, "uso: %s N=...\n", a); return 2; }
            dacs[ndac].mode = a[5] == '-';
            dacs[ndac].id = (int)strtol(v, NULL, 16);
            dacs[ndac].arg = strchr(v, '=') + 1;
            ndac++;
        }
        else if (a[0] == '-') { fprintf(stderr, "opcion desconocida: %s\n", a); usage(); return 2; }
        else bin = a;
    }
    if (rate < 8000 || rate > 192000) { fprintf(stderr, "--rate fuera de rango\n"); return 2; }
    if (!bin && !rompath) { usage(); return 2; }
    if (use_pico) {
        if (!rompath) { fprintf(stderr, "--pico requiere --rom JUEGO\n"); return 2; }
        return run_pico(rompath, song, rate, seconds, wavout, pboot, plib, pgame, pmail, volume, assert_sound, list);
    }

    rom_t R; int have_rom = 0;
    if (rompath) {
        if (rom_load(&R, rompath)) { fprintf(stderr, "no se pudo leer la ROM %s\n", rompath); return 1; }
        have_rom = 1;
        if (list || extdir) {
            printf("ROM: %d KB, %d canciones SMPS, %d envolventes PSG%s\n", R.len / 1024, R.nsongs, R.nenvs,
                   R.nenvs ? "" : " (se usaran las aproximadas)");
            if (list) {
                for (int i = 0; i < R.nsongs; i++) {
                    rom_song_t *s = &R.songs[i];
                    if (s->id >= 0) printf("  ID%02X", s->id); else printf("  ----");
                    printf("  0x%06X  %5d B  %d FM/DAC %d PSG  tempo %d /%d%s\n", s->addr, s->len, s->nfm, s->npsg, s->tempo, s->div, s->fmt == SMPS_Z80 ? "  [Z80]" : "");
                }
                for (int i = 0; i < R.npcm; i++) printf("  PCM? 0x%06X  %d B\n", R.pcm[i].off, R.pcm[i].len);
            }
            if (extdir && extract(&R, extdir)) return 1;
            rom_free(&R);
            return 0;
        }
    }

    uint8_t *data = NULL; int dlen = 0;
    if (bin) data = file_read(bin, &dlen);
    else if (have_rom && song >= 0) {
        for (int i = 0; i < R.nsongs; i++) if (R.songs[i].id == song) {
            dlen = R.songs[i].len; data = malloc(dlen); memcpy(data, R.data + R.songs[i].addr, dlen);
            fmt = R.songs[i].fmt; zbase = R.songs[i].base; break;
        }
    }
    if (!data) { fprintf(stderr, "no se encontro la cancion (usa --list para ver los IDs)\n"); return 1; }

    player_t *P = malloc(sizeof *P);
    if (exact == 2) chips_set_pico_lib(plib);
    player_init(P, rate, fps, exact == 2 ? CHIPS_PICO : exact ? CHIPS_EXACT : CHIPS_FAST);
    if (exact == 2 && chips_engine(P->chips) != CHIPS_PICO) fprintf(stderr, "Aviso: no se pudo cargar libsmpspico; se usa el motor rapido.\n");
    else if (exact == 1 && chips_engine(P->chips) != CHIPS_EXACT) fprintf(stderr, "Aviso: este binario no incluye el motor exacto; se usa el rapido.\n");
    P->filter = filter; P->ym_mute = ymm; P->psg_mute = psgm;
    for (int i = 0; i < ndac; i++) {
        if (dacs[i].mode == 0) {
            int n; double hz = 13000;
            int8_t *d = wav_read8(dacs[i].arg, &n, &hz);
            if (!d) {
                int len; uint8_t *raw = file_read(dacs[i].arg, &len);
                if (!raw) { fprintf(stderr, "no se pudo leer %s\n", dacs[i].arg); return 1; }
                d = malloc(len); for (int k = 0; k < len; k++) d[k] = (int8_t)(raw[k] - 128);
                free(raw); n = len;
            }
            player_set_sample(P, dacs[i].id, d, n, hz);
        } else {
            if (!have_rom) { fprintf(stderr, "--dac-rom requiere --rom\n"); return 2; }
            unsigned off; int len, hz; char fmt[8] = "";
            if (sscanf(dacs[i].arg, "%x:%d:%7[a-z]:%d", &off, &len, fmt, &hz) != 4) { fprintf(stderr, "formato: OFF:LEN:pcm|dpcm:HZ\n"); return 2; }
            int n; int8_t *d = rom_pcm_convert(R.data, R.len, (int)off, len, !strcmp(fmt, "dpcm"), &n);
            if (!d) { fprintf(stderr, "rango fuera de la ROM\n"); return 1; }
            player_set_sample(P, dacs[i].id, d, n, hz);
        }
    }
    if (player_load_song(P, data, dlen, have_rom ? R.envs : NULL, have_rom ? R.nenvs : 0, fmt, zbase)) {
        fprintf(stderr, "cabecera SMPS 68k invalida\n"); return 1;
    }
    /* volume 0.7 = ganancia base de la version web */
    chips_set_gain(P->chips, 6.0 * (volume / 0.7), psg_gain * (volume / 0.7));

    int live = !wavout;
#ifndef HAVE_SDL2
    if (live) { fprintf(stderr, "Compilado sin SDL2: usa --wav SALIDA.wav para renderizar.\n"); return 2; }
#endif
    if (live) {
#ifdef HAVE_SDL2
        SDL_SetMainReady();
        if (SDL_Init(SDL_INIT_AUDIO) < 0) { fprintf(stderr, "SDL: %s\n", SDL_GetError()); return 1; }
        SDL_AudioSpec want, got;
        SDL_zero(want);
        want.freq = rate; want.format = AUDIO_F32SYS; want.channels = 2; want.samples = 1024;
        want.callback = sdl_cb; want.userdata = P;
        SDL_AudioDeviceID dev = SDL_OpenAudioDevice(NULL, 0, &want, &got, 0);
        if (!dev) { fprintf(stderr, "SDL: %s\n", SDL_GetError()); return 1; }
        P->sr = got.freq;
        SDL_PauseAudioDevice(dev, 0);
        printf("Reproduciendo (%d Hz). Ctrl+C para salir.\n", got.freq);
        Uint32 t0 = SDL_GetTicks();
        while (!P->smps.finished && (seconds < 0 || (SDL_GetTicks() - t0) / 1000.0 < seconds)) SDL_Delay(50);
        SDL_Delay(500);
        SDL_CloseAudioDevice(dev);
        SDL_Quit();
#endif
    } else {
        if (seconds < 0) seconds = 60;
        int total = (int)(seconds * rate), chunk = 1024, done = 0;
        float *buf = malloc((size_t)chunk * 2 * sizeof *buf);
        int16_t *pcm = malloc((size_t)total * 4 + 4);
        double sumsq = 0; float peak = 0;
        int tail = 0;
        while (done < total) {
            int n = total - done < chunk ? total - done : chunk;
            player_render(P, buf, n);
            for (int i = 0; i < n * 2; i++) {
                float v = buf[i];
                sumsq += (double)v * v;
                if (fabsf(v) > peak) peak = fabsf(v);
                pcm[done * 2 + i] = (int16_t)lrintf(v * 32767.f);
            }
            done += n;
            if (P->smps.finished) { if (++tail > rate / chunk) break; } /* ~1 s de cola de release */
        }
        if (wav_write16(wavout, pcm, done, P->sr)) { perror(wavout); return 1; }
        double rms = sqrt(sumsq / (done * 2.0 + 1));
        printf("%s: %.2f s, pico %.3f, RMS %.4f\n", wavout, done / (double)P->sr, peak, rms);
        if (stats) {
            for (int c = 0; c < 6; c++) printf("  YM%d pico %d\n", c + 1, chips_ym_peak(P->chips, c));
        }
        free(buf); free(pcm);
        if (assert_sound && rms < 0.001) { fprintf(stderr, "ERROR: salida en silencio\n"); return 3; }
    }
    player_free(P); free(P); free(data);
    if (have_rom) rom_free(&R);
    return 0;
}
