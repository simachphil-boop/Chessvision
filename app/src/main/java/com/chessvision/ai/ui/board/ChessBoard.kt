package com.chessvision.ai.ui.board

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chessvision.ai.pieces.PieceSetAssets
import com.chessvision.ai.ui.theme.CV
import com.chessvision.core.chess.Move
import com.chessvision.core.chess.Pieces
import com.chessvision.core.chess.Position
import com.chessvision.core.chess.Squares
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

data class BoardArrow(val from: Int, val to: Int, val color: Color, val width: Float = 0.17f)

private fun displayCol(sq: Int, flipped: Boolean) = if (!flipped) Squares.file(sq) else 7 - Squares.file(sq)
private fun displayRow(sq: Int, flipped: Boolean) = if (!flipped) 7 - Squares.rank(sq) else Squares.rank(sq)
private fun squareAt(col: Int, row: Int, flipped: Boolean) = if (!flipped) Squares.of(col, 7 - row) else Squares.of(7 - col, row)

private class Drop(val from: Int, val to: Int?, val center: Offset, val lift: Float)
private class PieceMotion(val square: Int, val start: Offset, val lift: Float = 0f) {
    val progress = Animatable(0f)
}

@Composable
fun ChessBoard(
    position: Position,
    pieceSet: PieceSetAssets,
    theme: CV.BoardTheme,
    modifier: Modifier = Modifier,
    flipped: Boolean = false,
    lastMove: Move? = null,
    arrows: List<BoardArrow> = emptyList(),
    squareMarks: Map<Int, Color> = emptyMap(),
    showCoordinates: Boolean = true,
    /** Colour the user may move (true white / false black), null = nobody. */
    movable: Boolean? = position.whiteToMove,
    onMove: (Move) -> Unit = {},
    /** Board-editor mode: taps are forwarded here and no moves are made. */
    onSquareTap: ((Int) -> Unit)? = null,
    animate: Boolean = true,
) {
    var selected by remember(position, movable) { mutableStateOf<Int?>(null) }
    var dragFrom by remember(position, movable, flipped) { mutableStateOf<Int?>(null) }
    var dragPos by remember { mutableStateOf(Offset.Zero) }
    val lift by animateFloatAsState(if (dragFrom != null) 1f else 0f, tween(85), label = "piece lift")
    var promotion by remember(position, movable) { mutableStateOf<Pair<Int, Int>?>(null) }
    var release by remember(flipped) { mutableStateOf<Drop?>(null) }
    var previous by remember { mutableStateOf(position) }
    val moveCallback by rememberUpdatedState(onMove)
    val tapCallback by rememberUpdatedState(onSquareTap)

    val legalTargets = remember(position, selected) {
        val s = selected ?: return@remember emptySet<Int>()
        position.legalMoves().filter { it.from == s }.map { it.to }.toSet()
    }
    val coordPaint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) } }

    fun canMove(sq: Int): Boolean {
        val p = position[sq]
        return p != 0 && movable != null && (p > 0) == movable && (p > 0) == position.whiteToMove
    }

    fun tryMove(from: Int, to: Int): Boolean {
        val move = position.findMove(from, to) ?: return false
        if (move.promotion != 0) promotion = from to to
        else {
            selected = null
            moveCallback(move)
        }
        return true
    }

    fun tap(sq: Int) {
        tapCallback?.let { it(sq); return }
        val sel = selected
        if (sel != null && tryMove(sel, sq)) return
        selected = if (canMove(sq) && sel != sq) sq else null
    }

    var sizePx by remember { mutableFloatStateOf(0f) }
    Box(modifier.aspectRatio(1f).clip(RoundedCornerShape(6.dp)).onSizeChanged { sizePx = it.width.toFloat() }) {
        val cell = (if (sizePx > 0f) sizePx else 8f) / 8f
        val cellPx = cell.roundToInt().coerceAtLeast(8)

        fun hit(point: Offset): Int? {
            if (point.x < 0f || point.y < 0f || point.x >= cell * 8 || point.y >= cell * 8) return null
            return squareAt((point.x / cell).toInt(), (point.y / cell).toInt(), flipped)
        }
        fun center(sq: Int) = Offset((displayCol(sq, flipped) + .5f) * cell, (displayRow(sq, flipped) + .5f) * cell)
        val liftedSize = (cellPx * 1.22f).roundToInt()
        fun liftedCenter(point: Offset, amount: Float): Offset {
            // Keep the lifted piece visible when the finger reaches the first rank.
            val margin = minOf((cellPx + (liftedSize - cellPx) * amount) / 2f, cell * 4)
            return Offset(point.x.coerceIn(margin, 8 * cell - margin),
                (point.y - cell * .38f * amount).coerceIn(margin, 8 * cell - margin))
        }

        // Derive the landing square from the position actually accepted by the screen.
        // A legal move can still be rejected by a puzzle or a training line.
        val motion = remember(position, release, flipped, cell, animate) {
            val drop = release
            val move = lastMove
            when {
                !animate -> null
                drop != null && position == previous -> PieceMotion(drop.from, drop.center, drop.lift)
                move != null && position != previous && previous[move.from] != 0 &&
                    position[move.from] == 0 && position[move.to] != 0 -> {
                    if (drop != null && drop.from == move.from && drop.to == move.to)
                        PieceMotion(move.to, drop.center, drop.lift)
                    else PieceMotion(move.to, center(move.from))
                }
                else -> null
            }
        }
        SideEffect { previous = position }
        LaunchedEffect(motion, release) {
            if (motion != null) {
                motion.progress.animateTo(1f, tween(if (motion.lift > 0) 135 else 180, easing = FastOutSlowInEasing))
            }
            release = null
        }

        Canvas(
            Modifier
                .fillMaxSize()
                .pointerInput(position, flipped, movable, onSquareTap != null, cell, promotion) {
                    if (promotion != null || (movable == null && onSquareTap == null)) return@pointerInput
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        val from = hit(down.position) ?: return@awaitEachGesture
                        if (onSquareTap != null || !canMove(from)) {
                            val up = waitForUpOrCancellation() ?: return@awaitEachGesture
                            up.consume()
                            hit(up.position)?.let { tap(it) }
                            return@awaitEachGesture
                        }

                        // Track the original pointer from touch-down, even if a quick
                        // swipe crosses into another square before passing touch slop.
                        down.consume()
                        release = null
                        try {
                            while (true) {
                                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                if (change.isConsumed) break
                                change.consume()
                                val point = change.position
                                if (dragFrom == null && (point - down.position).getDistance() > viewConfiguration.touchSlop) {
                                    dragFrom = from
                                    selected = from
                                }
                                if (dragFrom != null) dragPos = point
                                if (!change.pressed) {
                                    if (dragFrom == null) tap(from)
                                    else {
                                        val to = hit(point)
                                        release = Drop(from, to, liftedCenter(point, lift), lift)
                                        if (to != null) tryMove(from, to)
                                    }
                                    dragFrom = null
                                    break
                                }
                            }
                        } finally {
                            if (dragFrom != null) {
                                release = Drop(from, null, liftedCenter(dragPos, lift), lift)
                                dragFrom = null
                            }
                        }
                    }
                }
        ) {
            // squares
            for (row in 0 until 8) for (col in 0 until 8) {
                val light = (row + col) % 2 == 0
                drawRect(if (light) theme.light else theme.dark, Offset(col * cell, row * cell), Size(cell + 0.5f, cell + 0.5f))
            }
            fun tl(sq: Int) = Offset(displayCol(sq, flipped) * cell, displayRow(sq, flipped) * cell)
            lastMove?.let { m ->
                drawRect(theme.lastMove, tl(m.from), Size(cell, cell))
                drawRect(theme.lastMove, tl(m.to), Size(cell, cell))
            }
            for ((sq, c) in squareMarks) drawRect(c, tl(sq), Size(cell, cell))
            selected?.let { drawRect(Color(0x663DDC84), tl(it), Size(cell, cell)) }
            if (position.inCheck()) {
                val k = position.kingSquare(position.whiteToMove)
                if (k >= 0) {
                    val c = tl(k) + Offset(cell / 2, cell / 2)
                    drawCircle(androidx.compose.ui.graphics.Brush.radialGradient(listOf(Color(0xCCE5534B), Color.Transparent), c, cell * 0.62f), cell * 0.62f, c)
                }
            }
            // coordinates
            if (showCoordinates) drawIntoCanvas { cv ->
                coordPaint.textSize = cell * 0.17f
                for (i in 0 until 8) {
                    val rankSq = squareAt(0, i, flipped)
                    coordPaint.color = (if (i % 2 == 0) theme.dark else theme.light).toArgb()
                    cv.nativeCanvas.drawText("${Squares.rank(rankSq) + 1}", cell * 0.05f, i * cell + cell * 0.2f, coordPaint)
                    val fileSq = squareAt(i, 7, flipped)
                    coordPaint.color = (if ((7 + i) % 2 == 0) theme.dark else theme.light).toArgb()
                    cv.nativeCanvas.drawText("${'a' + Squares.file(fileSq)}", i * cell + cell * 0.83f, 8 * cell - cell * 0.06f, coordPaint)
                }
            }
            // pieces
            val dragging = dragFrom
            val moving = motion?.takeIf { it.progress.value < 1f }
            if (dragging != null) hit(dragPos)?.let { sq ->
                val color = if (sq in legalTargets) Color(0xAA3DDC84) else Color(0x66FFFFFF)
                drawRect(color, tl(sq), Size(cell, cell), style = Stroke(cell * .055f))
            }
            for (sq in 0 until 64) {
                val p = position[sq]
                if (p == 0 || sq == dragging || sq == moving?.square) continue
                val o = tl(sq)
                drawImage(pieceSet.bitmap(p, cellPx).asImageBitmap(), dstOffset = IntOffset(o.x.roundToInt(), o.y.roundToInt()), dstSize = IntSize(cellPx, cellPx))
            }
            // legal targets
            for (t in legalTargets) {
                val c = tl(t) + Offset(cell / 2, cell / 2)
                if (position[t] != 0) drawCircle(Color(0x55101010), cell * 0.46f, c, style = Stroke(cell * 0.08f))
                else drawCircle(Color(0x55101010), cell * 0.15f, c)
            }
            // arrows
            for (a in arrows) drawArrow(a, tl(a.from) + Offset(cell / 2, cell / 2), tl(a.to) + Offset(cell / 2, cell / 2), cell)
            // Scale one cached bitmap instead of rasterising the SVG on every frame.
            fun movingPiece(sq: Int, at: Offset, lift: Float) {
                val s = (cellPx + (liftedSize - cellPx) * lift).roundToInt()
                if (lift > 0) drawCircle(Color.Black.copy(alpha = .18f * lift), s * .37f, at + Offset(0f, s * .14f))
                drawImage(pieceSet.bitmap(position[sq], if (lift > 0) liftedSize else cellPx).asImageBitmap(),
                    dstOffset = IntOffset((at.x - s / 2f).roundToInt(), (at.y - s / 2f).roundToInt()), dstSize = IntSize(s, s))
            }
            if (moving != null && moving.square != dragging) {
                val t = moving.progress.value
                movingPiece(moving.square, lerp(moving.start, center(moving.square), t), moving.lift * (1f - t))
            }
            if (dragging != null) movingPiece(dragging, liftedCenter(dragPos, lift), lift)
        }

        // promotion picker
        promotion?.let { (from, to) ->
            val white = position[from] > 0
            Box(Modifier.fillMaxSize().background(Color(0x99000000)).clickable { promotion = null; selected = null }, contentAlignment = Alignment.Center) {
                Row(
                    Modifier.clip(RoundedCornerShape(12.dp)).background(CV.Surface2).padding(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (t in listOf(Pieces.QUEEN, Pieces.ROOK, Pieces.BISHOP, Pieces.KNIGHT)) {
                        val piece = if (white) t else -t
                        Box(
                            Modifier.size(56.dp).clip(RoundedCornerShape(8.dp)).background(CV.Surface3).clickable {
                                position.findMove(from, to, t)?.let(onMove)
                                promotion = null; selected = null
                            },
                            contentAlignment = Alignment.Center,
                        ) { PieceIcon(pieceSet, piece, Modifier.size(48.dp)) }
                    }
                }
            }
        }
    }
}

