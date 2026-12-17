package com.skeler.scanely.auth.presentation.viewmodel

import android.content.Context
import androidx.annotation.StringRes
import androidx.core.util.PatternsCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.skeler.scanely.R
import com.skeler.scanely.auth.domain.model.AuthUser
import com.skeler.scanely.auth.domain.repository.AuthRepository
import com.skeler.scanely.core.billing.EntitlementRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

private const val MIN_PASSWORD_LENGTH = 6

enum class AuthMode { SIGN_IN, SIGN_UP }

data class AuthUiState(
    val mode: AuthMode = AuthMode.SIGN_IN,
    val email: String = "",
    val password: String = "",
    val isLoading: Boolean = false,
    val error: String? = null,
    val info: String? = null,
    val emailChecked: Boolean = false
) {
    @get:StringRes
    val emailErrorRes: Int?
        get() {
            val address = email.trim()
            return when {
                address.endsWith("@gmail.con", ignoreCase = true) -> R.string.auth_val_gmail_typo
                !emailChecked -> null
                address.isEmpty() -> R.string.auth_val_email_required
                address.length > 254 || address.startsWith('.') || ".." in address || ".@" in address ||
                    !PatternsCompat.EMAIL_ADDRESS.matcher(address).matches() ->
                    R.string.auth_val_invalid_email
                else -> null
            }
        }

    val isPasswordValid: Boolean
        get() = password.length >= MIN_PASSWORD_LENGTH
}

@HiltViewModel
class AuthViewModel @Inject constructor(
    @param:ApplicationContext private val appContext: Context,
    private val authRepository: AuthRepository,
    private val entitlementRepository: EntitlementRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(AuthUiState())
    val uiState: StateFlow<AuthUiState> = _uiState.asStateFlow()

    val currentUser: StateFlow<AuthUser?> = authRepository.currentUser

    fun onEmailChange(value: String) =
        _uiState.update { it.copy(email = value, emailChecked = false, error = null, info = null) }

    fun onPasswordChange(value: String) =
        _uiState.update { it.copy(password = value, error = null) }

    fun toggleMode() = _uiState.update {
        it.copy(
            mode = if (it.mode == AuthMode.SIGN_IN) AuthMode.SIGN_UP else AuthMode.SIGN_IN,
            error = null,
            info = null
        )
    }

    fun consumeMessages() = _uiState.update { it.copy(error = null, info = null) }

    private fun validatedEmailState(): AuthUiState? {
        val state = _uiState.value
        if (state.isLoading) return null
        val checked = state.copy(emailChecked = true, error = null, info = null)
        if (checked.emailErrorRes == null) return checked
        _uiState.value = checked
        return null
    }

    fun submit() {
        val state = validatedEmailState() ?: return
        if (!state.isPasswordValid) {
            val message = appContext.resources.getQuantityString(
                R.plurals.auth_val_password_short,
                MIN_PASSWORD_LENGTH,
                MIN_PASSWORD_LENGTH
            )
            _uiState.update { it.copy(error = message, info = null) }
            return
        }
        launchAuth {
            when (state.mode) {
                AuthMode.SIGN_IN -> authRepository.signInWithEmail(state.email, state.password)
                AuthMode.SIGN_UP -> authRepository.signUpWithEmail(state.email, state.password)
            }
        }
    }

    fun signInWithGoogle(activityContext: Context) {
        launchAuth { authRepository.signInWithGoogle(activityContext) }
    }

    fun sendPasswordReset() {
        val state = validatedEmailState() ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null, info = null) }
            val result = authRepository.sendPasswordReset(state.email)
            _uiState.update {
                it.copy(
                    isLoading = false,
                    error = result.exceptionOrNull()?.message,
                    // Do not reveal whether this address has a password account.
                    info = appContext.getString(R.string.auth_reset_sent, state.email.trim())
                        .takeIf { _ -> result.isSuccess }
                )
            }
        }
    }

    fun signOut(activityContext: Context) {
        viewModelScope.launch { authRepository.signOut(activityContext) }
    }

    fun deleteAccount(activityContext: Context) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null, info = null) }
            val result = authRepository.deleteAccount(activityContext)
            _uiState.update {
                it.copy(
                    isLoading = false,
                    error = result.exceptionOrNull()?.message,
                    info = if (result.isSuccess) activityContext.getString(R.string.set_account_deleted) else null
                )
            }
        }
    }

    private fun launchAuth(block: suspend () -> Result<AuthUser>) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null, info = null) }
            val result = block()
            // Signing in under the "By continuing" notice is the acceptance; the server records which terms and when.
            if (result.isSuccess) entitlementRepository.acceptTerms(version = null)
            _uiState.update {
                it.copy(isLoading = false, error = result.exceptionOrNull()?.message)
            }
        }
    }
}
