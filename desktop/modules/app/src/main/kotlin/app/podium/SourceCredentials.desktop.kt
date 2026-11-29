package app.podium

import android.content.Context
import androidx.core.content.edit
import app.podium.core.model.SourceId
import app.podium.sources.api.CredentialStore
import org.json.JSONObject
import java.io.File
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Seals and opens small secrets. */
interface SecretCipher {
    fun seal(plain: ByteArray): ByteArray
    fun open(sealed: ByteArray): ByteArray
}

/**
 * AES-256-GCM with a key kept in a file only this Windows user can read (Podium's folder in their
 * AppData). Windows has no Keystore an app can use without native code, so this is weaker than the
 * phone's: anyone signed in as this user can read the key. Output: IV (12 bytes), ciphertext, tag.
 */
class FileKeyCipher(private val keyFile: File) : SecretCipher {
    private val key: SecretKeySpec by lazy {
        val bytes = keyFile.takeIf { it.isFile }?.readBytes()?.takeIf { it.size == 32 } ?: ByteArray(32).also {
            SecureRandom().nextBytes(it)
            keyFile.parentFile?.mkdirs()
            keyFile.writeBytes(it)
            keyFile.setReadable(false, false)
            keyFile.setReadable(true, true)
        }
        SecretKeySpec(bytes, "AES")
    }

    override fun seal(plain: ByteArray): ByteArray {
        val iv = ByteArray(IV_BYTES).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv)) }
        return iv + cipher.doFinal(plain)
    }

    override fun open(sealed: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, sealed, 0, IV_BYTES)) }
        return cipher.doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES)
    }

    private companion object {
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
    }
}

/**
 * Sources' secrets (D-37), sealed per source in a preferences file that only holds ciphertext. A
 * value that can't be opened reads as "no credentials", so the source asks to sign in again.
 */
class DesktopCredentialStore(
    context: Context,
    private val cipher: SecretCipher = FileKeyCipher(File(Context.dataRoot, "keys/credentials.key")),
) : CredentialStore {
    private val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    @Synchronized
    override fun read(source: SourceId): Map<String, String>? {
        val sealed = prefs.getString(source.value, null) ?: return null
        return runCatching {
            val json = JSONObject(cipher.open(Base64.getDecoder().decode(sealed)).decodeToString())
            json.keys().asSequence().associateWith { json.getString(it) }
        }.getOrNull()
    }

    @Synchronized
    override fun write(source: SourceId, values: Map<String, String>) {
        val plain = JSONObject(values).toString().toByteArray()
        prefs.edit(commit = true) { putString(source.value, Base64.getEncoder().encodeToString(cipher.seal(plain))) }
    }

    @Synchronized
    override fun delete(source: SourceId) {
        prefs.edit(commit = true) { remove(source.value) }
    }

    companion object {
        const val FILE = "credentials"
    }
}
