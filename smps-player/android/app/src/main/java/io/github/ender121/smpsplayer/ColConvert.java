package io.github.ender121.smpsplayer;

import java.util.Arrays;
import java.util.LinkedHashMap;

/**
 * Convierte la colisión entre juegos al guardar un nivel convertido.
 *  - Chaotix guarda un «tipo» por bloque (1 byte; 0 = vacío, 1 = sólido, otros valores especiales), sin alturas ni ángulos.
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

    /** Chaotix → archivos de colisión del juego t (nombre → contenido). */
    static LinkedHashMap<String, byte[]> fromKc(byte[] types, int numBlocks, LevelData.Game t, StringBuilder log) {
        LinkedHashMap<String, byte[]> out = new LinkedHashMap<String, byte[]>();
        byte[] idx = new byte[numBlocks];
        int solid = 0, special = 0;
        boolean[] seen = new boolean[256];
        for (int b = 0; b < numBlocks; b++) {
            int ty = b < types.length ? types[b] & 255 : 0;
            if (ty != 0) { idx[b] = 1; solid++; }
            if (ty > 1) { special++; seen[ty] = true; }
        }
        out.put("Collision array 1.bin", fullBlockHeights());
        out.put("Collision array 2.bin", fullBlockHeights());
        out.put("Collision angles.bin", new byte[256]);
        if (twoIndexes(t)) { out.put("Collision index 1.bin", idx); out.put("Collision index 2.bin", idx.clone()); }
        else out.put("Collision index.bin", idx);
        log.append("Colisión de Chaotix: Chaotix no tiene alturas ni ángulos, solo un tipo por bloque. Todo bloque con tipo distinto de 0 pasa a bloque sólido completo (").append(solid).append(" de ").append(numBlocks).append("), sin pendientes.\n");
        if (special > 0) {
            StringBuilder sb = new StringBuilder();
            for (int i = 2; i < 256; i++) if (seen[i]) sb.append(sb.length() > 0 ? ", " : "").append(i);
            log.append("   ").append(special).append(" bloques tienen tipos especiales de Chaotix (").append(sb).append("); se tomaron como sólidos y conviene revisarlos.\n");
        }
        if (types.length > numBlocks && Arrays.copyOfRange(types, numBlocks, types.length).length > 0) {
            for (int i = numBlocks; i < types.length; i++) if (types[i] != 0) { log.append("   Hay tipos de colisión para bloques que no existen en el nivel (a partir del ").append(numBlocks).append("): se ignoraron.\n"); break; }
        }
        return out;
    }

    /** Sonic 1/2/3K/CD → tipo por bloque de Chaotix (solo vacío / sólido: se pierden las formas). */
    static byte[] toKc(byte[] index, int numBlocks, StringBuilder log) {
        byte[] ty = new byte[Math.max(numBlocks, 2048)];
        int solid = 0;
        for (int b = 0; b < numBlocks && b < index.length; b++) if (index[b] != 0) { ty[b] = 1; solid++; }
        log.append("Colisión hacia Chaotix: cada bloque con baldosa de colisión distinta de 0 pasa a tipo 1 (sólido) y los demás a 0 (").append(solid).append(" sólidos). Se pierden las pendientes y los ángulos, porque Chaotix no los usa.\n");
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
