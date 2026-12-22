package uz.shaxmat.engine;

/**
 * Static evaluation: the neural network (Net) plus a few endgame rules it cannot learn from evaluations alone.
 * When the network does not fit in memory a simple material and centralization count is used instead.
 */
public final class Eval {
    /** Piece values for pruning decisions. */
    public static final int[] VALUE = {0, 100, 320, 330, 500, 950, 0, 0};
    /** Largest score the evaluation returns (below the mate scores). */
    private static final int LIMIT = 9000;

    private final Net net = new Net();
    private final boolean hasNet = Net.load();

    public void setRoot(Board b) {
        if (hasNet) net.setRoot(b);
    }

    /** Static evaluation from the side to move's point of view. */
    public int evaluate(Board b) {
        int v = hasNet ? net.evaluate(b) : simple(b);
        if (b.pcount[0] + b.pcount[1] <= 10) v = endgame(b, v);
        // fade towards a draw as the fifty-move counter grows
        if (b.half > 20) v = v * (220 - b.half) / 200;
        if (v > LIMIT) v = LIMIT;
        if (v < -LIMIT) v = -LIMIT;
        return v;
    }

    private static int material(Board b, int c) {
        int t = 0;
        int[] pl = b.plist[c];
        for (int i = b.pcount[c] - 1; i >= 0; i--) t += VALUE[b.sq[pl[i]] & 7];
        return t;
    }

    private static boolean hasPawn(Board b, int c) {
        int[] pl = b.plist[c];
        for (int i = b.pcount[c] - 1; i >= 0; i--) if ((b.sq[pl[i]] & 7) == Board.PAWN) return true;
        return false;
    }

    private static int endgame(Board b, int v) {
        int us = b.side, them = us ^ 1;
        int strong = v >= 0 ? us : them, weak = strong ^ 1;
        int ms = material(b, strong), mw = material(b, weak);
        int s = v >= 0 ? v : -v;
        if (!hasPawn(b, strong) && ms - mw < 400) {
            // a minor piece or the exchange up without pawns is usually not enough
            s /= 4;
        } else if (b.pcount[weak] == 1 && ms >= 500 && !hasPawn(b, strong)) {
            // drive the lone king to the edge and bring the own king closer
            int k = b.king[weak], o = b.king[strong];
            int f = k & 7, r = k >> 4;
            int ef = f < 4 ? 3 - f : f - 4, er = r < 4 ? 3 - r : r - 4;
            int df = f - (o & 7), dr = r - (o >> 4);
            if (df < 0) df = -df;
            if (dr < 0) dr = -dr;
            s = 1000 + ms + 20 * (ef + er) + 10 * (14 - df - dr);
        }
        return v >= 0 ? s : -s;
    }

    private static int simple(Board b) {
        int[] t = new int[2];
        for (int c = 0; c < 2; c++) {
            int[] pl = b.plist[c];
            for (int i = b.pcount[c] - 1; i >= 0; i--) {
                int s = pl[i], ty = b.sq[s] & 7;
                int f = s & 7, r = c == 0 ? s >> 4 : 7 - (s >> 4);
                int cf = f < 4 ? f : 7 - f;
                int cr = r < 4 ? r : 7 - r;
                t[c] += VALUE[ty];
                if (ty == Board.PAWN) t[c] += r * 5 + (r >= 2 ? cf * 4 : 0);
                else if (ty == Board.KING) t[c] -= (cf + cr) * 4;
                else t[c] += (cf + cr) * 5;
            }
        }
        return t[b.side] - t[b.side ^ 1] + 10;
    }
}
