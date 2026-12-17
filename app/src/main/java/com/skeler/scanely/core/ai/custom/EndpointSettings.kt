package com.skeler.scanely.core.ai.custom

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.datastore.core.DataMigration
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.skeler.scanely.auth.domain.repository.AuthRepository
import com.skeler.scanely.core.ai.OwnKeySlot
import com.skeler.scanely.settings.data.SettingsKeys
import com.skeler.scanely.settings.data.provider.settingsDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject

/** One key the user added, with what its last check proved and its on/off switch. */
@Serializable
data class SavedKey(
    val id: String = UUID.randomUUID().toString(),
    val credentials: ProviderCredentials,
    val capabilities: KeyCapabilities = KeyCapabilities(),
    val enabled: Boolean = true,
    val serverConsent: Map<OwnKeySlot, Boolean> = emptyMap()
)

/**
 * Every key, and which one each feature uses. A slot with no entry uses Scanly credits; so does one
 * whose key is switched off, which the settings screen says on that row.
 */
@Serializable
data class OwnKeys(
    val keys: List<SavedKey> = emptyList(),
    val assignments: Map<OwnKeySlot, String> = emptyMap()
) {
    fun key(id: String?): SavedKey? = keys.firstOrNull { it.id == id }

    /** The key [slot] runs on now: assigned, still there, switched on and checked for it. */
    fun activeFor(slot: OwnKeySlot): SavedKey? =
        key(assignments[slot])?.takeIf { it.enabled && it.capabilities.covers(slot) }

    /**
     * [key] added or replaced. A replaced key keeps only the slots its new check still covers, and
     * any slot still on Scanly that it covers moves to it: the first key runs everything it can.
     */
    fun put(key: SavedKey): OwnKeys {
        val keys = if (key(key.id) != null) keys.map { if (it.id == key.id) key else it } else keys + key
        val kept = assignments.filter { (slot, id) -> id != key.id || key.capabilities.covers(slot) }
        val taken = OwnKeySlot.entries.filter { slot ->
            key.capabilities.covers(slot) && copy(keys = keys, assignments = kept).activeFor(slot) == null
        }
        return OwnKeys(keys, kept + taken.associateWith { key.id })
    }

    fun remove(id: String): OwnKeys = OwnKeys(keys.filterNot { it.id == id }, assignments.filterValues { it != id })

    fun setEnabled(id: String, enabled: Boolean): OwnKeys =
        copy(keys = keys.map { if (it.id == id) it.copy(enabled = enabled) else it })

    /** [slot] on key [id], or back on Scanly credits when [id] is null. A key not checked for it is refused. */
    fun assign(slot: OwnKeySlot, id: String?): OwnKeys = when {
        id == null -> copy(assignments = assignments - slot)
        key(id)?.capabilities?.covers(slot) == true -> copy(assignments = assignments + (slot to id))
        else -> this
    }
}

internal data class AccountKeys(val uid: String?, val own: OwnKeys, val needsReentry: Boolean)

private fun accountKey(uid: String) = stringPreferencesKey("own_keys_v3_$uid")

internal suspend fun Context.deleteProviderKeys(uid: String) {
    settingsDataStore.edit { it.remove(accountKey(uid)) }
}

class EndpointSettings internal constructor(
    private val store: DataStore<Preferences>,
    private val auth: AuthRepository,
    private val encryptionKey: () -> SecretKey
) {
    @Inject constructor(@ApplicationContext context: Context, auth: AuthRepository) :
        this(context.settingsDataStore, auth, ::endpointKey)

    // The previous device-wide record has no owner. Never open it for whichever account signs in first.
    internal val accountKeys: Flow<AccountKeys> = flow {
        auth.currentUser.combine(store.data) { user, prefs ->
            val uid = user?.uid
            val saved = uid?.let { prefs[accountKey(it)] }
            val own = if (uid != null && saved != null) open(saved, uid) ?: OwnKeys() else OwnKeys()
            AccountKeys(uid, own, uid != null && saved == null && prefs[sealedKey] != null)
        }.collect { emit(it) }
    }.flowOn(Dispatchers.IO)

    val keys: Flow<OwnKeys> = accountKeys.map { it.own }

    /** Whether any feature runs on one of the user's keys. */
    val enabled: Flow<Boolean> = keys.map { own -> OwnKeySlot.entries.any { own.activeFor(it) != null } }

    /** One encrypted write of [transform] applied to what is stored. */
    suspend fun update(uid: String? = auth.currentUser.value?.uid, transform: (OwnKeys) -> OwnKeys) {
        if (uid == null) throw IOException("Sign in to save a provider.")
        val field = accountKey(uid)
        store.edit { prefs ->
            if (auth.currentUser.value?.uid != uid) throw IOException("Account changed.")
            val next = transform(stored(prefs[field], uid))
            if (next.keys.isEmpty()) {
                prefs.remove(field)
            } else {
                prefs[field] = withKeystore { seal(next, encryptionKey(), uid) }
            }
        }
    }

    private fun stored(saved: String?, uid: String): OwnKeys =
        if (saved == null) OwnKeys() else open(saved, uid) ?: throw IOException("Cannot read providers.")

    suspend fun clear() {
        val uid = auth.currentUser.value?.uid ?: return
        store.edit { it.remove(accountKey(uid)) }
    }

    private fun open(encoded: String, uid: String): OwnKeys? = try {
        val data = encoded.hexToByteArray()
        withKeystore {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, encryptionKey(), GCMParameterSpec(TAG_BITS, data, 0, IV_BYTES))
            cipher.updateAAD(uid.encodeToByteArray())
            val plain = cipher.doFinal(data, IV_BYTES, data.size - IV_BYTES)
            Json.decodeFromString(OwnKeys.serializer(), plain.decodeToString())
        }
    } catch (_: IOException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }
}

