package io.github.ender121.smpsplayer;

import java.util.Arrays;
import java.util.Locale;

/** Abre/guarda archivos de datos de Sonic en sus formatos comprimidos, detectándolos por extensión o contenido. */
final class GfxCodec {
    private GfxCodec() {}

    static final int RAW = 0, NEM = 1, KOS = 2, KOSM = 3, ENI = 4, SSC = 5, RNC = 6;
    static final String[] NAMES = {"crudo", "Nemesis", "Kosinski", "KosinskiM", "Enigma", "SSC (Spinball)", "RNC (3D Blast)"};

    static final class R {
        int fmt;
        byte[] data;        // datos descomprimidos
        byte[] tail;        // bytes sobrantes que no forman parte del flujo (se conservan al guardar)
    }

    /** Descomprime según el formato forzado (>= 0) o detectado (-1). */
    static R open(byte[] f, String name, int force) {
        int fmt = force >= 0 ? force : detect(f, name);
        R r = new R();
        r.tail = new byte[0];
        byte[] d = null;
        if (fmt == NEM) { Nemesis.Block b = Nemesis.decode(f, 0); if (b != null && b.data.length > 0) d = b.data; }
        else if (fmt == KOS) { Kosinski.Block b = Kosinski.decode(f, 0); if (b != null) d = b.data; }
        else if (fmt == KOSM) { Kosinski.Block b = Kosinski.decodeModuled(f, 0); if (b != null) d = b.data; }
        else if (fmt == ENI) { Enigma.Map m = Enigma.decode(f, 0, 0); if (m != null) d = LevelData.bytes(m.words); }
        else if (fmt == SSC) { Ssc.Block b = Ssc.decode(f, 0); if (b != null) { d = b.data; if (b.consumed < f.length) r.tail = Arrays.copyOfRange(f, b.consumed, f.length); } }
        else if (fmt == RNC) { Rnc.Block b = Rnc.decode(f, 0); if (b != null) d = b.data; }
        if (d == null) { fmt = RAW; d = f; }
        r.fmt = fmt; r.data = d;
        return r;
    }

    static int detect(byte[] f, String name) {
        String n = name == null ? "" : name.toLowerCase(Locale.ROOT);
        if (n.endsWith(".kosm")) return ok(KOSM, f) ? KOSM : RAW;
        if (n.endsWith(".kos")) return ok(KOS, f) ? KOS : RAW;
        if (n.endsWith(".nem")) return ok(NEM, f) ? NEM : RAW;
        if (n.endsWith(".eni")) return ok(ENI, f) ? ENI : RAW;
        if (n.endsWith(".ssc")) return ok(SSC, f) ? SSC : RAW;
        if (n.endsWith(".rnc")) return ok(RNC, f) ? RNC : RAW;
        return RAW;      // sin extensión conocida: se trata como crudo (el usuario puede forzar el formato)
    }

    private static boolean ok(int fmt, byte[] f) {
        if (fmt == NEM) { Nemesis.Block b = Nemesis.decode(f, 0); return b != null && b.data.length > 0 && b.consumed <= f.length; }
        if (fmt == KOS) { Kosinski.Block b = Kosinski.decode(f, 0); return b != null && b.consumed <= f.length + 2; }
        if (fmt == KOSM) return Kosinski.decodeModuled(f, 0) != null;
        if (fmt == SSC) return Ssc.decode(f, 0) != null;
        if (fmt == RNC) return Rnc.decode(f, 0) != null;
        Enigma.Map m = Enigma.decode(f, 0, 0);
        return m != null && m.words.length > 0;
    }

    static byte[] encode(int fmt, byte[] data) {
        if (fmt == NEM) return Nemesis.encode(data);
        if (fmt == KOS) return Kosinski.encode(data);
        if (fmt == KOSM) return Kosinski.encodeModuled(data);
        if (fmt == ENI) return Enigma.encode(LevelData.words(data));
        if (fmt == SSC) return Ssc.encode(data);
        if (fmt == RNC) return Rnc.encode(data);
        return data;
    }

    static String extFor(int fmt) { return fmt == NEM ? ".nem" : fmt == KOS ? ".kos" : fmt == KOSM ? ".kosm" : fmt == ENI ? ".eni" : fmt == SSC ? ".ssc" : fmt == RNC ? ".rnc" : ".bin"; }

    static byte[] copy(byte[] a) { return Arrays.copyOf(a, a.length); }
}
