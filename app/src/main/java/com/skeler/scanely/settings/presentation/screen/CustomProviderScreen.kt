@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.skeler.scanely.settings.presentation.screen

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.RemoveCircleOutline
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.skeler.scanely.R
import com.skeler.scanely.core.ai.OwnKeySlot
import com.skeler.scanely.core.ai.custom.AgentSupport
import com.skeler.scanely.core.ai.custom.AuthStyle
import com.skeler.scanely.core.ai.custom.CustomScanner
import com.skeler.scanely.core.ai.custom.EndpointUrl
import com.skeler.scanely.core.ai.custom.KeyCapabilities
import com.skeler.scanely.core.ai.custom.KeyProvider
import com.skeler.scanely.core.ai.custom.ProviderCredentials
import com.skeler.scanely.core.ai.custom.ProviderProtocol
import com.skeler.scanely.core.ai.custom.SavedKey
import com.skeler.scanely.navigation.LocalNavigator
import com.skeler.scanely.settings.presentation.viewmodel.CustomProviderUiState
import com.skeler.scanely.settings.presentation.viewmodel.CustomProviderViewModel
import com.skeler.scanely.ui.components.SettingsSectionHeader
import com.skeler.scanely.ui.components.rememberSyncedTextFieldState
import com.skeler.scanely.ui.components.secretSemantics

/**
 * "Your own AI": add a key the way Raycast's BYOK does it. Pick the provider, paste the key, test;
 * the test fetches the provider's models and says, per feature, whether this key can run it. Only
 * "Other" asks for an address, protocol and header.
 */
@Composable
fun CustomProviderScreen(
    viewModel: CustomProviderViewModel = hiltViewModel()
) {
    val navigator = LocalNavigator.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(state.message) {
        state.message?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.consumeMessage()
        }
    }

    Scaffold(
        containerColor = Color.Transparent,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.set_custom_endpoint_title), fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = { navigator.back() }) {
                        Icon(
                            Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.pdf_tools_back)
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Transparent,
                    scrolledContainerColor = Color.Transparent
                )
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
                .imePadding()
                .padding(horizontal = 16.dp),
            contentPadding = PaddingValues(bottom = 48.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (!state.isPro) item { ProRequiredCard() }

            if (state.needsReentry) item { Text(stringResource(R.string.ok_locked)) }
            if (state.isEditing) {
                item { IntroText() }
                item { ProviderTiles(state, viewModel) }
                item { KeyFields(state, viewModel) }
                state.failure?.let { failure -> item { FailureCard(message = failure.message) } }
                if (state.models.isNotEmpty()) item { ModelPicker(state, viewModel) }
                val capabilities = state.capabilities
                if (state.isVerified && capabilities != null) item { FeaturesCard(capabilities, state.agentOffered) }
                item { Actions(state, viewModel) }
            } else {
                item { SettingsSectionHeader(text = stringResource(R.string.ok_your_keys)) }
                items(state.own.keys, key = { it.id }) { key -> KeyCard(key, state, viewModel) }
                item {
                    OutlinedButton(onClick = { viewModel.openForm(null) }, enabled = state.isPro) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.ok_add_key))
                    }
                }
                item { AssignmentsCard(state, viewModel) }
            }
        }
    }
}

