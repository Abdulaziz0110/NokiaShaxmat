import uz.shaxmat.engine.Board;
import uz.shaxmat.engine.Search;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Builds res/book.bin from openings.txt (lichess-org/chess-openings, CC0).
 * Every position of every theory line is checked by a deep search of the app's own engine:
 * theory moves that lose more than MARGIN against the engine's best move are dropped,
 * the engine's best move is always added, and each line is extended by EXT plies of engine play.
 *
 * File: int entry count, then entries (7 bytes, sorted by key): int key = (int)(hash >>> 32), short move = from64 | to64 << 6 | promo << 12, byte weight.
 *
 * usage (after ./build.sh; about one hour on two cores):
 *   javac -cp build/check -d build/bookgen tools/book/BookGen.java
 *   java -Xmx3g -cp build/check:build/bookgen BookGen tools/book/openings.txt res/book.bin 300000 4 2
 * openings.txt comes from tools/book/tsv2uci.py over the lichess-org/chess-openings a..e.tsv files.
 */
public class BookGen {
    static final int MARGIN = 30;

    static final class Node {
        final String path;            // uci moves from the start position
        final int ply;
        final LinkedHashMap<String, Integer> theory = new LinkedHashMap<>();
        int ext;                      // remaining extension plies after this node (leaves only)
        String best; int bestScore; boolean done;
        final LinkedHashMap<String, Integer> keep = new LinkedHashMap<>();
        Node(String path, int ply) { this.path = path; this.ply = ply; }
    }

    static final LinkedHashMap<Long, Node> nodes = new LinkedHashMap<>();

    static Board replay(String path) {
        Board b = new Board();
        if (!path.isEmpty()) for (String u : path.split(" ")) {
            int m = b.parseUci(u);
            if (m == 0 || !b.make(m)) throw new IllegalStateException("bad move " + u + " in " + path);
        }
        return b;
    }

    static Node node(Board b, String path, int ply) {
        Node n = nodes.get(b.hash);
        if (n == null) { n = new Node(path, ply); nodes.put(b.hash, n); }
        return n;
    }

