#include "player.h"
#include <math.h>
#include <stdlib.h>
#include <string.h>

#define TAU 6.283185307179586

void player_init(player_t *p, int sr, int fps, int engine)
{
    memset(p, 0, sizeof *p);
    p->chips = chips_new(engine);
    if (!p->chips) p->chips = chips_new(CHIPS_FAST);
    p->sr = sr; p->fps = fps;
    player_default_samples(p);
}

int player_set_engine(player_t *p, int engine)
{
    chips_t *n = chips_new(engine);
    if (!n) return -1;
    chips_free(p->chips);
    p->chips = n;
    return 0;
}

void player_free(player_t *p)
{
    for (int i = 0; i < 16; i++) free(p->owned[i]);
    chips_free(p->chips);
}

int player_set_sample(player_t *p, int id, int8_t *data, int len, double rate)
{
    if (id < 0x81 || id > 0x8F) { free(data); return -1; }
    int k = id - 0x80;
    free(p->owned[k]);
    p->owned[k] = data;
    p->samples[k].data = data; p->samples[k].len = len; p->samples[k].rate = rate;
    return 0;
}

static int8_t *synth(double sec, double rate, int *n, double (*fn)(double, int), int id)
{
    (void)id;
    *n = (int)(sec * rate);
    int8_t *a = malloc(*n);
    for (int i = 0; i < *n; i++) {
        double v = fn(i / rate, id);
        v = v > 1 ? 1 : v < -1 ? -1 : v;
        a[i] = (int8_t)lround(v * 127);
    }
    return a;
}
static unsigned seed = 1;
static double rnd(void) { seed = (seed * 1103515245u + 12345u) & 0x7fffffff; return seed / (double)0x3fffffff - 1; }
static double s_kick(double t, int id)
{
    (void)id;
    double f = 45 + 110 * exp(-t * 28);
    return sin(TAU * f * t) * exp(-t * 11) * 1.1 + (t < .004 ? rnd() * .4 : 0);
}
static double s_snare(double t, int id) { (void)id; return rnd() * .75 * exp(-t * 22) + sin(TAU * 190 * t) * .5 * exp(-t * 26); }
static double s_hat(double t, int id)   /* 0x88 cerrado, 0x89 abierto */
{
    double d = id == 0x88 ? 70 : 12;
    return (rnd() - .6 * sin(TAU * 7000 * t)) * .45 * exp(-t * d);
}
static double s_clap(double t, int id)
{
    (void)id;
    double e = exp(-t * 30) + .8 * exp(-fmod(t, .012) * 200) * (t < .036);
    return rnd() * .7 * e;
}
static double s_crash(double t, int id) { (void)id; return rnd() * .5 * exp(-t * 4) + sin(TAU * 5200 * t) * .12 * exp(-t * 6); }
static double s_tom(double t, int id)
{
    static const double F[5] = {230, 185, 150, 120, 95};
    double f = F[id - 0x83];
    return sin(TAU * (f + f * .25 * exp(-t * 30)) * t) * exp(-t * 8) * .95;
}

void player_default_samples(player_t *p)
{
    int n;
    int8_t *a = synth(.3, 16000, &n, s_kick, 0x81);  player_set_sample(p, 0x81, a, n, 16000);
    a = synth(.22, 16000, &n, s_snare, 0x82);        player_set_sample(p, 0x82, a, n, 16000);
    for (int id = 0x83; id <= 0x87; id++) { a = synth(.38, 16000, &n, s_tom, id); player_set_sample(p, id, a, n, 16000); }
    for (int id = 0x88; id <= 0x89; id++) { a = synth(id == 0x88 ? .09 : .35, 16000, &n, s_hat, id); player_set_sample(p, id, a, n, 16000); }
    a = synth(.25, 16000, &n, s_clap, 0x8A);         player_set_sample(p, 0x8A, a, n, 16000);
    a = synth(.9, 16000, &n, s_crash, 0x8B);         player_set_sample(p, 0x8B, a, n, 16000);
}

int player_load_song(player_t *p, const uint8_t *d, int len, const psg_env_t *env, int nenv, int fmt, int base)
{
    if (fmt < 0) { if (!smps_detect(d, len, &fmt, &base)) { p->loaded = 0; return -1; } }
    if (fmt == SMPS_Z80) { env = NULL; nenv = 0; }   /* las envolventes de ROM de 68k no valen para el driver Z80 */
    chips_reset(p->chips);
    chips_set_mute(p->chips, p->ym_mute, p->psg_mute);
    p->frame_acc = p->c_acc = 0;
    memset(p->hp, 0, sizeof p->hp); memset(p->xl, 0, sizeof p->xl); memset(p->lp, 0, sizeof p->lp);
    p->loaded = smps_init(&p->smps, d, len, p->chips, p->samples, env, nenv, fmt, base) == 0;
    return p->loaded ? 0 : -1;
}

/* Un render nativo (53,3 kHz) por segmento, interpolación lineal a la tasa de salida,
 * filtro paso alto contra el DC de la PSG, filtro opcional y tanh como límite suave. */
void player_render(player_t *p, float *out, int N)
{
    if (!p->loaded) { memset(out, 0, N * 2 * sizeof *out); return; }
    double spf = p->sr / (double)p->fps, ratio = YM_RATE / p->sr;
    double fc = p->filter == 1 ? 3400 : p->filter == 2 ? 8000 : 0;
    double al = fc ? 1 - exp(-TAU * fc / p->sr) : 1;
    int i = 0;
    while (i < N) {
        if (p->frame_acc >= spf) { p->frame_acc -= spf; smps_frame(&p->smps); }
        int seg = (int)ceil(spf - p->frame_acc);
        if (seg < 1) seg = 1;
        if (seg > N - i) seg = N - i;
        p->frame_acc += seg;
        double span = p->c_acc + seg * ratio;
        int total = (int)span;
        if (total < 1) total = 1;
        if (total > 8190) total = 8190;
        float rl[8200], rr[8200];
        chips_render(p->chips, rl, rr, total);
        memcpy(p->srcl + 1, rl, total * sizeof(float));
        memcpy(p->srcr + 1, rr, total * sizeof(float));
        for (int k = 0; k < seg; k++) {
            double x = p->c_acc + k * ratio;
            int j = (int)x, jn;
            double f = x - j;
            if (j > total) j = total;
            jn = j + 1 > total ? total : j + 1;
            double v[2] = {p->srcl[j] + (p->srcl[jn] - p->srcl[j]) * f,
                           p->srcr[j] + (p->srcr[jn] - p->srcr[j]) * f};
            for (int c = 0; c < 2; c++) {
                double h = v[c] - p->xl[c] + 0.9992 * p->hp[c];
                p->xl[c] = v[c]; p->hp[c] = h;
                p->lp[c] += al * (h - p->lp[c]);
                out[2 * (i + k) + c] = (float)tanh(p->lp[c]);
            }
        }
        p->srcl[0] = p->srcl[total]; p->srcr[0] = p->srcr[total];
        p->c_acc = span - total;
        if (p->c_acc < 0) p->c_acc = 0;
        i += seg;
    }
}
