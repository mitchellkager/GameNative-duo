package app.gamenative.companion

import android.app.Presentation
import android.content.Context
import android.os.Bundle
import android.view.Display
import android.view.WindowManager

/**
 * Fullscreen, non-focusable Presentation for the companion surface.
 * NOT_FOCUSABLE | NOT_TOUCH_MODAL mirrors the game-swap presentation: the companion
 * never steals input from the session on the main display.
 */
class CompanionPresentation(
    context: Context,
    display: Display,
) : Presentation(context, display) {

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
        composeView = CompanionComposeView(context).also {
            it.title = title
            setContentView(it)
        }
    }
}
