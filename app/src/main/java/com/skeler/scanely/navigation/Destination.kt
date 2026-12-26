package com.skeler.scanely.navigation

import kotlinx.serialization.Serializable
import kotlin.reflect.KClass

@Serializable
sealed interface Destination {
    @Serializable data object Home : Destination

    @Serializable data object ScanReview : Destination

    /**
     * The scan camera. [mode] is a `core.scan.ScanMode` name and [kind] an `IdDocumentKind` name (null: Document,
     * ID card); [replaceSide] retakes that side of the ID copy already open. [handoff] (a `ui.scan.Handoff` key)
     * sends up to [maxPages] Document pages back to the screen that opened the camera instead of to review.
     */
    @Serializable data class ScanCamera(
        val mode: String? = null,
        val kind: String? = null,
        val replaceSide: Int? = null,
        val handoff: String? = null,
        val maxPages: Int? = null
    ) : Destination

    /** The crop after a photo; its photo lives in `ScanSessionViewModel`. */
    @Serializable data object ScanCrop : Destination

    /** The ID / passport copy; its scans live only in [com.skeler.scanely.ui.viewmodel.IdCardViewModel]. */
    @Serializable data object IdCard : Destination

    @Serializable data object TextCompose : Destination

    /** Build Documents with AI. Loads itself from the chat cache; null opens a new chat. */
    @Serializable data class DocChat(val chatId: String? = null) : Destination

    @Serializable data object Results : Destination

    @Serializable data object UnifiedResults : Destination

    @Serializable data object BarcodeScanner : Destination

    @Serializable data object Settings : Destination

    @Serializable data object LookAndFeel : Destination

    @Serializable data object TextRecognition : Destination

    @Serializable data object CustomProvider : Destination

    @Serializable data object History : Destination

    @Serializable data object Auth : Destination

    @Serializable data object PdfStudio : Destination

    @Serializable data class PageEditor(val pageIndex: Int) : Destination

    /** The PDF tools grid behind the home screen's Edit PDF card. */
    @Serializable data object PdfTools : Destination

    /**
     * One tool's pick → options → result flow; [tool] is a `core.pdftools.PdfTool` name. [handoff] is an
     * `IncomingFiles` key: the files another app shared, used in place of a pick.
     */
    @Serializable data class PdfTool(val tool: String, val handoff: String? = null) : Destination

    /** Reads [uri] itself each time, so it restores after process death for as long as the file may be read. */
    @Serializable data class MarkdownReader(val uri: String) : Destination

    @Serializable data object Transcribe : Destination

    /** Loads itself from `TranscriptStore`, so it restores after process death like Settings. */
    @Serializable data class Transcript(val id: String) : Destination
}

/**
 * Destinations whose content exists only in memory, in ViewModels that hold no saved state.
 * Navigation restores the back stack after process death, but their ViewModels come back empty,
 * so restoring one shows a screen with nothing on it. [ScanelyNavHost] trims them off with
 * [trimInMemoryScreens] instead.
 *
 * A destination belongs here if arriving at it cold would show no content. Screens that load
 * themselves — Settings, History, Auth, the camera screens' own permission flow — do not.
 */
private val IN_MEMORY_ONLY: Set<KClass<out Destination>> = setOf(
    Destination.ScanReview::class,
    // The photo being cropped lives only in the scan session.
    Destination.ScanCrop::class,
    // ID scans are kept in memory only, on purpose (privacy); a cold restore goes Home.
    Destination.IdCard::class,
    Destination.TextCompose::class,
    Destination.Results::class,
    Destination.UnifiedResults::class,
    Destination.PdfStudio::class,
    Destination.PageEditor::class,
    // The tool's run (picked file, options, result) lives only in its ViewModel.
    Destination.PdfTool::class
)

/**
 * Pops a back stack restored after process death until no [IN_MEMORY_ONLY] screen is left on it —
 * every entry, not only the top one, since Back would otherwise land on an empty screen. Each
 * [popInclusive] removes the topmost entry of that route and everything above it, so the loop
 * ends just below the lowest in-memory entry and keeps the screens beneath it.
 *
 * Takes the two operations rather than a NavController: NavController's list of entries is
 * library-restricted, and this way the rule is testable without one.
 */
internal fun trimInMemoryScreens(
    isOnStack: (KClass<out Destination>) -> Boolean,
    popInclusive: (KClass<out Destination>) -> Boolean
) {
    while (true) {
        val route = IN_MEMORY_ONLY.firstOrNull(isOnStack) ?: return
        // A pop that removes nothing would spin here forever.
        if (!popInclusive(route)) return
    }
}
