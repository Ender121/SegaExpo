/* Lectura de ROMs de Mega Drive y extracción de canciones SMPS 68k, envolventes PSG y PCM. */
#ifndef ROM_H
#define ROM_H
#include <stdint.h>
#include "smps.h"

typedef struct { int addr, len, id, nfm, npsg, div, tempo, vptr, fmt, base; } rom_song_t;   /* fmt: SMPS_68K / SMPS_Z80 */
typedef struct { int off, len; } rom_pcm_t;

typedef struct {
    uint8_t *data; int len;
    rom_song_t *songs; int nsongs;
    psg_env_t *envs; int nenvs; int env_addr;   /* envs[0] es la envolvente 1 */
    rom_pcm_t *pcm; int npcm;
} rom_t;

uint8_t *file_read(const char *path, int *len);
int rom_load(rom_t *r, const char *path);   /* 0 = ok */
int rom_load_buf(rom_t *r, uint8_t *data, int len); /* toma posesión de data (malloc); 0 = ok */
void rom_free(rom_t *r);
/* Convierte a PCM de 8 bits con signo. fmt: 0 = PCM sin signo de 8 bits, 1 = DPCM de 4 bits. */
int8_t *rom_pcm_convert(const uint8_t *rom, int romlen, int off, int len, int fmt, int *outlen);

#endif
