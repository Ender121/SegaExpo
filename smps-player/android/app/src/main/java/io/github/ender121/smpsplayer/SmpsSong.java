package io.github.ender121.smpsplayer;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Canción del compositor: 5 canales FM + 3 PSG en una rejilla de pasos (1/16). Genera SMPS 68k (.bin) y ASM estilo smps2asm. */
final class SmpsSong {
    static final int CH = 8;
    static final String[] NAMES = {"FM1", "FM2", "FM3", "FM4", "FM5", "PSG1", "PSG2", "PSG3"};

    static final class Note { int step, len, pitch; Note(int s, int l, int p) { step = s; len = l; pitch = p; } }

    /** Instrumento FM: 25 bytes en formato SMPS 68k (algoritmo/feedback + 6 grupos de 4 operadores en orden op1,op3,op2,op4). */
    static final class Voice {
        String name;
        byte[] b = new byte[25];
        Voice(String n) { name = n; }
    }

    final List<Note>[] notes;
    final List<Voice> voices = new ArrayList<Voice>();
    final int[] voice = new int[5];        // instrumento de cada canal FM
    final int[] vol = new int[CH];         // atenuación (FM 0..127, PSG 0..15)
    final int[] env = {1, 1, 1};           // envolvente PSG (1..9)
    int steps = 64, bpm = 120;
    boolean loop = true;
    int driverVer = 3;                     // dialecto del ASM exportado (1, 2 o 3), deducido del driver cargado
    String driverName = "";

    @SuppressWarnings("unchecked")
    SmpsSong() {
        notes = new List[CH];
        for (int i = 0; i < CH; i++) notes[i] = new ArrayList<Note>();
        addPresets();
    }

    /* ---------- instrumentos ---------- */

    /** Empaqueta un instrumento a partir de parámetros por operador (op1..op4). */
    static Voice makeVoice(String name, int alg, int fb, int[] dt, int[] cf, int[] rs, int[] ar, int[] am, int[] d1r,
                           int[] d2r, int[] dl, int[] rr, int[] tl) {
        Voice v = new Voice(name);
        v.b[0] = (byte) ((fb << 3) | alg);
        int[] ord = {0, 2, 1, 3};              // el orden en el binario es op1, op3, op2, op4
        for (int k = 0; k < 4; k++) {
            int o = ord[k];
            v.b[1 + k] = (byte) ((dt[o] << 4) | cf[o]);
            v.b[5 + k] = (byte) ((rs[o] << 6) | ar[o]);
            v.b[9 + k] = (byte) ((am[o] << 7) | d1r[o]);
            v.b[13 + k] = (byte) d2r[o];
            v.b[17 + k] = (byte) ((dl[o] << 4) | rr[o]);
            v.b[21 + k] = (byte) tl[o];
        }
        return v;
    }

    private static final int[] Z = {0, 0, 0, 0};

    private void addPresets() {
        voices.add(makeVoice("Seno", 7, 0, Z, new int[] {1, 1, 1, 1}, Z, new int[] {31, 31, 31, 31}, Z, Z, Z, Z,
                new int[] {10, 10, 10, 10}, new int[] {20, 127, 127, 127}));
        voices.add(makeVoice("Lead", 4, 6, Z, new int[] {1, 1, 1, 1}, Z, new int[] {31, 31, 31, 31}, Z,
                new int[] {8, 6, 8, 6}, Z, new int[] {2, 2, 2, 2}, new int[] {8, 8, 8, 8}, new int[] {32, 6, 32, 6}));
        voices.add(makeVoice("Bajo", 4, 5, Z, new int[] {1, 1, 1, 0}, Z, new int[] {31, 31, 31, 31}, Z,
                new int[] {12, 8, 12, 8}, new int[] {4, 2, 4, 2}, new int[] {4, 4, 4, 4}, new int[] {6, 6, 6, 6}, new int[] {24, 10, 32, 4}));
        voices.add(makeVoice("Campana", 4, 0, Z, new int[] {7, 1, 3, 1}, Z, new int[] {31, 31, 31, 31}, Z,
                new int[] {10, 6, 10, 6}, new int[] {5, 4, 5, 4}, new int[] {6, 6, 6, 6}, new int[] {6, 6, 6, 6}, new int[] {30, 12, 34, 8}));
        voices.add(makeVoice("Organo", 7, 2, Z, new int[] {1, 2, 4, 8}, Z, new int[] {31, 31, 31, 31}, Z, Z, Z, Z,
                new int[] {9, 9, 9, 9}, new int[] {30, 36, 42, 48}));
    }

