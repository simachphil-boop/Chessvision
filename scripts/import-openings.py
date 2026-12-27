"""Rebuild app/src/main/assets/openings.tsv from Lichess chess-openings (CC0).
https://github.com/lichess-org/chess-openings
https://creativecommons.org/publicdomain/zero/1.0/

In a Python virtual environment:
    python -m pip install chess==1.11.2
    python scripts/import-openings.py
    python scripts/extend-openings.py /path/to/stockfish
"""
from pathlib import Path
from subprocess import check_output, run
from tempfile import TemporaryDirectory

import chess

REVISION = "48a8c0e733facfdc9a3723fe882e51ec28014074"
TARGET = Path(__file__).resolve().parents[1] / "app/src/main/assets/openings.tsv"


def convert(line):
    eco, name, pgn = line.split("\t")
    board = chess.Board()
    moves = [board.push_san(token).uci() for token in pgn.split() if not token.endswith(".")]
    return "\t".join((eco, name, " ".join(moves), pgn))


def main():
    rows = []
    with TemporaryDirectory() as repo:
        run(["git", "init", "-q", repo], check=True)
        run(["git", "fetch", "--depth=1", "https://github.com/lichess-org/chess-openings.git",
             REVISION], cwd=repo, check=True)
        for volume in "abcde":
            source = check_output(["git", "show", f"{REVISION}:{volume}.tsv"],
                                  cwd=repo, encoding="utf-8")
            header, *lines = source.splitlines()
            if header != "eco\tname\tpgn":
                raise ValueError(f"Unexpected columns in {volume}.tsv")
            rows.extend(map(convert, lines))
    TARGET.write_bytes(("\n".join(rows) + "\n").encode("utf-8"))
    print(f"Wrote {len(rows)} lines to {TARGET}")


if __name__ == "__main__":
    main()
