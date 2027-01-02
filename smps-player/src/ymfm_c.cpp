// Envoltorio C del YM2612 de ymfm (BSD-3-Clause). Motor rapido: no es exacto a nivel de ciclo
// del chip pero si de la logica de operadores/envolventes, y cuesta una fraccion del ciclo a ciclo.
#include "ymfm_c.h"
// Unidad unica: se incluye ymfm_opn.cpp para que las plantillas del motor FM queden visibles
// (generate() propio con silenciado por canal) sin depender de simbolos internos de la biblioteca.
#include "ymfm_opn.cpp"

namespace {

class Intf : public ymfm::ymfm_interface {};

class Chip : public ymfm::ym2612 {
public:
    explicit Chip(ymfm::ymfm_interface &i) : ymfm::ym2612(i) {}

    // Igual que ym2612::generate pero con silenciado por canal y medidores de pico.
    void gen(int32_t *outl, int32_t *outr, int n, unsigned mute, int *peak)
    {
        for (int s = 0; s < n; s++) {
            m_fm.clock(fm_engine::ALL_CHANNELS);
            int32_t l = 0, r = 0;
            const int last = m_dac_enable ? 5 : 6;
            for (int ch = 0; ch < last; ch++) {
                output_data t;
                m_fm.output(t.clear(), 5, 256, 1 << ch);
                int a = t.data[0] < 0 ? -t.data[0] : t.data[0];
                int b = t.data[1] < 0 ? -t.data[1] : t.data[1];
                if (b > a) a = b;
                if (a > peak[ch]) peak[ch] = a;
                if (!((mute >> ch) & 1)) {
                    l += dac_discontinuity(t.data[0]);
                    r += dac_discontinuity(t.data[1]);
                }
            }
            if (m_dac_enable) {
                int32_t dacval = dac_discontinuity(int16_t(m_dac_data << 7) >> 7);
                int a = dacval < 0 ? -dacval : dacval;
                if (a > peak[5]) peak[5] = a;
                if (!((mute >> 5) & 1)) {
                    l += m_fm.regs().ch_output_0(0x102) ? dacval : dac_discontinuity(0);
                    r += m_fm.regs().ch_output_1(0x102) ? dacval : dac_discontinuity(0);
                }
            }
            outl[s] = (l * 128) * 64 / (6 * 65);
            outr[s] = (r * 128) * 64 / (6 * 65);
        }
    }
};

}  // namespace

struct ymw {
    Intf intf;
    Chip chip;
    ymw() : chip(intf) {}
};

extern "C" {

ymw_t *ymw_new(void) { ymw_t *w = new ymw(); w->chip.reset(); return w; }
void ymw_free(ymw_t *w) { delete w; }
void ymw_reset(ymw_t *w) { w->chip.reset(); }
void ymw_write(ymw_t *w, int port, int reg, int val)
{
    w->chip.write(port * 2, (uint8_t)reg);
    w->chip.write(port * 2 + 1, (uint8_t)val);
}
void ymw_generate(ymw_t *w, int32_t *l, int32_t *r, int n, unsigned mute, int *peak6)
{
    w->chip.gen(l, r, n, mute, peak6);
}

}
