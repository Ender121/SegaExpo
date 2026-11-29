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
    int driverVer = 3;                     // dialecto de la cabecera del ASM exportado (1, 2 o 3), deducido del driver cargado
    int targetVer = 3;                     // versión real del driver destino (S&K = 4), solo informativa
    String driverName = "";
    boolean dedupe = true;                 // al cargar instrumentos de un .asm: omitir los repetidos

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
                new int[] {10, 10, 10, 10}, new int[] {2, 127, 127, 127}));
        voices.add(makeVoice("Lead", 4, 6, Z, new int[] {1, 1, 1, 1}, Z, new int[] {31, 31, 31, 31}, Z,
                new int[] {8, 6, 8, 6}, Z, new int[] {2, 2, 2, 2}, new int[] {8, 8, 8, 8}, new int[] {32, 6, 32, 6}));
        voices.add(makeVoice("Bajo", 4, 5, Z, new int[] {1, 1, 1, 0}, Z, new int[] {31, 31, 31, 31}, Z,
                new int[] {12, 8, 12, 8}, new int[] {4, 2, 4, 2}, new int[] {4, 4, 4, 4}, new int[] {6, 6, 6, 6}, new int[] {24, 10, 32, 4}));
        voices.add(makeVoice("Campana", 4, 0, Z, new int[] {7, 1, 3, 1}, Z, new int[] {31, 31, 31, 31}, Z,
                new int[] {10, 6, 10, 6}, new int[] {5, 4, 5, 4}, new int[] {6, 6, 6, 6}, new int[] {6, 6, 6, 6}, new int[] {30, 12, 34, 8}));
        voices.add(makeVoice("Organo", 7, 2, Z, new int[] {1, 2, 4, 8}, Z, new int[] {31, 31, 31, 31}, Z, Z, Z, Z,
                new int[] {9, 9, 9, 9}, new int[] {30, 36, 42, 48}));
    }

    /** Vacía la canción (notas, instrumentos añadidos y ajustes) para cargar otra. */
    void clear() {
        for (List<Note> l : notes) l.clear();
        voices.clear();
        addPresets();
        java.util.Arrays.fill(voice, 0);
        java.util.Arrays.fill(vol, 0);
        java.util.Arrays.fill(env, 1);
        steps = 64; bpm = 120; loop = true;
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

    /** Tras redimensionar una nota, se quita lo que quede tapado por ella (los canales son monofónicos). */
    void trimOverlaps(int ch, Note keep) {
        List<Note> l = notes[ch];
        for (int i = l.size() - 1; i >= 0; i--) {
            Note n = l.get(i);
            if (n != keep && n.step < keep.step + keep.len && n.step + n.len > keep.step) l.remove(i);
        }
    }

    Note find(int ch, int step, int pitch) {
        for (Note n : notes[ch]) if (n.pitch == pitch && step >= n.step && step < n.step + n.len) return n;
        return null;
    }

    /* ---------- tiempo ---------- */

    /** Cuadros de vídeo (60 Hz) por paso de 1/16. */
    double framesPerStep() { return 3600.0 / (bpm * 4.0); }

    /**
     * Elige (ticks por paso, byte de tempo 68k). En SMPS 68k un tick dura 1 cuadro y, cada (tempo+1) cuadros, todas las pistas
     * se detienen un cuadro: tick = (tempo+1)/tempo cuadros. Con tempo = 0 las pistas no avanzan nunca, así que el mínimo es 1.
     */
    int[] timing68k() {
        double f = framesPerStep();
        int bk = 6, bt = 255;
        double be = 1e9;
        for (int k = 1; k <= 24; k++)
            for (int t = 1; t <= 255; t++) {
                double e = Math.abs(k * (t + 1.0) / t - f) + 0.01 * Math.abs(k - 6);
                if (e < be - 1e-9) { be = e; bk = k; bt = t; }
            }
        return new int[] {bk, bt};
    }

    /** Cuadros reales que dura un paso con el tempo elegido (para el cursor de reproducción). */
    double actualFramesPerStep() {
        int[] tm = timing68k();
        return tm[0] * (tm[1] + 1.0) / tm[1];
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

    /**
     * Pitch con el que se nombra la nota en el ASM. FM: la nota nC0 = $81 es el mismo número que en el binario (MIDI 12).
     * PSG: el byte del binario es 0x81 + (midi - 48), así que el nombre es el de MIDI - 36; los drivers S3/S&K
     * tienen la tabla de PSG desplazada 12 semitonos (psgdelta en _smps2asm_inc.asm), de ahí el +12.
     */
    private int asmPitch(int ch, int midi) {
        if (ch < 5) return midi;
        return Math.max(12, midi - 36 + (driverVer >= 3 ? 12 : 0));
    }

    /** ASM con las macros del driver (smpsHeaderStartSong, smpsHeaderFM, smpsSetvoice…); se ensambla con el driver cargado. */
    String toAsm(String name) {
        int[] tm = timing68k();
        int tps = tm[0];
        if (driverVer >= 2) tps = Math.max(1, Math.min(tps, (int) Math.floor(framesPerStep() * 255.0 / 256.0)));   // el acumulador Z80 da como máximo ~1 tick por cuadro
        int t2 = tempoZ80(tps);
        // S1: contador de cuadros; S2: acumulador (tempo/256 ticks por cuadro); S3/S&K: el mismo acumulador con el byte invertido (256 - n)
        int tempo = driverVer >= 3 ? Math.max(1, Math.min(255, 256 - t2)) : driverVer == 2 ? t2 : tm[1];
        StringBuilder s = new StringBuilder();
        s.append("; Generado por Ender Drive Tool Hack (EndMD TH)\n");
        if (driverName.length() > 0) s.append("; Driver: ").append(driverName).append("\n");
        s.append("; Para ensamblar: define SonicDriverVer = ").append(targetVer).append(" y haz include de _smps2asm_inc.asm (de tu desensambladura) antes de este archivo.\n");
        s.append("; Rejilla: 1 paso = 1/16 = ").append(tps).append(" ticks. Notas con la octava de la tabla de notas del driver.\n\n");
        s.append(name).append("_Header:\n");
        s.append("\tsmpsHeaderStartSong ").append(Math.min(driverVer, 3)).append("\n");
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
                items.add(noteName(asmPitch(ch, n.pitch))); items.add(hex(Math.min(n.len, steps - n.step) * tps));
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

    /**
     * Lee un .asm del driver o de una canción y devuelve un informe. Qué aprovecha:
     *  - el dialecto (S1/S2/S3/S&K): de «SonicDriverVer = N», de «smpsHeaderStartSong N» o del rótulo del driver;
     *  - los instrumentos escritos con las macros smpsVcAlgorithm … smpsVcTotalLevel (los de las canciones).
     * El driver Z80 en sí («Z80 Sound Driver.asm») y _smps2asm_inc.asm no traen instrumentos: sirven solo para el dialecto.
     */
    String loadDriverAsm(String text, String fileName) {
        String[] lines = text.split("\\r\\n|\\r|\\n");
        StringBuilder rep = new StringBuilder("Archivo: ").append(fileName).append("\n");
        boolean macroDefs = false, songHeader = false;
        int ver = 0, fromWhat = 0;
        Pattern verP = Pattern.compile("^\\s*SonicDriverVer\\s*(?:=|equ|set)\\s*(\\d+)", Pattern.CASE_INSENSITIVE);
        Pattern hdrP = Pattern.compile("^\\s*smpsHeaderStartSong\\s+(\\d+)", Pattern.CASE_INSENSITIVE);
        for (String raw : lines) {
            String l = stripComment(raw);
            if (l.trim().isEmpty()) continue;
            Matcher m = verP.matcher(l);
            if (m.find()) { ver = Integer.parseInt(m.group(1)); fromWhat = 1; break; }
            if (l.matches("(?i)^\\s*smpsHeaderStartSong\\s+macro\\b.*")) macroDefs = true;
            m = hdrP.matcher(l);
            if (m.find() && fromWhat == 0) { ver = Integer.parseInt(m.group(1)); fromWhat = 2; songHeader = true; }
        }
        String up = text.length() > 4000 ? text.substring(0, 4000).toUpperCase(Locale.US) : text.toUpperCase(Locale.US);
        if (fromWhat == 0) {
            if (up.contains("SONIC&K") || up.contains("SONIC & KNUCKLES") || up.contains("SONIC 3") || up.contains("TYPE 2")) { ver = 4; fromWhat = 3; }
            else if (up.contains("SONIC 2") || up.contains("Z80 TYPE 1")) { ver = 2; fromWhat = 3; }
            else if (up.contains("SMPS 68K") || up.contains("SONIC 1")) { ver = 1; fromWhat = 3; }
        }
        if (ver > 0) {
            targetVer = ver;
            driverVer = Math.max(1, Math.min(3, ver));     // las cabeceras de S3 y S&K usan smpsHeaderStartSong 3
            driverName = fileName;
        }
        int added = 0, dup = 0;
        int alg = 0, fb = 0;
        int[][] f = new int[10][];
        String[] keys = {"Detune", "CoarseFreq", "RateScale", "AttackRate", "AmpMod", "DecayRate1", "DecayRate2", "DecayLevel", "ReleaseRate", "TotalLevel"};
        for (String raw : lines) {
            String line = stripComment(raw).trim();
            int sp = line.indexOf("smpsVc");
            if (sp < 0) continue;
            line = line.substring(sp);
            String[] p = line.split("\\s+", 2);
            String macro = p[0].substring(6);
            if (macro.equals("Algorithm") || macro.equals("Feedback")) { /* se tratan abajo */ }
            if (p.length > 1 && p[1].trim().toLowerCase(Locale.US).startsWith("macro")) continue;   // definición de la macro, no un uso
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
                                Voice v = makeVoice("ASM " + (voices.size() + 1), alg & 7, fb & 7, f[0], f[1], f[2], f[3], f[4], f[5], f[6], f[7], f[8], f[9]);
                                boolean same = false;
                                for (Voice o : voices) if (java.util.Arrays.equals(o.b, v.b)) same = true;
                                if (same && dedupe) dup++; else { voices.add(v); added++; }
                            }
                            f = new int[10][];
                        }
                    }
            }
        }
        String kind = songHeader ? "canción" : fromWhat == 1 ? "ensamblado principal del juego (define SonicDriverVer)" : macroDefs ? "macros smps2asm (_smps2asm_inc.asm)" : (text.length() > 60000 && up.contains("DRIVER")) ? "driver de sonido" : "otro";
        rep.append("Tipo: ").append(kind).append("\n");
        if (ver > 0)
            rep.append("Dialecto: ").append(ver == 1 ? "S1" : ver == 2 ? "S2" : ver == 3 ? "S3" : "S&K").append(" (cabecera smpsHeaderStartSong ")
               .append(driverVer).append(fromWhat == 1 ? ", de SonicDriverVer" : fromWhat == 2 ? ", de la cabecera de la canción" : ", por el rótulo del driver").append(")\n");
        else rep.append("Dialecto: no se pudo deducir; se mantiene ").append(driverVer == 1 ? "S1" : driverVer == 2 ? "S2" : "S3/S&K").append("\n");
        rep.append("Instrumentos añadidos: ").append(added);
        if (dup > 0) rep.append(" (").append(dup).append(" repetidos omitidos)");
        rep.append("\n");
        if (added == 0 && dup == 0)
            rep.append("Este archivo no contiene instrumentos (smpsVc…). Es normal con el driver o con _smps2asm_inc.asm: ")
               .append("para traer instrumentos carga también una canción .asm (por ejemplo Sound/Music/*.asm de la desensambladura).\n");
        return rep.toString();
    }

    private static String stripComment(String raw) {
        int i = raw.indexOf(';');
        return i < 0 ? raw : raw.substring(0, i);
    }

    private static int num(String s) {
        s = s.trim();
        try {
            if (s.startsWith("$")) return Integer.parseInt(s.substring(1), 16);
            if (s.startsWith("%")) return Integer.parseInt(s.substring(1), 2);
            if (s.startsWith("0x") || s.startsWith("0X")) return Integer.parseInt(s.substring(2), 16);
            if (s.endsWith("h") || s.endsWith("H")) return Integer.parseInt(s.substring(0, s.length() - 1), 16);   // sintaxis Z80 (04h)
            if (s.endsWith("b") || s.endsWith("B")) { String t = s.substring(0, s.length() - 1); if (t.matches("[01]+")) return Integer.parseInt(t, 2); }
            return Integer.parseInt(s);
        } catch (NumberFormatException e) { return 0; }
    }
}
