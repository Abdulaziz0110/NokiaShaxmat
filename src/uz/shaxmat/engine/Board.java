package uz.shaxmat.engine;

/**
 * 0x88 board. Square = rank * 16 + file, rank 0 = white's first rank.
 * Piece = type | (color << 3); type 1..6 = P N B R Q K; color 0 white, 1 black.
 * Only CLDC 1.1 APIs are used here.
 */
public final class Board {
    public static final int EMPTY = 0;
    public static final int PAWN = 1, KNIGHT = 2, BISHOP = 3, ROOK = 4, QUEEN = 5, KING = 6;
    public static final int WHITE = 0, BLACK = 1;

    public static final int F_CAPTURE = 1, F_EP = 2, F_CASTLE = 4, F_DOUBLE = 8;

    public static final int MAX_HIST = 1200;

    public final int[] sq = new int[128];
    public int side;
    public int castle;      // 1 WK, 2 WQ, 4 BK, 8 BQ
    public int ep = -1;
    public int half;
    public int fullMove = 1;
    public final int[] king = new int[2];
    /** Piece lists: squares of each colour's pieces (unordered), kept in step with sq[]. */
    public final int[][] plist = new int[2][16];
    public final int[] pcount = new int[2];
    private final int[] pidx = new int[128];
    public long hash;

    // undo / history
    public int hisPly;
    public final long[] hashHist = new long[MAX_HIST];
    final int[] uMove = new int[MAX_HIST];
    final int[] uCapt = new int[MAX_HIST];
    final int[] uPiece = new int[MAX_HIST]; // piece that moved, before promotion
    private final int[] uCastle = new int[MAX_HIST];
    private final int[] uEp = new int[MAX_HIST];
    private final int[] uHalf = new int[MAX_HIST];
    private final boolean[] uChk = new boolean[MAX_HIST];
    /** true when the side to move is in check; kept up to date by make/unmake */
    private boolean chk;

    // ---------- static tables ----------
    public static final int[] N_OFF = {33, 31, 18, 14, -33, -31, -18, -14};
    public static final int[] B_OFF = {15, 17, -15, -17};
    public static final int[] R_OFF = {1, -1, 16, -16};
    public static final int[] K_OFF = {1, -1, 16, -16, 15, 17, -15, -17};

    public static final long[] Z_PIECE = new long[16 * 128];
    public static final long[] Z_CASTLE = new long[16];
    public static final long[] Z_EP = new long[8];
    public static final long Z_SIDE;

    /** Step from square b towards square a, indexed by a - b + 119 (0 = not on one line). */
    static final int[] DIR = new int[240];
    /** true at a - b + 119 when a knight on b attacks a */
    static final boolean[] KN = new boolean[240];

    /** Piece codes (bit p) that could attack a from b on an empty board, indexed by a - b + 119. */
    static final int[] ATT = new int[240];

    /** castle-right mask per square: rights kept = castle & CASTLE_MASK[sq] */
    static final int[] CASTLE_MASK = new int[128];

    static {
        long s = 0x9E3779B97F4A7C15L;
        for (int i = 0; i < Z_PIECE.length; i++) { s = next(s); Z_PIECE[i] = s; }
        for (int i = 0; i < 16; i++) { s = next(s); Z_CASTLE[i] = s; }
        for (int i = 0; i < 8; i++) { s = next(s); Z_EP[i] = s; }
        s = next(s);
        Z_SIDE = s;
        for (int i = 0; i < 8; i++) {
            KN[119 + N_OFF[i]] = true;
            for (int k = 1; k < 8; k++) DIR[119 + K_OFF[i] * k] = K_OFF[i];
        }
        for (int i = 0; i < 8; i++) {
            int bn = (1 << KNIGHT) * 257, bq = (1 << QUEEN) * 257, bk = (1 << KING) * 257;
            int line = bq | (1 << (i < 4 ? ROOK : BISHOP)) * 257;
            ATT[119 + N_OFF[i]] |= bn;
            for (int k = 1; k < 8; k++) ATT[119 + K_OFF[i] * k] |= k == 1 ? line | bk : line;
        }
        ATT[119 + 15] |= 1 << PAWN;
        ATT[119 + 17] |= 1 << PAWN;
        ATT[119 - 15] |= 1 << (PAWN | 8);
        ATT[119 - 17] |= 1 << (PAWN | 8);
        for (int i = 0; i < 128; i++) CASTLE_MASK[i] = 15;
        CASTLE_MASK[0] = 15 & ~2;    // a1
        CASTLE_MASK[7] = 15 & ~1;    // h1
        CASTLE_MASK[4] = 15 & ~3;    // e1
        CASTLE_MASK[112] = 15 & ~8;  // a8
        CASTLE_MASK[119] = 15 & ~4;  // h8
        CASTLE_MASK[116] = 15 & ~12; // e8
    }