@Composable
private fun ProRequiredCard() {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest)
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            Icon(Icons.Rounded.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(12.dp))
            Text(
                stringResource(R.string.set_pro_required_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(6.dp))
            Text(
                stringResource(R.string.set_pro_required_message),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun IntroText() {
    Text(
        stringResource(R.string.ok_intro),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
private fun ProviderTiles(state: CustomProviderUiState, viewModel: CustomProviderViewModel) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SettingsSectionHeader(text = stringResource(R.string.ok_choose_provider))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            KeyProvider.entries.forEach { provider ->
                FilterChip(
                    selected = state.provider == provider,
                    onClick = {
                        viewModel.editForm(clearModels = true) {
                            if (provider == it.provider) it else ProviderCredentials.forProvider(provider)
                        }
                    },
                    enabled = state.canEdit,
                    label = { Text(providerLabel(provider)) }
                )
            }
        }
    }
}

@Composable
private fun providerLabel(provider: KeyProvider): String =
    if (provider.isCustom) stringResource(R.string.ok_provider_other) else provider.label

@Composable
private fun KeyFields(state: CustomProviderUiState, viewModel: CustomProviderViewModel) {
    var keyVisible by remember { mutableStateOf(false) }
    val uriHandler = LocalUriHandler.current
    val provider = state.provider
    val onKey: (String) -> Unit = { key -> viewModel.editForm(clearModels = true) { it.copy(apiKey = key) } }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (provider.isCustom) CustomEndpointFields(state, viewModel)

        // Keyed on the provider so switching tiles shows the new, empty key rather than the old one.
        androidx.compose.runtime.key(provider) {
            val keyField = rememberSyncedTextFieldState(state.credentials.apiKey, onKey, saveable = false)
            OutlinedSecureTextField(
                state = keyField,
                label = { Text(stringResource(R.string.ok_key_label, providerLabel(provider))) },
                enabled = state.canEdit,
                textObfuscationMode = if (keyVisible) {
                    TextObfuscationMode.Visible
                } else {
                    TextObfuscationMode.RevealLastTyped
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                trailingIcon = {
                    IconButton(onClick = { keyVisible = !keyVisible }) {
                        Icon(
                            if (keyVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                            contentDescription = stringResource(
                                if (keyVisible) R.string.cmp_hide_key else R.string.cmp_show_key
                            )
                        )
                    }
                },
                supportingText = { Text(stringResource(R.string.ok_key_route)) },
                modifier = Modifier.fillMaxWidth().secretSemantics(keyField, hidden = !keyVisible)
            )
        }

        provider.keyPage?.let { page ->
            TextButton(onClick = { uriHandler.openUri(page) }) {
                Text(stringResource(R.string.ok_get_key, provider.label))
                Spacer(Modifier.width(6.dp))
                Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
            }
        }
    }
}

/** "Other": everything a preset fills in, typed by hand. */
@Composable
private fun CustomEndpointFields(state: CustomProviderUiState, viewModel: CustomProviderViewModel) {
    val credentials = state.credentials
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SettingsSectionHeader(text = stringResource(R.string.set_section_protocol))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ProviderProtocol.entries.forEach { protocol ->
                FilterChip(
                    selected = credentials.protocol == protocol,
                    onClick = {
                        viewModel.editForm { it.copy(protocol = protocol, authStyle = protocol.defaultAuth) }
                    },
                    enabled = state.canEdit,
                    label = { Text(protocol.label) }
                )
            }
        }
        Text(
            text = stringResource(R.string.ok_other_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        OutlinedTextField(
            value = credentials.url,
            onValueChange = { url -> viewModel.editForm { it.copy(url = url) } },
            label = { Text(stringResource(R.string.set_endpoint_url_label)) },
            placeholder = { Text(urlPlaceholder(credentials.protocol)) },
            singleLine = true,
            enabled = state.canEdit,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
            supportingText = { Text(urlHint(credentials)) },
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = credentials.model,
            onValueChange = { model -> viewModel.editForm { it.copy(model = model) } },
            label = { Text(stringResource(R.string.set_model_label)) },
            singleLine = true,
            enabled = state.canEdit,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            supportingText = { Text(stringResource(R.string.set_model_hint)) },
            modifier = Modifier.fillMaxWidth()
        )
        AuthStylePicker(state, viewModel)
        if (credentials.authStyle == AuthStyle.CUSTOM) {
            OutlinedTextField(
                value = credentials.customAuthHeader,
                onValueChange = { header -> viewModel.editForm { it.copy(customAuthHeader = header) } },
                label = { Text(stringResource(R.string.set_header_name_label)) },
                placeholder = { Text("x-api-key") },
                singleLine = true,
                enabled = state.canEdit,
                supportingText = { Text(stringResource(R.string.set_header_name_hint)) },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun urlHint(credentials: ProviderCredentials): String = when {
    EndpointUrl.normalize(credentials.url)?.startsWith("http://") == true -> stringResource(R.string.ok_http_warning)
    EndpointUrl.looksLikeCloudflare(credentials.url) -> stringResource(R.string.set_endpoint_hint_cloudflare)
    credentials.protocol == ProviderProtocol.OPENAI -> stringResource(R.string.set_endpoint_hint_openai)
    credentials.protocol == ProviderProtocol.ANTHROPIC -> stringResource(R.string.set_endpoint_hint_anthropic)
    else -> stringResource(R.string.set_endpoint_hint_gemini)
}

@Composable
private fun AuthStylePicker(state: CustomProviderUiState, viewModel: CustomProviderViewModel) {
    var expanded by remember { mutableStateOf(false) }
    Column {
        Text(
            text = stringResource(R.string.set_auth_style_label),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        TextButton(onClick = { expanded = true }, enabled = state.canEdit) { Text(state.credentials.authStyle.label) }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            AuthStyle.entries.forEach { style ->
                DropdownMenuItem(
                    text = { Text(style.label) },
                    onClick = {
                        viewModel.editForm { it.copy(authStyle = style) }
                        expanded = false
                    }
                )
            }
        }
    }
}

@Composable
private fun ModelPicker(state: CustomProviderUiState, viewModel: CustomProviderViewModel) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedTextField(
            value = state.credentials.model,
            onValueChange = {},
            readOnly = true,
            label = { Text(stringResource(R.string.set_model_label)) },
            trailingIcon = { Icon(Icons.Rounded.ArrowDropDown, contentDescription = null) },
            supportingText = { Text(stringResource(R.string.ok_model_hint)) },
            modifier = Modifier.fillMaxWidth()
        )
        // A read-only field swallows taps; this covers it so the whole field opens the list.
        Box(
            Modifier
                .matchParentSize()
                .clickable(enabled = state.canEdit) { expanded = true }
        )
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.heightIn(max = 360.dp)
        ) {
            state.models.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option.id) },
                    onClick = {
                        expanded = false
                        viewModel.chooseModel(option.id)
                    }
                )
            }
        }
    }
}

