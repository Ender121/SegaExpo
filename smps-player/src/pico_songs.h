#ifndef PICO_SONGS_H
#define PICO_SONGS_H
/* Listas de canciones (ID de musica + nombre) de los juegos con buzon conocido en el modo PicoDrive.
 * `game` usa los valores de smps_pico.h: 1 = S1, 2 = S2, 3 = S3, 4 = S&K, 5 = S3D. */
typedef struct { int id; const char *name; } pico_song_t;
/* Devuelve la lista del juego (n = numero de entradas). Para juegos sin lista conocida, una generica 01..3F. */
const pico_song_t *pico_song_list(int game, int *n);
#endif