    private static long next(long x) {
        x ^= x << 13;
        x ^= x >>> 7;
        x ^= x << 17;
        return x;
    }

    // ---------- move encoding ----------
    public static int move(int from, int to, int promo, int flags) {
        return from | (to << 7) | (promo << 14) | (flags << 17);
    }
    public static int from(int m) { return m & 127; }
    public static int to(int m) { return (m >> 7) & 127; }
    public static int promo(int m) { return (m >> 14) & 7; }
    public static int flags(int m) { return (m >> 17) & 15; }

    public static int type(int p) { return p & 7; }
    public static int color(int p) { return p >> 3; }

    // ---------- setup ----------
    public Board() { setStart(); }

    public void setStart() {
        for (int i = 0; i < 128; i++) sq[i] = EMPTY;
        int[] back = {ROOK, KNIGHT, BISHOP, QUEEN, KING, BISHOP, KNIGHT, ROOK};
        for (int f = 0; f < 8; f++) {
            sq[f] = back[f];
            sq[16 + f] = PAWN;
            sq[96 + f] = PAWN | 8;
            sq[112 + f] = back[f] | 8;
        }
        side = WHITE;
        castle = 15;
        ep = -1;
        half = 0;
        fullMove = 1;
        hisPly = 0;
        recompute();
    }

    /** Recompute king squares, hash and incremental evaluation from scratch. */
    public void recompute() {
        rebuildLists();
        hash = 0;
        for (int s = 0; s < 128; s++) {
            if ((s & 0x88) != 0) continue;
            int p = sq[s];
            if (p == EMPTY) continue;
            int c = color(p);
            if (type(p) == KING) king[c] = s;
            hash ^= Z_PIECE[p * 128 + s];
        }
        if (side == BLACK) hash ^= Z_SIDE;
        hash ^= Z_CASTLE[castle];
        if (ep >= 0) hash ^= Z_EP[ep & 7];
        chk = attacked(king[side], side ^ 1);
    }

    public void copyFrom(Board o) {
        System.arraycopy(o.sq, 0, sq, 0, 128);
        side = o.side;
        castle = o.castle;
        ep = o.ep;
        half = o.half;
        chk = o.chk;
        fullMove = o.fullMove;
        king[0] = o.king[0];
        king[1] = o.king[1];
        System.arraycopy(o.plist[0], 0, plist[0], 0, 16);
        System.arraycopy(o.plist[1], 0, plist[1], 0, 16);
        pcount[0] = o.pcount[0];
        pcount[1] = o.pcount[1];
        System.arraycopy(o.pidx, 0, pidx, 0, 128);
        hash = o.hash;
        hisPly = o.hisPly;
        System.arraycopy(o.hashHist, 0, hashHist, 0, hisPly);
        System.arraycopy(o.uMove, 0, uMove, 0, hisPly);
        System.arraycopy(o.uCapt, 0, uCapt, 0, hisPly);
        System.arraycopy(o.uPiece, 0, uPiece, 0, hisPly);
        System.arraycopy(o.uCastle, 0, uCastle, 0, hisPly);
        System.arraycopy(o.uEp, 0, uEp, 0, hisPly);
        System.arraycopy(o.uHalf, 0, uHalf, 0, hisPly);
        System.arraycopy(o.uChk, 0, uChk, 0, hisPly);
    }

