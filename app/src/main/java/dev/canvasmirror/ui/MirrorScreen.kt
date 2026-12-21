package dev.canvasmirror.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.canvasmirror.CanvasViewport.Mode
import dev.canvasmirror.Frame
import dev.canvasmirror.Link
import dev.canvasmirror.MirrorViewModel
import dev.canvasmirror.R
import dev.canvasmirror.Timing
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

@Composable
fun MirrorScreen(model: MirrorViewModel, onImmersive: (Boolean) -> Unit) {
    val motion = rememberCanvasMotion(model.viewport)
    val frame = model.frame
    var shown by remember { mutableStateOf(true) }
    var uses by remember { mutableIntStateOf(0) }
    val controls = shown || frame == null
    // Longer, or forever, for people whose accessibility settings ask for it.
    val linger = LocalAccessibilityManager.current
        ?.calculateRecommendedTimeoutMillis(4_000, containsIcons = false, containsText = true, containsControls = true)
        ?: 4_000

    LaunchedEffect(shown, uses, frame == null) {
        if (shown && frame != null) {
            delay(linger)
            shown = false
        }
    }
    LaunchedEffect(controls) { onImmersive(!controls) }

    BoxWithConstraints(Modifier.fillMaxSize().keepScreenOn()) {
        val vertical = maxWidth > maxHeight
        val description = stringResource(R.string.canvas, frame?.info?.name.orEmpty())
        CanvasSurface(
            model.viewport, motion, { model.frame }, { shown = !shown },
            Modifier.fillMaxSize().semantics { contentDescription = description },
        )

        if (frame == null) {
            val message = if (model.empty) R.string.no_canvas else R.string.loading
            Words(stringResource(message), Look.Body, Modifier.align(Alignment.Center).padding(24.dp))
        }

        Column(
            Modifier.align(Alignment.TopStart).padding(end = if (vertical && controls) PANEL_WIDTH else 0.dp)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Start)),
        ) {
            AnimatedVisibility(controls && frame != null, enter = fadeIn(), exit = fadeOut()) {
                if (frame != null) About(frame, model.lossless) { model.toggleTiming(); uses++ }
            }
            // Stays while the controls are hidden, to be watched while working in Photoshop.
            if (model.timed && frame != null) TimingLine(frame.timing)
            (model.link as? Link.Retrying)?.let {
                Words(
                    stringResource(it.problem.text()), Look.Strong,
                    Modifier.padding(start = 8.dp, top = 8.dp).clip(Look.Control).background(Look.Ink)
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }

        // Any touch on the panel keeps it open a while longer.
        val touch = Modifier.pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                uses++
            }
        }
        AnimatedVisibility(
            controls, Modifier.align(if (vertical) Alignment.CenterEnd else Alignment.BottomCenter),
            enter = fadeIn() + if (vertical) slideInHorizontally { it / 3 } else slideInVertically { it / 3 },
            exit = fadeOut() + if (vertical) slideOutHorizontally { it / 3 } else slideOutVertically { it / 3 },
        ) {
            if (vertical) SidePanel(model, motion, touch) { uses++ } else BottomPanel(model, motion, touch) { uses++ }
        }
    }
}

private val PANEL_WIDTH = 168.dp

@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun About(frame: Frame, lossless: Boolean, onLongPress: () -> Unit) {
    val info = frame.info
    val untagged = stringResource(R.string.untagged)
    val reduced = stringResource(R.string.reduced, (info.maxResolution * 100).roundToInt())
    val details = buildList {
        add("${info.width} × ${info.height}")
        add(info.profile.ifEmpty { untagged })
        if (info.maxResolution < 0.995f) add(reduced)
    }
    Column(
        Modifier.padding(start = 8.dp, top = 8.dp).clip(Look.Control).background(Look.Panel).widthIn(max = 420.dp)
            .combinedClickable(
                interactionSource = null, indication = null,
                onLongClickLabel = stringResource(R.string.timing_toggle), onLongClick = onLongPress, onClick = {},
            )
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Words(info.name, Look.Strong.copy(color = Look.Ink), maxLines = 1)
        Words(details.joinToString("  "), Look.Small, maxLines = 2)
        if (lossless) Words(stringResource(R.string.lossless_note), Look.Small)
    }
}

