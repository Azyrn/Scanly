package com.skeler.scanely.core.ai

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import com.skeler.scanely.R
import com.skeler.scanely.core.ai.custom.CustomProviderConfig
import com.skeler.scanely.core.ai.custom.CustomProviderResolver
import com.skeler.scanely.core.ai.custom.CustomScanResult
import com.skeler.scanely.core.ai.custom.CustomScanner
import com.skeler.scanely.core.ai.custom.EndpointChoice
import com.skeler.scanely.core.ai.custom.OwnSttDto
import com.skeler.scanely.core.network.NetworkObserver
import com.skeler.scanely.core.text.MarkdownParser
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

const val AI_PROVIDER_NAME = "Scanly AI"

// One class on purpose: AiFeatureRoutingTest reads every AI entry point, and its routing, from this surface.
@Suppress("TooManyFunctions", "LargeClass")
@Singleton
class GenerativeAiService @Inject internal constructor(
    @param:ApplicationContext private val context: Context,
    private val payloadFactory: PayloadFactory,
    private val client: BackendClient,
    private val executor: BackendExecutor,
    private val networkObserver: NetworkObserver,
    private val customProviderResolver: CustomProviderResolver,
    private val customScanner: CustomScanner,
    private val extractionCatalog: ExtractionCatalog,
    private val designStore: DesignStore,
    private val entitlementRepository: com.skeler.scanely.core.billing.EntitlementRepository
) {
    /**
     * The one place that decides between the user's endpoint and Scanly's backend.
     *
     * Every entry point below goes through this, and none of them re-decides: a routing `if` left
     * out of a call site is invisible there. See [AiFeature].
     */
    private suspend fun <T> route(
        feature: AiFeature,
        onCustomEndpoint: suspend (CustomProviderConfig) -> T,
        onScanlyBackend: suspend () -> T,
        onRefused: suspend (AiResult.Error) -> T
    ): T {
        val choice = if (feature.routing.usesCustomEndpoint) {
            customProviderResolver.choose(feature)
        } else {
            EndpointChoice.Scanly
        }
        return when (choice) {
            is EndpointChoice.Own -> onCustomEndpoint(choice.config)
            EndpointChoice.Scanly -> onScanlyBackend()
            EndpointChoice.NeedsConsent -> onRefused(AiResult.Error(context.getString(R.string.ok_consent_required)))
            EndpointChoice.NeedsConfiguration -> onRefused(
                AiResult.Error(context.getString(R.string.ai_err_custom_configuration))
            )
            EndpointChoice.NeedsPro -> onRefused(AiResult.Error(context.getString(R.string.ai_err_custom_needs_pro)))
        }
    }

    /** Sends a file to either the user's configured provider or the Scanly backend. */
    @AiEntryPoint(AiFeature.SCAN)
    fun processFileEvents(
        uri: Uri,
        pageRange: String? = null,
        extractPreset: String? = null
    ): Flow<AiEvent> =
        channelFlow {
            val totalStart = SystemClock.elapsedRealtime()
            send(AiEvent.Stage(AiStage.PREPARING))

            if (!networkObserver.isCurrentlyOnline()) {
                send(AiEvent.Finished(AiResult.Error(context.getString(R.string.ai_err_offline))))
                return@channelFlow
            }

            // Resolved before the file is read so a custom-provider scan does not read it twice.
            // Plain text is answered locally on either route and never reaches a provider.
            val handled = !payloadFactory.isPlainText(uri) && route(
                AiFeature.SCAN,
                onCustomEndpoint = { config ->
                    scanOnEndpoint(uri, config, pageRange, extractPreset) { send(it) }
                    true
                },
                onScanlyBackend = { false },
                onRefused = { error ->
                    send(AiEvent.Finished(error))
                    true
                }
            )
            if (handled) return@channelFlow

            scanOnScanly(uri, pageRange, extractPreset, totalStart) { send(it) }
        }.flowOn(Dispatchers.IO)

    private suspend fun scanOnEndpoint(
        uri: Uri,
        config: CustomProviderConfig,
        pageRange: String?,
        extractPreset: String?,
        emit: suspend (AiEvent) -> Unit
    ) {
        emit(AiEvent.Stage(AiStage.PROCESSING))

        // The preset's schema and prompt, not its id: this request never reaches the Worker that
        // could look one up. A preset the server has not described yet is refused rather than
        // scanned plainly, which would hand back a transcription where fields were asked for.
        val job = extractionCatalog.jobFor(extractPreset)
        if (extractPreset != null && job == null) {
            emit(
                AiEvent.Finished(
                    AiResult.Error(context.getString(R.string.ai_err_extraction_unavailable, AI_PROVIDER_NAME))
                )
            )
            return
        }

        val result = customScanner.scan(uri, config, pageRange, job)
        emit(
            finished(result, config) { scan ->
                AiResult.Success(scan.markdown, extraction = scan.extraction)
            }
        )
    }

    private suspend fun scanOnScanly(
        uri: Uri,
        pageRange: String?,
        extractPreset: String?,
        totalStart: Long,
        emit: suspend (AiEvent) -> Unit
    ) {
        val payload = try {
            payloadFactory.create(
                uri,
                entitlementRepository.entitlement.value?.maxUploadBytes ?: PayloadFactory.MAX_UPLOAD_BYTES
            )
        } catch (e: PayloadFactory.PayloadException) {
            emit(AiEvent.Finished(AiResult.Error(e.message ?: context.getString(R.string.ai_err_read_file))))
            return
        }

        if (payload is PayloadFactory.Payload.LocalText) {
            emit(AiEvent.Stage(AiStage.COMPLETE))
            emit(AiEvent.Finished(AiResult.Success(payload.text)))
            return
        }

        // Reuse this key across retries to avoid billing a completed scan twice.
        val idempotencyKey = UUID.randomUUID().toString()
        val file = payload as PayloadFactory.Payload.File

        val outcome = executor.run(emit = emit) {
            emit(AiEvent.Stage(AiStage.PROCESSING))
            val response = client.ocr(file, idempotencyKey, pageRange, extractPreset)
            if (response.text.isBlank()) {
                throw FatalAiException(AiResult.Error(context.getString(R.string.ai_err_no_text)))
            }
            response
        }

        if (outcome is AiOutcome.Success) {
            emit(AiEvent.Stage(AiStage.COMPLETE))
            aiDebug { "total ${SystemClock.elapsedRealtime() - totalStart} ms" }
        }
        emit(AiEvent.Finished(asScan(outcome)))
    }

    private fun asScan(outcome: AiOutcome<BackendResponse>): AiResult = when (outcome) {
        is AiOutcome.Success -> AiResult.Success(
            outcome.value.text,
            outcome.value.images,
            outcome.value.links,
            outcome.value.unclear,
            outcome.value.extraction
        )
        is AiOutcome.Fatal -> outcome.error
        is AiOutcome.Exhausted -> AiResult.Error(exhaustedMessage(outcome))
    }

    /**
     * Transcribes a prepared recording on Scanly's server: on Scanly credits, or with the user's own
     * key when Audio to Text uses one (see [AiFeature.TRANSCRIBE]). [idempotencyKey] is one per
     * recording and reused across retries, so a connection lost while waiting replays the stored
     * transcript instead of paying again.
     */
    @AiEntryPoint(AiFeature.TRANSCRIBE)
    suspend fun transcribe(
        file: java.io.File,
        mimeType: String,
        options: com.skeler.scanely.core.transcribe.TranscribeOptions,
        idempotencyKey: String,
        onUploadProgress: (Float) -> Unit,
        emit: suspend (AiEvent) -> Unit
    ): TranscriptionResult = withContext(Dispatchers.IO) {
        if (!networkObserver.isCurrentlyOnline()) {
            return@withContext TranscriptionResult.Failure(AiResult.Error(context.getString(R.string.ai_err_offline)))
        }
        // A key with no speech-to-text cannot be chosen for audio; were one stored anyway, it is refused
        // rather than sent to Scanly's provider on credits the user chose not to spend.
        val target = route<TranscribeOn>(
            AiFeature.TRANSCRIBE,
            onCustomEndpoint = { config ->
                OwnSttDto.from(config)?.let { TranscribeOn.OwnKey(it) }
                    ?: TranscribeOn.Refused(AiResult.Error(context.getString(R.string.ai_err_custom_configuration)))
            },
            onScanlyBackend = { TranscribeOn.Scanly },
            onRefused = { TranscribeOn.Refused(it) }
        )
        if (target is TranscribeOn.Refused) return@withContext TranscriptionResult.Failure(target.error)
        val ownKey = (target as? TranscribeOn.OwnKey)?.key
        val outcome = executor.run(emit = emit, attemptTimeoutMs = TRANSCRIBE_ATTEMPT_TIMEOUT_MS) {
            client.transcribe(file, mimeType, options, transcribeKey(idempotencyKey, ownKey), onUploadProgress, ownKey)
        }
        when (outcome) {
            is AiOutcome.Success -> TranscriptionResult.Success(outcome.value)
            is AiOutcome.Fatal -> TranscriptionResult.Failure(outcome.error)
            is AiOutcome.Exhausted -> TranscriptionResult.Failure(AiResult.Error(exhaustedMessage(outcome)))
        }
    }

    /**
     * Designs a PDF on Scanly's designer. [sourceText] is a scan to lay out, or null to have the model
     * write the content too; [designId] revises an earlier design instead of starting over.
     *
     * With a custom endpoint switched on, the document assistant answers instead (`AgentTurns`), on
     * the user's own model; this refuses rather than design on Scanly's model and bill credits.
     */
    @AiEntryPoint(AiFeature.DESIGN)
    fun designDocumentEvents(
        prompt: String,
        sourceText: String? = null,
        designId: String? = null,
        photo: String? = null,
        document: String? = null,
        requestId: String = UUID.randomUUID().toString(),
        template: String? = null,
        answer: DesignIntakeAnswer? = null,
        ocrReceipt: String? = null,
        /** The chat app: every design is a job, followed with live steps ([DesignEvent.Step]). */
        chat: Boolean = false
    ): Flow<DesignEvent> =
        channelFlow {
            send(DesignEvent.Stage(AiStage.PREPARING))

            if (!networkObserver.isCurrentlyOnline()) {
                send(
                    DesignEvent.Finished(
                        DesignResult.Failure(
                            AiResult.Error(context.getString(R.string.ai_err_offline)),
                            canRecoverOnForeground = true
                        )
                    )
                )
                return@channelFlow
            }

            val refused = route(
                AiFeature.DESIGN,
                onCustomEndpoint = { AiResult.Error(context.getString(R.string.chat_own_model_needs_agent)) },
                onScanlyBackend = { null },
                onRefused = { it }
            )
            if (refused != null) {
                send(DesignEvent.Finished(DesignResult.Failure(refused)))
                return@channelFlow
            }

            val listeners = DesignListeners(
                stage = { event -> if (event is AiEvent.Stage) send(DesignEvent.Stage(event.stage, event.message)) },
                background = { jobId ->
                    send(DesignEvent.Background(jobId))
                    // The chat says this itself, and only for the rebuilds that take minutes.
                    if (!chat) {
                        send(DesignEvent.Stage(AiStage.GENERATING, context.getString(R.string.ai_design_background)))
                    }
                },
                step = { id, at -> send(DesignEvent.Step(id, at)) }
            )

            // One key per user action, reused across this call's retries, so a design that times
            // out on the wire and succeeds on retry is billed once rather than twice.
            val outcome = executor.run(emit = listeners.stage) {
                val call = DesignCall(prompt, sourceText, designId, photo, document, template, answer, ocrReceipt, chat)
                buildDesign(call, requestId, listeners)
            }
            send(finishedDesign(outcome))
        }.flowOn(Dispatchers.IO)

    private suspend fun ProducerScope<DesignEvent>.finishedDesign(
        outcome: AiOutcome<DesignBytes>
    ): DesignEvent.Finished = when (outcome) {
        is AiOutcome.Success -> {
            val design = outcome.value
            val pdf = designStore.write(design.designId, design.pdf)
            send(DesignEvent.Stage(AiStage.COMPLETE))
            DesignEvent.Finished(DesignResult.Success(pdf, design.designId, design.pagesBilled))
        }
        is AiOutcome.Fatal -> DesignEvent.Finished(DesignResult.Failure(outcome.error))
        is AiOutcome.Exhausted -> DesignEvent.Finished(
            DesignResult.Failure(AiResult.Error(exhaustedMessage(outcome)), canRecoverOnForeground = true)
        )
    }

    private suspend fun buildDesign(
        call: DesignCall,
        idempotencyKey: String,
        listeners: DesignListeners
    ): DesignBytes = with(call) {
        listeners.stage(AiEvent.Stage(AiStage.GENERATING))
        client.design(
            prompt, sourceText, designId, photo, document, idempotencyKey, template, answer, ocrReceipt,
            onBackground = listeners.background,
            chat = chat,
            onStep = listeners.step
        )
    }

    suspend fun usesCustomProvider(feature: AiFeature): Boolean =
        withContext(Dispatchers.IO) { customProviderResolver.resolve(feature) != null }

    @AiEntryPoint(AiFeature.TRANSLATE)
    suspend fun translateText(text: String, targetLanguage: String): AiResult =
        withContext(Dispatchers.IO) {
            if (!networkObserver.isCurrentlyOnline()) {
                return@withContext AiResult.Error(context.getString(R.string.ai_err_offline))
            }

            route(
                AiFeature.TRANSLATE,
                onCustomEndpoint = { config ->
                    asResult(customScanner.translate(text, targetLanguage, config)) {
                        MarkdownParser.unwrapAddedFence(text, it.markdown)
                    }
                },
                onScanlyBackend = { translateOnScanly(text, targetLanguage) },
                onRefused = { it }
            )
        }

    private suspend fun translateOnScanly(text: String, targetLanguage: String): AiResult {
        val key = UUID.randomUUID().toString()
        val outcome = executor.run(emit = {}) {
            val result = client.translate(text, targetLanguage, key, emit = {})
            if (result.isBlank()) {
                throw FatalAiException(AiResult.Error(context.getString(R.string.ai_err_translate_empty)))
            }
            MarkdownParser.unwrapAddedFence(text, result)
        }
        return asText(outcome)
    }

    /** The corrections for [numberedText] (TextFixes.numbered), as the model wrote them; TextFixes.apply checks them. */
    @AiEntryPoint(AiFeature.FIX_TEXT)
    suspend fun fixText(numberedText: String): AiResult =
        withContext(Dispatchers.IO) {
            if (!networkObserver.isCurrentlyOnline()) {
                return@withContext AiResult.Error(context.getString(R.string.ai_err_offline))
            }

            route(
                AiFeature.FIX_TEXT,
                onCustomEndpoint = { config -> asResult(customScanner.fixText(numberedText, config)) { it.markdown } },
                onScanlyBackend = { fixTextOnScanly(numberedText) },
                onRefused = { it }
            )
        }

    private suspend fun fixTextOnScanly(numberedText: String): AiResult {
        val key = UUID.randomUUID().toString()
        return asText(
            executor.run(emit = {}) {
                client.fixText(numberedText, key).ifBlank {
                    throw FatalAiException(AiResult.Error(context.getString(R.string.ai_err_generic)))
                }
            }
        )
    }

    private fun asText(outcome: AiOutcome<String>): AiResult = when (outcome) {
        is AiOutcome.Success -> AiResult.Success(outcome.value)
        is AiOutcome.Fatal -> outcome.error
        is AiOutcome.Exhausted -> AiResult.Error(exhaustedMessage(outcome))
    }

    private fun exhaustedMessage(outcome: AiOutcome.Exhausted): String = when {
        outcome.networkProblem && !networkObserver.isCurrentlyOnline() -> context.getString(R.string.ai_err_offline)
        outcome.networkProblem ->
            context.getString(R.string.ai_err_unstable, AI_PROVIDER_NAME)
        else -> outcome.message ?: context.getString(R.string.ai_err_generic)
    }

    companion object {
        /**
         * Per attempt, not per request. The Worker streams a heartbeat while xAI works, so the
         * socket never idles; this bounds a three-hour recording's upload plus its ~9-minute
         * two-pass wait, with room for a slow uplink.
         */
        private const val TRANSCRIBE_ATTEMPT_TIMEOUT_MS = 30 * 60_000L
    }
}