private fun DrawScope.drawArrow(a: BoardArrow, from: Offset, to: Offset, cell: Float) {
    val ang = atan2(to.y - from.y, to.x - from.x)
    val len = hypot(to.x - from.x, to.y - from.y)
    if (len < 1f) return
    val w = cell * a.width
    val head = cell * 0.42f
    val start = Offset(from.x + cos(ang) * cell * 0.18f, from.y + sin(ang) * cell * 0.18f)
    val shaftEnd = Offset(to.x - cos(ang) * head * 0.9f, to.y - sin(ang) * head * 0.9f)
    val nx = -sin(ang); val ny = cos(ang)
    val path = Path().apply {
        moveTo(start.x + nx * w / 2, start.y + ny * w / 2)
        lineTo(shaftEnd.x + nx * w / 2, shaftEnd.y + ny * w / 2)
        lineTo(shaftEnd.x + nx * head * 0.62f, shaftEnd.y + ny * head * 0.62f)
        lineTo(to.x, to.y)
        lineTo(shaftEnd.x - nx * head * 0.62f, shaftEnd.y - ny * head * 0.62f)
        lineTo(shaftEnd.x - nx * w / 2, shaftEnd.y - ny * w / 2)
        lineTo(start.x - nx * w / 2, start.y - ny * w / 2)
        close()
    }
    drawPath(path, a.color.copy(alpha = a.color.alpha * 0.82f))
}

