package com.skeler.scanely.core.ai.custom

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import com.skeler.scanely.auth.domain.model.AuthUser
import com.skeler.scanely.auth.domain.repository.AuthRepository
import com.skeler.scanely.core.ai.OwnKeySlot
import com.skeler.scanely.settings.data.SettingsKeys
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.mock
import java.security.KeyStoreException
import javax.crypto.KeyGenerator

class EndpointSettingsTest {
    private val key = KeyGenerator.getInstance("AES").generateKey()
    private val store = object : DataStore<Preferences> {
        override val data = MutableStateFlow(emptyPreferences())
        var writes = 0
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
            transform(data.value).also { writes++; data.value = it }
    }
    private val users = MutableStateFlow<AuthUser?>(AuthUser("account-a", null, null, null))
    private val settings = EndpointSettings(store, mock(AuthRepository::class.java) { users }) { key }
    private val first = ProviderCredentials("https://a.example/v1", "first-secret", "m")
    private val scans = KeyCapabilities(scan = true)

    @Test fun `every key and choice is one encrypted value with no key or URL in clear`() = runBlocking {
        val a = SavedKey(credentials = first, capabilities = scans)
        val b = SavedKey(credentials = first.copy(url = "https://b.example/v1", apiKey = "second-secret"), capabilities = scans)
        settings.update { it.put(a) }
        settings.update { it.put(b) }
        assertEquals(2, store.writes)
        val stored = settings.keys.first()
        assertEquals(listOf(a, b), stored.keys)
        assertEquals("the first key keeps the row it took", a.id, stored.assignments[OwnKeySlot.SCAN_TRANSLATE])
        val ciphertext = store.data.value.asMap().values.filterIsInstance<String>().single()
        val bytes = ciphertext.hexToByteArray().decodeToString()
        listOf(first.apiKey, b.credentials.apiKey, first.url, b.credentials.url).forEach { assertFalse(bytes.contains(it)) }
        assertTrue(settings.enabled.first())
        settings.clear()
        assertTrue(store.data.value.asMap().isEmpty())
        assertFalse(settings.enabled.first())
    }

    @Test fun `provider lists are account scoped and stale saves are refused`() = runBlocking {
        val owner = users.value
        val a = SavedKey(credentials = first)
        settings.update { it.put(a) }
        users.value = null
        assertTrue(settings.keys.first().keys.isEmpty())
        users.value = AuthUser("account-b", null, null, null)
        assertTrue(settings.keys.first().keys.isEmpty())
        assertTrue(runCatching { settings.update(owner!!.uid) { it.put(a) } }.isFailure)
        settings.update { it.put(SavedKey(credentials = first.copy(model = "other"))) }
        settings.clear()
        users.value = owner
        assertEquals(a.id, settings.keys.first().keys.single().id)
    }

    @Test fun `an unavailable keystore clears legacy credentials before any later settings write`() = runBlocking {
        val prefs = mutablePreferencesOf(
            stringPreferencesKey(SettingsKeys.CUSTOM_PROVIDER_KEY.name) to first.apiKey,
            stringPreferencesKey(SettingsKeys.CUSTOM_PROVIDER_URL.name) to first.url,
            booleanPreferencesKey(SettingsKeys.CUSTOM_PROVIDER_ENABLED.name) to true,
            booleanPreferencesKey(SettingsKeys.CUSTOM_PROVIDER_VERIFIED.name) to true
        )
        val migration = EndpointCredentialsMigration { throw KeyStoreException("locked") }
        store.data.value = migration.migrate(prefs)
        store.edit { it[stringPreferencesKey("unrelated")] = "changed" }
        assertFalse(store.data.value.asMap().values.contains(first.apiKey))
        assertFalse(store.data.value.asMap().values.contains(first.url))
        assertFalse(migration.shouldMigrate(store.data.value))
        assertEquals(OwnKeys(), settings.keys.first())
    }