@Composable
private fun TimingLine(timing: Timing) = with(timing) {
    Words(
        stringResource(R.string.timing, waiting, photoshop, transfer, decrypting, decoding, total, kilobytes),
        Look.Small,
        Modifier.padding(start = 8.dp, top = 8.dp).clip(Look.Control).background(Look.Panel).widthIn(max = 420.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@Composable
private fun BottomPanel(model: MirrorViewModel, motion: CanvasMotion, modifier: Modifier, onUse: () -> Unit) {
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)).background(Look.Panel)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)),
    ) {
        Row(Modifier.padding(start = 14.dp, end = 8.dp, top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Modes(model, motion, false)
            Spacer(Modifier.weight(1f))
            Readout(model, Modifier.padding(end = 12.dp))
        }
        ZoomTape(model.viewport, false, { motion.stop(); onUse() }, Modifier.fillMaxWidth().height(48.dp))
        Row(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(24.dp), Alignment.CenterVertically) {
            Switches(model)
            Spacer(Modifier.weight(1f))
            Leave(model)
        }
    }
}

@Composable
private fun SidePanel(model: MirrorViewModel, motion: CanvasMotion, modifier: Modifier, onUse: () -> Unit) {
    Row(
        modifier.fillMaxHeight().clip(RoundedCornerShape(topStart = 24.dp, bottomStart = 24.dp)).background(Look.Panel)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.End))
            .width(PANEL_WIDTH),
    ) {
        ZoomTape(model.viewport, true, { motion.stop(); onUse() }, Modifier.width(60.dp).fillMaxHeight())
        Column(
            Modifier.weight(1f).fillMaxHeight()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical))
                .verticalScroll(rememberScrollState()).padding(start = 8.dp),
            Arrangement.Center,
        ) {
            Readout(model, Modifier.padding(start = 12.dp, top = 4.dp, bottom = 4.dp))
            Modes(model, motion, true)
            Column(Modifier.padding(start = 12.dp)) {
                Switches(model)
                Leave(model)
            }
        }
    }
}

@Composable
private fun Readout(model: MirrorViewModel, modifier: Modifier) {
    val text by remember(model) { derivedStateOf { percent(model.viewport.scale) } }
    Words(text, Look.Label.copy(fontSize = 20.sp, lineHeight = 28.sp, fontFeatureSettings = "tnum"), modifier, 1)
}

@Composable
private fun Modes(model: MirrorViewModel, motion: CanvasMotion, vertical: Boolean) {
    for ((mode, label) in listOf(Mode.Fit to R.string.fit, Mode.Fill to R.string.fill, Mode.Actual to R.string.actual)) {
        val on = model.viewport.mode == mode
        Box(
            Modifier.heightIn(min = 48.dp).widthIn(min = 60.dp)
                .selectable(on, null, null, role = Role.RadioButton) { motion.go(mode) }
                // A filled pill, lower than the area that can be touched.
                .drawBehind {
                    if (!on) return@drawBehind
                    val inset = 5.dp.toPx()
                    drawRoundRect(
                        Look.Ink, Offset(0f, inset), Size(size.width, size.height - inset * 2), CornerRadius(13.dp.toPx()),
                    )
                }
                .padding(horizontal = 14.dp),
            if (vertical) Alignment.CenterStart else Alignment.Center,
        ) {
            val style = if (on) Look.Strong.copy(fontSize = 15.sp) else Look.Label.copy(color = Look.Quiet)
            Words(stringResource(label), style, maxLines = 1)
        }
    }
}

@Composable
private fun Switches(model: MirrorViewModel) {
    Toggle(stringResource(R.string.follow), model.following, onChange = model::follow)
    Toggle(stringResource(R.string.lossless), model.lossless, onChange = model::useLossless)
}

@Composable
private fun Leave(model: MirrorViewModel) {
    Box(
        Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).clickable(role = Role.Button) { model.disconnect() },
        Alignment.CenterStart,
    ) {
        Words(stringResource(R.string.disconnect), Look.Label.copy(color = Look.Quiet), maxLines = 1)
    }
}