    public static void main(String[] a) throws Exception {
        List<String> lines = Files.readAllLines(Paths.get(a[0]));
        String out = a[1];
        final int nodeLimit = Integer.parseInt(a[2]);
        final int ext = Integer.parseInt(a[3]);
        int threads = Integer.parseInt(a[4]);

        for (String l : lines) {
            String[] mv = l.split("\t")[1].split(" ");
            Board b = new Board();
            StringBuilder path = new StringBuilder();
            for (int i = 0; i < mv.length; i++) {
                Node n = node(b, path.toString().trim(), i);
                n.theory.merge(mv[i], 1, Integer::sum);
                int m = b.parseUci(mv[i]);
                if (m == 0 || !b.make(m)) throw new IllegalStateException(l);
                path.append(mv[i]).append(' ');
            }
            Node leaf = node(b, path.toString().trim(), mv.length);
            if (leaf.theory.isEmpty() && ext > leaf.ext) leaf.ext = ext;
        }
        System.out.println("theory positions: " + nodes.size());

        // evaluate in rounds: extension nodes are created while working
        int round = 0;
        while (true) {
            final List<Node> todo = new ArrayList<>();
            for (Node n : nodes.values()) if (!n.done) todo.add(n);
            if (todo.isEmpty()) break;
            System.out.println("round " + (round++) + ": " + todo.size() + " positions");
            final AtomicInteger next = new AtomicInteger();
            final List<Node[]> born = Collections.synchronizedList(new ArrayList<Node[]>());
            Thread[] ts = new Thread[threads];
            final long t0 = System.currentTimeMillis();
            for (int t = 0; t < threads; t++) {
                ts[t] = new Thread(() -> {
                    Search s = new Search(20);
                    while (true) {
                        int i = next.getAndIncrement();
                        if (i >= todo.size()) break;
                        Node n = todo.get(i);
                        analyse(s, n, nodeLimit);
                        if ((i + 1) % 200 == 0) System.out.println("  " + (i + 1) + "/" + todo.size() + " "
                                + (System.currentTimeMillis() - t0) / 1000 + "s");
                    }
                });
                ts[t].start();
            }
            for (Thread t : ts) t.join();
            // extensions: play the best move, the next position continues the line
            int added = 0;
            for (Node n : todo) {
                if (n.ext <= 0 || n.best == null) continue;
                if (Math.abs(n.bestScore) > 250) continue; // decided position: the search takes over
                Board b = replay(n.path);
                b.make(b.parseUci(n.best));
                String p = (n.path + " " + n.best).trim();
                Node c = nodes.get(b.hash);
                if (c == null) {
                    c = new Node(p, n.ply + 1); c.ext = n.ext - 1; nodes.put(b.hash, c); added++;
                } else if (c.ext < n.ext - 1) c.ext = n.ext - 1;
            }
            System.out.println("  extension positions added: " + added);
        }

        // write
        List<long[]> ent = new ArrayList<>();
        int posWith = 0, theoryDropped = 0, theoryKept = 0;
        for (Map.Entry<Long, Node> e : nodes.entrySet()) {
            Node n = e.getValue();
            if (n.keep.isEmpty()) continue;
            posWith++;
            Board b = replay(n.path);
            for (Map.Entry<String, Integer> k : n.keep.entrySet()) {
                int m = b.parseUci(k.getKey());
                int f = Board.from(m), to = Board.to(m);
                int code = ((f >> 4) * 8 + (f & 7)) | (((to >> 4) * 8 + (to & 7)) << 6) | (Board.promo(m) << 12);
                int key = (int) (e.getKey() >>> 32);
                ent.add(new long[]{key, code, Math.min(255, Math.max(1, k.getValue()))});
            }
            for (String t : n.theory.keySet()) if (n.keep.containsKey(t)) theoryKept++; else theoryDropped++;
        }
        ent.sort((x, y) -> x[0] != y[0] ? Long.compare(x[0], y[0]) : Long.compare(y[2], x[2]));
        try (DataOutputStream o = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(out)))) {
            o.writeInt(ent.size());
            for (long[] x : ent) { o.writeInt((int) x[0]); o.writeShort((int) x[1]); o.writeByte((int) x[2]); }
        }
        System.out.println("positions with moves: " + posWith + ", entries: " + ent.size()
                + ", theory moves kept " + theoryKept + " dropped " + theoryDropped);
        // human-readable dump for review
        try (PrintWriter w = new PrintWriter(out + ".txt")) {
            for (Node n : nodes.values()) if (!n.keep.isEmpty())
                w.println(n.path + "\t" + n.keep + "\tbest " + n.best + " " + n.bestScore);
        }
    }

    static void analyse(Search s, Node n, int nodeLimit) {
        Board b = replay(n.path);
        int[] l = new int[256];
        if (b.legalMoves(l) == 0) { n.done = true; return; }
        s.nodeLimit = nodeLimit;
        int bm = s.think(b, 1000000000, 60, 0, false);
        n.best = Board.moveToUci(bm);
        n.bestScore = s.bestScore;
        // engine move: always kept
        int theoryOfBest = n.theory.getOrDefault(n.best, 0);
        n.keep.put(n.best, 2 + 2 * theoryOfBest);
        for (Map.Entry<String, Integer> t : n.theory.entrySet()) {
            if (t.getKey().equals(n.best)) continue;
            Board c = replay(n.path);
            c.make(c.parseUci(t.getKey()));
            int[] l2 = new int[256];
            int sc;
            if (c.legalMoves(l2) == 0) sc = c.inCheck() ? Search.MATE : 0;
            else {
                s.nodeLimit = nodeLimit / 2;
                s.think(c, 1000000000, 60, 0, false);
                sc = -s.bestScore;
            }
            if (sc >= n.bestScore - MARGIN && sc >= -60) n.keep.put(t.getKey(), 2 * t.getValue());
        }
        n.done = true;
    }
}
