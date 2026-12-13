package com.chessvision.ai.engine

import com.chessvision.core.chess.Fen
import com.chessvision.core.chess.Position
import com.chessvision.core.chess.San
import com.chessvision.core.engine.EngineException
import com.chessvision.core.engine.PvLine
import com.chessvision.core.engine.SearchLimit
import com.chessvision.core.engine.openingFallback
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** A short full-strength search per board position. Depth zero denotes an approximate fallback. */
suspend fun analyzeOpening(engines: EngineManager, position: Position): List<UiLine> =
    withContext(Dispatchers.Default) {
        val legal = position.legalMoves().map { it.uci() }
        if (legal.isEmpty() || position.isInsufficientMaterial() || position.halfmoveClock >= 100) {
            return@withContext emptyList()
        }
        val count = minOf(3, legal.size)
        val lines = try {
            withTimeoutOrNull(6_000) {
                var complete: List<PvLine>? = null
                val result = engines.get().search(
                    Fen.toFen(position), limit = SearchLimit(movetimeMs = 900), multiPv = count
                ) { snapshot ->
                    // A timed search may stop partway through reordering the top moves.
                    if (snapshot.lines.size == count && snapshot.lines.all { it.depth == snapshot.depth }) {
                        complete = snapshot.lines
                    }
                }
                val valid = (complete ?: result.lines)
                    .filter { it.pv.firstOrNull() in legal }
                    .distinctBy { it.pv.first() }
                AnalysisController.toUi(position, valid)
            }
        } catch (_: EngineException) {
            null
        }
        ensureActive()
        if (!lines.isNullOrEmpty()) return@withContext lines
        openingFallback(position).mapIndexed { i, (move, score) ->
            UiLine(i + 1, score, 0, listOf(move.uci()), San.toSan(position, move))
        }
    }
