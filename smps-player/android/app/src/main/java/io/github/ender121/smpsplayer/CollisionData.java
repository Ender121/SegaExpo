package io.github.ender121.smpsplayer;

/** Datos de colisión compartidos entre el editor de niveles (capa sobre el mapa) y la pantalla de colisión. */
final class CollisionData {
    static byte[] heights = new byte[4096];    // 256 baldosas × 16 columnas con signo
    static byte[] angles = new byte[256];
    static byte[] index = new byte[0];         // un byte por bloque 16×16 (vacío = sin cargar)
    static byte[] kcTypes = new byte[0];       // Chaotix: un «tipo» de colisión por bloque (0 sin colisión, 1 sólido, otros = pendientes)
    static byte[] kcRot = new byte[0];         // Chaotix: tabla de alturas rotadas (HMapsR.bin)
    // Tablas de destino (Sonic): si están cargadas, Chaotix se convierte a ellas sin modificarlas
    static byte[] baseH = new byte[0], baseR = new byte[0], baseA = new byte[0];
    // Resultado de la última conversión Chaotix → Sonic (para retocar las baldosas que agregó), separado de las tablas de origen
    static byte[] convH = new byte[0], convA = new byte[0], convI = new byte[0];
    static LevelRenderer userArt;             // dibujo cargado a mano desde el editor de colisión (.nem + .eni); tiene prioridad sobre art
    static LevelRenderer art;                  // para mostrar el dibujo del bloque en el editor de colisión (lo fija el editor de niveles)
    static int sel = 1;                        // baldosa elegida
    static int block = 0;                      // bloque mostrado en la pantalla de colisión

    static boolean hasIndex() { return index.length > 0; }

    /** Baldosa de colisión del bloque, o -1 si no hay índice o está fuera. */
    static int tileOf(int blockIdx) { return blockIdx >= 0 && blockIdx < index.length ? index[blockIdx] & 255 : -1; }

    static void setIndex(int blockIdx, int tile) {
        if (blockIdx < 0) return;
        if (blockIdx >= index.length) index = java.util.Arrays.copyOf(index, blockIdx + 1);
        index[blockIdx] = (byte) tile;
    }
}
