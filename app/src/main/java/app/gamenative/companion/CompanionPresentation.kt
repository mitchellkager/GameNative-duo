package app.gamenative.companion

import android.app.Presentation
import android.content.Context
import android.os.Bundle
import android.view.Display
import android.view.WindowManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry

/**
 * Fullscreen, non-focusable Presentation for the companion surface.
 * NOT_FOCUSABLE | NOT_TOUCH_MODAL mirrors the game-swap presentation: the companion
 * never steals input from the session on the main display.
 *
 * Implements [LifecycleOwner] for the Compose content: Compose finds its lifecycle owner
 * by walking the view tree up from the [androidx.compose.ui.platform.ComposeView] checking
 * the `view_tree_lifecycle_owner` tag (written by [CompanionComposeView]). An
 * [android.app.Activity] gets that tag for free; a [Presentation] does not, so without
 * this the companion composition is never created (blank surface).
 */
class CompanionPresentation(
    context: Context,
    display: Display,
) : Presentation(context, display), LifecycleOwner {

    private val lifecycleRegistry = LifecycleRegistry(this)

    override val lifecycle: Lifecycle get() = lifecycleRegistry

    var title: String = "Session"
        set(value) {
            field = value
            composeView?.title = value
        }

    private var composeView: CompanionComposeView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window?.setFlags(
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        )
        // A Presentation has no activity-style pause/resume cycle, so advance the registry
        // straight to RESUME: the composition then starts as soon as the ComposeView
        // attaches (DisposeOnDetachedFromWindow), and dismiss() walks back down in onStop().
        if (lifecycleRegistry.currentState == Lifecycle.State.INITIALIZED) {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        composeView = CompanionComposeView(context, this).also {
            it.title = title
            setContentView(it)
        }
    }

    override fun onStop() {
        super.onStop()
        // Dialog.dismiss() calls onStop() before removing the decor view (which disposes
        // the composition); step the registry down to STOP.
        if (lifecycleRegistry.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        // Final teardown for the (already detached) window: dispose the registry so the
        // presentation can never leak a RESUMED lifecycle into GC'd state.
        if (lifecycleRegistry.currentState.isAtLeast(Lifecycle.State.CREATED)) {
            if (lifecycleRegistry.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
            }
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        }
    }
}
