package io.github.sevgjan.beads

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.textentry.LightTextEditResult
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightBottomBar
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightScrollView
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightTheme
import com.thelightphone.sdk.ui.LightThemeController
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.sdk.ui.gridUnitsAsDp
import com.thelightphone.sdk.ui.lightClickable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** How the beads look: all black and white, to suit LightOS. */
enum class BeadStyle { Classic, Pearl, Onyx, Wood }

/** A counter as saved: its name and the beads in each round. Built-in ones keep their phrases. */
@Serializable
data class CounterSpec(val name: String, val rounds: List<Int>)

/** The tactile strength and the list of counters, kept together for the counting screen and Settings. */
class BeadsSettings(private val store: DataStore<Preferences>) {
    private val ser = ListSerializer(CounterSpec.serializer())

    /** Each bead's tick in ms: 0 is off, then light, medium, strong (as in Watcher). */
    val tick: Flow<Int> = store.data.map { p -> p[TICK]?.takeIf { it in TICKS } ?: TICKS[2] }
    val style: Flow<BeadStyle> = store.data.map { p -> BeadStyle.entries.firstOrNull { it.name == p[STYLE] } ?: BeadStyle.Classic }

    suspend fun setStyle(s: BeadStyle) = store.edit { it[STYLE] = s.name }
    val strands: Flow<List<Strand>> = store.data.map { p -> specs(p).map(::strandOf) }

    suspend fun setTick(ms: Int) = store.edit { it[TICK] = ms }
    suspend fun specs(): List<CounterSpec> = specs(store.data.first())
    suspend fun save(list: List<CounterSpec>) = store.edit { it[COUNTERS] = Json.encodeToString(ser, list) }

    private fun specs(p: Preferences): List<CounterSpec> =
        p[COUNTERS]?.let { runCatching { Json.decodeFromString(ser, it) }.getOrNull() }?.takeIf { it.isNotEmpty() }
            ?: Strand.ALL.map { CounterSpec(it.name, it.rounds) }

    companion object {
        private val TICK = intPreferencesKey("tick_ms")
        private val COUNTERS = stringPreferencesKey("counters")
        private val STYLE = stringPreferencesKey("style")
        /** Under about 15 ms the LP3's motor barely spins up. */
        val TICKS = listOf(0, 15, 25, 40)
        fun tickName(ms: Int) = when (ms) { 0 -> "OFF"; 15 -> "LIGHT"; 40 -> "STRONG"; else -> "MEDIUM" }

        fun isBuiltIn(name: String) = Strand.ALL.any { it.name == name }

        /** A built-in counter keeps its phrases while its numbers fit them; your own get plain round names. */
        fun strandOf(c: CounterSpec): Strand {
            val base = Strand.ALL.firstOrNull { it.name == c.name }
            if (base != null && base.phrases.size >= c.rounds.size) return base.copy(rounds = c.rounds)
            val phrases = if (c.rounds.size == 1) listOf("Count to ${c.rounds[0]}") else List(c.rounds.size) { "Round ${it + 1}" }
            return Strand(c.name, c.rounds, phrases, base?.arabic?.takeIf { it.size >= c.rounds.size })
        }

        /** "33 33 34", "33/33/34" or "33, 33, 34": up to ten rounds of 1 to 999 beads. */
        fun parseRounds(text: String): List<Int>? =
            text.split(Regex("[^0-9]+")).filter { it.isNotEmpty() }.mapNotNull { it.toIntOrNull() }
                .takeIf { it.isNotEmpty() && it.size <= 10 && it.all { n -> n in 1..999 } }

        fun roundsText(r: List<Int>) = r.joinToString(" / ")
    }
}

/** Tactile strength, and the counters: open one to change it, drag the lines on the right to reorder. */
class SettingsScreen(sealed: SealedLightActivity, private val activity: SealedLightActivity, private val settings: BeadsSettings) : SimpleLightScreen<Unit>(sealed) {
    private val scope = kotlinx.coroutines.MainScope()
    private var dragging by mutableStateOf<String?>(null)
    private var dragY by mutableFloatStateOf(0f)
    private var rowH by mutableIntStateOf(1)
    override fun onScreenDestroy() { scope.cancel() }

    private fun open(spec: CounterSpec?) = navigateTo(screenFactory = { CounterScreen(it, settings, spec) })

