#include "chips.h"
#include <stdlib.h>
#include <string.h>
#include "psg_lite.h"
#include "ymfm_c.h"
#ifdef WITH_NUKED
#include "ym3438.h"
#include "ympsg.h"
extern unsigned ym_mute_mask; /* parche local en ym3438.c */
#endif

#define YQ_N 16384
#define PQ_N 2048
#define BLOCK 512

/* Ganancias que igualan el nivel de ambos motores (calibrado con el mismo tema en los dos). */
#define FAST_YM_GAIN_MUL 0.16
#define FAST_PSG_MUL 0.88
/* Mezcla a los niveles de PicoDrive (los que usa ChaotixRecompiled, docs/AUDIO_MIX.md): un canal FM llega a +-8191 y una voz PSG a +-2304,
 * o sea PSG/FM = 0,281. Con el nivel anterior (calibrado entre motores) la voz PSG era 1,65 veces la de un FM al maximo; este factor la deja en 0,281 (medido con una voz PSG y un FM al maximo). */
#define PSG_PICO_LEVEL 0.145

#include <stdio.h>
#include "picodrv.h"

static picodrv_t g_pd;
static int g_pd_ok;
static char g_pd_path[1024];

void chips_set_pico_lib(const char *path)
{
    snprintf(g_pd_path, sizeof g_pd_path, "%s", path ? path : "");
}

static int pico_ready(void)
{
    char err[200];
    if (!g_pd_ok && picodrv_load(&g_pd, g_pd_path, err, sizeof err) == 0) g_pd_ok = 1;
    return g_pd_ok;
}

int chips_pico_available(void) { return pico_ready(); }

/* Niveles: el YM2612 de PicoDrive da +-8191 por canal FM y su PSG +-2304 por voz (los mismos que usa ChaotixRecompiled);
 * el factor deja un FM al maximo al mismo volumen que en los otros motores. */
#define PICO_YM_MUL 0.107
#define PICO_PSG_MUL 1.0

struct chips {
    int engine;
    double ym_gain, psg_gain;
    unsigned ym_mute, psg_mute;
    /* DAC por hardware */
    const int8_t *dac;
    int dac_len, dac_idx;
    double dac_pos, dac_step;
    int peak[6];
    double psg_acc;
    /* rapido */
    ymw_t *yw;
    psg_lite_t pl;
    /* PicoDrive */
    picodrv_t *pd;
    /* exacto */
#ifdef WITH_NUKED
    ym3438_t ym;
    ympsg_t psg;
    struct { uint8_t port, val; } yq[YQ_N];
    unsigned yqh, yqt, ywait;
    uint8_t pq[PQ_N];
    unsigned pqh, pqt, psg_clk;
#endif
};

int chips_exact_available(void)
{
#ifdef WITH_NUKED
    return 1;
#else
    return 0;
#endif
}

chips_t *chips_new(int engine)
{
#ifndef WITH_NUKED
    if (engine == CHIPS_EXACT) return NULL;
#endif
    chips_t *c = calloc(1, sizeof *c);
    if (!c) return NULL;
    c->engine = engine;
    if (engine == CHIPS_PICO) {
        if (!pico_ready()) { free(c); return NULL; }
        c->pd = &g_pd;
        c->pd->chip_open((int)(YM_RATE + 0.5));
    } else if (engine == CHIPS_FAST) {
        c->yw = ymw_new();
        if (!c->yw) { free(c); return NULL; }
    }
    chips_reset(c);
    return c;
}

void chips_free(chips_t *c)
{
    if (!c) return;
    if (c->yw) ymw_free(c->yw);
    free(c);
}

int chips_engine(const chips_t *c) { return c->engine; }

void chips_reset(chips_t *c)
{
    double yg = c->ym_gain > 0 ? c->ym_gain : 6.0, pg = c->psg_gain > 0 ? c->psg_gain : 1.0;
    unsigned ym_m = c->ym_mute, psg_m = c->psg_mute;
    c->dac = NULL; c->dac_len = 0; c->dac_idx = -1; c->dac_pos = 0; c->psg_acc = 0;
    memset(c->peak, 0, sizeof c->peak);
    c->ym_gain = yg; c->psg_gain = pg;
    c->ym_mute = ym_m; c->psg_mute = psg_m;
    if (c->engine == CHIPS_PICO) {
        c->pd->chip_reset();
    } else if (c->engine == CHIPS_FAST) {
        ymw_reset(c->yw);
        psg_lite_reset(&c->pl);
        c->pl.mute = psg_m;
    }
#ifdef WITH_NUKED
    else {
        c->yqh = c->yqt = c->ywait = 0;
        c->pqh = c->pqt = c->psg_clk = 0;
        OPN2_Reset(&c->ym);
        OPN2_SetChipType(ym3438_mode_ym2612); /* YM2612 real, con efecto escalera del DAC */
        YMPSG_Init(&c->psg);
        ym_mute_mask = ym_m;
        YMPSG_SetMute(&c->psg, (uint8_t)psg_m);
    }
#endif
}

