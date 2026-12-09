package io.github.sevgjan.beads

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CountingTest {
    private val tasbih = Strand.ALL[0]

    @Test
    fun tasbihIsAHundredWithMarkersBetweenRounds() {
        assertEquals(100, tasbih.total)
        assertEquals(104, tasbih.items.size)
        assertEquals(Strand.MARKER, tasbih.items[tasbih.index(1, 0)])
    }

    @Test
    fun walkingTheWholeStrandFeelsTwoMarkersAndOneFinish() {
        var p = Progress()
        val feels = mutableListOf<Counting.Feel>()
        while (!p.done) { val s = Counting.forward(p, tasbih); feels += s.feel; p = s.progress }
        assertEquals(100, feels.count { it == Counting.Feel.Bead })
        assertEquals(2, feels.count { it == Counting.Feel.Marker })
        assertEquals(Counting.Feel.Finish, feels.last())
        assertEquals(100, Counting.counted(p, tasbih))
        assertEquals(Counting.Feel.None, Counting.forward(p, tasbih).feel)
    }

    @Test
    fun backGoesOverTheMarkerIntoThePreviousRound() {
        val p = Progress(round = 1, n = 0)
        val back = Counting.back(p, tasbih).progress
        assertEquals(Progress(round = 0, n = 33), back)
        assertEquals(Progress(round = 0, n = 0), Counting.back(Progress(), tasbih).progress)
    }

    @Test
    fun everyStrandHasAPhrasePerRound() {
        for (s in Strand.ALL) assertTrue(s.phrases.size >= s.rounds.size || s.rounds.size == 1, s.name)
    }
}
