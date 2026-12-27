package com.chessvision.ai.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.chessvision.ai.AppGraph
import com.chessvision.ai.engine.UiLine
import com.chessvision.ai.engine.analyzeOpening
import com.chessvision.ai.ui.board.*
import com.chessvision.ai.ui.theme.CV
import com.chessvision.core.chess.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private val featuredLines = setOf(
    "d2d4 d7d5 c2c4", "e2e4 e7e5 f2f4", "e2e4 c7c5", "e2e4 e7e5 g1f3 b8c6 f1c4",
    "e2e4 e7e5 g1f3 b8c6 f1b5", "e2e4 c7c6", "e2e4 e7e6",
)

class OpeningsViewModel : ViewModel() {
    var catalog by mutableStateOf<List<Opening>?>(null)
    var selected by mutableStateOf<Opening?>(null)
    var session by mutableStateOf<OpeningSession?>(null)
    var family by mutableStateOf<Opening?>(null)
    var continuations: Map<String, String> = emptyMap()

    fun start(opening: Opening, white: Boolean, unreal: Boolean) {
        val drill = OpeningSession(opening.game(continuations[opening.uci]), white)
        selected = opening
        session = if (unreal) drill.explore(opening.plies) else drill
    }
}

@Composable
fun OpeningsScreen(g: AppGraph, onBack: () -> Unit) {
    val vm: OpeningsViewModel = viewModel()
    val list = rememberLazyListState()
    var query by rememberSaveable { mutableStateOf("") }
    var gambits by rememberSaveable { mutableStateOf(false) }
    var white by rememberSaveable { mutableStateOf(true) }
    var unreal by rememberSaveable { mutableStateOf(false) }
    val session = vm.session
    val close = { vm.session = null }
    BackHandler(session != null, close)
    val family = vm.family
    BackHandler(session == null && family != null) { vm.family = null }
    if (session != null) {
        ScreenScaffold(if (session.unreal) "Unreal" else "Тренировка дебюта", close, actions = {
            IconButton(onClick = { vm.start(vm.selected!!, session.white, session.unreal) }) {
                Icon(Icons.Default.Refresh, "Повторить", tint = CV.Accent)
            }
        }) {
            OpeningBoard(g, vm.selected!!, session) { if (vm.session === session) vm.session = it }
        }
        return
    }

    if (family != null) {
        ScreenScaffold("Варианты дебюта", { vm.family = null }) {
            val choices = remember(family, vm.catalog) { listOf(family) + family.variants(vm.catalog.orEmpty()) }
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 16.dp),
            ) {
                items(choices, key = { it.uci }) { opening ->
                    OpeningCard(opening, vm.continuations[opening.uci].takeUnless { unreal }) { vm.start(opening, white, unreal) }
                }
            }
        }
        return
    }

    ScreenScaffold("Дебюты и гамбиты", onBack) {
        val catalog = vm.catalog
        if (catalog == null) {
            LaunchedEffect(Unit) {
                val (openings, continuations) = withContext(Dispatchers.IO) {
                    val openings = g.app.assets.open("openings.tsv").bufferedReader().useLines { rows ->
                        rows.map(Opening::parse)
                            .sortedWith(compareBy<Opening> { it.uci !in featuredLines }.thenBy { it.uci.length })
                            .toList()
                    }
                    val continuations = g.app.assets.open("opening-practice.tsv").bufferedReader().useLines { rows ->
                        rows.associate { row ->
                            val (opening, continuation) = row.split('\t')
                            opening to continuation
                        }
                    }
                    openings to continuations
                }
                vm.continuations = continuations
                vm.catalog = openings
            }
            LinearProgressIndicator(Modifier.fillMaxWidth())
            return@ScreenScaffold
        }
        val matches = remember(catalog, query, gambits) { Opening.filter(catalog, query, gambits) }
        Column(Modifier.fillMaxSize().imePadding().padding(horizontal = 12.dp)) {
            OutlinedTextField(query, { query = it; list.requestScrollToItem(0) },
                Modifier.fillMaxWidth(), singleLine = true,
                leadingIcon = { Icon(Icons.Default.Search, null) },
                placeholder = { Text("Название, ECO или ходы") },
                trailingIcon = {
                    if (query.isNotEmpty()) IconButton(onClick = { query = ""; list.requestScrollToItem(0) }) {
                        Icon(Icons.Default.Clear, "Очистить")
                    }
                })
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(!unreal, { unreal = false }, { Text("Тренировка") })
                FilterChip(unreal, { unreal = true }, { Text("Unreal") })
                FilterChip(gambits, { gambits = !gambits; list.requestScrollToItem(0) }, { Text("Только гамбиты") })
            }
            Text(if (unreal) "Выбирай ходы соперника и изучай лучшие ответы."
                else "Повтори ходы своего цвета. Соперник ответит по книге.",
                style = MaterialTheme.typography.bodySmall, color = CV.TextDim)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(white, { white = true }, { Text("Белыми") })
                FilterChip(!white, { white = false }, { Text("Чёрными") })
                Spacer(Modifier.weight(1f))
                Text("Найдено ${matches.size}", color = CV.TextDim, style = MaterialTheme.typography.labelMedium)
            }
            if (matches.isEmpty()) InfoBanner("Попробуй другое название или ходы, например e4 c5.")
            LazyColumn(state = list, verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
                items(matches, key = { it.uci }) { opening ->
                    val hasVariants = remember(opening, catalog) { opening.variants(catalog).isNotEmpty() }
                    val practice = vm.continuations[opening.uci].takeUnless { hasVariants || unreal }
                    OpeningCard(opening, practice) {
                        if (!hasVariants) vm.start(opening, white, unreal)
                        else vm.family = opening
                    }
                }
            }
        }
    }
}

