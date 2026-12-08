package com.chessvision.ai.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.chessvision.ai.AppGraph
import com.chessvision.ai.data.GameEntity
import com.chessvision.ai.ui.board.*
import com.chessvision.ai.ui.theme.CV
import com.chessvision.core.chess.*
import com.chessvision.core.engine.EngineStrength
import com.chessvision.core.engine.SearchLimit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class PracticeUi(
    val started: Boolean = false,
    val game: Game = Game(),
    val playerWhite: Boolean = true,
    val thinking: Boolean = false,
    val hint: Move? = null,
    val autoHint: Boolean = true,
    val secondHint: Boolean = true,
    val hintThinking: Boolean = false,
    val savedId: Long? = null,
    val error: String? = null,
    val levelLabel: String = "",
    val v: Int = 0,
) {
    val playerTurn: Boolean
        get() = started && !game.isOver() && game.current.whiteToMove == playerWhite
}

class PracticeViewModel(private val g: AppGraph) : ViewModel() {
    private val _ui = MutableStateFlow(PracticeUi())
    val ui = _ui.asStateFlow()
    private var engineJob: Job? = null
    private var hintJob: Job? = null
    private var resetJob: Job? = null

    private fun upd(f: (PracticeUi) -> PracticeUi) { _ui.value = f(_ui.value).let { it.copy(v = it.v + 1) } }

    private fun strength(): Pair<EngineStrength, Long> {
        val s = g.settings.value
        return if (s.practiceSkillMode) EngineStrength(skill = s.practiceSkill) to (150L + s.practiceSkill * 40L)
        else EngineStrength(elo = s.practiceElo) to (300L + (s.practiceElo - 1320) / 4L)
    }

    fun levelLabel(): String {
        val s = g.settings.value
        return if (s.practiceSkillMode) "Stockfish, уровень ${s.practiceSkill}" else "Stockfish ${s.practiceElo}"
    }

    fun start(color: Int) { // 0 white, 1 black, 2 random
        val white = when (color) { 0 -> true; 1 -> false; else -> Math.random() < 0.5 }
        engineJob?.cancel()
        hintJob?.cancel()
        resetJob?.cancel()
        upd { PracticeUi(started = true, playerWhite = white, levelLabel = levelLabel(),
            autoHint = it.autoHint, secondHint = it.secondHint) }
        resetJob = viewModelScope.launch {
            try {
                g.engine.get().newGame()
            } catch (ex: CancellationException) {
                throw ex
            } catch (_: Exception) {
                // The next search can reopen the engine if startup failed.
            }
        }
        if (white) automaticHint() else engineMove()
    }

    fun playerMove(m: Move) {
        val u = _ui.value
        if (!u.playerTurn) return
        val game = u.game.copy()
        if (!game.play(m)) return
        hintJob?.cancel()
        upd { it.copy(game = game, hint = null, hintThinking = false, error = null) }
        if (!game.isOver()) engineMove() else finish()
    }

    private fun engineMove() {
        engineJob?.cancel()
        engineJob = viewModelScope.launch {
            upd { it.copy(thinking = true, error = null) }
            try {
                resetJob?.join()
                val (st, ms) = strength()
                val e = g.engine.get()
                val game = _ui.value.game
                delay(250)
                val r = e.search(Fen.toFen(game.current), limit = SearchLimit(movetimeMs = ms), strength = st)
                ensureActive()
                val next = game.copy()
                if (r.bestMove?.let(next::playUci) != true) {
                    upd { it.copy(thinking = false, error = "Stockfish не вернул допустимый ход") }
                    return@launch
                }
                upd { it.copy(game = next, thinking = false) }
                if (next.isOver()) finish() else automaticHint()
            } catch (ex: CancellationException) { throw ex
            } catch (ex: Exception) { upd { it.copy(thinking = false, error = ex.message) } }
        }
    }

    fun retryOpponent() {
        val u = _ui.value
        if (u.started && !u.thinking && !u.playerTurn && !u.game.isOver()) engineMove()
    }

    private fun automaticHint() {
        if (_ui.value.autoHint) hint()
    }

    fun setAutoHint(enabled: Boolean) {
        upd { it.copy(autoHint = enabled, hint = null, hintThinking = false) }
        if (enabled) hint() else hintJob?.cancel()
    }