    /** Parse FEN. Returns false on malformed input (board then reset to start). */
    public boolean setFen(String fen) {
        try {
            for (int i = 0; i < 128; i++) sq[i] = EMPTY;
            int i = 0, r = 7, f = 0;
            int n = fen.length();
            while (i < n && fen.charAt(i) != ' ') {
                char ch = fen.charAt(i++);
                if (ch == '/') { r--; f = 0; continue; }
                if (ch >= '1' && ch <= '8') { f += ch - '0'; continue; }
                int t = "pnbrqk".indexOf(Character.toLowerCase(ch)) + 1;
                if (t <= 0) throw new IllegalArgumentException();
                int c = Character.isUpperCase(ch) ? 0 : 8;
                sq[r * 16 + f] = t | c;
                f++;
            }
            i++;
            side = fen.charAt(i) == 'w' ? WHITE : BLACK;
            i += 2;
            castle = 0;
            while (i < n && fen.charAt(i) != ' ') {
                char ch = fen.charAt(i++);
                if (ch == 'K') castle |= 1;
                else if (ch == 'Q') castle |= 2;
                else if (ch == 'k') castle |= 4;
                else if (ch == 'q') castle |= 8;
            }
            i++;
            ep = -1;
            if (i < n && fen.charAt(i) != '-') {
                ep = (fen.charAt(i + 1) - '1') * 16 + (fen.charAt(i) - 'a');
                i += 2;
            } else {
                i++;
            }
            half = 0;
            fullMove = 1;
            if (i < n) {
                i++;
                int j = fen.indexOf(' ', i);
                if (j < 0) j = n;
                half = Integer.parseInt(fen.substring(i, j));
                if (j < n) fullMove = Integer.parseInt(fen.substring(j + 1).trim());
            }
            hisPly = 0;
            recompute();
            return true;
        } catch (RuntimeException e) {
            setStart();
            return false;
        }
    }

    // ---------- attacks ----------
    public boolean attacked(int s, int by) {
        int[] bd = sq, pl = plist[by], at = ATT;
        for (int i = pcount[by] - 1; i >= 0; i--) {
            int a = pl[i];
            int x = s - a + 119;
            int p = bd[a];
            if ((at[x] >> p & 1) == 0) continue;
            int t = p & 7;
            if (t < BISHOP || t == KING) return true;
            int d = DIR[x];
            int q = a + d;
            while (q != s && bd[q] == EMPTY) q += d;
            if (q == s) return true;
        }
        return false;
    }

    public boolean inCheck() { return chk; }

    /** The first piece seen from square k in direction d is a slider of colour 'by' moving along d. */
    private boolean sliderFrom(int k, int d, int by) {
        int t = k + d;
        while ((t & 0x88) == 0) {
            int p = sq[t];
            if (p != EMPTY) {
                if (p >> 3 != by) return false;
                int ty = p & 7;
                if (ty == QUEEN) return true;
                boolean straight = d == 1 || d == -1 || d == 16 || d == -16;
                return ty == (straight ? ROOK : BISHOP);
            }
            t += d;
        }
        return false;
    }

    /** After a move of piece p (already on 'to', 'fr' empty): does it attack the enemy king on k? */
    private boolean moveChecks(int p, int fr, int to, int k, int us) {
        int i = k - to + 119;
        int ty = p & 7;
        if (ty == PAWN) {
            int df = k - to;
            if (us == WHITE ? (df == 15 || df == 17) : (df == -15 || df == -17)) return true;
        } else if (ty == KNIGHT) {
            if (KN[i]) return true;
        } else if (ty != KING) {
            int d = DIR[i];
            if (d != 0) {
                boolean straight = d == 1 || d == -1 || d == 16 || d == -16;
                if (ty == QUEEN || ty == (straight ? ROOK : BISHOP)) {
                    int t = to + d;
                    while (t != k && sq[t] == EMPTY) t += d;
                    if (t == k) return true;
                }
            }
        }
        // discovered check through the square just left
        int d = DIR[fr - k + 119];
        return d != 0 && sliderFrom(k, d, us);
    }

    // ---------- static exchange evaluation ----------
    /** Piece values for exchange evaluation. */
    public static final int[] SEE_VAL = {0, 100, 320, 330, 500, 950, 10000, 0};
    private final int[] seeGain = new int[40];
    private final int[] seeSq = new int[40];
    private final int[] seePc = new int[40];

