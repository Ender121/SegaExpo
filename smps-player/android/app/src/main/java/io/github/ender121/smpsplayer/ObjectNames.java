package io.github.ender121.smpsplayer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Catálogo de nombres de objetos por juego y zona (la misma ID significa cosas distintas según la zona en
 * S2, S3&K y Sonic CD). La zona "*" son los objetos comunes a todas.
 */
final class ObjectNames {
    static final class Parsed {
        final List<String> zones = new ArrayList<String>();
        final Map<String, Map<Integer, String>> byZone = new HashMap<String, Map<Integer, String>>();
    }

    private static final Map<LevelData.Game, Parsed> CACHE = new HashMap<LevelData.Game, Parsed>();

    private static String data(LevelData.Game g) {
        switch (g) {
            case S1: return ObjNamesS1.DATA;
            case S2: return ObjNamesS2.DATA;
            case S3K: return ObjNamesS3K.DATA;
            case SCD: return ObjNamesSCD.DATA;
            default: return "";
        }
    }

    static boolean has(LevelData.Game g) { return !data(g).isEmpty(); }

    static Parsed get(LevelData.Game g) {
        Parsed p = CACHE.get(g);
        if (p != null) return p;
        p = new Parsed();
        for (String line : data(g).split("\n")) {
            String[] f = line.split("\\|", 3);
            if (f.length < 3) continue;
            String zone = f[0];
            int id;
            try { id = Integer.parseInt(f[1], 16); } catch (Exception e) { continue; }
            Map<Integer, String> m = p.byZone.get(zone);
            if (m == null) { m = new HashMap<Integer, String>(); p.byZone.put(zone, m); if (!zone.equals("*")) p.zones.add(zone); }
            if (!m.containsKey(id) || m.get(id).isEmpty()) m.put(id, f[2]);
        }
        CACHE.put(g, p);
        return p;
    }

    /** Zonas disponibles (sin la común). */
    static List<String> zones(LevelData.Game g) { return get(g).zones; }

    /** Nombre del objeto en esa zona (si no está, el común); null si no se conoce. */
    static String name(LevelData.Game g, String zone, int id) {
        Parsed p = get(g);
        Map<Integer, String> m = zone == null ? null : p.byZone.get(zone);
        String n = m == null ? null : m.get(id);
        if (n == null || n.isEmpty()) { m = p.byZone.get("*"); n = m == null ? null : m.get(id); }
        return n == null || n.isEmpty() ? null : n;
    }

    /** Catálogo ordenado por ID: comunes + los de la zona. Cada entrada es {id, nombre}. */
    static List<Object[]> catalog(LevelData.Game g, String zone) {
        Parsed p = get(g);
        java.util.TreeMap<Integer, String> t = new java.util.TreeMap<Integer, String>();
        Map<Integer, String> c = p.byZone.get("*");
        if (c != null) t.putAll(c);
        Map<Integer, String> z = zone == null ? null : p.byZone.get(zone);
        if (z != null) t.putAll(z);
        List<Object[]> out = new ArrayList<Object[]>();
        for (Map.Entry<Integer, String> e : t.entrySet()) out.add(new Object[] {e.getKey(), e.getValue().isEmpty() ? "Obj " + String.format("%02X", e.getKey()) : e.getValue()});
        return out;
    }
}
