package com.chessvision.core

import com.chessvision.core.chess.*
import java.io.File

object OpeningTests {
    fun run() {
        val catalog = File("app/src/main/assets/openings.tsv").readLines().map(Opening::parse)
        T.eq("unique opening lines", catalog.size, catalog.distinctBy { it.uci }.size)
        for (opening in catalog) {
            val game = opening.game()
            T.eq("SAN of ${opening.name}", opening.pgn, game.movetext())
        }
        val queens = Opening.filter(catalog, "ферзевый гамбит", true)
        val gambit = queens.first { it.uci == "d2d4 d7d5 c2c4" }
        T.check("search by moves", gambit in Opening.filter(catalog, "1.d4 d5 2.c4", false))
        T.check("ECO filter", gambit in Opening.filter(catalog, "D06", true))
        T.check("gambit filter", Opening.filter(catalog, "", true).all { it.gambit })
        val drill = OpeningSession(gambit.game(), false)
        val afterWhite = drill.play(drill.expected!!)!!
        T.check("black to move", afterWhite.playerTurn)
        T.eq("decline off-book move", null, afterWhite.play(Move.fromUci("g8f6")!!))
        val afterBlack = afterWhite.play(afterWhite.expected!!)!!
        T.check("drill completion", afterBlack.play(afterBlack.expected!!)!!.finished)
        val explore = drill.explore()
        val accepted = explore.play(Move.fromUci("d5c4")!!)!!
        T.check("play opponent reply", !accepted.playerTurn && accepted.history.last() == "dxc4")
        val alternate = accepted.seek(3).play(Move.fromUci("e7e6")!!)!!
        T.eq("replace variation", listOf("d4", "d5", "c4", "e6"), alternate.history)
        T.eq("no overwriting book", 3, alternate.explore().ply)
        T.eq("illegal reply", null, explore.play(Move.fromUci("e7e4")!!))
        var mate = explore.seek(0)
        for (uci in listOf("f2f3", "e7e5", "g2g4", "d8h4")) mate = mate.play(Move.fromUci(uci)!!)!!
        T.eq("stop on mate", TerminationReason.CHECKMATE, mate.termination)
    }
}
