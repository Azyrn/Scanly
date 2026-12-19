package com.skeler.scanely.auth

import com.skeler.scanely.R
import com.skeler.scanely.auth.domain.repository.AuthRepository
import com.skeler.scanely.auth.presentation.viewmodel.AuthUiState
import com.skeler.scanely.auth.presentation.viewmodel.AuthViewModel
import com.skeler.scanely.core.billing.EntitlementRepository
import com.skeler.scanely.testing.EnglishStrings
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoMoreInteractions
import org.mockito.Mockito.`when`

class AuthEmailValidationTest {
    private val auth = mock(AuthRepository::class.java).also {
        `when`(it.currentUser).thenReturn(MutableStateFlow(null))
    }
    private val viewModel = AuthViewModel(EnglishStrings.context(), auth, mock(EntitlementRepository::class.java))

    @Test fun `Gmail typo is flagged immediately and never submitted or autocorrected`() {
        viewModel.onEmailChange(" @Gmail.Con ")
        assertEquals(R.string.auth_val_gmail_typo, viewModel.uiState.value.emailErrorRes)
        viewModel.sendPasswordReset()
        viewModel.onPasswordChange("password")
        viewModel.submit()
        viewModel.toggleMode()
        viewModel.submit()
        assertEquals(" @Gmail.Con ", viewModel.uiState.value.email)
        verify(auth).currentUser
        verifyNoMoreInteractions(auth)

        viewModel.onEmailChange("reader@example.com")
        assertNull(viewModel.uiState.value.emailErrorRes)
    }

    @Test fun `reset distinguishes missing and malformed addresses without interrupting typing`() {
        viewModel.sendPasswordReset()
        assertEquals(R.string.auth_val_email_required, viewModel.uiState.value.emailErrorRes)
        for (email in listOf("reader@", "reader.example.com", "a..b@example.com", ".reader@example.org", "a.@example.com")) {
            viewModel.onEmailChange(email)
            assertNull(viewModel.uiState.value.emailErrorRes)
            viewModel.sendPasswordReset()
            assertEquals(email, R.string.auth_val_invalid_email, viewModel.uiState.value.emailErrorRes)
        }
        viewModel.onEmailChange("reader+tag@example.org")
        assertNull(viewModel.uiState.value.emailErrorRes)
    }

    @Test fun `valid addresses pass the format check`() {
        for (email in listOf(" Reader@Example.Com ", "reader+tag@example.org", "a@example.com")) {
            assertNull(email, AuthUiState(email = email, emailChecked = true).emailErrorRes)
        }
    }
}
