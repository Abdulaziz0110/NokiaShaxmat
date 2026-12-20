"""Converts lichess-org/chess-openings TSV files (CC0) to one UCI line per opening."""
import sys, chess, chess.pgn, io
out = []
for path in sys.argv[1:]:
    for i, row in enumerate(open(path, encoding='utf-8')):
        if i == 0: continue
        eco, name, pgn = row.rstrip('\n').split('\t')
        g = chess.pgn.read_game(io.StringIO(pgn))
        b = g.board(); ms = []
        for m in g.mainline_moves():
            ms.append(m.uci()); b.push(m)
        out.append(eco + '\t' + ' '.join(ms))
sys.stdout.write('\n'.join(out) + '\n')
