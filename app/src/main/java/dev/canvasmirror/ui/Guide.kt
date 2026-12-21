package dev.canvasmirror.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.canvasmirror.R
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin

/**
 * The quietest words on the page: there for whoever looks for help, and for nobody else to notice.
 * They hang above what follows without taking up space. [onPlaced] tells where they are in the root.
 */
@Composable
internal fun GuideHint(onPlaced: (Rect) -> Unit, onOpen: () -> Unit) = Box(
    Modifier.fillMaxWidth().layout { measurable, constraints ->
        val placed = measurable.measure(constraints)
        layout(placed.width, 0) { placed.place(0, -placed.height) }
    },
    Alignment.BottomEnd,
) {
    Box(
        Modifier.clickable(null, null, role = Role.Button, onClick = onOpen).heightIn(min = 48.dp)
            .padding(start = 32.dp, bottom = 10.dp),
        Alignment.BottomEnd,
    ) {
        Words(
            stringResource(R.string.guide_hint), Look.Small.copy(color = Look.Dim),
            Modifier.onGloballyPositioned { onPlaced(it.boundsInRoot()) }, maxLines = 1,
        )
    }
}

/**
 * Where to find the settings in Photoshop, drawn in a balloon that pops out of the words at [from].
 * Any touch closes it. It lies over the whole screen.
 */
@Composable
internal fun Guide(open: Boolean, from: Rect, onClose: () -> Unit) {
    val grown by animateFloatAsState(
        if (open) 1f else 0f, if (open) spring(0.8f, 420f) else spring(1f, 620f), 0.002f, "guide",
    )
    BackHandler(open, onClose)
    if (!open && grown < 0.01f) return

    val words = GuideWords(
        stringResource(R.string.guide_edit), stringResource(R.string.guide_preferences),
        stringResource(R.string.guide_plugins), stringResource(R.string.guide_enable),
        stringResource(R.string.guide_name), stringResource(R.string.guide_server),
        stringResource(R.string.guide_password), stringResource(R.string.guide_rule),
        stringResource(R.string.guide_ip), stringResource(R.string.guide_step_password),
        stringResource(R.string.guide_step_ip),
    )
    val close = stringResource(R.string.guide_close)
    val density = LocalDensity.current
    val insets = WindowInsets.safeDrawing
    // It is a picture, so its words grow with the picture and not by themselves.
    val measurer = rememberTextMeasurer(24)
    val plain = remember(density) { Density(density.density, 1f) }
    BoxWithConstraints(
        Modifier.fillMaxSize()
            .drawBehind { drawRect(SHADE, alpha = grown.coerceIn(0f, 1f) * 0.62f) }
            .then(
                if (!open) Modifier else Modifier.clickable(null, null, onClickLabel = close, onClick = onClose)
                    .semantics { contentDescription = words.spoken }
            )
    ) {
        val px = density.density
        val direction = LocalLayoutDirection.current
        val room = Rect(
            insets.getLeft(density, direction) / px, insets.getTop(density) / px,
            maxWidth.value - insets.getRight(density, direction) / px, maxHeight.value - insets.getBottom(density) / px,
        ).deflate(8f)
        val fit = Fit(room, Offset(from.right / px - 12, from.bottom / px + 5))
        val balloon = remember(fit) { balloon(fit.tail) }
        Canvas(
            Modifier.fillMaxSize().graphicsLayer {
                transformOrigin = TransformOrigin(fit.tip.x * px / size.width, fit.tip.y * px / size.height)
                scaleX = grown
                scaleY = grown
                rotationZ = (1 - grown) * 9
                alpha = (grown * 4).coerceIn(0f, 1f)
            }
        ) {
            withTransform({
                scale(px, px, Offset.Zero)
                translate(fit.center.x, fit.center.y)
                scale(fit.scale, fit.scale, Offset.Zero)
            }) {
                balloon.forEach { drawPath(it, Look.Ink) }
                withTransform({ translate(-WIDTH / 2, -143f) }) {
                    Figure(this, measurer, plain, ((grown - 0.45f) / 0.4f).coerceIn(0f, 1f)).draw(words)
                }
            }
        }
    }
}

private val SHADE = Color(0xFF0B0B0B)

/** Half of the balloon, in dp. */
private const val ACROSS = 196f
private const val DOWN = 180f
/** How far the tail reaches above the balloon. */
private const val TAIL = 18f

