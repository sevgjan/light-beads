package io.github.sevgjan.beads

import kotlinx.serialization.Serializable

/** A string of prayer beads: rounds of beads, with a marker bead before each round and at the end. */
data class Strand(
    val name: String,
    val rounds: List<Int>,
    val phrases: List<String>,
    val arabic: List<String>? = null,
) {
    /** Every position on the strand in order: a marker (-1) then the beads of each round (1..n), and a final marker. */
    val items: List<Int> = buildList {
        for (len in rounds) { add(MARKER); for (b in 1..len) add(b) }
        add(MARKER)
    }

    val total: Int = rounds.sum()

    /** Index into [items] of bead [n] (0 = the marker before the round) in round [round]. */
    fun index(round: Int, n: Int): Int = rounds.take(round).sumOf { it + 1 } + n

    fun phrase(round: Int): String = phrases[round.coerceIn(phrases.indices)]
    fun arabicPhrase(round: Int): String? = arabic?.getOrNull(round)

    companion object {
        const val MARKER = -1

        val ALL = listOf(
            Strand(
                "Tasbih", listOf(33, 33, 34),
                listOf("Subhan Allah", "Alhamdulillah", "Allahu akbar"),
                listOf("سُبْحَانَ ٱللَّٰهِ", "ٱلْحَمْدُ لِلَّٰهِ", "ٱللَّٰهُ أَكْبَرُ"),
            ),
            Strand("Rosary", List(5) { 10 }, listOf("First decade", "Second decade", "Third decade", "Fourth decade", "Fifth decade")),
            Strand("Mala", listOf(108), listOf("One round")),
            Strand("Hundred", listOf(100), listOf("Count to a hundred")),
        )
    }
}

/** Where the count stands. Saved, so closing the tool never loses your place. */
@Serializable
data class Progress(val strand: Int = 0, val round: Int = 0, val n: Int = 0, val done: Boolean = false)

/** What one turn of the wheel does, and what the hand should feel. */
object Counting {
    enum class Feel { None, Bead, Marker, Finish }

    data class Step(val progress: Progress, val feel: Feel)

    fun forward(p: Progress, s: Strand): Step {
        if (p.done) return Step(p, Feel.None)
        val len = s.rounds[p.round]
        if (p.n < len) return Step(p.copy(n = p.n + 1), Feel.Bead)
        // Past the last bead of the round: over the marker into the next round, or finished.
        return if (p.round + 1 < s.rounds.size) Step(p.copy(round = p.round + 1, n = 0), Feel.Marker)
        else Step(p.copy(done = true), Feel.Finish)
    }

    fun back(p: Progress, s: Strand): Step = when {
        p.done -> Step(p.copy(done = false), Feel.Bead)
        p.n > 0 -> Step(p.copy(n = p.n - 1), Feel.Bead)
        p.round > 0 -> Step(p.copy(round = p.round - 1, n = s.rounds[p.round - 1]), Feel.Marker)
        else -> Step(p, Feel.None)
    }

    /** Beads counted so far across all rounds. */
    fun counted(p: Progress, s: Strand): Int = if (p.done) s.total else s.rounds.take(p.round).sum() + p.n
}
