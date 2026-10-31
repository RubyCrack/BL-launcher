package com.ruben.launcherruby.features.spotify.auth

import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.security.KeyStore

@RunWith(AndroidJUnit4::class)
class AndroidSpotifyCredentialStoreTest {
    @Test fun missingKeystoreKeyRequiresReconnectionAndUnfinishedWriteRecovers() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val namespace = "test_" + UUID.randomUUID().toString()
        val store = AndroidSpotifyCredentialStore(context, namespace = namespace)
        try {
            store.write("PAPA", SpotifyCredentials("original", "refresh", SpotifyConfig.SCOPES.split(' ').toSet(), 1000))
            val file = android.util.AtomicFile(File(context.noBackupFilesDir, "spotify/$namespace/PAPA.bin"))
            file.startWrite().use { it.write(byteArrayOf(1, 2, 3)) }
            assertEquals("original", store.read("PAPA")?.accessToken)
            KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry("bl.spotify.$namespace.PAPA") }
            try { store.read("PAPA"); fail("missing key accepted") }
            catch (failure: SpotifyRequestException) { assertEquals(SpotifyFailure.STORAGE, failure.failure); assertTrue(failure is SpotifyCredentialCorruptionException) }
        } finally { store.clear("PAPA"); File(context.noBackupFilesDir, "spotify/$namespace").deleteRecursively() }
    }
    @Test fun encryptedRoundTripAndProfileIsolation() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val namespace = "test_" + UUID.randomUUID().toString()
        val store = AndroidSpotifyCredentialStore(context, namespace = namespace)
        val credentials = SpotifyCredentials("private-access", "private-refresh", SpotifyConfig.SCOPES.split(' ').toSet(), 1000)
        try {
            store.write("PAPA", credentials)
            assertEquals("private-access", store.read("PAPA")?.accessToken)
            assertNull(store.read("RUBEN"))
            val file = File(context.noBackupFilesDir, "spotify/$namespace/PAPA.bin")
            val first = file.readBytes()
            assertFalse(first.toString(Charsets.ISO_8859_1).contains("private-access"))
            store.write("PAPA", credentials)
            assertFalse(first.contentEquals(file.readBytes()))
            store.write("RUBEN", credentials)
            store.clear("PAPA")
            assertNull(store.read("PAPA"))
            assertNotNull(store.read("RUBEN"))
            File(context.noBackupFilesDir, "spotify/$namespace/RUBEN.bin").writeBytes(byteArrayOf(1, 2, 3))
            try { store.read("RUBEN"); fail("corruption accepted") }
            catch (failure: SpotifyRequestException) { assertEquals(SpotifyFailure.STORAGE, failure.failure); assertTrue(failure is SpotifyCredentialCorruptionException) }
        } finally { store.clear("PAPA"); store.clear("RUBEN"); File(context.noBackupFilesDir, "spotify/$namespace").deleteRecursively() }
    }
    @Test fun newAuthorizationRecoversMissingKeyMalformedFileAndInvalidTag() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val namespace = "test_" + UUID.randomUUID().toString()
        val store = AndroidSpotifyCredentialStore(context, namespace = namespace)
        val replacement = SpotifyCredentials("replacement", "refresh", SpotifyConfig.SCOPES.split(' ').toSet(), 1000)
        val gateway = object : SpotifyAccountGateway {
            override suspend fun exchange(callback: SpotifyCallbackResult.Accepted) = replacement
            override suspend fun refresh(previous: SpotifyCredentials): SpotifyCredentials = error("unexpected refresh")
            override suspend fun profile(accessToken: String): SpotifyUserProfile = SpotifyUserProfile("test-user", "Conductor", null, null)
            override suspend fun probe(accessToken: String): SpotifyPlaybackProbe = error("unexpected probe")
        }
        try {
            store.write("RUBEN", SpotifyCredentials("other", "refresh", replacement.grantedScopes, 1000))
            for (damage in listOf("key", "header", "tag")) {
                store.write("PAPA", SpotifyCredentials("original", "refresh", replacement.grantedScopes, 1000))
                val file = File(context.noBackupFilesDir, "spotify/$namespace/PAPA.bin")
                when (damage) {
                    "key" -> KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry("bl.spotify.$namespace.PAPA") }
                    "header" -> file.writeBytes(byteArrayOf(1))
                    "tag" -> file.writeBytes(file.readBytes().also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() })
                }
                val accounts = SpotifyAccountRepository(store, gateway)
                accounts.accept(SpotifyCallbackResult.Accepted("fake", "verifier", "PAPA", accounts.generation("PAPA")))
                assertEquals("replacement", store.read("PAPA")?.accessToken)
                assertEquals("other", store.read("RUBEN")?.accessToken)
            }
        } finally { store.clear("PAPA"); store.clear("RUBEN"); File(context.noBackupFilesDir, "spotify/$namespace").deleteRecursively() }
    }
}
