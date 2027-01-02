#include "wav.h"
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include "rom.h"

static void w32(FILE *f, uint32_t v) { for (int i = 0; i < 4; i++) fputc((v >> (8 * i)) & 255, f); }
static void w16(FILE *f, uint32_t v) { fputc(v & 255, f); fputc((v >> 8) & 255, f); }

static int hdr(FILE *f, int ch, int bits, int rate, uint32_t bytes)
{
    fwrite("RIFF", 1, 4, f); w32(f, 36 + bytes); fwrite("WAVEfmt ", 1, 8, f);
    w32(f, 16); w16(f, 1); w16(f, ch); w32(f, rate); w32(f, rate * ch * bits / 8);
    w16(f, ch * bits / 8); w16(f, bits); fwrite("data", 1, 4, f); w32(f, bytes);
    return 0;
}

int wav_write16(const char *path, const int16_t *s, int frames, int rate)
{
    FILE *f = fopen(path, "wb");
    if (!f) return -1;
    hdr(f, 2, 16, rate, (uint32_t)frames * 4);
    for (int i = 0; i < frames * 2; i++) w16(f, (uint16_t)s[i]);
    return fclose(f);
}

int wav_write8_mono(const char *path, const int8_t *d, int len, int rate)
{
    FILE *f = fopen(path, "wb");
    if (!f) return -1;
    hdr(f, 1, 8, rate, len);
    for (int i = 0; i < len; i++) fputc((uint8_t)(d[i] + 128), f);
    return fclose(f);
}

static unsigned le(const uint8_t *p, int n) { unsigned v = 0; for (int i = n - 1; i >= 0; i--) v = (v << 8) | p[i]; return v; }

int8_t *wav_read8(const char *path, int *len, double *rate)
{
    int n;
    uint8_t *b = file_read(path, &n);
    if (!b) return NULL;
    if (n < 44 || memcmp(b, "RIFF", 4) || memcmp(b + 8, "WAVE", 4)) { free(b); return NULL; }
    int ch = 1, bits = 8, fmt = 1, p = 12;
    unsigned sr = 16000;
    while (p + 8 <= n) {
        unsigned sz = le(b + p + 4, 4);
        if (!memcmp(b + p, "fmt ", 4) && p + 24 <= n) {
            fmt = le(b + p + 8, 2); ch = le(b + p + 10, 2); sr = le(b + p + 12, 4); bits = le(b + p + 22, 2);
        } else if (!memcmp(b + p, "data", 4)) {
            if (fmt != 1 || ch < 1 || (bits != 8 && bits != 16)) break;
            int bps = bits / 8, fr = ch * bps;
            if ((long)p + 8 + sz > (unsigned)n) sz = n - p - 8;
            int cnt = sz / fr;
            int8_t *o = malloc(cnt ? cnt : 1);
            for (int i = 0; i < cnt; i++) {
                const uint8_t *q = b + p + 8 + (size_t)i * fr;
                o[i] = bits == 8 ? (int8_t)(q[0] - 128) : (int8_t)(((int16_t)le(q, 2)) >> 8);
            }
            free(b); *len = cnt; *rate = sr;
            return o;
        }
        p += 8 + sz + (sz & 1);
    }
    free(b);
    return NULL;
}
