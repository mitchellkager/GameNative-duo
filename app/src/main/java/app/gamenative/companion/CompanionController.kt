package app.gamenative.companion

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.View
import androidx.core.content.ContextCompat
import app.gamenative.PrefManager
import app.gamenative.PluviaApp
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
            Timber.i("$TAG: shown on display ${target.displayId}")
        }.onFailure { Timber.w(it, "$TAG: failed to show companion presentation") }
    }

    private fun dismiss() {
        presentation?.let {
            runCatching { it.dismiss() }
        }
        presentation = null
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
