package com.skeler.scanely.settings.presentation.viewmodel

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.skeler.scanely.R
import com.skeler.scanely.core.ai.FeatureSwitches
import com.skeler.scanely.core.ai.OwnKeySlot
import com.skeler.scanely.core.ai.custom.ConnectionFailure
import com.skeler.scanely.core.ai.custom.ConnectionTestResult
import com.skeler.scanely.core.ai.custom.CustomProviderTester
import com.skeler.scanely.core.ai.custom.EndpointSettings
import com.skeler.scanely.core.ai.custom.KeyCapabilities
import com.skeler.scanely.core.ai.custom.KeyProvider
import com.skeler.scanely.core.ai.custom.ModelListResult
import com.skeler.scanely.core.ai.custom.ModelOption
import com.skeler.scanely.core.ai.custom.OwnKeys
import com.skeler.scanely.core.ai.custom.ProviderCredentials
import com.skeler.scanely.core.ai.custom.SavedKey
import com.skeler.scanely.core.ai.custom.covers
import com.skeler.scanely.core.billing.ProEntitlementGate
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException
import javax.inject.Inject

data class CustomProviderUiState(
    val isPro: Boolean = false,
    val needsReentry: Boolean = false,
    /** Document Agent is offered (FeatureSwitches.documentAgentOffered); while it is not, its row is left out. */
    val agentOffered: Boolean = false,
    val own: OwnKeys = OwnKeys(),
    /** True while the add-key form is open: no key yet, "Add a key", or "Change" on one. */
    val isEditing: Boolean = false,
    /** The key "Change" opened, or null for a new one. */
    val editingId: String? = null,
    val credentials: ProviderCredentials = ProviderCredentials.forProvider(KeyProvider.OPENAI),
    val models: List<ModelOption> = emptyList(),
    val isTesting: Boolean = false,
    val failure: ConnectionFailure? = null,
    val message: String? = null,
    /** Credentials validated by the latest successful check, and what that check found. */
    val verifiedFor: ProviderCredentials? = null,
    val capabilities: KeyCapabilities? = null
) {
    val provider: KeyProvider get() = credentials.provider

    val isVerified: Boolean get() = verifiedFor != null && verifiedFor == credentials

    val canSave: Boolean get() = isPro && isVerified && !isTesting

    /** A preset needs only the key: the model comes from the list the test fetches. */
    val canTest: Boolean
        get() = isPro && !isTesting && credentials.apiKey.isNotBlank() &&
            (!provider.isCustom || credentials.isComplete)

    val canEdit: Boolean get() = isPro && !isTesting

    /**
     * A key's switch. Works for a key that is on even without Pro: with Pro unconfirmed every AI
     * request on it is refused (ai_err_custom_needs_pro), and this is where that message sends them.
     */
    fun canSwitch(key: SavedKey): Boolean = isPro || key.enabled

    /** The keys a feature's row can choose: every key checked for it. */
    fun choicesFor(slot: OwnKeySlot): List<SavedKey> = own.keys.filter { it.capabilities.covers(slot) }
}

