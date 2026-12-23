#ifndef PLAYER_H
#define PLAYER_H
#include "smps.h"

typedef struct {
    chips_t *chips;
    smps_t smps;
    sample_t samples[16];  /* ID 0x80..0x8F */
    int8_t *owned[16];
    int sr, fps, filter;    /* filter: 0 ninguno, 1 = 3,4 kHz, 2 = 8 kHz */
    double frame_acc, c_acc, hp[2], xl[2], lp[2];
    float srcl[8200], srcr[8200];
    unsigned ym_mute, psg_mute;
    int loaded;
} player_t;

/* Cambia el motor de sonido (CHIPS_FAST/EXACT/PICO); -1 si no esta disponible y deja el actual. Hay que volver a fijar volumen y mudos. */
int player_set_engine(player_t *p, int engine);
/* engine: CHIPS_FAST o CHIPS_EXACT; si no esta disponible cae en CHIPS_FAST. */
void player_init(player_t *p, int sr, int fps, int engine);
void player_default_samples(player_t *p);
int player_set_sample(player_t *p, int id, int8_t *data, int len, double rate); /* toma posesión */
/* fmt: -1 = detectar, SMPS_68K o SMPS_Z80. base: direccion Z80 (-1 = deducirla). Devuelve 0 si ok. */
int player_load_song(player_t *p, const uint8_t *d, int len, const psg_env_t *env, int nenv, int fmt, int base);
void player_render(player_t *p, float *out, int frames);   /* estéreo entrelazado */
void player_free(player_t *p);

#endif
