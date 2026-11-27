#include "chips.h"
#include <stdlib.h>
#include <string.h>
#include "ym3438.h"
#include "ympsg.h"

extern unsigned ym_mute_mask; /* parche local en ym3438.c */

#define YQ_N 16384
#define PQ_N 2048

struct chips {
    ym3438_t ym;
    ympsg_t psg;
    struct { uint8_t port, val; } yq[YQ_N];
    unsigned yqh, yqt, ywait;
    uint8_t pq[PQ_N];
    unsigned pqh, pqt, psg_clk;
    const int8_t *dac;
    int dac_len, dac_idx, dac_val;
    double dac_pos, dac_step;
    double psg_acc, ym_gain, psg_gain;
    int peak[6];
};

chips_t *chips_new(void)
{
    chips_t *c = calloc(1, sizeof *c);
    if (c) chips_reset(c);
    return c;
}

void chips_free(chips_t *c) { free(c); }

void chips_reset(chips_t *c)
{
    double yg = c->ym_gain > 0 ? c->ym_gain : 6.0, pg = c->psg_gain > 0 ? c->psg_gain : 1.0;
    memset(c, 0, sizeof *c);
    OPN2_Reset(&c->ym);
    OPN2_SetChipType(ym3438_mode_ym2612); /* YM2612 real, con efecto escalera del DAC */
    YMPSG_Init(&c->psg);
    c->dac_idx = -1;
    c->ym_gain = yg;
    c->psg_gain = pg;
    ym_mute_mask = 0;
    YMPSG_SetMute(&c->psg, 0);
}

static void yq_push(chips_t *c, int port, int val)
{
    unsigned n = (c->yqt + 1) % YQ_N;
    if (n == c->yqh) return;
    c->yq[c->yqt].port = (uint8_t)port;
    c->yq[c->yqt].val = (uint8_t)val;
    c->yqt = n;
}

void chips_ym_write(chips_t *c, int port, int reg, int val)
{
    yq_push(c, port * 2, reg);
    yq_push(c, port * 2 + 1, val);
}

void chips_psg_write(chips_t *c, int val)
{
    unsigned n = (c->pqt + 1) % PQ_N;
    if (n == c->pqh) return;
    c->pq[c->pqt] = (uint8_t)val;
    c->pqt = n;
}

void chips_dac_play(chips_t *c, const int8_t *data, int len, double step)
{
    c->dac = data;
    c->dac_len = len;
    c->dac_step = step;
    c->dac_pos = 0;
    c->dac_idx = -1;
}

void chips_set_mute(chips_t *c, unsigned ym_mask, unsigned psg_mask)
{
    ym_mute_mask = ym_mask;
    YMPSG_SetMute(&c->psg, (uint8_t)psg_mask);
}

void chips_set_gain(chips_t *c, double ym_gain, double psg_gain)
{
    c->ym_gain = ym_gain;
    c->psg_gain = psg_gain;
}

int chips_ym_peak(chips_t *c, int ch)
{
    int v = c->peak[ch % 6];
    c->peak[ch % 6] = 0;
    return v;
}

int chips_psg_vol(chips_t *c, int ch) { return c->psg.volume_out[ch & 3]; }

void chips_render(chips_t *c, float *l, float *r, int n)
{
    for (int i = 0; i < n; i++) {
        if (c->dac_len) {
            int k = (int)c->dac_pos;
            if (k >= c->dac_len) {
                c->dac_len = 0;
            } else if (k != c->dac_idx) {
                c->dac_idx = k;
                c->dac_val = c->dac[k];
                yq_push(c, 0, 0x2A);
                yq_push(c, 1, (c->dac_val + 128) & 255);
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
        double ps = (o1 + YMPSG_GetOutput(&c->psg)) * 0.5 * 8192.0;
        l[i] = (float)((sl * c->ym_gain + ps * c->psg_gain) / 32768.0);
        r[i] = (float)((sr * c->ym_gain + ps * c->psg_gain) / 32768.0);
    }
}