    fun setSecondHint(enabled: Boolean) {
        hintJob?.cancel()
        upd { it.copy(secondHint = enabled, hint = null, hintThinking = false) }
        automaticHint()
    }

    fun hint() {
        val u = _ui.value
        if (!u.playerTurn || hintJob?.isActive == true) return
        upd { it.copy(hint = null, hintThinking = true) }
        hintJob = viewModelScope.launch {
            val move = try {
                resetJob?.join()
                val result = g.engine.get().search(
                    Fen.toFen(u.game.current),
                    limit = SearchLimit(depth = 14, movetimeMs = 1800),
                    multiPv = if (u.secondHint) 2 else 1,
                    strength = EngineStrength(),
                )
                if (u.secondHint) {
                    result.lines.firstOrNull { it.multipv == 2 }?.pv?.firstOrNull()?.let(Move::fromUci)
                        ?: u.game.current.legalMoves().singleOrNull()
                } else result.bestMove?.let(Move::fromUci)
            } catch (ex: CancellationException) {
                throw ex
            } catch (_: Exception) {
                null
            }
            ensureActive()
            if (_ui.value.game === u.game && _ui.value.playerTurn) {
                upd { it.copy(hint = move, hintThinking = false) }
            }
        }
    }

    fun undo() {
        val u = _ui.value
        if (u.game.size == 0) return
        engineJob?.cancel()
        hintJob?.cancel()
        val game = u.game.copy()
        game.resultOverride = null
        // take back until it is the player's turn again (at least one player move)
        game.undo()
        if (game.current.whiteToMove != u.playerWhite && game.size > 0) game.undo()
        if (game.current.whiteToMove != u.playerWhite) { upd { it.copy(game = game, thinking = false, hint = null, hintThinking = false, savedId = null) }; engineMove(); return }
        upd { it.copy(game = game, thinking = false, hint = null, hintThinking = false, savedId = null, error = null) }
        automaticHint()
    }

    fun resign() {
        val u = _ui.value
        if (u.game.isOver()) return
        engineJob?.cancel()
        hintJob?.cancel()
        val game = u.game.copy()
        game.resultOverride = if (u.playerWhite) GameResult.BLACK_WINS else GameResult.WHITE_WINS
        upd { it.copy(game = game, thinking = false, hint = null, hintThinking = false, error = null) }
        finish()
    }

    private fun finish() {
        val u = _ui.value
        if (u.savedId != null || u.game.size < 2) return
        viewModelScope.launch {
            val game = u.game
            game.headers["White"] = if (u.playerWhite) "Вы" else u.levelLabel
            game.headers["Black"] = if (u.playerWhite) u.levelLabel else "Вы"
            game.headers["Event"] = "Practice"
            game.headers["Date"] = java.text.SimpleDateFormat("yyyy.MM.dd", java.util.Locale.US).format(java.util.Date())
            val id = g.db.games().insert(GameEntity(
                title = "Тренировочная партия · ${u.levelLabel}", white = game.headers["White"]!!, black = game.headers["Black"]!!,
                result = game.result().pgn, pgn = game.toPgn(), source = "practice",
            ))
            if (_ui.value.game === game) upd { it.copy(savedId = id) }
        }
    }

    fun newSetup() {
        engineJob?.cancel()
        hintJob?.cancel()
        resetJob?.cancel()
        upd { PracticeUi(autoHint = it.autoHint, secondHint = it.secondHint) }
    }
}