private val legacyEnabledKey = booleanPreferencesKey(SettingsKeys.CUSTOM_PROVIDER_ENABLED.name)
private val legacyVerifiedKey = booleanPreferencesKey(SettingsKeys.CUSTOM_PROVIDER_VERIFIED.name)
private val sealedKey = stringPreferencesKey("own_keys_v2")
private const val TRANSFORMATION = "AES/GCM/NoPadding"
private const val TAG_BITS = 128
private const val IV_BYTES = 12
private const val KEY_ALIAS = "scanly.custom.endpoint"

@Synchronized
private fun endpointKey(): SecretKey {
    val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    (keys.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
    val spec = KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
        .build()
    return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
        init(spec)
        generateKey()
    }
}

private fun seal(keys: OwnKeys, key: SecretKey, uid: String? = null): String {
    val cipher = Cipher.getInstance(TRANSFORMATION)
    cipher.init(Cipher.ENCRYPT_MODE, key)
    check(cipher.iv.size == IV_BYTES)
    if (uid != null) cipher.updateAAD(uid.encodeToByteArray())
    val plain = Json.encodeToString(OwnKeys.serializer(), keys).encodeToByteArray()
    return (cipher.iv + cipher.doFinal(plain)).toHexString()
}

private inline fun <T> withKeystore(block: () -> T): T = try {
    block()
} catch (e: GeneralSecurityException) {
    throw IOException(e)
} catch (e: ProviderException) {
    throw IOException(e)
}

private val legacyFields = listOf(
    SettingsKeys.CUSTOM_PROVIDER_URL,
    SettingsKeys.CUSTOM_PROVIDER_KEY,
    SettingsKeys.CUSTOM_PROVIDER_MODEL,
    SettingsKeys.CUSTOM_PROVIDER_PROTOCOL,
    SettingsKeys.CUSTOM_PROVIDER_AUTH_STYLE,
    SettingsKeys.CUSTOM_PROVIDER_AUTH_HEADER
)

/**
 * Plaintext endpoint fields from before encryption become one switched-off, unchecked key: it runs
 * nothing until the user tests it again, because nothing proves what it can do.
 */
internal class EndpointCredentialsMigration(
    private val key: () -> SecretKey = ::endpointKey
) : DataMigration<Preferences> {
    override suspend fun shouldMigrate(currentData: Preferences): Boolean =
        legacyFields.any { currentData[stringPreferencesKey(it.name)] != null }

    override suspend fun migrate(currentData: Preferences): Preferences {
        val migrated = currentData.toMutablePreferences()
        fun take(field: SettingsKeys) = migrated.remove(stringPreferencesKey(field.name)).orEmpty()
        val credentials = ProviderCredentials(
            take(SettingsKeys.CUSTOM_PROVIDER_URL),
            take(SettingsKeys.CUSTOM_PROVIDER_KEY),
            take(SettingsKeys.CUSTOM_PROVIDER_MODEL),
            ProviderProtocol.fromName(take(SettingsKeys.CUSTOM_PROVIDER_PROTOCOL)),
            AuthStyle.fromName(take(SettingsKeys.CUSTOM_PROVIDER_AUTH_STYLE)),
            take(SettingsKeys.CUSTOM_PROVIDER_AUTH_HEADER)
        )
        migrated.remove(legacyEnabledKey)
        migrated.remove(legacyVerifiedKey)
        if (credentials != ProviderCredentials()) {
            try {
                val keys = OwnKeys(listOf(SavedKey(credentials = credentials, enabled = false)))
                migrated[sealedKey] = withKeystore { seal(keys, key()) }
            } catch (_: IOException) {
                // The plaintext is already gone from [migrated]; without the keystore the key is lost, never kept in clear.
            }
        }
        return migrated
    }

    override suspend fun cleanUp() = Unit
}