    /** Square of the least valuable piece of colour 'by' attacking s (with current occupancy), or -1. */
    private int leastAttacker(int s, int by) {
        int[] bd = sq, pl = plist[by], at = ATT;
        int best = -1, bestType = 7;
        for (int i = pcount[by] - 1; i >= 0; i--) {
            int a = pl[i];
            int x = s - a + 119;
            int p = bd[a]; // 0 when see() has taken the piece off the board
            if ((at[x] >> p & 1) == 0) continue;
            int t = p & 7;
            if (t >= bestType) continue;
            if (t >= BISHOP && t <= QUEEN) {
                int d = DIR[x];
                int q = a + d;
                while (q != s && bd[q] == EMPTY) q += d;
                if (q != s) continue;
            }
            best = a;
            if (t == PAWN) return a;
            bestType = t;
        }
        return best;
    }

    /**
     * Static exchange evaluation of move m for the side to move: material balance (centipawns) of the
     * capture sequence on the target square when both sides always recapture with their cheapest piece.
     * Quiet moves give 0 or a negative value when the moved piece can be won.
     */
    public int see(int m) {
        int fr = (m & 127), to = (m >> 7 & 127), fl = (m >> 17 & 15), pr = (m >> 14 & 7);
        int mover = sq[fr];
        if (mover == EMPTY) return 0;
        int us = (mover >> 3);
        int n = 0;
        int victim = (fl & F_EP) != 0 ? PAWN : (sq[to] & 7);
        seeGain[0] = SEE_VAL[victim];
        int attackerVal = SEE_VAL[(mover & 7)];
        if (pr != 0) {
            seeGain[0] += SEE_VAL[pr] - SEE_VAL[PAWN];
            attackerVal = SEE_VAL[pr];
        }
        // take the moving piece (and an en-passant victim) off the board
        seeSq[n] = fr; seePc[n] = mover; n++; sq[fr] = EMPTY;
        if ((fl & F_EP) != 0) {
            int cs = us == WHITE ? to - 16 : to + 16;
            seeSq[n] = cs; seePc[n] = sq[cs]; n++; sq[cs] = EMPTY;
        }
        int origTo = sq[to];
        int side2 = us ^ 1;
        int d = 0;
        while (true) {
            d++;
            seeGain[d] = attackerVal - seeGain[d - 1];
            int g = -seeGain[d - 1];
            if ((g > seeGain[d] ? g : seeGain[d]) < 0) break;
            int a = leastAttacker(to, side2);
            if (a < 0) break;
            int ap = sq[a];
            if ((ap & 7) == KING && leastAttacker(to, side2 ^ 1) >= 0) break; // king cannot capture into a defended square
            attackerVal = SEE_VAL[(ap & 7)];
            seeSq[n] = a; seePc[n] = ap; n++; sq[a] = EMPTY;
            side2 ^= 1;
            if (d >= 30) break;
        }
        while (--d > 0) {
            int g = -seeGain[d - 1];
            seeGain[d - 1] = -(g > seeGain[d] ? g : seeGain[d]);
        }
        while (n > 0) { n--; sq[seeSq[n]] = seePc[n]; }
        sq[to] = origTo;
        return seeGain[0];
    }


    // ---------- move generation (pseudo-legal) ----------
    public static final int GEN_ALL = 3, GEN_CAPTURES = 1, GEN_QUIETS = 2;

