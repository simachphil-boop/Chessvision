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
        val practiceRows = File("app/src/main/assets/opening-practice.tsv").readLines()
        val practice = practiceRows.associate { row ->
            val (opening, continuation) = row.split('\t')
            opening to continuation
        }
        T.eq("unique practice continuations", practiceRows.size, practice.size)
        val short = catalog.filter { opening ->
            val game = opening.game()
            game.size < 8 && !game.isOver()
        }
        T.eq("coverage of short lines", short.map { it.uci }.toSet(), practice.keys)
        for (opening in short) {
            val extended = opening.game(practice.getValue(opening.uci))
            T.check("practice length of ${opening.name}", extended.size >= 8 || extended.isOver())
        }
        val queens = Opening.filter(catalog, "ферзевый гамбит", true)
        val gambit = queens.first { it.uci == "d2d4 d7d5 c2c4" }
        val variants = gambit.variants(catalog)
        T.check("accepted queen's gambit available", variants.any { it.uci.startsWith("${gambit.uci} d5c4") })
        T.check("declined queen's gambit available", variants.any { it.uci.startsWith("${gambit.uci} e7e6") })
        T.check("original line excluded from variants", gambit !in variants)
        T.check("extended queen's gambit drill", gambit.game(practice.getValue(gambit.uci)).size >= 8)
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
