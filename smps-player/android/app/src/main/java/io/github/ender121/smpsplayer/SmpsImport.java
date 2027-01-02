package io.github.ender121.smpsplayer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Importa canciones SMPS (.bin de 68k y .asm estilo smps2asm) al modelo del compositor. Solo lo que cabe en la rejilla de pasos. */
final class SmpsImport {
    private SmpsImport() {}

    private static final class Ev { int start, dur, midi; Ev(int s, int d, int m) { start = s; dur = d; midi = m; } }

    /** Resultado de leer una pista: eventos en ticks, instrumento, envolvente, si hay bucle. */
    private static final class Trk {
        final List<Ev> ev = new ArrayList<Ev>();
        int voice = -1, env = -1, vol = 0, ticks;
        boolean loop, tie;
        int nmode;
        int lastPitch = -1;

        void add(int dur, int midi) {
            if (dur <= 0) { return; }
            if (midi < 0 && !ev.isEmpty() && ev.get(ev.size() - 1).midi < 0) {            // silencios seguidos (p. ej. partidos en 127 + resto): se unen
                ev.get(ev.size() - 1).dur += dur;
            } else if (tie && midi >= 0 && !ev.isEmpty() && ev.get(ev.size() - 1).midi == midi) {   // ligadura: se alarga la nota anterior
                ev.get(ev.size() - 1).dur += dur;
            } else ev.add(new Ev(ticks, dur, midi));
            ticks += dur;
            tie = false;
        }
    }

    /** ID de muestra DAC a partir de un número ($81..$8F) o del nombre de la tabla de drivers (dKick, dSnare…). */
    private static int drumId(String x) {
        Integer n = numTok(x);
        if (n != null) return n >= 0x81 && n <= 0x9F ? n : -1;
        String l = x.toLowerCase(Locale.US);
        if (!l.startsWith("d")) return -1;
        if (l.contains("kick")) return 0x81;
        if (l.contains("snare")) return 0x82;
        if (l.contains("clap")) return 0x8A;
        if (l.contains("hitom") || l.contains("hightom")) return 0x83;
        if (l.contains("midtom")) return 0x84;
        if (l.contains("lowtom") || l.contains("floor")) return 0x85;
        if (l.contains("timp")) return 0x87;
        return -1;
    }

    private static int gcd(int a, int b) { return b == 0 ? a : gcd(b, a % b); }

