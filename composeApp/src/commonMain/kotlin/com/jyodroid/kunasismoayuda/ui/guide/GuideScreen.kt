package com.jyodroid.kunasismoayuda.ui.guide

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Tab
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
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.jyodroid.kunasismoayuda.core.data.remote.PRIVACY_URL
import com.jyodroid.kunasismoayuda.core.domain.model.Country
import com.jyodroid.kunasismoayuda.resources.Res
import com.jyodroid.kunasismoayuda.resources.alerts_guide_entry_desc
import com.jyodroid.kunasismoayuda.resources.alerts_guide_entry_paused
import com.jyodroid.kunasismoayuda.resources.alerts_title
import com.jyodroid.kunasismoayuda.resources.guide_channels
import com.jyodroid.kunasismoayuda.resources.guide_privacy
import com.jyodroid.kunasismoayuda.resources.guide_tips
import com.jyodroid.kunasismoayuda.resources.ic_back
import com.jyodroid.kunasismoayuda.resources.ic_warning
import com.jyodroid.kunasismoayuda.resources.mod_entry
import com.jyodroid.kunasismoayuda.ui.help.HelpDirectoryScreen
import com.jyodroid.kunasismoayuda.ui.tips.SafetyTipsScreen
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private enum class GuideSection { CHANNELS, TIPS }

@Composable
fun GuideScreen(
    country: Country,
    onModeration: () -> Unit,
    // When a hazard is active, the Tips lead with During/After (what to do NOW) instead of Before.
    hazardActive: Boolean = false,
    // Open on the Tips tab (e.g. from a quake's "Qué hacer después de un sismo"); [onTipsOpened] then
    // clears the request, so a later visit opens on Channels as usual.
    openTips: Boolean = false,
    onTipsOpened: () -> Unit = {},
    // Entry to the "Alertas de sismo" settings; null hides it (no push on this platform).
    onQuakeAlerts: (() -> Unit)? = null,
    // Alerts are on but notifications aren't allowed: the entry says they're paused.
    alertsPaused: Boolean = false,
    modifier: Modifier = Modifier,
) {
    // Not keyed on openTips: clearing the request must not flip the tab back on the same visit.
    var section by remember { mutableStateOf(if (openTips) GuideSection.TIPS else GuideSection.CHANNELS) }
    LaunchedEffect(openTips) {
        if (openTips) {
            section = GuideSection.TIPS
            onTipsOpened()
        }
    }
    Column(modifier.fillMaxSize()) {
        onQuakeAlerts?.let { QuakeAlertsEntry(it, paused = alertsPaused) }
        SecondaryTabRow(selectedTabIndex = section.ordinal) {
            Tab(
                selected = section == GuideSection.CHANNELS,
                onClick = { section = GuideSection.CHANNELS },
                text = { Text(stringResource(Res.string.guide_channels)) },
                modifier = Modifier.heightIn(min = 48.dp),
            )
            Tab(
                selected = section == GuideSection.TIPS,
                onClick = { section = GuideSection.TIPS },
                text = { Text(stringResource(Res.string.guide_tips)) },
                modifier = Modifier.heightIn(min = 48.dp),
            )
        }
        Box(Modifier.weight(1f).fillMaxSize()) {
            when (section) {
                GuideSection.CHANNELS -> HelpDirectoryScreen(country)
                GuideSection.TIPS -> SafetyTipsScreen(country, hazardActive = hazardActive)
            }
        }
        // Bottom row: the public "Privacy & Terms" link (left) + the discreet moderation entry (right).
        val uriHandler = LocalUriHandler.current
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(
                onClick = { uriHandler.openUri(PRIVACY_URL) },
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(
                    text = stringResource(Res.string.guide_privacy),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = onModeration, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(
                    text = stringResource(Res.string.mod_entry),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** A compact row leading to the quake-alert settings, above the Guide tabs. */
@Composable
private fun QuakeAlertsEntry(onClick: () -> Unit, paused: Boolean) {
    ListItem(
        headlineContent = { Text(stringResource(Res.string.alerts_title)) },
        supportingContent = {
            if (paused) {
                Text(stringResource(Res.string.alerts_guide_entry_paused), color = MaterialTheme.colorScheme.onTertiaryContainer)
            } else {
                Text(stringResource(Res.string.alerts_guide_entry_desc))
            }
        },
        // A paused setting is a warning, not an emergency: the red stays for SOS and the 123 card below.
        leadingContent = if (paused) {
            {
                Icon(
                    painterResource(Res.drawable.ic_warning),
                    contentDescription = null, // the text says it
                    tint = MaterialTheme.colorScheme.onTertiaryContainer,
                )
            }
        } else {
            null
        },
        // Decorative: the row itself is the button.
        trailingContent = {
            Icon(
                painterResource(Res.drawable.ic_back),
                contentDescription = null,
                modifier = Modifier.size(20.dp).scale(scaleX = -1f, scaleY = 1f),
            )
        },
        colors = if (paused) {
            ListItemDefaults.colors(
                containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                headlineColor = MaterialTheme.colorScheme.onTertiaryContainer,
                trailingIconColor = MaterialTheme.colorScheme.onTertiaryContainer,
            )
        } else {
            ListItemDefaults.colors()
        },
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(role = Role.Button, onClick = onClick),
    )
}
