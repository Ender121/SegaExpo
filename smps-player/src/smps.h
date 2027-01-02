/* Driver SMPS 68k (estilo Sonic 1). Port del driver de referencia en JS. */
#ifndef SMPS_H
#define SMPS_H
#include <stddef.h>
#include <stdint.h>
#include "chips.h"

#define SMPS_MAX_TRACKS 11

enum { SMPS_68K = 0, SMPS_Z80 = 1 };
#define SMPS_MAX_ENV 9999

typedef struct { const int8_t *data; int len; double rate; } sample_t;

typedef struct {
    int kind;                 /* 0 DAC, 1 FM, 2 PSG */
    int ptr, pos, key, vol, timeout, mult, dur, fill, fill_cnt;
    int tie, rest, on, empty;
    int sp, stack[8];
    int loops[256];
    int voice, det, freq, pidx, keyed, noise, venv, ep, ev;
    int mod_on, mw, ms, md, mst, mwc, msc, mdl, mstc, acc;
    int tl[4], alg, hw, pch;
    int midi;
    int saved;                 /* duracion ya multiplicada (modo Z80) */
    int mw0, ms0, md0, mst0;   /* parametros de modulacion originales (modo Z80) */
    int pan;                   /* AMS/FMS/pan (modo Z80) */
} smps_track_t;

/* Envolventes PSG: cada una es una lista de bytes terminada en 0x81/0x83 (o 0x82 xx). */
typedef struct { uint8_t b[260]; int n; } psg_env_t;

typedef struct {
    const uint8_t *d;
    int len;
    chips_t *chips;
    const sample_t *samples;      /* indexada por ID 0x80..0x8F */
    const psg_env_t *env;         /* env[1..n] */
    int nenv;
    int fmt, base;                /* formato (SMPS_68K / SMPS_Z80) y direccion base Z80 de la cancion */
    int vptr, nvoices, nfm, npsg, div, tempo, tt, tacc, finished, ntracks;
    smps_track_t tr[SMPS_MAX_TRACKS];
} smps_t;

/* fmt: SMPS_68K o SMPS_Z80. base solo se usa en Z80: direccion Z80 a la que apuntan los punteros del primer
 * byte del fichero (por ejemplo 0x1380 o 0x8000+offset); -1 = deducirla de la cabecera. */
int smps_init(smps_t *s, const uint8_t *d, int len, chips_t *c,
              const sample_t *samples, const psg_env_t *env, int nenv, int fmt, int base);
/* Detecta el formato de un .bin suelto. Devuelve 1 si es valido; rellena fmt y base. */
int smps_detect(const uint8_t *d, int len, int *fmt, int *base);
/* Valida una cabecera Z80 en d[0..len) y devuelve la base deducida o -1. Para el escaner de ROMs. */
int smps_z80_check(const uint8_t *d, int len, int *nfm, int *npsg, int *div, int *tempo);
/* Como smps_z80_check pero con la base conocida (ROM: 0x8000 + (direccion & 0x7FFF)). 1 = valida. */
int smps_z80_try(const uint8_t *d, int len, int base, int *nfm, int *npsg, int *div, int *tempo);
const psg_env_t *smps_default_envs_z80(int *n);
void smps_frame(smps_t *s);
int smps_valid_header(const uint8_t *d, int len);
extern const int smps_fargs[32];
extern const int smps_fargs_z80[32];  /* indexada por byte-0xE0; -1 = desconocido */
const psg_env_t *smps_default_envs(int *n);

#endif