    /** Vuelca las pistas al modelo: elige el paso como el máximo común divisor de las duraciones y deduce el BPM. */
    private static String fill(SmpsSong s, Trk[] t, double framesPerTick, int voiceBase, int nVoices) {
        int g = 0, maxTicks = 0;
        for (Trk k : t) {
            if (k == null) continue;
            maxTicks = Math.max(maxTicks, k.ticks);
            for (Ev e : k.ev) { g = gcd(g, e.dur); g = gcd(g, e.start); }
        }
        if (g <= 0) g = 1;
        while (3600.0 / (4.0 * g * framesPerTick) > 400) g++;    // el BPM del compositor llega a 400: una rejilla más gruesa mantiene el tempo real
        int steps = (maxTicks + g - 1) / g;
        while (steps > SmpsSong.MAX_STEPS) { g++; steps = (maxTicks + g - 1) / g; }   // demasiado largo: se cuantiza con un paso mayor
        int sz = 16;
        while (sz < steps && sz < SmpsSong.MAX_STEPS) sz *= 2;
        s.steps = sz;
        double f = g * framesPerTick;
        s.bpm = (int) Math.max(30, Math.min(400, Math.round(3600.0 / (4.0 * f))));
        int dropped = 0, shifted = 0, notes = 0, unknownDrums = 0, collided = 0, trimmed = 0;
        for (int c = 0; c < SmpsSong.CH; c++) {
            s.notes[c].clear();
            Trk k = t[c];
            if (k == null) continue;
            if (SmpsSong.isFm(c) && k.voice >= 0) s.voice[c] = nVoices > 0 ? Math.min(voiceBase + k.voice, s.voices.size() - 1) : Math.min(k.voice, s.voices.size() - 1);
            if (SmpsSong.isPsg(c) && k.env >= 1 && k.env <= 9) s.env[s.envIdx(c)] = k.env;
            s.vol[c] = k.vol;
            SmpsSong.Note prev = null;
            for (Ev e : k.ev) {
                if (e.midi < 0) continue;
                int st = Math.round(e.start / (float) g), ln = Math.max(1, Math.round(e.dur / (float) g));
                if (st >= sz) { dropped++; continue; }
                int p = e.midi, lo = s.minPitch(c), hi = s.maxPitch(c);
                if (c == SmpsSong.DRUM) { p = SmpsSong.drumPitch(e.midi); if (p < 0) { unknownDrums++; continue; } }
                else if (c != SmpsSong.NOISE) {
                    while (p < lo) { p += 12; shifted++; }
                    while (p > hi) { p -= 12; shifted++; }
                }
                // las pistas SMPS son monofónicas: con una rejilla más gruesa las notas cortas se solaparían, así que se recorta la anterior
                if (prev != null && SmpsSong.poly(c) && prev.step + prev.len > st) {
                    prev.len = st - prev.step;
                    if (prev.len <= 0) { s.notes[c].remove(prev); collided++; notes--; } else trimmed++;
                }
                s.put(c, st, Math.min(ln, sz - st), p);
                prev = s.notes[c].isEmpty() ? null : s.notes[c].get(s.notes[c].size() - 1);
                notes++;
            }
            if (k.loop) s.loop = true;
        }
        StringBuilder r = new StringBuilder();
        r.append("Notas importadas: ").append(notes).append("\n");
        r.append("Paso = ").append(g).append(" tick(s); ").append(sz).append(" pasos; tempo ≈ ").append(s.bpm).append(" BPM\n");
        if (shifted > 0) r.append("Notas movidas de octava para entrar en el registro del canal: ").append(shifted).append("\n");
        if (unknownDrums > 0) r.append("Golpes de batería con una muestra que el compositor no tiene (omitidos): ").append(unknownDrums).append("\n");
        if (collided > 0) r.append("Notas que caían en el mismo paso que otra (se quedó la última; usa más pasos para evitarlo): ").append(collided).append("\n");
        if (dropped > 0) r.append("Notas fuera de la rejilla (omitidas): ").append(dropped).append("\n");
        return r.toString();
    }

    /* ---------------- .bin SMPS 68k ---------------- */

    private static final int[] ARGS68K = {1, 1, 1, 0, 1, 1, 1, 0, 1, 1, 1, 1, 1, -1, -1, 1, 4, 0, 0, 1, 0, 1, 2, 4, 2, 0, -1, -1, -1, -1, -1, -1};

    private static int u16(byte[] d, int a) { return ((d[a] & 255) << 8) | (d[a + 1] & 255); }
    private static int s16(int v) { return (v & 0x8000) != 0 ? v - 65536 : v; }
    private static int s8(int v) { return (byte) v; }

    /** Lee un SMPS 68k. Devuelve el informe o null si no tiene la forma de una canción. */
    static String loadBin(SmpsSong s, byte[] d) {
        if (d.length < 16) return null;
        int vptr = u16(d, 0), nfm = d[2] & 255, npsg = d[3] & 255, div = d[4] & 255, tempo = d[5] & 255;
        if (nfm < 1 || nfm > 7 || npsg > 4 || div < 1) return null;
        int hdrEnd = 6 + 4 + (nfm - 1) * 4 + npsg * 6;
        if (hdrEnd > d.length) return null;
        Trk[] t = new Trk[SmpsSong.CH];
        int dacp = u16(d, 6);
        if (dacp < d.length && (d[dacp] & 255) != 0xF2) t[SmpsSong.DRUM] = track(d, dacp, 0, 0, 3, 0);
        int o = 6 + 4;
        for (int i = 0; i < nfm - 1 && i < 6; i++, o += 4) {
            int p = u16(d, o);
            if (p >= d.length) return null;
            t[i < 5 ? i : SmpsSong.FM6] = track(d, p, s8(d[o + 2]), s8(d[o + 3]), 0, 12);
        }
        for (int i = 0; i < npsg && i < 4; i++, o += 6) {
            int p = u16(d, o);
            if (p >= d.length) return null;
            int c = i < 3 ? 5 + i : SmpsSong.NOISE;
            t[c] = track(d, p, s8(d[o + 2]), d[o + 3] & 15, i < 3 ? 1 : 2, 48);
            t[c].env = d[o + 5] & 255;
        }
        // instrumentos (25 bytes cada uno, hasta el final del archivo)
        int before = s.voices.size(), nv = 0;
        if (vptr > 0 && vptr < d.length) {
            nv = Math.min(64, (d.length - vptr) / 25);
            for (int i = 0; i < nv; i++) {
                SmpsSong.Voice v = new SmpsSong.Voice("Voz " + String.format(Locale.US, "%02X", i));
                System.arraycopy(d, vptr + i * 25, v.b, 0, 25);
                s.voices.add(v);
            }
        }
        double fpt = div * (tempo >= 1 ? (tempo + 1.0) / tempo : 2.0);
        String rep = fill(s, t, fpt, before, nv);
        return "Formato: SMPS 68k (" + (nfm - 1) + " FM, " + npsg + " PSG)\nInstrumentos importados: " + nv + "\n" + rep
                + (t[SmpsSong.DRUM] != null ? "DAC importado como batería.\n" : "");
    }

