package app.gamenative.companion

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import app.gamenative.PrefManager
import app.gamenative.PluviaApp
import android.util.Log
import timber.log.Timber

/**
 * Shows the companion surface on the device's second display while a session is running.
 * On the Lenovo Legion Duo that is the bottom screen; on other devices it is any
 * presentation display (e.g. an HDMI monitor).
 *
 * Driven from XServerScreen: [sessionStarted] at launch, [sessionEnded] on exit/dispose.
 * Both are idempotent, main-thread only, and safe to call in either order.
 */
object CompanionController {

    private const val TAG = "Companion"

    @Volatile
    private var active = false

    private var sessionTitle = "Session"
    private var appContext: Context? = null
    private var displayManager: DisplayManager? = null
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

    private val handler = Handler(Looper.getMainLooper())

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

    fun sessionStarted(context: Context, title: String) {
        if (active) {
            sessionTitle = title
            presentation?.title = title
            return
        }
        if (!PrefManager.companionEnabled) {
            Timber.i("$TAG: disabled in settings, skipping")
            return
        }
        active = true
        sessionTitle = title
        appContext = context.applicationContext
        val dm = ContextCompat.getSystemService(context, DisplayManager::class.java) ?: return
        displayManager = dm
        runCatching { dm.registerDisplayListener(displayListener, handler) }
        updatePresentation()
    }

    fun sessionEnded() {
        if (!active) return
        active = false
        appContext = null
        _menuContent.value = null
        _menuDismiss.value = null
        _menuVisible.value = false
        dismiss()
        displayManager?.let { dm -> runCatching { dm.unregisterDisplayListener(displayListener) } }
        displayManager = null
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
                it.title = sessionTitle
                it.show()
                presentation = it
            }
            _menuHosting.value = !PrefManager.companionPanelFlowEnabled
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