    /**
     * Appends moves to list starting at index n; returns new end.
     * GEN_CAPTURES: captures and queen promotions. GEN_QUIETS: everything else. GEN_ALL: both.
     */
    public int genMoves(int[] list, int n, int mode) {
        int us = side, them = us ^ 1;
        boolean caps = (mode & GEN_CAPTURES) != 0, quiets = (mode & GEN_QUIETS) != 0;
        int[] pl = plist[us];
        int cnt = pcount[us];
        int[] bd = sq;
        for (int k = 0; k < cnt; k++) {
            int s = pl[k];
            int t = bd[s] & 7;
            if (t == PAWN) {
                n = genPawn(list, n, s, us, caps, quiets);
                continue;
            }
            if (t == KNIGHT || t == KING) {
                int[] off = t == KNIGHT ? N_OFF : K_OFF;
                for (int i = 0; i < 8; i++) {
                    int to = s + off[i];
                    if ((to & 0x88) != 0) continue;
                    int q = bd[to];
                    if (q == EMPTY) {
                        if (quiets) list[n++] = s | (to << 7);
                    } else if (caps && (q >> 3) == them) {
                        list[n++] = s | (to << 7) | (F_CAPTURE << 17);
                    }
                }
                if (quiets && t == KING && castle != 0) n = genCastle(list, n, us);
                continue;
            }
            int i1 = t == ROOK ? 4 : 8;
            for (int i = t == BISHOP ? 4 : 0; i < i1; i++) {
                int d = K_OFF[i];
                int to = s + d;
                while ((to & 0x88) == 0) {
                    int q = bd[to];
                    if (q == EMPTY) {
                        if (quiets) list[n++] = s | (to << 7);
                    } else {
                        if (caps && (q >> 3) == them) list[n++] = s | (to << 7) | (F_CAPTURE << 17);
                        break;
                    }
                    to += d;
                }
            }
        }
        return n;
    }

    private int genPawn(int[] list, int n, int s, int us, boolean caps, boolean quiets) {
        int dir = us == WHITE ? 16 : -16;
        int t = s + dir;
        boolean promo = us == WHITE ? t >= 112 : t < 16;
        if (sq[t] == EMPTY) {
            if (promo) {
                n = addPromotions(list, n, s, t, 0, caps, quiets);
            } else if (quiets) {
                list[n++] = s | (t << 7);
                if ((s >> 4) == (us == WHITE ? 1 : 6) && sq[t + dir] == EMPTY) {
                    list[n++] = s | ((t + dir) << 7) | (F_DOUBLE << 17);
                }
            }
        }
        for (int k = -1; k <= 1; k += 2) {
            int c = t + k;
            if ((c & 0x88) != 0) continue;
            int q = sq[c];
            if (q != EMPTY) {
                if ((q >> 3) == us) continue;
                if (promo) n = addPromotions(list, n, s, c, F_CAPTURE, caps, quiets);
                else if (caps) list[n++] = s | (c << 7) | (F_CAPTURE << 17);
            } else if (c == ep && caps) {
                list[n++] = s | (c << 7) | ((F_CAPTURE | F_EP) << 17);
            }
        }
        return n;
    }

    private static int addPromotions(int[] list, int n, int s, int t, int flags, boolean caps, boolean quiets) {
        if (caps) list[n++] = move(s, t, QUEEN, flags);
        if (quiets) {
            list[n++] = move(s, t, KNIGHT, flags);
            list[n++] = move(s, t, ROOK, flags);
            list[n++] = move(s, t, BISHOP, flags);
        }
        return n;
    }

    /** Is m (a legal move of some other position, e.g. from the hash table) pseudo-legal here? Castling: no. */
    public boolean isPseudoLegal(int m) {
        int fr = m & 127, to = (m >> 7) & 127, pr = (m >> 14) & 7, fl = (m >> 17) & 15;
        if (((fr | to) & 0x88) != 0 || (fl & F_CASTLE) != 0) return false;
        int p = sq[fr], q = sq[to];
        if (p == EMPTY || (p >> 3) != side) return false;
        int t = p & 7;
        if (t == PAWN) {
            int dir = side == WHITE ? 16 : -16;
            boolean last = side == WHITE ? to >= 112 : to < 16;
            if (last != (pr != 0)) return false;
            if ((fl & F_CAPTURE) == 0) {
                if (q != EMPTY) return false;
                if ((fl & F_DOUBLE) != 0) {
                    return to == fr + 2 * dir && (fr >> 4) == (side == WHITE ? 1 : 6) && sq[fr + dir] == EMPTY;
                }
                return to == fr + dir;
            }
            int df = to - fr - dir;
            if (df != 1 && df != -1) return false;
            if ((fl & F_EP) != 0) return to == ep && q == EMPTY;
            return q != EMPTY && (q >> 3) != side;
        }
        if (pr != 0 || (fl & ~F_CAPTURE) != 0) return false;
        if (((fl & F_CAPTURE) != 0) != (q != EMPTY)) return false;
        if (q != EMPTY && (q >> 3) == side) return false;
        int x = to - fr + 119;
        if ((ATT[x] >> p & 1) == 0) return false;
        if (t == KNIGHT || t == KING) return true;
        int d = DIR[x];
        int s = fr + d;
        while (s != to) {
            if (sq[s] != EMPTY) return false;
            s += d;
        }
        return true;
    }

