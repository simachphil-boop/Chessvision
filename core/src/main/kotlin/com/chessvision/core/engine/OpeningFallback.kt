package com.chessvision.core.engine

import com.chessvision.core.chess.Move
import com.chessvision.core.chess.Pieces
import com.chessvision.core.chess.Position
import com.chessvision.core.chess.Squares
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.math.abs

/** Two-ply minimax when a build lacks the native engine. Scores returned from White's POV. */
suspend fun openingFallback(position: Position): List<Pair<Move, Score>> {
    val context = currentCoroutineContext()
    val side = position.sideSign
    return position.legalMoves().map { move ->
        context.ensureActive()
        val after = position.playUnchecked(move)
        val value = when {
            after.isCheckmate() -> Score.MATED
            after.isStalemate() || after.isInsufficientMaterial() || after.halfmoveClock >= 100 -> 0
            else -> after.legalMoves().minOf { reply ->
                val leaf = after.playUnchecked(reply)
                when {
                    leaf.inCheck() && leaf.isCheckmate() -> -Score.MATED
                    leaf.halfmoveClock >= 100 || leaf.isInsufficientMaterial() -> 0
                    else -> side * evaluate(leaf)
                }
            }
        }
        move to Score(cp = side * value)
    }.sortedByDescending { side * it.second.sortKey() }.take(3)
}

private fun evaluate(position: Position): Int {
    var value = 0
    for (sq in 0..63) {
        val piece = position[sq]
        if (piece == 0) continue
        val file = Squares.file(sq)
        val rank = if (piece > 0) Squares.rank(sq) else 7 - Squares.rank(sq)
        val center = 14 - abs(2 * file - 7) - abs(2 * rank - 7)
        val points = when (Pieces.type(piece)) {
            Pieces.PAWN -> 100 + 4 * rank + if (file in 3..4 && rank >= 2) 12 else 0
            Pieces.KNIGHT -> 310 + 3 * center
            Pieces.BISHOP -> 330 + center
            Pieces.ROOK -> 500
            Pieces.QUEEN -> 900
            else -> if (rank == 0 && (file == 2 || file == 6)) 35 else -rank * 10
        }
        value += if (piece > 0) points else -points
    }
    return value
}
