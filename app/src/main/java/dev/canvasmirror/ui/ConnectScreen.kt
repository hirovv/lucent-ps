package dev.canvasmirror.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import dev.canvasmirror.Computer
import dev.canvasmirror.Link
import dev.canvasmirror.MirrorViewModel
import dev.canvasmirror.Problem
import dev.canvasmirror.R
import kotlinx.coroutines.delay

/** With more computers than this, the rest are folded away. */
private const val FOLD = 5

internal const val MOVE = 300

private const val READING = 2_500L

/** Swallows touches while things move, so that nobody taps what has just slid under the finger. */
private fun Modifier.untouchable(on: Boolean) = if (!on) this else pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
    }
}

private val opening = expandVertically(tween(MOVE), Alignment.Top) + fadeIn(tween(MOVE))
private val closing = shrinkVertically(tween(MOVE), Alignment.Top) + fadeOut(tween(MOVE))

/**
 * The computers used before, or the form for another one. Before the first connection, computers
 * found nearby push the form down and fold it away, unless someone is already filling it in. The
 * title and the instructions above stay as they are, for people who are here for the first time.
 */
@Composable
fun ConnectScreen(model: MirrorViewModel, connecting: Boolean) {
    val computers = model.computers
    val problem = (model.link as? Link.Idle)?.problem
    var adding by rememberSaveable { mutableStateOf(false) }
    var address by rememberSaveable { mutableStateOf("") }
    // Not saveable: a password must not end up in the system's saved state.
    var password by remember { mutableStateOf("") }
    var remembered by rememberSaveable { mutableStateOf(false) }
    val first = computers.isEmpty()
    val form = adding || first
    val focus = LocalFocusManager.current
    val nearby = model.nearby

    // Up here, because turning the device rebuilds everything further down.
    var cards by remember { mutableStateOf(emptyList<String>()) }
    var chosen by remember { mutableStateOf<String?>(null) }
    var manual by remember { mutableStateOf(false) }
    var unfolded by remember { mutableStateOf(false) }
    var typing by remember { mutableStateOf(false) }
    var guide by remember { mutableStateOf(false) }
    var hint by remember { mutableStateOf(Rect.Zero) }
    val reveal = updateTransition(first && cards.isNotEmpty(), "found")
    val revealed = reveal.targetState
    // Nothing moves behind the guide either.
    val busy = connecting || guide || chosen != null ||
        ((!revealed || manual) && (typing || address.isNotEmpty() || password.isNotEmpty()))

    val arrival = remember { Arrival() }
    LaunchedEffect(arrival.moving) { arrival.run() }
    // Time to read the page, before anything on it moves.
    var read by remember { mutableStateOf(model.welcomed) }
    LaunchedEffect(Unit) {
        delay(READING)
        read = true
    }

    fun show(found: Set<String>) {
        if (cards.isEmpty() && found.isNotEmpty()) {
            arrival.begin(if (model.welcomed) emptyList() else found.inOrder().take(FOLD))
            model.welcomed = true
        }
        // What is on screen keeps its place.
        cards = cards.filter { it in found } + (found - cards.toSet()).inOrder()
    }
    LaunchedEffect(first, nearby, busy, read) {
        if (first && read && nearby.searched && !nearby.searching && !busy) show(nearby.answering)
    }

    /** Opens the card of [at], or closes the open one. What was typed for one address never stays for another. */
    fun choose(at: String?) {
        focus.clearFocus()
        model.clearProblem()
        chosen = at
        address = at.orEmpty()
        password = ""
        remembered = false
        manual = false
    }

    fun edit(at: String, keep: Boolean) {
        address = at
        password = ""
        remembered = keep
        adding = true
    }
    LaunchedEffect(Unit) { model.search() }
    LaunchedEffect(problem) {
        // A saved password that no longer works has to be typed again.
        if (problem == Problem.Refused && !form) edit(model.latest, true)
    }
    BackHandler(enabled = adding && computers.isNotEmpty() && !connecting) {
        adding = false
        model.clearProblem()
    }

    BackHandler(enabled = first && revealed && (chosen != null || manual) && !connecting) { choose(null) }

    BoxWithConstraints(Modifier.fillMaxSize().drawBehind { drawRulers() }) {
        val wide = maxWidth > maxHeight && maxWidth >= 560.dp
        val intro = @Composable {
            if (form) {
                GuideHint({ hint = it }) {
                    focus.clearFocus()
                    guide = true
                }
            }
            Words(stringResource(R.string.connect_title), Look.Title)
            if (form) Words(stringResource(R.string.connect_help), Look.Body, Modifier.padding(top = 12.dp))
        }
        val content = @Composable {
            val strangers = (nearby.answering - computers.map { it.address }.toSet()).inOrder()
            // With one computer missing, a new address may well be that computer.
            val missing = computers.filter { nearby.answers(it.address) == false }.singleOrNull()
                ?.takeIf { it.secret != null }
            if (first) {
                val fresh = if (nearby.searching) 0 else (nearby.answering - cards.toSet()).size
                SearchLine(
                    if (revealed) arrival else null,
                    found = if (busy) fresh else 0,
                    searching = nearby.searching || (!read && fresh > 0), enabled = !connecting,
                    onShow = {
                        if (chosen != null) choose(null)
                        focus.clearFocus()
                        manual = false
                        show(nearby.answering)
                    },
                    onSearch = model::search,
                )
                reveal.AnimatedVisibility({ it }, enter = opening, exit = closing) {
                    Column {
                        Folded(cards, unfolded, { unfolded = true }) { at ->
                            FoundCard(
                                at, arrival, open = chosen == at, dim = chosen != null || manual, enabled = !connecting,
                                onOpen = { choose(if (chosen == at) null else at) },
                            ) {
                                PasswordPart(
                                    model, connecting, problem, at, password, { password = it },
                                    remembered, { remembered = it }, focused = true,
                                )
                            }
                        }
                        Aside(stringResource(R.string.by_hand), Modifier.appearing(arrival), !connecting) {
                            if (chosen != null || manual) {
                                val open = !manual
                                choose(null)
                                manual = open
                            } else {
                                manual = true
                            }
                        }
                    }
                }
                AnimatedVisibility(!revealed || manual, enter = opening, exit = closing) {
                    // The same space at the top whether the form is leaving or coming back.
                    Column(Modifier.padding(top = 12.dp).onFocusChanged { typing = it.hasFocus }) {
                        NewComputer(
                            model, connecting, problem, address, { address = it }, password, { password = it },
                            remembered, { remembered = it },
                        )
                    }
                }
            } else if (form) {
                NewComputer(
                    model, connecting, problem, address, { address = it }, password, { password = it },
                    remembered, { remembered = it },
                )
                if (!connecting) {
                    Aside(stringResource(R.string.back_to_list), Modifier.padding(top = 4.dp)) {
                        adding = false
                        model.clearProblem()
                    }
                }
            } else {
                for (computer in computers) {
                    key(computer.address) {
                        ComputerRow(
                            computer, connecting = connecting && model.latest == computer.address, enabled = !connecting,
                            answering = nearby.answers(computer.address),
                            onOpen = {
                                model.clearProblem()
                                if (!model.connect(computer)) edit(computer.address, computer.secret != null)
                            },
                            onCancel = model::disconnect,
                            onForget = { model.forget(computer) },
                        )
                    }
                }
                if (!connecting) {
                    Strangers(strangers, missing, unfolded, { unfolded = true }, { edit(it, false) }) { computer, at ->
                        model.clearProblem()
                        if (!model.connectMoved(computer, at)) edit(at, true)
                    }
                }
                if (problem != null) ProblemText(problem, Modifier.padding(top = 12.dp))
                if (!connecting) {
                    Action(stringResource(R.string.another), Modifier.padding(top = 8.dp)) {
                        model.clearProblem()
                        edit("", false)
                    }
                }
            }
            if (nearby.crowded && !connecting) {
                Words(
                    stringResource(R.string.crowded), Look.Small.copy(color = Look.Alert),
                    Modifier.padding(top = 12.dp).semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            if (!first && !connecting) {
                val searching = nearby.searching
                Box(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .clickable(!searching, role = Role.Button) { model.search() },
                    Alignment.Center,
                ) {
                    Words(stringResource(if (searching) R.string.searching else R.string.search_again), Look.Small)
                }
            }
        }
        // Fixed at the top before the first connection, so that the instructions never move.
        // Room for the hint above the title, too.
        val top = if (first) maxOf(48.dp, maxHeight * (if (wide) 0.1f else 0.2f)) else if (form) 48.dp else 40.dp
        val page = Modifier.align(if (first) Alignment.TopCenter else Alignment.Center).windowInsetsPadding(WindowInsets.safeDrawing)
            .then(if (guide) Modifier.clearAndSetSemantics {} else Modifier)
            .untouchable(reveal.isRunning || (revealed && arrival.settling))
            .verticalScroll(rememberScrollState())
            .padding(start = 40.dp, end = 24.dp, top = top, bottom = 24.dp)
        if (wide) {
            Row(page.widthIn(max = 960.dp), Arrangement.spacedBy(48.dp)) {
                Column(Modifier.weight(1f)) { intro() }
                Column(Modifier.weight(1f)) { content() }
            }
        } else {
            Column(page.widthIn(max = 480.dp)) {
                intro()
                Spacer(Modifier.height(if (first) 8.dp else if (form) 36.dp else 24.dp))
                content()
            }
        }
        Guide(guide && form, hint) { guide = false }
    }
}

@Composable
private fun NewComputer(
    model: MirrorViewModel,
    connecting: Boolean,
    problem: Problem?,
    address: String,
    onAddress: (String) -> Unit,
    password: String,
    onPassword: (String) -> Unit,
    remembered: Boolean,
    onRemembered: (Boolean) -> Unit,
) {
    Field(
        stringResource(R.string.address), address, onAddress, !connecting,
        example = stringResource(R.string.address_example),
        keyboard = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
    )
    Spacer(Modifier.height(16.dp))
    PasswordPart(model, connecting, problem, address, password, onPassword, remembered, onRemembered)
}

/** The password for [address], and the button that sends it there. */
@Composable
private fun PasswordPart(
    model: MirrorViewModel,
    connecting: Boolean,
    problem: Problem?,
    address: String,
    password: String,
    onPassword: (String) -> Unit,
    remembered: Boolean,
    onRemembered: (Boolean) -> Unit,
    focused: Boolean = false,
) {
    val focus = LocalFocusManager.current
    val requester = remember { FocusRequester() }
    if (focused) LaunchedEffect(Unit) { requester.requestFocus() }
    val complete = address.isNotBlank() && password.isNotEmpty()
    val connect = {
        if (complete && !connecting) {
            focus.clearFocus()
            model.connect(address, password, remembered)
        }
    }
    Field(
        stringResource(R.string.password), password, onPassword, !connecting, secret = true,
        keyboard = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
        modifier = Modifier.focusRequester(requester),
        onGo = connect,
    )
    Toggle(stringResource(R.string.remember), remembered, Modifier.padding(vertical = 4.dp), onRemembered)
    if (problem != null) ProblemText(problem, Modifier.padding(bottom = 16.dp))
    val ready = complete || connecting
    Box(
        Modifier.fillMaxWidth().heightIn(min = 54.dp).clip(Look.Control)
            .background(if (ready && !connecting) Look.Ink else Look.Raised)
            .clickable(enabled = ready, role = Role.Button) { if (connecting) model.disconnect() else connect() },
        Alignment.Center,
    ) {
        val color = if (connecting) Look.Ink else if (ready) Look.Ground else Look.Quiet
        Words(
            stringResource(if (connecting) R.string.cancel else R.string.connect),
            Look.Strong.copy(color = color), Modifier.padding(12.dp),
        )
    }
}

/** Numbers in addresses in their natural order: .9 before .10. */
private fun Set<String>.inOrder() = sortedWith(compareBy({ it.length }, { it }))

/** One line of fixed height, so that news in it moves nothing. */
@Composable
private fun SearchLine(
    arrival: Arrival?,
    found: Int,
    searching: Boolean,
    enabled: Boolean,
    onShow: () -> Unit,
    onSearch: () -> Unit,
) {
    var width by remember { mutableIntStateOf(0) }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).onSizeChanged { width = it.width }
            .clickable(null, null, enabled && !searching, role = Role.Button) { if (found > 0) onShow() else onSearch() },
        Arrangement.SpaceBetween, Alignment.CenterVertically,
    ) {
        val polite = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
        if (enabled && found > 0) {
            Words(stringResource(R.string.found_meanwhile, found), Look.Label, polite)
        } else {
            if (arrival != null) {
                // First large in the middle of the empty space, then the heading of what comes there.
                Words(
                    stringResource(R.string.nearby), Look.Strong.copy(color = Look.Ink),
                    polite.graphicsLayer {
                        arrival.tick
                        val come = Arrival.ease(arrival.time, Arrival.SHOWN, Arrival.COME)
                        val away = 1 - Arrival.ease(arrival.time, Arrival.LEAVE, Arrival.MOVE)
                        transformOrigin = TransformOrigin(0f, 0.5f)
                        scaleX = 1 + away * 0.9f
                        scaleY = scaleX
                        alpha = come
                        translationX = (width - size.width * scaleX) / 2 * away
                        translationY = (128 + 12 * (1 - come)) * away * density
                    },
                )
            }
            if (enabled) {
                Words(
                    stringResource(if (searching) R.string.searching else R.string.search_again), Look.Small,
                    if (arrival != null) Modifier.appearing(arrival) else Modifier,
                )
            }
        }
    }
}

