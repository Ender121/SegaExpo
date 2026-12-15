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
    static final int CH = 11;
    static final int MAX_STEPS = 2048;
    /** 0-4 FM1-5, 5-7 PSG1-3, 8 FM6 (excluyente con la batería), 9 ruido PSG (4.ª pista PSG), 10 batería (DAC = FM6). */
    static final String[] NAMES = {"FM1", "FM2", "FM3", "FM4", "FM5", "PSG1", "PSG2", "PSG3", "FM6", "Ruido", "Batería"};
    static final int FM6 = 8, NOISE = 9, DRUM = 10;
    static boolean isFm(int ch) { return ch < 5 || ch == FM6; }
    static boolean isPsg(int ch) { return (ch >= 5 && ch <= 7) || ch == NOISE; }

    /** Filas de la batería (de arriba abajo en el piano roll) con su ID de muestra DAC (0x81..) y de ruido (valor del flag F3). */
    static final String[] DRUM_NAMES = {"Platillo", "Hi-hat abierto", "Hi-hat cerrado", "Palmas", "Tom agudo", "Tom medio", "Tom grave", "Tom suelo", "Timbal", "Caja", "Bombo"};
    static final int[] DRUM_IDS = {0x8B, 0x89, 0x88, 0x8A, 0x83, 0x84, 0x85, 0x86, 0x87, 0x82, 0x81};
    static final String[] NOISE_NAMES = {"Blanco agudo", "Blanco medio", "Blanco grave", "Periódico agudo", "Periódico medio", "Periódico grave"};
    static final int[] NOISE_MODES = {0x04, 0x05, 0x06, 0x00, 0x01, 0x02};   // fila 0 = arriba; bit 2 = ruido blanco, bits 0-1 = tasa

    /** Fila → nombre; en la batería y el ruido el "tono" de la nota es el índice de fila, contado desde abajo. */
    static String rowName(int ch, int pitch) {
        if (ch == DRUM) return DRUM_NAMES[DRUM_NAMES.length - 1 - pitch];
        if (ch == NOISE) return NOISE_NAMES[NOISE_NAMES.length - 1 - pitch];
        return null;
    }
    static int drumId(int pitch) { return DRUM_IDS[DRUM_IDS.length - 1 - pitch]; }
    static int drumPitch(int id) { for (int i = 0; i < DRUM_IDS.length; i++) if (DRUM_IDS[i] == id) return DRUM_IDS.length - 1 - i; return -1; }
    static int noiseMode(int pitch) { return NOISE_MODES[NOISE_MODES.length - 1 - pitch]; }
    static int noisePitch(int mode) {
        mode &= 7;
        int m = (mode & 4) | Math.min(mode & 3, 2);            // la tasa 3 (tono 3) se aproxima a la más grave
        for (int i = 0; i < NOISE_MODES.length; i++) if (NOISE_MODES[i] == m) return NOISE_MODES.length - 1 - i;
        return 0;
    }
    int envIdx(int ch) { return ch == NOISE ? 3 : ch - 5; }

    static final class Note { int step, len, pitch; Note(int s, int l, int p) { step = s; len = l; pitch = p; } }

    /** Instrumento FM: 25 bytes en formato SMPS 68k (algoritmo/feedback + 6 grupos de 4 operadores en orden op1,op3,op2,op4). */
    static final class Voice {
        String name;
        byte[] b = new byte[25];
        Voice(String n) { name = n; }
    }

    final List<Note>[] notes;
    final List<Voice> voices = new ArrayList<Voice>();
    final int[] voice = new int[CH];        // instrumento de cada canal FM
    final int[] vol = new int[CH];         // atenuación (FM 0..127, PSG 0..15)
    final int[] env = {1, 1, 1, 1};           // envolvente PSG (1..9)
    int steps = 64, bpm = 120;
    boolean loop = true;
    /** Exporta como efecto de sonido del driver de Sonic CD (SMPS Z80 tipo 1: solo FM, cabecera SFX, sin PSG ni DAC). */
    boolean scdSfx = false;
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

    int minPitch(int ch) { return ch == DRUM || ch == NOISE ? 0 : isFm(ch) ? 24 : 48; }
    int maxPitch(int ch) { return ch == DRUM ? DRUM_IDS.length - 1 : ch == NOISE ? NOISE_MODES.length - 1 : 96; }

    /** Añade una nota (monofónica: recorta o borra lo que se solape). */
    void put(int ch, int step, int len, int pitch) {
        List<Note> l = notes[ch];
        for (int i = l.size() - 1; i >= 0; i--) {
            Note n = l.get(i);
            if (n.step < step + len && n.step + n.len > step && (!poly(ch) || n.pitch == pitch)) l.remove(i);
        }
        l.add(new Note(step, len, pitch));
    }

    /** Los canales melódicos admiten notas simultáneas (acordes): al exportar/reproducir se reparten en canales libres. */
    static boolean poly(int ch) { return ch != DRUM && ch != NOISE; }

    /** Notas que no cupieron en ningún canal libre en la última reproducción/exportación. */
    int lastDropped = 0;

    /** Copia con las notas simultáneas repartidas en canales vacíos de la misma familia (FM o PSG), con su mismo instrumento. */
    SmpsSong flatten() {
        lastDropped = 0;
        boolean any = false;
        for (int c = 0; c < CH && !any; c++) if (poly(c) && overlaps(notes[c])) any = true;
        if (!any) return this;
        SmpsSong f = new SmpsSong();
        f.voices.clear(); f.voices.addAll(voices);
        f.steps = steps; f.bpm = bpm; f.loop = loop; f.driverVer = driverVer; f.targetVer = targetVer; f.driverName = driverName;
        System.arraycopy(voice, 0, f.voice, 0, CH); System.arraycopy(vol, 0, f.vol, 0, CH); System.arraycopy(env, 0, f.env, 0, env.length);
        for (int c = 0; c < CH; c++) f.notes[c].addAll(notes[c]);
        boolean[] used = new boolean[CH];
        for (int c = 0; c < CH; c++) used[c] = !notes[c].isEmpty();
        int[][] fam = {{0, 1, 2, 3, 4, FM6}, {5, 6, 7}};
        for (int[] g : fam) for (int c : g) {
            if (!poly(c) || !overlaps(notes[c])) continue;
            List<Note> sorted = new ArrayList<Note>(notes[c]);
            Collections.sort(sorted, new Comparator<Note>() { public int compare(Note a, Note b) { return a.step != b.step ? a.step - b.step : b.pitch - a.pitch; } });
            List<List<Note>> lanes = new ArrayList<List<Note>>();
            for (Note n : sorted) {
                List<Note> put = null;
                for (List<Note> ln : lanes) { Note last = ln.get(ln.size() - 1); if (last.step + last.len <= n.step) { put = ln; break; } }
                if (put == null) { put = new ArrayList<Note>(); lanes.add(put); }
                put.add(n);
            }
            f.notes[c].clear(); f.notes[c].addAll(lanes.get(0));
            for (int k = 1; k < lanes.size(); k++) {
                int t = -1;
                for (int x : g) if (!used[x] && !(x == FM6 && hasDrums())) { t = x; break; }
                if (t < 0) { lastDropped += lanes.get(k).size(); continue; }
                used[t] = true;
                f.notes[t].addAll(lanes.get(k));
                f.voice[t] = voice[c]; f.vol[t] = vol[c];
                if (isPsg(c)) f.env[f.envIdx(t)] = env[envIdx(c)];
            }
        }
        f.lastDropped = lastDropped;
        return f;
    }

    private static boolean overlaps(List<Note> l) {
        for (int i = 0; i < l.size(); i++) for (int j = i + 1; j < l.size(); j++) {
            Note a = l.get(i), b = l.get(j);
            if (a.step < b.step + b.len && b.step < a.step + a.len) return true;
        }
        return false;
    }

    /** Tras redimensionar una nota, se quita lo que quede tapado por ella (los canales son monofónicos). */
    void trimOverlaps(int ch, Note keep) {
        List<Note> l = notes[ch];
        for (int i = l.size() - 1; i >= 0; i--) {
            Note n = l.get(i);
            if (n != keep && n.step < keep.step + keep.len && n.step + n.len > keep.step && (!poly(ch) || n.pitch == keep.pitch)) l.remove(i);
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
        if (isFm(ch)) { o.write(0xEF); o.write(Math.min(voice[ch], voices.size() - 1)); }
        List<Note> l = new ArrayList<Note>(notes[ch]);
        Collections.sort(l, new Comparator<Note>() { public int compare(Note a, Note b) { return a.step - b.step; } });
        int cur = 0, base = isFm(ch) ? 12 : 48, mode = -1;
        for (Note n : l) {
            if (n.step >= steps) break;
            if (n.step > cur) rest(o, (n.step - cur) * tps);
            int len = Math.min(n.len, steps - n.step) * tps;
            if (ch == DRUM) {                          // la muestra suena entera: nota con su duración y el resto en silencio
                int d = Math.min(127, len);
                o.write(drumId(n.pitch)); o.write(d);
                rest(o, len - d);
                cur = n.step + n.len;
                continue;
            }
            int b = 0x81 + Math.max(0, Math.min(94, n.pitch - base));
            if (ch == NOISE) {
                b = 0xA0;
                int m = noiseMode(n.pitch);
                if (m != mode) { o.write(0xF3); o.write(m); mode = m; }
            }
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

    boolean hasDrums() { return !notes[DRUM].isEmpty(); }
    boolean hasFm6() { return !notes[FM6].isEmpty() && !hasDrums(); }   // el FM6 físico es el DAC: gana la batería
    boolean hasNoise() { return !notes[NOISE].isEmpty(); }

    /** SMPS 68k que reproduce el motor de la app (y el CLI). */
    byte[] toBinary() {
        SmpsSong fl = flatten();
        if (fl != this) { int dr = fl.lastDropped; byte[] r = fl.toBinary(); lastDropped = dr; return r; }
        int[] tm = timing68k();
        int tps = tm[0];
        boolean drums = hasDrums(), fm6 = hasFm6(), noise = hasNoise();
        int nfm = fm6 ? 7 : 6, npsg = noise ? 4 : 3;
        List<Integer> order = new ArrayList<Integer>();    // pistas en el orden de la cabecera (sin el DAC)
        for (int i = 0; i < 5; i++) order.add(i);
        if (fm6) order.add(FM6);
        for (int i = 5; i < 8; i++) order.add(i);
        if (noise) order.add(NOISE);
        if (drums) order.add(DRUM);
        byte[][] tr = new byte[CH][];
        for (int c : order) tr[c] = track(c, tps);
        int hdr = 6 + 4 * nfm + 6 * npsg;
        int[] ptr = new int[CH];
        int pos = hdr + 1;                         // byte de parada para el DAC vacío
        for (int c : order) { ptr[c] = pos; pos += tr[c].length + 3; }
        int vptr = pos;
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(vptr >> 8); o.write(vptr & 255);
        o.write(nfm); o.write(npsg); o.write(1); o.write(tm[1]);
        int dacp = drums ? ptr[DRUM] : hdr;
        o.write(dacp >> 8); o.write(dacp & 255); o.write(0); o.write(0);
        int[] fms = fm6 ? new int[] {0, 1, 2, 3, 4, FM6} : new int[] {0, 1, 2, 3, 4};
        for (int c : fms) { o.write(ptr[c] >> 8); o.write(ptr[c] & 255); o.write(0); o.write(vol[c]); }
        int[] psgs = noise ? new int[] {5, 6, 7, NOISE} : new int[] {5, 6, 7};
        for (int c : psgs) { o.write(ptr[c] >> 8); o.write(ptr[c] & 255); o.write(0); o.write(vol[c] & 15); o.write(0); o.write(env[envIdx(c)]); }
        o.write(0xF2);
        for (int c : order) {
            o.write(tr[c], 0, tr[c].length);
            if (loop) {                            // F6: salto al inicio de la pista (desplazamiento relativo a la posición del flag + 2)
                int flagAt = ptr[c] + tr[c].length;
                int disp = ptr[c] - (flagAt + 2);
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
        if (isFm(ch)) return midi;
        return Math.max(12, midi - 36 + (driverVer >= 3 ? 12 : 0));
    }

    private void addRest(List<String> items, int ticks) {
        while (ticks > 0) { int d = Math.min(127, ticks); items.add("nRst"); items.add(hex(d)); ticks -= d; }
    }

    /** ASM con las macros del driver (smpsHeaderStartSong, smpsHeaderFM, smpsSetvoice…); se ensambla con el driver cargado. */
    String toAsm(String name) {
        SmpsSong fl = flatten();
        if (fl != this) { int dr = fl.lastDropped; fl.scdSfx = scdSfx; String r = fl.toAsm(name); lastDropped = dr; return r; }
        final boolean sfx = scdSfx;
        final int dv = sfx ? 2 : driverVer;
        int[] tm = timing68k();
        int tps = tm[0];
        if (dv >= 2) tps = Math.max(1, Math.min(tps, (int) Math.floor(framesPerStep() * 255.0 / 256.0)));   // el acumulador Z80 da como máximo ~1 tick por cuadro
        int t2 = tempoZ80(tps);
        // S1: contador de cuadros; S2: acumulador (tempo/256 ticks por cuadro); S3/S&K: el mismo acumulador con el byte invertido (256 - n)
        int tempo = dv >= 3 ? Math.max(1, Math.min(255, 256 - t2)) : dv == 2 ? t2 : tm[1];
        StringBuilder s = new StringBuilder();
        s.append("; Generado por Ender Drive Tool Hack (EndMD TH)\n");
        if (driverName.length() > 0) s.append("; Driver: ").append(driverName).append("\n");
        s.append("; Para ensamblar: define SonicDriverVer = ").append(sfx ? 2 : targetVer).append(" y haz include de _smps2asm_inc.asm (de tu desensambladura) antes de este archivo.\n");
        s.append("; Rejilla: 1 paso = 1/16 = ").append(tps).append(" ticks. Notas con la octava de la tabla de notas del driver.\n\n");
        s.append(name).append("_Header:\n");
        boolean drums = hasDrums(), fm6 = hasFm6(), noise = hasNoise();
        if (sfx) {
            s.append("\t; Sonic CD: driver de SFX de la parte Mega Drive (SMPS Z80 tipo 1, solo FM). Sin PSG, ruido ni DAC.\n");
            s.append("\tsmpsHeaderStartSong 2\n\tsmpsHeaderVoice     ").append(name).append("_Voices\n");
            int nch = 0;
            for (int i = 0; i < 5; i++) if (!notes[i].isEmpty()) nch++;
            if (fm6 && !notes[FM6].isEmpty()) nch++;
            s.append("\tsmpsHeaderTempoSFX  $01\n\tsmpsHeaderChanSFX   ").append(hex(nch)).append("\n\n");
            int[] fmIds = {0, 1, 2, 3, 4, FM6};
            String[] cn = {"cFM1", "cFM2", "cFM3", "cFM4", "cFM5", "cFM6"};
            for (int k = 0; k < 6; k++) {
                int ch = fmIds[k];
                if (notes[ch].isEmpty()) continue;
                s.append("\tsmpsHeaderSFXChannel ").append(cn[k]).append(", ").append(name).append("_").append(NAMES[ch]).append(",\t$00, ").append(hex(vol[ch])).append("\n");
            }
        } else {
        s.append("\tsmpsHeaderStartSong ").append(Math.min(driverVer, 3)).append("\n");
        s.append("\tsmpsHeaderVoice     ").append(name).append("_Voices\n");
        s.append("\tsmpsHeaderChan      ").append(fm6 ? "$07" : "$06").append(", ").append(noise ? "$04" : "$03").append("\n");
        s.append("\tsmpsHeaderTempo     $01, ").append(hex(tempo)).append("\n\n");
        s.append("\tsmpsHeaderDAC       ").append(name).append(drums ? "_Drums" : "_DAC").append("\n");
        for (int i = 0; i < 5; i++)
            s.append("\tsmpsHeaderFM        ").append(name).append("_FM").append(i + 1).append(",\t$00, ").append(hex(vol[i])).append("\n");
        if (fm6) s.append("\tsmpsHeaderFM        ").append(name).append("_FM6,\t$00, ").append(hex(vol[FM6])).append("\n");
        for (int i = 0; i < 3; i++)
            s.append("\tsmpsHeaderPSG       ").append(name).append("_PSG").append(i + 1).append(",\t$00, ").append(hex(vol[5 + i] & 15)).append(", $00, $00\n");
        if (noise) s.append("\t; Pista de ruido como 4.ª PSG: solo la entiende el motor de esta app; en un driver real conviértela en smpsPSGform sobre PSG3.\n\tsmpsHeaderPSG       ").append(name).append("_Noise,\t$00, ").append(hex(vol[NOISE] & 15)).append(", $00, $00\n");
        if (!drums) s.append("\n; DAC Data\n").append(name).append("_DAC:\n\tsmpsStop\n");
        }
        int[] seq = {0, 1, 2, 3, 4, FM6, 5, 6, 7, NOISE, DRUM};
        for (int ch : seq) {
            if (ch == FM6 && !fm6 || ch == NOISE && !noise || ch == DRUM && !drums) continue;
            if (sfx && (!isFm(ch) || notes[ch].isEmpty())) continue;
            String label = name + "_" + (ch == DRUM ? "Drums" : ch == NOISE ? "Noise" : NAMES[ch]);
            s.append("\n; ").append(NAMES[ch]).append(" Data\n").append(label).append(":\n");
            if (isFm(ch)) s.append("\tsmpsSetvoice        ").append(hex(Math.min(voice[ch], voices.size() - 1))).append("\n");
            else if (ch != DRUM) s.append("\tsmpsPSGvoice        sTone_").append(String.format(Locale.US, "%02X", env[envIdx(ch)])).append("\n");
            List<Note> l = new ArrayList<Note>(notes[ch]);
            Collections.sort(l, new Comparator<Note>() { public int compare(Note a, Note b) { return a.step - b.step; } });
            int cur = 0, count = 0, curMode = -1;
            StringBuilder line = new StringBuilder();
            List<String> items = new ArrayList<String>();
            for (Note n : l) {
                if (n.step >= steps) break;
                if (n.step > cur) addRest(items, (n.step - cur) * tps);
                int ln2 = Math.min(n.len, steps - n.step) * tps;
                if (ch == DRUM) { items.add(hex(drumId(n.pitch))); items.add(hex(Math.min(127, ln2))); if (ln2 > 127) addRest(items, ln2 - 127); }
                else {
                    if (ch == NOISE && noiseMode(n.pitch) != curMode) { items.add("#smpsPSGform         " + hex(0xE0 | noiseMode(n.pitch))); curMode = noiseMode(n.pitch); }
                    String nt = noteName(asmPitch(ch == NOISE ? 5 : ch, ch == NOISE ? 79 : n.pitch));
                    for (int rem = ln2, first = 1; rem > 0; rem -= 127, first = 0) {     // la duración es un byte < $80: se parte y se liga
                        if (first == 0) items.add("#smpsNoAttack");
                        items.add(nt); items.add(hex(Math.min(127, rem)));
                    }
                }
                cur = n.step + n.len;
            }
            if (cur < steps && !sfx) addRest(items, (steps - cur) * tps);
            for (String it : items) {
                if (it.startsWith("#")) {                       // directiva: smpsPSGform en su propia línea
                    if (count > 0) { s.append(line).append("\n"); line.setLength(0); count = 0; }
                    s.append("\t").append(it.substring(1)).append("\n");
                    continue;
                }
                if (count == 0) line.append("\tdc.b\t"); else line.append(", ");
                line.append(it);
                if (++count >= 12) { s.append(line).append("\n"); line.setLength(0); count = 0; }
            }
            if (count > 0) s.append(line).append("\n");
            if (loop && !sfx) s.append("\tsmpsJump            ").append(label).append("\n");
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
