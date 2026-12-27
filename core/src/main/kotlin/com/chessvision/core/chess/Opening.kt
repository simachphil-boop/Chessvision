package com.chessvision.core.chess

import java.text.Normalizer

private val accents = Regex("\\p{M}+")
private val moveNumbers = Regex("""\b\d+\.+\s*""")
private val spaces = Regex("\\s+")

private fun normalizeSearch(text: String): String =
    Normalizer.normalize(text.lowercase().replace('ё', 'е'), Normalizer.Form.NFD)
        .replace(accents, "").replace(moveNumbers, "").replace("’", "'")
        .replace('-', ' ').replace(spaces, " ").trim()

class Opening(val eco: String, val name: String, val uci: String, val pgn: String) {
    val plies = uci.count { it == ' ' } + 1
    val gambit = name.contains("gambit", ignoreCase = true)
    private val searchable = normalizeSearch("$eco $name ${openingAliases(name)} $pgn $uci")

    fun game(continuation: String? = null) = Game().apply {
        for (move in uci.split(' ')) require(playUci(move)) { "$name: $move" }
        if (continuation != null) {
            for (move in continuation.split(' ')) require(playUci(move)) { "$name: $move" }
        }
    }

    /** The space guards the boundary between the last UCI move and the next one. */
    fun variants(catalog: List<Opening>): List<Opening> =
        catalog.filter { it.uci.startsWith("$uci ") }

    companion object {
        fun parse(row: String): Opening {
            val (eco, name, moves, pgn) = row.split('\t', limit = 4)
            return Opening(eco, name, moves, pgn)
        }

        fun filter(all: List<Opening>, query: String, gambits: Boolean): List<Opening> {
            val text = normalizeSearch(query)
            // Keep move sequences contiguous, but allow words in a name in any order.
            val terms = text.split(' ')
            val nameQuery = terms.any { term -> term.length > 3 && term.all(Char::isLetter) }
            return all.filter { opening ->
                (!gambits || opening.gambit) && (text in opening.searchable ||
                    nameQuery && terms.all { it in opening.searchable })
            }
        }
    }
}

/** A drill only advances along the selected line. Exploration can branch at any ply. */
class OpeningSession(
    val book: Game,
    val white: Boolean,
    private val line: Game = book,
    val ply: Int = 0,
    val unreal: Boolean = false,
) {
    val position get() = line.positions[ply]
    val playerTurn get() = position.whiteToMove == white
    val finished get() = !unreal && ply == book.size
    val expected get() = if (unreal) null else book.moves.getOrNull(ply)
    val lastMove get() = line.moves.getOrNull(ply - 1)
    val history get() = if (unreal) line.sans else line.sans.take(ply)
    val termination by lazy {
        if (unreal && ply == line.size) line.termination() else TerminationReason.NONE
    }

    fun explore(at: Int = book.size) = OpeningSession(book, white, book, at.coerceIn(0, book.size), true)

    fun seek(at: Int) = OpeningSession(book, white, line, at.coerceIn(0, if (unreal) line.size else ply), unreal)

    fun play(move: Move): OpeningSession? {
        if (!unreal && move != expected || termination != TerminationReason.NONE) return null
        if (line.moves.getOrNull(ply) == move) return OpeningSession(book, white, line, ply + 1, unreal)
        val branch = line.copy().apply { truncate(ply) }
        if (!branch.play(move)) return null
        return OpeningSession(book, white, branch, ply + 1, true)
    }
}
