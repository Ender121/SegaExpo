package io.github.ender121.smpsplayer;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** Importación y exportación de MIDI estándar (SMF formato 0/1) hacia/desde la canción del compositor. */
final class MidiIO {
    private MidiIO() {}

    static final int PPQ = 96;                       // 1 paso (1/16) = 24 ticks

    /** Tecla GM de cada fila de batería (por ID de muestra DAC). */
    private static int gmKey(int id) {
        switch (id) {
            case 0x81: return 36;  case 0x82: return 38;  case 0x83: return 50;  case 0x84: return 47;
            case 0x85: return 45;  case 0x86: return 41;  case 0x87: return 54;  case 0x88: return 42;
            case 0x89: return 46;  case 0x8A: return 39;  default: return 49;
        }
    }

    /** Tecla GM → ID de muestra DAC (o -1). */
    private static int drumFromGm(int k) {
        switch (k) {
            case 35: case 36: return 0x81;
            case 37: case 38: case 40: return 0x82;
            case 39: return 0x8A;
            case 42: case 44: return 0x88;
            case 46: return 0x89;
            case 50: return 0x83;
            case 47: case 48: return 0x84;
            case 45: return 0x85;
            case 41: case 43: return 0x86;
            case 53: case 54: case 56: case 60: case 61: return 0x87;
            case 49: case 51: case 52: case 55: case 57: case 59: return 0x8B;
            default: return -1;
        }
    }

    /* ---------------- exportar ---------------- */

    private static int midiChannel(int ch) {
        if (ch == SmpsSong.DRUM) return 9;
        if (ch == SmpsSong.NOISE) return 10;
        return ch < 5 ? ch : ch == SmpsSong.FM6 ? 8 : ch - 5 + 5;
    }

    private static final class Ev { int t, order; byte[] b; }

    private static void vlq(ByteArrayOutputStream o, int v) {
        int[] s = new int[5]; int n = 0;
        s[n++] = v & 0x7F;
        while ((v >>= 7) > 0) s[n++] = (v & 0x7F) | 0x80;
        while (n > 0) o.write(s[--n]);
    }

    private static void be32(ByteArrayOutputStream o, int v) { o.write(v >>> 24); o.write(v >>> 16); o.write(v >>> 8); o.write(v); }
    private static void be16(ByteArrayOutputStream o, int v) { o.write(v >>> 8); o.write(v); }

    private static void chunk(ByteArrayOutputStream out, ByteArrayOutputStream body) {
        out.write('M'); out.write('T'); out.write('r'); out.write('k');
        be32(out, body.size());
        byte[] b = body.toByteArray();
        out.write(b, 0, b.length);
    }

    private static void meta(ByteArrayOutputStream o, int dt, int type, byte[] data) {
        vlq(o, dt); o.write(0xFF); o.write(type); vlq(o, data.length); o.write(data, 0, data.length);
    }

