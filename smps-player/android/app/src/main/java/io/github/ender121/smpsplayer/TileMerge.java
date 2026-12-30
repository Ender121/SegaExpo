package io.github.ender121.smpsplayer;

/** Orden «natural» de nombres de archivo al fusionar: 2 va antes que 10. */
final class TileMerge {
    private TileMerge() {}

    static int compareNames(String a, String b) {
        int i = 0, j = 0;
        while (i < a.length() && j < b.length()) {
            if (Character.isDigit(a.charAt(i)) && Character.isDigit(b.charAt(j))) {
                int i2 = i, j2 = j;
                while (i2 < a.length() && Character.isDigit(a.charAt(i2))) i2++;
                while (j2 < b.length() && Character.isDigit(b.charAt(j2))) j2++;
                int c = new java.math.BigInteger(a.substring(i, i2)).compareTo(new java.math.BigInteger(b.substring(j, j2)));
                if (c != 0) return c;
                i = i2; j = j2;
            } else {
                int c = Character.toLowerCase(a.charAt(i)) - Character.toLowerCase(b.charAt(j));
                if (c != 0) return c;
                i++; j++;
            }
        }
        return (a.length() - i) - (b.length() - j);
    }
}
