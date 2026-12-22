package uz.shaxmat.engine;

import java.io.InputStream;

/**
 * Small efficiently updatable neural network that evaluates a position: king bucket x 768 piece-square inputs
 * (seen from both sides, mirrored so that the own king is on files a-d) -> H neurons per side -> 1 output,
 * with 8 output weight sets chosen by the number of pieces.
 * Trained on Stockfish evaluations from the open Lichess database (tools/net). Integer arithmetic only.
 *
 * Two 16-bit neurons are packed in one int (value = hi * 65536 + lo), so one addition updates two neurons.
 * Accumulators are kept per search ply and updated from the nearest ply that is already known;
 * each one is tagged with the position it belongs to.
 */
public final class Net {
    private static final int QA = 181, QB = 64, SCALE = 300;
    private static final int PLIES = 80;

    // weights, shared by all searches
    private static int h;            // neurons per side
    private static int hw;           // ints per side (h / 2)
    private static int kb;           // king buckets
    private static int[] bias;
    private static int[] w;          // [bucket * 768 + feature] * hw
    private static int[][] out;      // [output bucket][2 * h]
    private static int[] outBias;
    private static boolean failed;

    private final int[][] accW = new int[PLIES][];
    private final int[][] accB = new int[PLIES][];
    private final int[] tagW = new int[PLIES];
    private final int[] tagB = new int[PLIES];
    private final boolean[] okW = new boolean[PLIES];
    private final boolean[] okB = new boolean[PLIES];
    private int root;

    /** Loads the weights when needed; false when they are missing or do not fit in memory. */
    public static boolean load() {
        if (w != null) return true;
        if (failed) return false;
        InputStream in = null;
        try {
            in = new Reader().getClass().getResourceAsStream("/net.bin");
            if (in == null) { failed = true; return false; }
            Reader r = new Reader();
            r.in = in;
            if (r.u8() != 0x4E || r.u8() != 1) { failed = true; return false; }
            int hh = r.u8(), kk = r.u8();
            int n = hh / 2;
            int[] bs = new int[n];
            r.packed(bs);
            int[] ww = new int[kk * 768 * n];
            r.packed(ww);
            int[][] oo = new int[8][2 * hh];
            for (int i = 0; i < 8; i++) for (int j = 0; j < 2 * hh; j++) oo[i][j] = r.val();
            int[] ob = new int[8];
            for (int i = 0; i < 8; i++) ob[i] = (r.u8() << 24) | (r.u8() << 16) | (r.u8() << 8) | r.u8();
            h = hh; hw = n; kb = kk;
            bias = bs; out = oo; outBias = ob; w = ww;
            return true;
        } catch (Throwable t) {
            w = null;
            failed = true;
            return false;
        } finally {
            if (in != null) {
                try { in.close(); } catch (Throwable t) { /* ignore */ }
            }
        }
    }

    private static final class Reader {
        InputStream in;
        private final byte[] buf = new byte[2048];
        private int pos, len;

        int u8() throws java.io.IOException {
            if (pos == len) {
                len = in.read(buf, 0, buf.length);
                pos = 0;
                if (len <= 0) { len = 0; throw new java.io.IOException(); }
            }
            return buf[pos++] & 255;
        }

        /** One value: a signed byte, or the escape 128 and a 16-bit value. */
        int val() throws java.io.IOException {
            int b = u8();
            if (b != 128) return (byte) b;
            int hi = u8();
            return (short) ((hi << 8) | u8());
        }

        void packed(int[] a) throws java.io.IOException {
            for (int i = 0; i < a.length; i++) {
                int lo = val();
                a[i] = (val() << 16) + lo;
            }
        }
    }

    public Net() {
        if (!load()) return;
        for (int i = 0; i < PLIES; i++) {
            accW[i] = new int[hw];
            accB[i] = new int[hw];
        }
    }

    /** Call before a search: the position becomes ply 0. */
    public void setRoot(Board b) {
        root = b.hisPly;
        for (int i = 0; i < PLIES; i++) { okW[i] = false; okB[i] = false; }
    }

    /** Mirror (0 or 7) and king bucket of a king square seen from its own side. */
    private static int kingKey(int k, int c) {
        int f = k & 7;
        int mir = f > 3 ? 7 : 0;
        if (kb == 1) return mir;
        int r = c == 0 ? k >> 4 : 7 - (k >> 4);
        f ^= mir;
        int bucket;
        if (kb == 2) bucket = r <= 1 ? 0 : 1;
        else if (kb == 3) bucket = r <= 1 ? (f <= 2 ? 0 : 1) : 2;
        else bucket = r == 0 ? (f <= 1 ? 0 : 1) : (r == 1 ? 2 : 3);
        return mir | (bucket << 3);
    }

