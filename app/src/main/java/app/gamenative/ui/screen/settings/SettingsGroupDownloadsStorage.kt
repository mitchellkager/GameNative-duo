package app.gamenative.ui.screen.settings

import android.os.storage.StorageManager
import app.gamenative.PrefManager
import app.gamenative.R
import app.gamenative.ui.component.ThemedSlider
import app.gamenative.ui.component.dialog.SingleChoiceDialog
import app.gamenative.ui.component.settings.SettingsListDropdown
import app.gamenative.ui.component.settings.SettingsMenuLink
import app.gamenative.ui.component.settings.SettingsSwitch
import app.gamenative.ui.theme.PluviaTheme
import app.gamenative.ui.theme.settingsTileColorsAlt
import app.gamenative.utils.InstallVolumes
import app.gamenative.utils.StorageUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Map
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.alorma.compose.settings.ui.SettingsGroup
import java.io.File
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/**
 * Downloads & Storage section: download behaviour (Wi-Fi only, speed, install volume,
 * Steam download server) plus the save-backups count. Split out of
 * [SettingsGroupInterface] as its own settings submenu — the moved code is unchanged.
 */
@Composable
fun SettingsGroupDownloadsStorage() {
    val context = LocalContext.current

    // Load Steam regions from assets
    val steamRegionsMap: Map<Int, String> = remember {
        val jsonString = context.assets.open("steam_regions.json").bufferedReader().use { it.readText() }
        Json.decodeFromString<Map<String, String>>(jsonString).mapKeys { it.key.toInt() }
    }
    val steamRegionsList = remember {
        // Always put 'Automatic' (id 0) first, then sort the rest alphabetically
        val entries = steamRegionsMap.toList()
        val (autoEntries, otherEntries) = entries.partition { it.first == 0 }
        autoEntries + otherEntries.sortedBy { it.second }
    }
    var openRegionDialog by rememberSaveable { mutableStateOf(false) }
    var selectedRegionIndex by rememberSaveable { mutableStateOf(
        steamRegionsList.indexOfFirst { it.first == PrefManager.cellId }.takeIf { it >= 0 } ?: 0
    ) }

    // Downloads settings
    SettingsGroup() {
        var wifiOnlyDownload by rememberSaveable { mutableStateOf(PrefManager.downloadOnWifiOnly) }
        SettingsSwitch(
            colors = settingsTileColorsAlt(),
            title = { Text(text = stringResource(R.string.settings_interface_wifi_only_title)) },
            subtitle = { Text(text = stringResource(R.string.settings_interface_wifi_only_subtitle)) },
            state = wifiOnlyDownload,
            onCheckedChange = {
                wifiOnlyDownload = it
                PrefManager.downloadOnWifiOnly = it
            },
        )

        // Download speed setting
        val downloadSpeedLabels = listOf(
            stringResource(R.string.settings_download_slow),
            stringResource(R.string.settings_download_medium),
            stringResource(R.string.settings_download_fast),
            stringResource(R.string.settings_download_blazing),
        )
        val downloadSpeedValues = remember { listOf(8, 16, 24, 32) }
        var downloadSpeedValue by rememberSaveable {
            mutableStateOf(
                downloadSpeedValues.indexOf(PrefManager.downloadSpeed).takeIf { it >= 0 }?.toFloat() ?: 2f
            )
        }
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            Text(
                text = stringResource(R.string.settings_download_speed),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(modifier = Modifier.size(4.dp))
            Text(
                text = stringResource(R.string.settings_download_heat_warning),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.size(8.dp))
            ThemedSlider(
                value = downloadSpeedValue,
                onValueChange = { newIndex ->
                    downloadSpeedValue = newIndex
                    val index = newIndex.roundToInt().coerceIn(0, 3)
                    PrefManager.downloadSpeed = downloadSpeedValues[index]
                },
                valueRange = 0f..3f,
                steps = 2, // Creates exactly 4 positions: 0, 1, 2, 3
                colors = PluviaTheme.sliderColors()
            )
            // Labels below slider
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                downloadSpeedLabels.forEach { label ->
                    Text(
                        text = label,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.width(60.dp)
                    )
                }
            }
        }

        val ctx = LocalContext.current
        val sm = ctx.getSystemService(StorageManager::class.java)

        // All writable install target volumes (SD / USB / adopted primary storage).
        // getExternalFilesDirs misses USB OTG on most devices, so StorageUtils also
        // enumerates StorageManager.storageVolumes and synthesizes the per-app files dir.
        // Runs off the composition thread because synthesizing the USB candidate
        // may need mkdirs() on first plug-in.
        val externalStorageFallbackLabel = stringResource(R.string.storage_external)
        val dirs by produceState(initialValue = emptyList<File>(), ctx) {
            value = withContext(Dispatchers.IO) {
                StorageUtils.getExternalInstallTargets(ctx)
            }
        }

        // Labels the user sees
        val labels = remember(dirs) {
            dirs.map { dir ->
                StorageUtils.findStorageVolume(sm, dir)?.getDescription(ctx) ?: externalStorageFallbackLabel
            }
        }
        // "Default install volume": internal drive plus every writable external
        // volume, replacing the old "Write to external storage" switch and the
        // "Storage volume" dropdown. "" means internal.
        var selectedInstallVolume by rememberSaveable {
            mutableStateOf(InstallVolumes.defaultVolume(ctx).orEmpty())
        }
        // Match the stored path against the discovered dirs (a legacy value may be
        // the per-app files dir rather than the public root); fall back to internal.
        val installVolumeIndex = remember(dirs, selectedInstallVolume) {
            if (selectedInstallVolume.isEmpty()) 0 else (dirs.indexOfFirst { dir ->
                    dir.absolutePath == selectedInstallVolume ||
                        StorageUtils.preferredInstallRoot(dir) == selectedInstallVolume
                } + 1).takeIf { it >= 1 } ?: 0
        }
        SettingsListDropdown(
            title = { Text(text = stringResource(R.string.settings_interface_default_install_volume_title)) },
            items = listOf(
                stringResource(R.string.install_storage_volume_internal)
            ) + labels,
            value = installVolumeIndex,
            onItemSelected = { idx ->
                // Item 0 is the internal volume; external item at dropdown index idx
                // maps to dirs[idx - 1] (items = [internal] + labels).
                val path = (if (idx == 0) null else dirs.getOrNull(idx - 1))
                    ?.let { StorageUtils.preferredInstallRoot(it) }
                    .orEmpty()
                selectedInstallVolume = path
                InstallVolumes.persist(ctx, path.takeIf { it.isNotBlank() })
            },
            colors = settingsTileColorsAlt(),
        )
        // Steam download server selection
        SettingsMenuLink(
            colors = settingsTileColorsAlt(),
            title = { Text(text = stringResource(R.string.settings_interface_download_server_title)) },
            subtitle = {
                Text(text = steamRegionsList.getOrNull(selectedRegionIndex)?.second ?: stringResource(R.string.settings_region_default))
            },
            onClick = { openRegionDialog = true },
        )
    }

    SettingsGroup() {
        val saveBackupValues = remember { listOf(0, 1, 3, 5, 10) }
        val saveBackupLabels = saveBackupValues.map {
            if (it == 0) stringResource(R.string.settings_save_backups_off) else it.toString()
        }
        var saveBackupIndex by rememberSaveable {
            mutableStateOf(saveBackupValues.indexOf(PrefManager.saveBackupsToKeep).takeIf { it >= 0 } ?: 2)
        }
        SettingsListDropdown(
            title = { Text(text = stringResource(R.string.settings_save_backups_to_keep)) },
            items = saveBackupLabels,
            value = saveBackupIndex,
            onItemSelected = { idx ->
                saveBackupIndex = idx
                PrefManager.saveBackupsToKeep = saveBackupValues[idx]
            },
            colors = settingsTileColorsAlt(),
        )
    }

    // Steam Download Server choice dialog
    SingleChoiceDialog(
        openDialog = openRegionDialog,
        icon = Icons.Default.Map,
        iconDescription = stringResource(R.string.settings_interface_download_server_title),
        title = stringResource(R.string.settings_interface_download_server_title),
        items = steamRegionsList.map { it.second },
        currentItem = selectedRegionIndex,
        onSelected = { index ->
            selectedRegionIndex = index
            val selectedId = steamRegionsList[index].first
            PrefManager.cellId = selectedId
            PrefManager.cellIdManuallySet = selectedId != 0
        },
        onDismiss = { openRegionDialog = false },
    )
}

@Preview(showBackground = true)
@Composable
private fun SettingsGroupDownloadsStoragePreview() {
    PluviaTheme {
        SettingsGroupDownloadsStorage()
    }
}