    int minPitch(int ch) { return ch < 5 ? 24 : 48; }
    int maxPitch(int ch) { return ch < 5 ? 96 : 96; }

    /** Añade una nota (monofónica: recorta o borra lo que se solape). */
    void put(int ch, int step, int len, int pitch) {
        List<Note> l = notes[ch];
        for (int i = l.size() - 1; i >= 0; i--) {
            Note n = l.get(i);
            if (n.step < step + len && n.step + n.len > step) l.remove(i);
        }
        l.add(new Note(step, len, pitch));
    }

    Note find(int ch, int step, int pitch) {
        for (Note n : notes[ch]) if (n.pitch == pitch && step >= n.step && step < n.step + n.len) return n;
        return null;
    }

    /* ---------- tiempo ---------- */

    /** Cuadros de vídeo (60 Hz) por paso de 1/16. */
    double framesPerStep() { return 3600.0 / (bpm * 4.0); }

    /** Elige (ticks por paso, byte de tempo 68k) para acercarse al tempo pedido. En 68k un tick dura (tempo+1) cuadros. */
    int[] timing68k() {
        double f = framesPerStep();
        int bk = 6, bt = 0;
        double be = 1e9;
        for (int k = 1; k <= 24; k++)
            for (int t = 0; t <= 40; t++) {
                double e = Math.abs((t + 1) * (double) k - f) + 0.01 * Math.abs(k - 6);
                if (e < be - 1e-9) { be = e; bk = k; bt = t; }
            }
        return new int[] {bk, bt};
    }

    /** Byte de tempo del driver Z80 (acumulador): ticks por cuadro = tempo/256. */
    int tempoZ80(int ticksPerStep) {
        return Math.max(1, Math.min(255, (int) Math.round(256.0 * ticksPerStep / framesPerStep())));
    }

    /* ---------- binario SMPS 68k ---------- */

    private static void rest(ByteArrayOutputStream o, int ticks) {
        while (ticks > 0) { int d = Math.min(127, ticks); o.write(0x80); o.write(d); ticks -= d; }
    }