/** The first few of [addresses], and a button for the others. They scroll with the page. */
@Composable
private fun Folded(
    addresses: List<String>,
    unfolded: Boolean,
    onUnfold: () -> Unit,
    item: @Composable (String) -> Unit,
) {
    val folded = !unfolded && addresses.size > FOLD
    for (address in if (folded) addresses.take(FOLD) else addresses) key(address) { item(address) }
    if (folded) Action(stringResource(R.string.show_all, addresses.size), Modifier, onClick = onUnfold)
}

/** Comes with the water. */
private fun Modifier.appearing(arrival: Arrival) = graphicsLayer {
    arrival.tick
    alpha = part(arrival.time, Arrival.POUR, 0.4).toFloat()
}

/**
 * The brightest thing on the page: a tank full of water with the address in it. A tap breaks it, and
 * asks for the password below while the water runs out. Then it stays empty.
 */
@Composable
private fun FoundCard(
    address: String,
    arrival: Arrival,
    open: Boolean,
    dim: Boolean,
    enabled: Boolean,
    onOpen: () -> Unit,
    content: @Composable () -> Unit,
) {
    val note = stringResource(if (open) R.string.name_later else R.string.tap_for_password)
    val dimness by animateFloatAsState(if (dim && !open) 1f else 0f, tween(MOVE), label = "dim")
    val painter = remember { TankPainter() }
    val density = LocalDensity.current.density
    var touched by remember { mutableFloatStateOf(0f) }
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        Box(
            Modifier.fillMaxWidth()
                .onSizeChanged { arrival.place(address, (it.width / density).toDouble(), (it.height / density).toDouble()) }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        touched = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial).position.x / density
                    }
                }
                // The water answers to the tap, so nothing else has to.
                .clickable(null, null, enabled, role = Role.Button) {
                    if (!open) arrival.crack(address, touched.toDouble())
                    onOpen()
                }
                .drawBehind {
                    arrival.tick
                    arrival.tank(address)?.let { with(painter) { drawBehind(it) } }
                }
        ) {
            // The address is there from the beginning, and turns dark where the water covers it.
            FoundText(address, note, Look.Ink, Look.Quiet, Modifier.appearing(arrival))
            FoundText(
                address, note, lerp(Look.Ground, Look.Ink, dimness), lerp(Look.Line, Look.Quiet, dimness),
                Modifier.clearAndSetSemantics {}.drawWithContent {
                    arrival.tick
                    arrival.tank(address)?.let { with(painter) { drawWater(it, dimness) { this@drawWithContent.drawContent() } } }
                },
            )
        }
        AnimatedVisibility(open, enter = opening, exit = closing) {
            Column(Modifier.padding(top = 14.dp, bottom = 8.dp)) { content() }
        }
    }
}

