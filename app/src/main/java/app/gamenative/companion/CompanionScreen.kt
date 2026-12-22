package app.gamenative.companion

import android.content.Context
import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay

/**
 * Compose host for the companion surface. A [FrameLayout] wrapping a [ComposeView] (which is
 * final and cannot be subclassed); owns the session title as compose state so the
 * Presentation can update it without recreating the view.
 */
class CompanionComposeView(context: Context) : FrameLayout(context) {

    private val titleState = mutableStateOf("Session")

    var title: String
        get() = titleState.value
        set(value) {
            titleState.value = value
        }

    init {
        val composeView = ComposeView(context)
        composeView.setContent {
            MaterialTheme(colorScheme = CompanionColorScheme) {
                CompanionRoot(title = titleState.value)
            }
        }
        addView(composeView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }
}

private val CompanionColorScheme = darkColorScheme().copy(
    background = Color(0xFF0E1116),
    surface = Color(0xFF14181F),
    onBackground = Color(0xFFE8EAED),
    onSurface = Color(0xFFE8EAED),
    primary = Color(0xFF7AB8FF),
    onPrimary = Color(0xFF0E1116),
)

private val TimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

/**
 * T1 placeholder surface: identity, session title, and a clock.
 * T2 replaces the center with the System panel and adds the panel bar.
 */
@Composable
fun CompanionRoot(title: String) {
    var now by remember { mutableStateOf(LocalTime.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = LocalTime.now()
            delay(1000)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(CompanionColorScheme.background),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "GAMENATIVE",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = CompanionColorScheme.primary,
                )
                Text(
                    text = now.format(TimeFormatter),
                    fontSize = 12.sp,
                    color = CompanionColorScheme.onBackground.copy(alpha = 0.7f),
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = title,
                fontSize = 22.sp,
                fontWeight = FontWeight.SemiBold,
                color = CompanionColorScheme.onBackground,
            )
            Spacer(modifier = Modifier.weight(1f))
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "Companion screen",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    color = CompanionColorScheme.onBackground,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "System, touchpad and data panels are on the way.",
                    fontSize = 13.sp,
                    color = CompanionColorScheme.onBackground.copy(alpha = 0.6f),
                )
            }
        }
    }
}