private fun asResult(
    result: CustomScanResult,
    onSuccess: (CustomScanResult.Success) -> String
): AiResult = when (result) {
    is CustomScanResult.Success -> AiResult.Success(onSuccess(result))
    is CustomScanResult.Failure -> AiResult.Error(result.failure.message)
    is CustomScanResult.Unsupported -> AiResult.Error(result.message)
}

/** Names the endpoint that answered, so a result screen can say whose model wrote it. */
private fun finished(
    result: CustomScanResult,
    config: CustomProviderConfig,
    onSuccess: (CustomScanResult.Success) -> AiResult
): AiEvent.Finished = when (result) {
    is CustomScanResult.Success ->
        AiEvent.Finished(onSuccess(result), AiRunInfo(config.providerName(), config.model))
    is CustomScanResult.Failure ->
        AiEvent.Finished(AiResult.Error(result.failure.message))
    is CustomScanResult.Unsupported ->
        AiEvent.Finished(AiResult.Error(result.message))
}

sealed interface TranscriptionResult {
    data class Success(val transcript: com.skeler.scanely.core.network.TranscriptDto) : TranscriptionResult
    data class Failure(val error: AiResult.Error) : TranscriptionResult
}

/** Where a key is bought. Rendered as plain text — never as a link. See `docs/PADDLE.md` §10. */
const val SCANLY_SITE = "scanlyocr.com"

/** What one design request carries, as [GenerativeAiService.designDocumentEvents] received it. */
private data class DesignCall(
    val prompt: String,
    val sourceText: String?,
    val designId: String?,
    val photo: String?,
    val document: String?,
    val template: String?,
    val answer: DesignIntakeAnswer? = null,
    val ocrReceipt: String? = null,
    val chat: Boolean = false
)

/** Where a design's progress goes: coarse stages, the background job id, and the server's own steps. */
private class DesignListeners(
    val stage: suspend (AiEvent) -> Unit,
    val background: suspend (String) -> Unit,
    val step: suspend (id: String, at: Long) -> Unit
)

/** Where one recording is transcribed. */
private sealed interface TranscribeOn {
    data object Scanly : TranscribeOn
    data class OwnKey(val key: OwnSttDto) : TranscribeOn
    data class Refused(val error: AiResult.Error) : TranscribeOn
}