/** How large the balloon can be in [room], and where, if its tail should end at [wanted]. */
private data class Fit(val room: Rect, val wanted: Offset) {
    val scale = minOf(1f, room.width / (ACROSS * 2), room.height / (DOWN * 2 + TAIL))
    /** With little space below the words, the balloon moves up and over them. */
    val tip = Offset(
        wanted.x.coerceIn(room.left, room.right),
        wanted.y.coerceIn(room.top, maxOf(room.top, room.bottom - (DOWN * 2 + TAIL) * scale)),
    )
    val center = Offset(
        // Preferably with the tail at the right end.
        (tip.x - 169.5f * scale).coerceIn(room.left + ACROSS * scale, maxOf(room.left, room.right - ACROSS * scale)),
        tip.y + (TAIL + DOWN) * scale,
    )
    /** Where the tail ends, from the center. */
    val tail = (tip.x - center.x) / scale
}

/**
 * A balloon as in a comic, around (0, 0): a superellipse, so nearly an oval, with just enough of a
 * corner for the drawing to fit in, and a tail that swings up to the words it comes from.
 */
private fun balloon(tail: Float): List<Path> {
    val n = 3.5
    val body = Path()
    for (i in 0 until 240) {
        val c = cos(i / 120.0 * PI)
        val s = sin(i / 120.0 * PI)
        val x = (ACROSS * sign(c) * abs(c).pow(2 / n)).toFloat()
        val y = (DOWN * sign(s) * abs(s).pow(2 / n)).toFloat()
        if (i == 0) body.moveTo(x, y) else body.lineTo(x, y)
    }
    body.close()
    fun top(x: Float) = (-DOWN * (1 - min(1.0, abs(x / ACROSS).toDouble()).pow(n)).pow(1 / n)).toFloat()
    val left = tail - 66
    val right = tail - 32
    val swing = Path().apply {
        moveTo(left, top(left) + 5)
        lineTo(left, top(left) + 0.2f)
        quadraticTo(tail - 22, top(left) - 5, tail, -DOWN - TAIL)
        quadraticTo(tail - 11, top(right) - 8, right + 6, top(right + 6) + 0.2f)
        lineTo(right, top(right) + 9)
        close()
    }
    return listOf(body, swing)
}

/** The words of the drawing, exactly as Photoshop has them. */
private data class GuideWords(
    val edit: String, val preferences: String, val plugins: String, val enable: String, val name: String,
    val server: String, val password: String, val rule: String, val ip: String,
    val passwordStep: String, val ipStep: String,
) {
    /** For those who cannot see the drawing. */
    val spoken get() = "$edit > $preferences > $plugins. $enable. $password: $rule. $passwordStep. $ip: $ipStep."
}

private const val WIDTH = 316f

/**
 * The plug-in page of Photoshop's preferences, in dp from its upper left corner: what matters in
 * words, everything else as bars in the places where it is.
 */
