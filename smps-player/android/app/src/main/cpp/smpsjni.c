/* Puente JNI: expone el reproductor SMPS al Java. Todo bajo un mutex, el audio corre en otro hilo. */
#include <jni.h>
#include <math.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include "player.h"
#include "rom.h"
#include "picodrv.h"
#include "pico_songs.h"

static pthread_mutex_t mu = PTHREAD_MUTEX_INITIALIZER;
static player_t *P;
static rom_t R;
static int have_rom;
static uint8_t *song;      /* copia de la canción en reproducción (el driver apunta a ella) */
static int song_len;

#define J(name) Java_io_github_ender121_smpsplayer_Native_##name

JNIEXPORT void JNICALL J(init)(JNIEnv *env, jclass c, jint sr)
{
    (void)env; (void)c;
    pthread_mutex_lock(&mu);
    if (!P) { P = malloc(sizeof *P); player_init(P, sr, 60, CHIPS_FAST); }
    else P->sr = sr;
    pthread_mutex_unlock(&mu);
}

static int load_locked(const uint8_t *d, int len, int use_rom_env, int fmt, int base)
{
    uint8_t *copy = malloc(len ? len : 1);
    if (!copy) return -1;
    memcpy(copy, d, len);
    if (player_load_song(P, copy, len, use_rom_env && have_rom ? R.envs : NULL, use_rom_env && have_rom ? R.nenvs : 0, fmt, base)) {
        free(copy);
        return -1;
    }
    free(song);
    song = copy; song_len = len;
    return 0;
}

JNIEXPORT jint JNICALL J(loadSong)(JNIEnv *env, jclass c, jbyteArray arr)
{
    (void)c;
    jsize n = (*env)->GetArrayLength(env, arr);
    jbyte *b = (*env)->GetByteArrayElements(env, arr, NULL);
    if (!b) return -1;
    pthread_mutex_lock(&mu);
    int rc = P ? load_locked((const uint8_t *)b, n, 0, -1, -1) : -1;
    pthread_mutex_unlock(&mu);
    (*env)->ReleaseByteArrayElements(env, arr, b, JNI_ABORT);
    return rc;
}

JNIEXPORT jint JNICALL J(loadRom)(JNIEnv *env, jclass c, jbyteArray arr)
{
    (void)c;
    jsize n = (*env)->GetArrayLength(env, arr);
    uint8_t *copy = malloc(n ? n : 1);
    if (!copy) return -1;
    (*env)->GetByteArrayRegion(env, arr, 0, n, (jbyte *)copy);
    pthread_mutex_lock(&mu);
    if (have_rom) { rom_free(&R); have_rom = 0; }
    rom_load_buf(&R, copy, n);
    have_rom = 1;
    int count = R.nsongs;
    pthread_mutex_unlock(&mu);
    return count;
}

JNIEXPORT jobjectArray JNICALL J(romSongs)(JNIEnv *env, jclass c)
{
    (void)c;
    pthread_mutex_lock(&mu);
    int n = have_rom ? R.nsongs : 0;
    jclass sc = (*env)->FindClass(env, "java/lang/String");
    jobjectArray out = (*env)->NewObjectArray(env, n, sc, NULL);
    for (int i = 0; i < n; i++) {
        char line[160];
        rom_song_t *s = &R.songs[i];
        char id[16];
        if (s->id >= 0) snprintf(id, sizeof id, "ID%02X", s->id); else snprintf(id, sizeof id, "----");
        snprintf(line, sizeof line, "%s  0x%06X  %d B  %d FM/DAC + %d PSG  tempo %d/%d",
                 id, s->addr, s->len, s->nfm, s->npsg, s->tempo, s->div);
        jstring js = (*env)->NewStringUTF(env, line);
        (*env)->SetObjectArrayElement(env, out, i, js);
        (*env)->DeleteLocalRef(env, js);
    }
    pthread_mutex_unlock(&mu);
    return out;
}

