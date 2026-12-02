package com.ruben.launcherruby.features.spotify.auth

import com.ruben.launcherruby.core.events.DispatcherProvider
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.util.AtomicFile
import kotlinx.coroutines.*
import org.json.JSONObject
import org.json.JSONException
import java.io.File
import java.nio.ByteBuffer
import java.security.InvalidKeyException
import java.security.KeyStore
import java.security.UnrecoverableKeyException
import javax.crypto.Cipher
import javax.crypto.BadPaddingException
import javax.crypto.IllegalBlockSizeException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal class AndroidSpotifyCredentialStore(
    context: Context,
    private val dispatcher: CoroutineDispatcher = DispatcherProvider.storage,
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
                    if (data.size() + size > 65_536) throw SpotifyCredentialCorruptionException()
                    data.write(buffer, 0, size)
                }
                data.toByteArray()
            }
            if (bytes.size < 2) throw SpotifyCredentialCorruptionException()
            val data = ByteBuffer.wrap(bytes)
            if (data.get().toInt() != 1) throw SpotifyCredentialCorruptionException()
            val ivSize = data.get().toInt()
            if (ivSize != 12 || data.remaining() <= ivSize + 16) throw SpotifyCredentialCorruptionException()
            val iv = ByteArray(ivSize).also(data::get)
            val encrypted = ByteArray(data.remaining()).also(data::get)
            try {
                val key = keyStore().getKey(alias(profileId), null) as? SecretKey ?: throw SpotifyCredentialCorruptionException()
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
                val json = JSONObject(cipher.doFinal(encrypted).toString(Charsets.UTF_8))
                SpotifyCredentials(json.getString("access"), json.getString("refresh"),
                    json.getString("scopes").split(' ').filter(String::isNotBlank).toSet(), json.getLong("expires"))
            } catch (_: BadPaddingException) { throw SpotifyCredentialCorruptionException() }
            catch (_: KeyPermanentlyInvalidatedException) { throw SpotifyCredentialCorruptionException() }
            catch (_: UnrecoverableKeyException) { throw SpotifyCredentialCorruptionException() }
            catch (_: InvalidKeyException) { throw SpotifyCredentialCorruptionException() }
            catch (_: IllegalBlockSizeException) { throw SpotifyCredentialCorruptionException() }
            catch (_: JSONException) { throw SpotifyCredentialCorruptionException() }
        }
    }
    override suspend fun write(profileId: String, credentials: SpotifyCredentials): Unit = withContext(dispatcher) {
        guarded(profileId) {
            check(directory.isDirectory || directory.mkdirs())
            val json = JSONObject().put("access", credentials.accessToken).put("refresh", credentials.refreshToken)
                .put("scopes", credentials.grantedScopes.joinToString(" ")).put("expires", credentials.expiresAtEpochMs)
            val cipher = initEncryptCipher(profileId)
            val encrypted = cipher.doFinal(json.toString().toByteArray(Charsets.UTF_8))
            val data = ByteBuffer.allocate(2 + cipher.iv.size + encrypted.size)
                .put(1.toByte()).put(cipher.iv.size.toByte()).put(cipher.iv).put(encrypted).array()
            val file = file(profileId)
            val output = file.startWrite()
            try { output.write(data); file.finishWrite(output) }
            catch (failure: Throwable) { file.failWrite(output); throw failure }
        }
    }
    override suspend fun clear(profileId: String): Unit = withContext(dispatcher) {
        guarded(profileId) {
            val f = file(profileId)
            f.delete()
            keyStore().deleteEntry(alias(profileId))
            check(!f.baseFile.exists() && !File(f.baseFile.path + ".bak").exists())
        }
    }
    private fun initEncryptCipher(profileId: String): Cipher {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        return try {
            cipher.init(Cipher.ENCRYPT_MODE, existingOrNewKey(profileId))
            cipher
        } catch (failure: Exception) {
            if (failure !is UnrecoverableKeyException && failure !is KeyPermanentlyInvalidatedException &&
                failure !is InvalidKeyException) throw failure
            keyStore().deleteEntry(alias(profileId))
            cipher.init(Cipher.ENCRYPT_MODE, existingOrNewKey(profileId))
            cipher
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
        catch (failure: SpotifyRequestException) { throw failure }
        catch (_: Exception) { throw SpotifyRequestException(SpotifyFailure.STORAGE) }
    }
}