    private int genCastle(int[] list, int n, int us) {
        if (us == WHITE) {
            if ((castle & 1) != 0 && sq[5] == EMPTY && sq[6] == EMPTY && sq[7] == ROOK
                    && !attacked(4, BLACK) && !attacked(5, BLACK) && !attacked(6, BLACK))
                list[n++] = move(4, 6, 0, F_CASTLE);
            if ((castle & 2) != 0 && sq[3] == EMPTY && sq[2] == EMPTY && sq[1] == EMPTY && sq[0] == ROOK
                    && !attacked(4, BLACK) && !attacked(3, BLACK) && !attacked(2, BLACK))
                list[n++] = move(4, 2, 0, F_CASTLE);
        } else {
            if ((castle & 4) != 0 && sq[117] == EMPTY && sq[118] == EMPTY && sq[119] == (ROOK | 8)
                    && !attacked(116, WHITE) && !attacked(117, WHITE) && !attacked(118, WHITE))
                list[n++] = move(116, 118, 0, F_CASTLE);
            if ((castle & 8) != 0 && sq[115] == EMPTY && sq[114] == EMPTY && sq[113] == EMPTY && sq[112] == (ROOK | 8)
                    && !attacked(116, WHITE) && !attacked(115, WHITE) && !attacked(114, WHITE))
                list[n++] = move(116, 114, 0, F_CASTLE);
        }
        return n;
    }

    // ---------- make / unmake ----------
    private void addPiece(int s) {
        int c = (sq[s] >> 3);
        int k = pcount[c]++;
        plist[c][k] = s;
        pidx[s] = k;
    }

    private void delPiece(int s) {
        int c = (sq[s] >> 3);
        int k = pidx[s];
        int last = plist[c][--pcount[c]];
        plist[c][k] = last;
        pidx[last] = k;
    }

    /** Rebuilds the piece lists from sq[] (after setting up a position). */
    private void rebuildLists() {
        pcount[0] = 0;
        pcount[1] = 0;
        for (int s = 0; s < 128; s++) {
            if ((s & 0x88) != 0) { s += 7; continue; }
            if (sq[s] != EMPTY) addPiece(s);
        }
    }

    private void put(int s, int p) {
        sq[s] = p;
        addPiece(s);
        hash ^= Z_PIECE[p * 128 + s];
    }

    private void remove(int s) {
        int p = sq[s];
        delPiece(s);
        sq[s] = EMPTY;
        hash ^= Z_PIECE[p * 128 + s];
    }

    /** Makes a pseudo-legal move. Returns false (and undoes it) if it leaves own king in check. */
    public boolean make(int m) {
        int fr = (m & 127), to = (m >> 7 & 127), fl = (m >> 17 & 15), pr = (m >> 14 & 7);
        int us = side;
        hashHist[hisPly] = hash;
        uMove[hisPly] = m;
        uCastle[hisPly] = castle;
        uEp[hisPly] = ep;
        uHalf[hisPly] = half;
        boolean wasChk = chk;
        uChk[hisPly] = wasChk;

        int p = sq[fr];
        uPiece[hisPly] = p;
        int capt = EMPTY;
        if ((fl & F_EP) != 0) {
            int cs = us == WHITE ? to - 16 : to + 16;
            capt = sq[cs];
            remove(cs);
        } else if (sq[to] != EMPTY) {
            capt = sq[to];
            remove(to);
        }
        uCapt[hisPly] = capt;
        hisPly++;

        remove(fr);
        put(to, pr != 0 ? (pr | (us << 3)) : p);

        if ((fl & F_CASTLE) != 0) {
            if (to == 6) { remove(7); put(5, ROOK); }
            else if (to == 2) { remove(0); put(3, ROOK); }
            else if (to == 118) { remove(119); put(117, ROOK | 8); }
            else if (to == 114) { remove(112); put(115, ROOK | 8); }
        }
        if ((p & 7) == KING) king[us] = to;

        hash ^= Z_CASTLE[castle];
        castle &= CASTLE_MASK[fr] & CASTLE_MASK[to];
        hash ^= Z_CASTLE[castle];

        if (ep >= 0) hash ^= Z_EP[ep & 7];
        ep = -1;
        if ((fl & F_DOUBLE) != 0) {
            ep = us == WHITE ? fr + 16 : fr - 16;
            hash ^= Z_EP[ep & 7];
        }

        if ((p & 7) == PAWN || capt != EMPTY) half = 0; else half++;
        if (us == BLACK) fullMove++;
        side = us ^ 1;
        hash ^= Z_SIDE;

        // own king: only a king move, en passant, an evasion or a move off a line with the king can expose it
        int k = king[us];
        boolean bad;
        if (wasChk || k == to || (fl & F_EP) != 0) {
            bad = attacked(k, side);
        } else {
            int d = DIR[fr - k + 119];
            bad = d != 0 && sliderFrom(k, d, side);
        }
        if (bad) {
            unmake();
            return false;
        }
        k = king[side];
        if ((fl & (F_EP | F_CASTLE)) != 0) chk = attacked(k, us);
        else chk = moveChecks(sq[to], fr, to, k, us);
        return true;
    }