JNIEXPORT jstring JNICALL J(romInfo)(JNIEnv *env, jclass c)
{
    (void)c;
    char line[160];
    pthread_mutex_lock(&mu);
    if (have_rom)
        snprintf(line, sizeof line, "%d KB, %d canciones SMPS, %d envolventes PSG%s", R.len / 1024, R.nsongs, R.nenvs,
                 R.nenvs ? "" : " (aproximadas)");
    else snprintf(line, sizeof line, "sin ROM");
    pthread_mutex_unlock(&mu);
    return (*env)->NewStringUTF(env, line);
}

JNIEXPORT jint JNICALL J(playRomSong)(JNIEnv *env, jclass c, jint idx)
{
    (void)env; (void)c;
    int rc = -1;
    pthread_mutex_lock(&mu);
    if (P && have_rom && idx >= 0 && idx < R.nsongs)
        rc = load_locked(R.data + R.songs[idx].addr, R.songs[idx].len, 1, R.songs[idx].fmt, R.songs[idx].base);
    pthread_mutex_unlock(&mu);
    return rc;
}

JNIEXPORT jbyteArray JNICALL J(romSongBytes)(JNIEnv *env, jclass c, jint idx)
{
    (void)c;
    jbyteArray out = NULL;
    pthread_mutex_lock(&mu);
    if (have_rom && idx >= 0 && idx < R.nsongs) {
        out = (*env)->NewByteArray(env, R.songs[idx].len);
        if (out) (*env)->SetByteArrayRegion(env, out, 0, R.songs[idx].len, (const jbyte *)(R.data + R.songs[idx].addr));
    }
    pthread_mutex_unlock(&mu);
    return out;
}

JNIEXPORT jint JNICALL J(songId)(JNIEnv *env, jclass c, jint idx)
{
    (void)env; (void)c;
    pthread_mutex_lock(&mu);
    int id = (have_rom && idx >= 0 && idx < R.nsongs) ? R.songs[idx].id : -1;
    pthread_mutex_unlock(&mu);
    return id;
}

/* ---- modo PicoDrive: la consola entera emulada por libsmpspico (se carga con dlopen) ---- */
static picodrv_t PD;
static int pico_on;
static short pico_buf[4096 * 2];
static int pico_n, pico_pos;

JNIEXPORT jint JNICALL J(picoOpen)(JNIEnv *env, jclass c, jstring lib, jstring rom, jint rate, jint boot, jint songId)
{
    (void)c;
    char err[256];
    const char *l = (*env)->GetStringUTFChars(env, lib, NULL);
    const char *r = (*env)->GetStringUTFChars(env, rom, NULL);
    int rc = 0;
    pthread_mutex_lock(&mu);
    if (pico_on) { PD.close(); picodrv_unload(&PD); pico_on = 0; }
    if (picodrv_load(&PD, l, err, sizeof err)) rc = -2;           /* biblioteca no incluida */
    else if (PD.open(r, rate)) { picodrv_unload(&PD); rc = -1; }  /* ROM no valida */
    else {
        if (boot >= 0) PD.boot(boot); else PD.video(1);   /* boot < 0: modo emulador (video, sin congelar el 68000) */
        if (songId >= 0) PD.play(songId);
        pico_on = 1; pico_n = pico_pos = 0;
        rc = PD.game() + 1;                                       /* 1 = juego no reconocido */
    }
    pthread_mutex_unlock(&mu);
    (*env)->ReleaseStringUTFChars(env, lib, l);
    (*env)->ReleaseStringUTFChars(env, rom, r);
    return rc;
}

JNIEXPORT jint JNICALL J(picoPlay)(JNIEnv *env, jclass c, jint id)
{
    (void)env; (void)c;
    int rc = -1;
    pthread_mutex_lock(&mu);
    if (pico_on) rc = PD.play(id);
    pthread_mutex_unlock(&mu);
    return rc;
}