#ifdef WITH_NUKED
static void yq_push(chips_t *c, int port, int val)
{
    unsigned n = (c->yqt + 1) % YQ_N;
    if (n == c->yqh) return;
    c->yq[c->yqt].port = (uint8_t)port;
    c->yq[c->yqt].val = (uint8_t)val;
    c->yqt = n;
}
#endif

void chips_ym_write(chips_t *c, int port, int reg, int val)
{
    if (c->engine == CHIPS_PICO) {
        if (port == 0 && reg == 0x28 && (val & 0xF0)) {
            int ch = val & 7;
            ch = ch >= 4 ? ch - 1 : ch;
            if (ch >= 0 && ch < 6) c->peak[ch] = c->peak[ch] > 200 ? c->peak[ch] : 200;
        }
        c->pd->chip_ym_write(port, reg, val);
        return;
    }
    if (c->engine == CHIPS_FAST) {
        if (port == 0 && reg == 0x28 && (val & 0xF0)) {   /* key on: medidor de actividad */
            int ch = val & 7;
            ch = ch >= 4 ? ch - 1 : ch;
            if (ch >= 0 && ch < 6) c->peak[ch] = c->peak[ch] > 200 ? c->peak[ch] : 200;
        }
        ymw_write(c->yw, port, reg, val);
        return;
    }
#ifdef WITH_NUKED
    yq_push(c, port * 2, reg);
    yq_push(c, port * 2 + 1, val);
#endif
}

void chips_psg_write(chips_t *c, int val)
{
    if (c->engine == CHIPS_PICO) {
        if ((val & 0x90) == 0x90 && (c->psg_mute >> ((val >> 5) & 3) & 1)) val |= 0x0F;   /* silenciado: atenuacion maxima */
        c->pd->chip_psg_write(val);
        return;
    }
    if (c->engine == CHIPS_FAST) { psg_lite_write(&c->pl, val); return; }
#ifdef WITH_NUKED
    unsigned n = (c->pqt + 1) % PQ_N;
    if (n == c->pqh) return;
    c->pq[c->pqt] = (uint8_t)val;
    c->pqt = n;
#endif
}

void chips_dac_play(chips_t *c, const int8_t *data, int len, double step)
{
    c->dac = data; c->dac_len = len; c->dac_step = step; c->dac_pos = 0; c->dac_idx = -1;
}

void chips_set_mute(chips_t *c, unsigned ym_mask, unsigned psg_mask)
{
    c->ym_mute = ym_mask; c->psg_mute = psg_mask;
    if (c->engine == CHIPS_PICO) return;     /* el FM de PicoDrive no se puede silenciar por canal */
    if (c->engine == CHIPS_FAST) { c->pl.mute = psg_mask; return; }
#ifdef WITH_NUKED
    ym_mute_mask = ym_mask;
    YMPSG_SetMute(&c->psg, (uint8_t)psg_mask);
#endif
}

void chips_set_gain(chips_t *c, double ym_gain, double psg_gain)
{
    c->ym_gain = ym_gain; c->psg_gain = psg_gain;
}

int chips_ym_peak(chips_t *c, int ch)
{
    int v = c->peak[ch % 6];
    c->peak[ch % 6] = 0;
    return v > 255 ? 255 : v;
}

/* ---------- motor rapido ---------- */

static void render_fast(chips_t *c, float *l, float *r, int n)
{
    static const double PSG_TICK = 3579545.0 / 16.0 / YM_RATE;   /* pasos de PSG por muestra */
    int32_t yl[BLOCK], yr[BLOCK];
    float pbuf[BLOCK];
    const float ymg = (float)(c->ym_gain * FAST_YM_GAIN_MUL / 32768.0);
    const float pg = (float)(c->psg_gain * FAST_PSG_MUL * PSG_PICO_LEVEL / 32768.0 * 8192.0);
    int done = 0;
    while (done < n) {
        int m = n - done < BLOCK ? n - done : BLOCK;
        int run = 0, start = 0;
        for (int i = 0; i < m; i++) {
            if (c->dac_len) {
                int k = (int)c->dac_pos;
                if (k >= c->dac_len) c->dac_len = 0;
                else if (k != c->dac_idx) {
                    if (i > start) {   /* termina el tramo anterior antes de cambiar el DAC */
                        ymw_generate(c->yw, yl + start, yr + start, i - start, c->ym_mute, c->peak);
                        start = i;
                    }
                    c->dac_idx = k;
                    ymw_write(c->yw, 0, 0x2A, (c->dac[k] + 128) & 255);
                }
                c->dac_pos += c->dac_step;
            }
            c->psg_acc += PSG_TICK;
            int pn = (int)c->psg_acc;
            c->psg_acc -= pn;
            pbuf[i] = pn ? psg_lite_run(&c->pl, pn) / (float)pn : 0.f;
            if (!pn && i) pbuf[i] = pbuf[i - 1];
        }
        (void)run;
        if (m > start) ymw_generate(c->yw, yl + start, yr + start, m - start, c->ym_mute, c->peak);
        for (int i = 0; i < m; i++) {
            float p = pbuf[i] * pg;
            l[done + i] = yl[i] * ymg + p;
            r[done + i] = yr[i] * ymg + p;
        }
        done += m;
    }
}

