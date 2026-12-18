package nl.giejay.android.tv.immich.slider

import org.junit.Assert.*
import org.junit.Test

class DestroyedViewerExitTest {
    @Test fun successfulPopDoesNotFinishHost() {
        var pops = 0
        exitDestroyedViewer(true, { pops++; true }, { fail("finish") })
        assertEquals(1, pops)
    }
    @Test fun failedPopFinishesHost() {
        var finishes = 0
        exitDestroyedViewer(true, { false }, { finishes++ })
        assertEquals(1, finishes)
    }
    @Test fun newerDestinationIsNeverPopped() {
        exitDestroyedViewer(false, { error("pop") }, { fail("finish") })
    }
}
