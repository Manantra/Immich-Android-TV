package nl.giejay.android.tv.immich.security

import android.content.SharedPreferences
import org.junit.Assert.*
import org.junit.Test
import org.mockito.kotlin.*

class AmazonSelectionResetTest {
    private class Fixture {
        val selections = setOf("screensaverAlbums", "screensaverPeople", "excludedAlbums", "channelAlbums")
        val values = mutableMapOf<String, Any>("host" to "https://example.test", "key" to "v2:old",
            "screensaverAlbums" to setOf("old-album"), "screensaverPeople" to setOf("old-person"),
            "excludedAlbums" to setOf("old-exclusion"), "theme" to "blue")
        val prefs = mock<SharedPreferences>()
        val editor = mock<SharedPreferences.Editor>()
        val pending = mutableMapOf<String, Any?>()
        var commits = 0
        var failNext = false
        var failEncryption = false
        val store = AmazonCredentialStore(prefs, "host", "key",
            encrypt = { _, _ -> if (failEncryption) "" else "v2:new" },
            resetSelectionKeys = selections,
            decrypt = { _, stored -> if (stored == "v2:old") "old-key" else if (stored == "v2:new") "new-key" else "" })
        init {
            whenever(prefs.all).thenAnswer { values.toMap() }
            whenever(prefs.edit()).thenReturn(editor)
            whenever(prefs.getStringSet(any(), isNull())).thenAnswer {
                @Suppress("UNCHECKED_CAST")
                (values[it.getArgument<String>(0)] as? Set<String>)?.toMutableSet()
            }
            whenever(editor.putString(any(), any())).thenAnswer {
                pending[it.getArgument<String>(0)] = it.getArgument<String>(1); editor
            }
            whenever(editor.putStringSet(any(), any())).thenAnswer {
                pending[it.getArgument<String>(0)] = it.getArgument<Set<String>>(1).toSet(); editor
            }
            whenever(editor.remove(any())).thenAnswer {
                pending[it.getArgument<String>(0)] = null; editor
            }
            whenever(editor.commit()).thenAnswer {
                commits++
                pending.forEach { (k,v) -> if (v == null) values.remove(k) else values[k] = v }
                pending.clear()
                val ok = !failNext
                failNext = false
                ok
            }
        }
    }

    @Test fun signInClearsAllSelectionsInSameCommitAndRetainsTheme() {
        val f = Fixture()
        val old = f.store.sessionGuard("https://example.test", "old-key")
        assertTrue(old())
        assertTrue(f.store.save("https://example.test", "new-key"))
        assertEquals(1, f.commits)
        assertFalse(old())
        assertTrue(f.store.sessionGuard("https://example.test", "new-key")())
        assertEquals(mapOf("host" to "https://example.test", "key" to "v2:new", "theme" to "blue"), f.values)
    }

    @Test fun signOutClearsSelectionsAndSessionTogether() {
        val f = Fixture()
        val old = f.store.sessionGuard("https://example.test", "old-key")
        assertTrue(f.store.clear())
        assertEquals(1, f.commits)
        assertFalse(old())
        assertEquals(mapOf("host" to "", "key" to "", "theme" to "blue"), f.values)
    }

    @Test fun failedCommitRestoresOldAccountAndSelectionsIncludingAbsentKey() {
        val f = Fixture()
        val before = f.values.toMap()
        f.failNext = true
        assertFalse(f.store.save("https://another.example.test", "new-key"))
        assertEquals(2, f.commits)
        assertEquals(before, f.values)
    }

    @Test fun encryptionFailureDoesNotClearSelections() {
        val f = Fixture()
        val before = f.values.toMap()
        f.failEncryption = true
        assertFalse(f.store.save("https://another.example.test", "new-key"))
        assertEquals(0, f.commits)
        assertEquals(before, f.values)
    }

