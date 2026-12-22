import uz.shaxmat.engine.*;

/** Desktop tests for the engine: perft, book legality, mate puzzles, self-play. */
public class EngineTest {
    static int fails = 0;

    static long perft(Board b, int d) {
        if (d == 0) return 1;
        int[] l = new int[256];
        int n = b.genMoves(l, 0, Board.GEN_ALL);
        long c = 0;
        for (int i = 0; i < n; i++) {
            if (!b.make(l[i])) continue;
            c += perft(b, d - 1);
            b.unmake();
        }
        return c;
    }

    static void check(String name, boolean ok) {
        System.out.println((ok ? "OK   " : "FAIL ") + name);
        if (!ok) fails++;
    }

    public static void main(String[] a) {
        String[][] P = {
            {"rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1", "5", "4865609"},
            {"r3k2r/p1ppqpb1/bn2pnp1/3PN3/1p2P3/2N2Q1p/PPPBBPPP/R3K2R w KQkq - 0 1", "4", "4085603"},
            {"8/2p5/3p4/KP5r/1R3p1k/8/4P1P1/8 w - - 0 1", "5", "674624"},
            {"r3k2r/Pppp1ppp/1b3nbN/nP6/BBP1P3/q4N2/Pp1P2PP/R2Q1RK1 w kq - 0 1", "4", "422333"},
            {"rnbq1k1r/pp1Pbppp/2p5/8/2B5/8/PPP1NnPP/RNBQK2R w KQ - 1 8", "4", "2103487"},
            {"r4rk1/1pp1qppp/p1np1n2/2b1p1B1/2B1P1b1/P1NP1N2/1PP1QPPP/R4RK1 w - - 0 10", "4", "3894594"},
        };
        Board b = new Board();
        for (int i = 0; i < P.length; i++) {
            b.setFen(P[i][0]);
            long h0 = b.hash;
            long t = System.currentTimeMillis();
            long n = perft(b, Integer.parseInt(P[i][1]));
            long ms = System.currentTimeMillis() - t;
            boolean restored = b.hash == h0;
            check("perft #" + i + " = " + n + " (" + ms + " ms)", n == Long.parseLong(P[i][2]) && restored);
        }

        // incremental state must equal a fresh recompute after random games
        java.util.Random r = new java.util.Random(7);
        boolean incOk = true, netOk = true, genOk = true;
        check("network loaded", Net.load());
        Eval inc = new Eval(), fresh = new Eval();
        for (int g = 0; g < 200 && incOk; g++) {
            b.setStart();
            int rootPly = 0;
            inc.setRoot(b);
            for (int ply = 0; ply < 160; ply++) {
                int[] l = new int[256];
                int n = b.legalMoves(l);
                if (n == 0) break;
                int[] all = new int[256], staged = new int[256];
                int na = b.genMoves(all, 0, Board.GEN_ALL);
                int ns = b.genMoves(staged, b.genMoves(staged, 0, Board.GEN_CAPTURES), Board.GEN_QUIETS);
                java.util.Arrays.sort(all, 0, na);
                java.util.Arrays.sort(staged, 0, ns);
                if (na != ns || !java.util.Arrays.equals(all, staged)) genOk = false;
                for (int i = 0; i < na; i++) if ((Board.flags(all[i]) & Board.F_CASTLE) == 0 && !b.isPseudoLegal(all[i])) genOk = false;
                if (ply - rootPly >= 60) { rootPly = ply; inc.setRoot(b); }
                b.make(l[r.nextInt(n)]);
                long h = b.hash;
                boolean chk = b.inCheck();
                if (r.nextInt(3) != 0) { // skip some plies: the network then updates over several moves
                    fresh.setRoot(b);
                    if (inc.evaluate(b) != fresh.evaluate(b)) netOk = false;
                }
                b.recompute();
                if (h != b.hash || chk != b.inCheck()) { incOk = false; break; }
            }
        }
        check("incremental hash and check flag consistent over 200 random games", incOk);
        check("incremental network output equals a fresh one", netOk);
        check("staged move generation equals full generation", genOk);
        b.setFen("rnb1kbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1");
        fresh.setRoot(b);
        check("network: queen up is worth " + fresh.evaluate(b), fresh.evaluate(b) > 500);

        // ponder hit: an unlimited search becomes a timed one and ends quickly with a legal move
        final Search ps = new Search(14);
        final Board pb = new Board();
        pb.setFen("r1bqkbnr/pppp1ppp/2n5/1B2p3/4P3/5N2/PPPP1PPP/RNBQK2R b KQkq - 3 3");
        final int[] got2 = new int[1];
        Thread pt = new Thread() { public void run() { got2[0] = ps.think(pb, 0, 60, 0, true); } };
        pt.start();
        long hit = 0;
        try {
            Thread.sleep(700);
            boolean running = pt.isAlive();
            hit = System.currentTimeMillis();
            ps.ponderHit(1000);
            pt.join(5000);
            hit = System.currentTimeMillis() - hit;
            int[] pl2 = new int[256];
            int pn = pb.legalMoves(pl2);
            boolean legal2 = false;
            for (int i = 0; i < pn; i++) if (pl2[i] == got2[0]) legal2 = true;
            check("ponder hit answered in " + hit + " ms, depth " + ps.depthReached, running && legal2 && hit < 450);
        } catch (InterruptedException e) { check("ponder hit", false); }

        // a stop or a ponder hit that comes before the search thread has started must not be lost
        for (int i = 0; i < 2; i++) {
            final Search es = new Search(12);
            es.prepare(0, true);
            if (i == 0) es.stop = true; else es.ponderHit(100);
            Thread et = new Thread() { public void run() { es.think(pb, 0, 60, 0, true); } };
            et.setDaemon(true);
            et.start();
            try { et.join(3000); } catch (InterruptedException e) { /* checked below */ }
            check(i == 0 ? "early stop is kept" : "early ponder hit is kept", !et.isAlive() && es.bestMove != 0);
            es.stop = true;
        }

        // lone king endings are won, not only evaluated as won
        String[] mates = {"8/8/8/3k4/8/8/8/R3K3 w - - 0 1", "8/8/8/3k4/8/8/8/3QK3 w - - 0 1", "8/8/4k3/8/8/8/8/2B1KB2 w - - 0 1"};
        for (int i = 0; i < mates.length; i++) {
            b.setFen(mates[i]);
            Search ms = new Search(16);
            ms.nodeLimit = 30000;
            int plies = 0;
            int[] l = new int[256];
            while (b.legalMoves(l) > 0 && b.half < 100 && plies < 120) {
                b.make(ms.think(b, 1000000, 60, 0, false));
                plies++;
            }
            check("lone king mated in " + plies + " plies", b.inCheck() && b.legalMoves(l) == 0);
        }

        // opening book: loads, and answers along the theory lines it was built from
        int bsize = Book.size();
        check("book loaded: " + bsize + " entries", bsize > 10000);
        int probes = 0, hits = 0;
        try {
            for (String line : java.nio.file.Files.readAllLines(java.nio.file.Paths.get("tools/book/openings.txt"))) {
                b.setStart();
                String[] mv = line.split("\t")[1].split(" ");
                for (String u : mv) {
                    Book.reset();
                    probes++;
                    if (Book.probe(b) != 0) hits++;
                    int m = b.parseUci(u);
                    if (m == 0) { hits = -1000000; break; }
                    b.make(m);
                }
            }
        } catch (java.io.IOException e) { hits = -1000000; }
        check("book answers " + hits + " of " + probes + " theory positions", hits >= probes * 95 / 100);
        Book.reset();

        // tactics
        Search s = new Search(18);
        String[][] T = {
            {"6k1/5ppp/8/8/8/8/5PPP/3R2K1 w - - 0 1", "d1d8", "mate in 1"},
            {"r1bqkb1r/pppp1ppp/2n2n2/4p2Q/2B1P3/8/PPPP1PPP/RNB1K1NR w KQkq - 4 4", "h5f7", "scholar mate"},
            {"2r3k1/p4p2/3Rp2p/1p2P1pK/8/1P4P1/P3Q2P/1q6 b - - 0 1", "b1g6", "WAC mate"},
            {"k7/8/1K6/8/8/8/8/7R w - - 0 1", "h1h8", "back rank"},
            {"r2qkbnr/ppp2ppp/2np4/4N3/2B1P1b1/2N5/PPPP1PPP/R1BbK2R w KQkq - 0 6", "c4f7", "Legal mate (Bxf7+)"},
            {"1k1r4/pp1b1R2/3q2pp/4p3/2B5/4Q3/PPP2B2/2K5 b - - 0 1", "d6d1", "BK.01 Qd1+"},
            {"r1b2rk1/2q1b1pp/p2ppn2/1p6/3QP3/1BN1B3/PPP3PP/R4RK1 w - - 0 1", "c3d5", "WAC Nd5"},
        };
        for (int i = 0; i < T.length; i++) {
            b.setFen(T[i][0]);
            int m = s.think(b, 4000, 60, 0, false);
            String got = Board.moveToUci(m);
            check("tactic " + T[i][2] + ": want " + T[i][1] + " got " + got + " d=" + s.depthReached
                    + " sc=" + s.bestScore + " n=" + s.nodes + " " + s.elapsedAtEnd() + "ms", got.equals(T[i][1]));
        }

        // speed
        b.setStart();
        s.clearHashAndHistory();
        s.think(b, 3000, 60, 0, false);
        System.out.println("INFO startpos 3s: depth " + s.depthReached + ", nodes " + s.nodes + ", nps "
                + (s.nodes * 1000L / Math.max(1, s.elapsedAtEnd())));

        // self play: legality and termination
        StringBuilder games = new StringBuilder();
        for (int g = 0; g < 6; g++) {
            b.setStart();
            StringBuilder ms = new StringBuilder();
            String res = "*";
            for (int ply = 0; ply < 300; ply++) {
                int[] l = new int[256];
                if (b.legalMoves(l) == 0) { res = b.inCheck() ? (b.side == 0 ? "0-1" : "1-0") : "1/2-1/2"; break; }
                if (b.half >= 100 || b.repetitionCount() >= 3 || b.insufficientMaterial()) { res = "1/2-1/2"; break; }
                int m = 0;
                if (ply == 0) Book.reset();
                m = Book.probe(b);
                if (m == 0) m = s.think(b, 60, 60, g % 2 == 0 ? 0 : 20, false);
                ms.append(Board.moveToUci(m)).append(' ');
                b.make(m);
            }
            games.append(res).append(' ').append(ms.toString().trim()).append('\n');
        }
        try {
            java.nio.file.Files.write(java.nio.file.Paths.get(a.length > 0 ? a[0] : "selfplay.txt"), games.toString().getBytes());
        } catch (Exception e) { e.printStackTrace(); }
        System.out.println(fails == 0 ? "ALL PASSED" : ("FAILURES: " + fails));
    }
}
