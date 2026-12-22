package io.github.ender121.smpsplayer;

import java.util.Arrays;
import java.util.LinkedHashMap;

/**
 * Convierte la colisión entre juegos al guardar un nivel convertido.
 *  - Chaotix guarda un «tipo» por bloque (1 byte): es un índice a una tabla de baldosas de colisión de la ROM (0 = sin colisión, 1 = bloque lleno/sólido, 2+ = pendientes; así está usado en los niveles reales).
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

    /** Intercambia las baldosas 0 y 1 de la tabla de Chaotix (su entrada 0 es el bloque lleno y la 1 el vacío; en Sonic la 0 es la vacía). */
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
            int ty = b < types.length ? types[b] & 255 : 0;
            if (ty != 0) solid++;
            if (ty > 1) { special++; seen[ty] = true; }
            if (ty >= 0xF0) flips++;
            if (tables) idx[b] = (byte) ty;   // con las baldosas 0 y 1 de la tabla intercambiadas, el índice de Chaotix sirve tal cual (0 = vacío, 1 = lleno)
            else idx[b] = (byte) (ty != 0 ? 1 : 0);
        }
        if (tables) {
            out.put("Collision array 1.bin", swap01(kcH, 16, 4096));
            out.put("Collision array 2.bin", swap01(CollisionActivity.rotated(kcH), 16, 4096));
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
            log.append("   El array 2 (alturas rotadas) se generó girando las alturas, con el mismo método que reproduce el array 2 original de S1.\n");
            if (!any(kcA, 256)) log.append("   No se cargaron los ángulos: quedan en 0.\n");
            if (flips > 0) log.append("   ").append(flips).append(" bloques usan índices ≥ $F0 (Chaotix los gira/espeja en juego): Sonic no lo hace, revisalos.\n");
        } else {
            log.append("Colisión de Chaotix: sin tablas cargadas, todo índice distinto de 0 (0 = sin colisión en Chaotix) pasa a bloque sólido completo (").append(solid).append(" de ").append(numBlocks).append("), sin pendientes. Cargá las tablas de Chaotix (HMaps, HMapsR, Angles) para conservarlas.\n");
            if (special > 0) {
                StringBuilder sb = new StringBuilder();
                for (int i = 2; i < 256; i++) if (seen[i]) sb.append(sb.length() > 0 ? ", " : "").append(i);
                log.append("   ").append(special).append(" bloques son pendientes en Chaotix (").append(sb).append("); se tomaron como sólidos completos.\n");
            }
        }
        if (types.length > 1024) log.append("   El archivo trae 2 planos de colisión de 1024 bloques; se usó solo el primero (los bloques del plano 2 no se convierten).\n");
        return out;
    }

    /** Baldosas de destino que puede usar la búsqueda (null = todas). Se edita con un texto tipo «1-246, 251-255». */
    static boolean[] allowed;
    static boolean isAllowed(int j) { return allowed == null || allowed[j]; }
    /** Interpreta «2-246, 251» → true si hay al menos una baldosa; texto vacío = todas. */
    static void setAllowed(String txt) {
        txt = txt == null ? "" : txt.trim();
        if (txt.isEmpty()) { allowed = null; return; }
        boolean[] a = new boolean[256]; boolean any = false;
        for (String part : txt.split("[,; ]+")) {
            if (part.isEmpty()) continue;
            String[] r = part.split("-");
            int lo = Integer.parseInt(r[0].trim()), hi = r.length > 1 ? Integer.parseInt(r[1].trim()) : lo;
            for (int i = Math.max(1, Math.min(lo, hi)); i <= Math.min(255, Math.max(lo, hi)); i++) { a[i] = true; any = true; }
        }
        allowed = any ? a : null;
    }
    static String allowedText() {
        if (allowed == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i < 256; ) {
            if (!allowed[i]) { i++; continue; }
            int j = i; while (j + 1 < 256 && allowed[j + 1]) j++;
            if (sb.length() > 0) sb.append(", ");
            sb.append(i == j ? String.valueOf(i) : i + "-" + j); i = j + 1;
        }
        return sb.toString();
    }

    private static boolean isZero(byte[] a, int o) { for (int i = 0; i < 16; i++) if (a[o + i] != 0) return false; return true; }

    /** Error entre la baldosa a (de las tablas ha/ra/aa) y la b (hb/rb/ab): alturas con signo por columna, rotadas y ángulo. */
    private static int tileErr(byte[] ha, byte[] ra, byte[] aa, int a, byte[] hb, byte[] rb, byte[] ab, int b) {
        int e = 0;
        for (int i = 0; i < 16; i++) {
            e += 8 * Math.abs(ha[a * 16 + i] - hb[b * 16 + i]);
            e += 4 * Math.abs(ra[a * 16 + i] - rb[b * 16 + i]);
        }
        int x = aa[a] & 255, y = ab[b] & 255;
        if (x == 255) x = 0; if (y == 255) y = 0;                 // $FF = plano en ambos
        int d = Math.abs(x - y); if (d > 128) d = 256 - d;
        return e + d;
    }

    /**
     * Chaotix → índice de colisión de otro juego SIN cambiar sus tablas: cada baldosa de Chaotix se reemplaza por la más parecida
     * que ya existe en las tablas de destino (bH alturas, bR rotadas, bA ángulos). Devuelve solo el/los archivos de índice.
     */
    static LinkedHashMap<String, byte[]> fromKcToBase(byte[] types, int numBlocks, LevelData.Game t, StringBuilder log,
                                                      byte[] kcH, byte[] kcR, byte[] kcA, byte[] bH, byte[] bR, byte[] bA) {
        LinkedHashMap<String, byte[]> out = new LinkedHashMap<String, byte[]>();
        byte[] kr = CollisionActivity.rotated(kcH);      // HMapsR de Chaotix está guardada de abajo hacia arriba y con otro signo: se gira desde las alturas (igual que el array 2 de S1)
        byte[] ka = kcA != null && kcA.length >= 256 ? kcA : new byte[256];
        byte[] br = any(bR, 4096) ? bR : bH;
        int[] map = new int[256]; int[] err = new int[256]; int[] cnt = new int[256];
        Arrays.fill(map, -1);
        byte[] idx = new byte[numBlocks];
        int bad = 0; long total = 0; int flips = 0;
        for (int b = 0; b < numBlocks; b++) {
            int ty = b < types.length ? types[b] & 255 : 0;
            if (ty >= 0xF0) flips++;
            if (map[ty] < 0) {
                if (ty == 0) { map[ty] = 0; err[ty] = 0; }          // sin colisión en Chaotix = baldosa 0 vacía
                else {
                    int best = 0, be = Integer.MAX_VALUE;
                    for (int j = 0; j < 256; j++) {
                        if (j == 0) continue;                        // la 0 es la vacía: solo para lo que no tiene colisión
                        if (!isAllowed(j)) continue;                 // baldosas que el usuario dejó fuera de la búsqueda
                        int e = tileErr(kcH, kr, ka, ty == 1 ? 0 : ty, bH, br, bA, j);   // el índice 1 de Chaotix es el bloque lleno (entrada 0 de su tabla)
                        if (e < be) { be = e; best = j; }
                    }
                    map[ty] = best; err[ty] = be;
                }
            }
            idx[b] = (byte) map[ty]; cnt[ty]++;
        }
        // Las baldosas poco parecidas (error medio >= 2 de altura) se AGREGAN a los huecos libres de las tablas de destino
        // (baldosas vacías que no sean la 0), empezando por las más usadas; las que no entren quedan con la más parecida.
        boolean haveR = any(bR, 4096);
        java.util.ArrayList<Integer> poor = new java.util.ArrayList<Integer>();
        for (int ty = 2; ty < 256; ty++) if (cnt[ty] > 0 && ty < 0xF0 && err[ty] / 16 / 8 >= 2) poor.add(ty);
        java.util.Collections.sort(poor, new java.util.Comparator<Integer>() { public int compare(Integer x, Integer y) { return cnt[y] - cnt[x]; } });
        int added = 0; StringBuilder addLog = new StringBuilder();
        if (haveR && !poor.isEmpty()) {
            byte[] nH = Arrays.copyOf(bH, 4096), nR = Arrays.copyOf(bR, 4096), nA = Arrays.copyOf(bA, 256);
            int slot = 1;
            for (int ty : poor) {
                while (slot < 256 && !(isZero(nH, slot * 16) && isZero(nR, slot * 16) && nA[slot] == 0)) slot++;
                if (slot >= 256) break;
                System.arraycopy(kcH, ty * 16, nH, slot * 16, 16);
                System.arraycopy(kr, ty * 16, nR, slot * 16, 16);
                nA[slot] = ka[ty];
                for (int b = 0; b < numBlocks; b++) if ((b < types.length ? types[b] & 255 : 1) == ty) idx[b] = (byte) slot;
                addLog.append(addLog.length() > 0 ? ", " : "").append(ty).append("→nueva ").append(slot);
                map[ty] = slot; err[ty] = 0; added++; slot++;
            }
            if (added > 0) { out.put("Collision array 1.bin", nH); out.put("Collision array 2.bin", nR); out.put("Collision angles.bin", nA); }
        }
        if (twoIndexes(t)) { out.put("Collision index 1.bin", idx); out.put("Collision index 2.bin", idx.clone()); }
        else out.put("Collision index.bin", idx);
        log.append("Colisión de Chaotix: cada baldosa se reemplazó por la más parecida de las tablas de destino.\n");
        if (added > 0) log.append("   Se agregaron ").append(added).append(" baldosas nuevas a las tablas, en huecos libres (no se tocó ninguna existente): ").append(addLog).append(". Las tablas nuevas salen en \"Collision array 1/2.bin\" y \"Collision angles.bin\": usalas en el hack.\n");
        else if (!poor.isEmpty() && !haveR) log.append("   Hay baldosas poco parecidas pero falta la tabla rotada de destino para poder agregarlas.\n");
        StringBuilder sb = new StringBuilder();
        sb.setLength(0);
        for (int ty = 2; ty < 256; ty++) if (cnt[ty] > 0 && err[ty] / 16 / 8 >= 2) { bad += cnt[ty]; sb.append(sb.length() > 0 ? ", " : "").append(ty).append("→").append(map[ty]).append(" (error ").append(err[ty] / 16 / 8).append(")"); }
        if (sb.length() > 0) log.append("   Quedaron poco parecidas (").append(bad).append(" bloques): ").append(sb).append(". Revisalas en el juego.\n");
        if (flips > 0) log.append("   ").append(flips).append(" bloques usan índices ≥ $F0 (Chaotix los gira/espeja en juego): Sonic no lo hace, revisalos.\n");
        if (types.length > 1024) log.append("   El archivo trae 2 planos de colisión de 1024 bloques; se usó solo el primero.\n");
        return out;
    }

    /** Sonic 1/2/3K/CD → tipo por bloque de Chaotix (solo vacío / sólido: se pierden las formas). */
    static byte[] toKc(byte[] index, int numBlocks, StringBuilder log) {
        byte[] ty = new byte[Math.max(numBlocks, 2048)];
        int solid = 0;
        for (int b = 0; b < numBlocks && b < index.length; b++) if (index[b] != 0) { ty[b] = 1; solid++; }
        log.append("Colisión hacia Chaotix: cada bloque con baldosa de colisión distinta de 0 pasa a índice 1 (sólido) y los demás a 0 (sin colisión) (").append(solid).append(" sólidos). Se pierden las pendientes y los ángulos, porque Chaotix no los usa.\n");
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
