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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.sp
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
class CompanionComposeView(context: Context) : FrameLayout(context) {
    private val titleState = mutableStateOf("Session")

    var title: String = "Session"
        set(value) {
            field = value
            titleState.value = value
        }

    init {
        val composeView = ComposeView(context)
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
 * Companion root layout: the panel bar (System · Touchpad · Data) with the
 * active panel below. System (T2) and Touchpad (T3) are live; Data (T4)
 * renders as a placeholder until its task lands.
 */
@Composable
fun CompanionRoot(sessionTitle: String = "Session") {
    val panel = remember { mutableStateOf(CompanionPanel.System) }
    val clock = remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        while (true) {
            clock.value = currentClock()
            delay(1000)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 10.dp),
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
