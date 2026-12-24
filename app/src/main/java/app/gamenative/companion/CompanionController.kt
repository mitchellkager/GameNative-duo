package app.gamenative.companion

import android.app.Activity
import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Display
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import app.gamenative.PluviaApp
import app.gamenative.PrefManager
import timber.log.Timber

/**
 * App-scoped companion window (docs/duo-companion-plan.md).
 *
 * The Presentation is hosted at app scope, not session scope: it is shown while
 * [app.gamenative.MainActivity] is in the foreground ([appForegrounded]) and dismissed when
 * the app goes fully to the background ([appBackgrounded]) — the same tracking the rest of
 * the app uses via [PluviaApp.isActivityInForeground]. A game session only switches the
 * surface context — footer title and menu/panel flow — and ending a session switches it
 * back to the home context, so the window is never torn down and re-created for a
 * launch/exit transition.
 *
 * Home context: the title is "GAMENATIVE" and the panel bar (System / Touchpad / Data) is
 * shown directly — the menu-flow dark surface only makes sense during a session. The
 * home panel has an on-screen X (top-left, same look as the in-game menu close):
 * [hideCompanion] keeps the presentation up but hides the panel (the surface stays dark
 * and empty) and [handleBackKey] restores it from the physical BACK key, mirroring the
 * in-game menu contract (X closes, BACK resumes/restores).
 *
 * All entry points are idempotent (a second Presentation can never exist) and main-thread
 * only: [appForegrounded]/[appBackgrounded] from the activity lifecycle, [sessionStarted]/
 * [sessionEnded] from XServerScreen.
 */
object CompanionController {

    private const val TAG = "Companion"

    /** Panel-bar footer title while no session is active. */
    private const val HOME_TITLE = "GAMENATIVE"

    /** Companion window is alive (presentation shown or being shown), in either context. */
    @Volatile
    private var active = false

    /** A game session owns the surface context (title + menu/panel flow). */
    private val _inSession = mutableStateOf(false)
    val inSessionState: State<Boolean>
        get() = _inSession

    private val inSession: Boolean
        get() = _inSession.value

    /**
     * The home panel is hidden via its on-screen X: the presentation window stays up but
     * draws a dark, empty surface until the physical BACK key ([handleBackKey]) or the
     * next context change restores it. Home context only.
     */
    private val _companionHidden = mutableStateOf(false)
    val companionHiddenState: State<Boolean>
        get() = _companionHidden

    /** Mirrors MainActivity's foreground tracking; the companion follows it. */
    @Volatile
    private var appInForeground = false

    private var surfaceTitle = "Session"
    private var appContext: Context? = null
    private var displayManager: DisplayManager? = null

    /**
     * Menu-flow mode for the current context: true while the in-game QuickMenu hosts the
     * companion surface. Set per context — always false in the home context (the panel bar
     * is shown directly, no waiting for a menu), `!companionPanelFlowEnabled` in a session.
     * Applied on show and on any display-driven re-show.
     */
    private var menuFlow = false

    private var presentation: CompanionPresentation? = null

    /**
     * T4: composable XServerScreen provides to render the in-game back menu (the
     * QuickMenu) on the companion surface in menu flow; null keeps the T1/T2/T3 panel
     * bar. Written by XServerScreen, observed by the companion's ComposeView — a
     * snapshot state so the two separate compositions stay in sync.
     */
    private val _menuContent = mutableStateOf<(@Composable () -> Unit)?>(null)
    val menuContentState: State<(@Composable () -> Unit)?>
        get() = _menuContent

    var menuContent: (@Composable () -> Unit)?
        get() = _menuContent.value
        set(value) {
            _menuContent.value = value
        }

    /** T4: the menu's dismiss handler (the same one the main display uses), exposed so the
     * companion's close control can reset `showQuickMenu` and resume the game. */
    private val _menuDismiss = mutableStateOf<(() -> Unit)?>(null)
    val menuDismissState: State<(() -> Unit)?>
        get() = _menuDismiss

