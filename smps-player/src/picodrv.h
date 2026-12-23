#ifndef PICODRV_H
#define PICODRV_H
/* Carga en tiempo de ejecucion libsmpspico (nucleo de PicoDrive) y expone su API. */
typedef struct {
    void *lib;
    int  (*api_version)(void);
    int  (*open)(const char *path, int rate);
    void (*close)(void);
    int  (*rate)(void);
    int  (*game)(void);
    const char *(*game_name)(void);
    void (*set_game)(int);
    void (*set_mailbox)(char space, unsigned addr, int add);
    int  (*boot)(int frames);
    int  (*play)(int id);
    void (*stop)(void);
    int  (*run)(short *out, int max_samples);
    double (*fps)(void);
    void (*video)(int on);
    void (*pad)(unsigned bits);
    int  (*frame)(unsigned *argb, int *w, int *h);
    int  (*tiles)(unsigned *argb, int pal);
    int  (*sprites)(unsigned *argb, int *info, int max);
    int  (*tile_get)(int t, unsigned char *b32);
    int  (*tile_patch)(int t, const unsigned char *b32);
    void (*tile_unpatch)(int t);
    int  (*cram)(unsigned *argb);
    int  (*chip_open)(int rate);
    void (*chip_reset)(void);
    void (*chip_ym_write)(int port, int reg, int val);
    void (*chip_psg_write)(int val);
    void (*chip_render)(int *ym, short *psg, int n);
} picodrv_t;

/* Busca la biblioteca (ruta dada, $SMPS_PICO_LIB, junto al ejecutable, o la del sistema). 0 = ok. */
int picodrv_load(picodrv_t *p, const char *path, char *err, int errlen);
void picodrv_unload(picodrv_t *p);
#endif
