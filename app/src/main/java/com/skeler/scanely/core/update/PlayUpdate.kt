package com.skeler.scanely.core.update

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.gms.tasks.Task
import com.google.android.play.core.appupdate.AppUpdateInfo
import com.google.android.play.core.appupdate.AppUpdateManager
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
import com.google.android.play.core.appupdate.AppUpdateOptions
import com.google.android.play.core.appupdate.testing.FakeAppUpdateManager
import com.google.android.play.core.install.InstallState
import com.google.android.play.core.install.InstallStateUpdatedListener
import com.google.android.play.core.install.model.AppUpdateType
import com.google.android.play.core.install.model.InstallStatus
import com.google.android.play.core.install.model.UpdateAvailability
import com.google.android.play.core.ktx.requestAppUpdateInfo
import com.skeler.scanely.BuildConfig
import com.skeler.scanely.core.di.BaseHttpClient
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

private const val TAG = "PlayUpdate"

/** The Play listing's id; debug builds carry a ".debug" suffix that has no listing. */
private const val PLAY_LISTING_ID = "com.skeler.scanely"

/** The Play Store app, as the installer Android records. */
private const val PLAY_STORE_PACKAGE = "com.android.vending"

/** Where Play's in-app update stands for this install. */
sealed interface PlayUpdateState {
    data object None : PlayUpdateState
    data object Available : PlayUpdateState

    /** [progress] is null until Play knows the download size. */
    data class Downloading(val progress: Float?) : PlayUpdateState
    data object Downloaded : PlayUpdateState
}

class PlayUpdate(
    val state: PlayUpdateState,
    /** GitHub release notes for the versions on offer; empty until fetched, or when none. */
    val notes: List<ReleaseNote>,
    /** True once per offered version, so the notes open by themselves only the first time. */
    val notesUnseen: Boolean,
    val markNotesSeen: () -> Unit,
    /**
     * Shows Play's update sheet; the download then runs while the app stays usable. Where Play has
     * no in-app offer (an install from GitHub), opens the Play listing, whose Update button takes over.
     */
    val start: () -> Unit,
    /** Installs a downloaded update; Play restarts the app. */
    val restart: () -> Unit
)

object PlayUpdateDebug {
    /**
     * Debug builds only, set from MainActivity's `fake_update` extra: a scripted update walks
     * through offer → download → restart without Play, to see the UI on a device.
     */
    @Volatile
    var simulate = false

    /** With [simulate]: read notes from this public repo's releases, as if 0.0.0 were installed. */
    @Volatile
    var notesRepo: String? = null
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface PlayUpdateEntryPoint {
    @BaseHttpClient
    fun httpClient(): OkHttpClient
}

private const val PREFS = "play_update"
private const val KEY_NOTES_SEEN = "notes_seen_version_code"
private const val KEY_GITHUB_NOTES_SEEN = "github_notes_seen_version"

// GitHub allows 60 unauthenticated calls an hour per IP, and Home resumes far more often than releases ship.
private const val GITHUB_CHECK_INTERVAL_MS = 60L * 60 * 1000

// Fetched once per offered version per process, not on every return to Home.
private var cachedNotes: Pair<Int, List<ReleaseNote>>? = null

private suspend fun releaseNotesFor(context: Context, versionCode: Int): List<ReleaseNote> {
    cachedNotes?.takeIf { it.first == versionCode }?.let { return it.second }
    val client = EntryPointAccessors.fromApplication(context, PlayUpdateEntryPoint::class.java).httpClient()
    val debugRepo = PlayUpdateDebug.notesRepo.takeIf { BuildConfig.DEBUG && PlayUpdateDebug.simulate }
    val notes = if (debugRepo != null) {
        fetchReleaseNotes(client, installedVersion = "0.0.0", repo = debugRepo)
    } else {
        fetchReleaseNotes(client, installedVersion = BuildConfig.VERSION_NAME)
    }
    cachedNotes = versionCode to notes
    return notes
}

private var githubCheck: Pair<Long, List<ReleaseNote>>? = null

/** Published GitHub releases newer than this install, newest first; asked at most once an hour. */
private suspend fun newerGitHubReleases(context: Context): List<ReleaseNote> {
    val now = SystemClock.elapsedRealtime()
    githubCheck?.takeIf { now - it.first < GITHUB_CHECK_INTERVAL_MS }?.let { return it.second }
    val client = EntryPointAccessors.fromApplication(context, PlayUpdateEntryPoint::class.java).httpClient()
    return fetchReleaseNotes(client, installedVersion = BuildConfig.VERSION_NAME)
        .also { githubCheck = now to it }
}

/**
 * Play reports no update to an install it does not own yet, so an APK from GitHub looks up
 * newer releases itself. Installs from Play listen to Play alone: a release can reach GitHub first.
 */
internal fun looksForGitHubRelease(play: PlayUpdateState, installer: String?, debug: Boolean): Boolean =
    play == PlayUpdateState.None && installer != PLAY_STORE_PACKAGE && !debug

private fun Context.installerPackage(): String? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        packageManager.getInstallSourceInfo(packageName).installingPackageName
    } else {
        @Suppress("DEPRECATION")
        packageManager.getInstallerPackageName(packageName)
    }

