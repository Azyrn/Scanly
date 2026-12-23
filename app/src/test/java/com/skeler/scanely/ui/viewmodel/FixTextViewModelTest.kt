package com.skeler.scanely.ui.viewmodel

import androidx.lifecycle.viewModelScope
import com.skeler.scanely.core.ai.AiResult
import com.skeler.scanely.core.ai.GenerativeAiService
import com.skeler.scanely.core.billing.EntitlementRepository
import com.skeler.scanely.core.text.FixedText
import com.skeler.scanely.core.text.TextFix
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.mock
import org.mockito.Mockito.timeout
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import kotlin.coroutines.intrinsics.COROUTINE_SUSPENDED

@OptIn(ExperimentalCoroutinesApi::class)
class FixTextViewModelTest {
    private val service = mock(GenerativeAiService::class.java)
    private lateinit var vm: FixTextViewModel
    private var text = "Tbe cat"
    private val replace: (FixedText) -> () -> Unit = { fixed ->
        val before = text
        text = fixed.text
        val undo = { text = before }
        undo
    }

    @Before fun setup() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        vm = FixTextViewModel(service, mock(EntitlementRepository::class.java))
    }

    @After fun cleanup() {
        vm.viewModelScope.cancel()
        Dispatchers.resetMain()
    }

    private fun fixAndAwait(answer: AiResult, state: (FixTextState) -> Boolean) = runBlocking {
        `when`(service.fixText("1|Tbe cat")).thenReturn(answer)
        vm.fix(text, replace)
        withTimeout(5_000) { vm.state.first(state) }
    }

    @Test fun `corrections go into the text, are listed, and undo takes them back`() {
        val done = fixAndAwait(AiResult.Success("""[1,"Tbe","The"]""")) { it is FixTextState.Fixed }
        assertEquals(FixTextState.Fixed(listOf(TextFix(1, "Tbe", "The"))), done)
        assertEquals("The cat", text)
        vm.undo()
        assertEquals("Tbe cat", text)
        assertEquals(FixTextState.Idle, vm.state.value)
    }

    @Test fun `closing the list keeps the corrections`() {
        fixAndAwait(AiResult.Success("""[1,"Tbe","The"]""")) { it is FixTextState.Fixed }
        vm.dismiss()
        vm.undo()
        assertEquals("The cat", text)
    }

    @Test fun `nothing broken and a failure leave the text alone`() {
        fixAndAwait(AiResult.Success("[]")) { it == FixTextState.NothingBroken }
        fixAndAwait(AiResult.Error("No connection")) { it == FixTextState.Failed("No connection") }
        assertEquals("Tbe cat", text)
    }

    @Test fun `a plan refusal opens the paywall instead of an error`() {
        val refusal = AiResult.Error("Used up", code = "format_not_in_plan")
        fixAndAwait(refusal) { it == FixTextState.Idle }
        assertEquals(refusal, vm.upgrade.value)
        vm.consumeUpgrade()
        assertNull(vm.upgrade.value)
    }

    @Test fun `a double tap is one paid call, and cancelling drops its answer`() = runBlocking {
        doAnswer { COROUTINE_SUSPENDED }.`when`(service).fixText("1|Tbe cat")
        repeat(2) { vm.fix(text, replace) }
        withTimeout(5_000) { vm.state.first { it == FixTextState.Running } }
        verify(service, timeout(5_000).times(1)).fixText("1|Tbe cat")
        vm.dismiss()
        assertEquals(FixTextState.Idle, vm.state.value)
        assertEquals("Tbe cat", text)
    }

    @Test fun `a page with no words is answered without a call`() = runBlocking {
        vm.fix("12.50\n\n---", replace)
        withTimeout(5_000) { vm.state.first { it == FixTextState.NothingBroken } }
        verifyNoInteractions(service)
    }
}
