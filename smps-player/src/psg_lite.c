#include "psg_lite.h"
#include <math.h>
#include <string.h>

static float VOL[16];
static int vol_ready;

static void init_vol(void)
{
    for (int i = 0; i < 15; i++) VOL[i] = (float)pow(10.0, -0.1 * i);   /* 2 dB por paso */
    VOL[15] = 0.f;
    vol_ready = 1;
}

void psg_lite_reset(psg_lite_t *p)
{
    unsigned m = p->mute;
    memset(p, 0, sizeof *p);
    p->mute = m;
    for (int i = 0; i < 4; i++) p->vol[i] = 15;
    p->lfsr = 0x8000;
    p->noise_ctl = 0;
    for (int i = 0; i < 3; i++) p->tone[i] = 1;
    if (!vol_ready) init_vol();
}

static int noise_reload(const psg_lite_t *p)
{
    int nf = p->noise_ctl & 3;
    return nf == 3 ? (p->tone[2] ? p->tone[2] : 1) : (0x10 << nf);
}

void psg_lite_write(psg_lite_t *p, int v)
{
    v &= 255;
    if (v & 0x80) {
        p->latch = (v >> 4) & 7;
        int ch = p->latch >> 1;
        if (p->latch & 1) p->vol[ch] = v & 15;
        else if (ch < 3) p->tone[ch] = (uint16_t)((p->tone[ch] & 0x3F0) | (v & 15));
        else { p->noise_ctl = v & 7; p->lfsr = 0x8000; }
    } else {
        int ch = p->latch >> 1;
        if (!(p->latch & 1) && ch < 3) p->tone[ch] = (uint16_t)((p->tone[ch] & 15) | ((v & 0x3F) << 4));
    }
}

float psg_lite_run(psg_lite_t *p, int ticks)
{
    float sum = 0.f;
    for (int t = 0; t < ticks; t++) {
        for (int c = 0; c < 3; c++) {
            if (--p->counter[c] == 0 || p->counter[c] > 0x400) {
                p->counter[c] = p->tone[c] ? p->tone[c] : 1;
                p->level[c] ^= 1;
            }
        }
        if (--p->counter[3] == 0 || p->counter[3] > 0x400) {
            p->counter[3] = (uint16_t)noise_reload(p);
            p->level[3] ^= 1;
            if (p->level[3]) {
                unsigned fb = (p->noise_ctl & 4) ? ((p->lfsr ^ (p->lfsr >> 3)) & 1) : (p->lfsr & 1);
                p->lfsr = (uint16_t)((p->lfsr >> 1) | (fb << 15));
            }
        }
        float s = 0.f;
        for (int c = 0; c < 3; c++) if (p->level[c] && !((p->mute >> c) & 1)) s += VOL[p->vol[c]];
        if ((p->lfsr & 1) && !((p->mute >> 3) & 1)) s += VOL[p->vol[3]];
        sum += s;
    }
    return sum;
}