@Composable
private fun FoundText(address: String, note: String, main: Color, small: Color, modifier: Modifier) = Column(
    modifier.fillMaxWidth().heightIn(min = 76.dp).padding(horizontal = 16.dp, vertical = 12.dp),
    Arrangement.Center,
) {
    Words(address, Look.Found.copy(color = main), maxLines = 1)
    Words(note, Look.Small.copy(color = small))
}

/** Opens on a tap. Removing takes two, because the password would have to be typed again. */
@Composable
private fun ComputerRow(
    computer: Computer,
    connecting: Boolean,
    enabled: Boolean,
    answering: Boolean?,
    onOpen: () -> Unit,
    onCancel: () -> Unit,
    onForget: () -> Unit,
) {
    var sure by remember { mutableStateOf(false) }
    LaunchedEffect(sure) {
        if (sure) {
            delay(4_000)
            sure = false
        }
    }
    // Bright is what a tap connects to right away.
    val bright = answering == true && !connecting
    val quiet = if (bright) Look.Small.copy(color = Look.Line) else Look.Small
    Row(
        Modifier.fillMaxWidth().padding(bottom = 8.dp).heightIn(min = 72.dp).clip(Look.Card)
            .background(if (bright) Look.Ink else Look.Raised),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            Modifier.weight(1f).clickable(enabled, role = Role.Button, onClick = onOpen)
                .heightIn(min = 72.dp).padding(horizontal = 16.dp, vertical = 12.dp),
            Arrangement.Center,
        ) {
            val color = if (bright) Look.Ground else if (answering == false && !connecting) Look.Quiet else Look.Ink
            Words(computer.name.ifEmpty { computer.address }, Look.Strong.copy(color = color), maxLines = 1)
            val note = when {
                connecting -> stringResource(R.string.connecting)
                answering == false -> stringResource(R.string.not_answering)
                computer.secret == null -> stringResource(R.string.needs_password)
                answering == true -> stringResource(R.string.answering)
                else -> null
            }
            val below = listOfNotNull(computer.address.takeIf { computer.name.isNotEmpty() }, note)
            if (below.isNotEmpty()) Words(below.joinToString("  "), quiet, maxLines = 1)
        }
        val label = if (connecting) R.string.stop else if (sure) R.string.really_remove else R.string.remove
        Box(
            Modifier.heightIn(min = 72.dp).widthIn(min = 64.dp)
                .clickable(enabled || connecting, role = Role.Button) {
                    if (connecting) onCancel() else if (sure) onForget() else sure = true
                }
                .padding(horizontal = 14.dp),
            Alignment.Center,
        ) {
            Words(stringResource(label), if (sure || connecting) quiet.copy(color = if (bright) Look.Ground else Look.Ink) else quiet)
        }
    }
}

