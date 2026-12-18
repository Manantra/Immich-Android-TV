package nl.giejay.android.tv.immich.api

import androidx.annotation.OptIn
import nl.giejay.android.tv.immich.security.AmazonSessionGuard
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import org.junit.Assert.*
import org.junit.Test
import org.mockito.kotlin.*
import java.io.IOException

@OptIn(UnstableApi::class)
class SessionMediaDataSourceTest {
    @Test fun obsoleteBeforeOpenNeverTouchesDelegate() {
        val delegate = mock<DataSource>()
        val source = SessionMediaDataSource(delegate, AmazonSessionGuard(Any()) { false })
        assertThrows(IOException::class.java) { source.open(mock<DataSpec>()) }
        verify(delegate, never()).open(any())
    }

    @Test fun obsoleteDuringOpenClosesDelegate() {
        var current = true
        val delegate = mock<DataSource>()
        whenever(delegate.open(any())).thenAnswer { current = false; 12L }
        val source = SessionMediaDataSource(delegate, AmazonSessionGuard(Any()) { current })
        assertThrows(IOException::class.java) { source.open(mock<DataSpec>()) }
        verify(delegate).close()
    }

    @Test fun obsoleteBeforeReadNeverReadsDelegate() {
        val delegate = mock<DataSource>()
        val source = SessionMediaDataSource(delegate, AmazonSessionGuard(Any()) { false })
        assertThrows(IOException::class.java) { source.read(ByteArray(8), 0, 8) }
        verify(delegate, never()).read(any(), any(), any())
    }

    @Test fun obsoleteDuringReadDoesNotCopyBytesToCaller() {
        var current = true
        val delegate = mock<DataSource>()
        whenever(delegate.read(any(), any(), any())).thenAnswer {
            it.getArgument<ByteArray>(0).fill(42)
            current = false
            4
        }
        val source = SessionMediaDataSource(delegate, AmazonSessionGuard(Any()) { current })
        val output = ByteArray(8)
        assertThrows(IOException::class.java) { source.read(output, 2, 4) }
        assertArrayEquals(ByteArray(8), output)
        verify(delegate).close()
    }

    @Test fun activeReadCopiesOnlyReportedBytesAndOffset() {
        val delegate = mock<DataSource>()
        whenever(delegate.read(any(), any(), any())).thenAnswer {
            val b = it.getArgument<ByteArray>(0); b[0] = 4; b[1] = 5; 2
        }
        val source = SessionMediaDataSource(delegate, AmazonSessionGuard(Any()) { true })
        val output = ByteArray(5)
        assertEquals(2, source.read(output, 1, 4))
        assertArrayEquals(byteArrayOf(0,4,5,0,0), output)
        source.close()
        verify(delegate).close()
    }

    @Test fun failedReadWipesStagingAndLeavesOutputUnchanged() {
        val delegate = mock<DataSource>()
        var staging: ByteArray? = null
        whenever(delegate.read(any(), any(), any())).thenAnswer {
            staging = it.getArgument<ByteArray>(0)
            staging!!.fill(42)
            throw IOException("synthetic")
        }
        val source = SessionMediaDataSource(delegate, AmazonSessionGuard(Any()) { true })
        val output = ByteArray(8)
        assertThrows(IOException::class.java) { source.read(output, 0, 8) }
        assertArrayEquals(ByteArray(8), output)
        assertTrue(staging!!.all { it == 0.toByte() })
    }

    @Test fun zeroLengthReadDoesNotTouchDelegate() {
        val delegate = mock<DataSource>()
        assertEquals(0, SessionMediaDataSource(delegate, AmazonSessionGuard(Any()) { true }).read(ByteArray(4), 4, 0))
        verify(delegate, never()).read(any(), any(), any())
    }

    @Test fun endOfStreamPropagates() {
        val delegate = mock<DataSource>()
        whenever(delegate.read(any(), any(), any())).thenReturn(-1)
        assertEquals(-1, SessionMediaDataSource(delegate, AmazonSessionGuard(Any()) { true }).read(ByteArray(4), 0, 4))
    }
}
