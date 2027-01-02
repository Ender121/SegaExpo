package io.github.ender121.smpsplayer;

/** Revisión rápida de una ROM de Mega Drive recién compilada (vectores, cabecera, tamaño del código). */
final class RomCheck {
    private RomCheck() {}

    private static long u32(byte[] d, int o) { return o + 3 < d.length ? ((d[o] & 255L) << 24) | ((d[o + 1] & 255) << 16) | ((d[o + 2] & 255) << 8) | (d[o + 3] & 255) : -1; }

    /** Devuelve un informe de varias líneas; las que empiezan por "AVISO" son problemas probables. */
    static String report(byte[] d, int codeLen) {
        StringBuilder sb = new StringBuilder();
        sb.append("Código enlazado: ").append(codeLen).append(" bytes (ROM final ").append(d.length).append(")\n");
        long sp = u32(d, 0), pc = u32(d, 4);
        sb.append(String.format("Pila inicial $%08X, entrada $%08X\n", sp, pc));
        if (codeLen < 0x400) sb.append("AVISO: casi no hay código (¿el enlazador descartó main?)\n");
        if (pc < 0x200 || pc >= codeLen) sb.append("AVISO: el punto de entrada está fuera del código\n");
        String h = d.length >= 0x110 ? new String(d, 0x100, 16) : "";
        sb.append("Cabecera: «").append(h.trim()).append("»\n");
        if (!h.startsWith("SEGA")) sb.append("AVISO: falta «SEGA» en $100 (el TMSS de consolas reales lo exige)\n");
        int bad = 0;
        for (int v = 8; v < 0x100; v += 4) { long a = u32(d, v); if (a >= codeLen && a < 0xE00000L && a != 0) bad++; }
        if (bad > 0) sb.append("AVISO: ").append(bad).append(" vectores apuntan fuera de la ROM\n");
        return sb.toString();
    }
}
