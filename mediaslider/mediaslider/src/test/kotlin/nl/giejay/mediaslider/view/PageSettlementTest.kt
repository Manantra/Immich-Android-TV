package nl.giejay.mediaslider.view

import org.junit.Assert.*
import org.junit.Test

class PageSettlementTest {
    @Test fun firstPageNotSettledUntilMarked() {
        val state = PageSettlement()
        val view = Any()
        val model = Any()
        assertFalse(state.alreadySettled(0, view, model))
        state.mark(0, view, model)
        assertTrue(state.alreadySettled(0, view, model))
    }
    @Test fun replacementPageAtSameIndexMustSettleAgain() {
        val state = PageSettlement()
        val model = Any()
        state.mark(0, Any(), model)
        assertFalse(state.alreadySettled(0, Any(), model))
    }
    @Test fun equalButDifferentModelMustSettleAgain() {
        val state = PageSettlement()
        val view = Any()
        val first = listOf("synthetic")
        val second = listOf("synthetic")
        assertEquals(first, second)
        state.mark(0, view, first)
        assertFalse(state.alreadySettled(0, view, second))
    }
    @Test fun differentIndexAndClearedSessionMustSettleAgain() {
        val state = PageSettlement()
        val view = Any()
        val model = Any()
        state.mark(1, view, model)
        assertFalse(state.alreadySettled(2, view, model))
        state.clear()
        assertFalse(state.alreadySettled(1, view, model))
    }
}