/**
 * Addresses that answered but were never connected. A saved password goes to one of them only
 * after a second, explicit choice.
 */
@Composable
private fun Strangers(
    addresses: List<String>,
    missing: Computer?,
    unfolded: Boolean,
    onUnfold: () -> Unit,
    onOpen: (String) -> Unit,
    onMoved: (Computer, String) -> Unit,
) {
    if (addresses.isEmpty()) return
    var asked by remember(addresses, missing) { mutableStateOf<String?>(null) }
    Words(stringResource(R.string.nearby), Look.Small, Modifier.padding(top = 8.dp, bottom = 6.dp))
    Folded(addresses, unfolded, onUnfold) { address ->
        val name = missing?.run { name.ifEmpty { this.address } }
        Column(
            Modifier.fillMaxWidth().padding(bottom = 8.dp).clip(Look.Card).background(Look.Panel)
                .clickable(role = Role.Button) { if (missing == null) onOpen(address) else asked = address }
                .heightIn(min = 60.dp).padding(horizontal = 16.dp, vertical = 12.dp),
            Arrangement.Center,
        ) {
            Words(address, Look.Label, maxLines = 1)
            if (name != null) Words(stringResource(R.string.maybe_moved, name), Look.Small)
            if (missing != null && asked == address) {
                Words(
                    stringResource(R.string.moved_warning), Look.Small.copy(color = Look.Alert),
                    Modifier.padding(top = 8.dp),
                )
                Action(stringResource(R.string.use_saved), Modifier.padding(top = 8.dp)) { onMoved(missing, address) }
                Action(stringResource(R.string.other_one), Modifier.padding(top = 8.dp)) { onOpen(address) }
            }
        }
    }
    Spacer(Modifier.height(8.dp))
}

