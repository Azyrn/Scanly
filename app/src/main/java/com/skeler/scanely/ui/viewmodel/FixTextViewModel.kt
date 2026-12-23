package com.skeler.scanely.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.skeler.scanely.core.ai.AiResult
import com.skeler.scanely.core.ai.GenerativeAiService
import com.skeler.scanely.core.billing.EntitlementRepository
import com.skeler.scanely.core.text.FixedText
import com.skeler.scanely.core.text.TextFix
import com.skeler.scanely.core.text.TextFixes
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

sealed interface FixTextState {
    data object Idle : FixTextState
    data object Running : FixTextState
    data class Fixed(val fixes: List<TextFix>) : FixTextState
    data object NothingBroken : FixTextState
    data class Failed(val message: String) : FixTextState
}

/** "Fix broken text" on one results screen: scoped to it, so leaving the screen ends the run. */
@HiltViewModel
class FixTextViewModel @Inject constructor(
    private val aiService: GenerativeAiService,
    private val entitlementRepository: EntitlementRepository
) : ViewModel() {

    private val _state = MutableStateFlow<FixTextState>(FixTextState.Idle)
    val state: StateFlow<FixTextState> = _state.asStateFlow()

    private val _upgrade = MutableStateFlow<AiResult.Error?>(null)

    /** Set when only a bigger plan can run the fix, so the screen opens the paywall with the reason. */
    val upgrade: StateFlow<AiResult.Error?> = _upgrade.asStateFlow()

    private var job: Job? = null
    private var undoFix: (() -> Unit)? = null

    /** Corrects [source] and hands the result to [replace], which returns how to take it back. */
    fun fix(source: String, replace: (FixedText) -> () -> Unit) {
        if (_state.value == FixTextState.Running) return
        dismiss()
        _state.value = FixTextState.Running
        job = viewModelScope.launch {
            val numbered = withContext(Dispatchers.Default) { TextFixes.numbered(source) }
            val answer = if (numbered.isEmpty()) AiResult.Success("[]") else aiService.fixText(numbered)
            when (answer) {
                is AiResult.Success -> publish(source, answer.text, replace)
                is AiResult.Error -> {
                    _upgrade.value = answer.takeIf { it.isUpgradePath }
                    _state.value =
                        if (answer.isUpgradePath) FixTextState.Idle else FixTextState.Failed(answer.message)
                }
            }
        }
    }

    private suspend fun publish(source: String, answer: String, replace: (FixedText) -> () -> Unit) {
        val fixed = withContext(Dispatchers.Default) { TextFixes.apply(source, answer) }
        entitlementRepository.refresh()
        if (fixed.fixes.isEmpty()) {
            _state.value = FixTextState.NothingBroken
            delay(NOTHING_BROKEN_MS)
            _state.value = FixTextState.Idle
        } else {
            undoFix = replace(fixed)
            _state.value = FixTextState.Fixed(fixed.fixes)
        }
    }

    fun undo() {
        val takeBack = undoFix
        dismiss()
        takeBack?.invoke()
    }

    /** Stops a run in progress, or clears its outcome; the text stays as it is. */
    fun dismiss() {
        job?.cancel()
        job = null
        undoFix = null
        _state.value = FixTextState.Idle
    }

    fun consumeUpgrade() {
        _upgrade.value = null
    }

    private companion object {
        const val NOTHING_BROKEN_MS = 3_000L
    }
}
