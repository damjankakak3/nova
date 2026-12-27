package hu.xtn.nova.account

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.util.Base64
import hu.xtn.nova.protocol.crypto.KeyPair
import hu.xtn.nova.protocol.e2e.DeviceKeys
import hu.xtn.nova.protocol.e2e.PreKey
import hu.xtn.nova.protocol.transport.DeviceCredentials
import hu.xtn.nova.protocol.transport.DeviceProfile
import hu.xtn.nova.protocol.transport.DeviceRole
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** The signed-in account: everything the server knows this installation by, and its private keys. */
class Account(
    val credentials: DeviceCredentials,
    val profile: DeviceProfile,
    val keys: DeviceKeys,
    /** Two-letter code of the country the number is registered in. */
    val country: String,
) {
    val memberId: String get() = credentials.memberId

    /** Whether the account belongs to another phone, which this one is linked to like a computer. */
    val isLinked: Boolean get() = profile.role == DeviceRole.LINKED

    /** Everything about the account, with its secret keys. */
    fun encode(): ByteArray = Json.encodeToString(toStored()).toByteArray()

    companion object {
        fun decode(encoded: ByteArray): Account = Json.decodeFromString<StoredAccount>(String(encoded)).toAccount()

        /** What the other phone calls this one in its list of linked devices. */
        val LINKED_NAME = "Nova ${Build.MODEL}"

        /** An account that this phone has just been registered for or linked to, or that was moved to it with its [keys]. */
        fun create(
            credentials: DeviceCredentials,
            country: String,
            keys: DeviceKeys = DeviceKeys.generate(),
            isLinked: Boolean = false,
        ): Account {
            val fallback = keys.fallback
            val profile =
                if (isLinked) DeviceProfile.linked(LINKED_NAME, keys.identity.public, fallback.key.public, fallback.ratchet.public)
                else DeviceProfile(
                    model = Build.MODEL,
                    osVersion = Build.VERSION.RELEASE,
                    sessionId = UUID.randomUUID().toString(),
                    identityKey = keys.identity.public,
                    fallbackKey = fallback.key.public,
                    fallbackRatchetKey = fallback.ratchet.public,
                )
            return Account(credentials, profile, keys, country)
        }
    }
}

/** Keeps the account in one file, encrypted with a key that never leaves the Android Keystore. */
class AccountStore(context: Context) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "account.bin"))
    private val _account = MutableStateFlow(load())

    val account: StateFlow<Account?> = _account.asStateFlow()

    fun save(account: Account) {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, keystoreKey()) }
        val sealed = cipher.iv + cipher.doFinal(account.encode())
        val output = file.startWrite()
        output.write(sealed)
        file.finishWrite(output)
        _account.value = account
    }

    fun clear() {
        file.delete()
        _account.value = null
    }

    private fun load(): Account? {
        if (!file.baseFile.exists()) return null
        val sealed = file.readFully()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, keystoreKey(), GCMParameterSpec(128, sealed, 0, IV_SIZE))
        return Account.decode(cipher.doFinal(sealed, IV_SIZE, sealed.size - IV_SIZE))
    }

    private fun keystoreKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as SecretKey?)?.let { return it }
        val spec = KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).apply { init(spec) }.generateKey()
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "account"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_SIZE = 12
    }
}

@Serializable
private class StoredAccount(
    val udid: String,
    val deviceKey: String,
    val memberId: String,
    val country: String,
    val model: String,
    val osVersion: String,
    val sessionId: String,
    val identityKey: String,
    val fallbackKey: String,
    val fallbackRatchetKey: String,
    val isLinked: Boolean = false,
) {
    fun toAccount(): Account {
        val keys = DeviceKeys(
            KeyPair(identityKey.decode()),
            PreKey(KeyPair(fallbackKey.decode()), KeyPair(fallbackRatchetKey.decode())),
        )
        return Account(
            DeviceCredentials(udid.decode(), deviceKey.decode(), memberId),
            DeviceProfile(
                model, osVersion, sessionId, keys.identity.public, keys.fallback.key.public, keys.fallback.ratchet.public,
                if (isLinked) DeviceRole.LINKED else DeviceRole.PHONE,
            ),
            keys, country,
        )
    }
}

private fun Account.toStored() = StoredAccount(
    udid = credentials.udid.encode(),
    deviceKey = credentials.deviceKey.encode(),
    memberId = credentials.memberId,
    country = country,
    model = profile.model,
    osVersion = profile.osVersion,
    sessionId = profile.sessionId,
    identityKey = keys.identity.private.encode(),
    fallbackKey = keys.fallback.key.private.encode(),
    fallbackRatchetKey = keys.fallback.ratchet.private.encode(),
    isLinked = isLinked,
)

private fun ByteArray.encode() = Base64.encodeToString(this, Base64.NO_WRAP)
private fun String.decode() = Base64.decode(this, Base64.NO_WRAP)
