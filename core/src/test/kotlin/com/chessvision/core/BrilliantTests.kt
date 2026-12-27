package com.chessvision.core

import com.chessvision.core.chess.Fen
import com.chessvision.core.chess.Position
import com.chessvision.core.engine.Brilliant
import com.chessvision.core.engine.PvLine
import com.chessvision.core.engine.Score

object BrilliantTests {
    fun run() {
        val quiet = Fen.parse("7k/8/8/8/2b5/8/4N3/K4R2 w - - 0 1")
        val quietLines = scores(quiet, "e2c3")
        T.eq("quiet rook offer", "e2c3", Brilliant.find(quiet, quietLines)?.move?.uci())
        T.eq("quiet rook offer value", 500, Brilliant.find(quiet, quietLines)?.sacrificeCentipawns)
        T.eq("incomplete root evaluation", null, Brilliant.find(quiet, quietLines.dropLast(1)))
        T.eq("bounded root evaluation", null, Brilliant.find(
            quiet, quietLines.map { it.copy(bound = "lowerbound") },
        ))

        val black = Fen.parse("k4r2/4n3/8/2B5/8/8/8/7K b - - 0 1")
        T.eq("black quiet rook offer", "e7c6", Brilliant.find(black, scores(black, "e7c6"))?.move?.uci())

        val hanging = Fen.parse("7k/8/8/8/2b5/8/8/K4R2 w - - 0 1")
        T.eq("already hanging rook", null, Brilliant.find(hanging, scores(hanging, "a1b1")))

        val trade = Fen.parse("r6k/p7/8/8/8/8/8/R6K w - - 0 1")
        val exchange = Fen.parse("r6k/r7/8/8/8/8/8/R6K w - - 0 1")
        T.eq("equal rook trade", null, Brilliant.find(exchange, scores(exchange, "a1a7")))
        T.eq("losing rook offer", null, Brilliant.find(trade, scores(trade, "a1a7", -200)))
    }

    private fun scores(position: Position, preferred: String, preferredScore: Int = 50): List<PvLine> =
        position.legalMoves().mapIndexed { index, move ->
            val moverScore = if (move.uci() == preferred) preferredScore else -300
            PvLine(
                index + 1, 15, 20, Score(cp = moverScore * position.sideSign),
                null, listOf(move.uci()), 0, 0, 0,
            )
        }
}