    private static Trk track(byte[] d, int start, int key, int vol, int kind, int base) {
        Trk k = new Trk();
        k.vol = kind >= 1 ? vol : Math.max(0, Math.min(127, vol));
        int nmode = 0;
        int pos = start, dur = 0, steps = 0, ret = -1;
        Map<Integer, Integer> loops = new HashMap<Integer, Integer>();
        int[] stack = new int[8];
        int sp = 0;
        while (pos >= 0 && pos < d.length && steps++ < 200000 && k.ticks < 20000) {
            int b = d[pos++] & 255;
            if (b >= 0xE0) {
                int n = ARGS68K[b - 0xE0];
                if (n < 0 || pos + n > d.length) break;
                int a = pos;
                pos += n;
                if (b == 0xEF && k.voice < 0) k.voice = d[a] & 255;
                else if (b == 0xF5 && k.env < 0) k.env = d[a] & 255;
                else if (b == 0xF3) nmode = d[a] & 255;
                else if (b == 0xE7) k.tie = true;
                else if (b == 0xF2 || b == 0xE3 && sp == 0) break;
                else if (b == 0xE3) pos = stack[--sp];
                else if (b == 0xF6) {
                    int tgt = a + 1 + s16(u16(d, a));
                    if (tgt <= start + 0) k.loop = true;
                    else k.loop = true;                    // salto atrás: bucle (el punto de bucle se lleva al inicio)
                    break;
                } else if (b == 0xF7) {
                    int idx = d[a] & 255, cnt = d[a + 1] & 255;
                    Integer c = loops.get(idx);
                    int cc = (c == null || c == 0) ? cnt : c;
                    cc--;
                    loops.put(idx, cc);
                    if (cc != 0) pos = a + 3 + s16(u16(d, a + 2));
                } else if (b == 0xF8) {
                    if (sp < 8) stack[sp++] = pos;
                    pos = a + 1 + s16(u16(d, a));
                }
                continue;
            }
            if (b < 0x80) { dur = b; continue; }          // duración suelta
            // nota o silencio; si le sigue un byte < 0x80 es su duración
            if (pos < d.length && (d[pos] & 255) < 0x80) dur = d[pos++] & 255;
            if (b == 0x80) k.add(dur, -1);
            else k.add(dur, kind == 3 ? b : kind == 2 ? SmpsSong.noisePitch(nmode) : base + (b - 0x81) + key);
        }
        return k;
    }

    /* ---------------- .asm estilo smps2asm ---------------- */

    private static final class Line { String label, op, args; }

    private static final Pattern NOTE = Pattern.compile("^n([A-G])(s|b)?(\\d)$");
    private static final int[] SEMI = {9, 11, 0, 2, 4, 5, 7};   // A B C D E F G

    private static int noteIndex(String tok) {
        Matcher m = NOTE.matcher(tok);
        if (!m.matches()) return -1;
        int sm = SEMI[m.group(1).charAt(0) - 'A'];
        if ("s".equals(m.group(2))) sm++; else if ("b".equals(m.group(2))) sm--;
        return sm + 12 * Integer.parseInt(m.group(3));
    }

    private static Integer numTok(String s) {
        s = s.trim();
        try {
            if (s.startsWith("$")) return Integer.parseInt(s.substring(1), 16);
            if (s.startsWith("%")) return Integer.parseInt(s.substring(1), 2);
            if (s.endsWith("h") || s.endsWith("H")) return Integer.parseInt(s.substring(0, s.length() - 1), 16);
            if (s.matches("-?\\d+")) return Integer.parseInt(s);
        } catch (NumberFormatException e) { return null; }
        return null;
    }