    var menuDismiss: (() -> Unit)?
        get() = _menuDismiss.value
        set(value) {
            _menuDismiss.value = value
        }

    /** T4: whether the in-game menu is currently open (mirrors `ui.showQuickMenu`); drives
     * the visibility of the companion's close control. */
    private val _menuVisible = mutableStateOf(false)
    val menuVisibleState: State<Boolean>
        get() = _menuVisible

    var menuVisible: Boolean
        get() = _menuVisible.value
        set(value) {
            _menuVisible.value = value
        }

    /**
     * T4: true while the companion surface is hosting the back menu (menu flow), so
     * XServerScreen can hide its own QuickMenu on the main display. Derived from whether
     * the presentation is actually shown AND menu flow is the active mode, so it is only
     * true when the menu really has a home on the bottom screen.
     */
    private val _menuHosting = mutableStateOf(false)
    val menuHostingState: State<Boolean>
        get() = _menuHosting

    /**
     * Settings hosting (home context): while the settings route is on the nav stack,
     * PluviaMain publishes the shared settings composable here (see
     * [publishSettingsContent]). The companion (bottom) display renders it instead of
     * the main display; [settingsHostingState] says when that applies.
     */
    @Volatile
    private var settingsContent: (@Composable () -> Unit)? = null

    private val _settingsHosting = mutableStateOf(false)
    val settingsHostingState: State<Boolean>
        get() = _settingsHosting

    private val handler = Handler(Looper.getMainLooper())

    /**
     * Predictive-back path. Registered while the home panel is hidden so BACK restores
     * the panel instead of finishing the activity; unregistered in every other state so
     * normal back handling is untouched.
     *
     * [PRIORITY_OVERLAY] (max): on the Duo's ROM (Android 16) the system-side record of
     * the window's top callback can be stale (it still pointed at the lower-priority
     * androidx bridge), so a default-priority callback loses the selection even though
     * it is the app-side top. Overlay priority makes the selection win regardless of
     * the tie-break, and only matters while the panel is hidden (the callback only
     * exists in that state).
     */
    private var backCallback: OnBackInvokedCallback? = null

    /**
     * A physical BACK just restored the hidden home panel via the key path. Consumed by
     * the home screen's [androidx.activity.compose.BackHandler] so the ROM's parallel
     * back navigation (which can still reach the androidx bridge) does not also run the
     * home exit flow for the very same key press.
     */
    private var pendingBackRestore = false

    /** MainActivity — source of the [OnBackInvokedDispatcher]. */
    private var activity: Activity? = null

