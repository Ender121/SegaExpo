package io.github.ender121.smpsplayer;

/** Puente al núcleo en C (YM2612 + SN76489 + driver SMPS). */
final class Native {
    static {
        System.loadLibrary("smpsjni");
    }

    private Native() {}

    static native void init(int sampleRate);
    /** 0 = ok, -1 = cabecera SMPS 68k inválida. */
    static native int loadSong(byte[] data);
    /** Devuelve el número de canciones SMPS encontradas. */
    static native int loadRom(byte[] data);
    static native String[] romSongs();
    static native String romInfo();
    static native int playRomSong(int index);
    static native byte[] romSongBytes(int index);
    static native int songId(int index);
    /** Rellena out con frames cuadros estéreo (2 * frames shorts). */
    static native void render(short[] out, int frames);
    static native boolean finished();
    static native void setMute(int ymMask, int psgMask);
    static native void setFilter(int filter);
    static native void setPal(boolean pal);
    static native void setVolume(float v);
    /** 0 = ymfm, 1 = Nuked, 2 = chips de PicoDrive (lib = ruta de libsmpspico). -1 si no está disponible. Cierra la consola PicoDrive abierta. */
    static native int setEngine(int engine, String lib);
    static native int engine();
    static native boolean picoIsOpen();
    /** Ranura 0x81..0x87; fmt 0 = PCM de 8 bits, 1 = DPCM de 4 bits. */
    /** Modo PicoDrive. >0 = ok (1 + juego), -1 = ROM no válida, -2 = libsmpspico no incluida en esta compilación. */
    static native int picoOpen(String libPath, String romPath, int rate, int bootFrames, int songId);
    static native int picoPlay(int id);
    static native String picoGame();
    /** Modo emulador (picoOpen con bootFrames < 0): mando (bits MXYZ SACB RLDU), cuadro ARGB (ancho<<16|alto) y visor de VRAM. */
    static native void picoPad(int bits);
    static native int picoFrame(int[] argb);
    static native int picoTiles(int[] argb, int pal);
    static native int picoSprites(int[] argb, int[] info);
    /** Edición de baldosas (32 bytes, 4 bpp). Un parche se mantiene toda la sesión. */
    static native int picoTileGet(int tile, byte[] out32);
    static native int picoTilePatch(int tile, byte[] in32);
    static native void picoTileUnpatch(int tile);
    static native int picoCram(int[] argb64);
    /** Lista de canciones del juego detectado: "XX  Nombre". */
    static native String[] picoSongs();
    static native void picoClose();
    static native int setDacRom(int id, int offset, int length, int fmt, int hz);
}