@Composable
private fun KeyCard(key: SavedKey, state: CustomProviderUiState, viewModel: CustomProviderViewModel) {
    val credentials = key.credentials
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
    ) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        providerLabel(credentials.provider),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        "${maskKey(credentials.apiKey)} · ${credentials.model}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = key.enabled,
                    onCheckedChange = { viewModel.setEnabled(key.id, it) },
                    enabled = state.canSwitch(key)
                )
            }
            if (EndpointUrl.normalize(credentials.url)?.startsWith("http://") == true) {
                Text(stringResource(R.string.ok_http_warning), style = MaterialTheme.typography.bodySmall)
            }
            if (key.capabilities.agent == AgentSupport.NOT_PUBLIC) {
                Text(stringResource(R.string.ok_local_only), style = MaterialTheme.typography.bodySmall)
            }
            Row {
                TextButton(onClick = { viewModel.openForm(key.id) }, enabled = state.isPro) {
                    Text(stringResource(R.string.ok_change_key))
                }
                TextButton(onClick = { viewModel.remove(key.id) }) { Text(stringResource(R.string.ok_remove_key)) }
            }
        }
    }
}

/** "What each feature uses": one row per slot, each choosing a key checked for it or Scanly credits. */
@Composable
private fun AssignmentsCard(state: CustomProviderUiState, viewModel: CustomProviderViewModel) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
    ) {
        Column(Modifier.padding(vertical = 8.dp)) {
            SettingsSectionHeader(
                text = stringResource(R.string.ok_assign_title),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
            )
            OwnKeySlot.entries.filter { it != OwnKeySlot.AGENT || state.agentOffered }.forEachIndexed { index, slot ->
                if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                SlotRow(slot, state, viewModel)
            }
        }
    }
}