/* ---------- motor PicoDrive ---------- */

static void render_pico(chips_t *c, float *l, float *r, int n)
{
    int32_t yb[BLOCK * 2];
    short pb[BLOCK * 2];
    const float ymg = (float)(c->ym_gain * PICO_YM_MUL / 32768.0);
    const float pg = (float)(c->psg_gain * PICO_PSG_MUL * PICO_YM_MUL * 6.0 / 32768.0);
    int done = 0;
    while (done < n) {
        int m = n - done < BLOCK ? n - done : BLOCK, start = 0;
        for (int i = 0; i < m; i++) {
            if (c->dac_len) {
                int k = (int)c->dac_pos;
                if (k >= c->dac_len) c->dac_len = 0;
                else if (k != c->dac_idx) {
                    if (i > start) { c->pd->chip_render(yb + 2 * start, pb + 2 * start, i - start); start = i; }
                    c->dac_idx = k;
                    c->pd->chip_ym_write(0, 0x2A, (c->dac[k] + 128) & 255);
                }
                c->dac_pos += c->dac_step;
            }
        }
        if (m > start) c->pd->chip_render(yb + 2 * start, pb + 2 * start, m - start);
        for (int i = 0; i < m; i++) {
            l[done + i] = yb[2 * i] * ymg + pb[2 * i] * pg;
            r[done + i] = yb[2 * i + 1] * ymg + pb[2 * i + 1] * pg;
        }
        for (int k = 0; k < 6; k++) c->peak[k] = c->peak[k] > m / 8 ? c->peak[k] - m / 8 : 0;
        done += m;
    }
}

/* ---------- motor exacto (Nuked) ---------- */

#ifdef WITH_NUKED
static void render_exact(chips_t *c, float *l, float *r, int n)
{
    for (int i = 0; i < n; i++) {
        if (c->dac_len) {
            int k = (int)c->dac_pos;
            if (k >= c->dac_len) {
                c->dac_len = 0;
            } else if (k != c->dac_idx) {
                c->dac_idx = k;
                yq_push(c, 0, 0x2A);
                yq_push(c, 1, (c->dac[k] + 128) & 255);
            }
            c->dac_pos += c->dac_step;
        }
        int sl = 0, sr = 0;
        int16_t b[2];
        for (int k = 0; k < 24; k++) {
            if (c->ywait > 0) {
                c->ywait--;
            } else if (c->yqh != c->yqt) {
                OPN2_Write(&c->ym, c->yq[c->yqh].port, c->yq[c->yqh].val);
                c->yqh = (c->yqh + 1) % YQ_N;
                c->ywait = 15; /* >= 12 ciclos entre escrituras, validado contra el C nativo */
            }
            OPN2_Clock(&c->ym, b);
            sl += b[0];
            sr += b[1];
        }
        for (int k = 0; k < 6; k++) {
            int v = c->ym.ch_out[k];
            if (v < 0) v = -v;
            if (v > c->peak[k]) c->peak[k] = v;
        }
        /* PSG: 3 579 545 Hz / 53 267 Hz = 67,2 relojes por muestra del YM */
        c->psg_acc += 3579545.0 / YM_RATE;
        int pn = (int)c->psg_acc;
        c->psg_acc -= pn;
        float o1 = 0.f;
        for (int j = 0; j < pn; j++) {
            if (c->pqh != c->pqt && ((++c->psg_clk) & 31) == 0) {
                YMPSG_Write(&c->psg, c->pq[c->pqh]);
                c->pqh = (c->pqh + 1) % PQ_N;
            }
            YMPSG_Clock(&c->psg);
            if (j == pn / 2) o1 = YMPSG_GetOutput(&c->psg);
        }
        double ps = (o1 + YMPSG_GetOutput(&c->psg)) * 0.5 * 8192.0 * PSG_PICO_LEVEL;
        l[i] = (float)((sl * c->ym_gain + ps * c->psg_gain) / 32768.0);
        r[i] = (float)((sr * c->ym_gain + ps * c->psg_gain) / 32768.0);
    }
}
#endif

void chips_render(chips_t *c, float *l, float *r, int n)
{
    if (c->engine == CHIPS_FAST) { render_fast(c, l, r, n); return; }
    if (c->engine == CHIPS_PICO) { render_pico(c, l, r, n); return; }
#ifdef WITH_NUKED
    render_exact(c, l, r, n);
#endif
}