    /** Lee una canción .asm (cabecera smpsHeader*, canales con dc.b / smpsSetvoice / smpsCall / smpsLoop…). */
    static String loadAsm(SmpsSong s, String text, String name) {
        List<Line> prog = new ArrayList<Line>();
        Map<String, Integer> labels = new HashMap<String, Integer>();
        for (String raw : text.split("\\r\\n|\\r|\\n")) {
            int sc = raw.indexOf(';');
            String l = sc >= 0 ? raw.substring(0, sc) : raw;
            if (l.trim().isEmpty()) continue;
            Line ln = new Line();
            String rest = l.trim();
            if (!Character.isWhitespace(l.charAt(0))) {                    // etiqueta en la primera columna
                int e = 0;
                while (e < rest.length() && !Character.isWhitespace(rest.charAt(e))) e++;
                String lab = rest.substring(0, e);
                if (lab.endsWith(":")) lab = lab.substring(0, lab.length() - 1);
                ln.label = lab;
                labels.put(lab, prog.size());
                rest = rest.substring(e).trim();
            }
            if (rest.isEmpty()) { ln.op = ""; ln.args = ""; }
            else {
                String[] p = rest.split("\\s+", 2);
                ln.op = p[0].toLowerCase(Locale.US);
                ln.args = p.length > 1 ? p[1].trim() : "";
            }
            prog.add(ln);
        }
        int ver = 3, div = 1, mod = 0;
        String[] chLabel = new String[SmpsSong.CH];
        int nfmSeen = 0, npsgSeen = 0, fmIdx = 0;
        boolean haveHeader = false;
        for (Line ln : prog) {
            String[] a = ln.args.split(",");
            if (ln.op.equals("smpsheaderstartsong")) { Integer v = numTok(a[0]); if (v != null) ver = v; haveHeader = true; }
            else if (ln.op.equals("smpsheadertempo") && a.length >= 2) { Integer x = numTok(a[0]), y = numTok(a[1]); if (x != null) div = x; if (y != null) mod = y; }
            else if (ln.op.equals("smpsheaderdac")) { chLabel[SmpsSong.DRUM] = a[0].trim(); }
            else if (ln.op.equals("smpsheaderfm")) { if (fmIdx < 6) chLabel[fmIdx < 5 ? fmIdx : SmpsSong.FM6] = a[0].trim(); fmIdx++; nfmSeen++; }
            else if (ln.op.equals("smpsheaderpsg")) { if (npsgSeen < 4) chLabel[npsgSeen < 3 ? 5 + npsgSeen : SmpsSong.NOISE] = a[0].trim(); npsgSeen++; }
        }
        if (!haveHeader || (nfmSeen + npsgSeen) == 0) return null;
        // instrumentos del propio archivo (sin eliminar repetidos, para que los índices cuadren)
        int before = s.voices.size();
        s.dedupe = false;
        String vrep;
        try { vrep = s.loadDriverAsm(text, name); } finally { s.dedupe = true; }
        int nv = s.voices.size() - before;

        Trk[] t = new Trk[SmpsSong.CH];
        List<String> ignored = new ArrayList<String>();
        for (int c = 0; c < SmpsSong.CH; c++) {
            if (chLabel[c] == null || !labels.containsKey(chLabel[c])) continue;
            t[c] = runAsm(prog, labels, chLabel, c, ver, ignored);
        }
        double fpt;
        if (ver >= 3) fpt = 256.0 / Math.max(1, 256 - mod);
        else if (ver == 2) fpt = 256.0 / Math.max(1, mod);
        else fpt = mod >= 1 ? (mod + 1.0) / mod : 2.0;
        fpt *= Math.max(1, div);
        String rep = fill(s, t, fpt, before, nv);
        StringBuilder r = new StringBuilder("Formato: .asm smps2asm (dialecto S").append(ver >= 3 ? "3/S&K" : String.valueOf(ver)).append(")\n");
        r.append("Instrumentos importados: ").append(nv).append("\n").append(rep);
        if (!ignored.isEmpty()) r.append("Ignorado (sin equivalente en el compositor): ").append(join(ignored)).append("\n");
        if (t[SmpsSong.DRUM] != null) r.append("DAC importado como batería.\n");
        return r.toString();
    }