    /** SMF formato 1: pista 0 con tempo y compás, y una pista por canal con notas (con el nombre del canal). */
    static byte[] export(SmpsSong s) {
        int stepT = PPQ / 4;
        List<Integer> used = new ArrayList<Integer>();
        for (int c = 0; c < SmpsSong.CH; c++) if (!s.notes[c].isEmpty()) used.add(c);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write('M'); out.write('T'); out.write('h'); out.write('d');
        be32(out, 6); be16(out, 1); be16(out, used.size() + 1); be16(out, PPQ);

        ByteArrayOutputStream t0 = new ByteArrayOutputStream();
        try {
            meta(t0, 0, 0x03, "EndMD TH".getBytes("US-ASCII"));
            int us = (int) Math.round(60000000.0 / Math.max(1, s.bpm));
            meta(t0, 0, 0x51, new byte[] {(byte) (us >> 16), (byte) (us >> 8), (byte) us});
            meta(t0, 0, 0x58, new byte[] {4, 2, 24, 8});
            meta(t0, s.steps * stepT, 0x2F, new byte[0]);
        } catch (java.io.UnsupportedEncodingException e) { throw new IllegalStateException(e); }
        chunk(out, t0);

        for (int c : used) {
            List<Ev> evs = new ArrayList<Ev>();
            int mc = midiChannel(c);
            for (SmpsSong.Note n : s.notes[c]) {
                int key;
                if (c == SmpsSong.DRUM) key = gmKey(SmpsSong.drumId(n.pitch));
                else if (c == SmpsSong.NOISE) key = 60 + n.pitch;
                else key = n.pitch;
                key = Math.max(0, Math.min(127, key));
                int len = c == SmpsSong.DRUM ? Math.min(n.len, 1) : n.len;
                Ev on = new Ev(); on.t = n.step * stepT; on.order = 1; on.b = new byte[] {(byte) (0x90 | mc), (byte) key, 100};
                Ev off = new Ev(); off.t = (n.step + len) * stepT; off.order = 0; off.b = new byte[] {(byte) (0x80 | mc), (byte) key, 0};
                evs.add(on); evs.add(off);
            }
            Collections.sort(evs, new Comparator<Ev>() { public int compare(Ev a, Ev b) { return a.t != b.t ? a.t - b.t : a.order - b.order; } });
            ByteArrayOutputStream tr = new ByteArrayOutputStream();
            try { meta(tr, 0, 0x03, SmpsSong.NAMES[c].replace("í", "i").getBytes("US-ASCII")); } catch (java.io.UnsupportedEncodingException e) { throw new IllegalStateException(e); }
            if (c != SmpsSong.DRUM) { vlq(tr, 0); tr.write(0xC0 | mc); tr.write(SmpsSong.isFm(c) ? 80 : 81); }
            int last = 0;
            for (Ev e : evs) { vlq(tr, e.t - last); last = e.t; tr.write(e.b, 0, e.b.length); }
            meta(tr, Math.max(0, s.steps * stepT - last), 0x2F, new byte[0]);
            chunk(out, tr);
        }
        return out.toByteArray();
    }

    /* ---------------- importar ---------------- */

    private static final class Raw { int start, end, key; }

    private static final class Group {
        String name = "";
        boolean drum;
        List<Raw> notes = new ArrayList<Raw>();
    }

    private static int u16(byte[] d, int o) { return ((d[o] & 255) << 8) | (d[o + 1] & 255); }
    private static int u32(byte[] d, int o) { return (u16(d, o) << 16) | u16(d, o + 2); }

