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

/** A counter as saved: its name and the beads in each round. Built-in ones keep their phrases. */
@Serializable
data class CounterSpec(val name: String, val rounds: List<Int>)

/** The tactile strength and the list of counters, kept together for the counting screen and Settings. */
class BeadsSettings(private val store: DataStore<Preferences>) {
    private val ser = ListSerializer(CounterSpec.serializer())

    /** Each bead's tick in ms: 0 is off, then light, medium, strong (as in Watcher). */
    val tick: Flow<Int> = store.data.map { p -> p[TICK]?.takeIf { it in TICKS } ?: TICKS[2] }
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

/** Tactile strength, and the counters: change their numbers, add your own, delete the ones you added. */
class SettingsScreen(sealed: SealedLightActivity, private val activity: SealedLightActivity, private val settings: BeadsSettings) : SimpleLightScreen<Unit>(sealed) {
    // Outlives this screen leaving composition (the keyboard opens on its own screen).
    private val scope = kotlinx.coroutines.MainScope()
    private var deleting by mutableStateOf(false)
    override fun onScreenDestroy() { scope.cancel() }

    private fun editNumbers(name: String, current: List<Int>) {
        editText(title = "$name: beads in each round", text = current.joinToString(" "), singleLine = true, submitLabel = "SAVE") { r ->
            if (r !is LightTextEditResult.Submitted) return@editText
            val rounds = BeadsSettings.parseRounds(r.text) ?: return@editText
            scope.launch { settings.save(settings.specs().map { if (it.name == name) it.copy(rounds = rounds) else it }) }
        }
    }

    private fun add() {
        editText(title = "Name of the counter", text = "", singleLine = true, submitLabel = "NEXT") { r ->
            if (r !is LightTextEditResult.Submitted) return@editText
            val name = r.text.trim().take(24).ifEmpty { return@editText }
            scope.launch {
                val list = settings.specs()
                if (list.any { it.name.equals(name, ignoreCase = true) }) return@launch
                settings.save(list + CounterSpec(name, listOf(33)))
                editNumbers(name, listOf(33))
            }
        }
    }

    @Composable
    override fun Content() {
        val themeColors by LightThemeController.colors.collectAsState()
        val tick by settings.tick.collectAsState(initial = BeadsSettings.TICKS[2])
        val strands by settings.strands.collectAsState(initial = emptyList())
        LightTheme(colors = themeColors) {
            Column(Modifier.fillMaxSize().background(LightThemeTokens.colors.background)) {
                LightTopBar(
                    leftButton = LightBarButton.LightIcon(icon = LightIcons.BACK, onClick = { goBack(Unit) }),
                    center = LightTopBarCenter.Text(if (deleting) "Tap one to delete" else "Settings"),
                )
                LightScrollView(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 1f.gridUnitsAsDp())) {
                    LightText(text = "Tactile", variant = LightTextVariant.Fine, lighten = true, modifier = Modifier.padding(top = 0.5f.gridUnitsAsDp()))
                    Row(Modifier.fillMaxWidth().padding(vertical = 0.5f.gridUnitsAsDp())) {
                        BeadsSettings.TICKS.forEach { ms ->
                            Column(
                                Modifier.weight(1f).lightClickable {
                                    scope.launch { settings.setTick(ms) }
                                    if (ms > 0) activity.vibrator.vibrate(kotlin.time.Duration.parse("${ms}ms"))
                                },
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                LightText(text = BeadsSettings.tickName(ms).lowercase().replaceFirstChar { it.uppercase() }, variant = LightTextVariant.Copy, lighten = ms != tick, maxLines = 1)
                                androidx.compose.foundation.layout.Box(Modifier.padding(top = 6.dp).width(2.5f.gridUnitsAsDp()).height(3.dp).background(if (ms == tick) Color.White else Color.Transparent))
                            }
                        }
                    }
                    LightText(text = "Counters", variant = LightTextVariant.Fine, lighten = true, modifier = Modifier.padding(top = 1f.gridUnitsAsDp()))
                    strands.forEach { s ->
                        val removable = !BeadsSettings.isBuiltIn(s.name)
                        Row(
                            Modifier.fillMaxWidth().lightClickable {
                                when {
                                    !deleting -> editNumbers(s.name, s.rounds)
                                    removable && strands.size > 1 -> scope.launch { settings.save(settings.specs().filter { it.name != s.name }) }
                                }
                            }.padding(vertical = 0.6f.gridUnitsAsDp()),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            LightText(text = s.name, variant = LightTextVariant.Copy, lighten = deleting && !removable, modifier = Modifier.weight(1f))
                            LightText(
                                text = if (deleting && removable) "DELETE" else BeadsSettings.roundsText(s.rounds),
                                variant = if (deleting && removable) LightTextVariant.Button else LightTextVariant.Copy,
                                lighten = !(deleting && removable),
                            )
                        }
                    }
                    LightText(text = "Tap a counter to change its numbers.", variant = LightTextVariant.Fine, lighten = true, modifier = Modifier.padding(vertical = 0.6f.gridUnitsAsDp()))
                }
                LightBottomBar(
                    listOfNotNull(
                        LightBarButton.Text(text = "ADD", onClick = ::add),
                        if (strands.any { !BeadsSettings.isBuiltIn(it.name) } || deleting) LightBarButton.Text(text = if (deleting) "DONE" else "DELETE", onClick = { deleting = !deleting }) else null,
                    ),
                )
            }
        }
    }
}