private class Figure(
    private val on: DrawScope, private val measurer: TextMeasurer, private val plain: Density, private val alpha: Float,
) {
    /** Writes on the base line [y] and returns the width. Too long words are made smaller to fit in [room]. */
    private fun text(x: Float, y: Float, words: String, size: Float, color: Color, strong: Boolean = false, room: Float = 300f): Float {
        val style = TextStyle(fontSize = size.sp, fontWeight = if (strong) FontWeight.Bold else FontWeight.Normal)
        val line = measurer.measure(words, style, maxLines = 1, softWrap = false, density = plain)
        val px = plain.density
        val shrink = min(1f, room / (line.size.width / px))
        on.withTransform({
            translate(x, y)
            scale(shrink / px, shrink / px, Offset.Zero)
        }) { drawText(line, color, Offset(0f, -line.firstBaseline), alpha) }
        return line.size.width / px * shrink
    }

    private fun box(x: Float, y: Float, w: Float, h: Float, r: Float, color: Color, line: Float = 0f) = on.drawRoundRect(
        color, Offset(x, y), Size(w, h), CornerRadius(r), alpha = alpha,
        style = if (line == 0f) Fill else Stroke(line),
    )

    private fun bar(x: Float, y: Float, w: Float) = box(x, y - 3, w, 6f, 3f, FAINT)

    private fun badge(x: Float, y: Float, n: Int, edge: Boolean = true) {
        if (edge) on.drawCircle(Look.Ink, 10f, Offset(x, y), alpha)
        on.drawCircle(DARK, 9f, Offset(x, y), alpha)
        val digit = measurer.measure("$n", TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.Bold), density = plain)
        text(x - digit.size.width / plain.density / 2, y + 4, "$n", 11.5f, Look.Ink, true)
    }

    private fun line(color: Color, width: Float, spots: List<Offset>) = on.drawPath(
        Path().apply { spots.forEachIndexed { i, it -> if (i == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) } },
        color, alpha, Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )

    fun draw(words: GuideWords) {
        // How to get there.
        val arrow = 10 + text(2f, 13f, words.edit, 13f, NOTE)
        line(NOTE, 1.5f, listOf(Offset(arrow, 4.5f), Offset(arrow + 4, 8.5f), Offset(arrow, 12.5f)))
        text(arrow + 12, 13f, words.preferences, 13f, DARK, true, WIDTH - arrow - 40)

        // The window, with the list of pages at its left.
        val top = 26f
        val high = 206f
        val side = 88f
        box(0.75f, top, WIDTH - 1.5f, high, 12f, DARK, 1.5f)
        on.drawLine(DARK, Offset(side, top), Offset(side, top + high), 1.5f, alpha = alpha)
        PAGES.forEachIndexed { i, w -> bar(14f, top + 16 + i * 16, w) }
        box(6f, top + 173, side - 12, 26f, 8f, DARK)
        text(16f, top + 190.5f, words.plugins, 13f, Look.Ink, true, 58f)
        badge(side - 1, top + 173, 1)

        // The generator, which nobody needs here.
        val left = side + 14
        val middle = left + 84
        val field = WIDTH - 25 - middle
        box(left + 1, top + 12, 12f, 12f, 3f, FAINT, 1.5f)
        bar(left + 22, top + 18, 66f)

        // The remote connections, in a frame of their own.
        val y = top + 36
        box(left - 6, y, WIDTH - left - 4, 128f, 9f, FAINT, 1.2f)
        box(left + 1, y + 11, 15f, 15f, 4f, DARK)
        line(Look.Ink, 1.9f, listOf(Offset(left + 4.8f, y + 18.8f), Offset(left + 7.6f, y + 21.6f), Offset(left + 12.6f, y + 15.8f)))
        text(left + 23, y + 23, words.enable, 13f, DARK, true, 170f)
        badge(WIDTH - 10, y + 18.5f, 2)
        text(left + 2, y + 50, words.name, 12f, NOTE, room = 78f)
        box(middle, y + 36, field, 21f, 5f, SOFT, 1.2f)
        text(middle + 7, y + 50.3f, words.server, 11f, NOTE, room = field - 12)
        text(left + 2, y + 77, words.password, 12f, DARK, true, 78f)
        box(middle, y + 63, field, 21f, 5f, DARK, 1.6f)
        for (i in 0 until 6) on.drawCircle(DARK, 2.3f, Offset(middle + 11 + i * 8, y + 73.5f), alpha)
        badge(WIDTH - 10, y + 73.5f, 3)
        text(middle, y + 97, words.rule, 11f, NOTE, room = field + 4)
        text(left + 2, y + 117, words.ip, 12f, DARK, true, 78f)
        // An example, never an address of this network.
        text(middle, y + 117, "192.168.1.10", 13f, DARK, true, field - 4)
        badge(WIDTH - 10, y + 112.5f, 4)

        box(left + 1, top + 181, 12f, 12f, 3f, FAINT)
        bar(left + 22, top + 187, 104f)

        // What the last two are for.
        listOf(3 to words.passwordStep, 4 to words.ipStep).forEachIndexed { i, (n, step) ->
            val at = top + high + 25 + i * 25
            badge(10f, at - 4.5f, n, edge = false)
            text(27f, at, step, 12.5f, DARK, room = 280f)
        }
    }

    private companion object {
        val FAINT = Color(0xFFD2D2D2)
        val SOFT = Color(0xFF8A8A8A)
        val NOTE = Color(0xFF5C5C5C)
        val DARK = Look.Ground
        /** Lengths of the names above the plug-in page. */
        val PAGES = listOf(34f, 46f, 24f, 24f, 42f, 36f, 24f, 50f, 44f, 58f)
    }
}