@Composable
private fun SlotRow(slot: OwnKeySlot, state: CustomProviderUiState, viewModel: CustomProviderViewModel) {
    var expanded by remember { mutableStateOf(false) }
    val choices = state.choicesFor(slot)
    val assigned = state.own.key(state.own.assignments[slot])
    val scanly = stringResource(R.string.ok_scanly_credits)
    val needsServer = slot != OwnKeySlot.SCAN_TRANSLATE && assigned?.enabled == true
    val consent = assigned?.serverConsent?.get(slot)
    val note = when {
        assigned == null && choices.isEmpty() -> stringResource(R.string.ok_no_key_for_slot)
        assigned == null -> stringResource(R.string.ok_audio_scanly)
        !assigned.enabled -> stringResource(R.string.ok_key_off)
        needsServer && consent == null -> stringResource(R.string.ok_consent_pending)
        needsServer && consent == false -> stringResource(R.string.ok_consent_off)
        else -> stringResource(R.string.ok_uses_key)
    }
    val active = assigned?.enabled == true && (!needsServer || consent == true)
    Box {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(enabled = choices.isNotEmpty() && state.isPro) { expanded = true }
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                if (active) Icons.Rounded.CheckCircle else Icons.Rounded.RemoveCircleOutline,
                contentDescription = null,
                tint = if (active) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(slotTitle(slot), style = MaterialTheme.typography.bodyLarge)
                Text(
                    assigned?.let { keyLabel(it, slot) } ?: scanly,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    note,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (choices.isNotEmpty()) Icon(Icons.Rounded.ArrowDropDown, contentDescription = null)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text(scanly) },
                onClick = {
                    expanded = false
                    viewModel.assign(slot, null)
                }
            )
            choices.forEach { key ->
                DropdownMenuItem(
                    text = { Text(keyLabel(key, slot)) },
                    onClick = {
                        expanded = false
                        viewModel.assign(slot, key.id)
                    }
                )
            }
        }
    }
    if (needsServer && state.isPro) {
        Column(Modifier.padding(horizontal = 16.dp)) {
            if (consent != true) {
                val provider = assigned.credentials
                val destination = if (provider.provider.isCustom) {
                    EndpointUrl.hostOf(EndpointUrl.normalize(provider.url).orEmpty())
                } else {
                    provider.provider.label
                }
                Text(
                    stringResource(R.string.ok_consent_notice, slotTitle(slot), destination),
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            Row {
                if (consent != false) {
                    val refuse = if (consent == true) R.string.ok_consent_stop else R.string.ok_consent_decline
                    TextButton(onClick = { viewModel.setServerConsent(assigned, slot, false) }) {
                        Text(stringResource(refuse))
                    }
                }
                if (consent != true) {
                    TextButton(onClick = { viewModel.setServerConsent(assigned, slot, true) }) {
                        Text(stringResource(R.string.ok_consent_allow))
                    }
                }
            }
        }
    }
}

@Composable
private fun slotTitle(slot: OwnKeySlot): String = stringResource(
    when (slot) {
        OwnKeySlot.SCAN_TRANSLATE -> R.string.ok_feature_scan
        OwnKeySlot.AGENT -> R.string.ok_feature_agent
        OwnKeySlot.AUDIO -> R.string.ok_feature_audio
    }
)

/** "xAI · grok-4": the model that runs [slot] on this key, which for audio is its speech-to-text model. */
@Composable
private fun keyLabel(key: SavedKey, slot: OwnKeySlot): String {
    val provider = key.credentials.provider
    val model = if (slot == OwnKeySlot.AUDIO) provider.speech?.model ?: key.credentials.model else key.credentials.model
    return "${providerLabel(provider)} · $model"
}

/** "sk-…f3a": enough to tell keys apart, never enough to use one. */
private fun maskKey(key: String): String {
    val trimmed = key.trim()
    if (trimmed.length <= MASK_VISIBLE * 2) return "••••"
    return "${trimmed.take(MASK_VISIBLE)}…${trimmed.takeLast(MASK_VISIBLE)}"
}

private const val MASK_VISIBLE = 3

/** One row per feature: whether it runs on this key, and if not, why it uses Scanly credits. */
@Composable
private fun FeaturesCard(capabilities: KeyCapabilities, agentOffered: Boolean) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
    ) {
        Column(Modifier.padding(vertical = 8.dp)) {
            SettingsSectionHeader(
                text = stringResource(R.string.ok_features_title),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
            )
            FeatureRow(
                title = stringResource(R.string.ok_feature_scan),
                usesKey = capabilities.scan,
                note = stringResource(if (capabilities.scan) R.string.ok_uses_key else R.string.ok_scan_no_images)
            )
            if (agentOffered) {
                HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                FeatureRow(
                    title = stringResource(R.string.ok_feature_agent),
                    usesKey = capabilities.agent == AgentSupport.YES,
                    note = stringResource(
                        when (capabilities.agent) {
                            AgentSupport.YES -> R.string.ok_consent_pending
                            AgentSupport.NO_TOOLS -> R.string.ok_agent_no_tools
                            AgentSupport.NOT_PUBLIC -> R.string.ok_agent_not_public
                        }
                    )
                )
            }
            HorizontalDivider(Modifier.padding(horizontal = 16.dp))
            val audioNote = if (capabilities.audio) R.string.ok_consent_pending else R.string.ok_audio_no_speech
            FeatureRow(
                title = stringResource(R.string.ok_feature_audio),
                usesKey = capabilities.audio,
                note = stringResource(audioNote)
            )
            Text(
                pluralStringResource(
                    R.plurals.set_custom_intro_pdf_pages,
                    CustomScanner.MAX_PAGES,
                    CustomScanner.MAX_PAGES
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            )
        }
    }
}