    private void unmoveRook(int now, int home) {
        int r = sq[now];
        delPiece(now);
        sq[now] = EMPTY;
        sq[home] = r;
        addPiece(home);
    }

    public void unmake() {
        hisPly--;
        int m = uMove[hisPly];
        int fr = (m & 127), to = (m >> 7 & 127), fl = (m >> 17 & 15), pr = (m >> 14 & 7);
        side ^= 1;
        int us = side;
        if (us == BLACK) fullMove--;

        int moved = sq[to];
        delPiece(to);
        sq[to] = EMPTY;
        int orig = pr != 0 ? (PAWN | (us << 3)) : moved;
        sq[fr] = orig;
        addPiece(fr);
        if ((orig & 7) == KING) king[us] = fr;

        int capt = uCapt[hisPly];
        if (capt != EMPTY) {
            int cs = (fl & F_EP) != 0 ? (us == WHITE ? to - 16 : to + 16) : to;
            sq[cs] = capt;
            addPiece(cs);
        }
        if ((fl & F_CASTLE) != 0) {
            if (to == 6) { unmoveRook(5, 7); }
            else if (to == 2) { unmoveRook(3, 0); }
            else if (to == 118) { unmoveRook(117, 119); }
            else if (to == 114) { unmoveRook(115, 112); }
        }
        castle = uCastle[hisPly];
        ep = uEp[hisPly];
        half = uHalf[hisPly];
        chk = uChk[hisPly];
        hash = hashHist[hisPly];
    }

    public void makeNull() {
        hashHist[hisPly] = hash;
        uMove[hisPly] = 0;
        uPiece[hisPly] = EMPTY;
        uCastle[hisPly] = castle;
        uEp[hisPly] = ep;
        uHalf[hisPly] = half;
        uCapt[hisPly] = EMPTY;
        hisPly++;
        if (ep >= 0) hash ^= Z_EP[ep & 7];
        ep = -1;
        half++;
        side ^= 1;
        hash ^= Z_SIDE;
    }

    public void unmakeNull() {
        hisPly--;
        side ^= 1;
        ep = uEp[hisPly];
        half = uHalf[hisPly];
        hash = hashHist[hisPly];
    }

    public int lastMove() { return hisPly > 0 ? uMove[hisPly - 1] : 0; }

    /** Repetition of the current position since the last irreversible move. */
    public boolean isRepetition() {
        int lim = hisPly - half;
        if (lim < 0) lim = 0;
        for (int i = hisPly - 4; i >= lim; i -= 2) {
            if (hashHist[i] == hash) return true;
        }
        return false;
    }

    public int repetitionCount() {
        int cnt = 1;
        int lim = hisPly - half;
        if (lim < 0) lim = 0;
        for (int i = hisPly - 2; i >= lim; i -= 2) {
            if (hashHist[i] == hash) cnt++;
        }
        return cnt;
    }

    /** Legal moves into list; returns count. */
    public int legalMoves(int[] list) {
        int[] tmp = new int[256];
        int n = genMoves(tmp, 0, GEN_ALL);
        int k = 0;
        for (int i = 0; i < n; i++) {
            if (make(tmp[i])) {
                unmake();
                list[k++] = tmp[i];
            }
        }
        return k;
    }