private var sharedManager: AppUpdateManager? = null

// One manager per process: a flexible download outlives Home leaving composition, and the
// listener re-attaches to the same manager when Home comes back.
private fun updateManager(context: Context): AppUpdateManager = synchronized(PlayUpdateDebug) {
    sharedManager ?: run {
        if (BuildConfig.DEBUG && PlayUpdateDebug.simulate) {
            ScriptedFakeUpdateManager(context)
        } else {
            AppUpdateManagerFactory.create(context)
        }
    }.also { sharedManager = it }
}

/**
 * Play's in-app update for this install, asked again on every resume, so after the user updates
 * (or comes back from Play) it settles on its own.
 */
@Composable
fun rememberPlayUpdate(): PlayUpdate {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val manager = remember { updateManager(context.applicationContext) }
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<PlayUpdateState>(PlayUpdateState.None) }
    var availableVersionCode by remember { mutableIntStateOf(0) }
    var notes by remember { mutableStateOf(emptyList<ReleaseNote>()) }
    val prefs = remember { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    var notesSeenVersionCode by remember { mutableIntStateOf(prefs.getInt(KEY_NOTES_SEEN, 0)) }
    // Set only while the offer comes from GitHub, which knows version names but not version codes.
    var githubVersion by remember { mutableStateOf<String?>(null) }
    var githubNotesSeen by remember { mutableStateOf(prefs.getString(KEY_GITHUB_NOTES_SEEN, null)) }

    // Play can take seconds to report the download it was just told to start, and closing its sheet
    // resumes Home: that one check must not put the offer back over the progress ring.
    var justAccepted by remember { mutableStateOf(false) }

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        justAccepted = result.resultCode == Activity.RESULT_OK
        state = if (justAccepted) PlayUpdateState.Downloading(null) else PlayUpdateState.Available
    }

    DisposableEffect(manager) {
        val listener = InstallStateUpdatedListener { installState ->
            installState.toUpdateState()?.let { state = it }
        }
        manager.registerListener(listener)
        onDispose { manager.unregisterListener(listener) }
    }

    LaunchedEffect(lifecycle, manager) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val (current, versionCode) = manager.currentState()
            val app = context.applicationContext
            val releases = if (looksForGitHubRelease(current, app.installerPackage(), BuildConfig.DEBUG)) {
                newerGitHubReleases(app)
            } else {
                emptyList()
            }
            githubVersion = releases.firstOrNull()?.version
            if (releases.isNotEmpty()) {
                notes = releases
                state = PlayUpdateState.Available
            } else if (!(justAccepted && current == PlayUpdateState.Available)) {
                state = current
            }
            justAccepted = false
            if (versionCode > 0) availableVersionCode = versionCode
        }
    }

    LaunchedEffect(availableVersionCode) {
        if (availableVersionCode > 0) notes = releaseNotesFor(context.applicationContext, availableVersionCode)
    }

    return PlayUpdate(
        state = state,
        notes = notes,
        notesUnseen = state == PlayUpdateState.Available && notes.isNotEmpty() &&
            (githubVersion?.let { it != githubNotesSeen } ?: (notesSeenVersionCode != availableVersionCode)),
        markNotesSeen = {
            val version = githubVersion
            if (version != null) {
                githubNotesSeen = version
                prefs.edit { putString(KEY_GITHUB_NOTES_SEEN, version) }
            } else {
                notesSeenVersionCode = availableVersionCode
                prefs.edit { putInt(KEY_NOTES_SEEN, availableVersionCode) }
            }
        },
        start = {
            scope.launch {
                if (!manager.startFlexibleUpdate(launcher)) context.openStoreListing()
            }
        },
        restart = { manager.completeUpdate() }
    )
}