/* ---- modo emulador: video, mando y visor de VRAM ---- */
static unsigned vid_buf[320 * 240];
static unsigned tile_buf[512 * 256], spr_buf[320 * 256];
static int spr_info[80 * 6];

JNIEXPORT void JNICALL J(picoPad)(JNIEnv *env, jclass c, jint bits)
{
    (void)env; (void)c;
    pthread_mutex_lock(&mu);
    if (pico_on) PD.pad((unsigned)bits);
    pthread_mutex_unlock(&mu);
}

/* Copia el ultimo cuadro (ARGB) a out (320*240 ints). Devuelve ancho<<16|alto, o -1. */
JNIEXPORT jint JNICALL J(picoFrame)(JNIEnv *env, jclass c, jintArray out)
{
    (void)c;
    int w = 0, h = 0, rc = -1;
    pthread_mutex_lock(&mu);
    if (pico_on && PD.frame(vid_buf, &w, &h) == 0) {
        (*env)->SetIntArrayRegion(env, out, 0, w * h, (const jint *)vid_buf);
        rc = (w << 16) | h;
    }
    pthread_mutex_unlock(&mu);
    return rc;
}

/* Hoja de baldosas de la VRAM (512x256) con la paleta pal. */
JNIEXPORT jint JNICALL J(picoTiles)(JNIEnv *env, jclass c, jintArray out, jint pal)
{
    (void)c;
    int rc = -1;
    pthread_mutex_lock(&mu);
    if (pico_on && PD.tiles(tile_buf, pal) == 0) {
        (*env)->SetIntArrayRegion(env, out, 0, 512 * 256, (const jint *)tile_buf);
        rc = 0;
    }
    pthread_mutex_unlock(&mu);
    return rc;
}

/* Sprites cargados: imagen 320x256 (rejilla de 10x8 celdas de 32x32) + info (6 ints por sprite). Devuelve cuantos. */
JNIEXPORT jint JNICALL J(picoSprites)(JNIEnv *env, jclass c, jintArray out, jintArray info)
{
    (void)c;
    int n = -1;
    pthread_mutex_lock(&mu);
    if (pico_on) {
        n = PD.sprites(spr_buf, spr_info, 80);
        if (n >= 0) {
            (*env)->SetIntArrayRegion(env, out, 0, 320 * 256, (const jint *)spr_buf);
            (*env)->SetIntArrayRegion(env, info, 0, 80 * 6, (const jint *)spr_info);
        }
    }
    pthread_mutex_unlock(&mu);
    return n;
}

/* Edicion de baldosas (32 bytes) y paleta (64 colores ARGB). */
JNIEXPORT jint JNICALL J(picoTileGet)(JNIEnv *env, jclass c, jint t, jbyteArray out)
{
    (void)c;
    unsigned char b[32];
    int rc = -1;
    pthread_mutex_lock(&mu);
    if (pico_on && PD.tile_get(t, b) == 0) { (*env)->SetByteArrayRegion(env, out, 0, 32, (const jbyte *)b); rc = 0; }
    pthread_mutex_unlock(&mu);
    return rc;
}

JNIEXPORT jint JNICALL J(picoTilePatch)(JNIEnv *env, jclass c, jint t, jbyteArray in)
{
    (void)c;
    unsigned char b[32];
    int rc = -1;
    (*env)->GetByteArrayRegion(env, in, 0, 32, (jbyte *)b);
    pthread_mutex_lock(&mu);
    if (pico_on) rc = PD.tile_patch(t, b);
    pthread_mutex_unlock(&mu);
    return rc;
}

JNIEXPORT void JNICALL J(picoTileUnpatch)(JNIEnv *env, jclass c, jint t)
{
    (void)env; (void)c;
    pthread_mutex_lock(&mu);
    if (pico_on) PD.tile_unpatch(t);
    pthread_mutex_unlock(&mu);
}

