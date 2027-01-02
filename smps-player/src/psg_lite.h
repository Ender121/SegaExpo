/* SN76489 ligero (version Sega, LFSR de 16 bits) para el motor rapido. Un paso = 1/16 del reloj de la PSG. */
#ifndef PSG_LITE_H
#define PSG_LITE_H
#include <stdint.h>

typedef struct {
    uint16_t tone[3];     /* periodos de 10 bits */
    uint16_t counter[4];
    uint8_t vol[4];       /* atenuacion 0..15 */
    uint8_t level[4];     /* nivel actual de cada onda (0/1) */
    uint8_t noise_ctl;    /* bit2 = blanco, bits0-1 = frecuencia */
    uint8_t latch;        /* registro seleccionado por el ultimo byte de latch (0..7) */
    uint16_t lfsr;
    unsigned mute;        /* bit = canal silenciado */
} psg_lite_t;

void psg_lite_reset(psg_lite_t *p);
void psg_lite_write(psg_lite_t *p, int v);
/* Avanza `ticks` pasos y devuelve la suma de las muestras mezcladas (escala 0..~3). */
float psg_lite_run(psg_lite_t *p, int ticks);

#endif