    @Test fun startupLegacyRemovalAndNoticeAreOneCommit() {
        val f=Fixture()
        f.values["key"]="v1:unbound"
        assertEquals(AmazonRecoveryStatus.REAUTH_REQUIRED,f.store.recoverAtStartup())
        assertEquals(1,f.commits)
        assertEquals(mapOf("host" to "", "key" to "", "theme" to "blue", "key_reauth_required_v2" to "required"),f.values)
        assertEquals(AmazonRecoveryStatus.REAUTH_REQUIRED,f.store.recoverAtStartup())
        assertEquals(1,f.commits)
        assertEquals("",f.store.readKey())
        assertFalse(f.store.sessionGuard("https://example.test","old-key")())
    }

    @Test fun healthyBoundAccountIsNotChangedAtStartup() {
        val f=Fixture();val before=f.values.toMap()
        assertEquals(AmazonRecoveryStatus.NONE,f.store.recoverAtStartup())
        assertEquals(before,f.values)
        assertEquals(0,f.commits)
    }

    @Test fun freshInstallDoesNotShowRecovery() {
        val f=Fixture();f.values.clear()
        assertEquals(AmazonRecoveryStatus.NONE,f.store.recoverAtStartup())
        assertEquals(0,f.commits)
    }

    @Test fun invalidBoundRecordPreservedButCannotAuthenticate() {
        val f=Fixture();f.values["key"]="v2:invalid"
        val before=f.values.toMap()
        assertEquals(AmazonRecoveryStatus.REAUTH_REQUIRED,f.store.recoverAtStartup())
        assertEquals(before,f.values)
        assertEquals("",f.store.readKey())
        assertFalse(f.store.sessionGuard("https://example.test","old-key")())
        assertEquals(0,f.commits)
    }

    @Test fun failedLegacyRemovalReportsStorageFailureAndNeverUsesOldKey() {
        val f=Fixture();f.values["key"]="plain:old-key";f.failNext=true
        assertEquals(AmazonRecoveryStatus.STORAGE_FAILED,f.store.recoverAtStartup())
        assertEquals("",f.store.readKey())
        assertFalse(f.store.sessionGuard("https://example.test","old-key")())
    }

    @Test fun newVerifiedCredentialsClearRecoveryInSameCommit() {
        val f=Fixture();f.values["key"]="v1:unbound"
        assertEquals(AmazonRecoveryStatus.REAUTH_REQUIRED,f.store.recoverAtStartup())
        assertTrue(f.store.save("https://example.test","new-key"))
        assertEquals(2,f.commits)
        assertFalse(f.values.containsKey("key_reauth_required_v2"))
        assertEquals(AmazonRecoveryStatus.NONE,f.store.recoverAtStartup())
        assertEquals("new-key",f.store.readKey())
    }

    @Test fun failedReplacementRestoresRecoveryMarker() {
        val f=Fixture();f.values["key"]="v1:unbound"
        f.store.recoverAtStartup()
        val before=f.values.toMap();f.failNext=true
        assertFalse(f.store.save("https://example.test","new-key"))
        assertEquals(before,f.values)
        assertEquals(AmazonRecoveryStatus.REAUTH_REQUIRED,f.store.recoverAtStartup())
        assertEquals("",f.store.readKey())
    }

    @Test fun encryptionFailureRetainsRecoveryMarker() {
        val f=Fixture();f.values["key"]="v1:unbound"
        f.store.recoverAtStartup();f.failEncryption=true
        assertFalse(f.store.save("https://example.test","new-key"))
        assertEquals(AmazonRecoveryStatus.REAUTH_REQUIRED,f.store.recoverAtStartup())
    }

    @Test fun explicitClearRemovesRecoveryMarker() {
        val f=Fixture();f.values["key"]="v1:unbound"
        f.store.recoverAtStartup()
        assertTrue(f.store.clear())
        assertEquals(AmazonRecoveryStatus.NONE,f.store.recoverAtStartup())
        assertFalse(f.values.containsKey("key_reauth_required_v2"))
    }
}
