/* Driver SMPS 68k (estilo Sonic 1). Port del driver de referencia en JS. */
#ifndef SMPS_H
#define SMPS_H
#include <stddef.h>
#include <stdint.h>
#include "chips.h"

#define SMPS_MAX_TRACKS 10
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
    int vptr, nvoices, nfm, npsg, div, tempo, tt, finished, ntracks;
    smps_track_t tr[SMPS_MAX_TRACKS];
} smps_t;

int smps_init(smps_t *s, const uint8_t *d, int len, chips_t *c,
              const sample_t *samples, const psg_env_t *env, int nenv);
void smps_frame(smps_t *s);
int smps_valid_header(const uint8_t *d, int len);
extern const int smps_fargs[32];  /* indexada por byte-0xE0; -1 = desconocido */
const psg_env_t *smps_default_envs(int *n);

#endif
