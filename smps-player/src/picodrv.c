#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include "picodrv.h"

#ifdef _WIN32
#include <windows.h>
#define LIBNAME "smpspico.dll"
static void *lib_open(const char *p) { return (void *)LoadLibraryA(p); }
static void *lib_sym(void *h, const char *n) { return (void *)GetProcAddress((HMODULE)h, n); }
static void lib_close(void *h) { FreeLibrary((HMODULE)h); }
#else
#include <dlfcn.h>
#ifdef __APPLE__
#define LIBNAME "libsmpspico.dylib"
#else
#define LIBNAME "libsmpspico.so"
#endif
static void *lib_open(const char *p) { return dlopen(p, RTLD_NOW | RTLD_LOCAL); }
static void *lib_sym(void *h, const char *n) { return dlsym(h, n); }
static void lib_close(void *h) { dlclose(h); }
#endif

#define SYM(field, name) do { *(void **)&p->field = lib_sym(p->lib, name); if (!p->field) { snprintf(err, errlen, "falta el simbolo %s", name); picodrv_unload(p); return -1; } } while (0)

int picodrv_load(picodrv_t *p, const char *path, char *err, int errlen)
{
    memset(p, 0, sizeof *p);
    const char *env = getenv("SMPS_PICO_LIB");
    const char *cand[4] = { path, env, "./" LIBNAME, LIBNAME };
    for (int i = 0; i < 4 && !p->lib; i++) if (cand[i] && *cand[i]) p->lib = lib_open(cand[i]);
    if (!p->lib) {
        snprintf(err, errlen, "no se encontro " LIBNAME " (compilala con pico/CMakeLists.txt y usa --pico-lib RUTA o SMPS_PICO_LIB)");
        return -1;
    }
    SYM(api_version, "spm_api_version");
    SYM(open, "spm_open"); SYM(close, "spm_close"); SYM(rate, "spm_rate"); SYM(game, "spm_game");
    SYM(game_name, "spm_game_name"); SYM(set_game, "spm_set_game"); SYM(set_mailbox, "spm_set_mailbox");
    SYM(boot, "spm_boot"); SYM(play, "spm_play"); SYM(stop, "spm_stop"); SYM(run, "spm_run"); SYM(fps, "spm_fps");
    SYM(video, "spm_video"); SYM(pad, "spm_pad"); SYM(frame, "spm_frame"); SYM(tiles, "spm_tiles"); SYM(sprites, "spm_sprites");
    SYM(tile_get, "spm_tile_get"); SYM(tile_patch, "spm_tile_patch"); SYM(tile_unpatch, "spm_tile_unpatch"); SYM(cram, "spm_cram");
    SYM(chip_open, "spm_chip_open"); SYM(chip_reset, "spm_chip_reset"); SYM(chip_ym_write, "spm_chip_ym_write");
    SYM(chip_psg_write, "spm_chip_psg_write"); SYM(chip_render, "spm_chip_render");
    if (p->api_version() != 4) { snprintf(err, errlen, "version de API incompatible"); picodrv_unload(p); return -1; }
    return 0;
}

void picodrv_unload(picodrv_t *p)
{
    if (p->lib) lib_close(p->lib);
    memset(p, 0, sizeof *p);
}