@HiltViewModel
class CustomProviderViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val settings: EndpointSettings,
    private val tester: CustomProviderTester,
    proEntitlementGate: ProEntitlementGate,
    featureSwitches: FeatureSwitches
) : ViewModel() {

    private val _state = MutableStateFlow(CustomProviderUiState())
    val state: StateFlow<CustomProviderUiState> = _state.asStateFlow()

    private var testJob: Job? = null
    private var owner: String? = null
    private var loaded = false

    init {
        viewModelScope.launch {
            settings.accountKeys.collect { account ->
                val changed = owner != account.uid
                if (changed) {
                    owner = account.uid
                    closeForm()
                }
                // With no key yet, the screen opens straight on the form, signed in or not.
                val opening = !loaded || changed
                loaded = true
                _state.update {
                    it.copy(
                        own = account.own,
                        needsReentry = account.needsReentry,
                        isEditing = it.isEditing || (opening && account.own.keys.isEmpty())
                    )
                }
            }
        }
        viewModelScope.launch {
            proEntitlementGate.isPro.collect { isPro -> _state.update { it.copy(isPro = isPro) } }
        }
        viewModelScope.launch {
            featureSwitches.documentAgentOffered.collect { on -> _state.update { it.copy(agentOffered = on) } }
        }
        viewModelScope.launch { featureSwitches.refresh() }
    }

    /**
     * The form's credentials, changed. [clearModels] when the provider or key changes: the model
     * list belongs to the key it was fetched with.
     */
    fun editForm(clearModels: Boolean = false, transform: (ProviderCredentials) -> ProviderCredentials) {
        _state.update {
            if (!it.canEdit) return@update it
            it.copy(
                credentials = transform(it.credentials),
                models = if (clearModels) emptyList() else it.models,
                failure = null,
                message = null
            )
        }
    }

    /** Picking a model from the list re-checks it at once: each model can do different things. */
    fun chooseModel(value: String) {
        editForm { it.copy(model = value) }
        if (!_state.value.provider.isCustom) testConnection()
    }

    /**
     * For a preset: fetch the models (which proves the key), keep the chosen one or take the best,
     * then check what it can do. For "Other": check the typed address and model directly.
     */
    fun testConnection() {
        if (!_state.value.canTest) return
        _state.update { it.copy(isTesting = true, failure = null, message = null) }
        testJob?.cancel()
        testJob = viewModelScope.launch {
            val credentials = withListedModel(_state.value.credentials) ?: return@launch
            when (val result = tester.test(credentials)) {
                is ConnectionTestResult.Success -> _state.update { current ->
                    if (current.credentials != credentials) return@update current.copy(isTesting = false)
                    current.copy(
                        isTesting = false,
                        verifiedFor = credentials,
                        capabilities = result.capabilities,
                        failure = null
                    )
                }
                is ConnectionTestResult.Failure -> finish(credentials, result.failure)
            }
        }
    }

    /** A preset's credentials with a model from its list, or null after reporting why there is none. */
    private suspend fun withListedModel(credentials: ProviderCredentials): ProviderCredentials? {
        if (credentials.provider.isCustom) return credentials
        val listed = tester.listModels(credentials)
        if (listed is ModelListResult.Failure) return null.also { finish(credentials, listed.failure) }
        val models = (listed as ModelListResult.Success).models
        val model = credentials.model.takeIf { chosen -> models.any { it.id == chosen } } ?: models.firstOrNull()?.id
        if (model == null) return null.also { finish(credentials, ConnectionFailure.EmptyModel) }
        val chosen = credentials.copy(model = model)
        _state.update { it.copy(credentials = chosen, models = models) }
        return chosen
    }

    private fun finish(credentials: ProviderCredentials, failure: ConnectionFailure) {
        _state.update { current ->
            // A result for credentials changed while the request was in flight answers nothing.
            if (current.credentials != credentials) return@update current.copy(isTesting = false)
            current.copy(isTesting = false, verifiedFor = null, capabilities = null, failure = failure)
        }
    }

    /** Saves the checked key: it takes every feature it can run that is still on Scanly credits. */
    fun save() {
        val current = _state.value
        if (!current.canSave) return
        val key = SavedKey(credentials = current.credentials, capabilities = current.capabilities ?: KeyCapabilities())
            .let { fresh ->
                val old = current.own.key(current.editingId) ?: return@let fresh
                val consent = if (old.credentials == fresh.credentials) old.serverConsent else emptyMap()
                fresh.copy(id = old.id, serverConsent = consent)
            }
        write(R.string.ok_key_saved) { it.put(key) }
        closeForm()
    }

    /** A key's switch. Off keeps the key and its rows; they use Scanly credits until it is on again. */
    fun setEnabled(id: String, enabled: Boolean) {
        val key = _state.value.own.key(id) ?: return
        if (!_state.value.canSwitch(key) || (enabled && !_state.value.isPro)) return
        write { it.setEnabled(id, enabled) }
    }

    /** One feature's row: a key checked for it, or null for Scanly credits. */
    fun assign(slot: OwnKeySlot, id: String?) {
        if (!_state.value.isPro && id != null) return
        write { it.assign(slot, id) }
    }

    fun setServerConsent(key: SavedKey, slot: OwnKeySlot, allow: Boolean) {
        if (slot == OwnKeySlot.SCAN_TRANSLATE || !_state.value.isPro) return
        write { own ->
            val updated = key.copy(serverConsent = key.serverConsent + (slot to allow))
            own.copy(keys = own.keys.map { if (it == key) updated else it })
        }
    }

    fun remove(id: String) {
        write(R.string.cp_removed) { it.remove(id) }
    }

    /** "Add a key" (null) or "Change" on [id]: the form, filled from that key. */
    fun openForm(id: String?) {
        testJob?.cancel()
        val key = _state.value.own.key(id)
        _state.update {
            it.copy(
                isEditing = true,
                editingId = key?.id,
                credentials = key?.credentials ?: ProviderCredentials.forProvider(KeyProvider.OPENAI),
                verifiedFor = null,
                capabilities = null,
                models = emptyList(),
                isTesting = false,
                failure = null
            )
        }
    }

    fun closeForm() {
        testJob?.cancel()
        _state.update {
            CustomProviderUiState(
                isPro = it.isPro,
                agentOffered = it.agentOffered,
                own = it.own,
                needsReentry = it.needsReentry,
                message = it.message
            )
        }
    }

    private fun write(done: Int? = null, transform: (OwnKeys) -> OwnKeys) {
        val uid = owner
        // Keys belong to an account; a licence-key Pro user can reach the form signed out.
        if (uid == null) {
            _state.update { it.copy(message = context.getString(R.string.auth_err_sign_in_first)) }
            return
        }
        viewModelScope.launch {
            val message = try {
                settings.update(uid, transform)
                done?.let(context::getString)
            } catch (_: IOException) {
                context.getString(R.string.cp_storage_unavailable)
            }
            message?.let { text -> _state.update { it.copy(message = text) } }
        }
    }

    fun consumeMessage() {
        _state.update { it.copy(message = null) }
    }
}
