#ifndef WAV_H
#define WAV_H
#include <stdint.h>
int wav_write16(const char *path, const int16_t *stereo, int frames, int rate);
/* Lee WAV PCM de 8/16 bits (primer canal) -> 8 bits con signo. NULL si no es WAV. */
int8_t *wav_read8(const char *path, int *len, double *rate);
int wav_write8_mono(const char *path, const int8_t *d, int len, int rate);
#endif