@Composable
private fun OpeningCard(opening: Opening, continuation: String? = null, onClick: () -> Unit) {
    Panel(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip(opening.eco, if (opening.gambit) CV.Warn else CV.Accent)
            Text(opening.name, color = CV.Text, style = MaterialTheme.typography.titleSmall)
        }
        Spacer(Modifier.height(6.dp))
        Text(opening.pgn, color = CV.TextDim, style = MaterialTheme.typography.bodySmall)
        if (continuation != null) {
            val practice = remember(opening, continuation) { opening.game(continuation).movetext() }
            Text("Тренировка · $practice", color = CV.TextDim, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun OpeningBoard(g: AppGraph, opening: Opening, s: OpeningSession, update: (OpeningSession) -> Unit) {
    val settings by g.settings.flow.collectAsStateWithLifecycle()
    val pieces = remember(settings.pieceSet) { g.pieceSet(settings.pieceSet) }
    val pos = s.position
    val ended = s.termination != TerminationReason.NONE
    var hint by remember(s) { mutableStateOf(false) }
    var wrong by remember(s) { mutableStateOf(false) }
    var lines by remember(s) { mutableStateOf<List<UiLine>?>(null) }
    val automatic = !s.unreal && !s.playerTurn && !s.finished
    LaunchedEffect(s) {
        if (automatic) {
            delay(520)
            s.play(s.expected!!)?.let(update)
        } else if (s.unreal && s.playerTurn && !ended) {
            lines = analyzeOpening(g.engine, pos)
        }
    }
    fun play(move: Move) {
        val next = s.play(move)
        if (next != null) update(next) else wrong = true
    }

    val arrows = when {
        hint -> listOfNotNull(s.expected?.let { BoardArrow(it.from, it.to, CV.Accent) })
        settings.showArrows -> lines.orEmpty().mapIndexedNotNull { i, line ->
            Move.fromUci(line.pvUci.first())?.let { BoardArrow(it.from, it.to, CV.LineColors[i]) }
        }.reversed()
        else -> emptyList()
    }
    val status = when {
        ended -> "Партия завершена · ${s.termination.ru}"
        s.finished -> "Вариант пройден!"
        automatic -> "Соперник отвечает…"
        !s.playerTurn -> "Выбери ход соперника"
        wrong -> "В этом варианте другой ход. Попробуй ещё."
        hint -> "Сыграй ${s.book.sans[s.ply]}"
        else -> if (s.white) "Твой ход белыми" else "Твой ход чёрными"
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("${opening.eco} · ${opening.name}", style = MaterialTheme.typography.titleSmall,
            color = CV.Text, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (!s.unreal) LinearProgressIndicator(progress = { s.ply.toFloat() / s.book.size }, modifier = Modifier.fillMaxWidth())
        Text(status, color = if (wrong) CV.Warn else CV.Accent, style = MaterialTheme.typography.titleMedium)
        ChessBoard(pos, pieces, CV.BoardThemes.getOrElse(settings.boardTheme) { CV.BoardThemes.first() },
            Modifier.widthIn(max = 540.dp).fillMaxWidth().align(Alignment.CenterHorizontally),
            flipped = !s.white, lastMove = s.lastMove, arrows = arrows, showCoordinates = settings.showCoordinates,
            movable = pos.whiteToMove.takeUnless { automatic || ended || s.finished }, onMove = ::play)
        MoveStrip(s.history, 1, true, s.ply, { update(s.seek(it)) })
        if (s.unreal) {
            val end = s.history.size
            NavBar(s.ply > 0, s.ply < end, { update(s.seek(0)) }, { update(s.seek(s.ply - 1)) },
                { update(s.seek(s.ply + 1)) }, { update(s.seek(end)) }) {
                IconButton(onClick = { update(s.explore(opening.plies)) }) { Icon(Icons.Default.MenuBook, "К позиции дебюта", tint = CV.Accent) }
            }
            if (!ended && s.playerTurn) {
                val results = lines
                if (results == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                else {
                    Text(if (results.firstOrNull()?.depth == 0) "Приблизительные ответы без Stockfish"
                        else "Лучшие ответы · Stockfish · оценка за белых", color = CV.TextDim, style = MaterialTheme.typography.labelMedium)
                    for (line in results) EngineLineRow(line) { play(Move.fromUci(line.pvUci.first())!!) }
                }
                if (s.ply > 0) SecondaryButton("Изменить ход соперника", Modifier.fillMaxWidth()) { update(s.seek(s.ply - 1)) }
            } else if (!ended) {
                val choices = remember(pos) { pos.legalMoves().map { San.toSan(pos, it) to it }.sortedBy { it.first } }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for ((san, move) in choices) OutlinedButton(onClick = { play(move) }, contentPadding = PaddingValues(horizontal = 10.dp)) {
                        Text(san)
                    }
                }
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (s.finished) PrimaryButton("Повторить", Modifier.weight(1f)) { update(s.seek(0)) }
                else SecondaryButton("Подсказка", Modifier.weight(1f), enabled = !automatic) { hint = !hint; wrong = false }
                SecondaryButton("Unreal", Modifier.weight(1f)) { update(s.explore(s.ply)) }
            }
            Text("${s.ply} / ${s.book.size} · ${if (s.white) "Белыми" else "Чёрными"}", color = CV.TextDim)
        }
        Spacer(Modifier.height(12.dp))
    }
}