JNIEXPORT jint JNICALL J(picoCram)(JNIEnv *env, jclass c, jintArray out)
{
    (void)c;
    unsigned a[64];
    int rc = -1;
    pthread_mutex_lock(&mu);
    if (pico_on && PD.cram(a) == 0) { (*env)->SetIntArrayRegion(env, out, 0, 64, (const jint *)a); rc = 0; }
    pthread_mutex_unlock(&mu);
    return rc;
}

/* Lista de canciones del juego detectado: "XX  Nombre" (XX = ID hex que se pide al driver). */
JNIEXPORT jobjectArray JNICALL J(picoSongs)(JNIEnv *env, jclass c)
{
    int game = 0, n = 0;
    pthread_mutex_lock(&mu);
    if (pico_on) game = PD.game();
    pthread_mutex_unlock(&mu);
    const pico_song_t *l = pico_song_list(game, &n);
    jclass sc = (*env)->FindClass(env, "java/lang/String");
    jobjectArray arr = (*env)->NewObjectArray(env, n, sc, NULL);
    for (int i = 0; i < n; i++) {
        char line[96];
        snprintf(line, sizeof line, "%02X  %s", l[i].id, l[i].name);
        jstring s = (*env)->NewStringUTF(env, line);
        (*env)->SetObjectArrayElement(env, arr, i, s);
        (*env)->DeleteLocalRef(env, s);
    }
    return arr;
}

JNIEXPORT jstring JNICALL J(picoGame)(JNIEnv *env, jclass c)
{
    (void)c;
    char line[96] = "";
    pthread_mutex_lock(&mu);
    if (pico_on) snprintf(line, sizeof line, "%s", PD.game_name());
    pthread_mutex_unlock(&mu);
    return (*env)->NewStringUTF(env, line);
}

JNIEXPORT void JNICALL J(picoClose)(JNIEnv *env, jclass c)
{
    (void)env; (void)c;
    pthread_mutex_lock(&mu);
    if (pico_on) { PD.close(); picodrv_unload(&PD); pico_on = 0; }
    pthread_mutex_unlock(&mu);
}

/* Rellena out con `frames` cuadros estéreo de 16 bits. */
JNIEXPORT void JNICALL J(render)(JNIEnv *env, jclass c, jshortArray out, jint frames)
{
    (void)c;
    static float buf[4096 * 2];
    if (frames > 4096) frames = 4096;
    pthread_mutex_lock(&mu);
    if (pico_on) {
        jshort tmp[4096 * 2];
        for (int i = 0; i < frames; i++) {
            if (pico_pos >= pico_n) { pico_n = PD.run(pico_buf, 4096); pico_pos = 0; if (pico_n < 0) pico_n = 0; }
            if (!pico_n) { tmp[2 * i] = tmp[2 * i + 1] = 0; continue; }
            tmp[2 * i] = pico_buf[2 * pico_pos]; tmp[2 * i + 1] = pico_buf[2 * pico_pos + 1]; pico_pos++;
        }
        pthread_mutex_unlock(&mu);
        (*env)->SetShortArrayRegion(env, out, 0, frames * 2, tmp);
        return;
    }
    if (P) player_render(P, buf, frames); else memset(buf, 0, sizeof(float) * 2 * frames);
    pthread_mutex_unlock(&mu);
    jshort tmp[4096 * 2];
    for (int i = 0; i < frames * 2; i++) {
        float v = buf[i] * 32767.f;
        tmp[i] = (jshort)(v > 32767.f ? 32767 : v < -32768.f ? -32768 : lrintf(v));
    }
    (*env)->SetShortArrayRegion(env, out, 0, frames * 2, tmp);
}