    @Composable
    override fun Content() {
        val themeColors by LightThemeController.colors.collectAsState()
        val tick by settings.tick.collectAsState(initial = BeadsSettings.TICKS[2])
        val saved by settings.strands.collectAsState(initial = emptyList())
        // A working copy while a row is dragged; saved when it's let go.
        var order by remember(saved) { mutableStateOf(saved.map { CounterSpec(it.name, it.rounds) }) }
        LightTheme(colors = themeColors) {
            Column(Modifier.fillMaxSize().background(LightThemeTokens.colors.background)) {
                LightTopBar(
                    leftButton = LightBarButton.LightIcon(icon = LightIcons.BACK, onClick = { goBack(Unit) }),
                    center = LightTopBarCenter.Text("Settings"),
                )
                Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 1f.gridUnitsAsDp())) {
                    LightText(text = "Tactile", variant = LightTextVariant.Fine, lighten = true, modifier = Modifier.padding(top = 0.5f.gridUnitsAsDp()))
                    Row(Modifier.fillMaxWidth().padding(vertical = 0.5f.gridUnitsAsDp()), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween) {
                        BeadsSettings.TICKS.forEach { ms ->
                            Column(
                                Modifier.width(androidx.compose.foundation.layout.IntrinsicSize.Max).lightClickable {
                                    scope.launch { settings.setTick(ms) }
                                    if (ms > 0) activity.vibrator.vibrate(kotlin.time.Duration.parse("${ms}ms"))
                                },
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                LightText(text = BeadsSettings.tickName(ms).lowercase().replaceFirstChar { it.uppercase() }, variant = LightTextVariant.Copy, lighten = ms != tick, maxLines = 1)
                                androidx.compose.foundation.layout.Box(Modifier.padding(top = 6.dp).fillMaxWidth().height(3.dp).background(if (ms == tick) Color.White else Color.Transparent))
                            }
                        }
                    }
                    LightText(text = "Counters", variant = LightTextVariant.Fine, lighten = true, modifier = Modifier.padding(top = 1f.gridUnitsAsDp()))
                    // Keyed by name, so the dragged row keeps its gesture as it moves past others.
                    order.forEach { c -> androidx.compose.runtime.key(c.name) {
                        val moving = c.name == dragging
                        Row(
                            Modifier.fillMaxWidth().zIndex(if (moving) 1f else 0f)
                                .graphicsLayer { translationY = if (moving) dragY else 0f }
                                .background(if (moving) Color(0xFF1A1A1A) else Color.Transparent)
                                .onSizeChanged { rowH = it.height.coerceAtLeast(1) },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(Modifier.weight(1f).lightClickable { open(c) }.padding(vertical = 0.6f.gridUnitsAsDp()), verticalAlignment = Alignment.CenterVertically) {
                                LightText(text = c.name, variant = LightTextVariant.Copy, modifier = Modifier.weight(1f))
                                LightText(text = BeadsSettings.roundsText(c.rounds), variant = LightTextVariant.Copy, lighten = true)
                            }
                            // The grip: drag it up or down, as in the toolbox.
                            Canvas(
                                Modifier.padding(start = 0.6f.gridUnitsAsDp()).width(1.4f.gridUnitsAsDp()).height(1.4f.gridUnitsAsDp())
                                    .pointerInput(c.name) {
                                        detectDragGestures(
                                            onDragStart = { dragging = c.name; dragY = 0f },
                                            onDrag = { ch, d ->
                                                ch.consume()
                                                dragY += d.y
                                                val from = order.indexOfFirst { it.name == dragging }
                                                if (from >= 0) {
                                                    val to = (from + (dragY / rowH).roundToInt()).coerceIn(order.indices)
                                                    if (to != from) {
                                                        order = order.toMutableList().apply { add(to, removeAt(from)) }
                                                        dragY -= (to - from) * rowH
                                                    }
                                                }
                                            },
                                            onDragEnd = { dragging = null; dragY = 0f; val o = order; scope.launch { settings.save(o) } },
                                            onDragCancel = { dragging = null; dragY = 0f },
                                        )
                                    },
                            ) {
                                val w = size.width * 0.62f
                                val x0 = (size.width - w) / 2
                                for (k in -1..1) {
                                    val y = size.height / 2 + k * size.height * 0.2f
                                    drawLine(Color(0xFFAAAAAA), Offset(x0, y), Offset(x0 + w, y), 4f)
                                }
                            }
                        }
                    } }
                    LightText(text = "Tap a counter to change it; drag the lines to reorder.", variant = LightTextVariant.Fine, lighten = true, modifier = Modifier.padding(vertical = 0.6f.gridUnitsAsDp()))
                }
                LightBottomBar(listOf(LightBarButton.Text(text = "ADD COUNTER", onClick = { open(null) })))
            }
        }
    }
}

