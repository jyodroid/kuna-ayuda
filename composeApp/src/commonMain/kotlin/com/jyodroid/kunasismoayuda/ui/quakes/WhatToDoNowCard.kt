package com.jyodroid.kunasismoayuda.ui.quakes

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.jyodroid.kunasismoayuda.resources.Res
import com.jyodroid.kunasismoayuda.resources.whatnow_aftershock
import com.jyodroid.kunasismoayuda.resources.whatnow_check
import com.jyodroid.kunasismoayuda.resources.whatnow_help
import com.jyodroid.kunasismoayuda.resources.whatnow_safe
import com.jyodroid.kunasismoayuda.resources.whatnow_tips
import com.jyodroid.kunasismoayuda.resources.whatnow_title
import org.jetbrains.compose.resources.stringResource

/** Where "Qué hacer ahora" can take the user. */
data class WhatToDoNowActions(
    val onSafe: () -> Unit,
    val onNearestHelp: () -> Unit,
    val onAfterTips: () -> Unit,
)

/**
 * Top of a recent quake's detail (and where a quake alert lands). The alert arrives after the shaking,
 * so this leads with what applies now: aftershocks, check people and gas, mark yourself safe, find help.
 */
@Composable
fun WhatToDoNowCard(actions: WhatToDoNowActions, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(Res.string.whatnow_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.semantics { heading() },
            )
            Text("• " + stringResource(Res.string.whatnow_aftershock), style = MaterialTheme.typography.bodyLarge)
            Text("• " + stringResource(Res.string.whatnow_check), style = MaterialTheme.typography.bodyLarge)
            Button(onClick = actions.onSafe, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(stringResource(Res.string.whatnow_safe))
            }
            // The default outline (outlineVariant) all but vanishes on this tinted card, and `outline` is
            // still under 3:1 in dark mode: primary is ≥5:1 in both.
            val border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
            OutlinedButton(onClick = actions.onNearestHelp, border = border, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(stringResource(Res.string.whatnow_help))
            }
            OutlinedButton(onClick = actions.onAfterTips, border = border, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(stringResource(Res.string.whatnow_tips))
            }
        }
    }
}