    public boolean hasNonPawnMaterial(int c) {
        int[] pl = plist[c];
        for (int i = pcount[c] - 1; i >= 0; i--) {
            int t = sq[pl[i]] & 7;
            if (t != PAWN && t != KING) return true;
        }
        return false;
    }

    public boolean insufficientMaterial() {
        int minors = 0;
        int bishopColorMask = 0;
        for (int s = 0; s < 128; s++) {
            if ((s & 0x88) != 0) { s += 7; continue; }
            int p = sq[s];
            if (p == EMPTY) continue;
            int t = type(p);
            if (t == KING) continue;
            if (t == PAWN || t == ROOK || t == QUEEN) return false;
            minors++;
            if (t == BISHOP) bishopColorMask |= 1 << (((s >> 4) + (s & 7)) & 1);
            else bishopColorMask |= 4;
        }
        if (minors <= 1) return true;
        // only bishops, all on one square color
        return (bishopColorMask == 1 || bishopColorMask == 2);
    }

    // ---------- notation ----------
    public static String sqName(int s) {
        char[] c = new char[2];
        c[0] = (char) ('a' + (s & 7));
        c[1] = (char) ('1' + (s >> 4));
        return new String(c);
    }

    public static String moveToUci(int m) {
        StringBuffer b = new StringBuffer(5);
        b.append(sqName(from(m)));
        b.append(sqName(to(m)));
        int pr = promo(m);
        if (pr != 0) b.append(" pnbrqk".charAt(pr));
        return b.toString();
    }

    /** Finds the legal move matching a UCI string, or 0. */
    public int parseUci(String u) {
        if (u == null || u.length() < 4) return 0;
        int fr = (u.charAt(1) - '1') * 16 + (u.charAt(0) - 'a');
        int to = (u.charAt(3) - '1') * 16 + (u.charAt(2) - 'a');
        int pr = 0;
        if (u.length() > 4) pr = " pnbrqk".indexOf(u.charAt(4));
        int[] l = new int[256];
        int n = legalMoves(l);
        for (int i = 0; i < n; i++) {
            int m = l[i];
            if (from(m) == fr && to(m) == to && promo(m) == (pr < 0 ? 0 : pr)) return m;
        }
        return 0;
    }

    /** Standard algebraic notation of a legal move in the current position. */
    public String toSan(int m) {
        StringBuffer b = new StringBuffer(8);
        int fr = from(m), to = to(m), fl = flags(m);
        int p = sq[fr];
        int t = type(p);
        if ((fl & F_CASTLE) != 0) {
            b.append((to & 7) == 6 ? "O-O" : "O-O-O");
        } else {
            if (t == PAWN) {
                if ((fl & F_CAPTURE) != 0) {
                    b.append((char) ('a' + (fr & 7)));
                    b.append('x');
                }
                b.append(sqName(to));
                if (promo(m) != 0) {
                    b.append('=');
                    b.append(" PNBRQK".charAt(promo(m)));
                }
            } else {
                b.append(" PNBRQK".charAt(t));
                int[] l = new int[256];
                int n = legalMoves(l);
                boolean amb = false, sameFile = false, sameRank = false;
                for (int i = 0; i < n; i++) {
                    int o = l[i];
                    if (o == m || to(o) != to) continue;
                    if (sq[from(o)] != p) continue;
                    amb = true;
                    if ((from(o) & 7) == (fr & 7)) sameFile = true;
                    if ((from(o) >> 4) == (fr >> 4)) sameRank = true;
                }
                if (amb) {
                    if (!sameFile) b.append((char) ('a' + (fr & 7)));
                    else if (!sameRank) b.append((char) ('1' + (fr >> 4)));
                    else b.append(sqName(fr));
                }
                if ((fl & F_CAPTURE) != 0) b.append('x');
                b.append(sqName(to));
            }
        }
        if (make(m)) {
            if (inCheck()) {
                int[] l = new int[256];
                b.append(legalMoves(l) == 0 ? '#' : '+');
            }
            unmake();
        }
        return b.toString();
    }
}
