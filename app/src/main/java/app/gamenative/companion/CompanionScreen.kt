package app.gamenative.companion

import android.content.Context
import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.sp
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ViewModelStoreOwner
import androidx.savedstate.SavedStateRegistryOwner
import app.gamenative.R
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.delay

/**
 * Compose host for the companion Presentation (kept outside [CompanionRoot] so the content is
 * re-creatable). [ComposeView] is final, so this wraps one in a plain [FrameLayout] and exposes the
 * live session title via [title].
 */
class CompanionComposeView(
    context: Context,
    lifecycleOwner: LifecycleOwner,
) : FrameLayout(context) {
    private val titleState = mutableStateOf("Session")

    var title: String = "Session"
        set(value) {
            field = value
            titleState.value = value
        }

    init {
        // Compose looks the owners up from `contentChild` — the innermost view under
        // @android:id/content, which is THIS wrapper — and only walks UP from that view,
        // so ALL the owner tags must live here (a tag on the child ComposeView alone
        // is never seen). The ids come from each AAR's own R (non-transitive R build):
        // lifecycle-runtime, savedstate, lifecycle-viewmodel.
        setTag(androidx.lifecycle.runtime.R.id.view_tree_lifecycle_owner, lifecycleOwner)
        setTag(androidx.savedstate.R.id.view_tree_saved_state_registry_owner, lifecycleOwner as? SavedStateRegistryOwner)
        setTag(androidx.lifecycle.viewmodel.R.id.view_tree_view_model_store_owner, lifecycleOwner as? ViewModelStoreOwner)
        val composeView = ComposeView(context).apply {
            // Same three tags on the ComposeView itself — ViewTree*Owner.get walks up
            // from here too in some paths; harmless duplication keeps both views
            // resolvable no matter which one Compose starts from.
            setTag(androidx.lifecycle.runtime.R.id.view_tree_lifecycle_owner, lifecycleOwner)
            setTag(androidx.savedstate.R.id.view_tree_saved_state_registry_owner, lifecycleOwner as? SavedStateRegistryOwner)
            setTag(androidx.lifecycle.viewmodel.R.id.view_tree_view_model_store_owner, lifecycleOwner as? ViewModelStoreOwner)
        }
        composeView.setContent {
            MaterialTheme(colorScheme = CompanionColorScheme) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(CompanionColorScheme.background),
                ) {
                    val title by titleState
                    CompanionRoot(sessionTitle = title)
                }
            }
        }
        addView(
            composeView,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT),
        )
    }
}

internal val CompanionColorScheme = darkColorScheme().copy(
    background = Color(0xFF0C0E13),
    surface = Color(0xFF181C25),
    onBackground = Color(0xFFE8EAED),
    onSurface = Color(0xFFE8EAED),
    primary = Color(0xFF6FA8FF),
)

private enum class CompanionPanel { System, Touchpad, Data }

/**
 * T4: the companion surface branches between the two flows.
 *
 * Menu flow (the default) — while the in-game QuickMenu is open, the bottom screen hosts
 * that very menu (the same [CompanionController.menuContent] the main display would show),
 * with a close control (X) in the top-left; when it is closed the surface is simply dark.
 * Every menu action is identical to the main-display version because both surfaces draw
 * the one shared composable.
 *
 * Panel flow — the T1/T2/T3 panel bar ([PanelFlowContent]): System / Touchpad live, Data a
 * placeholder.
 *
 * The branch reads [CompanionController.menuHostingState] (snapshot state), which
 * [CompanionController] sets from `companionPanelFlowEnabled` when the presentation shows,
 * so the two surfaces stay in sync without re-reading the DataStore pref here.
 */
@Composable
fun CompanionRoot(sessionTitle: String = "Session") {
    val menuHosting by CompanionController.menuHostingState
    val settingsHosting by CompanionController.settingsHostingState
    when {
        menuHosting -> MenuFlowContent()
        // The settings page (including its tab submenus) renders here, on the bottom
        // display, instead of on the main one — the composable is shared with
        // PluviaMain's settings route (CompanionController.publishSettingsContent).
        settingsHosting -> CompanionController.currentSettingsContent()?.invoke()
            ?: PanelFlowContent(sessionTitle)
        else -> PanelFlowContent(sessionTitle)
    }
}

/**
 * T4 menu flow: the in-game QuickMenu on the companion surface, with a close (X) control.
 *
 * When the menu is open, [CompanionController.menuContent] — the single `QuickMenu` the
 * main display defines — is drawn here, so its state, actions and tab flow are identical
 * to the main-display version. The close control invokes [CompanionController.menuDismiss]
 * (the same `dismissOverlayMenu` the main display uses), which sets `showQuickMenu = false`,
 * resumes the game and leaves this surface dark.
 */
