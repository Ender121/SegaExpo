#ifndef YMFM_C_H
#define YMFM_C_H
#include <stdint.h>
#ifdef __cplusplus
extern "C" {
#endif
typedef struct ymw ymw_t;
ymw_t *ymw_new(void);
void ymw_free(ymw_t *w);
void ymw_reset(ymw_t *w);
void ymw_write(ymw_t *w, int port, int reg, int val);
/* n muestras estereo a 53 267 Hz; peak6[ch] recibe el pico del canal (0..~256) */
void ymw_generate(ymw_t *w, int32_t *l, int32_t *r, int n, unsigned mute, int *peak6);
#ifdef __cplusplus
}
#endif
#endif
