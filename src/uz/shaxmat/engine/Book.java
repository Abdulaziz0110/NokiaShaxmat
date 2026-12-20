package uz.shaxmat.engine;

import java.io.InputStream;
import java.util.Random;

/**
 * Opening book read from the /book.bin resource: positions from about 3,900 named theory lines
 * (lichess-org/chess-openings) checked and extended by deep searches of this engine (tools/book/BookGen.java).
 * Lookup is by position, so move-order transpositions are found too.
 * File: int count, then count entries of 7 bytes sorted by key:
 * int key (upper 32 bits of the position hash), short move (from64 | to64 << 6 | promo << 12), byte weight.
 */
public final class Book {
    private Book() {}

    private static byte[] data;
    private static int count;
    private static boolean failed;
    private static int misses;
    private static final Random RND = new Random();

    /** Loads the book if needed; false when it is missing. */
    private static boolean load() {
        if (data != null) return true;
        if (failed) return false;
        InputStream in = null;
        try {
            in = new Book().getClass().getResourceAsStream("/book.bin");
            if (in == null) { failed = true; return false; }
            byte[] h = new byte[4];
            readFully(in, h, 4);
            int n = ((h[0] & 255) << 24) | ((h[1] & 255) << 16) | ((h[2] & 255) << 8) | (h[3] & 255);
            if (n <= 0 || n > 200000) { failed = true; return false; }
            byte[] d = new byte[n * 7];
            readFully(in, d, d.length);
            data = d;
            count = n;
            return true;
        } catch (Throwable t) {
            data = null;
            failed = true;
            return false;
        } finally {
            if (in != null) {
                try { in.close(); } catch (Throwable t) { /* ignore */ }
            }
        }
    }

    private static void readFully(InputStream in, byte[] b, int len) throws java.io.IOException {
        int off = 0;
        while (off < len) {
            int r = in.read(b, off, len - off);
            if (r <= 0) throw new java.io.IOException();
            off += r;
        }
    }

    private static int keyAt(int i) {
        int o = i * 7;
        return ((data[o] & 255) << 24) | ((data[o + 1] & 255) << 16) | ((data[o + 2] & 255) << 8) | (data[o + 3] & 255);
    }

    /** Call when a new game starts: the book is used again from the first move. */
    public static void reset() {
        misses = 0;
    }

    /** Number of entries (loads the book), 0 when it is missing. */
    public static int size() {
        return load() ? count : 0;
    }

    /**
     * A book move for the position, or 0. After three misses in a row the book is freed
     * (the game has left theory) until reset() is called.
     */
    public static int probe(Board b) {
        if (misses >= 3) return 0;
        if (!load()) return 0;
        int key = (int) (b.hash >>> 32);
        int lo = 0, hi = count - 1, first = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            int k = keyAt(mid);
            if (k < key) lo = mid + 1;
            else { if (k == key) first = mid; hi = mid - 1; }
        }
        int move = 0;
        if (first >= 0) {
            int[] legal = new int[256];
            int n = b.legalMoves(legal);
            int[] cand = new int[16];
            int[] w = new int[16];
            int c = 0, total = 0;
            for (int i = first; i < count && c < 16 && keyAt(i) == key; i++) {
                int o = i * 7;
                int code = ((data[o + 4] & 255) << 8) | (data[o + 5] & 255);
                int f64 = code & 63, t64 = (code >> 6) & 63, pr = (code >> 12) & 7;
                int from = (f64 >> 3) * 16 + (f64 & 7), to = (t64 >> 3) * 16 + (t64 & 7);
                for (int j = 0; j < n; j++) {
                    int m = legal[j];
                    if (Board.from(m) == from && Board.to(m) == to && Board.promo(m) == pr) {
                        // never repeat a position from the book: the search decides about draws
                        b.make(m);
                        boolean rep = b.isRepetition();
                        b.unmake();
                        if (rep) break;
                        cand[c] = m;
                        w[c] = data[o + 6] & 255;
                        total += w[c];
                        c++;
                        break;
                    }
                }
            }
            if (c > 0) {
                int r = RND.nextInt(total);
                int i = 0;
                while (r >= w[i]) { r -= w[i]; i++; }
                move = cand[i];
            }
        }
        if (move == 0) {
            misses++;
            if (misses >= 3) data = null; // free the memory, out of book
        } else {
            misses = 0;
        }
        return move;
    }
}