@Composable
private fun MenuFlowContent() {
    val menuContent by CompanionController.menuContentState
    val menuDismiss by CompanionController.menuDismissState
    val menuOpen by CompanionController.menuVisibleState

    Box(modifier = Modifier.fillMaxSize()) {
        // Local copy: `menuContent` is a delegated property, so the compiler can't smart-cast
        // it to non-null inside the `if` — bind it to a plain val first.
        val content = menuContent
        if (menuOpen && content != null) {
            // The in-game QuickMenu (own scrim + panel), shared with the main display.
            content()

            // Close (X): top-LEFT of the bottom-screen flow (DroidDeck-style). Closes the flow:
            // the surface goes dark and the game stays in the foreground, still running.
            CompanionCloseButton(
                modifier = Modifier.align(Alignment.TopStart),
                onClose = { menuDismiss?.invoke() },
            )
        }
    }
}

/**
 * DroidDeck-style on-screen close (top-left, round, subtle) — shared by the in-game
 * menu flow and the home panel flow so both look identical.
 */
@Composable
private fun CompanionCloseButton(modifier: Modifier = Modifier, onClose: () -> Unit) {
    IconButton(
        onClick = onClose,
        modifier = modifier
            .padding(12.dp)
            .size(44.dp)
            .background(Color(0x88000000), RoundedCornerShape(50)),
    ) {
        Icon(
            imageVector = Icons.Default.Close,
            contentDescription = stringResource(R.string.close),
            tint = CompanionColorScheme.onBackground,
        )
    }
}

/**
 * T1/T2/T3 panel flow: the panel bar (System · Touchpad · Data) with the
 * active panel below. System (T2) and Touchpad (T3) are live; Data (T4)
 * renders as a placeholder until its task lands.
 *
 * Home context only: a top-left on-screen X (same look as the in-game menu
 * close) hides the panel — the presentation window stays up but draws the
 * dark empty surface ([CompanionController.hideCompanion]); the physical BACK
 * key restores it ([CompanionController.handleBackKey]). During a session the
 * surface is always shown, so no close control is drawn.
 */
@Composable
private fun PanelFlowContent(sessionTitle: String) {
    val hidden by CompanionController.companionHiddenState
    val inSession by CompanionController.inSessionState
    val homeContext = !inSession
    // Hidden via the on-screen X: the window stays up but draws the dark empty surface;
    // the physical BACK key (CompanionController.handleBackKey) restores the panel.
    if (hidden) return
    val panel = remember { mutableStateOf(CompanionPanel.System) }
    val clock = remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        while (true) {
            clock.value = currentClock()
            delay(1000)
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = if (homeContext) 68.dp else 20.dp,
                        end = 20.dp,
                        top = 14.dp,
                        bottom = 10.dp,
                    ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "GAMENATIVE",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 3.sp,
                    color = CompanionColorScheme.primary,
                )
                Spacer(modifier = Modifier.weight(1f))
                CompanionPanel.entries.forEach { p ->
                    if (p != CompanionPanel.entries.first()) {
                        Spacer(modifier = Modifier.width(10.dp))
                    }
                    val live = p != CompanionPanel.Data
                    PanelTab(
                        label = p.name,
                        selected = panel.value == p,
                        enabled = live,
                        onClick = { if (live) panel.value = p },
                    )
                }
            }
            Divider()

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                when (panel.value) {
                    CompanionPanel.System -> SystemPanel()
                    CompanionPanel.Touchpad -> TouchpadPanel()
                    else -> PlaceholderPanel(label = panel.value.name)
                }
            }

            Divider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = sessionTitle,
                    fontSize = 13.sp,
                    color = CompanionColorScheme.onBackground.copy(alpha = 0.6f),
                )
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = clock.value,
                    fontSize = 13.sp,
                    color = CompanionColorScheme.onBackground.copy(alpha = 0.6f),
                )
            }
        }
        if (homeContext) {
            CompanionCloseButton(
                modifier = Modifier.align(Alignment.TopStart),
                onClose = { CompanionController.hideCompanion() },
            )
        }
    }
}

@Composable
private fun PlaceholderPanel(label: String) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            text = "$label — coming in the next companion task",
            fontSize = 14.sp,
            color = CompanionColorScheme.onBackground.copy(alpha = 0.35f),
        )
    }
}

@Composable
private fun Divider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(CompanionColorScheme.onBackground.copy(alpha = 0.12f)),
    )
}

@Composable
private fun PanelTab(label: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    Text(
        text = label,
        fontSize = 13.sp,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
        color = when {
            !enabled -> CompanionColorScheme.onBackground.copy(alpha = 0.35f)
            selected -> CompanionColorScheme.primary
            else -> CompanionColorScheme.onBackground.copy(alpha = 0.7f)
        },
        modifier = Modifier
            .then(if (enabled) Modifier.clickable { onClick() } else Modifier)
            .border(
                width = 1.dp,
                color = if (selected) CompanionColorScheme.primary
                else CompanionColorScheme.onBackground.copy(alpha = 0.15f),
                shape = shape,
            )
            .background(
                color = if (selected) CompanionColorScheme.primary.copy(alpha = 0.15f)
                else Color.Transparent,
                shape = shape,
            )
            .padding(horizontal = 16.dp, vertical = 6.dp),
    )
}

private fun currentClock(): String {
    val tz = TimeZone.getTimeZone("GMT+8")
    val format = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).apply { timeZone = tz }
    return format.format(Date())
}
