package io.github.ender121.smpsplayer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Definiciones de objetos de SonED2 (objdef/*.lst + hojas .pcx): imagen de cada objeto del editor de niveles. */
final class SonEd {
    /** Imagen recortada de un objeto: píxeles ARGB y desplazamiento desde la posición del objeto. */
    static final class Img { int id, w, h, ox, oy; int[] px; String name = ""; }

    /** Hoja PCX de 8 bits con paleta: píxeles ARGB (el color de fondo, el más frecuente, queda transparente). */
    static final class Sheet { int w, h; int[] px; }

    static Sheet decodePcx(byte[] d) {
        if (d.length < 129 || (d[0] & 255) != 10 || (d[3] & 255) != 8 || (d[65] & 255) != 1) return null;
        int w = (u16le(d, 8) - u16le(d, 4)) + 1, h = (u16le(d, 10) - u16le(d, 6)) + 1, bpl = u16le(d, 66);
        if (w <= 0 || h <= 0 || w > 4096 || h > 4096 || bpl < w) return null;
        if (d.length < 769 || (d[d.length - 769] & 255) != 12) return null;
        int pal = d.length - 768;
        byte[] idx = new byte[bpl * h];
        int p = 128, o = 0;
        while (o < idx.length && p < d.length - 769) {
            int b = d[p++] & 255;
            if ((b & 0xC0) == 0xC0) { int n = b & 0x3F; int v = p < d.length ? d[p++] : 0; while (n-- > 0 && o < idx.length) idx[o++] = (byte) v; }
            else idx[o++] = (byte) b;
        }
        int[] hist = new int[256];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) hist[idx[y * bpl + x] & 255]++;
        int bg = 0;
        for (int i = 1; i < 256; i++) if (hist[i] > hist[bg]) bg = i;
        Sheet s = new Sheet(); s.w = w; s.h = h; s.px = new int[w * h];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            int c = idx[y * bpl + x] & 255;
            if (c == bg) continue;
            s.px[y * w + x] = 0xFF000000 | ((d[pal + c * 3] & 255) << 16) | ((d[pal + c * 3 + 1] & 255) << 8) | (d[pal + c * 3 + 2] & 255);
        }
        return s;
    }

    private static int u16le(byte[] d, int o) { return (d[o] & 255) | ((d[o + 1] & 255) << 8); }

    private static final Pattern NUM = Pattern.compile(":\\s*(-?\\d+)");

    private static int num(String l) { Matcher m = NUM.matcher(l); return m.find() ? Integer.parseInt(m.group(1)) : 0; }

    /** Lee el .lst: por cada ID de objeto, el primer sprite de su primer tipo con sprite. sheets: número de archivo → hoja. */
    static Map<Integer, Img> parse(String lst, Map<Integer, Sheet> sheets, List<String> report) {
        int[][][] spr = new int[64][][];             // [set][n] = {file, x, y, w, h}
        Map<Integer, Img> out = new HashMap<Integer, Img>();
        String[] ln = lst.split("\r?\n");
        int set = -1, curSpr = -1, objId = -1, found = 0, miss = 0;
        String desc = "";
        boolean inObjs = false, got = false;
        int sprId = -1, sprSet = -1, xo = 0, yo = 0;
        for (int i = 0; i < ln.length; i++) {
            String l = ln[i];
            String t = l.trim();
            if (t.startsWith(";")) { if (t.startsWith(";Object Listing")) inObjs = true; continue; }
            Matcher m;
            if (!inObjs) {
                m = Pattern.compile("# of Sprites in set\\s+(\\d+):\\s*(\\d+)").matcher(t);
                if (m.find()) { set = Integer.parseInt(m.group(1)); int n = Integer.parseInt(m.group(2)); if (set >= 0 && set < 64) spr[set] = new int[n][5]; continue; }
                m = Pattern.compile("^Sprite\\s+(\\d+)\\s+file:\\s*(-?\\d+)").matcher(t);
                if (m.find() && set >= 0 && set < 64 && spr[set] != null) {
                    curSpr = Integer.parseInt(m.group(1));
                    if (curSpr < spr[set].length) spr[set][curSpr][0] = Integer.parseInt(m.group(2));
                    continue;
                }
                if (curSpr >= 0 && set >= 0 && set < 64 && spr[set] != null && curSpr < spr[set].length) {
                    if (t.startsWith("xoff in file")) spr[set][curSpr][1] = num(t);
                    else if (t.startsWith("yoff in file")) spr[set][curSpr][2] = num(t);
                    else if (t.startsWith("Width")) spr[set][curSpr][3] = num(t);
                    else if (t.startsWith("Height")) spr[set][curSpr][4] = num(t);
                }
                continue;
            }
            m = Pattern.compile("^Object ID:\\s*([0-9A-Fa-f]+)").matcher(t);
            if (m.find()) { objId = Integer.parseInt(m.group(1), 16); desc = ""; got = false; continue; }
            if (t.startsWith("Description:")) { desc = t.substring(12).trim(); continue; }
            if (objId < 0 || got) continue;
            m = Pattern.compile("^Sprite\\s+(\\d+)\\s+ID:\\s*(-?\\d+)").matcher(t);
            if (m.find()) {
                sprId = Integer.parseInt(m.group(2));
                // las líneas siguientes: Set, Direction, xoff, yoff
                sprSet = -1; xo = 0; yo = 0;
                for (int k = i + 1; k < Math.min(ln.length, i + 6); k++) {
                    String u = ln[k].trim();
                    if (u.startsWith("Set:")) sprSet = num(u);
                    else if (u.startsWith("xoff:")) xo = num(u);
                    else if (u.startsWith("yoff:")) yo = num(u);
                }
                if (sprSet < 0 || sprSet >= 64 || spr[sprSet] == null || sprId < 0 || sprId >= spr[sprSet].length) { miss++; continue; }
                int[] r = spr[sprSet][sprId];
                Sheet sh = sheets.get(r[0]);
                if (sh == null || r[3] <= 0 || r[4] <= 0 || r[1] < 0 || r[2] < 0 || r[1] + r[3] > sh.w || r[2] + r[4] > sh.h) { miss++; continue; }
                Img im = new Img(); im.id = objId; im.w = r[3]; im.h = r[4]; im.ox = xo; im.oy = yo; im.name = desc;
                im.px = new int[im.w * im.h];
                for (int y = 0; y < im.h; y++) System.arraycopy(sh.px, (r[2] + y) * sh.w + r[1], im.px, y * im.w, im.w);
                out.put(objId, im); got = true; found++;
            }
        }
        if (report != null) report.add("Objetos con imagen: " + found + (miss > 0 ? " (sin poder recortar: " + miss + ")" : ""));
        return out;
    }

    /** Elige el objdef de un conjunto de archivos {ruta → bytes} (de un .zip o sueltos): el .lst más grande que no sea de fase especial. */
    static Map<Integer, Img> fromFiles(Map<String, byte[]> files, List<String> report) {
        String bestDir = null, bestLst = null; int bestSize = -1;
        for (Map.Entry<String, byte[]> e : files.entrySet()) {
            String p = e.getKey().replace('\\', '/'), low = p.toLowerCase(java.util.Locale.US);
            String base = low.substring(low.lastIndexOf('/') + 1);
            if (!low.endsWith(".lst") || base.startsWith("ss")) continue;
            if (e.getValue().length >= bestSize) { bestSize = e.getValue().length; bestLst = e.getKey(); bestDir = p.substring(0, p.lastIndexOf('/') + 1); }
        }
        if (bestLst == null) { report.add("No encontré ningún .lst de objetos (p. ej. s1obj.lst)."); return new HashMap<Integer, Img>(); }
        Map<Integer, Sheet> sheets = new HashMap<Integer, Sheet>();
        Pattern np = Pattern.compile("(\\d+)\\.pcx$", Pattern.CASE_INSENSITIVE);
        for (Map.Entry<String, byte[]> e : files.entrySet()) {
            String p = e.getKey().replace('\\', '/');
            if (!p.startsWith(bestDir)) continue;
            Matcher m = np.matcher(p);
            if (!m.find()) continue;
            Sheet sh = decodePcx(e.getValue());
            if (sh != null) sheets.put(Integer.parseInt(m.group(1)), sh);
        }
        report.add("Listado: " + bestLst + " · hojas PCX: " + sheets.size());
        try { return parse(new String(files.get(bestLst), "ISO-8859-1"), sheets, report); }
        catch (java.io.UnsupportedEncodingException x) { return new HashMap<Integer, Img>(); }
    }

    static byte[] pack(Map<Integer, Img> m) throws java.io.IOException {
        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
        java.io.DataOutputStream o = new java.io.DataOutputStream(new java.util.zip.GZIPOutputStream(bo));
        o.writeInt(m.size());
        for (Img i : m.values()) {
            o.writeInt(i.id); o.writeInt(i.w); o.writeInt(i.h); o.writeInt(i.ox); o.writeInt(i.oy); o.writeUTF(i.name);
            for (int p : i.px) o.writeInt(p);
        }
        o.close();
        return bo.toByteArray();
    }

    static Map<Integer, Img> unpack(byte[] b) throws java.io.IOException {
        Map<Integer, Img> m = new HashMap<Integer, Img>();
        java.io.DataInputStream in = new java.io.DataInputStream(new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(b)));
        int n = in.readInt();
        for (int k = 0; k < n; k++) {
            Img i = new Img(); i.id = in.readInt(); i.w = in.readInt(); i.h = in.readInt(); i.ox = in.readInt(); i.oy = in.readInt(); i.name = in.readUTF();
            if (i.w <= 0 || i.h <= 0 || i.w > 1024 || i.h > 1024) throw new java.io.IOException("datos dañados");
            i.px = new int[i.w * i.h];
            for (int j = 0; j < i.px.length; j++) i.px[j] = in.readInt();
            m.put(i.id, i);
        }
        return m;
    }
}
