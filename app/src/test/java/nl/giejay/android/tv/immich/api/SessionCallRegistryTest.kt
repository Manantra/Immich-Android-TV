package nl.giejay.android.tv.immich.api

import okhttp3.Call
import org.junit.Test
import org.mockito.kotlin.*
import java.io.IOException

class SessionCallRegistryTest {
    @Test fun obsoleteCallsAreCancelledButCurrentCallsSurvive() {
        var current = true
        val registry = SessionCallRegistry()
        val old = mock<Call>()
        val fresh = mock<Call>()
        registry.listener { current }.callStart(old)
        registry.listener { true }.callStart(fresh)
        current = false
        registry.cancelObsolete()
        registry.cancelObsolete()
        verify(old, times(1)).cancel()
        verify(fresh, never()).cancel()
    }

    @Test fun alreadyObsoleteCallIsCancelledAtStart() {
        val registry = SessionCallRegistry()
        val call = mock<Call>()
        registry.listener { false }.callStart(call)
        registry.cancelObsolete()
        verify(call, times(1)).cancel()
    }

    @Test fun finishedAndFailedCallsAreForgotten() {
        val registry = SessionCallRegistry()
        var current = true
        val listener = registry.listener { current }
        val finished = mock<Call>()
        val failed = mock<Call>()
        listener.callStart(finished)
        listener.callStart(failed)
        listener.callEnd(finished)
        listener.callFailed(failed, IOException("synthetic"))
        current = false
        registry.cancelObsolete()
        verify(finished, never()).cancel()
        verify(failed, never()).cancel()
    }

    @Test fun guardFailureRejectsCall() {
        val registry = SessionCallRegistry()
        val call = mock<Call>()
        registry.listener { error("synthetic") }.callStart(call)
        verify(call).cancel()
    }
}
