/* Capa de sonido: YM2612 + SN76489 con dos motores intercambiables.
 *  - CHIPS_FAST:  YM2612 de ymfm (BSD) + PSG ligera propia. Muy rapido; por defecto.
 *  - CHIPS_EXACT: Nuked-OPN2 + Nuked-PSG, ciclo a ciclo. Fiel al chip pero unas 8 veces mas lento.
 * La salida se genera siempre a la tasa nativa del YM2612 (YM_RATE). */
#ifndef CHIPS_H
#define CHIPS_H
#include <stdint.h>

#define YM_RATE (7670453.0 / 144.0) /* 53 267 Hz */

enum { CHIPS_FAST = 0, CHIPS_EXACT = 1 };

typedef struct chips chips_t;

/* Devuelve NULL si el motor pedido no esta compilado. */
chips_t *chips_new(int engine);
void chips_free(chips_t *c);
void chips_reset(chips_t *c);
int chips_engine(const chips_t *c);
int chips_exact_available(void);
void chips_ym_write(chips_t *c, int port, int reg, int val);
void chips_psg_write(chips_t *c, int val);
/* Reproduce una muestra de 8 bits con signo (queda referenciada, no se copia). */
void chips_dac_play(chips_t *c, const int8_t *data, int len, double step);
void chips_set_mute(chips_t *c, unsigned ym_mask, unsigned psg_mask);
void chips_set_gain(chips_t *c, double ym_gain, double psg_gain);
/* Genera n muestras estereo a YM_RATE. */
void chips_render(chips_t *c, float *l, float *r, int n);
int chips_ym_peak(chips_t *c, int ch);   /* pico 0..255 desde la ultima lectura */

#endif
