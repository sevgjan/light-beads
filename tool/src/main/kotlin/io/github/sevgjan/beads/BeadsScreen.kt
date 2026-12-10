package io.github.sevgjan.beads

import android.view.KeyEvent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.drawText
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.compose.foundation.text.BasicText
import androidx.lifecycle.viewModelScope
import com.thelightphone.sdk.InitialScreen
import com.thelightphone.sdk.LightScreen
import com.thelightphone.sdk.LightVibrationUsage
import com.thelightphone.sdk.LightVibrationWaveform
import com.thelightphone.sdk.LightVibrator
import com.thelightphone.sdk.LightViewModel
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.vibrationAmplitudesOf
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightBottomBar
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightTheme
import com.thelightphone.sdk.ui.LightThemeController
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.sdk.ui.gridUnitsAsDp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.time.Duration.Companion.milliseconds

private val MARKER_FEEL = LightVibrationWaveform(
    durations = listOf(70, 60, 40).map { it.milliseconds },
    amplitudes = vibrationAmplitudesOf(255, 0, 160),
)
private val FINISH_FEEL = LightVibrationWaveform(
    durations = listOf(180, 120, 180, 120, 400).map { it.milliseconds },
    amplitudes = vibrationAmplitudesOf(200, 0, 200, 0, 255),
)

class BeadsViewModel(private val store: DataStore<Preferences>, private val vibrator: LightVibrator, val settings: BeadsSettings) : LightViewModel<Unit>() {
    val progress = MutableStateFlow(Progress())
    val hidden = MutableStateFlow(false)
    val strands = settings.strands.stateIn(viewModelScope, SharingStarted.Eagerly, Strand.ALL)
    private val tickMs = settings.tick.stateIn(viewModelScope, SharingStarted.Eagerly, BeadsSettings.TICKS[2])
    val style = settings.style.stateIn(viewModelScope, SharingStarted.Eagerly, BeadStyle.Classic)

    fun nextStyle() {
        val next = BeadStyle.entries[(style.value.ordinal + 1) % BeadStyle.entries.size]
        viewModelScope.launch { settings.setStyle(next) }
    }

    init {
        viewModelScope.launch {
            store.data.first()[KEY]?.let { raw -> runCatching { Json.decodeFromString(Progress.serializer(), raw) }.getOrNull() }
                ?.let { progress.value = it }
        }
        // When a counter is edited or removed, keep the place valid.
        viewModelScope.launch {
            strands.collect { list ->
                val p = progress.value
                val i = p.strand.coerceIn(list.indices)
                val st = list[i]
                if (i != p.strand || p.round >= st.rounds.size || p.n > st.rounds[p.round]) set(Progress(strand = i))
            }
        }
    }

    val strand: Strand get() = strands.value[progress.value.strand.coerceIn(strands.value.indices)]

    fun forward() = apply(Counting.forward(progress.value, strand))
    fun back() = apply(Counting.back(progress.value, strand))
    fun toggleHidden() { hidden.value = !hidden.value }
    fun reset() = set(Progress(strand = progress.value.strand))
    fun nextStrand() = set(Progress(strand = (progress.value.strand + 1) % strands.value.size))

    private fun apply(step: Counting.Step) {
        if (step.feel == Counting.Feel.None) return
        when (step.feel) {
            // Full strength: the LP3's motor can't go softer, so a weaker tick only gets shorter.
            Counting.Feel.Bead -> if (tickMs.value > 0) vibrator.vibrate(tickMs.value.milliseconds)
            Counting.Feel.Marker -> vibrator.vibrate(MARKER_FEEL, LightVibrationUsage.Alarm)
            Counting.Feel.Finish -> vibrator.vibrate(FINISH_FEEL, LightVibrationUsage.Alarm)
            Counting.Feel.None -> Unit
        }
        set(step.progress)
    }

    private fun set(p: Progress) {
        progress.value = p
        viewModelScope.launch { store.edit { it[KEY] = Json.encodeToString(Progress.serializer(), p) } }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        when {
            WheelKeys.turn(keyCode) > 0 -> forward()
            WheelKeys.turn(keyCode) < 0 -> back()
            WheelKeys.isPress(keyCode) -> if (event.repeatCount == 0) toggleHidden()
            keyCode == KeyEvent.KEYCODE_VOLUME_DOWN -> back()
            else -> return false
        }
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean = WheelKeys.isWheel(keyCode) || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN

    private companion object { val KEY = stringPreferencesKey("progress") }
}

@InitialScreen
class BeadsScreen(private val sealed: SealedLightActivity) : LightScreen<Unit, BeadsViewModel>(sealed) {
    override val viewModelClass: Class<BeadsViewModel> get() = BeadsViewModel::class.java
    override fun createViewModel() = BeadsViewModel(lightContext.dataStore, sealed.vibrator, BeadsSettings(lightContext.dataStore))

