package com.ruben.launcherruby.features.spotify.auth

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal class AndroidSpotifyCredentialStore(
    context: Context,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val namespace: String = "account"
) : SpotifyCredentialStore {
    private val directory = File(context.applicationContext.noBackupFilesDir, "spotify/$namespace")
    init { require(namespace.matches(Regex("[A-Za-z0-9_-]{1,80}"))) }

    override suspend fun read(profileId: String): SpotifyCredentials? = withContext(dispatcher) {
        guarded(profileId) {
            val file = file(profileId)
            if (!file.baseFile.exists() && !File(file.baseFile.path + ".bak").exists()) return@guarded null
            val bytes = file.openRead().use { input ->
                val data = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(4096)
                while (true) {
                    val size = input.read(buffer)
                    if (size == -1) break
                    require(data.size() + size <= 65_536)
                    data.write(buffer, 0, size)
                }
                data.toByteArray()
            }
            val data = ByteBuffer.wrap(bytes)
            require(data.get().toInt() == 1)
            val ivSize = data.get().toInt()
            require(ivSize == 12 && data.remaining() > ivSize + 16)
            val iv = ByteArray(ivSize).also(data::get)
            val encrypted = ByteArray(data.remaining()).also(data::get)
            val key = keyStore().getKey(alias(profileId), null) as? SecretKey ?: error("missing key")
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            val json = JSONObject(cipher.doFinal(encrypted).toString(Charsets.UTF_8))
            SpotifyCredentials(json.getString("access"), json.getString("refresh"),
                json.getString("scopes").split(' ').toSet(), json.getLong("expires"))
        }
    }
    override suspend fun write(profileId: String, credentials: SpotifyCredentials): Unit = withContext(dispatcher) {
        guarded(profileId) {
            check(directory.isDirectory || directory.mkdirs())
            val json = JSONObject().put("access", credentials.accessToken).put("refresh", credentials.refreshToken)
                .put("scopes", credentials.grantedScopes.joinToString(" ")).put("expires", credentials.expiresAtEpochMs)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, existingOrNewKey(profileId))
            val encrypted = cipher.doFinal(json.toString().toByteArray(Charsets.UTF_8))
            val data = ByteBuffer.allocate(2 + cipher.iv.size + encrypted.size)
                .put(1.toByte()).put(cipher.iv.size.toByte()).put(cipher.iv).put(encrypted).array()
            val file = file(profileId)
            val output = file.startWrite()
            try { output.write(data); file.finishWrite(output) }
            catch (failure: Exception) { file.failWrite(output); throw failure }
        }
    }
    override suspend fun clear(profileId: String): Unit = withContext(dispatcher) {
        guarded(profileId) {
            file(profileId).delete()
            keyStore().deleteEntry(alias(profileId))
            check(!file(profileId).baseFile.exists())
        }
    }
    private fun file(profileId: String) = AtomicFile(File(directory, "$profileId.bin"))
    private fun alias(profileId: String) = "bl.spotify.$namespace.$profileId"
    private fun keyStore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    private fun existingOrNewKey(profileId: String): SecretKey {
        (keyStore().getKey(alias(profileId), null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias(profileId), KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build())
            generateKey()
        }
    }
    private inline fun <T> guarded(profileId: String, action: () -> T): T {
        SpotifyConfig.requireProfile(profileId)
        return try { action() } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { throw SpotifyRequestException(SpotifyFailure.STORAGE) }
    }
}