    private byte[] track(int ch, int tps) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        if (ch < 5) { o.write(0xEF); o.write(Math.min(voice[ch], voices.size() - 1)); }
        List<Note> l = new ArrayList<Note>(notes[ch]);
        Collections.sort(l, new Comparator<Note>() { public int compare(Note a, Note b) { return a.step - b.step; } });
        int cur = 0, base = ch < 5 ? 12 : 48;
        for (Note n : l) {
            if (n.step >= steps) break;
            if (n.step > cur) rest(o, (n.step - cur) * tps);
            int len = Math.min(n.len, steps - n.step) * tps;
            int b = 0x81 + Math.max(0, Math.min(94, n.pitch - base));
            boolean first = true;
            while (len > 0) {
                int d = Math.min(127, len);
                if (!first) o.write(0xE7);           // ligadura: la nota continúa sin volver a atacarse
                o.write(b); o.write(d);
                len -= d; first = false;
            }
            cur = n.step + n.len;
        }
        if (cur < steps) rest(o, (steps - cur) * tps);
        return o.toByteArray();
    }

    /** SMPS 68k que reproduce el motor de la app (y el CLI). */
    byte[] toBinary() {
        int[] tm = timing68k();
        int tps = tm[0];
        byte[][] tr = new byte[CH][];
        for (int i = 0; i < CH; i++) tr[i] = track(i, tps);
        int hdr = 6 + 4 + 5 * 4 + 3 * 6;
        int[] ptr = new int[CH];
        int pos = hdr + 1;                         // DAC: un solo byte (stop)
        for (int i = 0; i < CH; i++) { ptr[i] = pos; pos += tr[i].length + 3; }
        int vptr = pos;
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(vptr >> 8); o.write(vptr & 255);
        o.write(6); o.write(3); o.write(1); o.write(tm[1]);
        o.write(0); o.write(hdr);                  // DAC -> byte de parada justo tras la cabecera
        o.write(0); o.write(0);
        for (int i = 0; i < 5; i++) { o.write(ptr[i] >> 8); o.write(ptr[i] & 255); o.write(0); o.write(vol[i]); }
        for (int i = 5; i < 8; i++) { o.write(ptr[i] >> 8); o.write(ptr[i] & 255); o.write(0); o.write(vol[i] & 15); o.write(0); o.write(env[i - 5]); }
        o.write(0xF2);
        for (int i = 0; i < CH; i++) {
            o.write(tr[i], 0, tr[i].length);
            if (loop) {                            // F6: salto al inicio de la pista (desplazamiento relativo a la posición del flag + 2)
                int flagAt = ptr[i] + tr[i].length;
                int disp = ptr[i] - (flagAt + 2);
                o.write(0xF6); o.write((disp >> 8) & 255); o.write(disp & 255);
            } else { o.write(0xF2); o.write(0); o.write(0); }
        }
        for (Voice v : voices) o.write(v.b, 0, 25);
        return o.toByteArray();
    }

    /* ---------- ASM estilo smps2asm ---------- */

    private static final String[] NN = {"C", "Cs", "D", "Eb", "E", "F", "Fs", "G", "Ab", "A", "Bb", "B"};

    static String noteName(int midi) { return "n" + NN[midi % 12] + (midi / 12 - 1); }

    private static String hex(int v) { return String.format(Locale.US, "$%02X", v & 255); }

    /** ASM con las macros del driver (smpsHeaderStartSong, smpsHeaderFM, smpsSetvoice…); se ensambla con el driver cargado. */
    String toAsm(String name) {
        int[] tm = timing68k();
        int tps = tm[0];
        int tempo = driverVer >= 2 ? tempoZ80(tps) : tm[1];
        StringBuilder s = new StringBuilder();
        s.append("; Generado por Ender Drive Tool Hack (EndMD TH)\n");
        if (driverName.length() > 0) s.append("; Driver: ").append(driverName).append("\n");
        s.append("; Rejilla: 1 paso = 1/16 = ").append(tps).append(" ticks. Notas con la octava de la tabla de notas del driver.\n\n");
        s.append(name).append("_Header:\n");
        s.append("\tsmpsHeaderStartSong ").append(driverVer).append("\n");
        s.append("\tsmpsHeaderVoice     ").append(name).append("_Voices\n");
        s.append("\tsmpsHeaderChan      $06, $03\n");
        s.append("\tsmpsHeaderTempo     $01, ").append(hex(tempo)).append("\n\n");
        s.append("\tsmpsHeaderDAC       ").append(name).append("_DAC\n");
        for (int i = 0; i < 5; i++)
            s.append("\tsmpsHeaderFM        ").append(name).append("_FM").append(i + 1).append(",\t$00, ").append(hex(vol[i])).append("\n");
        for (int i = 0; i < 3; i++)
            s.append("\tsmpsHeaderPSG       ").append(name).append("_PSG").append(i + 1).append(",\t$00, ").append(hex(vol[5 + i] & 15)).append(", $00, $00\n");
        s.append("\n; DAC Data\n").append(name).append("_DAC:\n\tsmpsStop\n");
        for (int ch = 0; ch < CH; ch++) {
            String label = name + "_" + NAMES[ch];
            s.append("\n; ").append(NAMES[ch]).append(" Data\n").append(label).append(":\n");
            if (ch < 5) s.append("\tsmpsSetvoice        ").append(hex(Math.min(voice[ch], voices.size() - 1))).append("\n");
            else s.append("\tsmpsPSGvoice        sTone_").append(String.format(Locale.US, "%02X", env[ch - 5])).append("\n");
            List<Note> l = new ArrayList<Note>(notes[ch]);
            Collections.sort(l, new Comparator<Note>() { public int compare(Note a, Note b) { return a.step - b.step; } });
            int cur = 0, count = 0, lastDur = -1;
            StringBuilder line = new StringBuilder();
            List<String> items = new ArrayList<String>();
            for (Note n : l) {
                if (n.step >= steps) break;
                if (n.step > cur) { items.add("nRst"); items.add(hex((n.step - cur) * tps)); }
                items.add(noteName(n.pitch)); items.add(hex(Math.min(n.len, steps - n.step) * tps));
                cur = n.step + n.len;
            }
            if (cur < steps) { items.add("nRst"); items.add(hex((steps - cur) * tps)); }
            for (String it : items) {
                if (count == 0) line.append("\tdc.b\t"); else line.append(", ");
                line.append(it);
                if (++count >= 12) { s.append(line).append("\n"); line.setLength(0); count = 0; }
            }
            if (count > 0) s.append(line).append("\n");
            if (loop) s.append("\tsmpsJump            ").append(label).append("\n");
            else s.append("\tsmpsStop\n");
        }
        s.append("\n").append(name).append("_Voices:\n");
        int n = 0;
        for (Voice v : voices) {
            s.append("\t; Voice ").append(hex(n++)).append(" - ").append(v.name).append("\n");
            s.append("\tsmpsVcAlgorithm     ").append(hex(v.b[0] & 7)).append("\n");
            s.append("\tsmpsVcFeedback      ").append(hex((v.b[0] >> 3) & 7)).append("\n");
            s.append("\tsmpsVcUnusedBits    $00\n");
            // los bytes están en orden op1, op3, op2, op4; las macros piden op1..op4
            s.append("\tsmpsVcDetune        ").append(ops(v, 1, 4, 4, 15)).append("\n");
            s.append("\tsmpsVcCoarseFreq    ").append(ops(v, 1, 0, 0, 15)).append("\n");
            s.append("\tsmpsVcRateScale     ").append(ops(v, 5, 6, 0, 3)).append("\n");
            s.append("\tsmpsVcAttackRate    ").append(ops(v, 5, 0, 0, 31)).append("\n");
            s.append("\tsmpsVcAmpMod        ").append(ops(v, 9, 7, 0, 1)).append("\n");
            s.append("\tsmpsVcDecayRate1    ").append(ops(v, 9, 0, 0, 31)).append("\n");
            s.append("\tsmpsVcDecayRate2    ").append(ops(v, 13, 0, 0, 31)).append("\n");
            s.append("\tsmpsVcDecayLevel    ").append(ops(v, 17, 4, 0, 15)).append("\n");
            s.append("\tsmpsVcReleaseRate   ").append(ops(v, 17, 0, 0, 15)).append("\n");
            s.append("\tsmpsVcTotalLevel    ").append(ops(v, 21, 0, 0, 127)).append("\n\n");
        }
        return s.toString();
    }

    /** Valores de op1..op4 (los bytes del binario están en orden op1, op3, op2, op4), separados por comas. */
    private static String ops(Voice v, int base, int shift, int unused, int mask) {
        int[] idx = {0, 2, 1, 3};
        StringBuilder s = new StringBuilder();
        for (int op = 0; op < 4; op++) {
            int x = ((v.b[base + idx[op]] & 255) >> shift) & mask;
            if (op > 0) s.append(", ");
            s.append(hex(x));
        }
        return s.toString();
    }

    /* ---------- driver ASM ---------- */

    /** Lee un .asm de driver/canción: deduce el dialecto y añade los instrumentos smpsVc* que encuentre. Devuelve cuántos añadió. */
    int loadDriverAsm(String text, String fileName) {
        driverName = fileName;
        Matcher m = Pattern.compile("SonicDriverVer\\s*(?:=|equ)\\s*(\\d)", Pattern.CASE_INSENSITIVE).matcher(text);
        if (m.find()) driverVer = Integer.parseInt(m.group(1));
        else if (text.contains("smpsHeaderStartSong")) {
            Matcher h = Pattern.compile("smpsHeaderStartSong\\s+(\\d)").matcher(text);
            if (h.find()) driverVer = Integer.parseInt(h.group(1));
        }
        int added = 0;
        int alg = 0, fb = 0;
        int[][] f = new int[10][];
        String[] keys = {"Detune", "CoarseFreq", "RateScale", "AttackRate", "AmpMod", "DecayRate1", "DecayRate2", "DecayLevel", "ReleaseRate", "TotalLevel"};
        for (String raw : text.split("\\r?\\n")) {
            String line = raw.split(";")[0].trim();
            if (!line.startsWith("smpsVc")) continue;
            String[] p = line.split("\\s+", 2);
            String macro = p[0].substring(6);
            String[] a = p.length > 1 ? p[1].split(",") : new String[0];
            if (macro.equals("Algorithm") && a.length > 0) { alg = num(a[0]); f = new int[10][]; }
            else if (macro.equals("Feedback") && a.length > 0) fb = num(a[0]);
            else {
                for (int k = 0; k < keys.length; k++)
                    if (macro.equals(keys[k]) && a.length >= 4) {
                        f[k] = new int[] {num(a[0]), num(a[1]), num(a[2]), num(a[3])};
                        if (k == 9) {
                            boolean ok = true;
                            for (int[] x : f) if (x == null) ok = false;
                            if (ok) {
                                Voice v = makeVoice("ASM " + (added + 1), alg & 7, fb & 7, f[0], f[1], f[2], f[3], f[4], f[5], f[6], f[7], f[8], f[9]);
                                voices.add(v);
                                added++;
                            }
                            f = new int[10][];
                        }
                    }
            }
        }
        return added;
    }

    private static int num(String s) {
        s = s.trim();
        try {
            if (s.startsWith("$")) return Integer.parseInt(s.substring(1), 16);
            if (s.startsWith("%")) return Integer.parseInt(s.substring(1), 2);
            if (s.startsWith("0x")) return Integer.parseInt(s.substring(2), 16);
            return Integer.parseInt(s);
        } catch (NumberFormatException e) { return 0; }
    }
}