    @Composable
    override fun Content() {
        val themeColors by LightThemeController.colors.collectAsState()
        val p by viewModel.progress.collectAsState()
        val hidden by viewModel.hidden.collectAsState()
        val strands by viewModel.strands.collectAsState()
        val style by viewModel.style.collectAsState()
        val s = strands[p.strand.coerceIn(strands.indices)]
        val target = if (p.done) s.items.lastIndex.toFloat() else s.index(p.round, p.n).toFloat()
        val pos by animateFloatAsState(target, spring(dampingRatio = 0.8f, stiffness = 220f), label = "beads")

        LightTheme(colors = themeColors) {
            Column(Modifier.fillMaxSize().background(LightThemeTokens.colors.background)) {
                LightTopBar(
                    leftButton = LightBarButton.LightIcon(icon = LightIcons.SETTINGS, onClick = { navigateTo(screenFactory = { SettingsScreen(it, sealed, viewModel.settings) }) }),
                    center = LightTopBarCenter.Text("Beads"),
                    rightButton = LightBarButton.Text(text = style.name.uppercase(), onClick = viewModel::nextStyle),
                )
                Box(
                    Modifier.weight(1f).fillMaxWidth().clipToBounds()
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                val down = awaitFirstDown()
                                var acc = 0f
                                var moved = 0f
                                val stepPx = size.height * 0.08f
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                    val dy = ch.positionChange().y
                                    moved += abs(dy)
                                    acc += dy
                                    while (acc >= stepPx) { viewModel.forward(); acc -= stepPx }
                                    while (acc <= -stepPx) { viewModel.back(); acc += stepPx }
                                    if (!ch.pressed) break
                                }
                                if (moved < viewConfiguration.touchSlop) viewModel.forward()
                            }
                        },
                ) {
                    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
                    Canvas(Modifier.fillMaxHeight().fillMaxWidth(0.5f).align(Alignment.CenterEnd)) { drawStrand(s, pos, measurer, style) }
                    Column(Modifier.fillMaxWidth(0.55f).align(Alignment.CenterStart).padding(start = 1.5f.gridUnitsAsDp())) {
                        LightText(
                            text = when { hidden -> "·"; p.done -> s.total.toString(); else -> p.n.toString() },
                            variant = LightTextVariant.Title,
                        )
                        LightText(
                            text = when { hidden -> "counting by feel"; p.done -> "done"; else -> "of ${s.rounds[p.round]}" },
                            variant = LightTextVariant.Copy,
                            lighten = true,
                        )
                        if (!p.done) {
                            s.arabicPhrase(p.round)?.let { ar ->
                                BasicText(
                                    ar,
                                    style = TextStyle(color = LightThemeTokens.colors.content, fontSize = 30.sp, textDirection = TextDirection.Rtl),
                                    modifier = Modifier.padding(top = 1.5f.gridUnitsAsDp()),
                                )
                            }
                            LightText(text = s.phrase(p.round), variant = LightTextVariant.Copy, modifier = Modifier.padding(top = 0.5f.gridUnitsAsDp()))
                            if (s.rounds.size > 1) {
                                LightText(
                                    text = "round ${p.round + 1} of ${s.rounds.size}",
                                    variant = LightTextVariant.Fine,
                                    lighten = true,
                                    modifier = Modifier.padding(top = 1f.gridUnitsAsDp()),
                                )
                            }
                        } else {
                            LightText(text = "tap RESET to begin again", variant = LightTextVariant.Fine, lighten = true, modifier = Modifier.padding(top = 1f.gridUnitsAsDp()))
                        }
                    }
                }
                LightBottomBar(
                    listOf(
                        LightBarButton.Text(text = s.name.uppercase(), onClick = viewModel::nextStrand),
                        LightBarButton.Text(text = "RESET", onClick = viewModel::reset),
                    ),
                )
            }
        }
    }
}