@Composable
private fun Action(label: String, modifier: Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        modifier.fillMaxWidth().heightIn(min = 52.dp).clip(Look.Control).background(Look.Raised)
            .clickable(enabled, role = Role.Button, onClick = onClick),
        Alignment.Center,
    ) {
        Words(label, Look.Label.copy(color = if (enabled) Look.Ink else Look.Quiet), Modifier.padding(12.dp))
    }
}

/** Rarely needed, so only words. */
@Composable
private fun Aside(label: String, modifier: Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        modifier.fillMaxWidth().heightIn(min = 52.dp).clip(Look.Control)
            .clickable(enabled, role = Role.Button, onClick = onClick),
        Alignment.Center,
    ) {
        Words(label, Look.Label.copy(color = Look.Quiet), Modifier.padding(12.dp))
    }
}

@Composable
private fun ProblemText(problem: Problem, modifier: Modifier) = Words(
    stringResource(problem.text()), Look.Body.copy(color = Look.Alert),
    modifier.semantics { liveRegion = LiveRegionMode.Polite },
)

fun Problem.text() = when (this) {
    Problem.BadAddress -> R.string.bad_address
    Problem.Unreachable -> R.string.unreachable
    Problem.Refused -> R.string.refused
    Problem.Lost -> R.string.lost
    Problem.Unresponsive -> R.string.unresponsive
    Problem.NetworkChanged -> R.string.network_changed
}