    private static String join(List<String> l) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < l.size() && i < 12; i++) { if (i > 0) b.append(", "); b.append(l.get(i)); }
        if (l.size() > 12) b.append("…");
        return b.toString();
    }

    private static Trk runAsm(List<Line> prog, Map<String, Integer> labels, String[] chLabel, int ch, int ver, List<String> ignored) {
        Trk k = new Trk();
        String mine = chLabel[ch];
        int pc = labels.get(mine), dur = 0, guard = 0;
        int[] stack = new int[8];
        int sp = 0;
        Map<Integer, Integer> loops = new HashMap<Integer, Integer>();
        boolean first = true;
        while (pc >= 0 && pc < prog.size() && guard++ < 200000 && k.ticks < 20000) {
            Line ln = prog.get(pc);
            if (!first && ln.label != null) {
                boolean other = false;
                for (int i = 0; i < chLabel.length; i++) if (i != ch && ln.label.equals(chLabel[i])) other = true;
                if (other) break;                                   // se acabó esta pista: empieza la siguiente
            }
            first = false;
            String op = ln.op;
            pc++;
            if (op.isEmpty()) continue;
            if (op.equals("dc.b")) {
                String[] tok = ln.args.split(",");
                for (int i = 0; i < tok.length; i++) {
                    String x = tok[i].trim();
                    if (x.equalsIgnoreCase("nRst")) {
                        Integer n = i + 1 < tok.length ? numTok(tok[i + 1]) : null;
                        if (n != null) { dur = n; i++; }
                        k.add(dur, -1);
                        continue;
                    }
                    if (ch == SmpsSong.DRUM) {
                        int id = drumId(x);
                        if (id >= 0) {
                            Integer n = i + 1 < tok.length ? numTok(tok[i + 1]) : null;
                            if (n != null) { dur = n; i++; }
                            k.add(dur, id);
                            continue;
                        }
                    }
                    int idx = noteIndex(x);
                    if (idx >= 0) {
                        Integer n = i + 1 < tok.length ? numTok(tok[i + 1]) : null;
                        if (n != null) { dur = n; i++; }
                        int midi = ch == SmpsSong.NOISE ? SmpsSong.noisePitch(k.nmode) : SmpsSong.isFm(ch) ? 12 + idx : idx + (ver >= 3 ? 36 : 48);   // inverso de SmpsSong.asmPitch
                        k.add(dur, midi);
                        continue;
                    }
                    Integer n = numTok(x);
                    if (n != null) dur = n;                         // duración suelta (se aplica a las notas siguientes)
                }
            } else if (op.equals("smpssetvoice")) {
                Integer v = numTok(ln.args.split(",")[0]);
                if (v != null && k.voice < 0) k.voice = v;
            } else if (op.equals("smpspsgvoice")) {
                String a = ln.args.trim();
                Matcher m = Pattern.compile("([0-9A-Fa-f]{2})$").matcher(a);
                if (m.find() && k.env < 0) k.env = Integer.parseInt(m.group(1), 16);
            } else if (op.equals("smpspsgform")) {
                Integer v = numTok(ln.args.split(",")[0]);
                if (v != null) k.nmode = v;
            } else if (op.equals("smpsnoattack")) {
                k.tie = true;
            } else if (op.equals("smpsstop") || op.equals("smpsstopspecial")) {
                break;
            } else if (op.equals("smpsjump")) {
                k.loop = true;
                break;
            } else if (op.equals("smpscall")) {
                Integer tgt = labels.get(ln.args.trim());
                if (tgt != null && sp < 8) { stack[sp++] = pc; pc = tgt; first = true; }
            } else if (op.equals("smpsreturn")) {
                if (sp == 0) break;
                pc = stack[--sp];
            } else if (op.equals("smpsloop")) {
                String[] a = ln.args.split(",");
                if (a.length >= 3) {
                    Integer idx = numTok(a[0]), cnt = numTok(a[1]);
                    Integer tgt = labels.get(a[2].trim());
                    if (idx != null && cnt != null && tgt != null) {
                        Integer c = loops.get(idx);
                        int cc = (c == null || c == 0) ? cnt : c;
                        cc--;
                        loops.put(idx, cc);
                        if (cc > 0) { pc = tgt; first = true; }
                    }
                }
            } else if (op.startsWith("smps") && !op.startsWith("smpsheader") && !op.startsWith("smpsvc") && !ignored.contains(op)) {
                ignored.add(op);
            }
        }
        return k;
    }
}