/** The strand runs down the right half and bows outward; the bead under the thumb sits at the middle. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawStrand(s: Strand, pos: Float, measurer: androidx.compose.ui.text.TextMeasurer, style: BeadStyle) {
    val h = size.height
    val w = size.width
    val gap = h * 0.08f
    val cx = w * 0.28f
    val bow = w * 0.42f
    fun at(u: Float) = Offset(cx + bow * (1 - cos(u * 0.19f)), h / 2 + u * gap)
    // Nothing above the first bead, so the strand visibly starts moving as you count; past the last bead
    // it carries on into the first, as on a real strand.
    val n = s.items.size
    fun item(j: Int) = ((j % n) + n) % n
    val lo = (kotlin.math.floor(pos).toInt() - 9).coerceAtLeast(0)
    val hi = kotlin.math.floor(pos).toInt() + 9
    val thread = Path()
    for (j in lo..hi) { val o = at(j - pos); if (j == lo) thread.moveTo(o.x, o.y) else thread.lineTo(o.x, o.y) }
    drawPath(thread, Color(0xFF4A4A4A), style = Stroke(width = 2f))
    for (j in lo..hi) {
        val u = j - pos
        val o = at(u)
        val k = item(j)
        val sc = max(0.35f, cos(u * 0.16f))
        val marker = s.items[k] == Strand.MARKER
        val current = abs(u) < 0.5f && !marker
        // The bead under the thumb is a little larger than the rest.
        val r = (if (marker) 0.4f else if (current) 0.4f else 0.33f) * gap * sc
        val shade = (0.3f + 0.7f * sc * sc).coerceIn(0f, 1f)
        if (marker) {
            drawOval(Color.White, Offset(o.x - r * 0.85f, o.y - r * 1.35f), Size(r * 1.7f, r * 2.7f))
        } else {
            bead(style, o, r, shade, current, u)
            // Every fifth bead carries its number, like a ruler, so you can see the strand go by.
            val num = s.items[k]
            if (num % 5 == 0 && sc > 0.5f) {
                val t = measurer.measure("$num", androidx.compose.ui.text.TextStyle(color = if (current) Color.White else Color(shade * 0.7f, shade * 0.7f, shade * 0.7f), fontSize = 11.sp))
                drawText(t, topLeft = Offset(o.x + gap * 0.55f, o.y - t.size.height / 2f))
            }
        }
    }
    // The thumb: a small notch at the middle on the left.
    val t = gap * 0.22f
    drawPath(Path().apply { moveTo(cx - gap * 0.75f, h / 2 - t); lineTo(cx - gap * 0.75f + t * 1.4f, h / 2); lineTo(cx - gap * 0.75f, h / 2 + t); close() }, Color.White)
}

/** One bead in [style]: [shade] dims it toward the ends of the strand, [u] is its distance from the thumb. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.bead(style: BeadStyle, o: Offset, r: Float, shade: Float, current: Boolean, u: Float) {
    fun grey(v: Float) = Color(v, v, v)
    when (style) {
        BeadStyle.Classic -> drawCircle(if (current) Color.White else grey(shade * 0.85f), r, o)
        BeadStyle.Pearl -> {
            // Bright beads with a small light catching the top left.
            drawCircle(if (current) Color.White else grey(0.55f + 0.4f * shade), r, o)
            drawCircle(grey(if (current) 0.75f else 0.35f + 0.3f * shade), r, o, style = Stroke(r * 0.12f))
            drawCircle(Color.White.copy(alpha = 0.9f), r * 0.28f, Offset(o.x - r * 0.35f, o.y - r * 0.35f))
        }
        BeadStyle.Onyx -> {
            // Black beads with a thin white rim; the one under the thumb is filled.
            drawCircle(if (current) Color.White else Color.Black, r, o)
            drawCircle(if (current) Color.White else grey(0.35f + 0.6f * shade), r, o, style = Stroke(r * 0.16f))
        }
        BeadStyle.Wood -> {
            // A drilled hole across each bead, turning as the strand moves.
            drawCircle(if (current) Color.White else grey(shade * 0.7f), r, o)
            val a = u * 0.9f
            val dx = cos(a) * r * 0.75f
            val dy = kotlin.math.sin(a) * r * 0.3f
            drawLine(if (current) grey(0.45f) else Color.Black, Offset(o.x - dx, o.y - dy), Offset(o.x + dx, o.y + dy), r * 0.18f, cap = androidx.compose.ui.graphics.StrokeCap.Round)
        }
    }
}
