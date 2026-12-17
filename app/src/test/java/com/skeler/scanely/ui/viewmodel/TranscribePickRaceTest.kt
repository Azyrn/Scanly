package com.skeler.scanely.ui.viewmodel

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import com.skeler.scanely.core.billing.EntitlementRepository
import com.skeler.scanely.core.transcribe.AudioPreparer
import com.skeler.scanely.core.transcribe.AudioRecorder
import com.skeler.scanely.core.transcribe.TranscriptStore
import com.skeler.scanely.core.transcribe.TranscriptionPrefs
import com.skeler.scanely.core.transcribe.TranscriptionRunner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.Mockito.mock
import java.util.Collections

/** The picked file's name is read off the main thread, and only the latest pick lands. */
@OptIn(ExperimentalCoroutinesApi::class)
class TranscribePickRaceTest {
    private val slow: Uri = mock(Uri::class.java)
    private val fast: Uri = mock(Uri::class.java)
    private val queries = Collections.synchronizedList(mutableListOf<Pair<Uri, Thread>>())

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel(): TranscribeViewModel {
        val resolver = mock(ContentResolver::class.java) { call ->
            if (call.method.name == "query") {
                val uri = call.arguments[0] as Uri
                queries += uri to Thread.currentThread()
                if (uri === slow) Thread.sleep(SLOW_MS)
            }
            null
        }
        val context = mock(Context::class.java) { call ->
            when (call.method.name) {
                "getContentResolver" -> resolver
                "getString" -> "Audio"
                else -> null
            }
        }
        val preparer = mock(AudioPreparer::class.java) { call ->
            if (call.method.name == "probe") AudioPreparer.Probe(1_000, 1, null, false) else null
        }
        val runner = mock(TranscriptionRunner::class.java) { call ->
            if (call.method.name == "getState") MutableStateFlow(TranscriptionRunner.State.Idle) else null
        }
        val recorder = mock(AudioRecorder::class.java) { call ->
            if (call.method.name == "getState") MutableStateFlow(AudioRecorder.State.Idle) else null
        }
        val prefs = mock(TranscriptionPrefs::class.java) { call ->
            if (call.method.name == "getSaved") emptyFlow<Any>() else null
        }
        val store = mock(TranscriptStore::class.java) { call ->
            if (call.method.name == "getSummaries") MutableStateFlow(emptyList<Any>()) else null
        }
        val entitlements = mock(EntitlementRepository::class.java) { call ->
            if (call.method.name == "getEntitlement") MutableStateFlow(null) else null
        }
        val ai = mock(com.skeler.scanely.core.ai.GenerativeAiService::class.java) { false }
        return TranscribeViewModel(context, ai, runner, recorder, preparer, prefs, store, entitlements)
    }

    private fun pendingSource(vm: TranscribeViewModel): TranscriptionRunner.Source.Picked? {
        val local = TranscribeViewModel::class.java.getDeclaredField("local").apply { isAccessible = true }
            .get(vm) as MutableStateFlow<*>
        val state = local.value ?: return null
        val pending = state.javaClass.getDeclaredMethod("getPending").apply { isAccessible = true }
            .invoke(state) as PendingAudio? ?: return null
        return pending.source as TranscriptionRunner.Source.Picked
    }

    @Test
    fun `a slow name for an earlier pick never replaces the latest pick`() {
        val vm = viewModel()
        vm.onFilePicked(slow)
        vm.onFilePicked(fast)
        // Past the slow lookup, so a late answer would already have landed; then up to 5 s under load.
        Thread.sleep(SLOW_MS * 2)
        val deadline = System.currentTimeMillis() + 5_000
        while (pendingSource(vm)?.uri !== fast && System.currentTimeMillis() < deadline) Thread.sleep(20)
        val source = pendingSource(vm)
        assertTrue("latest pick pending", source?.uri === fast)
        // No provider name: the default title still stands in.
        assertEquals("Audio", source?.title)
        // The superseded pick is queried at most once (not at all when cancelled before its lookup
        // starts, as happens under load); the latest exactly once.
        assertTrue("the superseded pick is queried at most once", queries.count { it.first === slow } <= 1)
        assertEquals("the latest pick is queried once", 1, queries.count { it.first === fast })
        // Compared as threads: coroutine debug mode renames them ("Test worker @coroutine#6").
        val caller = Thread.currentThread()
        assertTrue("queried off the caller's thread", queries.none { it.second === caller })
    }

    private companion object {
        const val SLOW_MS = 400L
    }
}
