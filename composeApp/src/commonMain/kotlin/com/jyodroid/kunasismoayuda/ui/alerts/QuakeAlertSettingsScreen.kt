package com.jyodroid.kunasismoayuda.ui.alerts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.jyodroid.kunasismoayuda.core.domain.model.AlertIntensity
import com.jyodroid.kunasismoayuda.core.domain.model.Country
import com.jyodroid.kunasismoayuda.core.domain.model.CountryRegions
import com.jyodroid.kunasismoayuda.core.domain.model.QuakeAlertSettings
import com.jyodroid.kunasismoayuda.core.domain.model.Region
import com.jyodroid.kunasismoayuda.resources.Res
import com.jyodroid.kunasismoayuda.resources.alerts_android_tip
import com.jyodroid.kunasismoayuda.resources.alerts_country
import com.jyodroid.kunasismoayuda.resources.alerts_distance_desc
import com.jyodroid.kunasismoayuda.resources.alerts_distance_km
import com.jyodroid.kunasismoayuda.resources.alerts_distance_title
import com.jyodroid.kunasismoayuda.resources.alerts_enable
import com.jyodroid.kunasismoayuda.resources.alerts_felt_warning
import com.jyodroid.kunasismoayuda.resources.alerts_intensity_desc
import com.jyodroid.kunasismoayuda.resources.alerts_intensity_felt
import com.jyodroid.kunasismoayuda.resources.alerts_intensity_felt_desc
import com.jyodroid.kunasismoayuda.resources.alerts_intensity_strong
import com.jyodroid.kunasismoayuda.resources.alerts_intensity_strong_desc
import com.jyodroid.kunasismoayuda.resources.alerts_intensity_title
import com.jyodroid.kunasismoayuda.resources.alerts_intensity_very_strong
import com.jyodroid.kunasismoayuda.resources.alerts_intensity_very_strong_desc
import com.jyodroid.kunasismoayuda.resources.alerts_intro
import com.jyodroid.kunasismoayuda.resources.alerts_location_city
import com.jyodroid.kunasismoayuda.resources.alerts_location_current
import com.jyodroid.kunasismoayuda.resources.alerts_location_desc
import com.jyodroid.kunasismoayuda.resources.alerts_location_device
import com.jyodroid.kunasismoayuda.resources.alerts_location_for_city
import com.jyodroid.kunasismoayuda.resources.alerts_location_none
import com.jyodroid.kunasismoayuda.resources.alerts_location_title
import com.jyodroid.kunasismoayuda.resources.alerts_location_unavailable
import com.jyodroid.kunasismoayuda.resources.alerts_not_available
import com.jyodroid.kunasismoayuda.resources.alerts_not_early
import com.jyodroid.kunasismoayuda.resources.ic_back
import com.jyodroid.kunasismoayuda.resources.alerts_open_settings
import com.jyodroid.kunasismoayuda.resources.alerts_permission_denied
import com.jyodroid.kunasismoayuda.resources.alerts_recommended
import com.jyodroid.kunasismoayuda.resources.alerts_reset
import com.jyodroid.kunasismoayuda.resources.alerts_status_active
import com.jyodroid.kunasismoayuda.resources.alerts_status_error
import com.jyodroid.kunasismoayuda.resources.alerts_syncing
import com.jyodroid.kunasismoayuda.resources.alerts_turn_off
import com.jyodroid.kunasismoayuda.resources.alerts_unsupported
import com.jyodroid.kunasismoayuda.ui.alerts.QuakeAlertSubscriptions.SyncResult
import com.jyodroid.kunasismoayuda.ui.platform.rememberNotificationPermission
import com.jyodroid.kunasismoayuda.ui.platform.rememberNotificationsGranted
import com.jyodroid.kunasismoayuda.ui.settings.labelRes
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * "Alertas de sismo": on/off, area, max distance, min intensity and "Restablecer valores recomendados".
 * All of it stays on the device. [showSystemAlertsTip] = Android (its built-in Earthquake Alerts).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QuakeAlertSettingsScreen(
    state: QuakeAlertUiState,
    country: Country,
    showSystemAlertsTip: Boolean,
    onEnable: (Boolean) -> Unit,
    onPermissionDenied: () -> Unit,
    onPermissionGranted: () -> Unit,
    onDistance: (Int) -> Unit,
    onIntensity: (AlertIntensity) -> Unit,
    onUseDeviceLocation: () -> Unit,
    onChooseCity: (Region) -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val s = state.settings
    val grantedState = remember { mutableStateOf(false) }
    val permission = rememberNotificationPermission { granted ->
        grantedState.value = granted
        if (granted) onEnable(true) else onPermissionDenied()
    }
    // Seeded before anything reads it in this frame (no first frame of "not allowed").
    remember(permission) { grantedState.value = permission.isGranted() }
    // Re-checked on resume: coming back from the system settings updates the screen.
    val granted by rememberNotificationsGranted(permission, grantedState)
    // Alerts only work with both: the switch never shows "on" next to "we can't alert you".
    val active = s.enabled && granted
    // Allowed in system settings after it was denied while turning alerts on: turn them on, as asked.
    LaunchedEffect(granted) { if (granted) onPermissionGranted() }

    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(Res.string.alerts_intro), style = MaterialTheme.typography.bodyLarge)
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
            Text(
                stringResource(Res.string.alerts_not_early),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(12.dp),
            )
        }

        if (!state.supported) {
            Text(stringResource(Res.string.alerts_unsupported), style = MaterialTheme.typography.bodyLarge)
            return@Column
        }

        // On/off. Turning on asks for the notification permission first.
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(
                value = active,
                role = Role.Switch,
                onValueChange = { on ->
                    if (!on) onEnable(false) else if (permission.isGranted()) onEnable(true) else permission.request()
                },
            ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(Res.string.alerts_enable),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            Switch(checked = active, onCheckedChange = null)
        }

        // Status, announced politely to screen readers.
        Box(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
            val denied = (state.permissionDenied || s.enabled) && !granted
            when {
                denied -> ErrorStatus(Res.string.alerts_permission_denied) {
                    if (permission.canOpenSettings) {
                        // The way out of this state, so the card's main (filled) action.
                        Button(
                            onClick = permission::openSettings,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) { Text(stringResource(Res.string.alerts_open_settings)) }
                    }
                    // The switch reads "off" here, so turning alerts off for good needs its own button.
                    if (s.enabled) {
                        TextButton(onClick = { onEnable(false) }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(stringResource(Res.string.alerts_turn_off))
                        }
                    }
                }
                !s.enabled -> Unit
                state.syncing -> Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CircularProgressIndicator(Modifier.size(24.dp))
                    Text(stringResource(Res.string.alerts_syncing), style = MaterialTheme.typography.bodyMedium)
                }
                state.result == SyncResult.OK -> StatusText(Res.string.alerts_status_active)
                state.result == SyncResult.NO_LOCATION -> ErrorStatus(Res.string.alerts_location_none)
                state.result == SyncResult.LOCATION_UNAVAILABLE -> ErrorStatus(Res.string.alerts_location_unavailable)
                state.result == SyncResult.NOT_AVAILABLE -> ErrorStatus(
                    Res.string.alerts_not_available,
                    s.alertCountry?.let { stringResource(it.labelRes()) }.orEmpty(),
                )
                state.result == SyncResult.FAILED -> ErrorStatus(Res.string.alerts_status_error)
            }
        }

        HorizontalDivider()

        // Area
        SectionTitle(Res.string.alerts_location_title)
        Text(stringResource(Res.string.alerts_location_desc), style = MaterialTheme.typography.bodyMedium)
        var cityMenu by remember { mutableStateOf(false) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = s.useDeviceLocation,
                onClick = onUseDeviceLocation,
                label = { Text(stringResource(Res.string.alerts_location_device)) },
                modifier = Modifier.heightIn(min = 48.dp),
            )
            Box {
                val cityLabel = s.cityName ?: stringResource(Res.string.alerts_location_city)
                FilterChip(
                    selected = !s.useDeviceLocation,
                    onClick = { cityMenu = true },
                    label = { Text(cityLabel) },
                    // A down arrow: it opens a list (decorative; the semantics below say so).
                    trailingIcon = {
                        Icon(
                            painterResource(Res.drawable.ic_back),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp).rotate(-90f),
                        )
                    },
                    // It opens a list: announce it as one, not as a checkbox.
                    modifier = Modifier.heightIn(min = 48.dp).clearAndSetSemantics {
                        role = Role.DropdownList
                        contentDescription = cityLabel
                        selected = !s.useDeviceLocation
                        onClick { cityMenu = true; true }
                    },
                )
                DropdownMenu(expanded = cityMenu, onDismissRequest = { cityMenu = false }) {
                    CountryRegions.of(country).sortedBy { it.name }.forEach { region ->
                        DropdownMenuItem(
                            text = { Text("${region.name} (${region.department})") },
                            onClick = {
                                cityMenu = false
                                onChooseCity(region)
                            },
                        )
                    }
                }
            }
        }
        // Only while alerts are on AND allowed: "Alertas para tu ubicación actual" next to a switch that's
        // off misleads, and so does it next to the "we can't alert you" card.
        if (active && s.isAreaCovered) {
            val areaText = when {
                s.cellLat == null -> null // the status above already says there's no area yet
                s.useDeviceLocation -> stringResource(Res.string.alerts_location_current)
                else -> stringResource(Res.string.alerts_location_for_city, s.cityName.orEmpty())
            }
            areaText?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            // The area's own country, which can differ from the one being browsed.
            s.alertCountry?.let { c ->
                Text(
                    stringResource(Res.string.alerts_country, stringResource(c.labelRes())),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        HorizontalDivider()

        // Distance
        SectionTitle(Res.string.alerts_distance_title)
        Text(stringResource(Res.string.alerts_distance_desc), style = MaterialTheme.typography.bodyMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QuakeAlertSettings.DISTANCE_OPTIONS_KM.forEach { km ->
                val label = stringResource(Res.string.alerts_distance_km, km)
                FilterChip(
                    selected = s.maxDistanceKm == km,
                    onClick = { onDistance(km) },
                    label = {
                        Text(
                            if (km == QuakeAlertSettings.DEFAULT_DISTANCE_KM) {
                                "$label · ${stringResource(Res.string.alerts_recommended)}"
                            } else {
                                label
                            },
                        )
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
        }

        HorizontalDivider()

        // Intensity
        SectionTitle(Res.string.alerts_intensity_title)
        Text(stringResource(Res.string.alerts_intensity_desc), style = MaterialTheme.typography.bodyMedium)
        Column(Modifier.selectableGroup()) {
            AlertIntensity.entries.forEach { level ->
                IntensityOption(
                    level = level,
                    selected = s.intensity == level,
                    recommended = level == QuakeAlertSettings.DEFAULT_INTENSITY,
                    onSelect = { onIntensity(level) },
                )
            }
        }
        if (s.intensity == AlertIntensity.FELT) {
            Text(
                stringResource(Res.string.alerts_felt_warning),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        OutlinedButton(
            onClick = onReset,
            enabled = !s.isRecommended,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) {
            Text(stringResource(Res.string.alerts_reset))
        }

        if (showSystemAlertsTip) {
            HorizontalDivider()
            Text(
                stringResource(Res.string.alerts_android_tip),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SectionTitle(res: StringResource) {
    Text(
        stringResource(res),
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.semantics { heading() },
    )
}

@Composable
private fun StatusText(res: StringResource) {
    Text(stringResource(res), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
}

/** A problem, on the error container (the strong red is too dim as small text on the dark background). */
@Composable
private fun ErrorStatus(res: StringResource, vararg args: Any, action: @Composable () -> Unit = {}) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        ),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(res, *args), style = MaterialTheme.typography.bodyMedium)
            action()
        }
    }
}

@Composable
private fun IntensityOption(level: AlertIntensity, selected: Boolean, recommended: Boolean, onSelect: () -> Unit) {
    val (title, desc) = when (level) {
        AlertIntensity.FELT -> Res.string.alerts_intensity_felt to Res.string.alerts_intensity_felt_desc
        AlertIntensity.STRONG -> Res.string.alerts_intensity_strong to Res.string.alerts_intensity_strong_desc
        AlertIntensity.VERY_STRONG -> Res.string.alerts_intensity_very_strong to Res.string.alerts_intensity_very_strong_desc
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RadioButton(selected = selected, onClick = null)
        Column(Modifier.weight(1f)) {
            val name = stringResource(title)
            Text(
                if (recommended) "$name · ${stringResource(Res.string.alerts_recommended)}" else name,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
            )
            Text(stringResource(desc), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