/** The state, and the version code Play offers (0 when none). */
private suspend fun AppUpdateManager.currentState(): Pair<PlayUpdateState, Int> = try {
    val info = requestAppUpdateInfo()
    val available = info.updateAvailability() == UpdateAvailability.UPDATE_AVAILABLE
    val offered = if (available) info.availableVersionCode() else 0
    when {
        info.installStatus() == InstallStatus.DOWNLOADED -> PlayUpdateState.Downloaded
        info.installStatus() == InstallStatus.PENDING || info.installStatus() == InstallStatus.DOWNLOADING ->
            PlayUpdateState.Downloading(progress(info.bytesDownloaded(), info.totalBytesToDownload()))
        available -> PlayUpdateState.Available
        else -> PlayUpdateState.None
    } to offered
} catch (e: CancellationException) {
    throw e
} catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
    // Not installed from Play, no Play Store, or offline: Play has nothing to offer.
    Log.w(TAG, "Play update check failed", e)
    PlayUpdateState.None to 0
}

/** False when Play cannot run the in-app flow here, so the caller falls back to the listing. */
private suspend fun AppUpdateManager.startFlexibleUpdate(
    launcher: ActivityResultLauncher<IntentSenderRequest>
): Boolean {
    val options = AppUpdateOptions.defaultOptions(AppUpdateType.FLEXIBLE)
    return try {
        // An AppUpdateInfo can start one flow only, so it is fetched fresh for each tap.
        val info: AppUpdateInfo = requestAppUpdateInfo()
        info.updateAvailability() == UpdateAvailability.UPDATE_AVAILABLE &&
            info.isUpdateTypeAllowed(options) &&
            startUpdateFlowForResult(info, launcher, options)
    } catch (e: CancellationException) {
        throw e
    } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
        Log.w(TAG, "Play update flow failed", e)
        false
    }
}

/** Null for statuses that do not change what Home shows. */
private fun InstallState.toUpdateState(): PlayUpdateState? = when (installStatus()) {
    InstallStatus.PENDING -> PlayUpdateState.Downloading(null)
    InstallStatus.DOWNLOADING -> PlayUpdateState.Downloading(progress(bytesDownloaded(), totalBytesToDownload()))
    // INSTALLING: Play is about to restart the app, so the restart offer simply stays up.
    InstallStatus.DOWNLOADED, InstallStatus.INSTALLING -> PlayUpdateState.Downloaded
    InstallStatus.INSTALLED -> PlayUpdateState.None
    InstallStatus.FAILED, InstallStatus.CANCELED -> PlayUpdateState.Available
    else -> null
}

private fun progress(downloaded: Long, total: Long): Float? =
    if (total > 0) (downloaded.toFloat() / total).coerceIn(0f, 1f) else null

/** Opens Scanly's Play listing in the Play Store app, or in the browser when there is none. */
fun Context.openStoreListing() {
    val market = Intent(Intent.ACTION_VIEW, "market://details?id=$PLAY_LISTING_ID".toUri())
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        startActivity(market)
    } catch (_: ActivityNotFoundException) {
        startActivity(
            Intent(Intent.ACTION_VIEW, "https://play.google.com/store/apps/details?id=$PLAY_LISTING_ID".toUri())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}

private const val FAKE_DOWNLOAD_BYTES = 80L * 1024 * 1024
private const val FAKE_DOWNLOAD_STEPS = 20
private const val FAKE_STEP_MS = 250L
private const val FAKE_SHEET_MS = 1_000L
private const val FAKE_INSTALL_MS = 1_500L

/**
 * Debug-only stand-in for Play. Play's own sheet cannot be shown without a real Play release, so
 * tapping the update icon here plays out what happens after the user taps Update on it.
 */
private class ScriptedFakeUpdateManager(context: Context) : FakeAppUpdateManager(context) {
    private val main = Handler(Looper.getMainLooper())

    init {
        setUpdateAvailable(BuildConfig.VERSION_CODE + 1, AppUpdateType.FLEXIBLE)
    }

    override fun startUpdateFlowForResult(
        appUpdateInfo: AppUpdateInfo,
        activityResultLauncher: ActivityResultLauncher<IntentSenderRequest>,
        options: AppUpdateOptions
    ): Boolean {
        val started = super.startUpdateFlowForResult(appUpdateInfo, activityResultLauncher, options)
        if (started) {
            main.postDelayed({
                userAcceptsUpdate()
                downloadStarts()
                // Ignored before the download starts, which left the ring spinning with no size.
                setTotalBytesToDownload(FAKE_DOWNLOAD_BYTES)
                downloadStep(0)
            }, FAKE_SHEET_MS)
        }
        return started
    }

    private fun downloadStep(step: Int) {
        if (step > FAKE_DOWNLOAD_STEPS) {
            downloadCompletes()
            return
        }
        setBytesDownloaded(FAKE_DOWNLOAD_BYTES * step / FAKE_DOWNLOAD_STEPS)
        main.postDelayed({ downloadStep(step + 1) }, FAKE_STEP_MS)
    }

    override fun completeUpdate(): Task<Void> =
        super.completeUpdate().also { main.postDelayed({ installCompletes() }, FAKE_INSTALL_MS) }
}
