package com.jyodroid.kunasismoayuda.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.jyodroid.kunasismoayuda.core.domain.model.Country
import com.jyodroid.kunasismoayuda.resources.Res
import com.jyodroid.kunasismoayuda.resources.country_beta
import com.jyodroid.kunasismoayuda.resources.country_beta_picker_hint
import com.jyodroid.kunasismoayuda.resources.country_colombia
import com.jyodroid.kunasismoayuda.resources.country_indonesia
import com.jyodroid.kunasismoayuda.resources.country_italy
import com.jyodroid.kunasismoayuda.resources.country_peru
import com.jyodroid.kunasismoayuda.resources.country_picker_subtitle
import com.jyodroid.kunasismoayuda.resources.country_picker_title
import com.jyodroid.kunasismoayuda.resources.country_spain
import com.jyodroid.kunasismoayuda.resources.country_suggested
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * First-run country chooser. Shown until a country is stored; also reachable from the Overview
 * switcher. Accessible: the title is a heading and each option is a ≥56dp touch target labelled with
 * its (localized) country name — the flag emoji is decorative, so meaning never rides on colour.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CountryPickerScreen(
    onSelect: (Country) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            // The picker is shown outside the app Scaffold, so it must inset itself past the status
            // bar / Dynamic Island (and the bottom home indicator) or the title collides with the clock.
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(Res.string.country_picker_title),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = stringResource(Res.string.country_picker_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        // Explains the trial label BEFORE the choice — above the options, so it isn't pushed below the
        // fold at large font sizes.
        Text(
            text = stringResource(Res.string.country_beta_picker_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        // Colombia (the focus country, with moderators) always leads; the device's country (from its
        // locale/region — offline, no permission) comes next with a "Sugerido" badge. It's only a hint:
        // the choice is still an explicit tap.
        val suggested = remember {
            deviceRegionCode()?.let { rc -> Country.entries.firstOrNull { it.code.equals(rc, ignoreCase = true) } }
        }
        Country.pickerOrder(suggested).forEach { country ->
            CountryOption(
                flag = country.flag,
                label = stringResource(country.labelRes()),
                suggested = country == suggested,
                beta = country.beta,
                onClick = { onSelect(country) },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun CountryOption(
    flag: String,
    label: String,
    suggested: Boolean,
    beta: Boolean,
    onClick: () -> Unit,
) {
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text = flag, style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.width(16.dp))
            // Name on top, badges wrapping BELOW it: at large font scales two badges beside the name
            // would squeeze it to nothing.
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(text = label, style = MaterialTheme.typography.titleMedium)
                if (suggested || beta) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (suggested) PickerBadge(stringResource(Res.string.country_suggested))
                        if (beta) PickerBadge(stringResource(Res.string.country_beta))
                    }
                }
            }
        }
    }
}

/** A small text chip (the meaning is in the word, never colour alone). */
@Composable
private fun PickerBadge(text: String) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        shape = RoundedCornerShape(8.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

internal fun Country.labelRes(): StringResource = when (this) {
    Country.COLOMBIA -> Res.string.country_colombia
    Country.INDONESIA -> Res.string.country_indonesia
    Country.SPAIN -> Res.string.country_spain
    Country.ITALY -> Res.string.country_italy
    Country.PERU -> Res.string.country_peru
}
