/* smps_pico: API en C minima sobre el nucleo de PicoDrive para reproducir la musica de una ROM de Mega Drive.
 * Se compila SOLO como biblioteca compartida aparte (libsmpspico), enlazada con el codigo de PicoDrive, y el
 * reproductor la carga con dlopen: asi el codigo de PicoDrive (licencia propia, uso no comercial) no se mezcla
 * con el resto del proyecto. */
#ifndef SMPS_PICO_H
#define SMPS_PICO_H

#ifdef __cplusplus
extern "C" {
#endif

#define SMPSPICO_API_VERSION 4

/* Juegos con buzon conocido (se detectan por la cabecera de la ROM; spm_set_game fuerza uno). */
enum { SPM_GAME_UNKNOWN = 0, SPM_GAME_S1, SPM_GAME_S2, SPM_GAME_S3, SPM_GAME_SK, SPM_GAME_S3D, SPM_GAME_CUSTOM };

int   spm_api_version(void);
/* Abre la ROM (ruta o buffer). rate = frecuencia de salida en Hz (0 = nativa). Devuelve 0 si va bien. */
int   spm_open(const char *path, int rate);
void  spm_close(void);
int   spm_rate(void);
int   spm_game(void);                       /* juego detectado */
const char *spm_game_name(void);
void  spm_set_game(int game);
/* Buzon personalizado: espacio 'z' (RAM del Z80) o 'm' (RAM del 68k, direccion 0xFF0000+). */
void  spm_set_mailbox(char space, unsigned addr, int id_add);

/* Arranca el juego 'frames' cuadros para que cargue el driver de sonido y congela el 68k (juegos con driver Z80). */
int   spm_boot(int frames);
/* Pide la cancion 'id' (ID tal como lo usa el juego: 0x81.. en S1/S2, 0x01.. en S3/S&K). */
int   spm_play(int id);
void  spm_stop(void);
/* Emula un cuadro (1/60 o 1/50 s) y copia el audio estereo s16 intercalado a 'out'. Devuelve las muestras por canal. */
int   spm_run(short *out, int max_samples);
double spm_fps(void);
/* Acceso de depuracion: lectura de la RAM del Z80 (8 KB) y del 68k (64 KB). */
const unsigned char *spm_z80ram(void);
const unsigned char *spm_m68kram(void);

/* Modo emulador: video ARGB, mando (bits MXYZ SACB RLDU, 1 = pulsado) y visor de VRAM. */
void  spm_video(int on);
void  spm_pad(unsigned bits);
int   spm_frame(unsigned *argb, int *w, int *h);          /* argb: 320*240; copia el ultimo cuadro */
int   spm_tiles(unsigned *argb, int pal);                 /* 512x256: las 2048 baldosas de la VRAM */
int   spm_sprites(unsigned *argb, int *info, int max);    /* 320x256 + info[6*n]; devuelve cuantos */
/* Edicion de baldosas: get/patch trabajan con 32 bytes (4 bpp); un patch se mantiene toda la sesion. */
int   spm_tile_get(int t, unsigned char *b32);
int   spm_tile_patch(int t, const unsigned char *b32);
void  spm_tile_unpatch(int t);
int   spm_cram(unsigned *argb);                           /* 64 colores ARGB */

/* Chips sueltos (sin consola ni ROM): el YM2612 y el SN76489 de PicoDrive como salida de un secuenciador propio.
 * Comparten el chip FM global con la consola: no usar a la vez que una ROM abierta. La salida va a la tasa 'rate'
 * (la nativa del YM2612, 53 267 Hz, evita remuestrear). */
int   spm_chip_open(int rate);
void  spm_chip_reset(void);
void  spm_chip_ym_write(int port, int reg, int val);
void  spm_chip_psg_write(int val);
/* n muestras: ym = estereo intercalado en s32 (un canal FM llega a +-8191), psg = estereo intercalado en s16. */
void  spm_chip_render(int *ym, short *psg, int n);

#ifdef __cplusplus
}
#endif
#endif
