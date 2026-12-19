package dev.ondt.zulix.core

import dev.ondt.zulix.core.store.LIVE
import dev.ondt.zulix.core.store.Opening
import dev.ondt.zulix.core.store.Span
import dev.ondt.zulix.core.store.Spans
import dev.ondt.zulix.core.store.opening
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The rule for opening a window from the store or from the server, see [opening]. */
class OpeningTest {
    private val trustedNewest = Spans.of(Span(51, LIVE))
    private val plausible = Spans.of(Span(41, LIVE))

    @Test fun aTrustedNewestEndShowsAtOnceWithWhatsBelowIt() {
        assertEquals(Opening(Span(51, LIVE), 41), opening(LIVE, trustedNewest, plausible, isCurrent = true))
        // An unread message in it, likewise.
        assertEquals(Opening(Span(51, LIVE), 41), opening(55, trustedNewest, plausible, isCurrent = true))
    }

    @Test fun beforeTheEventsCameTheNewestEndIsTheServers() {
        assertNull(opening(LIVE, trustedNewest, plausible, isCurrent = false))
        assertNull(opening(55, trustedNewest, plausible, isCurrent = false))
    }

    @Test fun withoutATrustedNewestEndTheServerSays() {
        // A channel you aren't in, a span a gap marked unchecked, or a public channel without knowing what reached you.
        assertNull(opening(LIVE, Spans.of(Span(0, 60)), plausible, isCurrent = true))
        assertNull(opening(LIVE, Spans.EMPTY, plausible, isCurrent = true))
    }

    @Test fun anOldSpanShowsOnlyWhatItVouchesFor() {
        val old = Spans.of(Span(10, 20), Span(51, LIVE))
        assertEquals(Opening(Span(10, 20), 10), opening(15, old, Spans.of(Span(0, LIVE)), isCurrent = false))
        assertNull("between the spans", opening(30, old, Spans.of(Span(0, LIVE)), isCurrent = true))
    }

    @Test fun whatsPlausibleOnlyCountsWhereItJoins() {
        assertEquals(Opening(Span(51, LIVE), 51), opening(LIVE, trustedNewest, Spans.of(Span(0, 40)), isCurrent = true))
    }
}
