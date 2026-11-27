/* Capa sobre Nuked-OPN2 (YM2612) y Nuked-PSG (SN76489): colas de escritura con
 * separación de ciclos, DAC por hardware y mezcla a la tasa nativa del YM2612. */
#ifndef CHIPS_H
#define CHIPS_H
#include <stdint.h>

#define YM_RATE (7670453.0 / 144.0) /* 53 267 Hz */

typedef struct chips chips_t;

chips_t *chips_new(void);
void chips_free(chips_t *c);
void chips_reset(chips_t *c);
void chips_ym_write(chips_t *c, int port, int reg, int val);
void chips_psg_write(chips_t *c, int val);
/* Reproduce una muestra de 8 bits con signo (queda referenciada, no se copia). */
void chips_dac_play(chips_t *c, const int8_t *data, int len, double step);
void chips_set_mute(chips_t *c, unsigned ym_mask, unsigned psg_mask);
void chips_set_gain(chips_t *c, double ym_gain, double psg_gain);
/* Genera n muestras estéreo a YM_RATE. */
void chips_render(chips_t *c, float *l, float *r, int n);
int chips_ym_peak(chips_t *c, int ch);   /* pico 0..255 desde la última lectura */
int chips_psg_vol(chips_t *c, int ch);   /* 0 = máximo, 15 = silencio */

#endif