/** One counter: its name and its rounds, each round's beads set on its own. New ones start with one round. */
class CounterScreen(sealed: SealedLightActivity, private val settings: BeadsSettings, private val original: CounterSpec?) : SimpleLightScreen<Unit>(sealed) {
    private val scope = kotlinx.coroutines.MainScope()
    private val builtIn = original != null && BeadsSettings.isBuiltIn(original.name)
    private var name by mutableStateOf(original?.name ?: "")
    private var rounds by mutableStateOf(original?.rounds ?: listOf(33))
    private var note by mutableStateOf<String?>(null)
    override fun onScreenDestroy() { scope.cancel() }

    private fun editName() {
        if (builtIn) return
        editText(title = "Name of the counter", text = name, singleLine = true, submitLabel = "DONE") { r ->
            if (r is LightTextEditResult.Submitted) { name = r.text.trim().take(24); note = null }
        }
    }

    /** Index [i] of the rounds, or a new round at the end when [i] is past them. Clearing it removes the round. */
    private fun editRound(i: Int) {
        val adding = i >= rounds.size
        val start = if (adding) rounds.lastOrNull() ?: 33 else rounds[i]
        editText(title = if (adding) "Beads in round ${i + 1}" else "Beads in round ${i + 1} (clear to remove)", text = "$start", singleLine = true, submitLabel = "DONE") { r ->
            if (r !is LightTextEditResult.Submitted) return@editText
            val n = r.text.filter { it.isDigit() }.take(3).toIntOrNull()
            rounds = when {
                n == null || n == 0 -> if (adding || rounds.size == 1) rounds else rounds.filterIndexed { k, _ -> k != i }
                adding -> rounds + n
                else -> rounds.mapIndexed { k, v -> if (k == i) n else v }
            }
        }
    }

    private fun save() {
        val n = name.trim()
        if (n.isEmpty()) { note = "give it a name first"; return }
        scope.launch {
            val list = settings.specs()
            if (list.any { it.name.equals(n, ignoreCase = true) && it.name != original?.name }) { note = "there's already a counter called $n"; return@launch }
            val spec = CounterSpec(n, rounds)
            settings.save(if (original == null) list + spec else list.map { if (it.name == original.name) spec else it })
            goBack(Unit)
        }
    }

    private fun delete() {
        val o = original ?: return
        scope.launch { settings.save(settings.specs().filter { it.name != o.name }); goBack(Unit) }
    }

    @Composable
    override fun Content() {
        val themeColors by LightThemeController.colors.collectAsState()
        LightTheme(colors = themeColors) {
            Column(Modifier.fillMaxSize().background(LightThemeTokens.colors.background)) {
                LightTopBar(
                    leftButton = LightBarButton.LightIcon(icon = LightIcons.BACK, onClick = { goBack(Unit) }),
                    center = LightTopBarCenter.Text(if (original == null) "New counter" else original.name),
                )
                LightScrollView(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 1f.gridUnitsAsDp())) {
                    Row(Modifier.fillMaxWidth().lightClickable(onClick = ::editName).padding(vertical = 0.7f.gridUnitsAsDp())) {
                        LightText(text = "Name", variant = LightTextVariant.Copy, lighten = true, modifier = Modifier.weight(1f))
                        LightText(text = name.ifEmpty { "tap to name it" }, variant = LightTextVariant.Copy, lighten = name.isEmpty() || builtIn)
                    }
                    rounds.forEachIndexed { i, n ->
                        Row(Modifier.fillMaxWidth().lightClickable { editRound(i) }.padding(vertical = 0.7f.gridUnitsAsDp())) {
                            LightText(text = if (rounds.size == 1) "Beads" else "Round ${i + 1}", variant = LightTextVariant.Copy, lighten = true, modifier = Modifier.weight(1f))
                            LightText(text = "$n", variant = LightTextVariant.Copy)
                        }
                    }
                    LightText(
                        text = note ?: "${rounds.sum()} beads in all. Tap a number to change it.",
                        variant = LightTextVariant.Fine,
                        lighten = note == null,
                        modifier = Modifier.padding(vertical = 0.6f.gridUnitsAsDp()),
                    )
                }
                LightBottomBar(
                    listOfNotNull(
                        if (rounds.size < 10) LightBarButton.Text(text = "ADD", onClick = { editRound(rounds.size) }) else null,
                        if (original != null && !builtIn) LightBarButton.Text(text = "DELETE", onClick = ::delete) else null,
                        LightBarButton.Text(text = "SAVE", onClick = ::save),
                    ),
                )
            }
        }
    }
}
