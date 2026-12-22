package app.gamenative.companion

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import app.gamenative.PluviaApp
import com.winlator.widget.TouchpadView

/**
 * T3: the DroidDeck-style touchpad, hosted on the companion display.
 *
 * Reuses the main-screen [TouchpadView] (Winlator lineage) exactly the way
 * `ExternalDisplayPresentation` does: a fullscreen view bound to the session's
 * [com.winlator.xserver.XServer], so gestures are converted to pointer events and
 * injected into the game with zero new protocol surface.
 *
 * Touchpad mode mirrors the guest's input mode (mouse vs simulated touchscreen),
 * and the four-finger tap is a no-op by default (owner decision; mapping comes in a follow-up).
 */
@Composable
fun TouchpadPanel() {
    val context = LocalContext.current
    val xServer = PluviaApp.xServerView?.getxServer()
    if (xServer == null) {
        Box(modifier = Modifier.fillMaxSize())
        return
    }
    val primary = PluviaApp.touchpadView
    AndroidView(
        modifier = Modifier
            .fillMaxSize()
            .background(CompanionColorScheme.surface),
        factory = { ctx ->
            TouchpadView(ctx, xServer, false).apply {
                primary?.let { setSimTouchScreen(it.isSimTouchScreen) }
                setFourFingersTapCallback { /* no-op by default */ }
            }
        },
        update = { pad ->
            primary?.let { pad.setSimTouchScreen(it.isSimTouchScreen) }
        },
    )
}