    private fun setBackInterception(enabled: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post { setBackInterception(enabled) }
            return
        }
        val dispatcher = activity?.getOnBackInvokedDispatcher()
        if (enabled && backCallback == null && dispatcher != null) {
            val callback = object : OnBackInvokedCallback {
                override fun onBackInvoked() {
                    Log.e(TAG, "backCallback onBackInvoked: restoring panel")
                    setCompanionHidden(false)
                    pendingBackRestore = true // claim AFTER the re-show (it clears stale claims)
                }
            }
            backCallback = callback
            dispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_OVERLAY, callback)
            Log.e(TAG, "backCallback REGISTERED (hidden panel, intercepting BACK)")
        } else if (enabled) {
            Log.e(TAG, "backCallback NOT REGISTERED: backCallbackAlready=${backCallback != null} dispatcher=$dispatcher")
        } else {
            val had = backCallback != null
            backCallback?.let { dispatcher?.unregisterOnBackInvokedCallback(it) }
            backCallback = null
            Log.e(TAG, "backCallback unregistered (hadCallback=$had dispatcher=$dispatcher)")
        }
    }

    /**
     * Single choke point for the hidden flag: also keeps the predictive-back
     * interception registered exactly while the panel is hidden.
     */
    private fun setCompanionHidden(hidden: Boolean) {
        _companionHidden.value = hidden
        if (!hidden) pendingBackRestore = false // a non-back re-show voids any stale claim
        setBackInterception(hidden)
        syncSettingsHosting()
    }

    /**
     * PluviaMain (settings route): publish the shared settings composable — non-null
     * while the route is active, null when it is popped. Recomputes hosting; while
     * hosting, the main display shows a placeholder and the companion renders the
     * page (see [currentSettingsContent]).
     */
    fun publishSettingsContent(content: (@Composable () -> Unit)?) {
        settingsContent = content
        syncSettingsHosting()
    }

    /** CompanionScreen: the current shared settings composable, if any. */
    fun currentSettingsContent(): (@Composable () -> Unit)? = settingsContent

    /**
     * The companion hosts the settings page only while a live companion surface
     * exists (presentation shown) in the home context with the panel visible (the
     * bottom screen is reachable). Otherwise PluviaMain renders settings on the main
     * display as usual. Recomputed from every choke point that moves one of those
     * inputs.
     */
    private fun syncSettingsHosting() {
        _settingsHosting.value =
            settingsContent != null && active && !inSession && !_companionHidden.value && presentation != null
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = updatePresentation()
        override fun onDisplayRemoved(displayId: Int) {
            if (presentation?.display?.displayId == displayId) dismiss()
            updatePresentation()
        }
        override fun onDisplayChanged(displayId: Int) {
            // Orientation/size changes on the companion display just let the window re-layout.
        }
    }

    /**
     * MainActivity.onResume: bring the companion up in the home context. No-op while a
     * session owns the context or the window is already alive (idempotent — never two
     * Presentations, even if onResume fires again).
     */
    fun appForegrounded(context: Context) {
        appInForeground = true
        if (context is Activity) activity = context
        if (inSession) return
        if (active) return
        setCompanionHidden(false)
        surfaceTitle = HOME_TITLE
        menuFlow = false
        start(context)
    }

    /**
     * MainActivity.onPause (app fully backgrounded): dismiss the companion. A running
     * session keeps it up; [sessionEnded] or the next foreground decides what follows.
     */
    fun appBackgrounded() {
        appInForeground = false
        activity = null
        if (inSession) return
        stop("appBackgrounded")
    }

    /**
     * XServerScreen (game launch): switch the companion to the session context. If the
     * home companion is already up, only the title and flow change — the live Presentation
     * is kept, no teardown, so the transition is seamless.
     */
    fun sessionStarted(context: Context, gameName: String) {
        _inSession.value = true
        syncSettingsHosting()
        setCompanionHidden(false)
        val current = presentation
        if (active && current != null && current.isShowing) {
            // Seamless transition: swap context on the live window.
            surfaceTitle = gameName
            current.title = gameName
            menuFlow = !PrefManager.companionPanelFlowEnabled
            _menuHosting.value = menuFlow
            return
        }
        if (active) return // window alive but not (yet) showing — never create a second
        surfaceTitle = gameName
        menuFlow = !PrefManager.companionPanelFlowEnabled
        start(context)
    }

    /**
     * XServerScreen (game exit): back to the home context while the app is still in the
     * foreground — the companion stays up. Dismiss only when the app has gone to the
     * background or no live companion exists (it was never shown, e.g. disabled).
     */
    fun sessionEnded() {
        if (!inSession) return
        _inSession.value = false
        syncSettingsHosting()
        val current = presentation
        if (!active || current == null || !current.isShowing) {
            stop("sessionEnded")
            return
        }
        if (appInForeground) {
            // Home context: keep the window, swap the surface.
            setCompanionHidden(false)
            surfaceTitle = HOME_TITLE
            current.title = HOME_TITLE
            menuFlow = false
            _menuHosting.value = false
            _menuContent.value = null
            _menuDismiss.value = null
            _menuVisible.value = false
        } else {
            stop("sessionEnded")
        }
    }

    /**
     * Home panel flow: the on-screen X. Keeps the presentation window up but hides the
     * panel — the bottom screen stays dark and empty. [handleBackKey] (physical BACK) or
     * the next context change restores it. No-op while a session owns the context.
     */
    fun hideCompanion() {
        if (inSession) return
        setCompanionHidden(true)
        Log.e(TAG, "hideCompanion: panel hidden, activity=$activity")
    }

    /**
     * MainActivity's BACK key: restore a hidden home panel and report the key consumed.
     * Returns false outside that exact case, leaving normal back handling untouched (the
     * app goes to the background).
     */
    fun handleBackKey(): Boolean {
        Log.e(TAG, "handleBackKey(keyevent path): inSession=$inSession hidden=${_companionHidden.value}")
        if (inSession || !_companionHidden.value) {
            // A fresh BACK press that is not the companion restore: drop any stale claim
            // so it cannot swallow a later, legitimate exit.
            pendingBackRestore = false
            return false
        }
        // Claim the press AFTER the re-show (it clears stale claims): the ROM's parallel
        // back navigation may still invoke the androidx bridge for this key — the home
        // BackHandler consumes this flag instead of running the exit flow.
        setCompanionHidden(false)
        pendingBackRestore = true
        return true
    }

    /**
     * Home screen BackHandler: true if the physical BACK press was already handled by
     * [handleBackKey] or [backCallback] (hidden panel restored) and the exit flow must
     * not run for it.
     */
    fun consumeBackRestore(): Boolean {
        val had = pendingBackRestore
        pendingBackRestore = false
        return had
    }

    private fun start(context: Context) {
        if (!PrefManager.companionEnabled) {
            Timber.i("$TAG: disabled in settings, skipping")
            return
        }
        active = true
        appContext = context.applicationContext
        val dm = ContextCompat.getSystemService(context, DisplayManager::class.java) ?: return
        displayManager = dm
        runCatching { dm.registerDisplayListener(displayListener, handler) }
        updatePresentation()
        syncSettingsHosting()
    }

    private fun stop(reason: String) {
        if (!active) return
        active = false
        setBackInterception(false)
        appContext = null
        _menuContent.value = null
        _menuDismiss.value = null
        _menuVisible.value = false
        _menuHosting.value = false
        dismiss()
        displayManager?.let { dm -> runCatching { dm.unregisterDisplayListener(displayListener) } }
        displayManager = null
        Log.d(TAG, "stopped ($reason)")
    }

    private fun updatePresentation() {
        if (!active) return
        val context = appContext ?: return
        val target = findCompanionDisplay(context)
        if (target == null) {
            dismiss()
            return
        }
        val current = presentation
        if (current != null && current.display.displayId == target.displayId) {
            return
        }
        dismiss()
        runCatching {
            CompanionPresentation(context, target).also {
                it.title = surfaceTitle
                it.show()
                presentation = it
                syncSettingsHosting()
            }
            _menuHosting.value = menuFlow
            Timber.i("$TAG: shown on display ${target.displayId}")
        }.onFailure { t ->
            _menuHosting.value = false
            Timber.w(t, "$TAG: failed to show companion presentation")
            // Timber lines are not reliably visible in logcat on this device — mirror
            // to Log.e so a swallowed show() can never be invisible again.
            Log.e("CompanionController", "failed to show companion presentation", t)
        }
    }

    private fun dismiss() {
        presentation?.let {
            runCatching { it.dismiss() }
        }
        presentation = null
        _menuHosting.value = false
        _menuDismiss.value = null
        _menuVisible.value = false
        syncSettingsHosting()
    }

    /**
     * A presentation-category display that is neither the current display nor the hidden
     * swap-mode display, and not currently hosting the session's xserver view (the user may
     * have swapped the game onto the second display; then there is no spare companion target).
     */
    private fun findCompanionDisplay(context: Context): Display? {
        val dm = ContextCompat.getSystemService(context, DisplayManager::class.java) ?: return null
        val current = dm.getDisplay(Display.DEFAULT_DISPLAY)
        val hostingId = runCatching { (PluviaApp.xServerView as? View)?.display?.displayId }.getOrNull()
        return dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
            ?.firstOrNull { display ->
                display.displayId != current?.displayId &&
                    display.name != "HiddenDisplay" &&
                    display.displayId != hostingId
            }
    }
}