@Composable
private fun Field(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    enabled: Boolean,
    keyboard: KeyboardOptions,
    modifier: Modifier = Modifier,
    example: String = "",
    secret: Boolean = false,
    onGo: () -> Unit = {},
) {
    var focused by remember { mutableStateOf(false) }
    var visible by remember { mutableStateOf(false) }
    Column {
        Words(label, Look.Small, Modifier.padding(bottom = 6.dp))
        Row(
            Modifier.fillMaxWidth().heightIn(min = 54.dp).clip(Look.Control).background(Look.Raised)
                .border(1.5.dp, if (focused) Look.Ink else Color.Transparent, Look.Control),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicTextField(
                value, onChange,
                modifier.weight(1f).onFocusChanged { focused = it.isFocused }
                    .semantics { contentDescription = label }
                    .padding(16.dp),
                enabled = enabled,
                textStyle = Look.Label,
                singleLine = true,
                cursorBrush = SolidColor(Look.Ink),
                visualTransformation =
                    if (secret && !visible) PasswordVisualTransformation() else VisualTransformation.None,
                keyboardOptions = keyboard,
                keyboardActions = if (secret) KeyboardActions(onGo = { onGo() }) else KeyboardActions.Default,
                decorationBox = { field ->
                    Box {
                        if (value.isEmpty()) Words(example, Look.Label.copy(color = Look.Quiet.copy(alpha = 0.6f)))
                        field()
                    }
                },
            )
            if (secret) {
                Box(
                    Modifier.heightIn(min = 48.dp).widthIn(min = 56.dp)
                        .clickable(role = Role.Button) { visible = !visible },
                    Alignment.Center,
                ) {
                    Words(stringResource(if (visible) R.string.hide else R.string.show), Look.Small)
                }
            }
        }
    }
}

/** A small box that is filled when on. */
@Composable
fun Toggle(label: String, on: Boolean, modifier: Modifier = Modifier, onChange: (Boolean) -> Unit) {
    Row(
        modifier.heightIn(min = 48.dp).toggleable(on, role = Role.Switch, onValueChange = onChange),
        Arrangement.spacedBy(9.dp), Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(14.dp).border(1.5.dp, if (on) Look.Ink else Look.Quiet, RoundedCornerShape(4.5.dp)).padding(3.5.dp)
                .background(if (on) Look.Ink else Color.Transparent, RoundedCornerShape(2.dp))
        )
        Words(label, Look.Label.copy(color = if (on) Look.Ink else Look.Quiet), maxLines = 1)
    }
}

/** Rulers along the top and left edges, as around a canvas. */
private fun DrawScope.drawRulers() {
    val step = 8.dp.toPx()
    var i = 1
    while (i * step < maxOf(size.width, size.height)) {
        val length = (if (i % 10 == 0) 18.dp else if (i % 5 == 0) 11.dp else 6.dp).toPx()
        val at = i * step
        drawLine(Look.Line, Offset(at, 0f), Offset(at, length), 1f)
        drawLine(Look.Line, Offset(0f, at), Offset(length, at), 1f)
        i++
    }
}