JNIEXPORT jboolean JNICALL J(finished)(JNIEnv *env, jclass c)
{
    (void)env; (void)c;
    pthread_mutex_lock(&mu);
    int f = !pico_on && (!P || !P->loaded || P->smps.finished);
    pthread_mutex_unlock(&mu);
    return f ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL J(setMute)(JNIEnv *env, jclass c, jint ym, jint psg)
{
    (void)env; (void)c;
    pthread_mutex_lock(&mu);
    if (P) { P->ym_mute = (unsigned)ym; P->psg_mute = (unsigned)psg; chips_set_mute(P->chips, (unsigned)ym, (unsigned)psg); }
    pthread_mutex_unlock(&mu);
}

JNIEXPORT void JNICALL J(setFilter)(JNIEnv *env, jclass c, jint f)
{
    (void)env; (void)c;
    pthread_mutex_lock(&mu);
    if (P) P->filter = f;
    pthread_mutex_unlock(&mu);
}

JNIEXPORT void JNICALL J(setPal)(JNIEnv *env, jclass c, jboolean pal)
{
    (void)env; (void)c;
    pthread_mutex_lock(&mu);
    if (P) P->fps = pal ? 50 : 60;
    pthread_mutex_unlock(&mu);
}

static float g_vol = 0.7f;

/* Cambia el motor de sonido: 0 = ymfm, 1 = Nuked, 2 = chips de PicoDrive (libsmpspico en `lib`).
 * Con PicoDrive se cierra la consola emulada si estaba abierta (comparten el chip FM). Devuelve 0 o -1 si no esta disponible.
 * La cancion hay que volver a cargarla despues. */
JNIEXPORT jint JNICALL J(setEngine)(JNIEnv *env, jclass c, jint engine, jstring lib)
{
    (void)c;
    const char *l = lib ? (*env)->GetStringUTFChars(env, lib, NULL) : NULL;
    int rc = -1;
    pthread_mutex_lock(&mu);
    if (P) {
        if (engine == CHIPS_PICO) {
            if (l) chips_set_pico_lib(l);
            if (pico_on) { PD.close(); picodrv_unload(&PD); pico_on = 0; }
        }
        rc = player_set_engine(P, engine);
        if (rc == 0) {
            chips_set_gain(P->chips, 6.0 * (g_vol / 0.7), 1.0 * (g_vol / 0.7));
            chips_set_mute(P->chips, P->ym_mute, P->psg_mute);
        }
    }
    pthread_mutex_unlock(&mu);
    if (l) (*env)->ReleaseStringUTFChars(env, lib, l);
    return rc;
}

JNIEXPORT jint JNICALL J(engine)(JNIEnv *env, jclass c)
{
    (void)env; (void)c;
    pthread_mutex_lock(&mu);
    int e = P ? chips_engine(P->chips) : 0;
    pthread_mutex_unlock(&mu);
    return e;
}

JNIEXPORT jboolean JNICALL J(picoIsOpen)(JNIEnv *env, jclass c)
{
    (void)env; (void)c;
    pthread_mutex_lock(&mu);
    int o = pico_on;
    pthread_mutex_unlock(&mu);
    return o ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL J(setVolume)(JNIEnv *env, jclass c, jfloat v)
{
    (void)env; (void)c;
    g_vol = v;
    pthread_mutex_lock(&mu);
    if (P) chips_set_gain(P->chips, 6.0 * (v / 0.7), 1.0 * (v / 0.7));
    pthread_mutex_unlock(&mu);
}

/* Muestra DAC desde la ROM cargada: ranura 0x81..0x87, formato 0 = PCM 8 bits, 1 = DPCM 4 bits. */
JNIEXPORT jint JNICALL J(setDacRom)(JNIEnv *env, jclass c, jint id, jint off, jint len, jint fmt, jint hz)
{
    (void)env; (void)c;
    int rc = -1, n;
    pthread_mutex_lock(&mu);
    if (P && have_rom) {
        int8_t *d = rom_pcm_convert(R.data, R.len, off, len, fmt, &n);
        if (d) rc = player_set_sample(P, id, d, n, hz);
    }
    pthread_mutex_unlock(&mu);
    return rc;
}
