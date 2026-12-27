"""Generate practice continuations for short catalog lines.

Usage: python scripts/extend-openings.py /path/to/stockfish
Requires python-chess 1.11.2. The checked-in continuations use Stockfish 18.
"""
import argparse
from pathlib import Path

import chess
import chess.engine

ASSETS = Path(__file__).resolve().parents[1] / "app/src/main/assets"
MINIMUM_PLIES = 8


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("stockfish")
    args = parser.parse_args()
    lines = [row.split("\t")[2].split() for row in (ASSETS / "openings.tsv").read_text(
        encoding="utf-8").splitlines()]
    extensions = []
    with chess.engine.SimpleEngine.popen_uci(args.stockfish) as engine:
        for moves in lines:
            if len(moves) >= MINIMUM_PLIES:
                continue
            board = chess.Board()
            for move in moves:
                board.push_uci(move)
            if board.is_game_over():
                continue
            continuation = []
            remaining = MINIMUM_PLIES - len(moves)
            while remaining and not board.is_game_over():
                analysis = engine.analyse(board, chess.engine.Limit(depth=9), game=object())
                line = analysis["pv"][:remaining]
                if not line:
                    raise ValueError(f"No continuation for {board.fen()}")
                for move in line:
                    board.push(move)
                continuation.extend(line)
                remaining -= len(line)
            extensions.append(" ".join(moves) + "\t" + " ".join(map(str, continuation)))
    (ASSETS / "opening-practice.tsv").write_text("\n".join(extensions) + "\n", encoding="utf-8")
    print(f"Wrote {len(extensions)} practice continuations")


if __name__ == "__main__":
    main()
