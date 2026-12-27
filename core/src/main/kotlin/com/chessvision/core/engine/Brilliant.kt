package com.chessvision.core.engine

import com.chessvision.core.chess.Move
import com.chessvision.core.chess.Pieces
import com.chessvision.core.chess.Position

data class BrilliantCandidate(val move: Move, val line: PvLine, val sacrificeCentipawns: Int)

/** Finds a sound material offer in a completed set of root evaluations. */
object Brilliant {
    fun find(position: Position, lines: List<PvLine>): BrilliantCandidate? {
        val legal = position.legalMoves().associateBy(Move::uci)
        val byMove = lines.associateBy { it.pv.firstOrNull() }
        if (legal.size < 2 || lines.size != legal.size || byMove.keys != legal.keys) return null
        if (lines.any { it.bound != null || (it.score.cp == null && it.score.mate == null) } ||
            lines.map { it.depth }.distinct().size != 1
        ) return null

        fun moverScore(line: PvLine): Score =
            if (position.whiteToMove) line.score else line.score.negate()

        val best = lines.maxOf { moverScore(it).sortKey() }
        val allowedLoss = if (best > 90_000) 1 else 40
        val initialBalance = balance(position)
        val opponentBefore = Position(
            position.board(), !position.whiteToMove, position.castling, -1,
            position.halfmoveClock, position.fullmoveNumber,
        )
        return lines.sortedByDescending { moverScore(it).sortKey() }.firstNotNullOfOrNull { line ->
            val score = moverScore(line).sortKey()
            if (score < -50 || best - score > allowedLoss) return@firstNotNullOfOrNull null
            val move = legal.getValue(line.pv.first())
            val after = position.playUnchecked(move)
            val rootGain = (balance(after) - initialBalance) * position.sideSign
            val offered = after.legalMoves().asSequence()
                .filter { Pieces.type(after[it.to]) in Pieces.KNIGHT..Pieces.QUEEN }
                .map { capture ->
                    val priorSquare = if (capture.to == move.to) move.from else capture.to
                    val priorOffer = if (position[priorSquare] == after[capture.to]) {
                        exchange(opponentBefore, priorSquare)
                    } else {
                        0
                    }
                    captureGain(after, capture) - rootGain - priorOffer
                }
                .maxOrNull() ?: 0
            if (offered >= 150) BrilliantCandidate(move, line, offered) else null
        }
    }

    /** Best optional exchange on one square, from the side to move. */
    private fun exchange(position: Position, square: Int): Int =
        position.legalMoves().asSequence()
            .filter { it.to == square && position[square] != Pieces.EMPTY }
            .maxOfOrNull { captureGain(position, it) }?.coerceAtLeast(0) ?: 0

    private fun captureGain(position: Position, capture: Move): Int {
        val next = position.playUnchecked(capture)
        val immediate = (balance(next) - balance(position)) * position.sideSign
        return immediate - exchange(next, capture.to)
    }

    private val pieceValues = intArrayOf(0, 100, 320, 330, 500, 900, 0)

    private fun balance(position: Position): Int = (0 until 64).sumOf { square ->
        val piece = position[square]
        val value = pieceValues[Pieces.type(piece)]
        if (piece < 0) -value else value
    }
}