@Composable
fun PieceIcon(pieceSet: PieceSetAssets, piece: Int, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val s = size.minDimension.roundToInt().coerceAtLeast(4)
        drawImage(pieceSet.bitmap(piece, s).asImageBitmap(), dstOffset = IntOffset(0, 0), dstSize = IntSize(s, s))
    }
}

/** Vertical evaluation bar (white share from the bottom). */
@Composable
fun EvalBar(whitePercent: Double, label: String, flipped: Boolean, modifier: Modifier = Modifier) {
    val frac by animateFloatAsState((whitePercent / 100.0).toFloat().coerceIn(0.02f, 0.98f), tween(350), label = "eval")
    Box(modifier.width(22.dp).fillMaxHeight().clip(RoundedCornerShape(4.dp)).background(Color(0xFF2B2E33))) {
        Canvas(Modifier.fillMaxSize()) {
            val h = size.height * frac
            if (!flipped) drawRect(Color(0xFFEDEFF2), Offset(0f, size.height - h), Size(size.width, h))
            else drawRect(Color(0xFFEDEFF2), Offset.Zero, Size(size.width, h))
            drawLine(CV.Accent.copy(alpha = 0.6f), Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 2f)
        }
        val whiteBetter = whitePercent >= 50
        Text(
            label.removePrefix("+").removePrefix("−").take(5),
            Modifier.align(if (whiteBetter != flipped) Alignment.BottomCenter else Alignment.TopCenter).padding(vertical = 3.dp),
            color = if (whiteBetter) Color(0xFF1A1C1F) else Color(0xFFEDEFF2),
            fontSize = 8.sp, fontWeight = FontWeight.Bold, maxLines = 1,
        )
    }
}

/** Board with an optional evaluation bar on the left, sized without intrinsic measurements. */
@Composable
fun BoardWithEval(
    showEval: Boolean,
    whitePercent: Double,
    label: String,
    flipped: Boolean,
    modifier: Modifier = Modifier,
    board: @Composable (Modifier) -> Unit,
) {
    var w by remember { mutableFloatStateOf(0f) }
    val density = LocalDensity.current
    Row(modifier.fillMaxWidth().onSizeChanged { w = it.width.toFloat() }) {
        val barW = if (showEval) with(density) { 28.dp.toPx() } else 0f
        val boardPx = (w - barW).coerceAtLeast(1f)
        val boardDp = with(density) { boardPx.toDp() }
        if (showEval) EvalBar(whitePercent, label, flipped, Modifier.height(boardDp).padding(end = 6.dp))
        board(Modifier.size(boardDp))
    }
}