    /**
     * Carga un MIDI en la canción (que debe estar vacía). Devuelve un informe, o null si no es un MIDI válido.
     * Los nombres de pista iguales a los de los canales (FM1…, Batería, Ruido) se respetan; el resto se reparte por número de notas.
     */
    static String importMidi(SmpsSong s, byte[] d) {
        if (d.length < 14 || d[0] != 'M' || d[1] != 'T' || d[2] != 'h' || d[3] != 'd') return null;
        int hl = u32(d, 4), ntr = u16(d, 10), div = u16(d, 12);
        if (div == 0 || (div & 0x8000) != 0) return null;                 // SMPTE no soportado
        int pos = 8 + hl;
        List<Group> groups = new ArrayList<Group>();
        int tempoUs = -1, tempoChanges = 0, timeSigNon44 = 0;
        for (int tk = 0; tk < ntr && pos + 8 <= d.length; tk++) {
            if (d[pos] != 'M' || d[pos + 1] != 'T' || d[pos + 2] != 'r' || d[pos + 3] != 'k') break;
            int len = u32(d, pos + 4), p = pos + 8, end = Math.min(d.length, p + len);
            pos = p + len;
            String trackName = "";
            Group[] byCh = new Group[16];
            long[][] open = new long[16][128];
            for (long[] r : open) java.util.Arrays.fill(r, -1);
            int t = 0, status = 0;
            while (p < end) {
                int v = 0, b;
                do { if (p >= end) break; b = d[p++] & 255; v = (v << 7) | (b & 0x7F); } while ((b & 0x80) != 0);
                t += v;
                if (p >= end) break;
                int st = d[p] & 255;
                if (st >= 0x80) { p++; if (st < 0xF0) status = st; } else st = status;
                if (st == 0xFF) {
                    if (p >= end) break;
                    int type = d[p++] & 255;
                    int ml = 0;
                    do { if (p >= end) break; b = d[p++] & 255; ml = (ml << 7) | (b & 0x7F); } while ((b & 0x80) != 0);
                    if (p + ml > end) break;
                    if (type == 0x03) trackName = new String(d, p, ml, java.nio.charset.Charset.forName("UTF-8")).trim();
                    else if (type == 0x51 && ml == 3) {
                        int us = ((d[p] & 255) << 16) | ((d[p + 1] & 255) << 8) | (d[p + 2] & 255);
                        if (tempoUs < 0) tempoUs = us; else if (Math.abs(us - tempoUs) > 1000) tempoChanges++;
                    } else if (type == 0x58 && ml >= 2 && !((d[p] & 255) == 4 && (d[p + 1] & 255) == 2)) timeSigNon44++;
                    p += ml;
                } else if (st == 0xF0 || st == 0xF7) {
                    int ml = 0;
                    do { if (p >= end) break; b = d[p++] & 255; ml = (ml << 7) | (b & 0x7F); } while ((b & 0x80) != 0);
                    p += ml;
                } else {
                    int kind = st & 0xF0, ch = st & 15;
                    int need = (kind == 0xC0 || kind == 0xD0) ? 1 : 2;
                    if (p + need > end) break;
                    int a = d[p] & 255, c2 = need == 2 ? d[p + 1] & 255 : 0;
                    p += need;
                    boolean on = kind == 0x90 && c2 > 0, off = kind == 0x80 || (kind == 0x90 && c2 == 0);
                    if (on || off) {
                        if (byCh[ch] == null) { byCh[ch] = new Group(); byCh[ch].drum = ch == 9; byCh[ch].name = trackName; groups.add(byCh[ch]); }
                        if (on) { if (open[ch][a] >= 0) closeNote(byCh[ch], open[ch][a], t, a); open[ch][a] = t; }
                        else if (open[ch][a] >= 0) { closeNote(byCh[ch], open[ch][a], t, a); open[ch][a] = -1; }
                    }
                }
            }
            for (int ch = 0; ch < 16; ch++) for (int k = 0; k < 128; k++) if (open[ch][k] >= 0 && byCh[ch] != null) closeNote(byCh[ch], open[ch][k], t, k);
            for (Group g : groups) if (g.name.isEmpty()) g.name = trackName;
        }
        List<Group> gl = new ArrayList<Group>();
        for (Group g : groups) if (!g.notes.isEmpty()) gl.add(g);
        if (gl.isEmpty()) return "El MIDI no tiene notas.\n";

        s.clear();
        if (tempoUs > 0) s.bpm = Math.max(30, Math.min(400, (int) Math.round(60000000.0 / tempoUs)));
        double stepT = div / 4.0;
        StringBuilder rep = new StringBuilder("MIDI importado: ").append(gl.size()).append(" pistas/canales con notas; BPM ").append(s.bpm).append(".\n");

        // 1) por nombre; 2) batería (canal 10); 3) melódicos por número de notas
        boolean[] taken = new boolean[SmpsSong.CH];
        List<Group> rest = new ArrayList<Group>();
        int[] target = new int[gl.size()];
        java.util.Arrays.fill(target, -1);
        for (int i = 0; i < gl.size(); i++) {
            Group g = gl.get(i);
            String gn = norm(g.name);
            for (int c = 0; c < SmpsSong.CH; c++)
                if (!taken[c] && norm(SmpsSong.NAMES[c]).equals(gn)) { target[i] = c; taken[c] = true; break; }
        }
        for (int i = 0; i < gl.size(); i++) if (target[i] < 0 && gl.get(i).drum) { target[i] = SmpsSong.DRUM; taken[SmpsSong.DRUM] = true; }
        List<Integer> mel = new ArrayList<Integer>();
        for (int i = 0; i < gl.size(); i++) if (target[i] < 0) mel.add(i);
        final List<Group> fgl = gl;
        Collections.sort(mel, new Comparator<Integer>() { public int compare(Integer a, Integer b) { return fgl.get(b).notes.size() - fgl.get(a).notes.size(); } });
        int[] order = {0, 1, 2, 3, 4, 5, 6, 7, SmpsSong.FM6};
        int oi = 0, skipped = 0;
        for (int i : mel) {
            while (oi < order.length && (taken[order[oi]] || (order[oi] == SmpsSong.FM6 && taken[SmpsSong.DRUM]))) oi++;
            if (oi >= order.length) { skipped++; rep.append("Sin canal libre para «").append(gl.get(i).name.isEmpty() ? "pista" : gl.get(i).name).append("» (").append(gl.get(i).notes.size()).append(" notas): omitida.\n"); continue; }
            target[i] = order[oi]; taken[order[oi]] = true;
        }

        int monoLost = 0, truncated = 0, folded = 0, unknownDrums = 0, maxSteps = SmpsSong.MAX_STEPS;
        int lastStep = 0;
        for (int i = 0; i < gl.size(); i++) {
            int c = target[i];
            if (c < 0) continue;
            Group g = gl.get(i);
            int shift = 0;
            if (c != SmpsSong.DRUM && c != SmpsSong.NOISE) {
                int[] ks = new int[g.notes.size()];
                for (int k = 0; k < ks.length; k++) ks[k] = g.notes.get(k).key;
                java.util.Arrays.sort(ks);
                int med = ks[ks.length / 2], lo = s.minPitch(c), hi = s.maxPitch(c);
                while (med + shift < lo) shift += 12;
                while (med + shift > hi) shift -= 12;
            }
            if (c == SmpsSong.DRUM) {            // la batería es monofónica: si coinciden, ganan bombo y caja (se colocan los últimos)
                Collections.sort(g.notes, new Comparator<Raw>() {
                    public int compare(Raw a, Raw b) { return drumPrio(a.key) - drumPrio(b.key); }
                });
            }
            for (Raw r : g.notes) {
                int st = (int) Math.round(r.start / stepT), en = (int) Math.round(r.end / stepT);
                if (en <= st) en = st + 1;
                if (st >= maxSteps) { truncated++; continue; }
                if (en > maxSteps) { en = maxSteps; truncated++; }
                int p;
                if (c == SmpsSong.DRUM) {
                    int id = drumFromGm(r.key);
                    p = id < 0 ? -1 : SmpsSong.drumPitch(id);
                    if (p < 0) { unknownDrums++; continue; }
                } else if (c == SmpsSong.NOISE) {
                    p = Math.max(0, Math.min(SmpsSong.NOISE_MODES.length - 1, r.key - 60));
                } else {
                    p = r.key + shift;
                    int lo = s.minPitch(c), hi = s.maxPitch(c);
                    while (p < lo) { p += 12; folded++; }
                    while (p > hi) { p -= 12; folded++; }
                }
                int before = s.notes[c].size();
                s.put(c, st, en - st, p);
                if (!SmpsSong.poly(c) && s.notes[c].size() <= before) monoLost++;
                lastStep = Math.max(lastStep, en);
            }
            rep.append(SmpsSong.NAMES[c]).append(" ← ").append(g.drum ? "batería" : g.name.isEmpty() ? "pista" : g.name).append(" (").append(g.notes.size()).append(" notas");
            if (shift != 0) rep.append(", ").append(shift > 0 ? "+" : "").append(shift / 12).append(" oct.");
            rep.append(")\n");
        }
        s.steps = 16;
        while (s.steps < lastStep && s.steps < maxSteps) s.steps *= 2;
        rep.append("Longitud: ").append(s.steps).append(" pasos (1/16).\n");
        if (truncated > 0) rep.append("Se cortaron ").append(truncated).append(" notas que pasaban de ").append(maxSteps).append(" pasos.\n");
        if (folded > 0) rep.append(folded).append(" notas fuera del rango del canal se subieron/bajaron de octava.\n");
        if (unknownDrums > 0) rep.append(unknownDrums).append(" golpes de batería sin equivalente (omitidos).\n");
        if (monoLost > 0) rep.append(monoLost).append(" golpes de batería/ruido coincidían con otro en el mismo instante (el DAC solo suena uno a la vez): se perdieron.\n");
        if (tempoChanges > 0) rep.append("Hay cambios de tempo: se usó solo el primero.\n");
        if (timeSigNon44 > 0) rep.append("Compás distinto de 4/4: la rejilla sigue siendo de semicorcheas.\n");
        rep.append("Las notas se cuantizan a la rejilla de 1/16; las simultáneas se reparten en canales libres al reproducir.\n");
        return rep.toString();
    }

    private static int drumPrio(int key) { int id = drumFromGm(key); return id == 0x81 || id == 0x82 ? 2 : id == 0x88 || id == 0x89 || id == 0x8B ? 0 : 1; }

    private static String norm(String n) { return n.toLowerCase(Locale.US).replace('á', 'a').replace('í', 'i').trim(); }

    private static void closeNote(Group g, long start, int end, int key) {
        Raw r = new Raw(); r.start = (int) start; r.end = end; r.key = key; g.notes.add(r);
    }
}
