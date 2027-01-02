#include "pico_songs.h"

static const pico_song_t S2[] = {
    {0x81, "Resultados 2 jugadores"},
    {0x82, "Emerald Hill Zone"},
    {0x83, "Mystic Cave Zone (2 jug.)"},
    {0x84, "Oil Ocean Zone"},
    {0x85, "Metropolis Zone"},
    {0x86, "Hill Top Zone"},
    {0x87, "Aquatic Ruin Zone"},
    {0x88, "Casino Night Zone (2 jug.)"},
    {0x89, "Casino Night Zone"},
    {0x8A, "Death Egg Zone"},
    {0x8B, "Mystic Cave Zone"},
    {0x8C, "Emerald Hill Zone (2 jug.)"},
    {0x8D, "Sky Chase Zone"},
    {0x8E, "Chemical Plant Zone"},
    {0x8F, "Wing Fortress Zone"},
    {0x90, "Hidden Palace Zone"},
    {0x91, "Menu de opciones"},
    {0x92, "Special Stage"},
    {0x93, "Jefe"},
    {0x94, "Jefe final"},
    {0x95, "Final del juego"},
    {0x96, "Super Sonic"},
    {0x97, "Invencibilidad"},
    {0x98, "Vida extra"},
    {0x99, "Pantalla de titulo"},
    {0x9A, "Fin de nivel"},
    {0x9B, "Game Over"},
    {0x9C, "Continue"},
    {0x9D, "Esmeralda"},
    {0x9E, "Creditos"},
    {0x9F, "Cuenta atras (ahogo)"},
};

static const pico_song_t SK[] = {
    {0x01, "Angel Island Zone Act 1"},
    {0x02, "Angel Island Zone Act 2"},
    {0x03, "Hydrocity Zone Act 1"},
    {0x04, "Hydrocity Zone Act 2"},
    {0x05, "Marble Garden Zone Act 1"},
    {0x06, "Marble Garden Zone Act 2"},
    {0x07, "Carnival Night Zone Act 1"},
    {0x08, "Carnival Night Zone Act 2"},
    {0x09, "IceCap Zone Act 1"},
    {0x0A, "IceCap Zone Act 2"},
    {0x0B, "Launch Base Zone Act 1"},
    {0x0C, "Launch Base Zone Act 2"},
    {0x0D, "Mushroom Hill Zone Act 1"},
    {0x0E, "Mushroom Hill Zone Act 2"},
    {0x0F, "Flying Battery Zone Act 1"},
    {0x10, "Flying Battery Zone Act 2"},
    {0x11, "Sandopolis Zone Act 1"},
    {0x12, "Sandopolis Zone Act 2"},
    {0x13, "Lava Reef Zone Act 1"},
    {0x14, "Lava Reef Zone Act 2"},
    {0x15, "Sky Sanctuary Zone"},
    {0x16, "Death Egg Zone Act 1"},
    {0x17, "Death Egg Zone Act 2"},
    {0x18, "Miniboss (Knuckles)"},
    {0x19, "Jefe final"},
    {0x1A, "Doomsday Zone"},
    {0x1B, "Pachinko (bonus)"},
    {0x1C, "Special Stage"},
    {0x1D, "Slots (bonus)"},
    {0x1E, "Gumball (bonus)"},
    {0x1F, "Tema de Knuckles"},
    {0x20, "Azure Lake (Competition)"},
    {0x21, "Balloon Park (Competition)"},
    {0x22, "Desert Palace (Competition)"},
    {0x23, "Chrome Gadget (Competition)"},
    {0x24, "Endless Mine (Competition)"},
    {0x25, "Pantalla de titulo"},
    {0x26, "Creditos"},
    {0x27, "Game Over"},
    {0x28, "Continue"},
    {0x29, "Resultados de acto"},
    {0x2A, "Vida extra"},
    {0x2B, "Esmeralda"},
    {0x2C, "Invencibilidad"},
    {0x2D, "Menu Competition"},
    {0x2E, "Miniboss"},
    {0x2F, "Seleccion de datos"},
    {0x30, "Jefe final (Death Egg)"},
    {0x31, "Ahogo"},
    {0x32, "Final del juego"},
};

static pico_song_t GEN[0x40];

const pico_song_t *pico_song_list(int game, int *n)
{
    if (game == 2) { *n = (int)(sizeof S2 / sizeof *S2); return S2; }
    if (game == 3 || game == 4) { *n = (int)(sizeof SK / sizeof *SK); return SK; }
    if (!GEN[0].name) {
        static char names[0x40][12];
        for (int i = 0; i < 0x40; i++) {
            names[i][0] = 'I'; names[i][1] = 'D'; names[i][2] = ' ';
            names[i][3] = "0123456789ABCDEF"[(i + 1) >> 4]; names[i][4] = "0123456789ABCDEF"[(i + 1) & 15]; names[i][5] = 0;
            GEN[i].id = i + 1; GEN[i].name = names[i];
        }
    }
    *n = 0x40;
    return GEN;
}