    @Test fun `a legacy endpoint stays locked and requires re-entry`() = runBlocking {
        val prefs = mutablePreferencesOf(
            stringPreferencesKey(SettingsKeys.CUSTOM_PROVIDER_URL.name) to first.url,
            stringPreferencesKey(SettingsKeys.CUSTOM_PROVIDER_KEY.name) to first.apiKey,
            stringPreferencesKey(SettingsKeys.CUSTOM_PROVIDER_MODEL.name) to first.model,
            booleanPreferencesKey(SettingsKeys.CUSTOM_PROVIDER_ENABLED.name) to true,
            booleanPreferencesKey(SettingsKeys.CUSTOM_PROVIDER_VERIFIED.name) to true
        )
        val migration = EndpointCredentialsMigration { key }
        assertTrue(migration.shouldMigrate(prefs))
        store.data.value = migration.migrate(prefs)
        assertFalse(migration.shouldMigrate(store.data.value))
        assertFalse(store.data.value.asMap().values.contains(first.apiKey))
        assertTrue(settings.keys.first().keys.isEmpty())
        assertTrue(settings.accountKeys.first().needsReentry)
        assertFalse(settings.enabled.first())
    }
}

/** The rules behind "What each feature uses". */
class OwnKeysTest {
    private val everything = KeyCapabilities(scan = true, agent = AgentSupport.YES)
    private val openAi = SavedKey(credentials = ProviderCredentials.forProvider(KeyProvider.OPENAI, "sk", "gpt"), capabilities = everything)
    private val groq = SavedKey(
        credentials = ProviderCredentials.forProvider(KeyProvider.GROQ, "gsk", "qwen"),
        capabilities = KeyCapabilities(scan = true, agent = AgentSupport.NO_TOOLS)
    )

    @Test fun `the first key takes every row it can run, and a later one only rows still on Scanly`() {
        val own = OwnKeys().put(groq).put(openAi)
        assertEquals(groq.id, own.assignments[OwnKeySlot.SCAN_TRANSLATE])
        assertEquals(openAi.id, own.assignments[OwnKeySlot.AGENT])
        assertNull("no key runs audio yet", own.assignments[OwnKeySlot.AUDIO])
    }

    @Test fun `a row only takes a key that was checked for it`() {
        val own = OwnKeys().put(openAi).put(groq)
        assertEquals(own, own.assign(OwnKeySlot.AGENT, groq.id))
        assertEquals(groq.id, own.assign(OwnKeySlot.SCAN_TRANSLATE, groq.id).assignments[OwnKeySlot.SCAN_TRANSLATE])
        assertNull(own.assign(OwnKeySlot.SCAN_TRANSLATE, null).activeFor(OwnKeySlot.SCAN_TRANSLATE))
    }

    @Test fun `a key switched off keeps its rows, which use Scanly until it is on again`() {
        val off = OwnKeys().put(openAi).setEnabled(openAi.id, false)
        assertEquals(openAi.id, off.assignments[OwnKeySlot.SCAN_TRANSLATE])
        assertNull(off.activeFor(OwnKeySlot.SCAN_TRANSLATE))
        assertEquals(openAi.id, off.setEnabled(openAi.id, true).activeFor(OwnKeySlot.SCAN_TRANSLATE)?.id)
    }

    @Test fun `a changed key loses the rows its new check no longer covers, and removing a key frees its rows`() {
        val own = OwnKeys().put(openAi)
        val textOnly = openAi.copy(capabilities = KeyCapabilities(scan = false, agent = AgentSupport.YES))
        val changed = own.put(textOnly)
        assertEquals(1, changed.keys.size)
        assertNull(changed.assignments[OwnKeySlot.SCAN_TRANSLATE])
        assertEquals(openAi.id, changed.assignments[OwnKeySlot.AGENT])
        assertEquals(OwnKeys(), own.remove(openAi.id))
    }
}