@Composable
private fun FeatureRow(title: String, usesKey: Boolean, note: String) {
    Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.Top) {
        Icon(
            if (usesKey) Icons.Rounded.CheckCircle else Icons.Rounded.RemoveCircleOutline,
            contentDescription = null,
            tint = if (usesKey) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(12.dp))
        Column {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun FailureCard(message: String) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
    ) {
        Row(modifier = Modifier.padding(16.dp)) {
            Icon(
                Icons.Rounded.ErrorOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(12.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer
            )
        }
    }
}

@Composable
private fun Actions(state: CustomProviderUiState, viewModel: CustomProviderViewModel) {
    Column {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(
                onClick = viewModel::testConnection,
                enabled = state.canTest,
                modifier = Modifier.weight(1f)
            ) {
                if (state.isTesting) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.set_testing))
                } else {
                    Text(stringResource(R.string.ok_test))
                }
            }
            Button(onClick = viewModel::save, enabled = state.canSave, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.pdf_tool_save))
            }
        }
        if (state.own.keys.isNotEmpty()) {
            TextButton(onClick = viewModel::closeForm) { Text(stringResource(R.string.ok_cancel_change)) }
        }
    }
}

private fun urlPlaceholder(protocol: ProviderProtocol): String = when (protocol) {
    ProviderProtocol.OPENAI -> "http://192.168.1.20:11434/v1/chat/completions"
    ProviderProtocol.ANTHROPIC -> "https://api.anthropic.com/v1/messages"
    ProviderProtocol.GEMINI -> "https://generativelanguage.googleapis.com"
}
