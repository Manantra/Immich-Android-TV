package nl.giejay.android.tv.immich.security

import android.content.SharedPreferences
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import nl.giejay.android.tv.immich.api.SessionMediaDataSource
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertThrows
import org.mockito.kotlin.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class AmazonCredentialStoreTest {
    private val server = "https://photos.example.test"
    private val otherServer = "https://other.example.test"

    @Test
    fun storesNormalizedServerAndCiphertextInOneCommit() {
        val fixture = Fixture()
        assertTrue(fixture.store.save("$server/", " test-key "))
        assertEquals(mapOf("host" to server, "key" to "v2:cipher-1"), fixture.values)
        assertEquals(1, fixture.commits)
        assertTrue(fixture.store.sessionGuard(server, "test-key")())
    }

    @Test
    fun rejectsEncryptionFailureWithoutChangingPreviousAccount() {
        val fixture = Fixture()
        assertTrue(fixture.store.save(server, "test-key"))
        fixture.encryptionFails = true
        assertFalse(fixture.store.save(otherServer, "new-key"))
        assertEquals(mapOf("host" to server, "key" to "v2:cipher-1"), fixture.values)
        assertEquals(1, fixture.commits)
    }

    @Test
    fun refusesPlaintextFallbackAndInvalidServer() {
        val fixture = Fixture()
        fixture.plaintextFallback = true
        assertFalse(fixture.store.save(server, "test-key"))
        assertFalse(fixture.store.save("ftp://photos.example.test", "test-key"))
        assertTrue(fixture.values.isEmpty())
        assertEquals(0, fixture.commits)
    }

    @Test
    fun rejectsMixedCredentialsAndInvalidatesPreviousSession() {
        val fixture = Fixture()
        assertTrue(fixture.store.save(server, "test-key"))
        val old = fixture.store.sessionGuard(server, "test-key")
        assertFalse(fixture.store.sessionGuard(otherServer, "test-key")())
        assertFalse(fixture.store.sessionGuard(server, "wrong-key")())
        assertTrue(fixture.store.save(server, "new-key"))
        assertFalse(old())
        val current = fixture.store.sessionGuard(server, "new-key")
        assertTrue(current())
        assertTrue(fixture.store.clear())
        assertFalse(current())
    }

    @Test
    fun reenteringSameCredentialsInvalidatesOldSession() {
        val fixture = Fixture()
        assertTrue(fixture.store.save(server, "test-key"))
        val old = fixture.store.sessionGuard(server, "test-key")
        assertTrue(fixture.store.save(server, "test-key"))
        assertFalse(old())
        assertTrue(fixture.store.sessionGuard(server, "test-key")())
    }

    @Test
    fun discardsLegacyPlaintextInsteadOfAdoptingIt() {
        val fixture = Fixture()
        fixture.values["host"] = server
        fixture.values["key"] = "plain:test-key"
        assertFalse(fixture.store.sessionGuard(server, "test-key")())
        fixture.store.discardLegacy()
        assertEquals(mapOf("host" to "", "key" to "", "key_reauth_required_v2" to "required"), fixture.values)
    }

    @Test
    fun hostTamperingAndLegacyV1RequireReauthentication() {
        val f=Fixture()
        assertTrue(f.store.save(server,"test-key"))
        val old=f.store.sessionGuard(server,"test-key")
        f.values["host"]=otherServer
        assertEquals("",f.store.readKey())
        assertFalse(old())
        assertFalse(f.store.sessionGuard(otherServer,"test-key")())
        f.values["key"]="v1:unbound"
        assertEquals("",f.store.readKey())
        assertTrue(f.store.discardLegacy())
        assertEquals(mapOf("host" to "", "key" to "", "key_reauth_required_v2" to "required"),f.values)
    }

    @Test
    fun failedDiskCommitRestoresPreviousInMemoryPair() {
        val fixture = Fixture()
        assertTrue(fixture.store.save(server, "test-key"))
        fixture.commitFails = true
        assertFalse(fixture.store.save(otherServer, "new-key"))
        assertEquals(mapOf("host" to server, "key" to "v2:cipher-1"), fixture.values)
    }

    @Test
    fun credentialClearWaitsForCurrentPublicationAndRejectsLaterPublication() {
        val f = Fixture()
        assertTrue(f.store.save(server, "test-key"))
        val guard = f.store.sessionGuard(server, "test-key")
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val clearStarted = CountDownLatch(1)
        val publication = FutureTask<Boolean> {
            guard.publishIfCurrent {
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS))
            }
        }
        val clear = FutureTask<Boolean> {
            clearStarted.countDown()
            f.store.clear()
        }
        val publisher = Thread(publication, "test-media-publication").apply { isDaemon = true }
        val clearer = Thread(clear, "test-credential-clear").apply { isDaemon = true }
        try {
            publisher.start()
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            clearer.start()
            assertTrue(clearStarted.await(5, TimeUnit.SECONDS))
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
            while (clearer.state != Thread.State.BLOCKED && !clear.isDone && System.nanoTime() < deadline) {
                Thread.sleep(1)
            }
            assertEquals(Thread.State.BLOCKED, clearer.state)
            assertFalse(clear.isDone)
            release.countDown()
            assertTrue(publication.get(5, TimeUnit.SECONDS))
            assertTrue(clear.get(5, TimeUnit.SECONDS))
            assertFalse(guard.publishIfCurrent { error("Obsolete bytes must not publish") })
        } finally {
            release.countDown()
            publisher.join(6000)
            clearer.join(6000)
        }
    }

    @OptIn(UnstableApi::class)
    @Test
    fun credentialClearCompletesWhileDelegateReadBlockedAndRejectsItsBytes() {
        val f = Fixture()
        assertTrue(f.store.save(server, "test-key"))
        val guard = f.store.sessionGuard(server, "test-key")
        val delegate = mock<DataSource>()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val output = ByteArray(16) { 17 }
        whenever(delegate.read(any(), any(), any())).thenAnswer {
            entered.countDown()
            check(release.await(5, TimeUnit.SECONDS))
            it.getArgument<ByteArray>(0).fill(42)
            8
        }
        val source = SessionMediaDataSource(delegate, guard)
        val reading = FutureTask<Boolean> {
            assertThrows(IOException::class.java) { source.read(output, 3, 8) }
            true
        }
        val clearing = FutureTask<Boolean> { f.store.clear() }
        val reader = Thread(reading, "test-blocked-media-read").apply { isDaemon = true }
        val clearer = Thread(clearing, "test-clear-during-read").apply { isDaemon = true }
        try {
            reader.start()
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            clearer.start()
            assertTrue(clearing.get(3, TimeUnit.SECONDS))
            assertFalse(reading.isDone)
            release.countDown()
            assertTrue(reading.get(5, TimeUnit.SECONDS))
            assertTrue(output.all { it == 17.toByte() })
            verify(delegate).close()
        } finally {
            release.countDown()
            reader.join(6000)
            clearer.join(6000)
        }
    }

    private class Fixture {
        val values = mutableMapOf<String, String>()
        var commits = 0
        var encryptionFails = false
        var plaintextFallback = false
        var commitFails = false
        private val keys = mutableMapOf<String, Pair<String,String>>()
        private val pending = mutableMapOf<String, String>()
        private val preferences = mock<SharedPreferences>()
        private val editor = mock<SharedPreferences.Editor>()
        val store = AmazonCredentialStore(preferences, "host", "key", ::encrypt) {
            server, stored -> keys[stored]?.takeIf { it.first == server }?.second.orEmpty()
        }

        init {
            whenever(preferences.all).thenAnswer { values.toMap() }
            whenever(preferences.edit()).thenReturn(editor)
            whenever(editor.putString(any(), any())).thenAnswer {
                pending[it.getArgument(0)] = it.getArgument(1)
                editor
            }
            whenever(editor.commit()).thenAnswer {
                commits++
                values.putAll(pending)
                pending.clear()
                !commitFails
            }
        }

        private fun encrypt(server: String,key: String): String = when {
            encryptionFails -> ""
            plaintextFallback -> "plain:$key"
            else -> "v2:cipher-${keys.size + 1}".also { keys[it] = server to key }
        }
    }
}
