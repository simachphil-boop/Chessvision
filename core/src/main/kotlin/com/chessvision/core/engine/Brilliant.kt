package com.chessvision.core.engine

import com.chessvision.core.chess.Move
import com.chessvision.core.chess.Pieces
import com.chessvision.core.chess.Position
import com.chessvision.core.chess.San

data class BrilliantCandidate(val move: Move, val line: PvLine, val sacrificeCentipawns: Int)

/** Finds a sound material offer in a completed set of root evaluations. */
object Brilliant {
    data class Plan(val line: PvLine, val preparationPlies: Int, val sacrificeSan: String)

    /** Follow the opponent's engine reply, then reassess all moves for the original side. */
    suspend fun plan(
        position: Position,
        lines: List<PvLine>,
        evaluate: suspend (Position) -> List<PvLine>,
    ): Plan? {
        val choices = soundLines(position, lines)
        findOffer(position, choices)?.let {
            return Plan(it.line, 0, San.toSan(position, it.move))
        }
        for (plies in listOf(2, 4, 6)) {
            branch@ for (root in choices.take(if (plies == 2) 3 else 1)) {
                if (root.pv.size < plies) continue
                val prefix = root.pv.take(plies)
                var future = position
                for (uci in prefix) {
                    val move = Move.fromUci(uci) ?: continue@branch
                    if (!future.isLegal(move)) continue@branch
                    future = future.playUnchecked(move)
                }
                if (future.halfmoveClock >= 100 ||
                    future.isInsufficientMaterial() || future.legalMoves().size < 2) continue
                val offer = find(future, evaluate(future)) ?: continue
                val continuation = root.copy(pv = prefix + offer.line.pv)
                return Plan(continuation, plies, San.toSan(future, offer.move))
            }
        }
        return null
    }

    fun find(position: Position, lines: List<PvLine>): BrilliantCandidate? {
        return findOffer(position, soundLines(position, lines))
    }

    private fun soundLines(position: Position, lines: List<PvLine>): List<PvLine> {
        val legal = position.legalMoves().associateBy(Move::uci)
        val byMove = lines.associateBy { it.pv.firstOrNull() }
        if (legal.isEmpty() || lines.size != legal.size || byMove.keys != legal.keys) return emptyList()
        if (lines.any { it.bound != null || (it.score.cp == null && it.score.mate == null) } ||
            lines.map { it.depth }.distinct().size != 1
        ) return emptyList()

        fun moverScore(line: PvLine): Score =
            if (position.whiteToMove) line.score else line.score.negate()

        val best = lines.maxOf { moverScore(it).sortKey() }
        val allowedLoss = if (best > 90_000) 1 else 40
        return lines.sortedByDescending { moverScore(it).sortKey() }.filter {
            val score = moverScore(it).sortKey()
            score >= -50 && best - score <= allowedLoss
        }
    }

    private fun findOffer(position: Position, choices: List<PvLine>): BrilliantCandidate? {
        if (choices.isEmpty() || position.legalMoves().size < 2) return null
        val initialBalance = balance(position)
        val opponentBefore = Position(
            position.board(), !position.whiteToMove, position.castling, -1,
            position.halfmoveClock, position.fullmoveNumber,
        )
        return choices.firstNotNullOfOrNull { line ->
            val move = requireNotNull(Move.fromUci(line.pv.first()))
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
