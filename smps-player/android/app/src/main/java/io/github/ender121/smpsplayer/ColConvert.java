package io.github.ender121.smpsplayer;

import java.util.Arrays;
import java.util.LinkedHashMap;

/**
 * Convierte la colisión entre juegos al guardar un nivel convertido.
 *  - Chaotix guarda un «tipo» por bloque (1 byte): es un índice a una tabla de baldosas de colisión de la ROM (0 = bloque lleno/sólido, 1 = vacío, 2+ = pendientes).
 *  - Sonic 1/2/3K/CD usan una baldosa de colisión por bloque (índice) + tabla de alturas (256 baldosas × 16 columnas con signo) + ángulos.
 */
final class ColConvert {
    private ColConvert() {}

    /** Baldosa 0 = vacía, baldosa 1 = bloque completo (altura 16 en las 16 columnas). */
    static byte[] fullBlockHeights() {
        byte[] h = new byte[4096];
        for (int x = 0; x < 16; x++) h[16 + x] = 16;
        return h;
    }

    private static boolean twoIndexes(LevelData.Game t) { return t == LevelData.Game.S2 || t == LevelData.Game.S3K || t == LevelData.Game.S2NA; }

    private static boolean any(byte[] b, int n) { if (b == null || b.length < n) return false; for (int i = 0; i < n; i++) if (b[i] != 0) return true; return false; }

    /** Intercambia las baldosas 0 y 1 (en Chaotix 0 = lleno y 1 = vacío; en Sonic la baldosa 0 es la vacía). */
    private static byte[] swap01(byte[] src, int entry, int n) {
        byte[] o = Arrays.copyOf(src, n);
        for (int i = 0; i < entry; i++) { byte t = o[i]; o[i] = o[entry + i]; o[entry + i] = t; }
        return o;
    }

    /**
     * Chaotix → archivos de colisión del juego t (nombre → contenido). Si se cargaron las tablas de Chaotix
     * (alturas HMaps, rotadas HMapsR y ángulos Angles, 4096 + 4096 + 256 bytes) se usan para conservar las pendientes;
     * si no, todo bloque con colisión pasa a bloque completo.
     */
    static LinkedHashMap<String, byte[]> fromKc(byte[] types, int numBlocks, LevelData.Game t, StringBuilder log,
                                                byte[] kcH, byte[] kcR, byte[] kcA) {
        LinkedHashMap<String, byte[]> out = new LinkedHashMap<String, byte[]>();
        boolean tables = any(kcH, 4096);
        byte[] idx = new byte[numBlocks];
        int solid = 0, special = 0, flips = 0;
        boolean[] seen = new boolean[256];
        for (int b = 0; b < numBlocks; b++) {
            int ty = b < types.length ? types[b] & 255 : 1;
            if (ty != 1) solid++;
            if (ty > 1) { special++; seen[ty] = true; }
            if (ty >= 0xF0) flips++;
            if (tables) idx[b] = (byte) (ty == 0 ? 1 : ty == 1 ? 0 : ty);   // 0 y 1 se intercambian para que 0 sea vacío como en Sonic
            else idx[b] = (byte) (ty != 1 ? 1 : 0);
        }
        if (tables) {
            out.put("Collision array 1.bin", swap01(kcH, 16, 4096));
            out.put("Collision array 2.bin", swap01(any(kcR, 4096) ? kcR : kcH, 16, 4096));
            out.put("Collision angles.bin", any(kcA, 256) ? swap01(kcA, 1, 256) : new byte[256]);
        } else {
            out.put("Collision array 1.bin", fullBlockHeights());
            out.put("Collision array 2.bin", fullBlockHeights());
            out.put("Collision angles.bin", new byte[256]);
        }
        if (twoIndexes(t)) { out.put("Collision index 1.bin", idx); out.put("Collision index 2.bin", idx.clone()); }
        else out.put("Collision index.bin", idx);
        if (tables) {
            log.append("Colisión de Chaotix: se usaron las tablas de alturas y ángulos de Chaotix (baldosas 0 y 1 intercambiadas: 0 = vacío, 1 = lleno). ").append(solid).append(" de ").append(numBlocks).append(" bloques con colisión.\n");
            if (!any(kcR, 4096)) log.append("   No se cargó la tabla rotada (HMapsR): el array 2 es copia del array 1 y las paredes no serán exactas.\n");
            if (!any(kcA, 256)) log.append("   No se cargaron los ángulos: quedan en 0.\n");
            if (flips > 0) log.append("   ").append(flips).append(" bloques usan índices ≥ $F0 (Chaotix los gira/espeja en juego): Sonic no lo hace, revisalos.\n");
        } else {
            log.append("Colisión de Chaotix: sin tablas cargadas, todo índice distinto de 1 (1 = vacío en Chaotix) pasa a bloque sólido completo (").append(solid).append(" de ").append(numBlocks).append("), sin pendientes. Cargá las tablas de Chaotix (HMaps, HMapsR, Angles) para conservarlas.\n");
            if (special > 0) {
                StringBuilder sb = new StringBuilder();
                for (int i = 2; i < 256; i++) if (seen[i]) sb.append(sb.length() > 0 ? ", " : "").append(i);
                log.append("   ").append(special).append(" bloques son pendientes en Chaotix (").append(sb).append("); se tomaron como sólidos completos.\n");
            }
        }
        if (types.length > 1024) log.append("   El archivo trae 2 planos de colisión de 1024 bloques; se usó solo el primero (los bloques del plano 2 no se convierten).\n");
        return out;
    }

    /** Sonic 1/2/3K/CD → tipo por bloque de Chaotix (solo vacío / sólido: se pierden las formas). */
    static byte[] toKc(byte[] index, int numBlocks, StringBuilder log) {
        byte[] ty = new byte[Math.max(numBlocks, 2048)];
        java.util.Arrays.fill(ty, (byte) 1);
        int solid = 0;
        for (int b = 0; b < numBlocks && b < index.length; b++) if (index[b] != 0) { ty[b] = 0; solid++; }
        log.append("Colisión hacia Chaotix: cada bloque con baldosa de colisión distinta de 0 pasa a índice 0 (sólido) y los demás a 1 (vacío) (").append(solid).append(" sólidos). Se pierden las pendientes y los ángulos, porque Chaotix no los usa.\n");
        return ty;
    }

    /** Entre juegos de Sonic: se copia lo cargado tal cual (alturas, ángulos e índice por bloque). */
    static LinkedHashMap<String, byte[]> copy(byte[] heights, byte[] angles, byte[] index, int numBlocks, LevelData.Game t, StringBuilder log) {
        LinkedHashMap<String, byte[]> out = new LinkedHashMap<String, byte[]>();
        byte[] idx = Arrays.copyOf(index, Math.max(numBlocks, 1));
        out.put("Collision array 1.bin", heights.clone());
        out.put("Collision angles.bin", angles.clone());
        if (twoIndexes(t)) { out.put("Collision index 1.bin", idx); out.put("Collision index 2.bin", idx.clone()); }
        else out.put("Collision index.bin", idx);
        log.append("Colisión: se copió la cargada (alturas, ángulos e índice) sin cambios. El array 2 (alturas rotadas) no se genera: hay que girar el array 1 a mano si el juego de destino lo necesita.\n");
        return out;
    }
}
