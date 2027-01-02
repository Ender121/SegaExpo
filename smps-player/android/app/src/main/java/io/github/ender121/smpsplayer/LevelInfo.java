package io.github.ender121.smpsplayer;

/** Registros de "datos del nivel": posición inicial, límites de cámara y tamaño, en los formatos de cada juego. */
final class LevelInfo {
    static final class Fmt {
        final String name;
        final String[] labels;
        final int[] sizes;          // bytes de cada campo (1 o 2), big-endian
        Fmt(String name, String[] labels, int[] sizes) { this.name = name; this.labels = labels; this.sizes = sizes; }
        int size() { int n = 0; for (int s : sizes) n += s; return n; }
    }

    static final Fmt[] FORMATS = {
        new Fmt("Inicio (X, Y) – S1/S2/S3K, 4 bytes", new String[] {"Inicio X", "Inicio Y"}, new int[] {2, 2}),
        new Fmt("Tamaño del nivel S1 (12 bytes)", new String[] {"Sin uso (4)", "Izquierda", "Derecha", "Arriba", "Abajo", "Cámara Y inicial"}, new int[] {2, 2, 2, 2, 2, 2}),
        new Fmt("Límites 8 bytes (izq, der, arriba, abajo)", new String[] {"Izquierda", "Derecha", "Arriba", "Abajo"}, new int[] {2, 2, 2, 2}),
        new Fmt("Chaotix: límites del plano (14 bytes)", new String[] {"Cámara X inicial", "Cámara Y inicial", "Ancho (chunks 128 px)", "Alto (chunks 128 px)", "Extra 1", "Extra 2", "Extra 3", "Extra 4"}, new int[] {2, 2, 1, 1, 2, 2, 2, 2}),
    };

    static int[] parse(Fmt f, byte[] d, int off) {
        int[] v = new int[f.sizes.length];
        int p = off;
        for (int i = 0; i < v.length; i++) {
            if (p + f.sizes[i] > d.length) { v[i] = 0; p += f.sizes[i]; continue; }
            v[i] = f.sizes[i] == 1 ? d[p] & 255 : ((d[p] & 255) << 8) | (d[p + 1] & 255);
            p += f.sizes[i];
        }
        return v;
    }

    /** Escribe el registro en d a partir de off (d debe tener sitio). */
    static void write(Fmt f, int[] v, byte[] d, int off) {
        int p = off;
        for (int i = 0; i < v.length; i++) {
            if (f.sizes[i] == 1) d[p] = (byte) v[i];
            else { d[p] = (byte) (v[i] >> 8); d[p + 1] = (byte) v[i]; }
            p += f.sizes[i];
        }
    }

    /** Pasa los valores a la vista del nivel (marcador de inicio y rectángulo de límites). */
    static void apply(int fmt, int[] v, LevelData lv) {
        switch (fmt) {
            case 0: lv.startX = v[0]; lv.startY = v[1]; break;
            case 1: lv.bounds = new int[] {v[1], v[2], v[3], v[4]}; break;
            case 2: lv.bounds = new int[] {v[0], v[1], v[2], v[3]}; break;
            case 3: lv.startX = v[0]; lv.startY = v[1]; lv.bounds = new int[] {0, v[2] * 128, 0, v[3] * 128}; break;
        }
    }
}
