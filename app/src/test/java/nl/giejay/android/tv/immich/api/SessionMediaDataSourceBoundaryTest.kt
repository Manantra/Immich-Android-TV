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
class SessionMediaDataSourceBoundaryTest {
    @Test fun multiChunkPayloadPreservesEveryByteAndBoundsDelegateReads() {
        val expected = ByteArray(32791) { ((it * 31 + 17) % 251).toByte() }
        val delegate = mock<DataSource>()
        val lengths = mutableListOf<Int>()
        var cursor = 0
        var staging: ByteArray? = null
        whenever(delegate.open(any())).thenReturn(expected.size.toLong())
        whenever(delegate.read(any(), any(), any())).thenAnswer {
            val target = it.getArgument<ByteArray>(0)
            val offset = it.getArgument<Int>(1)
            val requested = it.getArgument<Int>(2)
            staging = target
            assertEquals(0, offset)
            assertTrue(requested in 1..8192)
            lengths.add(requested)
            if (cursor == expected.size) -1 else {
                val count = minOf(requested, 3071, expected.size - cursor)
                expected.copyInto(target, offset, cursor, cursor + count)
                cursor += count
                count
            }
        }
        val source = SessionMediaDataSource(delegate, AmazonSessionGuard(Any()) { true })
        val output = ByteArray(expected.size + 10) { 99 }
        assertEquals(expected.size.toLong(), source.open(mock<DataSpec>()))
        var written = 0
        while (written < expected.size) {
            val count = source.read(output, 5 + written, expected.size - written)
            assertTrue(count > 0)
            written += count
            assertTrue(staging!!.all { it == 0.toByte() })
        }
        assertEquals(-1, source.read(ByteArray(1), 0, 1))
        assertArrayEquals(expected, output.copyOfRange(5, 5 + expected.size))
        assertTrue(output.take(5).all { it == 99.toByte() })
        assertTrue(output.takeLast(5).all { it == 99.toByte() })
        assertEquals(8192, lengths.first())
        assertTrue(lengths.size > 4)
        source.close()
        verify(delegate).close()
    }

    @Test fun invalidBufferBoundsNeverReachActiveDelegate() {
        val delegate = mock<DataSource>()
        val source = SessionMediaDataSource(delegate, AmazonSessionGuard(Any()) { true })
        val output = ByteArray(8) { 13 }
        for ((offset, length) in listOf(-1 to 1, 0 to -1, 9 to 0, 7 to 2, Int.MAX_VALUE to 1, 1 to Int.MAX_VALUE)) {
            assertThrows(IllegalArgumentException::class.java) { source.read(output, offset, length) }
        }
        assertTrue(output.all { it == 13.toByte() })
        verify(delegate, never()).read(any(), any(), any())
    }

    @Test fun sessionInvalidationBetweenChunksStopsFurtherReadsAndReopens() {
        var current = true
        val delegate = mock<DataSource>()
        whenever(delegate.open(any())).thenReturn(16384L)
        whenever(delegate.read(any(), any(), any())).thenAnswer {
            it.getArgument<ByteArray>(0).fill(5); 8192
        }
        val source = SessionMediaDataSource(delegate, AmazonSessionGuard(Any()) { current })
        val spec = mock<DataSpec>()
        assertEquals(16384L, source.open(spec))
        val output = ByteArray(16384) { 7 }
        assertEquals(8192, source.read(output, 0, output.size))
        current = false
        assertThrows(IOException::class.java) { source.read(output, 8192, 8192) }
        assertThrows(IOException::class.java) { source.open(spec) }
        assertTrue(output.take(8192).all { it == 5.toByte() })
        assertTrue(output.takeLast(8192).all { it == 7.toByte() })
        verify(delegate, times(1)).open(spec)
        verify(delegate, times(1)).read(any(), any(), any())
        verify(delegate, times(2)).close()
    }

    @Test fun revokedPartialReadWipesStagingWithoutChangingDestination() {
        var current = true
        val delegate = mock<DataSource>()
        var staging: ByteArray? = null
        whenever(delegate.read(any(), any(), any())).thenAnswer {
            staging = it.getArgument<ByteArray>(0)
            staging!!.fill(33)
            current = false
            16
        }
        val source = SessionMediaDataSource(delegate, AmazonSessionGuard(Any()) { current })
        val output = ByteArray(16384) { 91 }
        assertThrows(IOException::class.java) { source.read(output, 12, 10000) }
        assertTrue(output.all { it == 91.toByte() })
        assertTrue(staging!!.all { it == 0.toByte() })
        verify(delegate).close()
    }

    @Test fun sequentialPartialAndEndOfStreamLeaveUnwrittenTailUnchanged() {
        val delegate = mock<DataSource>()
        var calls = 0
        whenever(delegate.read(any(), any(), any())).thenAnswer {
            val bytes = it.getArgument<ByteArray>(0)
            bytes.fill(42)
            if (calls++ == 0) 3 else -1
        }
        val source = SessionMediaDataSource(delegate, AmazonSessionGuard(Any()) { true })
        val out = ByteArray(12) { 8 }
        assertEquals(3, source.read(out, 2, 10))
        assertEquals(-1, source.read(out, 5, 7))
        assertArrayEquals(byteArrayOf(8,8,42,42,42,8,8,8,8,8,8,8), out)
    }
}
