package app.gamenative.companion

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.gamenative.powercontrol.PowerManager
import app.gamenative.powercontrol.metrics.MetricsSnapshot
import kotlinx.coroutines.delay

private const val SPARKLINE_SAMPLES = 120

private val Inactive = CompanionColorScheme.onBackground.copy(alpha = 0.35f)

/**
 * T2 System panel: FPS with a frame-rate sparkline, CPU/GPU usage, thermals,
 * battery, and a bottleneck hint. Polls [PowerManager.latestMetrics] at 1 Hz,
 * the same cadence as the main-screen performance HUD.
 */
@Composable
fun SystemPanel() {
    var snapshot by remember { mutableStateOf<MetricsSnapshot?>(null) }
    val fpsHistory = remember { ArrayDeque<Float>(SPARKLINE_SAMPLES) }
    var batteryPercent by remember { mutableStateOf(-1) }
    var batteryPlugged by remember { mutableStateOf(false) }

    val context = LocalContext.current.applicationContext
    LaunchedEffect(Unit) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: return
                val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                if (level >= 0 && scale > 0) {
                    batteryPercent = (100 * level) / scale
                    batteryPlugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
                }
            }
        }
        var registered = false
        runCatching {
            context.registerReceiver(
                receiver,
                IntentFilter(Intent.ACTION_BATTERY_CHANGED),
                Context.RECEIVER_NOT_EXPORTED,
            ).let { sticky ->
                registered = true
                sticky?.let { receiver.onReceive(context, it) }
            }
        }
        try {
            while (true) {
                PowerManager.latestMetrics?.let {
                    snapshot = it
                    fpsHistory.addLast(it.fps)
                    while (fpsHistory.size > SPARKLINE_SAMPLES) fpsHistory.removeFirst()
                }
                delay(1000)
            }
        } finally {
            if (registered) runCatching { context.unregisterReceiver(receiver) }
        }
    }

    val s = snapshot
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(vertical = 12.dp),
    ) {
        if (s == null) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = "Waiting for performance data…",
                    fontSize = 15.sp,
                    color = Inactive,
                )
            }
            return@Column
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column {
                Text(
                    text = s.fps.toInt().toString(),
                    fontSize = 44.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = CompanionColorScheme.onBackground,
                )
                Text(text = "FPS", fontSize = 12.sp, color = Inactive)
            }
            Canvas(
                modifier = Modifier
                    .weight(1f)
                    .height(64.dp)
                    .background(CompanionColorScheme.surface),
            ) {
                drawFpsSparkline(fpsHistory.toList())
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
        UsageRow(label = "CPU", percent = s.cpuUsagePercent)
        Spacer(modifier = Modifier.height(8.dp))
        UsageRow(label = "GPU", percent = s.gpuUsagePercent)

        Spacer(modifier = Modifier.height(16.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            ThermalsText(cpuTempC = s.cpuTempC, gpuTempC = s.gpuTempC)
            BatteryText(percent = batteryPercent, plugged = batteryPlugged)
        }

        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = bottleneckHint(s),
            fontSize = 13.sp,
            color = CompanionColorScheme.onBackground.copy(alpha = 0.75f),
        )
    }
}

@Composable
private fun UsageRow(label: String, percent: Float?) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = label,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = Inactive,
            modifier = Modifier.width(40.dp),
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .height(10.dp)
                .background(CompanionColorScheme.surface),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(((percent ?: 0f).coerceIn(0f, 1f)))
                    .background(usageColor(percent)),
            )
        }
        Text(
            text = if (percent == null) "—" else "${percent.toInt()}%",
            fontSize = 13.sp,
            color = CompanionColorScheme.onBackground,
            modifier = Modifier.width(44.dp),
        )
    }
}

@Composable
private fun ThermalsText(cpuTempC: Int?, gpuTempC: Int?) {
    val parts = buildList {
        if (cpuTempC != null) add("CPU ${cpuTempC}\u00B0C")
        if (gpuTempC != null) add("GPU ${gpuTempC}\u00B0C")
    }
    Text(
        text = parts.joinToString("   ").ifEmpty { "Thermals —" },
        fontSize = 14.sp,
        color = thermalColor(cpuTempC ?: gpuTempC),
    )
}

@Composable
private fun BatteryText(percent: Int, plugged: Boolean) {
    Text(
        text = if (percent < 0) "Battery —" else if (plugged) "⚡ ${percent}%" else "🔋 ${percent}%",
        fontSize = 14.sp,
        color = CompanionColorScheme.onBackground,
    )
}

private fun bottleneckHint(s: MetricsSnapshot): String {
    val cpu = s.cpuUsagePercent
    val gpu = s.gpuUsagePercent
    if (cpu == null && gpu == null) return "No bottleneck data yet"
    val cpuHigh = cpu != null && cpu >= 85f
    val gpuHigh = gpu != null && gpu >= 85f
    return when {
        cpuHigh && gpuHigh -> "Fully loaded — both CPU and GPU near max"
        cpuHigh -> "CPU bound — the game is waiting on the processor"
        gpuHigh -> "GPU bound — the game is waiting on the renderer"
        else -> "Headroom available — neither core is saturated"
    }
}

private fun usageColor(percent: Float?): Color = when {
    percent == null -> CompanionColorScheme.surface
    percent >= 90f -> Color(0xFFE5535A)
    percent >= 70f -> Color(0xFFE5A35A)
    else -> Color(0xFF5AC88A)
}

private fun thermalColor(tempC: Int?): Color = when {
    tempC == null -> Inactive
    tempC >= 90 -> Color(0xFFE5535A)
    tempC >= 80 -> Color(0xFFE5A35A)
    else -> CompanionColorScheme.onBackground.copy(alpha = 0.85f)
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawFpsSparkline(samples: List<Float>) {
    if (samples.isEmpty()) return
    val min = samples.min()
    val max = samples.max()
    val range = (max - min).coerceAtLeast(1f)
    val points = ArrayList<Offset>(samples.size)
    val stepX = size.width / (SPARKLINE_SAMPLES - 1)
    samples.forEachIndexed { i, value ->
        val x = size.width - (samples.size - 1 - i) * stepX
        val y = size.height - ((value - min) / range * (size.height - 6f) + 3f)
        points.add(Offset(x, y))
    }
    drawPath(
        path = Path().apply { points.forEachIndexed { i, p -> if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) } },
        color = CompanionColorScheme.primary,
        style = Stroke(width = 3f, cap = StrokeCap.Round),
    )
}