    /** Offset in w[] of piece p on square s for perspective c with king key kk. */
    private static int feature(int p, int s, int c, int kk) {
        int r = s >> 4;
        if (c != 0) { r = 7 - r; p ^= 8; }
        return ((kk >> 3) * 768 + ((p >> 3) * 6 + (p & 7) - 1) * 64 + r * 8 + ((s & 7) ^ (kk & 7))) * hw;
    }

    private void refresh(Board b, int c, int kk, int[] a) {
        int n = hw;
        int[] ww = w;
        System.arraycopy(bias, 0, a, 0, n);
        for (int cc = 0; cc < 2; cc++) {
            int[] pl = b.plist[cc];
            for (int k = b.pcount[cc] - 1; k >= 0; k--) {
                int s = pl[k];
                int o = feature(b.sq[s], s, c, kk);
                for (int i = 0; i < n; i++) a[i] += ww[o + i];
            }
        }
    }

    /** Accumulator a of ply j from accumulator q of ply j - 1 for the move that led to ply j. */
    private static void step(Board b, int his, int c, int kk, int[] q, int[] a) {
        int m = b.uMove[his];
        int n = hw;
        if (m == 0) { System.arraycopy(q, 0, a, 0, n); return; }
        int[] ww = w;
        int fr = m & 127, to = (m >> 7) & 127, pr = (m >> 14) & 7, fl = (m >> 17) & 15;
        int p = b.uPiece[his];
        int us = p & 8;
        int o1 = feature(p, fr, c, kk);
        int o2 = feature(pr != 0 ? (pr | us) : p, to, c, kk);
        int cap = b.uCapt[his];
        if (cap != 0) {
            int cs = (fl & Board.F_EP) != 0 ? (us == 0 ? to - 16 : to + 16) : to;
            int o3 = feature(cap, cs, c, kk);
            for (int i = 0; i < n; i++) a[i] = q[i] - ww[o1 + i] + ww[o2 + i] - ww[o3 + i];
        } else {
            for (int i = 0; i < n; i++) a[i] = q[i] - ww[o1 + i] + ww[o2 + i];
            if ((fl & Board.F_CASTLE) != 0) {
                int r = Board.ROOK | us, base = to & 0x70;
                boolean ks = (to & 7) == 6;
                int o4 = feature(r, base + (ks ? 7 : 0), c, kk);
                int o5 = feature(r, base + (ks ? 5 : 3), c, kk);
                for (int i = 0; i < n; i++) a[i] += ww[o5 + i] - ww[o4 + i];
            }
        }
    }

    private int[] accumulator(Board b, int c) {
        int[][] acc = c == 0 ? accW : accB;
        int[] tag = c == 0 ? tagW : tagB;
        boolean[] ok = c == 0 ? okW : okB;
        int p = b.hisPly - root;
        int t = (int) (b.hash >>> 24);
        if (ok[p] && tag[p] == t) return acc[p];
        int kk = kingKey(b.king[c], c);
        int king = Board.KING | (c << 3);
        int q = p;
        boolean found = false;
        // nearest known ply before this one, unless the king changed its bucket on the way
        while (q > 0 && p - q < 6) {
            int his = root + q - 1;
            if (b.uPiece[his] == king && b.uMove[his] != 0 && kingKey(b.uMove[his] & 127, c) != kk) break;
            q--;
            if (ok[q] && tag[q] == (int) (b.hashHist[root + q] >>> 24)) { found = true; break; }
        }
        if (!found) {
            refresh(b, c, kk, acc[p]);
        } else {
            while (q < p) {
                step(b, root + q, c, kk, acc[q], acc[q + 1]);
                q++;
                ok[q] = true;
                tag[q] = q == p ? t : (int) (b.hashHist[root + q] >>> 24);
            }
        }
        ok[p] = true;
        tag[p] = t;
        return acc[p];
    }

    /** Evaluation in centipawns for the side to move. */
    public int evaluate(Board b) {
        int[] aw = accumulator(b, 0);
        int[] ab = accumulator(b, 1);
        int[] mine = b.side == 0 ? aw : ab;
        int[] other = b.side == 0 ? ab : aw;
        int bucket = (b.pcount[0] + b.pcount[1] - 1) >> 2;
        int[] o = out[bucket];
        int n = hw, sum = 0;
        for (int i = 0; i < n; i++) {
            int x = mine[i];
            int v = (short) x;
            if (v > 0) {
                if (v > QA) v = QA;
                sum += v * v * o[i + i];
            }
            v = (x + 0x8000) >> 16;
            if (v > 0) {
                if (v > QA) v = QA;
                sum += v * v * o[i + i + 1];
            }
        }
        int k = n + n;
        for (int i = 0; i < n; i++, k += 2) {
            int x = other[i];
            int v = (short) x;
            if (v > 0) {
                if (v > QA) v = QA;
                sum += v * v * o[k];
            }
            v = (x + 0x8000) >> 16;
            if (v > 0) {
                if (v > QA) v = QA;
                sum += v * v * o[k + 1];
            }
        }
        return (sum / QA + outBias[bucket]) / QB * SCALE / QA;
    }
}