@Composable
fun PracticeScreen(g: AppGraph, onBack: () -> Unit, onReview: (Long) -> Unit) {
    val vm: PracticeViewModel = viewModel { PracticeViewModel(g) }
    val ui by vm.ui.collectAsStateWithLifecycle()
    val s by g.settings.flow.collectAsStateWithLifecycle()
    val pieceSet = remember(s.pieceSet) { g.pieceSet(s.pieceSet) }
    val theme = CV.BoardThemes.getOrElse(s.boardTheme) { CV.BoardThemes[0] }

    ScreenScaffold("Игра против Stockfish", onBack) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (!ui.started) {
                Panel {
                    Text("Сила соперника", style = MaterialTheme.typography.titleMedium, color = CV.Text)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(!s.practiceSkillMode, { g.settings.update { it.copy(practiceSkillMode = false) } }, { Text("По рейтингу Elo") })
                        FilterChip(s.practiceSkillMode, { g.settings.update { it.copy(practiceSkillMode = true) } }, { Text("Уровень 0–20") })
                    }
                    if (!s.practiceSkillMode) SliderRow("Рейтинг Elo", s.practiceElo, 1320..3190, step = 10) { v -> g.settings.update { it.copy(practiceElo = v) } }
                    else SliderRow("Уровень (0 — новичок)", s.practiceSkill, 0..20) { v -> g.settings.update { it.copy(practiceSkill = v) } }
                    Text("Elo от 1320 — официальное ограничение силы Stockfish (UCI_Elo). Для более слабой игры выбери «Уровень».",
                        color = CV.TextFaint, style = MaterialTheme.typography.bodySmall)
                }
                Text("Играть за", color = CV.TextDim)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PrimaryButton("Белых", Modifier.weight(1f)) { vm.start(0) }
                    SecondaryButton("Чёрных", Modifier.weight(1f)) { vm.start(1) }
                    SecondaryButton("Случайно", Modifier.weight(1f)) { vm.start(2) }
                }
            } else {
                val game = ui.game
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Memory, null, tint = CV.Bad)
                    Spacer(Modifier.width(6.dp))
                    Text(ui.levelLabel, color = CV.Text, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    if (ui.thinking) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = CV.Accent)
                        Spacer(Modifier.width(6.dp))
                        Text("Ждём ход…", color = CV.TextDim)
                    } else if (ui.playerTurn) Text("Ваш ход", color = CV.Accent)
                    else if (!game.isOver()) Text("Ход соперника", color = CV.TextDim)
                }
                ChessBoard(
                    game.current, pieceSet, theme, Modifier.fillMaxWidth(), flipped = !ui.playerWhite,
                    lastMove = game.moves.lastOrNull(), showCoordinates = s.showCoordinates,
                    arrows = ui.hint?.let { listOf(BoardArrow(it.from, it.to, CV.Info)) } ?: emptyList(),
                    movable = if (ui.playerTurn) ui.playerWhite else null, onMove = { vm.playerMove(it) },
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Person, null, tint = CV.Accent); Spacer(Modifier.width(6.dp))
                    Text("Вы (${if (ui.playerWhite) "белые" else "чёрные"})", color = CV.Text, modifier = Modifier.weight(1f))
                }
                val start = game.positions[0]
                MoveStrip(game.sans, start.fullmoveNumber, start.whiteToMove, game.size, {})
                ui.error?.let {
                    InfoBanner(it, CV.Bad, Icons.Filled.ErrorOutline)
                    if (!ui.playerTurn && !game.isOver()) SecondaryButton("Повторить ход соперника") { vm.retryOpponent() }
                }
                if (!game.isOver()) {
                    SwitchRow("Автоподсказка на вашем ходу", ui.autoHint, vm::setAutoHint)
                    SwitchRow("Показывать второй вариант", ui.secondHint, vm::setSecondHint)
                    if (ui.hintThinking) Text("Stockfish сравнивает ходы…", color = CV.TextDim)
                }
                if (game.isOver()) {
                    val r = game.result()
                    val win = (r == GameResult.WHITE_WINS && ui.playerWhite) || (r == GameResult.BLACK_WINS && !ui.playerWhite)
                    val term = game.termination()
                    Panel {
                        Text(when { r == GameResult.DRAW -> "Ничья"; win -> "Победа!"; else -> "Поражение" },
                            style = MaterialTheme.typography.headlineMedium, color = if (win) CV.Accent else if (r == GameResult.DRAW) CV.Warn else CV.Bad)
                        Text("${r.pgn} · ${if (term != TerminationReason.NONE) term.ru else "сдача"}", color = CV.TextDim)
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ui.savedId?.let { id -> PrimaryButton("Разобрать", Modifier.weight(1f), Icons.Filled.Insights) { onReview(id) } }
                            SecondaryButton("Новая игра", Modifier.weight(1f), Icons.Filled.Replay) { vm.newSetup() }
                        }
                    }
                } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    ToolButton(Icons.Filled.Undo, "Отменить", enabled = game.size > 0 && !ui.thinking) { vm.undo() }
                    ToolButton(Icons.Filled.Lightbulb, "Подсказка", enabled = ui.playerTurn && !ui.hintThinking) { vm.hint() }
                    ToolButton(Icons.Filled.Flag, "Сдаться", tint = CV.Bad) { vm.resign() }
                    ToolButton(Icons.Filled.Replay, "Заново") { vm.newSetup() }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}
