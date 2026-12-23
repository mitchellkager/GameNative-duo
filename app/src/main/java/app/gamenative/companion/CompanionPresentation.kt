package app.gamenative.companion

import android.app.Presentation
import android.content.Context
import android.os.Bundle
import android.view.Display
import android.view.WindowManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner

/**
 * Fullscreen, non-focusable Presentation for the companion surface.
 * NOT_FOCUSABLE | NOT_TOUCH_MODAL mirrors the game-swap presentation: the companion
 * never steals input from the session on the main display.
 *
 * Implements [LifecycleOwner], [SavedStateRegistryOwner] and [ViewModelStoreOwner] for
 * the Compose content: Compose finds its owners by walking the view tree up from the
 * [androidx.compose.ui.platform.ComposeView] checking the `view_tree_lifecycle_owner`,
 * `view_tree_saved_state_registry_owner` and `view_tree_view_model_store_owner` tags
 * (written by [CompanionComposeView]). An [android.app.Activity] gets those tags for
 * free; a [Presentation] does not, so without them the composition is never created
 * (blank surface) or crashes on attach (`ViewTreeSavedStateRegistryOwner` lookup).
 */
class CompanionPresentation(
    context: Context,
    display: Display,
) : Presentation(context, display),
    LifecycleOwner,
    SavedStateRegistryOwner,
    ViewModelStoreOwner {

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateRegistryController = SavedStateRegistryController.create(this)
    private val companionViewModelStore = ViewModelStore()

    override val lifecycle: Lifecycle get() = lifecycleRegistry

    override val savedStateRegistry: SavedStateRegistry
        get() = savedStateRegistryController.savedStateRegistry

    override val viewModelStore: ViewModelStore
        get() = companionViewModelStore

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
        // Order matters: performRestore(null) MUST run while the lifecycle is still
        // INITIALIZED — it internally calls performAttach(), which throws if the owner
        // is already beyond INITIALIZED. Doing it after RESUME would throw here and
        // silently kill show() upstream.
        if (lifecycleRegistry.currentState == Lifecycle.State.INITIALIZED) {
            // No saved state on first show; restore (and attach) the registry first.
            savedStateRegistryController.performRestore(null)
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
        // Final teardown for the (already detached) window: dispose the owners so the
        // presentation can never leak a RESUMED lifecycle into GC'd state. No
        // performRestore here — the registry was restored once in onCreate and a
        // second restore throws.
        if (lifecycleRegistry.currentState.isAtLeast(Lifecycle.State.CREATED)) {
            if (lifecycleRegistry.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
            }
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        }
        companionViewModelStore.clear()
    }
}
